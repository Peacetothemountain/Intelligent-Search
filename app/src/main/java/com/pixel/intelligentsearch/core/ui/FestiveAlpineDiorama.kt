package com.pixel.intelligentsearch.core.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.pixel.intelligentsearch.core.haptics.PixelHapticEngine
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

private const val RAD_TO_DEG = (180.0 / PI).toFloat()

/**
 * Editorial Alpine Christmas Eve diorama for the Discover (`TodayPage`) footer by **NG Designs**.
 *
 * Features an Alpine midnight-sapphire sky with Northern Lights curtains and blackbody starfield
 * (or sunlit winter alpenglow sky in light mode), photorealistic lunar-maria winter full moon,
 * 2-layer sculpted alpine peaks, continuous misty timberline, 15-layer asymmetrical snow-laden
 * Norway spruces, architectural Nordic cedar log cottage with draped heritage eave lights,
 * sculpted pine wreath, and 3-pane bay window revealing a layered indoor spruce with presents,
 * hand-packed snowman catching cottage hearth bounce, Hero 3D Helical Light Tree, and Father
 * Christmas with all 9 articulated leaping reindeer soaring across the moonlit sky.
 *
 * Zero-regression performance guarantee:
 * - All static diorama layers bake ONCE into a GPU [rememberGraphicsLayer] inside `drawWithCache`
 *   using immutable `LocalDensity` and explicit pixel scales (zero `.dp.toPx()` inside `record`).
 * - Father Christmas + the Baroque filigree coach sleigh and the rigid near/far caribou silhouettes
 *   each bake ONCE into compact GPU sprites; per-frame animation blits those GPU layers and reuses
 *   pre-allocated [Path]s and unit radial [Brush]es (zero heap allocations per frame).
 * - Driven by [SharedFestiveClock] (~30fps) with immediate off-screen pause and Reduced Motion,
 *   Battery Saver, and ADPF severe thermal throttling support.
 */
@Composable
fun FestiveNordicCabinDiorama(
    modifier: Modifier = Modifier,
    height: Dp = 184.dp,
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
    val sleighSpriteLayer = rememberGraphicsLayer()
    val nearDeerSpriteLayer = rememberGraphicsLayer()
    val farDeerSpriteLayer = rememberGraphicsLayer()

    Spacer(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .onGloballyPositioned { coords ->
                val bounds = coords.boundsInWindow()
                onScreen = bounds.width > 0f && bounds.height > 0f
                if (bounds.width > 0f && bounds.height > 0f) {
                    treeWindowCenter = Offset(
                        x = bounds.left + bounds.width * 0.76f,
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
            .semantics {
                contentDescription = "Toggle holiday sparkle"
                role = Role.Button
            }
            .drawWithCache {
                val w = size.width
                val h = size.height
                if (w <= 0f || h <= 0f) return@drawWithCache onDrawBehind {}
                val intW = ceil(w).toInt().coerceAtLeast(1)
                val intH = ceil(h).toInt().coerceAtLeast(1)
                // Proportional design unit matching our calibrated 680x292 Alpine composition.
                val u = minOf(w / 680f, h / 292f).coerceAtLeast(0.25f)

                val moonX = w * 0.59f
                val moonY = h * 0.20f
                val moonR = minOf(23f * u, h * 0.095f).coerceAtLeast(4f)

                // Architectural cottage layout anchored cleanly in the snowy clearing.
                val cabCx = w * 0.48f
                val cabBaseY = h * 0.87f
                val frontW = minOf(108f * u, w * 0.195f).coerceAtLeast(24f * u)
                val sideW = frontW * 0.42f
                val wallH = frontW * 0.56f
                val roofH = frontW * 0.46f
                val fLeft = cabCx - frontW * 0.58f
                val fRight = fLeft + frontW
                val sRight = fRight + sideW
                val wallTop = cabBaseY - wallH
                val ridgeX = (fLeft + fRight) * 0.5f
                val ridgeY = wallTop - roofH
                val eave = 7.6f * u
                val chimX = ridgeX + frontW * 0.42f
                val chimTopY = ridgeY - 4f * u

                val winW = frontW * 0.51f
                val winH = wallH * 0.64f
                val winX = fLeft + frontW * 0.08f
                val winY = wallTop + wallH * 0.15f

                val swX = fRight + sideW * 0.24f
                val swY = wallTop + wallH * 0.23f
                val swW = sideW * 0.48f
                val swH = wallH * 0.42f

                val doorW = frontW * 0.21f
                val doorH = wallH * 0.66f
                val doorX = fRight - frontW * 0.28f
                val doorY = cabBaseY - doorH
                val lanternPos = Offset(doorX - 3.6f * u, doorY + 5.2f * u)

                // Pre-compute cottage eave bulb coordinates (6 left gable + 5 right gable + 4 receding side eave = 15).
                val eaveBulbX = FloatArray(15)
                val eaveBulbY = FloatArray(15)
                var ebIdx = 0
                for (i in 0..5) {
                    val f = i / 5f
                    eaveBulbX[ebIdx] = (fLeft - eave + 2.2f * u) + (ridgeX - (fLeft - eave + 2.2f * u)) * f
                    eaveBulbY[ebIdx] = (wallTop + 4.9f * u) + (ridgeY + 2.7f * u - (wallTop + 4.9f * u)) * f
                    ebIdx++
                }
                for (i in 1..5) {
                    val f = i / 5f
                    eaveBulbX[ebIdx] = ridgeX + ((fRight + eave - 2.2f * u) - ridgeX) * f
                    eaveBulbY[ebIdx] = (ridgeY + 2.7f * u) + ((wallTop + 4.9f * u) - (ridgeY + 2.7f * u)) * f
                    ebIdx++
                }
                for (i in 1..4) {
                    val f = i / 4.2f
                    eaveBulbX[ebIdx] = (fRight + eave - 1.5f * u) + ((sRight + 4.4f * u) - (fRight + eave - 1.5f * u)) * f
                    eaveBulbY[ebIdx] = (wallTop + 4.6f * u) + ((wallTop + 0.9f * u) - (wallTop + 4.6f * u)) * f
                    ebIdx++
                }

                // Bake static Alpine scene ONCE into GPU GraphicsLayer using immutable hostDensity. Offscreen keeps it as
                // a texture; without it every path and gradient below is drawn again on each frame.
                staticSceneLayer.compositingStrategy = CompositingStrategy.Offscreen
                staticSceneLayer.record(
                    density = hostDensity,
                    layoutDirection = layoutDirection,
                    size = IntSize(intW, intH)
                ) {
                    drawStaticAlpineBackdrop(
                        w = w,
                        h = h,
                        u = u,
                        isDark = isDark,
                        moonX = moonX,
                        moonY = moonY,
                        moonR = moonR,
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
                        eave = eave,
                        chimX = chimX,
                        chimTopY = chimTopY,
                        winX = winX,
                        winY = winY,
                        winW = winW,
                        winH = winH,
                        swX = swX,
                        swY = swY,
                        swW = swW,
                        swH = swH,
                        doorX = doorX,
                        doorY = doorY,
                        doorW = doorW,
                        doorH = doorH,
                        eaveBulbX = eaveBulbX,
                        eaveBulbY = eaveBulbY
                    )
                }

                // Bake Father Christmas + Baroque coach sleigh & near/far caribou bodies ONCE into tiny GPU sprites!
                val santaScale = minOf(h / 340f, w / 760f).coerceAtLeast(0.42f)
                val spriteBakeScale = (santaScale * 1.5f).coerceIn(0.85f, 3.2f)

                val sleighOriginX = 30f * spriteBakeScale
                val sleighOriginY = 24f * spriteBakeScale
                val sleighTexW = ceil(60f * spriteBakeScale).toInt().coerceAtLeast(4)
                val sleighTexH = ceil(36f * spriteBakeScale).toInt().coerceAtLeast(4)
                sleighSpriteLayer.record(
                    density = hostDensity,
                    layoutDirection = layoutDirection,
                    size = IntSize(sleighTexW, sleighTexH)
                ) {
                    translate(left = sleighOriginX, top = sleighOriginY) {
                        scale(scaleX = spriteBakeScale, scaleY = spriteBakeScale, pivot = Offset.Zero) {
                            drawStaticFatherChristmasSleigh(isDark = isDark)
                        }
                    }
                }

                val deerOriginX = 14f * spriteBakeScale
                val deerOriginY = 21f * spriteBakeScale
                val deerTexW = ceil(30f * spriteBakeScale).toInt().coerceAtLeast(4)
                val deerTexH = ceil(26f * spriteBakeScale).toInt().coerceAtLeast(4)
                nearDeerSpriteLayer.record(
                    density = hostDensity,
                    layoutDirection = layoutDirection,
                    size = IntSize(deerTexW, deerTexH)
                ) {
                    translate(left = deerOriginX, top = deerOriginY) {
                        scale(scaleX = spriteBakeScale, scaleY = spriteBakeScale, pivot = Offset.Zero) {
                            drawStaticReindeerBodyAndAntlers(isFarPeer = false, isDark = isDark)
                        }
                    }
                }
                farDeerSpriteLayer.record(
                    density = hostDensity,
                    layoutDirection = layoutDirection,
                    size = IntSize(deerTexW, deerTexH)
                ) {
                    translate(left = deerOriginX, top = deerOriginY) {
                        scale(scaleX = spriteBakeScale, scaleY = spriteBakeScale, pivot = Offset.Zero) {
                            drawStaticReindeerBodyAndAntlers(isFarPeer = true, isDark = isDark)
                        }
                    }
                }

                // Pre-allocated animated brushes, paths, and coordinate tables (ZERO per-frame allocations).
                val anim = AlpineAnimCache(
                    w = w,
                    h = h,
                    u = u,
                    isDark = isDark,
                    moonX = moonX,
                    moonY = moonY,
                    moonR = moonR,
                    cabCx = cabCx,
                    cabBaseY = cabBaseY,
                    frontW = frontW,
                    wallH = wallH,
                    chimX = chimX,
                    chimTopY = chimTopY,
                    winX = winX,
                    winY = winY,
                    winW = winW,
                    winH = winH,
                    lanternPos = lanternPos,
                    eaveBulbX = eaveBulbX,
                    eaveBulbY = eaveBulbY,
                    santaScale = santaScale,
                    spriteBakeScale = spriteBakeScale,
                    sleighOriginX = sleighOriginX,
                    sleighOriginY = sleighOriginY,
                    deerOriginX = deerOriginX,
                    deerOriginY = deerOriginY
                )

                val heroTree = HelicalTreeCache(
                    cx = w * 0.76f,
                    bottomY = h * 0.94f,
                    height = h * 0.65f,
                    isDark = isDark,
                    ornate = true
                )

                onDrawBehind {
                    val t = phase.floatValue
                    val burstElapsed = (t - sparkleStartPhase).let { if (it in 0f..1.4f) it else -1f }
                    val spinBoost = if (burstElapsed >= 0f) (1f - burstElapsed / 1.4f) else 0f
                    val firePulse = (0.91f + 0.07f * sin(t * 2.4f) + 0.025f * sin(t * 5.1f)).coerceIn(0.84f, 1.0f)

                    // 1. Single GPU blit of the full Alpine static diorama (sky, aurora, moon, mountains,
                    //    timberline, snowdrifts, spruces, cedar log cottage, indoor spruce silhouette, wreath & snowman).
                    drawLayer(staticSceneLayer)

                    // 2. Subtle aurora luminance breath & 5 first-magnitude winter hero star twinkles (dark mode).
                    if (isDark) {
                        val aurBreath = 0.68f + 0.32f * sin(t * 0.45f)
                        drawCircle(
                            brush = anim.auroraShimmerLeft,
                            radius = anim.auroraShimmerR,
                            center = anim.auroraShimmerLeftCenter,
                            alpha = aurBreath
                        )
                        drawCircle(
                            brush = anim.auroraShimmerRight,
                            radius = anim.auroraShimmerR * 0.82f,
                            center = anim.auroraShimmerRightCenter,
                            alpha = 0.68f + 0.32f * cos(t * 0.38f + 1.2f)
                        )
                        drawAnimatedHeroStars(anim, t)
                    }

                    // 3. Father Christmas, Baroque coach sleigh & all 9 leaping reindeer gliding across the moonlit sky!
                    drawAnimatedSantaAndNineReindeer(
                        anim = anim,
                        sleighLayer = sleighSpriteLayer,
                        nearDeerLayer = nearDeerSpriteLayer,
                        farDeerLayer = farDeerSpriteLayer,
                        t = t
                    )

                    // 4. Warm hearth firelight spill across sapphire snow + 5 translucent chimney smoke wisps.
                    scale(scaleX = 1f, scaleY = 0.44f, pivot = anim.spillCenter) {
                        drawCircle(
                            brush = anim.spillBrush,
                            radius = anim.spillRadius,
                            center = anim.spillCenter,
                            alpha = firePulse
                        )
                    }
                    for (s in 0 until 5) {
                        val p = ((t * 0.14f + s * 0.20f) % 1f)
                        val sx = anim.chimX + sin(t * 0.7f + s * 1.6f) * 2.8f * anim.u + p * 14f * anim.u
                        val sy = anim.chimTopY - p * 36f * anim.u
                        val sr = (3.5f + p * 10.5f) * anim.u
                        val sa = sin(p * PI.toFloat()) * 0.18f
                        if (sa > 0.01f) {
                            val sc = sr / UNIT_RADIAL_PX
                            translate(left = sx, top = sy) {
                                scale(scaleX = sc, scaleY = sc, pivot = Offset.Zero) {
                                    drawCircle(brush = anim.smokeUnitBrush, radius = UNIT_RADIAL_PX, center = Offset.Zero, alpha = sa)
                                }
                            }
                        }
                    }

                    // 5. Animated indoor spruce fairy lights, 4-point brass star topper, porch lantern & draped eave bulbs!
                    drawCircle(
                        brush = anim.winHaloBrush,
                        radius = anim.winHaloR,
                        center = anim.winCenter,
                        alpha = firePulse
                    )
                    drawAnimatedIndoorTreeLights(anim, t)
                    // Re-stroke crisp 3-pane mullions cleanly over indoor fairy light halos.
                    drawRoundRect(
                        color = anim.winFrameColor,
                        topLeft = Offset(anim.winX, anim.winY),
                        size = Size(anim.winW, anim.winH),
                        cornerRadius = CornerRadius(2.0f * anim.u, 2.0f * anim.u),
                        style = anim.winOuterStroke
                    )
                    drawLine(anim.winFrameColor, Offset(anim.winX + anim.winW * 0.20f, anim.winY), Offset(anim.winX + anim.winW * 0.20f, anim.winY + anim.winH), strokeWidth = anim.winMullionW)
                    drawLine(anim.winFrameColor, Offset(anim.winX + anim.winW * 0.80f, anim.winY), Offset(anim.winX + anim.winW * 0.80f, anim.winY + anim.winH), strokeWidth = anim.winMullionW)
                    drawLine(anim.winFrameColor, Offset(anim.winX, anim.winY + anim.winH * 0.20f), Offset(anim.winX + anim.winW * 0.20f, anim.winY + anim.winH * 0.20f), strokeWidth = anim.winMullionW)
                    drawLine(anim.winFrameColor, Offset(anim.winX + anim.winW * 0.80f, anim.winY + anim.winH * 0.20f), Offset(anim.winX + anim.winW, anim.winY + anim.winH * 0.20f), strokeWidth = anim.winMullionW)
                    drawRoundRect(
                        color = anim.sillSnowColor,
                        topLeft = Offset(anim.winX - 1.6f * anim.u, anim.winY + anim.winH - 1.2f * anim.u),
                        size = Size(anim.winW + 3.2f * anim.u, 2.0f * anim.u),
                        cornerRadius = CornerRadius(1.0f * anim.u, 1.0f * anim.u)
                    )

                    drawCircle(brush = anim.lanternBrush, radius = anim.lanternHaloR, center = anim.lanternPos, alpha = firePulse)
                    drawCircle(color = Color(0xFFFFF7DC), radius = 1.3f * anim.u, center = anim.lanternPos)

                    drawAnimatedEaveLights(anim, t)

                    // 6. Approved Hero 3D Helical Light Tree standing luminous on the right!
                    drawHelicalLightTree(heroTree, t, spinBoost)
                }
            }
    )
}

// -----------------------------------------------------------------------------------------------
// Zero-Allocation Animation Cache (allocated ONCE in drawWithCache)
// -----------------------------------------------------------------------------------------------

private class AlpineAnimCache(
    val w: Float,
    val h: Float,
    val u: Float,
    val isDark: Boolean,
    moonX: Float,
    moonY: Float,
    moonR: Float,
    cabCx: Float,
    cabBaseY: Float,
    frontW: Float,
    wallH: Float,
    val chimX: Float,
    val chimTopY: Float,
    val winX: Float,
    val winY: Float,
    val winW: Float,
    val winH: Float,
    val lanternPos: Offset,
    val eaveBulbX: FloatArray,
    val eaveBulbY: FloatArray,
    val santaScale: Float,
    val spriteBakeScale: Float,
    val sleighOriginX: Float,
    val sleighOriginY: Float,
    val deerOriginX: Float,
    val deerOriginY: Float
) {
    // Reusable mutable paths (reset() each draw — zero allocations in onDrawBehind).
    val limbPath = Path()
    val reinsPath = Path()
    val wakePath = Path()
    val starPath = Path()

    // Aurora breathing highlights (dark mode).
    val auroraShimmerLeftCenter = Offset(w * 0.28f, h * 0.14f)
    val auroraShimmerRightCenter = Offset(w * 0.66f, h * 0.12f)
    val auroraShimmerR = (w * 0.28f).coerceAtLeast(1f)
    val auroraShimmerLeft = Brush.radialGradient(
        colorStops = arrayOf(
            0.0f to Color(0x1C22E09E),
            0.55f to Color(0x0A34A2E8),
            1.0f to Color.Transparent
        ),
        center = auroraShimmerLeftCenter,
        radius = auroraShimmerR
    )
    val auroraShimmerRight = Brush.radialGradient(
        colorStops = arrayOf(
            0.0f to Color(0x162ED6A8),
            0.55f to Color(0x086260E2),
            1.0f to Color.Transparent
        ),
        center = auroraShimmerRightCenter,
        radius = (auroraShimmerR * 0.82f).coerceAtLeast(1f)
    )

    // 5 first-magnitude hero winter stars (filtered away from moon disk).
    val heroStarX = FloatArray(5)
    val heroStarY = FloatArray(5)
    val heroStarSz = FloatArray(5)
    val heroStarPh = FloatArray(5)
    val heroStarVisible = BooleanArray(5)
    val heroStarColors = arrayOf(
        Color(0xFFD6EAFF),
        Color(0xFFFFF2D4),
        Color(0xFFF6FAFF),
        Color(0xFFD2E8FF),
        Color(0xFFFFE0BA)
    )
    val heroStarHalos = Array(5) { idx ->
        val c = heroStarColors[idx]
        Brush.radialGradient(
            colorStops = arrayOf(0.0f to c.copy(alpha = 0.72f), 0.35f to c.copy(alpha = 0.18f), 1.0f to Color.Transparent),
            center = Offset.Zero,
            radius = UNIT_RADIAL_PX
        )
    }

    init {
        val fx = floatArrayOf(0.11f, 0.28f, 0.44f, 0.82f, 0.93f)
        val fy = floatArrayOf(0.13f, 0.08f, 0.14f, 0.11f, 0.22f)
        val sz = floatArrayOf(1.25f, 1.10f, 1.05f, 1.30f, 1.00f)
        val ph = floatArrayOf(0.4f, 1.9f, 3.1f, 4.5f, 5.7f)
        for (i in 0 until 5) {
            heroStarX[i] = w * fx[i]
            heroStarY[i] = h * fy[i]
            heroStarSz[i] = sz[i] * u
            heroStarPh[i] = ph[i]
            heroStarVisible[i] = hypot(heroStarX[i] - moonX, heroStarY[i] - moonY) >= moonR * 2.0f
        }
    }

    // Warm hearth firelight spill across the moonlit snow clearing.
    val spillCenter = Offset(cabCx + 2f * u, cabBaseY + 5f * u)
    val spillRadius = (frontW * 2.15f).coerceAtLeast(1f)
    val spillBrush = Brush.radialGradient(
        colorStops = arrayOf(
            0.0f to Color(0xFFFFCE72).copy(alpha = if (isDark) 0.56f else 0.26f),
            0.40f to Color(0xFFFF9838).copy(alpha = if (isDark) 0.22f else 0.10f),
            1.0f to Color.Transparent
        ),
        center = spillCenter,
        radius = spillRadius
    )
    val winCenter = Offset(winX + winW * 0.5f, winY + winH * 0.55f)
    val winHaloR = (winW * 1.15f).coerceAtLeast(1f)
    val winHaloBrush = Brush.radialGradient(
        colorStops = arrayOf(
            0.0f to Color(0xFFFFCE70).copy(alpha = if (isDark) 0.42f else 0.20f),
            1.0f to Color.Transparent
        ),
        center = winCenter,
        radius = winHaloR
    )
    val winFrameColor = if (isDark) Color(0xFF1A120E) else Color(0xFF2C1E16)
    val sillSnowColor = if (isDark) Color(0xFFDCEEFB) else Color.White
    val winOuterStroke = Stroke(width = (1.4f * u).coerceAtLeast(1f))
    val winMullionW = (0.85f * u).coerceAtLeast(0.75f)

    val lanternHaloR = (10f * u).coerceAtLeast(1f)
    val lanternBrush = Brush.radialGradient(
        colorStops = arrayOf(
            0.0f to Color(0xFFFFF2BC),
            0.40f to Color(0x6BFFBA52),
            1.0f to Color.Transparent
        ),
        center = lanternPos,
        radius = lanternHaloR
    )
    val smokeUnitBrush = Brush.radialGradient(
        colorStops = arrayOf(
            0.0f to (if (isDark) Color(0xFFD8ECFF) else Color(0xFF8098AE)),
            1.0f to Color.Transparent
        ),
        center = Offset.Zero,
        radius = UNIT_RADIAL_PX
    )

    // Indoor spruce fairy lights (18 bulbs & glass ornaments) precomputed in pixel space.
    val itCx = winX + winW * 0.50f
    val itBot = winY + winH * 0.97f
    val itTop = winY + winH * 0.16f
    val itH = itBot - itTop
    val itW = winW * 0.39f
    val indoorStarY = itTop - itH * 0.02f
    val indoorStarBaseR = maxOf(2.6f * u, winW * 0.09f)
    val indoorStarHaloBrush = Brush.radialGradient(
        colorStops = arrayOf(
            0.0f to Color(0xF2FFFCE0),
            0.45f to Color(0x6BFFD46E),
            1.0f to Color.Transparent
        ),
        center = Offset.Zero,
        radius = UNIT_RADIAL_PX
    )
    // 0 = candlelight cream, 1 = warm gold, 2 = ruby orn, 3 = gold orn, 4 = emerald orn
    val indoorPalette = arrayOf(
        Color(0xFFFFF5D0),
        Color(0xFFFFD97A),
        Color(0xFFE83A4A),
        Color(0xFFF4C452),
        Color(0xFF36D986)
    )
    val indoorHalos = Array(indoorPalette.size) { idx ->
        val c = indoorPalette[idx]
        val isBulb = idx <= 1
        Brush.radialGradient(
            colorStops = arrayOf(0.0f to c.copy(alpha = if (isBulb) 0.72f else 0.34f), 1.0f to Color.Transparent),
            center = Offset.Zero,
            radius = UNIT_RADIAL_PX
        )
    }
    val indoorLightX = FloatArray(18)
    val indoorLightY = FloatArray(18)
    val indoorLightCol = IntArray(18)
    val indoorLightIsOrn = BooleanArray(18)

    init {
        val fx = floatArrayOf(-0.14f, 0.18f, -0.28f, 0.04f, 0.34f, -0.44f, -0.12f, 0.22f, 0.50f, -0.58f, -0.24f, 0.06f, 0.38f, -0.64f, -0.34f, 0.02f, 0.36f, 0.60f)
        val fy = floatArrayOf(0.21f, 0.27f, 0.36f, 0.38f, 0.43f, 0.50f, 0.53f, 0.55f, 0.59f, 0.66f, 0.68f, 0.70f, 0.71f, 0.78f, 0.81f, 0.82f, 0.82f, 0.79f)
        val ci = intArrayOf(0, 1, 2, 0, 1, 0, 3, 2, 0, 1, 0, 4, 1, 0, 2, 0, 3, 0)
        val orn = booleanArrayOf(false, false, true, false, false, false, true, true, false, false, false, true, false, false, true, false, true, false)
        for (i in 0 until 18) {
            indoorLightX[i] = itCx + fx[i] * itW
            indoorLightY[i] = itTop + fy[i] * itH
            indoorLightCol[i] = ci[i]
            indoorLightIsOrn[i] = orn[i]
        }
    }

    // Cottage eave Christmas lights palette & pre-allocated halos (15 bulbs).
    val eavePalette = if (isDark) {
        arrayOf(Color(0xFFFFE498), Color(0xFFFFD068), Color(0xFFFF4C5A), Color(0xFFFFE8A4), Color(0xFF38D984))
    } else {
        arrayOf(Color(0xFFC88414), Color(0xFFB8720C), Color(0xFFC41D32), Color(0xFFC88414), Color(0xFF147A46))
    }
    val eaveHalos = Array(eavePalette.size) { idx ->
        val c = eavePalette[idx]
        Brush.radialGradient(
            colorStops = arrayOf(
                0.0f to c.copy(alpha = if (isDark) 0.58f else 0.26f),
                0.45f to c.copy(alpha = if (isDark) 0.20f else 0.08f),
                1.0f to Color.Transparent
            ),
            center = Offset.Zero,
            radius = UNIT_RADIAL_PX
        )
    }
    val eaveHaloR = (if (isDark) 11.2f else 6.0f) * u

    // Santa & 9-Reindeer pre-allocated colors, strokes, and unit radial glows.
    val teamDx = floatArrayOf(49f, 80f, 111f, 142f)
    val teamDy = floatArrayOf(-1.4f, -3.4f, -5.4f, -7.4f)
    val teamPh = floatArrayOf(0.2f, 1.5f, 2.8f, 4.1f)
    val rudolphDx = 172f
    val rudolphDy = -9.4f
    val rudolphPh = 5.3f

    val nearLegColor = if (isDark) Color(0xFF1E1817) else Color(0xFF2B201A)
    val nearFarLegColor = if (isDark) Color(0xFF0E0D10) else Color(0xFF1C1613)
    val farPeerLegColor = if (isDark) Color(0xFF1B2B3E) else Color(0xFF485E74)
    val farPeerBackLegColor = if (isDark) Color(0xFF121E2E) else Color(0xFF3B4F62)

    val farReinColor = if (isDark) Color(0x47CEC8B2) else Color(0x4D54483E)
    val nearReinColor = if (isDark) Color(0x80F0D28E) else Color(0x7A4E3A2C)
    val traceColor = if (isDark) Color(0x5CDAB878) else Color(0x6148362A)
    val farReinStroke = Stroke(width = 0.52f, cap = StrokeCap.Round)
    val nearReinStroke = Stroke(width = 0.62f, cap = StrokeCap.Round)
    val traceStroke = Stroke(width = 0.58f, cap = StrokeCap.Round)
    val wakeStroke = Stroke(width = 2.2f, cap = StrokeCap.Round)
    val wakeBrush = Brush.horizontalGradient(
        colorStops = arrayOf(
            0.0f to Color.Transparent,
            0.60f to (if (isDark) Color(0x1FD6EAFF) else Color(0x42FFFDF8)),
            1.0f to (if (isDark) Color(0x42FFF0CC) else Color(0x66FFFCF2))
        ),
        startX = -118f,
        endX = -22f
    )
    val wakeMoteColor = if (isDark) Color(0xFFF0F6FF) else Color(0xFFFFFEF8)
    val wakeJitter = FloatArray(14) { i -> (halton(i + 5, 3) - 0.5f) * 7.0f }

    val sleighLanternBrush = Brush.radialGradient(
        colorStops = arrayOf(
            0.0f to Color(0xF2FFF6CE),
            0.28f to Color(0x70FFC660),
            0.65f to Color(0x1CFF9836),
            1.0f to Color.Transparent
        ),
        center = Offset.Zero,
        radius = UNIT_RADIAL_PX
    )
    val rudolphNoseBrush = Brush.radialGradient(
        colorStops = arrayOf(
            0.0f to Color(0xF0FF5C60),
            0.24f to Color(0x75EB2634),
            0.58f to Color(0x1FD2182A),
            1.0f to Color.Transparent
        ),
        center = Offset.Zero,
        radius = UNIT_RADIAL_PX
    )
}

// -----------------------------------------------------------------------------------------------
// Animated Draw Passes (ZERO heap allocations per frame)
// -----------------------------------------------------------------------------------------------

private fun DrawScope.drawAnimatedHeroStars(anim: AlpineAnimCache, t: Float) {
    val spikeW = (0.55f * anim.u).coerceAtLeast(0.6f)
    for (i in 0 until 5) {
        if (!anim.heroStarVisible[i]) continue
        val hx = anim.heroStarX[i]
        val hy = anim.heroStarY[i]
        val tw = 0.74f + 0.26f * sin(t * 2.0f + anim.heroStarPh[i])
        val rayLen = (3.8f * anim.u + anim.heroStarSz[i] * 2.6f) * tw
        val haloSc = (rayLen * 1.15f) / UNIT_RADIAL_PX
        translate(left = hx, top = hy) {
            scale(scaleX = haloSc, scaleY = haloSc, pivot = Offset.Zero) {
                drawCircle(brush = anim.heroStarHalos[i], radius = UNIT_RADIAL_PX, center = Offset.Zero, alpha = tw)
            }
        }
        val spikeCol = anim.heroStarColors[i].copy(alpha = (0.52f * tw).coerceIn(0f, 1f))
        drawLine(spikeCol, Offset(hx - rayLen, hy), Offset(hx + rayLen, hy), strokeWidth = spikeW, cap = StrokeCap.Round)
        drawLine(spikeCol, Offset(hx, hy - rayLen * 0.85f), Offset(hx, hy + rayLen * 0.85f), strokeWidth = spikeW, cap = StrokeCap.Round)
        drawCircle(
            color = Color.White.copy(alpha = (0.95f * tw).coerceIn(0f, 1f)),
            radius = (anim.heroStarSz[i] * 0.82f).coerceAtLeast(0.8f),
            center = Offset(hx, hy)
        )
    }
}

private fun DrawScope.drawAnimatedIndoorTreeLights(anim: AlpineAnimCache, t: Float) {
    // 18 warm incandescent fairy lights + glass ornaments
    for (b in 0 until 18) {
        val bx = anim.indoorLightX[b]
        val by = anim.indoorLightY[b]
        val isOrn = anim.indoorLightIsOrn[b]
        val colIdx = anim.indoorLightCol[b]
        val tw = if (!isOrn) (0.72f + 0.28f * sin(t * 2.6f + b * 1.4f)) else 0.92f
        val r = maxOf(0.75f * anim.u, (if (isOrn) 0.034f else 0.023f) * anim.winW)
        val haloSc = (r * 3.4f) / UNIT_RADIAL_PX
        translate(left = bx, top = by) {
            scale(scaleX = haloSc, scaleY = haloSc, pivot = Offset.Zero) {
                drawCircle(brush = anim.indoorHalos[colIdx], radius = UNIT_RADIAL_PX, center = Offset.Zero, alpha = tw)
            }
        }
        drawCircle(
            color = anim.indoorPalette[colIdx].copy(alpha = tw.coerceIn(0f, 1f)),
            radius = r,
            center = Offset(bx, by)
        )
        if (isOrn) {
            drawCircle(
                color = Color(0xD1FFFCF0),
                radius = maxOf(0.30f * anim.u, r * 0.35f),
                center = Offset(bx - r * 0.28f, by - r * 0.28f)
            )
        }
    }

    // Pulsing 4-point brass star topper
    val starTw = 0.85f + 0.15f * sin(t * 2.4f)
    val srad = anim.indoorStarBaseR * starTw
    val starHaloSc = (srad * 2.2f) / UNIT_RADIAL_PX
    translate(left = anim.itCx, top = anim.indoorStarY) {
        scale(scaleX = starHaloSc, scaleY = starHaloSc, pivot = Offset.Zero) {
            drawCircle(brush = anim.indoorStarHaloBrush, radius = UNIT_RADIAL_PX, center = Offset.Zero, alpha = starTw)
        }
    }
    val sp = anim.starPath
    sp.reset()
    sp.moveTo(anim.itCx, anim.indoorStarY - srad)
    sp.lineTo(anim.itCx + srad * 0.26f, anim.indoorStarY - srad * 0.26f)
    sp.lineTo(anim.itCx + srad * 0.85f, anim.indoorStarY)
    sp.lineTo(anim.itCx + srad * 0.26f, anim.indoorStarY + srad * 0.26f)
    sp.lineTo(anim.itCx, anim.indoorStarY + srad)
    sp.lineTo(anim.itCx - srad * 0.26f, anim.indoorStarY + srad * 0.26f)
    sp.lineTo(anim.itCx - srad * 0.85f, anim.indoorStarY)
    sp.lineTo(anim.itCx - srad * 0.26f, anim.indoorStarY - srad * 0.26f)
    sp.close()
    drawPath(sp, color = Color(0xFFFFFCE6))
}

private fun DrawScope.drawAnimatedEaveLights(anim: AlpineAnimCache, t: Float) {
    val haloSc = anim.eaveHaloR / UNIT_RADIAL_PX
    val bulbRx = 1.12f * anim.u
    val bulbRy = 1.62f * anim.u
    val glintR = 0.46f * anim.u
    for (i in anim.eaveBulbX.indices) {
        val bx = anim.eaveBulbX[i]
        val by = anim.eaveBulbY[i]
        val colIdx = i % anim.eavePalette.size
        val tw = 0.76f + 0.24f * sin(t * 2.1f + i * 1.45f)
        translate(left = bx, top = by + 1.2f * anim.u) {
            scale(scaleX = haloSc, scaleY = haloSc, pivot = Offset.Zero) {
                drawCircle(brush = anim.eaveHalos[colIdx], radius = UNIT_RADIAL_PX, center = Offset.Zero, alpha = tw)
            }
        }
        drawOval(
            color = anim.eavePalette[colIdx],
            topLeft = Offset(bx - bulbRx, by + 1.8f * anim.u - bulbRy),
            size = Size(bulbRx * 2f, bulbRy * 2f)
        )
        drawCircle(
            color = Color(0xFFFFFDF4).copy(alpha = (0.94f * tw).coerceIn(0f, 1f)),
            radius = glintR,
            center = Offset(bx - 0.2f * anim.u, by + 1.5f * anim.u)
        )
    }
}

private fun DrawScope.drawAnimatedSantaAndNineReindeer(
    anim: AlpineAnimCache,
    sleighLayer: GraphicsLayer,
    nearDeerLayer: GraphicsLayer,
    farDeerLayer: GraphicsLayer,
    t: Float
) {
    // Periodic ~14-second cinematic crossing right over the cottage roof & full moon!
    // Offset +0.16 so initial Discover entry catches the team right over the cottage & moon.
    val flyCycle = ((t * 0.072f + 0.16f) % 1.0f)
    val santaX = -anim.w * 0.28f + flyCycle * (anim.w * 1.56f)
    val santaArcY = anim.h * 0.235f - sin(flyCycle * PI.toFloat()) * (anim.h * 0.095f) + sin(t * 1.2f) * 2.0f * anim.u
    val slopeDy = -cos(flyCycle * PI.toFloat()) * PI.toFloat() * (anim.h * 0.095f) / (anim.w * 1.56f).coerceAtLeast(1f)
    val angleDeg = atan(slopeDy) * RAD_TO_DEG
    val invBake = 1f / anim.spriteBakeScale

    translate(left = santaX, top = santaArcY) {
        rotate(degrees = angleDeg, pivot = Offset.Zero) {
            scale(scaleX = anim.santaScale, scaleY = anim.santaScale, pivot = Offset.Zero) {
                // 1. Delicate translucent cold-air frost wake trailing from steel runners.
                val wp = anim.wakePath
                wp.reset()
                wp.moveTo(-24f, 6.2f)
                wp.cubicTo(-52f, 7.6f + sin(t * 1.8f) * 1.3f, -84f, 3.4f - sin(t * 1.5f) * 1.5f, -118f, 6.5f)
                drawPath(wp, brush = anim.wakeBrush, style = anim.wakeStroke)

                for (i in 0 until 14) {
                    val f = i / 13f
                    val sx = -24f - f * 86f + sin(t * 1.6f + i * 1.9f) * 1.8f
                    val sy = 5.6f + sin(f * 4.0f - t * 2.0f + i) * (1.6f + f * 4.2f) + anim.wakeJitter[i] * f
                    val tw = 0.55f + 0.45f * sin(t * 4.2f + i * 2.7f)
                    val a = ((1f - f).pow(1.5f) * tw * (if (anim.isDark) 0.66f else 0.50f)).coerceIn(0f, 1f)
                    drawCircle(color = anim.wakeMoteColor.copy(alpha = a), radius = 1.0f - f * 0.62f, center = Offset(sx, sy))
                }

                // 2. Far-side leather reins (catenary gravity sag).
                val rp = anim.reinsPath
                rp.reset()
                var prevX = 9.0f
                var prevY = -8.2f
                rp.moveTo(prevX, prevY)
                for (i in 0 until 4) {
                    val fx = anim.teamDx[i] - 6.0f + 4.8f
                    val fy = anim.teamDy[i] - 7.4f + sin(t * 4.8f + anim.teamPh[i] + 0.7f) * 0.9f
                    rp.quadraticTo((prevX + fx) * 0.5f, (prevY + fy) * 0.5f + 1.8f, fx, fy)
                    prevX = fx
                    prevY = fy
                }
                val rudY = anim.rudolphDy - 1.8f + sin(t * 4.8f + anim.rudolphPh) * 0.9f
                rp.quadraticTo((prevX + anim.rudolphDx + 4.8f) * 0.5f, (prevY + rudY) * 0.5f + 1.6f, anim.rudolphDx + 4.8f, rudY)
                drawPath(rp, color = anim.farReinColor, style = anim.farReinStroke)

                // 3. Draw all 4 FAR-SIDE paired reindeer (opaque depth-shaded slate-brown).
                for (i in 0 until 4) {
                    drawAnimatedReindeerSprite(
                        anim = anim,
                        bodyLayer = farDeerLayer,
                        invBake = invBake,
                        x = anim.teamDx[i] - 6.2f,
                        y = anim.teamDy[i] - 6.6f,
                        sc = 0.78f,
                        stridePhase = t * 4.8f + anim.teamPh[i] + 0.7f,
                        isRudolph = false,
                        isFarPeer = true,
                        t = t
                    )
                }

                // 4. Draw RUDOLPH leading the 9-reindeer team out in front!
                drawAnimatedReindeerSprite(
                    anim = anim,
                    bodyLayer = nearDeerLayer,
                    invBake = invBake,
                    x = anim.rudolphDx,
                    y = anim.rudolphDy,
                    sc = 0.88f,
                    stridePhase = t * 4.8f + anim.rudolphPh,
                    isRudolph = true,
                    isFarPeer = false,
                    t = t
                )

                // 5. Draw all 4 NEAR-SIDE paired reindeer.
                for (i in 0 until 4) {
                    drawAnimatedReindeerSprite(
                        anim = anim,
                        bodyLayer = nearDeerLayer,
                        invBake = invBake,
                        x = anim.teamDx[i],
                        y = anim.teamDy[i],
                        sc = 0.88f,
                        stridePhase = t * 4.8f + anim.teamPh[i],
                        isRudolph = false,
                        isFarPeer = false,
                        t = t
                    )
                }

                // 6. Near-side taut leather reins & lower draft trace.
                rp.reset()
                prevX = 9.4f
                prevY = -7.8f
                rp.moveTo(prevX, prevY)
                for (i in 0 until 4) {
                    val nx = anim.teamDx[i] + 5.0f
                    val ny = anim.teamDy[i] - 1.8f + sin(t * 4.8f + anim.teamPh[i]) * 0.92f
                    rp.quadraticTo((prevX + nx) * 0.5f, (prevY + ny) * 0.5f + 2.0f, nx, ny)
                    prevX = nx
                    prevY = ny
                }
                rp.quadraticTo((prevX + anim.rudolphDx + 5.0f) * 0.5f, (prevY + rudY) * 0.5f + 1.8f, anim.rudolphDx + 5.0f, rudY)
                drawPath(rp, color = anim.nearReinColor, style = anim.nearReinStroke)

                rp.reset()
                val w0y = anim.teamDy[0] + 0.5f + sin(t * 4.8f + anim.teamPh[0]) * 0.92f
                rp.moveTo(19.5f, 2.0f)
                rp.quadraticTo(34f, 3.4f, anim.teamDx[0] + 5.2f, w0y)
                drawPath(rp, color = anim.traceColor, style = anim.traceStroke)

                // 7. Single GPU blit of Father Christmas, billowing cloak, toy sack & Baroque filigree sleigh!
                translate(left = -anim.sleighOriginX * invBake, top = -anim.sleighOriginY * invBake) {
                    scale(scaleX = invBake, scaleY = invBake, pivot = Offset.Zero) {
                        drawLayer(sleighLayer)
                    }
                }

                // 8. Pulsing warm brass coach lantern aura on sleigh prow.
                val lanPulse = 0.90f + 0.10f * sin(t * 6.0f)
                val lanSc = (13.5f * lanPulse) / UNIT_RADIAL_PX
                translate(left = 18.0f, top = -5.4f) {
                    scale(scaleX = lanSc, scaleY = lanSc, pivot = Offset.Zero) {
                        drawCircle(brush = anim.sleighLanternBrush, radius = UNIT_RADIAL_PX, center = Offset.Zero, alpha = lanPulse)
                    }
                }
                drawOval(color = Color(0xFFFFF9E2), topLeft = Offset(16.95f, -6.85f), size = Size(2.1f, 2.9f))
            }
        }
    }
}

private fun DrawScope.drawAnimatedReindeerSprite(
    anim: AlpineAnimCache,
    bodyLayer: GraphicsLayer,
    invBake: Float,
    x: Float,
    y: Float,
    sc: Float,
    stridePhase: Float,
    isRudolph: Boolean,
    isFarPeer: Boolean,
    t: Float
) {
    val g = sin(stridePhase)
    val g2 = cos(stridePhase)
    val backLegCol = if (isFarPeer) anim.farPeerBackLegColor else anim.nearFarLegColor
    val frontLegCol = if (isFarPeer) anim.farPeerLegColor else anim.nearLegColor

    translate(left = x, top = y + g * 1.05f * sc) {
        scale(scaleX = sc, scaleY = sc, pivot = Offset.Zero) {
            rotate(degrees = (-0.08f + g * 0.055f) * RAD_TO_DEG, pivot = Offset.Zero) {
                // Far-side articulated legs behind torso (zero allocations via reusable Path).
                drawTaperedLimbReusable(
                    anim.limbPath, backLegCol,
                    4.0f, 1.0f, 1.32f,
                    7.4f - g * 1.4f, 3.8f + g2 * 0.8f, 0.66f,
                    4.6f - g * 2.6f, 7.8f + g * 0.8f, 0.32f,
                    withHoof = true
                )
                drawTaperedLimbReusable(
                    anim.limbPath, backLegCol,
                    -5.8f, 0.6f, 1.60f,
                    -8.4f + g * 1.5f, 4.2f - g2 * 0.7f, 0.70f,
                    -12.6f + g * 2.6f, 8.4f - g * 0.8f, 0.32f,
                    withHoof = true
                )

                // Pre-baked GPU caribou torso, mane, head, tail, dual curved antlers, moonlit rim & collar!
                translate(left = -anim.deerOriginX * invBake, top = -anim.deerOriginY * invBake) {
                    scale(scaleX = invBake, scaleY = invBake, pivot = Offset.Zero) {
                        drawLayer(bodyLayer)
                    }
                }

                // Near-side tucked-knee front leg & sweeping hind leg.
                drawTaperedLimbReusable(
                    anim.limbPath, frontLegCol,
                    4.8f, 0.8f, 1.42f,
                    8.8f + g * 1.8f, 2.6f - g * 1.1f, 0.70f,
                    7.4f + g * 3.4f, 6.8f - g * 1.6f, 0.33f,
                    withHoof = true
                )
                drawTaperedLimbReusable(
                    anim.limbPath, frontLegCol,
                    -6.6f, 0.2f, 1.75f,
                    -9.6f - g * 1.4f, 3.2f + g * 0.9f, 0.74f,
                    -14.6f - g * 2.6f, 6.2f + g * 1.4f, 0.33f,
                    withHoof = true
                )

                // Rudolph's atmospheric warm ruby nose beacon.
                if (isRudolph) {
                    val pulse = 0.88f + 0.12f * sin(t * 4.4f)
                    val rudSc = (11.2f * pulse) / UNIT_RADIAL_PX
                    translate(left = 12.5f, top = -6.2f) {
                        scale(scaleX = rudSc, scaleY = rudSc, pivot = Offset.Zero) {
                            drawCircle(brush = anim.rudolphNoseBrush, radius = UNIT_RADIAL_PX, center = Offset.Zero, alpha = pulse)
                        }
                    }
                    drawCircle(color = Color(0xFFFF505A), radius = 0.90f, center = Offset(12.4f, -6.2f))
                    drawCircle(color = Color(0xFFFFF2F0), radius = 0.34f, center = Offset(12.3f, -6.35f))
                }
            }
        }
    }
}

private fun DrawScope.drawTaperedLimbReusable(
    path: Path,
    color: Color,
    x0: Float, y0: Float, w0: Float,
    x1: Float, y1: Float, w1: Float,
    x2: Float, y2: Float, w2: Float,
    withHoof: Boolean
) {
    val ang1 = atan2(y1 - y0, x1 - x0)
    val n1x = -sin(ang1)
    val n1y = cos(ang1)
    val ang2 = atan2(y2 - y1, x2 - x1)
    val n2x = -sin(ang2)
    val n2y = cos(ang2)
    var mx = n1x + n2x
    var my = n1y + n2y
    val ml = hypot(mx, my).let { if (it > 1e-4f) it else 1f }
    mx /= ml
    my /= ml

    path.reset()
    path.moveTo(x0 + n1x * w0, y0 + n1y * w0)
    path.lineTo(x1 + mx * w1, y1 + my * w1)
    path.lineTo(x2 + n2x * w2, y2 + n2y * w2)
    if (withHoof) {
        path.lineTo(x2 + cos(ang2) * (w2 * 2.0f), y2 + sin(ang2) * (w2 * 2.0f) + w2 * 0.45f)
        path.lineTo(x2 - n2x * w2 * 1.4f, y2 - n2y * w2 * 1.4f)
    } else {
        path.lineTo(x2 - n2x * w2, y2 - n2y * w2)
    }
    path.lineTo(x1 - mx * w1 * 0.90f, y1 - my * w1 * 0.90f)
    path.lineTo(x0 - n1x * w0, y0 - n1y * w0)
    path.close()
    drawPath(path, color = color)
}

// -----------------------------------------------------------------------------------------------
// One-Time Baked GPU Sprite Drawers (Father Christmas + Sleigh & Reindeer Body + Antlers)
// -----------------------------------------------------------------------------------------------

private fun DrawScope.drawStaticReindeerBodyAndAntlers(isFarPeer: Boolean, isDark: Boolean) {
    val coatTop = if (isDark) (if (isFarPeer) Color(0xFF2A3F56) else Color(0xFF40312A))
    else (if (isFarPeer) Color(0xFF5D758D) else Color(0xFF4A372C))
    val coatMid = if (isDark) (if (isFarPeer) Color(0xFF1B2B3E) else Color(0xFF1E1817))
    else (if (isFarPeer) Color(0xFF485E74) else Color(0xFF2B201A))
    val coatShadow = if (isDark) (if (isFarPeer) Color(0xFF121E2E) else Color(0xFF0E0D10))
    else (if (isFarPeer) Color(0xFF3B4F62) else Color(0xFF1C1613))
    val rimCol = if (isDark) (if (isFarPeer) Color(0x4DC4DCF6) else Color(0x6BE4F0FF))
    else (if (isFarPeer) Color(0x47FFFFFF) else Color(0x61FFFCF6))

    // Far-side sweeping curved antler
    val farAntler = Path().apply {
        moveTo(8.3f, -8.1f)
        cubicTo(6.6f, -11.4f, 3.8f, -14.0f, 6.2f, -16.8f)
        moveTo(7.8f, -9.6f); quadraticTo(9.4f, -10.4f, 10.2f, -11.4f)
        moveTo(5.3f, -13.1f); quadraticTo(5.2f, -14.8f, 4.4f, -15.8f)
    }
    drawPath(farAntler, color = coatShadow, style = Stroke(width = 0.52f, cap = StrokeCap.Round))

    // Sculpted caribou torso, arched neck, winter mane & broad muzzle
    val torsoPath = Path().apply {
        moveTo(-8.6f, -0.8f)
        cubicTo(-5.6f, -3.1f, -0.8f, -2.5f, 3.4f, -3.4f)
        cubicTo(5.6f, -4.5f, 6.8f, -6.9f, 8.0f, -8.4f)
        lineTo(10.0f, -8.2f)
        lineTo(12.3f, -6.9f)
        quadraticTo(12.8f, -6.1f, 11.8f, -5.6f)
        lineTo(9.5f, -5.8f)
        quadraticTo(8.6f, -5.2f, 8.4f, -4.2f)
        cubicTo(8.5f, -2.1f, 7.8f, 0.2f, 5.8f, 1.8f)
        cubicTo(3.0f, 2.6f, -0.4f, 1.4f, -3.1f, 1.3f)
        cubicTo(-5.6f, 1.8f, -8.0f, 1.4f, -8.6f, -0.8f)
        close()
    }
    drawPath(
        torsoPath,
        brush = Brush.linearGradient(
            colorStops = arrayOf(0.0f to coatTop, 0.55f to coatMid, 1.0f to coatShadow),
            start = Offset(-4f, -9f),
            end = Offset(4f, 4f)
        )
    )

    if (!isFarPeer) {
        val manePath = Path().apply {
            moveTo(8.2f, -4.8f)
            cubicTo(8.4f, -2.4f, 7.6f, -0.2f, 5.8f, 1.3f)
            quadraticTo(6.2f, -1.6f, 7.0f, -4.4f)
            close()
        }
        drawPath(manePath, color = if (isDark) Color(0x3DDAE0E8) else Color(0x57E8E0D4))
    }

    // Lifted tail & laid-back ear
    val tailPath = Path().apply {
        moveTo(-8.3f, -1.0f); quadraticTo(-10.2f, -2.4f, -10.5f, -1.2f); quadraticTo(-9.8f, -0.2f, -8.2f, -0.1f); close()
    }
    val earPath = Path().apply {
        moveTo(7.7f, -8.1f); quadraticTo(6.1f, -9.9f, 5.8f, -9.7f); quadraticTo(6.4f, -8.3f, 7.5f, -7.6f); close()
    }
    drawPath(tailPath, color = coatMid)
    drawPath(earPath, color = coatMid)

    // Near-side sweeping organic crescent caribou antlers
    val mainAntler = Path().apply {
        moveTo(7.9f, -8.3f)
        cubicTo(6.0f, -11.4f, 2.2f, -13.6f, 4.6f, -17.4f)
    }
    drawPath(mainAntler, color = coatTop, style = Stroke(width = 0.72f, cap = StrokeCap.Round, join = StrokeJoin.Round))

    val tines = Path().apply {
        moveTo(7.4f, -9.4f); quadraticTo(9.4f, -10.6f, 10.7f, -10.8f)
        moveTo(9.2f, -10.3f); quadraticTo(10.0f, -11.2f, 10.4f, -12.0f)
        moveTo(5.6f, -11.6f); quadraticTo(7.0f, -12.8f, 7.6f, -14.2f)
        moveTo(4.0f, -13.8f); quadraticTo(3.0f, -15.4f, 2.0f, -16.4f)
        moveTo(4.0f, -15.2f); quadraticTo(5.4f, -16.2f, 6.2f, -17.2f)
        moveTo(4.6f, -17.4f); quadraticTo(5.6f, -18.2f, 6.4f, -18.6f)
    }
    drawPath(tines, color = coatTop, style = Stroke(width = 0.48f, cap = StrokeCap.Round, join = StrokeJoin.Round))

    // Moonlit dorsal rim
    val rimPath = Path().apply {
        moveTo(-8.0f, -1.0f)
        cubicTo(-5.2f, -2.9f, -0.6f, -2.5f, 3.4f, -3.4f)
        cubicTo(5.6f, -4.5f, 6.8f, -6.9f, 8.0f, -8.3f)
    }
    drawPath(rimPath, color = rimCol, style = Stroke(width = if (isFarPeer) 0.34f else 0.46f, cap = StrokeCap.Round))

    // Crimson leather collar + tiny brass bell on near deer
    if (!isFarPeer) {
        val collarPath = Path().apply {
            moveTo(4.5f, -3.0f); quadraticTo(6.3f, -1.0f, 6.0f, 1.4f)
        }
        drawPath(collarPath, color = if (isDark) Color(0xD1881E22) else Color(0xCC7A161C), style = Stroke(width = 0.92f, cap = StrokeCap.Round))
        drawCircle(color = if (isDark) Color(0xFFF4CF74) else Color(0xFFC68B1C), radius = 0.60f, center = Offset(6.3f, -0.4f))
    }
}

private fun DrawScope.drawStaticFatherChristmasSleigh(isDark: Boolean) {
    val woodDark = if (isDark) Color(0xFF140B0D) else Color(0xFF2A1617)
    val woodMid = if (isDark) Color(0xFF3F1017) else Color(0xFF5B141C)
    val woodLit = if (isDark) Color(0xFF6E1C24) else Color(0xFF7B1D27)
    val brass = if (isDark) Color(0xFFE4BC5E) else Color(0xFFA67820)
    val brassHi = if (isDark) Color(0xFFFFF2C8) else Color(0xFFE2BE68)

    // Far runner (3/4 perspective depth)
    val farRunner = Path().apply {
        moveTo(-22f, 4.4f); lineTo(15f, 4.4f); cubicTo(21.5f, 4.4f, 24.5f, 0.2f, 21.8f, -2.5f)
    }
    drawPath(farRunner, color = if (isDark) Color(0x7082704A) else Color(0x6B54442E), style = Stroke(width = 1.05f, cap = StrokeCap.Round))

    // Slumped weathered canvas toy sack + muted wrapped parcel
    val sackPath = Path().apply {
        moveTo(-22.2f, -3.4f)
        cubicTo(-24.4f, -8.0f, -21.0f, -13.2f, -15.6f, -13.6f)
        cubicTo(-13.8f, -13.8f, -12.6f, -15.0f, -11.2f, -14.7f)
        cubicTo(-10.0f, -14.0f, -10.6f, -12.3f, -9.0f, -11.4f)
        cubicTo(-5.8f, -9.6f, -5.0f, -5.0f, -6.5f, -1.8f)
        lineTo(-21.2f, -1.5f)
        close()
    }
    drawPath(
        sackPath,
        brush = Brush.radialGradient(
            colorStops = if (isDark) arrayOf(0.0f to Color(0xFF644C3B), 0.55f to Color(0xFF30221A), 1.0f to Color(0xFF160F0C))
            else arrayOf(0.0f to Color(0xFF886A52), 0.60f to Color(0xFF564030), 1.0f to Color(0xFF33241B)),
            center = Offset(-16f, -9.5f),
            radius = 12f
        )
    )
    translate(left = -15.5f, top = -13.8f) {
        rotate(degrees = -12.6f, pivot = Offset.Zero) {
            drawRect(color = if (isDark) Color(0xFF183C28) else Color(0xFF1E4C32), topLeft = Offset(-2.2f, -2.6f), size = Size(4.4f, 3.2f))
            drawRect(color = if (isDark) Color(0xFFC99C44) else Color(0xFFB88A30), topLeft = Offset(-0.4f, -2.6f), size = Size(0.8f, 3.2f))
        }
    }
    val tiePath = Path().apply { moveTo(-13.6f, -13.4f); quadraticTo(-11.8f, -12.8f, -10.4f, -13.7f) }
    drawPath(tiePath, color = if (isDark) Color(0x70E0C694) else Color(0x85DAC094), style = Stroke(width = 0.68f, cap = StrokeCap.Round))

    // Billowing winter crimson cloak streaming back in the night air
    val cloakPath = Path().apply {
        moveTo(-4.0f, -12.8f)
        cubicTo(-9.2f, -11.6f, -13.2f, -9.8f, -15.6f, -7.8f)
        quadraticTo(-11.2f, -5.6f, -7.8f, -1.2f)
        lineTo(-4.0f, -1.2f)
        close()
    }
    drawPath(
        cloakPath,
        brush = Brush.linearGradient(
            colorStops = if (isDark) arrayOf(0.0f to Color(0xFF1F060C), 0.55f to Color(0xFF4E0F18), 1.0f to Color(0xFF781822))
            else arrayOf(0.0f to Color(0xFF3A0B12), 0.55f to Color(0xFF6D141F), 1.0f to Color(0xFF8A1A26)),
            start = Offset(-15f, -11f),
            end = Offset(2f, -2f)
        )
    )

    // Dignified seated greatcoat torso
    val coatPath = Path().apply {
        moveTo(-7.2f, -1.2f)
        cubicTo(-8.2f, -5.6f, -6.6f, -11.4f, -3.0f, -13.4f)
        cubicTo(-0.6f, -13.8f, 1.8f, -13.0f, 3.2f, -11.0f)
        cubicTo(4.8f, -8.6f, 5.0f, -4.8f, 4.0f, -1.2f)
        close()
    }
    drawPath(
        coatPath,
        brush = Brush.linearGradient(
            colorStops = if (isDark) arrayOf(0.0f to Color(0xFF2C0A10), 0.45f to Color(0xFF5E131C), 0.82f to Color(0xFF8C1E28), 1.0f to Color(0xFFB23A30))
            else arrayOf(0.0f to Color(0xFF4A0F17), 0.50f to Color(0xFF781722), 1.0f to Color(0xFF9E2230)),
            start = Offset(-7f, -14f),
            end = Offset(6f, -1f)
        )
    )
    val beltPath = Path().apply { moveTo(-5.6f, -3.2f); quadraticTo(-0.4f, -2.4f, 4.0f, -3.0f) }
    drawPath(beltPath, color = Color(0x9E140A08), style = Stroke(width = 1.3f, cap = StrokeCap.Round))
    drawRect(color = brass, topLeft = Offset(0.8f, -3.7f), size = Size(1.5f, 1.5f))

    // Arctic-fox fur mantle collar
    val mantlePath = Path().apply {
        moveTo(-5.8f, -10.8f)
        cubicTo(-4.4f, -13.4f, -1.2f, -14.0f, 2.6f, -12.0f)
        quadraticTo(3.2f, -10.6f, 1.2f, -10.0f)
        quadraticTo(-0.8f, -9.4f, -2.4f, -10.0f)
        quadraticTo(-4.4f, -9.2f, -5.8f, -10.8f)
        close()
    }
    drawPath(
        mantlePath,
        brush = Brush.linearGradient(
            colorStops = if (isDark) arrayOf(0.0f to Color(0xFF5E6B7E), 0.52f to Color(0xFFB0BAC6), 1.0f to Color(0xFFF5E6CC))
            else arrayOf(0.0f to Color(0xFFA4B0BA), 0.52f to Color(0xFFD8DFE6), 1.0f to Color(0xFFFFF6E8)),
            start = Offset(-6f, -13.5f),
            end = Offset(4f, -8.5f)
        )
    )

    // Outstretched driving arm + fur cuff + leather gauntlet gripping reins
    val armPath = Path().apply {
        moveTo(-0.8f, -10.2f); quadraticTo(2.0f, -6.6f, 4.8f, -7.0f)
        lineTo(8.0f, -8.4f); lineTo(7.9f, -7.0f)
        quadraticTo(4.2f, -5.2f, -1.4f, -8.2f); close()
    }
    drawPath(armPath, color = if (isDark) Color(0xFF741721) else Color(0xFF861A25))
    drawCenteredOval(7.9f, -7.7f, 0.85f, 1.15f, if (isDark) Color(0xFFE6D6BC) else Color(0xFFF4ECE0), rotDeg = 8.6f)
    drawCenteredOval(9.2f, -7.85f, 1.25f, 0.92f, if (isDark) Color(0xFF1A110E) else Color(0xFF2A1D18), rotDeg = -5.7f)

    // Sculpted lantern-lit human profile
    val facePath = Path().apply {
        moveTo(-1.0f, -15.6f); quadraticTo(1.5f, -16.4f, 2.5f, -15.0f)
        lineTo(3.5f, -14.1f); quadraticTo(3.0f, -13.5f, 2.5f, -13.3f)
        lineTo(-0.8f, -13.0f); close()
    }
    drawPath(
        facePath,
        brush = Brush.linearGradient(
            colorStops = if (isDark) arrayOf(0.0f to Color(0xFF543022), 0.55f to Color(0xFF9E6648), 1.0f to Color(0xFFE0A67A))
            else arrayOf(0.0f to Color(0xFF82523C), 0.55f to Color(0xFFBA8060), 1.0f to Color(0xFFE4B28E)),
            start = Offset(-1.0f, -15.6f),
            end = Offset(3.6f, -13.6f)
        )
    )
    drawCenteredOval(1.9f, -14.8f, 0.55f, 0.25f, Color(0x94220E08), rotDeg = 5.7f)
    val browPath = Path().apply { moveTo(1.4f, -15.2f); quadraticTo(2.0f, -15.4f, 2.5f, -15.1f) }
    drawPath(browPath, color = if (isDark) Color(0xFFE8DDD0) else Color(0xFFF6F2EC), style = Stroke(width = 0.45f, cap = StrokeCap.Round))

    // Cascading windswept silver-white beard
    val beardPath = Path().apply {
        moveTo(3.0f, -13.5f)
        cubicTo(4.2f, -12.6f, 3.8f, -10.8f, 2.2f, -9.2f)
        quadraticTo(0.8f, -7.8f, -0.8f, -8.5f)
        quadraticTo(-2.2f, -8.8f, -3.8f, -9.6f)
        quadraticTo(-1.8f, -11.2f, -1.0f, -13.8f)
        close()
    }
    drawPath(
        beardPath,
        brush = Brush.linearGradient(
            colorStops = if (isDark) arrayOf(0.0f to Color(0xFF6B7A8C), 0.50f to Color(0xFFB8C2CE), 1.0f to Color(0xFFF7EAD2))
            else arrayOf(0.0f to Color(0xFFA2ACB6), 0.55f to Color(0xFFD8DFE6), 1.0f to Color(0xFFFFF8EC)),
            start = Offset(-3.2f, -9.0f),
            end = Offset(4.0f, -13.5f)
        )
    )

    // Plush draped Nordic velvet cap + fur brow cuff + tassel
    val hatPath = Path().apply {
        moveTo(2.6f, -15.6f)
        cubicTo(2.0f, -19.0f, -2.0f, -19.6f, -5.2f, -17.4f)
        cubicTo(-7.2f, -16.0f, -8.8f, -14.2f, -9.8f, -13.0f)
        quadraticTo(-6.6f, -13.2f, -2.2f, -15.4f)
        close()
    }
    drawPath(
        hatPath,
        brush = Brush.linearGradient(
            colorStops = if (isDark) arrayOf(0.0f to Color(0xFF360B11), 0.65f to Color(0xFF721520), 1.0f to Color(0xFF9B242C))
            else arrayOf(0.0f to Color(0xFF521018), 0.65f to Color(0xFF861924), 1.0f to Color(0xFFA8222F)),
            start = Offset(-9f, -18f),
            end = Offset(2.8f, -15f)
        )
    )
    val cuffPath = Path().apply {
        moveTo(-2.2f, -15.5f); quadraticTo(0.4f, -16.5f, 3.0f, -15.5f)
        quadraticTo(2.9f, -14.5f, 2.2f, -14.5f); quadraticTo(0.2f, -15.3f, -1.9f, -14.6f); close()
    }
    drawPath(
        cuffPath,
        brush = Brush.horizontalGradient(
            colors = if (isDark) listOf(Color(0xFF707F92), Color(0xFFF5E6CC)) else listOf(Color(0xFFB0BAC2), Color(0xFFFFF8EC)),
            startX = -2.4f,
            endX = 3.0f
        )
    )
    drawCenteredOval(-10.0f, -12.7f, 1.1f, 0.95f, if (isDark) Color(0xFF98A6B6) else Color(0xFFDCE2E8), rotDeg = 14.3f)

    // Carved Baroque coach sleigh body + filigree scrollwork
    val innerSleigh = Path().apply {
        moveTo(-20.5f, -6.2f); quadraticTo(-12.0f, -4.5f, 11.0f, -4.8f)
        lineTo(10.0f, 2.0f); lineTo(-16.0f, 2.0f); close()
    }
    drawPath(innerSleigh, color = woodDark)

    val sleighBody = Path().apply {
        moveTo(-22.2f, -7.2f)
        cubicTo(-21.2f, -1.2f, -17.8f, 2.8f, -12.6f, 3.0f)
        lineTo(12.2f, 3.0f)
        cubicTo(17.8f, 3.0f, 19.6f, -2.8f, 16.4f, -7.4f)
        cubicTo(14.8f, -8.2f, 13.4f, -7.6f, 12.8f, -6.4f)
        cubicTo(10.6f, -4.4f, 7.2f, -2.4f, 2.6f, -2.2f)
        cubicTo(-5.8f, -1.9f, -12.5f, -3.2f, -17.8f, -5.8f)
        quadraticTo(-20.4f, -7.0f, -22.2f, -7.2f)
        close()
    }
    drawPath(
        sleighBody,
        brush = Brush.linearGradient(
            colorStops = arrayOf(
                0.0f to woodDark,
                0.45f to woodMid,
                0.85f to woodLit,
                1.0f to (if (isDark) Color(0xFF922E26) else Color(0xFF9A252E))
            ),
            start = Offset(-22f, -7f),
            end = Offset(17f, 3f)
        )
    )
    drawPath(sleighBody, color = brass, style = Stroke(width = 1.02f, join = StrokeJoin.Round))

    val filigree = Path().apply {
        moveTo(-17.0f, 0.2f)
        cubicTo(-9.0f, 1.4f, -3.0f, -0.6f, 3.5f, 0.4f)
        cubicTo(8.5f, 1.2f, 12.5f, -0.4f, 14.8f, -3.2f)
    }
    drawPath(filigree, color = if (isDark) Color(0x94F4D482) else Color(0x8FC49430), style = Stroke(width = 0.60f, cap = StrokeCap.Round))

    // Forged wrought-iron & burnished-brass S-scroll runners + stanchions + prow lantern housing
    val runner = Path().apply {
        moveTo(-24.2f, 3.6f); quadraticTo(-25.6f, 6.2f, -21.5f, 6.4f)
        lineTo(14.8f, 6.4f)
        cubicTo(22.4f, 6.4f, 25.4f, 1.4f, 22.0f, -1.8f)
        quadraticTo(20.0f, -3.2f, 18.6f, -1.4f)
    }
    drawPath(runner, color = brass, style = Stroke(width = 1.32f, cap = StrokeCap.Round))

    val struts = Path().apply {
        moveTo(-15.5f, 6.2f); quadraticTo(-14.2f, 4.2f, -14.8f, 2.6f)
        moveTo(-3.5f, 6.2f); quadraticTo(-2.5f, 4.4f, -3.0f, 2.8f)
        moveTo(8.5f, 6.2f); quadraticTo(9.8f, 4.2f, 10.6f, 2.4f)
    }
    drawPath(struts, color = brass, style = Stroke(width = 1.02f, cap = StrokeCap.Round))

    val glint = Path().apply { moveTo(15.2f, 5.9f); cubicTo(21.4f, 5.8f, 24.4f, 1.6f, 21.8f, -1.4f) }
    drawPath(glint, color = brassHi, style = Stroke(width = 0.46f, cap = StrokeCap.Round))

    val bracket = Path().apply { moveTo(16.0f, -6.5f); lineTo(18.0f, -6.8f); lineTo(18.0f, -6.6f) }
    drawPath(bracket, color = woodDark, style = Stroke(width = 0.7f, cap = StrokeCap.Round))
    val lanCap = Path().apply { moveTo(16.6f, -6.6f); lineTo(18.0f, -7.7f); lineTo(19.4f, -6.6f); close() }
    drawPath(lanCap, color = woodDark)
}

// -----------------------------------------------------------------------------------------------
// One-Time Baked GPU Static Alpine Backdrop (Sky, Aurora, Stars, Moon, Mountains, Spruces, Cottage, Snowman)
// -----------------------------------------------------------------------------------------------

private fun DrawScope.drawStaticAlpineBackdrop(
    w: Float,
    h: Float,
    u: Float,
    isDark: Boolean,
    moonX: Float,
    moonY: Float,
    moonR: Float,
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
    eave: Float,
    chimX: Float,
    chimTopY: Float,
    winX: Float,
    winY: Float,
    winW: Float,
    winH: Float,
    swX: Float,
    swY: Float,
    swW: Float,
    swH: Float,
    doorX: Float,
    doorY: Float,
    doorW: Float,
    doorH: Float,
    eaveBulbX: FloatArray,
    eaveBulbY: FloatArray
) {
    // 1. Deep Alpine Midnight Sapphire (dark) / Crisp Sunlit Winter Alpenglow (light) sky + aurora + starfield.
    drawRect(
        brush = Brush.verticalGradient(
            colorStops = if (isDark) {
                arrayOf(
                    0.00f to Color(0xFF040915),
                    0.32f to Color(0xFF08152A),
                    0.62f to Color(0xFF122845),
                    0.84f to Color(0xFF1B3858),
                    1.00f to Color(0xFF0D1C2E)
                )
            } else {
                arrayOf(
                    0.00f to Color(0xFF5E8AB8),
                    0.34f to Color(0xFF8BB2D6),
                    0.62f to Color(0xFFC8DDEC),
                    0.82f to Color(0xFFEDE7DF),
                    1.00f to Color(0xFFDCE7F0)
                )
            },
            startY = 0f,
            endY = h
        )
    )

    if (isDark) {
        // Silky continuous Northern Lights curtains (baked once into GPU static texture!).
        drawStaticAuroraCurtain(w, h, 0.04f, 0.56f, 0.28f, 0.28f, Color(0xFF22E09E), Color(0xFF34A2E8), 0.2f, 0.14f)
        drawStaticAuroraCurtain(w, h, 0.34f, 0.94f, 0.24f, 0.24f, Color(0xFF2ED6A8), Color(0xFF6260E2), 2.1f, 0.10f)

        // 58 fine astronomical blackbody background stars (magnitude hierarchy & zenith density).
        val starCols = arrayOf(
            Color(0xFFCCE4FF),
            Color(0xFFF8FAFF),
            Color(0xFFFFF0D0),
            Color(0xFFFFDAB2),
            Color(0xFFE2F0FF)
        )
        for (s in 0 until 58) {
            val sx = halton(s + 13, 2) * w
            val sy = halton(s + 13, 3).pow(1.18f) * h * 0.54f
            val distMoon = hypot(sx - moonX, sy - moonY)
            if (distMoon < moonR * 1.45f) continue
            val moonFade = ((distMoon - moonR * 1.45f) / (moonR * 2.8f)).coerceIn(0.18f, 1f)
            val horizonFade = (1f - sy / (h * 0.58f)).coerceAtLeast(0.12f)
            val mag = halton(s + 13, 5)
            val r = (0.36f + mag.pow(2.2f) * 0.85f) * u
            val a = ((0.28f + mag * 0.64f) * horizonFade * moonFade).coerceIn(0f, 1f)
            drawCircle(color = starCols[s % starCols.size].copy(alpha = a), radius = r.coerceAtLeast(0.5f), center = Offset(sx, sy))
        }
    } else {
        // Soft sunlit winter cirrus clouds in Light mode.
        val cwFx = floatArrayOf(0.22f, 0.52f, 0.82f, 0.36f)
        val cwFy = floatArrayOf(0.16f, 0.12f, 0.20f, 0.28f)
        val cwRw = floatArrayOf(0.24f, 0.28f, 0.22f, 0.20f)
        val cwRh = floatArrayOf(0.032f, 0.026f, 0.030f, 0.024f)
        val cwA = floatArrayOf(0.34f, 0.28f, 0.30f, 0.24f)
        for (i in cwFx.indices) {
            drawSoftEllipticalGlow(
                cx = w * cwFx[i], cy = h * cwFy[i], rx = w * cwRw[i], ry = h * cwRh[i], rotDeg = -2.3f,
                innerColor = Color(0xFFFFFDF8).copy(alpha = cwA[i]),
                midColor = Color(0xFFF4F8FC).copy(alpha = cwA[i] * 0.42f)
            )
        }
    }

    // 2. Dark mode: photorealistic 3D winter full moon; Light mode: crisp luminous low Nordic winter sun (never a daytime moon!).
    if (isDark) {
        drawPhotorealisticMoon(moonX, moonY, moonR)
    } else {
        drawNordicWinterSun(moonX, moonY, moonR)
    }

    // 3. Sculpted 2-layer Alpine mountain massif (jagged ridges, lit snow slopes, granite cliffs & couloirs).
    drawAlpineMountainRange(w, h, u, isDark)

    // 4. Continuous misty alpine valley timberline + fog veil.
    drawDistantTimberline(w, h, isDark)

    // 5. Rolling moonlit sapphire-silver / crisp sunlit alpine snowdrifts.
    val backHillPath = Path().apply {
        moveTo(0f, h); lineTo(0f, h * 0.71f)
        cubicTo(w * 0.28f, h * 0.63f, w * 0.55f, h * 0.69f, w, h * 0.64f)
        lineTo(w, h); close()
    }
    drawPath(
        backHillPath,
        brush = Brush.verticalGradient(
            colors = if (isDark) listOf(Color(0xFF365274), Color(0xFF1B2E46)) else listOf(Color(0xFFF5FAFD), Color(0xFFD2E2EE)),
            startY = h * 0.63f,
            endY = h * 0.84f
        )
    )

    val hillPath = Path().apply {
        moveTo(0f, h); lineTo(0f, h * 0.74f)
        cubicTo(w * 0.20f, h * 0.66f, w * 0.44f, h * 0.70f, w * 0.66f, h * 0.73f)
        cubicTo(w * 0.84f, h * 0.76f, w * 0.93f, h * 0.69f, w, h * 0.68f)
        lineTo(w, h); close()
    }
    drawPath(
        hillPath,
        brush = Brush.verticalGradient(
            colorStops = if (isDark) {
                arrayOf(0.0f to Color(0xFF44658A), 0.36f to Color(0xFF233A56), 0.75f to Color(0xFF132236), 1.0f to Color(0xFF091220))
            } else {
                arrayOf(0.0f to Color.White, 0.52f to Color(0xFFEBF3FA), 1.0f to Color(0xFFCADBE9))
            },
            startY = h * 0.66f,
            endY = h
        )
    )
    val browPath = Path().apply {
        moveTo(0f, h * 0.74f)
        cubicTo(w * 0.20f, h * 0.66f, w * 0.44f, h * 0.70f, w * 0.66f, h * 0.73f)
        cubicTo(w * 0.84f, h * 0.76f, w * 0.93f, h * 0.69f, w, h * 0.68f)
    }
    drawPath(browPath, color = if (isDark) Color(0x57CEE8FF) else Color(0xE6FFFFFF), style = Stroke(width = 1.1f * u))

    // Winding snow footpath to Helical Tree + subtle snow footprints curving to Snowman.
    val footPath = Path().apply {
        moveTo(fRight - frontW * 0.22f, cabBaseY)
        quadraticTo(cabCx + frontW * 0.52f, cabBaseY + 9f * u, w * 0.72f, cabBaseY + 11f * u)
        quadraticTo(cabCx + frontW * 0.45f, cabBaseY + 15f * u, fRight - frontW * 0.38f, cabBaseY + 2f * u)
        close()
    }
    drawPath(footPath, color = if (isDark) Color(0x29FFD68C) else Color(0x3D82A2BC))

    val footprintCol = if (isDark) Color(0x660C182A) else Color(0x526C8CA8)
    for (fp in 0 until 6) {
        val f = fp / 5f
        val fx = (fRight - frontW * 0.28f) * (1f - f) + (w * 0.34f) * f
        val fy = (cabBaseY + 4f * u) * (1f - f) + (h * 0.91f) * f + sin(f * PI.toFloat()) * 5f * u + (if (fp % 2 == 0) -1.4f else 1.4f) * u
        drawCenteredOval(fx, fy, 2.1f * u, 1.05f * u, footprintCol, rotDeg = -8.6f)
    }

    // 6. Architectural Nordic cedar log cottage (stone chimney, 4-pane side window, rounded logs,
    //    3-pane picture window + cozy room + curtains + 7-tier indoor spruce + 3D gifts, pine wreath, icicles & eave wire).
    drawStaticNordicCottage(
        u = u, isDark = isDark,
        frontW = frontW, sideW = sideW, wallH = wallH, roofH = roofH,
        fLeft = fLeft, fRight = fRight, sRight = sRight,
        wallTop = wallTop, cabBaseY = cabBaseY, ridgeX = ridgeX, ridgeY = ridgeY,
        eave = eave, chimX = chimX, chimTopY = chimTopY,
        winX = winX, winY = winY, winW = winW, winH = winH,
        swX = swX, swY = swY, swW = swW, swH = swH,
        doorX = doorX, doorY = doorY, doorW = doorW, doorH = doorH,
        eaveBulbX = eaveBulbX, eaveBulbY = eaveBulbY
    )

    // 7. 5 Hero 15-layer asymmetrical snow-laden Norway spruces framing the snowy clearing!
    drawRealisticAlpineSpruce(w * 0.06f, h * 0.89f, h * 0.45f, u, isDark, warmSide = 0, seed = 1.4f, depthFade = 0.86f)
    drawRealisticAlpineSpruce(w * 0.22f, h * 0.84f, h * 0.34f, u, isDark, warmSide = 1, seed = 3.1f, depthFade = 0.84f)
    drawRealisticAlpineSpruce(w * 0.14f, h * 0.95f, h * 0.57f, u, isDark, warmSide = 1, seed = 2.2f, depthFade = 1.00f)
    drawRealisticAlpineSpruce(w * 0.96f, h * 0.87f, h * 0.38f, u, isDark, warmSide = 0, seed = 5.2f, depthFade = 0.86f)
    drawRealisticAlpineSpruce(w * 0.89f, h * 0.94f, h * 0.53f, u, isDark, warmSide = -1, seed = 4.3f, depthFade = 1.00f)

    // 8. 10/10 Hand-packed sculpted Snowman catching warm hearth firelight bounce from the cottage!
    drawRealisticSnowman(w * 0.31f, h * 0.91f, minOf(58f * u, h * 0.24f), isDark)
}

private fun DrawScope.drawStaticAuroraCurtain(
    w: Float, h: Float,
    x0Frac: Float, x1Frac: Float, yBaseFrac: Float, hCurtFrac: Float,
    colLo: Color, colHi: Color, ph: Float, amp: Float
) {
    val segs = 28
    val spanW = (x1Frac - x0Frac) * w
    val sliceW = spanW / (segs - 1)
    for (st in 0 until segs) {
        val f = st / (segs - 1f)
        val env = sin(f * PI.toFloat()).coerceAtLeast(0f).pow(1.35f)
        val wave = sin(f * 5.2f + 1.8f + ph) * h * 0.038f + cos(f * 9.0f - 1.2f + ph) * h * 0.016f
        val sx = x0Frac * w + f * spanW
        val syBot = h * yBaseFrac + wave
        val syTop = (syBot - h * hCurtFrac * (0.72f + 0.38f * sin(f * 7.5f + 2.2f + ph))).coerceAtLeast(0f)
        val shimmer = 0.72f + 0.28f * sin(f * 11.0f + 3.0f + ph)
        val a = (amp * env * shimmer).coerceIn(0f, 1f)
        val rx = (sliceW * 1.75f).coerceAtLeast(1f)
        val ry = ((syBot - syTop) * 0.56f).coerceAtLeast(1f)
        val cy = (syTop + syBot) * 0.5f
        val brush = Brush.linearGradient(
            colorStops = arrayOf(
                0.00f to Color.Transparent,
                0.18f to colLo.copy(alpha = (a * 1.15f).coerceIn(0f, 1f)),
                0.58f to colHi.copy(alpha = (a * 0.44f).coerceIn(0f, 1f)),
                1.00f to Color.Transparent
            ),
            start = Offset(sx, syBot),
            end = Offset(sx - sliceW * 1.4f, syTop)
        )
        rotate(degrees = -8.0f, pivot = Offset(sx, cy)) {
            drawOval(brush = brush, topLeft = Offset(sx - rx, cy - ry), size = Size(rx * 2f, ry * 2f))
        }
    }
}

private fun DrawScope.drawNordicWinterSun(sx: Float, sy: Float, sr: Float) {
    // 1. Wide luminous alpine winter sun-scatter glow warming the crisp blue winter sky.
    val wideR = (sr * 6.4f).coerceAtLeast(1f)
    drawCircle(
        brush = Brush.radialGradient(
            colorStops = arrayOf(
                0.00f to Color(0x66FFFDF4),
                0.24f to Color(0x3DFFF2CE),
                0.56f to Color(0x17FFE8B8),
                1.00f to Color.Transparent
            ),
            center = Offset(sx, sy),
            radius = wideR
        ),
        radius = wideR,
        center = Offset(sx, sy)
    )
    // 2. Inner warm-champagne solar corona.
    val coronaR = (sr * 2.6f).coerceAtLeast(1f)
    drawCircle(
        brush = Brush.radialGradient(
            colorStops = arrayOf(
                0.00f to Color(0xF5FFFFFF),
                0.36f to Color(0xBDFFF6DC),
                0.72f to Color(0x3DFFE5A8),
                1.00f to Color.Transparent
            ),
            center = Offset(sx, sy),
            radius = coronaR
        ),
        radius = coronaR,
        center = Offset(sx, sy)
    )
    // 3. Soft brilliant solar disk (clean atmospheric bloom, never a harsh flat circle).
    val coreR = (sr * 0.88f).coerceAtLeast(1f)
    drawCircle(
        brush = Brush.radialGradient(
            colorStops = arrayOf(
                0.00f to Color.White,
                0.68f to Color(0xFAFFFDF2),
                1.00f to Color(0x88FFF4D2)
            ),
            center = Offset(sx, sy),
            radius = coreR
        ),
        radius = coreR,
        center = Offset(sx, sy)
    )
    // 4. Sunlit ivory cirrus wisps catching golden edge light below the winter sun.
    val cldOx = floatArrayOf(-1.05f, 0.65f, 1.55f)
    val cldOy = floatArrayOf(0.76f, 0.90f, 0.64f)
    val cldRw = floatArrayOf(2.2f, 2.5f, 1.8f)
    val cldRh = floatArrayOf(0.18f, 0.22f, 0.14f)
    val cldRot = floatArrayOf(-3.2f, -1.6f, -4.4f)
    val cldA = floatArrayOf(0.36f, 0.42f, 0.28f)
    for (i in cldOx.indices) {
        drawSoftEllipticalGlow(
            cx = sx + cldOx[i] * sr, cy = sy + cldOy[i] * sr,
            rx = cldRw[i] * sr, ry = cldRh[i] * sr, rotDeg = cldRot[i],
            innerColor = Color(0xFFFFFDF8).copy(alpha = cldA[i]),
            midColor = Color(0xFFF6F9FD).copy(alpha = cldA[i] * 0.44f)
        )
    }
}

private fun DrawScope.drawPhotorealisticMoon(mx: Float, my: Float, mr: Float) {
    // 1. Atmospheric 22-degree winter ice-crystal moon glow.
    val haloR = (mr * 4.8f).coerceAtLeast(1f)
    drawCircle(
        brush = Brush.radialGradient(
            colorStops = arrayOf(
                0.0f to Color(0x57DEEEFF),
                0.22f to Color(0x299CC6F4),
                0.52f to Color(0x0F5C90D4),
                1.0f to Color.Transparent
            ),
            center = Offset(mx, my),
            radius = haloR
        ),
        radius = haloR,
        center = Offset(mx, my)
    )

    val moonClip = Path().apply { addOval(Rect(mx - mr, my - mr, mx + mr, my + mr)) }
    clipPath(moonClip) {
        // 2. Spherical silver-pearl lunar albedo with limb darkening.
        drawCircle(
            brush = Brush.radialGradient(
                colorStops = arrayOf(
                    0.0f to Color.White,
                    0.52f to Color(0xFFF1F2EE),
                    0.84f to Color(0xFFD5DAE0),
                    1.0f to Color(0xFF9EA9B8)
                ),
                center = Offset(mx - mr * 0.24f, my - mr * 0.22f),
                radius = (mr * 1.24f).coerceAtLeast(1f)
            ),
            radius = mr,
            center = Offset(mx, my)
        )

        // 3. Real lunar basaltic maria (Imbrium, Procellarum, Serenitatis, Tranquillitatis, Fecunditatis, Crisium, Nubium).
        val mareBase = Color(0xFF767E8A)
        val ox = floatArrayOf(-0.26f, -0.44f, 0.14f, 0.28f, 0.42f, 0.60f, -0.18f)
        val oy = floatArrayOf(-0.24f, 0.04f, -0.24f, 0.02f, 0.22f, -0.14f, 0.32f)
        val rx = floatArrayOf(0.34f, 0.30f, 0.22f, 0.26f, 0.18f, 0.13f, 0.22f)
        val ry = floatArrayOf(0.28f, 0.38f, 0.20f, 0.22f, 0.20f, 0.16f, 0.16f)
        val rot = floatArrayOf(-14.3f, 10.3f, 5.7f, -17.2f, 20.0f, 6.9f, 11.5f)
        val ma = floatArrayOf(0.28f, 0.24f, 0.26f, 0.28f, 0.22f, 0.30f, 0.18f)
        for (i in ox.indices) {
            val a = ma[i]
            drawSoftEllipticalGlow(
                cx = mx + ox[i] * mr, cy = my + oy[i] * mr,
                rx = rx[i] * mr, ry = ry[i] * mr, rotDeg = rot[i],
                innerColor = mareBase.copy(alpha = a),
                midColor = mareBase.copy(alpha = a * 0.58f)
            )
        }

        // Bright Tycho highland highlight
        val tyCenter = Offset(mx - mr * 0.12f, my + mr * 0.58f)
        val tyR = (mr * 0.32f).coerceAtLeast(1f)
        drawCircle(
            brush = Brush.radialGradient(
                colorStops = arrayOf(
                    0.0f to Color.White.copy(alpha = 0.50f),
                    0.4f to Color.White.copy(alpha = 0.14f),
                    1.0f to Color.Transparent
                ),
                center = tyCenter,
                radius = tyR
            ),
            radius = tyR,
            center = tyCenter
        )

        // Spherical edge shading
        drawCircle(
            brush = Brush.radialGradient(
                colorStops = arrayOf(
                    0.0f to Color.Transparent,
                    0.82f to Color(0x0A121E30),
                    1.0f to Color(0x570C182A)
                ),
                center = Offset(mx - mr * 0.16f, my - mr * 0.16f),
                radius = (mr * 1.18f).coerceAtLeast(1f)
            ),
            radius = mr,
            center = Offset(mx, my)
        )
    }

    // 4. Layered backlit winter cirrus wisps drifting naturally past the lower moon.
    val cldOx = floatArrayOf(-0.95f, 0.55f, 1.45f)
    val cldOy = floatArrayOf(0.72f, 0.86f, 0.62f)
    val cldRw = floatArrayOf(2.1f, 2.4f, 1.7f)
    val cldRh = floatArrayOf(0.18f, 0.22f, 0.14f)
    val cldRot = floatArrayOf(-3.4f, -1.7f, -4.6f)
    val cldA = floatArrayOf(0.14f, 0.17f, 0.11f)
    for (i in cldOx.indices) {
        val a = cldA[i]
        drawSoftEllipticalGlow(
            cx = mx + cldOx[i] * mr, cy = my + cldOy[i] * mr,
            rx = cldRw[i] * mr, ry = cldRh[i] * mr, rotDeg = cldRot[i],
            innerColor = Color(0xFFD2E8FF).copy(alpha = a),
            midColor = Color(0xFF9CC0E6).copy(alpha = a * 0.42f)
        )
    }
}

private fun DrawScope.drawAlpineMountainRange(w: Float, h: Float, u: Float, isDark: Boolean) {
    fun drawPeak(
        peakX: Float, peakY: Float, baseY: Float, leftSpan: Float, rightSpan: Float,
        litTop: Color, litBot: Color, darkTop: Color, darkBot: Color, seed: Float
    ) {
        val leftX = peakX - leftSpan
        val rightX = peakX + rightSpan
        val dy = baseY - peakY

        val lx = floatArrayOf(leftX, leftX + leftSpan * 0.24f, leftX + leftSpan * 0.44f, leftX + leftSpan * 0.62f, leftX + leftSpan * 0.80f, peakX)
        val ly = floatArrayOf(
            baseY,
            baseY - dy * (0.28f + 0.04f * sin(seed)),
            baseY - dy * (0.48f + 0.03f * cos(seed * 1.4f)),
            baseY - dy * (0.64f - 0.03f * sin(seed * 2.1f)),
            baseY - dy * (0.85f + 0.02f * cos(seed)),
            peakY
        )
        val rx = floatArrayOf(peakX, peakX + rightSpan * 0.20f, peakX + rightSpan * 0.42f, peakX + rightSpan * 0.66f, peakX + rightSpan * 0.84f, rightX)
        val ry = floatArrayOf(
            peakY,
            baseY - dy * (0.82f - 0.03f * sin(seed * 1.7f)),
            baseY - dy * (0.62f + 0.04f * cos(seed * 1.2f)),
            baseY - dy * (0.42f - 0.02f * sin(seed * 2.3f)),
            baseY - dy * (0.22f + 0.03f * cos(seed)),
            baseY
        )
        val sx = floatArrayOf(
            peakX,
            peakX + (rightSpan - leftSpan) * 0.04f + sin(seed) * leftSpan * 0.08f,
            peakX - leftSpan * 0.06f + cos(seed * 1.5f) * leftSpan * 0.08f,
            peakX + rightSpan * 0.06f + sin(seed * 2.0f) * rightSpan * 0.06f,
            peakX + rightSpan * 0.02f
        )
        val sy = floatArrayOf(peakY, peakY + dy * 0.24f, peakY + dy * 0.50f, peakY + dy * 0.76f, baseY)

        val fullPath = Path().apply {
            moveTo(lx[0], ly[0])
            for (i in 1..5) lineTo(lx[i], ly[i])
            for (i in 1..5) lineTo(rx[i], ry[i])
            close()
        }
        drawPath(fullPath, brush = Brush.verticalGradient(listOf(darkTop, darkBot), startY = peakY, endY = baseY))

        val litPath = Path().apply {
            moveTo(peakX, peakY)
            for (i in 1..5) lineTo(rx[i], ry[i])
            for (i in 4 downTo 0) lineTo(sx[i], sy[i])
            close()
        }
        drawPath(
            litPath,
            brush = Brush.linearGradient(
                colorStops = arrayOf(0.0f to litTop, 0.55f to litBot, 1.0f to darkBot),
                start = Offset(peakX, peakY),
                end = Offset(peakX + rightSpan * 0.5f, baseY)
            )
        )

        // Glacial snow couloirs on dark face + exposed dark granite spurs on lit snow slope!
        clipPath(fullPath) {
            val couloirCol = if (isDark) Color(0x338AB2DC) else Color(0x70FFFFFF)
            val c1 = Path().apply {
                moveTo(peakX, peakY + 1f); lineTo(lx[3] + leftSpan * 0.08f, ly[3] + 4f * u)
                lineTo(sx[2] - leftSpan * 0.05f, sy[2] - 4f * u); lineTo(sx[1], sy[1]); close()
            }
            val c2 = Path().apply {
                moveTo(lx[4], ly[4]); lineTo(lx[2] + leftSpan * 0.06f, ly[2] + 9f * u)
                lineTo(lx[3] + leftSpan * 0.16f, ly[3] + 12f * u); close()
            }
            drawPath(c1, color = couloirCol)
            drawPath(c2, color = couloirCol)

            val spurCol = if (isDark) Color(0x750E1C30) else Color(0x5762809E)
            val sp1 = Path().apply {
                moveTo(sx[1] + rightSpan * 0.05f, sy[1] + 2f * u); lineTo(rx[2] - rightSpan * 0.06f, ry[2] + 6f * u)
                lineTo(sx[2] + rightSpan * 0.18f, sy[2] + 12f * u); lineTo(sx[2] + rightSpan * 0.02f, sy[2] + 4f * u); close()
            }
            val sp2 = Path().apply {
                moveTo(rx[2] + rightSpan * 0.02f, ry[2] + 8f * u); lineTo(rx[4] - rightSpan * 0.14f, ry[4] + 4f * u)
                lineTo(sx[3] + rightSpan * 0.22f, sy[3] + 6f * u); close()
            }
            drawPath(sp1, color = spurCol)
            drawPath(sp2, color = spurCol)
        }

        val rim = Path().apply { moveTo(peakX, peakY); for (i in 1..3) lineTo(rx[i], ry[i]) }
        drawPath(rim, color = if (isDark) Color(0x3DC6E0FC) else Color(0xA6FFFFFF), style = Stroke(width = 0.85f * u))
    }

    // Far hazy Alpine range
    val farLitTop = if (isDark) Color(0xFF325276) else Color(0xFFEBF3FA)
    val farLitBot = if (isDark) Color(0xFF1A314C) else Color(0xFFC6D9E9)
    val farDarkTop = if (isDark) Color(0xFF15273E) else Color(0xFF95B4CE)
    val farDarkBot = if (isDark) Color(0xFF102034) else Color(0xFFBFD4E4)
    drawPeak(w * 0.29f, h * 0.33f, h * 0.72f, w * 0.22f, w * 0.24f, farLitTop, farLitBot, farDarkTop, farDarkBot, 1.1f)
    drawPeak(w * 0.69f, h * 0.31f, h * 0.72f, w * 0.24f, w * 0.25f, farLitTop, farLitBot, farDarkTop, farDarkBot, 2.7f)
    drawPeak(w * 0.96f, h * 0.36f, h * 0.72f, w * 0.20f, w * 0.16f, farLitTop, farLitBot, farDarkTop, farDarkBot, 4.2f)

    // Atmospheric distance haze between far and foreground ranges
    drawRect(
        brush = Brush.verticalGradient(
            colors = listOf(Color.Transparent, if (isDark) Color(0x6B183452) else Color(0x8FE8F0F8)),
            startY = h * 0.30f,
            endY = h * 0.72f
        ),
        topLeft = Offset(0f, h * 0.30f),
        size = Size(w, h * 0.44f)
    )

    // Closer dramatic Alpine massif
    val nearLitTop = if (isDark) Color(0xFF547BA4) else Color.White
    val nearLitBot = if (isDark) Color(0xFF243E5C) else Color(0xFFCFE0EE)
    val nearDarkTop = if (isDark) Color(0xFF13243A) else Color(0xFF7395B4)
    val nearDarkBot = if (isDark) Color(0xFF0D1B2D) else Color(0xFF9EBBD2)
    drawPeak(w * 0.11f, h * 0.36f, h * 0.76f, w * 0.24f, w * 0.24f, nearLitTop, nearLitBot, nearDarkTop, nearDarkBot, 0.6f)
    drawPeak(w * 0.47f, h * 0.33f, h * 0.76f, w * 0.26f, w * 0.28f, nearLitTop, nearLitBot, nearDarkTop, nearDarkBot, 2.0f)
    drawPeak(w * 0.85f, h * 0.37f, h * 0.76f, w * 0.22f, w * 0.24f, nearLitTop, nearLitBot, nearDarkTop, nearDarkBot, 3.5f)
}

private fun DrawScope.drawDistantTimberline(w: Float, h: Float, isDark: Boolean) {
    val baseY = h * 0.74f
    val count = 52
    val stepW = (w / count) * 0.62f
    val path = Path().apply {
        moveTo(0f, baseY + 10f)
        for (i in 0..count) {
            val f = i.toFloat() / count
            val x = f * w
            val clearing = 1.0f - 0.55f * exp(-((f - 0.49f) / 0.17f).pow(2))
            val treeH = h * (0.065f + 0.085f * halton(i + 7, 3) + 0.03f * sin(i * 1.9f)) * clearing
            lineTo(x - stepW * 0.48f, baseY - treeH * 0.28f)
            lineTo(x - stepW * 0.24f, baseY - treeH * 0.62f)
            lineTo(x, baseY - treeH)
            lineTo(x + stepW * 0.24f, baseY - treeH * 0.60f)
            lineTo(x + stepW * 0.48f, baseY - treeH * 0.26f)
        }
        lineTo(w, baseY + 12f)
        close()
    }
    drawPath(
        path,
        brush = Brush.verticalGradient(
            colors = if (isDark) listOf(Color(0xE0122638), Color(0xF50C1A28)) else listOf(Color(0xB87694A6), Color(0xE09AB4C2)),
            startY = baseY - h * 0.16f,
            endY = baseY + 6f
        )
    )
    drawRect(
        brush = Brush.verticalGradient(
            colorStops = arrayOf(
                0.0f to Color.Transparent,
                0.68f to (if (isDark) Color(0x70203E5C) else Color(0xA8E8F2F8)),
                1.0f to (if (isDark) Color(0x85284866) else Color(0xC7F2F8FC))
            ),
            startY = baseY - h * 0.15f,
            endY = baseY + h * 0.04f
        ),
        topLeft = Offset(0f, baseY - h * 0.15f),
        size = Size(w, h * 0.20f)
    )
}

private fun DrawScope.drawRealisticAlpineSpruce(
    cx: Float, bottomY: Float, height: Float, u: Float,
    isDark: Boolean, warmSide: Int, seed: Float, depthFade: Float
) {
    val maxW = height * 0.36f
    val topY = bottomY - height

    // Ground shadow
    drawCenteredOval(cx - maxW * 0.08f, bottomY + 1.5f * u, maxW * 0.78f, height * 0.042f, if (isDark) Color(0x75040A14) else Color(0x47486684))

    // Bark trunk
    val trunkW = maxOf(2.0f * u, maxW * 0.12f)
    val trunkPath = Path().apply {
        moveTo(cx - trunkW * 0.22f, topY + height * 0.16f)
        lineTo(cx + trunkW * 0.22f, topY + height * 0.16f)
        lineTo(cx + trunkW * 0.65f, bottomY + 1f)
        lineTo(cx - trunkW * 0.65f, bottomY + 1f)
        close()
    }
    drawPath(
        trunkPath,
        brush = Brush.horizontalGradient(
            colorStops = if (isDark) arrayOf(0.0f to Color(0xFF0B0C10), 0.65f to Color(0xFF1D1816), 1.0f to Color(0xFF2B211C))
            else arrayOf(0.0f to Color(0xFF261D18), 0.65f to Color(0xFF3C2D24), 1.0f to Color(0xFF4E3B2E)),
            startX = cx - trunkW,
            endX = cx + trunkW
        )
    )

    val isFar = depthFade < 0.9f
    val needleDeep = if (isDark) (if (isFar) Color(0xFF0E2432) else Color(0xFF081820)) else (if (isFar) Color(0xFF2F5550) else Color(0xFF16362E))
    val needleMid = if (isDark) (if (isFar) Color(0xFF193B48) else Color(0xFF123134)) else (if (isFar) Color(0xFF467062) else Color(0xFF265442))
    val needleLit = if (isDark) (if (isFar) Color(0xFF26505D) else Color(0xFF1D4746)) else (if (isFar) Color(0xFF5C8876) else Color(0xFF396E56))
    val snowTop = if (isDark) (if (isFar) Color(0xFF7EA4C4) else Color(0xFFB6D4EE)) else Color.White
    val snowBot = if (isDark) (if (isFar) Color(0xFF486C8C) else Color(0xFF648AA8)) else Color(0xFFBFD5E6)

    // Dense interior spruce silhouette core so zero horizontal rib gaps ever show!
    val corePath = Path().apply {
        moveTo(cx, topY + height * 0.05f)
        quadraticTo(cx - maxW * 0.30f, topY + height * 0.52f, cx - maxW * 0.62f, bottomY - height * 0.13f)
        quadraticTo(cx, bottomY - height * 0.08f, cx + maxW * 0.62f, bottomY - height * 0.13f)
        quadraticTo(cx + maxW * 0.30f, topY + height * 0.52f, cx, topY + height * 0.05f)
        close()
    }
    drawPath(corePath, color = needleDeep)

    // 15 lush overlapping asymmetrical snow-laden drooping pine boughs
    val layers = 15
    val boughPath = Path()
    val snowPath = Path()
    for (i in layers - 1 downTo 0) {
        val f = i.toFloat() / (layers - 1)
        val layerY = topY + f * height * 0.84f
        val boughSpan = maxW * (0.12f + 0.92f * f.pow(0.88f))
        val droop = height * (0.042f + 0.052f * f)

        fun drawBranch(side: Float, reachMul: Float, yJitter: Float) {
            val by = layerY + yJitter
            val tipX = cx + side * boughSpan * reachMul
            val tipY = by + droop * (0.85f + 0.3f * sin(i * 2.1f + seed + side))
            val midX = cx + side * boughSpan * reachMul * 0.52f
            val midY = by + droop * 0.36f
            val thick = droop * (0.62f + 0.16f * f)

            boughPath.reset()
            boughPath.moveTo(cx - side * trunkW * 0.25f, by - thick * 0.32f)
            boughPath.cubicTo(
                cx + side * boughSpan * reachMul * 0.32f, by - thick * 0.18f,
                cx + side * boughSpan * reachMul * 0.72f, by + droop * 0.28f,
                tipX, tipY
            )
            boughPath.quadraticTo(tipX - side * boughSpan * 0.14f, tipY + thick * 0.56f, midX + side * boughSpan * 0.14f, midY + thick * 0.42f)
            boughPath.quadraticTo(midX, midY + thick * 0.84f, midX - side * boughSpan * 0.16f, midY + thick * 0.46f)
            boughPath.quadraticTo(cx + side * boughSpan * 0.14f, by + thick * 0.90f, cx - side * trunkW * 0.35f, by + thick * 0.50f)
            boughPath.close()
            drawPath(
                boughPath,
                brush = Brush.linearGradient(
                    colorStops = arrayOf(0.0f to needleDeep, 0.55f to needleMid, 1.0f to needleLit),
                    start = Offset(cx, by - thick * 0.3f),
                    end = Offset(tipX, tipY + thick * 0.6f)
                )
            )

            if (i < layers - 1) {
                snowPath.reset()
                snowPath.moveTo(cx + side * boughSpan * 0.04f, by - thick * 0.24f)
                snowPath.cubicTo(
                    cx + side * boughSpan * reachMul * 0.36f, by - thick * 0.26f,
                    cx + side * boughSpan * reachMul * 0.74f, by + droop * 0.22f,
                    tipX - side * boughSpan * 0.04f, tipY - thick * 0.05f
                )
                snowPath.quadraticTo(midX + side * boughSpan * 0.16f, midY + thick * 0.12f, midX, midY - thick * 0.02f)
                snowPath.quadraticTo(cx + side * boughSpan * 0.22f, by + thick * 0.22f, cx + side * boughSpan * 0.04f, by - thick * 0.24f)
                snowPath.close()
                drawPath(
                    snowPath,
                    brush = Brush.verticalGradient(
                        colors = listOf(snowTop, snowBot),
                        startY = by - thick * 0.35f,
                        endY = (tipY + thick * 0.15f).coerceAtLeast(by - thick * 0.35f + 1f)
                    )
                )
            }
        }

        val lReach = 0.84f + 0.26f * halton(i * 3 + (seed * 7f).roundToInt() + 2, 3)
        val rReach = 0.84f + 0.26f * halton(i * 3 + (seed * 11f).roundToInt() + 5, 5)
        drawBranch(-1f, lReach, sin(i * 2.7f + seed) * 0.5f * droop * 0.32f)
        drawBranch(1f, rReach, cos(i * 2.3f - seed) * 0.5f * droop * 0.32f)

        if (i in 2 until layers - 1) {
            val fw = boughSpan * 0.44f
            val fy = layerY + droop * 0.28f
            boughPath.reset()
            boughPath.moveTo(cx, fy - droop * 0.36f)
            boughPath.quadraticTo(cx - fw * 0.8f, fy + droop * 0.18f, cx - fw * 0.55f, fy + droop * 0.52f)
            boughPath.quadraticTo(cx, fy + droop * 0.72f, cx + fw * 0.55f, fy + droop * 0.52f)
            boughPath.quadraticTo(cx + fw * 0.8f, fy + droop * 0.18f, cx, fy - droop * 0.36f)
            boughPath.close()
            drawPath(boughPath, color = needleDeep)

            drawCenteredOval(
                cx + (if (i % 2 == 0) -fw * 0.14f else fw * 0.14f),
                fy + droop * 0.04f,
                fw * 0.36f,
                droop * 0.16f,
                if (isDark) Color(0x759AC0E0) else Color(0xCCFFFFFF),
                rotDeg = if (i % 2 == 0) -8.6f else 8.6f
            )
        }
    }

    // Crown leader spire
    boughPath.reset()
    boughPath.moveTo(cx, topY - height * 0.03f)
    boughPath.lineTo(cx - maxW * 0.08f, topY + height * 0.08f)
    boughPath.lineTo(cx + maxW * 0.08f, topY + height * 0.08f)
    boughPath.close()
    drawPath(boughPath, color = needleMid)

    snowPath.reset()
    snowPath.moveTo(cx, topY - height * 0.025f)
    snowPath.lineTo(cx - maxW * 0.04f, topY + height * 0.05f)
    snowPath.lineTo(cx + maxW * 0.05f, topY + height * 0.05f)
    snowPath.close()
    drawPath(snowPath, color = snowTop)

    // Warm golden hearth-light bounce on branches near cottage or Helical Tree
    if (warmSide != 0) {
        val center = Offset(cx + warmSide * maxW * 0.45f, bottomY - height * 0.36f)
        val r = (height * 0.46f).coerceAtLeast(1f)
        drawCircle(
            brush = Brush.radialGradient(
                colorStops = arrayOf(0.0f to Color(0xFFFFCA70).copy(alpha = if (isDark) 0.24f else 0.11f), 1.0f to Color.Transparent),
                center = center,
                radius = r
            ),
            radius = r,
            center = center
        )
    }
}

private fun DrawScope.drawStaticNordicCottage(
    u: Float, isDark: Boolean,
    frontW: Float, sideW: Float, wallH: Float, roofH: Float,
    fLeft: Float, fRight: Float, sRight: Float,
    wallTop: Float, cabBaseY: Float, ridgeX: Float, ridgeY: Float,
    eave: Float, chimX: Float, chimTopY: Float,
    winX: Float, winY: Float, winW: Float, winH: Float,
    swX: Float, swY: Float, swW: Float, swH: Float,
    doorX: Float, doorY: Float, doorW: Float, doorH: Float,
    eaveBulbX: FloatArray, eaveBulbY: FloatArray
) {
    // 1. Stacked-stone chimney + mortar lines + snow cap
    val chimPath = Path().apply {
        moveTo(chimX - 4.8f * u, chimTopY + 19f * u); lineTo(chimX - 3.7f * u, chimTopY)
        lineTo(chimX + 3.7f * u, chimTopY); lineTo(chimX + 4.8f * u, chimTopY + 19f * u); close()
    }
    drawPath(chimPath, color = if (isDark) Color(0xFF2B2528) else Color(0xFF584E4A))
    val mortarCol = if (isDark) Color(0x2EB4BAC8) else Color(0x3DFFFFFF)
    for (st in 1..3) {
        val sy = chimTopY + st * 3.4f * u
        drawLine(mortarCol, Offset(chimX - 3.6f * u, sy), Offset(chimX + 3.6f * u, sy), strokeWidth = 0.55f * u)
    }
    drawRoundRect(
        color = if (isDark) Color(0xFFDCEEFB) else Color.White,
        topLeft = Offset(chimX - 4.6f * u, chimTopY - 1.9f * u),
        size = Size(9.2f * u, 2.9f * u),
        cornerRadius = CornerRadius(1.2f * u, 1.2f * u)
    )

    // 2. Recessed 3/4 side wall + richly shaded 4-pane side window
    val sideWall = Path().apply {
        moveTo(fRight, wallTop); lineTo(sRight, wallTop - 3.5f * u)
        lineTo(sRight, cabBaseY - 3.5f * u); lineTo(fRight, cabBaseY); close()
    }
    drawPath(sideWall, color = if (isDark) Color(0xFF181316) else Color(0xFF33231B))

    drawRoundRect(
        brush = Brush.verticalGradient(
            colorStops = arrayOf(0.0f to Color(0xF2B05C24), 0.55f to Color(0xF0FFC660), 1.0f to Color(0xFAFFE89A)),
            startY = swY,
            endY = (swY + swH).coerceAtLeast(swY + 1f)
        ),
        topLeft = Offset(swX, swY),
        size = Size(swW, swH),
        cornerRadius = CornerRadius(1.4f * u, 1.4f * u)
    )
    val sideFrameCol = if (isDark) Color(0xFF140F0C) else Color(0xFF281B14)
    drawRoundRect(
        color = sideFrameCol, topLeft = Offset(swX, swY), size = Size(swW, swH),
        cornerRadius = CornerRadius(1.4f * u, 1.4f * u), style = Stroke(width = 1.0f * u)
    )
    drawLine(sideFrameCol, Offset(swX + swW * 0.5f, swY), Offset(swX + swW * 0.5f, swY + swH), strokeWidth = 0.72f * u)
    drawLine(sideFrameCol, Offset(swX, swY + swH * 0.5f), Offset(swX + swW, swY + swH * 0.5f), strokeWidth = 0.72f * u)
    drawRoundRect(
        color = if (isDark) Color(0xFFC8E0F4) else Color(0xFFF4F9FC),
        topLeft = Offset(swX - 1.0f * u, swY + swH - 0.5f * u),
        size = Size(swW + 2.0f * u, 1.8f * u),
        cornerRadius = CornerRadius(0.8f * u, 0.8f * u)
    )

    // 3. Front gable Nordic cedar timber wall with 3D rounded horizontal logs + stone foundation
    val frontWall = Path().apply {
        moveTo(fLeft, cabBaseY); lineTo(fLeft, wallTop); lineTo(ridgeX, ridgeY)
        lineTo(fRight, wallTop); lineTo(fRight, cabBaseY); close()
    }
    clipPath(frontWall) {
        drawRect(
            brush = Brush.linearGradient(
                colors = if (isDark) listOf(Color(0xFF442E24), Color(0xFF221714)) else listOf(Color(0xFF66493B), Color(0xFF443026)),
                start = Offset(fLeft, ridgeY),
                end = Offset(fRight, cabBaseY)
            ),
            topLeft = Offset(fLeft, ridgeY),
            size = Size(frontW, cabBaseY - ridgeY)
        )
        val logCount = 7
        val logH = (cabBaseY - wallTop) / logCount
        val logHi = if (isDark) Color(0x0DFFDCB4) else Color(0x17FFECD2)
        val logShadow = if (isDark) Color(0x57000000) else Color(0x3D160C08)
        for (r in 0 until logCount) {
            val ly = wallTop + r * logH
            drawRect(color = logHi, topLeft = Offset(fLeft, ly + 0.6f * u), size = Size(frontW, logH * 0.35f))
            drawLine(logShadow, Offset(fLeft, ly), Offset(fRight, ly), strokeWidth = 0.85f * u)
        }
        val battenCol = if (isDark) Color(0x38000000) else Color(0x29180E0A)
        var gx = fLeft + 8f * u
        while (gx < fRight) {
            drawLine(battenCol, Offset(gx, ridgeY), Offset(gx, wallTop), strokeWidth = 0.65f * u)
            gx += 7.5f * u
        }
        drawRect(color = if (isDark) Color(0xFF252124) else Color(0xFF524946), topLeft = Offset(fLeft, cabBaseY - 4.4f * u), size = Size(frontW, 4.4f * u))
        val stoneJoint = if (isDark) Color(0x24B4B8C6) else Color(0x2EFFFFFF)
        var bx = fLeft + 6f * u
        while (bx < fRight) {
            drawLine(stoneJoint, Offset(bx, cabBaseY - 4.4f * u), Offset(bx, cabBaseY), strokeWidth = 0.5f * u)
            bx += 8.5f * u
        }
    }

    // Corner notched cedar log ends on left edge
    val notchCol = if (isDark) Color(0xFF2C1E17) else Color(0xFF4C362B)
    val logH = (cabBaseY - wallTop) / 7f
    for (r in 0 until 7) {
        drawRoundRect(
            color = notchCol,
            topLeft = Offset(fLeft - 2.0f * u, wallTop + r * logH + 1.0f * u),
            size = Size(2.6f * u, (logH - 1.6f * u).coerceAtLeast(1f)),
            cornerRadius = CornerRadius(0.9f * u, 0.9f * u)
        )
    }

    // 4. 3-Pane Picture Window Interior: cozy hearth room, pleated curtains, 7-tier indoor spruce, beaded garland & 3D gifts!
    val winClip = Path().apply {
        addRoundRect(RoundRect(winX, winY, winX + winW, winY + winH, CornerRadius(2.0f * u, 2.0f * u)))
    }
    clipPath(winClip) {
        drawRect(
            brush = Brush.radialGradient(
                colorStops = arrayOf(
                    0.0f to Color(0xFAFFECAA),
                    0.40f to Color(0xF5E8923A),
                    0.78f to Color(0xF5743214),
                    1.0f to Color(0xFA34160A)
                ),
                center = Offset(winX + winW * 0.56f, winY + winH * 0.78f),
                radius = (winW * 0.85f).coerceAtLeast(1f)
            ),
            topLeft = Offset(winX, winY),
            size = Size(winW, winH)
        )
        for (p in 1..4) {
            val py = winY + (winH * p) / 5f
            drawLine(Color(0x262A1008), Offset(winX, py), Offset(winX + winW, py), strokeWidth = 0.55f * u)
        }

        // Soft pleated burgundy-linen curtains framing left & right edges
        fun drawCurtain(side: Float) {
            val xEdge = if (side < 0f) winX else winX + winW
            val dir = -side
            val p = Path().apply {
                moveTo(xEdge, winY)
                lineTo(xEdge + dir * winW * 0.17f, winY)
                quadraticTo(xEdge + dir * winW * 0.08f, winY + winH * 0.54f, xEdge + dir * winW * 0.02f, winY + winH)
                lineTo(xEdge, winY + winH); close()
            }
            drawPath(
                p,
                brush = Brush.linearGradient(
                    colorStops = arrayOf(0.0f to Color(0xE0360C10), 0.55f to Color(0xCC62181A), 1.0f to Color(0xA38A2A22)),
                    start = Offset(xEdge, winY),
                    end = Offset(xEdge + dir * winW * 0.17f, winY)
                )
            )
        }
        drawCurtain(-1f)
        drawCurtain(1f)

        // Lush 7-tier asymmetrical indoor Norway spruce + beaded gold garland + 3D wrapped gifts!
        val itCx = winX + winW * 0.50f
        val itBot = winY + winH * 0.97f
        val itTop = winY + winH * 0.16f
        val itH = itBot - itTop
        val itW = winW * 0.39f

        val treeBackR = (itW * 1.55f).coerceAtLeast(1f)
        drawCircle(
            brush = Brush.radialGradient(
                colorStops = arrayOf(0.0f to Color(0x7AFFE898), 1.0f to Color.Transparent),
                center = Offset(itCx, itTop + itH * 0.45f),
                radius = treeBackR
            ),
            radius = treeBackR,
            center = Offset(itCx, itTop + itH * 0.45f)
        )
        drawRect(color = Color(0xFF24140C), topLeft = Offset(itCx - itW * 0.08f, itBot - itH * 0.10f), size = Size(itW * 0.16f, itH * 0.12f))

        val bPath = Path()
        val tipRimPath = Path()
        val tiers = 7
        for (tier in 0 until tiers) {
            val f0 = tier.toFloat() / tiers
            val f1 = (tier + 1.56f) / tiers
            val ty = itTop + f0 * itH * 0.77f
            val by = minOf(itBot - itH * 0.07f, itTop + f1 * itH * 0.79f)
            val baseHW = itW * ((tier + 0.72f) / tiers).pow(0.85f)
            val lw = baseHW * (0.94f + 0.12f * sin(tier * 2.3f + 0.6f))
            val rw = baseHW * (0.94f + 0.12f * cos(tier * 2.1f - 0.4f))
            val sag = (by - ty) * 0.30f

            bPath.reset()
            bPath.moveTo(itCx, ty)
            bPath.cubicTo(itCx - lw * 0.36f, ty + (by - ty) * 0.32f, itCx - lw * 0.84f, by - sag * 0.55f, itCx - lw, by)
            bPath.quadraticTo(itCx - lw * 0.72f, by + sag * 0.76f, itCx - lw * 0.42f, by + sag * 0.06f)
            bPath.quadraticTo(itCx - lw * 0.20f, by + sag * 0.80f, itCx, by + sag * 0.10f)
            bPath.quadraticTo(itCx + rw * 0.22f, by + sag * 0.78f, itCx + rw * 0.44f, by + sag * 0.04f)
            bPath.quadraticTo(itCx + rw * 0.74f, by + sag * 0.74f, itCx + rw, by)
            bPath.cubicTo(itCx + rw * 0.84f, by - sag * 0.55f, itCx + rw * 0.36f, ty + (by - ty) * 0.32f, itCx, ty)
            bPath.close()
            drawPath(
                bPath,
                brush = Brush.linearGradient(
                    colorStops = arrayOf(0.0f to Color(0xFF092415), 0.50f to Color(0xFF164A2C), 0.82f to Color(0xFF225D36), 1.0f to Color(0xFF071B10)),
                    start = Offset(itCx - lw * 0.3f, ty),
                    end = Offset(itCx + rw * 0.4f, by + sag)
                )
            )
            tipRimPath.reset()
            tipRimPath.moveTo(itCx - lw * 0.90f, by - sag * 0.12f)
            tipRimPath.quadraticTo(itCx - lw * 0.44f, by + sag * 0.34f, itCx, by + sag * 0.04f)
            tipRimPath.quadraticTo(itCx + rw * 0.44f, by + sag * 0.34f, itCx + rw * 0.90f, by - sag * 0.12f)
            drawPath(
                tipRimPath,
                color = Color(0xFFBAD270).copy(alpha = 0.36f + 0.12f * (tier % 2)),
                style = Stroke(width = maxOf(0.50f * u, winW * 0.013f), cap = StrokeCap.Round)
            )
        }

        // Beaded shimmering gold garland swags
        val swagY = floatArrayOf(0.32f, 0.53f, 0.74f)
        val swagHw = floatArrayOf(0.38f, 0.62f, 0.82f)
        val swagN = intArrayOf(7, 10, 13)
        for (si in swagY.indices) {
            val sy = itTop + swagY[si] * itH
            val shw = itW * swagHw[si]
            tipRimPath.reset()
            tipRimPath.moveTo(itCx - shw, sy - itH * 0.03f)
            tipRimPath.quadraticTo(itCx, sy + itH * 0.09f, itCx + shw, sy - itH * 0.02f)
            drawPath(tipRimPath, color = Color(0x57F6CE72), style = Stroke(width = maxOf(0.42f * u, winW * 0.010f)))
            val n = swagN[si]
            val beadR = maxOf(0.42f * u, winW * 0.011f)
            for (m in 0 until n) {
                val f = m.toFloat() / (n - 1)
                val bx = (itCx - shw) * (1f - f) + (itCx + shw) * f
                val by = sy - itH * 0.025f + sin(f * PI.toFloat()) * itH * 0.065f
                drawCircle(color = Color(0xB8FFE89E), radius = beadR, center = Offset(bx, by))
            }
        }

        // 3D wrapped gifts with ribbons & bows nestled under the indoor spruce
        fun drawMiniGift(gx: Float, gy: Float, gw: Float, gh: Float, frontCol: Color, sideCol: Color, ribCol: Color) {
            drawRect(color = frontCol, topLeft = Offset(gx, gy), size = Size(gw, gh))
            drawRect(color = sideCol, topLeft = Offset(gx + gw, gy + 0.5f * u), size = Size(gw * 0.28f, (gh - 0.5f * u).coerceAtLeast(1f)))
            drawRect(color = ribCol, topLeft = Offset(gx + gw * 0.42f, gy), size = Size(gw * 0.16f, gh))
            drawRect(color = ribCol, topLeft = Offset(gx, gy + gh * 0.42f), size = Size(gw, gh * 0.14f))
            drawCircle(color = ribCol, radius = gw * 0.14f, center = Offset(gx + gw * 0.44f, gy - 0.4f * u))
            drawCircle(color = ribCol, radius = gw * 0.14f, center = Offset(gx + gw * 0.58f, gy - 0.4f * u))
        }
        drawMiniGift(itCx - itW * 0.68f, itBot - itH * 0.14f, itW * 0.34f, itH * 0.14f, Color(0xFF921B27), Color(0xFF5E1018), Color(0xFFE6BA5A))
        drawMiniGift(itCx + itW * 0.22f, itBot - itH * 0.12f, itW * 0.32f, itH * 0.12f, Color(0xFF1C5E3A), Color(0xFF113C24), Color(0xFFDF3446))
        drawMiniGift(itCx - itW * 0.16f, itBot - itH * 0.10f, itW * 0.26f, itH * 0.10f, Color(0xFFC69234), Color(0xFF8A621E), Color(0xFF9A1A26))

        // Subtle diagonal glass pane reflection & corner frost
        drawRect(
            brush = Brush.linearGradient(
                colorStops = arrayOf(0.0f to Color(0x26FFFFFF), 0.28f to Color(0x08FFFFFF), 0.55f to Color(0x1AFFFFFF), 0.75f to Color.Transparent),
                start = Offset(winX, winY),
                end = Offset(winX + winW * 0.7f, winY + winH)
            ),
            topLeft = Offset(winX, winY),
            size = Size(winW, winH)
        )
        val frostR = (winW * 0.22f).coerceAtLeast(1f)
        drawCircle(
            brush = Brush.radialGradient(
                colorStops = arrayOf(0.0f to Color(0x52E6F5FF), 1.0f to Color.Transparent),
                center = Offset(winX, winY + winH),
                radius = frostR
            ),
            radius = frostR,
            center = Offset(winX, winY + winH)
        )
    }

    // Wooden sill ledge beneath snow sill
    drawRoundRect(
        color = if (isDark) Color(0xFF32241C) else Color(0xFF4E392D),
        topLeft = Offset(winX - 2.0f * u, winY + winH - 0.3f * u),
        size = Size(winW + 4.0f * u, 2.4f * u),
        cornerRadius = CornerRadius(0.8f * u, 0.8f * u)
    )

    // 5. Timber doorway with recessed paneling, glowing door pane, brass knob, sculpted pine wreath & stone doorstep
    drawRoundRect(
        color = if (isDark) Color(0xFF2B1D16) else Color(0xFF4A3327),
        topLeft = Offset(doorX - 1.5f * u, doorY - 1.5f * u),
        size = Size(doorW + 3.0f * u, doorH + 1.5f * u),
        cornerRadius = CornerRadius(2.2f * u, 2.2f * u)
    )
    drawRoundRect(
        color = if (isDark) Color(0xFF1A120E) else Color(0xFF312018),
        topLeft = Offset(doorX, doorY),
        size = Size(doorW, doorH),
        cornerRadius = CornerRadius(1.8f * u, 1.8f * u)
    )
    drawRoundRect(
        color = if (isDark) Color(0x14FFD2A0) else Color(0x1FFFE8C8),
        topLeft = Offset(doorX + 2.2f * u, doorY + doorH * 0.38f),
        size = Size((doorW - 4.4f * u).coerceAtLeast(1f), doorH * 0.52f),
        cornerRadius = CornerRadius(0.8f * u, 0.8f * u),
        style = Stroke(width = 0.6f * u)
    )
    drawRoundRect(
        color = Color(0xE0FFD680),
        topLeft = Offset(doorX + 2.2f * u, doorY + 2.4f * u),
        size = Size((doorW - 4.4f * u).coerceAtLeast(1f), doorH * 0.28f),
        cornerRadius = CornerRadius(1.0f * u, 1.0f * u)
    )
    drawLine(
        color = if (isDark) Color(0xFF1A120E) else Color(0xFF312018),
        start = Offset(doorX + doorW * 0.5f, doorY + 2.4f * u),
        end = Offset(doorX + doorW * 0.5f, doorY + 2.4f * u + doorH * 0.28f),
        strokeWidth = 0.6f * u
    )
    drawCircle(color = Color(0xFFE6B856), radius = 0.85f * u, center = Offset(doorX + 2.6f * u, doorY + doorH * 0.58f))

    // Sculpted evergreen pine-sprig wreath with gold micro-berries & crimson velvet bow!
    val wrX = doorX + doorW * 0.52f
    val wrY = doorY + doorH * 0.56f
    val wrR = doorW * 0.24f
    for (sp in 0 until 10) {
        val a = (sp / 10f) * (PI * 2.0).toFloat()
        val col = if (sp % 2 == 0) (if (isDark) Color(0xFF144A2B) else Color(0xFF124628)) else (if (isDark) Color(0xFF206C3F) else Color(0xFF1E663C))
        drawCenteredOval(wrX + cos(a) * wrR, wrY + sin(a) * wrR, 1.8f * u, 1.0f * u, col, rotDeg = (a + 0.55f) * RAD_TO_DEG)
    }
    for (gb in 0 until 4) {
        val a = (gb / 4f) * (PI * 2.0).toFloat() + 0.4f
        drawCircle(color = Color(0xFFF4C553), radius = 0.45f * u, center = Offset(wrX + cos(a) * wrR, wrY + sin(a) * wrR))
    }
    drawCenteredOval(wrX - 1.2f * u, wrY - wrR - 0.2f * u, 1.25f * u, 0.72f * u, Color(0xFFC91E30), rotDeg = -20f)
    drawCenteredOval(wrX + 1.2f * u, wrY - wrR - 0.2f * u, 1.25f * u, 0.72f * u, Color(0xFFC91E30), rotDeg = 20f)
    drawLine(Color(0xFFB81828), Offset(wrX - 0.4f * u, wrY - wrR + 0.2f * u), Offset(wrX - 1.2f * u, wrY - wrR + 2.5f * u), strokeWidth = 0.7f * u)
    drawLine(Color(0xFFB81828), Offset(wrX + 0.4f * u, wrY - wrR + 0.2f * u), Offset(wrX + 1.2f * u, wrY - wrR + 2.5f * u), strokeWidth = 0.7f * u)

    drawRoundRect(
        color = if (isDark) Color(0xFF322D2E) else Color(0xFF6A625E),
        topLeft = Offset(doorX - 2.2f * u, cabBaseY - 1.2f * u),
        size = Size(doorW + 4.4f * u, 2.6f * u),
        cornerRadius = CornerRadius(0.8f * u, 0.8f * u)
    )

    // Warm gable attic window
    val loftY = ridgeY + roofH * 0.36f
    val loftPath = Path().apply {
        moveTo(ridgeX, loftY); lineTo(ridgeX - 4.8f * u, loftY + 7.2f * u); lineTo(ridgeX + 4.8f * u, loftY + 7.2f * u); close()
    }
    drawPath(loftPath, color = Color(0xD6FFD47C))
    drawPath(loftPath, color = if (isDark) Color(0xFF1A120E) else Color(0xFF2C1E16), style = Stroke(width = 0.65f * u))

    // 6. Side roof snow plane, dark fascia, sculpted front gable snow blanket & glistening crystalline icicles
    val sideRoof = Path().apply {
        moveTo(ridgeX, ridgeY - 4.4f * u); lineTo(ridgeX + sideW, ridgeY - 6.6f * u)
        lineTo(sRight + 5.4f * u, wallTop - 0.5f * u); lineTo(fRight + 6.8f * u, wallTop + 2.8f * u); close()
    }
    drawPath(
        sideRoof,
        brush = Brush.linearGradient(
            colors = if (isDark) listOf(Color(0xFFC8E0F4), Color(0xFF7EA6CB)) else listOf(Color(0xFFF4F9FC), Color(0xFFC6DAE8)),
            start = Offset(ridgeX, ridgeY - 6f * u),
            end = Offset(sRight + 5f * u, wallTop + 3f * u)
        )
    )

    val fascia = Path().apply {
        moveTo(ridgeX, ridgeY - 1.4f * u); lineTo(fLeft - eave, wallTop + 3.8f * u)
        lineTo(fLeft - eave + 3.2f * u, wallTop + 6.0f * u); lineTo(ridgeX, ridgeY + 3.0f * u)
        lineTo(fRight + eave - 3.2f * u, wallTop + 6.0f * u); lineTo(fRight + eave, wallTop + 3.8f * u); close()
    }
    drawPath(fascia, color = if (isDark) Color(0xFF120D0D) else Color(0xFF291D16))

    val frontSnow = Path().apply {
        moveTo(ridgeX, ridgeY - 5.6f * u)
        quadraticTo(fLeft + frontW * 0.16f, ridgeY + roofH * 0.36f, fLeft - eave - 1.2f * u, wallTop + 2.0f * u)
        quadraticTo(fLeft - eave + 1.8f * u, wallTop + 5.2f * u, fLeft - eave + 6.0f * u, wallTop + 3.0f * u)
        lineTo(ridgeX, ridgeY + 1.4f * u)
        lineTo(fRight + eave - 6.0f * u, wallTop + 3.0f * u)
        quadraticTo(fRight + eave - 1.8f * u, wallTop + 5.2f * u, fRight + eave + 1.2f * u, wallTop + 2.0f * u)
        quadraticTo(fRight - frontW * 0.16f, ridgeY + roofH * 0.36f, ridgeX, ridgeY - 5.6f * u)
        close()
    }
    drawPath(
        frontSnow,
        brush = Brush.verticalGradient(
            colors = if (isDark) listOf(Color(0xFFEAF4FC), Color(0xFF9CC0DF)) else listOf(Color.White, Color(0xFFD4E4EE)),
            startY = ridgeY - 5.6f * u,
            endY = wallTop + 5f * u
        )
    )

    // Delicate crystalline icicles along snow eaves
    val icCol = if (isDark) Color(0x8AD6F0FF) else Color(0xCCEBF6FF)
    val icX = floatArrayOf(fLeft - eave + 4.5f * u, fLeft - eave + 12.5f * u, fRight + eave - 4.5f * u, fRight + eave + 7.5f * u, fRight + eave + 18.0f * u, sRight + 1.2f * u)
    val icY = floatArrayOf(wallTop + 3.8f * u, wallTop - 2.0f * u, wallTop + 3.8f * u, wallTop + 2.4f * u, wallTop + 1.5f * u, wallTop + 0.4f * u)
    val icL = floatArrayOf(4.8f * u, 3.4f * u, 4.6f * u, 4.2f * u, 3.6f * u, 4.0f * u)
    val icPath = Path()
    for (i in icX.indices) {
        icPath.reset()
        icPath.moveTo(icX[i] - 0.85f * u, icY[i]); icPath.lineTo(icX[i] + 0.85f * u, icY[i]); icPath.lineTo(icX[i], icY[i] + icL[i]); icPath.close()
        drawPath(icPath, color = icCol)
    }

    // Naturally sagging insulated eave light wire & dark bulb sockets (baked once!)
    val wirePath = Path().apply {
        moveTo(eaveBulbX[0], eaveBulbY[0])
        for (i in 0 until eaveBulbX.size - 1) {
            quadraticTo(
                (eaveBulbX[i] + eaveBulbX[i + 1]) * 0.5f,
                (eaveBulbY[i] + eaveBulbY[i + 1]) * 0.5f + 1.25f * u,
                eaveBulbX[i + 1],
                eaveBulbY[i + 1]
            )
        }
    }
    drawPath(wirePath, color = if (isDark) Color(0xD92A302E) else Color(0xB8262C26), style = Stroke(width = 0.85f * u, cap = StrokeCap.Round))
    for (i in eaveBulbX.indices) {
        drawRect(color = Color(0xFF18201A), topLeft = Offset(eaveBulbX[i] - 0.7f * u, eaveBulbY[i] - 0.2f * u), size = Size(1.4f * u, 1.1f * u))
    }
}

private fun DrawScope.drawRealisticSnowman(cx: Float, baseY: Float, height: Float, isDark: Boolean) {
    val s = height / 48f

    // 1. Directional cool alpine ground shadow stretching left away from cottage hearth
    drawSoftEllipticalGlow(
        cx = cx - 3.8f * s, cy = baseY + 1.4f * s, rx = 17.5f * s, ry = 3.8f * s, rotDeg = 0f,
        innerColor = if (isDark) Color(0x8A060E1C) else Color(0x5C3E6084),
        midColor = if (isDark) Color(0x2E060E1C) else Color(0x24486C8E)
    )

    val rBotX = 11.4f * s; val rBotY = 9.8f * s
    val rMidX = 8.4f * s; val rMidY = 7.6f * s
    val rHeadX = 5.7f * s; val rHeadY = 5.5f * s
    val yBot = baseY - rBotY * 0.78f
    val yMid = yBot - rBotY * 0.68f - rMidY * 0.56f
    val yHead = yMid - rMidY * 0.74f - rHeadY * 0.72f

    // 2. Gnarled woody tree-branch arms with snow dusted along top bark
    val branchPath = Path()
    val barkCol = if (isDark) Color(0xFF301E16) else Color(0xFF4A3123)
    val snowDustCol = if (isDark) Color(0x8ADAEEFF) else Color(0xD6FFFFFF)
    for (dir in floatArrayOf(-1f, 1f)) {
        val sx = cx + dir * rMidX * 0.78f; val sy = yMid - 0.6f * s
        val ex = cx + dir * rMidX * 1.98f; val ey = yMid - (if (dir > 0f) 6.2f else 4.8f) * s
        val midX = (sx + ex) * 0.52f; val midY = (sy + ey) * 0.5f + 0.8f * s
        drawTaperedLimbReusable(branchPath, barkCol, sx, sy, 1.05f * s, midX, midY, 0.72f * s, ex, ey, 0.34f * s, withHoof = false)
        drawTaperedLimbReusable(
            branchPath, barkCol,
            midX + dir * 1.8f * s, midY - 1.2f * s, 0.52f * s,
            midX + dir * 3.2f * s, midY - 3.6f * s, 0.34f * s,
            midX + dir * 4.2f * s, midY - 5.6f * s, 0.18f * s,
            withHoof = false
        )
        drawTaperedLimbReusable(
            branchPath, barkCol,
            ex - dir * 1.8f * s, ey + 0.8f * s, 0.42f * s,
            ex + dir * 0.5f * s, ey + 1.4f * s, 0.26f * s,
            ex + dir * 1.8f * s, ey + 1.0f * s, 0.14f * s,
            withHoof = false
        )
        val dust = Path().apply {
            moveTo(sx + dir * 1.5f * s, sy - 0.9f * s)
            quadraticTo(midX, midY - 0.8f * s, ex - dir * 1.2f * s, ey - 0.4f * s)
        }
        drawPath(dust, color = snowDustCol, style = Stroke(width = maxOf(0.55f, 0.65f * s), cap = StrokeCap.Round))
    }

    // 3. Three hand-packed organic snow mounds with cool glacier shadow + warm cottage hearth firelight bounce!
    fun drawSnowMound(x: Float, y: Float, rx: Float, ry: Float, seed: Float, withHatShadow: Boolean) {
        val mPath = Path().apply {
            val steps = 24
            for (i in 0..steps) {
                val a = (i.toFloat() / steps) * (PI * 2.0).toFloat()
                val sinA = sin(a)
                val flatBot = if (sinA > 0.35f) 1f - 0.055f * (sinA - 0.35f).pow(2) else 1f
                val bump = 1f + 0.022f * sin(a * 3f + seed) + 0.015f * cos(a * 5f - seed * 1.3f)
                val px = x + cos(a) * rx * bump
                val py = y + sinA * ry * bump * flatBot
                if (i == 0) moveTo(px, py) else lineTo(px, py)
            }
            close()
        }
        val rad = (maxOf(rx, ry) * 1.22f).coerceAtLeast(1f)
        drawPath(
            mPath,
            brush = Brush.radialGradient(
                colorStops = if (isDark) {
                    arrayOf(0.0f to Color(0xFFE8F3FC), 0.42f to Color(0xFFA8C8E4), 0.78f to Color(0xFF587CA2), 1.0f to Color(0xFF2F4D6E))
                } else {
                    arrayOf(0.0f to Color.White, 0.46f to Color(0xFFEBF4FA), 0.80f to Color(0xFFB2CCE0), 1.0f to Color(0xFF85A7C2))
                },
                center = Offset(x - rx * 0.25f, y - ry * 0.36f),
                radius = rad
            )
        )
        clipPath(mPath) {
            val fireR = (rx * 1.25f).coerceAtLeast(1f)
            drawCircle(
                brush = Brush.radialGradient(
                    colorStops = arrayOf(
                        0.0f to Color(0xFFFFD686).copy(alpha = if (isDark) 0.56f else 0.24f),
                        0.55f to Color(0xFFFFB85E).copy(alpha = if (isDark) 0.18f else 0.07f),
                        1.0f to Color.Transparent
                    ),
                    center = Offset(x + rx * 0.85f, y - ry * 0.05f),
                    radius = fireR
                ),
                radius = fireR,
                center = Offset(x + rx * 0.85f, y - ry * 0.05f)
            )
            val dimpleCol = if (isDark) Color(0x29203854) else Color(0x1F5C809C)
            drawCenteredOval(x - rx * 0.34f, y + ry * 0.18f, rx * 0.24f, ry * 0.14f, dimpleCol, rotDeg = 14.3f)
            drawCenteredOval(x + rx * 0.12f, y + ry * 0.36f, rx * 0.20f, ry * 0.11f, dimpleCol, rotDeg = -11.5f)
            if (withHatShadow) {
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(if (isDark) Color(0x8F0E1C30) else Color(0x6142627E), Color.Transparent),
                        startY = y - ry,
                        endY = (y - ry * 0.08f).coerceAtLeast(y - ry + 1f)
                    ),
                    topLeft = Offset(x - rx * 1.2f, y - ry * 1.2f),
                    size = Size(rx * 2.4f, ry * 1.15f)
                )
            }
            drawCenteredOval(x - rx * 0.26f, y - ry * 0.32f, rx * 0.34f, ry * 0.20f, if (isDark) Color(0x2EF0FAFF) else Color(0x80FFFFFF), rotDeg = -20f)
        }
    }

    drawSnowMound(cx, yBot, rBotX, rBotY, 1.1f, withHatShadow = false)
    drawOval(
        brush = Brush.verticalGradient(
            colors = if (isDark) listOf(Color(0x8F84AED4), Color.Transparent) else listOf(Color(0xEBF0F8FC), Color.Transparent),
            startY = baseY - 3.6f * s,
            endY = baseY + 2.6f * s
        ),
        topLeft = Offset(cx - rBotX * 1.18f, baseY - 0.4f * s - 3.1f * s),
        size = Size(rBotX * 2.36f, 6.2f * s)
    )
    drawCenteredOval(cx, yMid + rMidY * 0.72f, rMidX * 0.82f, 2.2f * s, if (isDark) Color(0x70102036) else Color(0x474A6C8A))
    drawSnowMound(cx + 0.3f * s, yMid, rMidX, rMidY, 2.7f, withHatShadow = false)
    drawSnowMound(cx + 0.1f * s, yHead, rHeadX, rHeadY, 4.3f, withHatShadow = true)

    // 4. Faceted coal buttons & eyes with subtle hearth catchlight
    val coalPath = Path()
    fun drawCoal(px: Float, py: Float, rad: Float, rotDeg: Float, warmGlint: Boolean) {
        drawCenteredOval(px - 0.2f * s, py + 0.45f * s, rad * 1.05f, rad * 0.7f, if (isDark) Color(0x7A14263C) else Color(0x574E6C86))
        translate(left = px, top = py) {
            rotate(degrees = rotDeg, pivot = Offset.Zero) {
                coalPath.reset()
                coalPath.moveTo(-rad, -rad * 0.3f); coalPath.lineTo(-rad * 0.3f, -rad * 0.95f)
                coalPath.lineTo(rad * 0.75f, -rad * 0.7f); coalPath.lineTo(rad, rad * 0.25f)
                coalPath.lineTo(rad * 0.2f, rad * 0.95f); coalPath.lineTo(-rad * 0.8f, rad * 0.65f); coalPath.close()
                drawPath(coalPath, color = if (isDark) Color(0xFF121820) else Color(0xFF1E262A))
                val glintCol = if (warmGlint) (if (isDark) Color(0x94FFE0A8) else Color(0x7AFFFAF0))
                else (if (isDark) Color(0x47FFE0B2) else Color(0x42FFFFFF))
                drawCircle(color = glintCol, radius = rad * 0.30f, center = Offset(rad * 0.24f, -rad * 0.26f))
            }
        }
    }
    drawCoal(cx + 1.0f * s, yMid - 1.8f * s, 1.02f * s, 11.5f, false)
    drawCoal(cx + 1.2f * s, yMid + 1.6f * s, 1.12f * s, 63f, false)
    drawCoal(cx + 1.0f * s, yMid + 5.2f * s, 1.05f * s, -28f, false)

    // 5. Ribbed knitted crimson wool scarf with folded knot & fringe
    val scarfY = yHead + rHeadY * 0.74f
    drawCenteredOval(cx + 0.2f * s, scarfY + 2.6f * s, rHeadX * 0.96f, 1.8f * s, if (isDark) Color(0x70122238) else Color(0x4754728A))

    val tailPath = Path().apply {
        moveTo(cx - 2.6f * s, scarfY + 0.4f * s)
        cubicTo(cx - 5.2f * s, scarfY + 3.4f * s, cx - 6.6f * s, scarfY + 6.8f * s, cx - 6.2f * s, scarfY + 10.0f * s)
        lineTo(cx - 2.4f * s, scarfY + 9.4f * s)
        cubicTo(cx - 2.4f * s, scarfY + 6.2f * s, cx - 1.6f * s, scarfY + 3.4f * s, cx + 0.2f * s, scarfY + 1.2f * s)
        close()
    }
    drawPath(
        tailPath,
        brush = Brush.linearGradient(
            colorStops = if (isDark) arrayOf(0.0f to Color(0xFF78111D), 0.6f to Color(0xFFA61B29), 1.0f to Color(0xFF6E0F1A))
            else arrayOf(0.0f to Color(0xFF80121E), 0.6f to Color(0xFFA61A28), 1.0f to Color(0xFF7C111C)),
            start = Offset(cx - 5f * s, scarfY),
            end = Offset(cx - 2f * s, scarfY + 10f * s)
        )
    )
    drawLine(
        color = if (isDark) Color(0xBFF4CC70) else Color(0xD9E2B85C),
        start = Offset(cx - 5.9f * s, scarfY + 8.3f * s),
        end = Offset(cx - 2.6f * s, scarfY + 7.9f * s),
        strokeWidth = maxOf(0.6f, 0.75f * s)
    )
    val fringeCol = if (isDark) Color(0xFF941724) else Color(0xFF961624)
    for (f in 0 until 4) {
        val fx = cx - 5.8f * s + f * 1.05f * s
        drawLine(fringeCol, Offset(fx, scarfY + 9.6f * s), Offset(fx - 0.3f * s, scarfY + 11.4f * s), strokeWidth = maxOf(0.45f, 0.52f * s))
    }

    val collarPath = Path().apply {
        moveTo(cx - rHeadX * 0.96f, scarfY - 1.2f * s)
        quadraticTo(cx, scarfY + 0.5f * s, cx + rHeadX * 0.98f, scarfY - 1.0f * s)
        quadraticTo(cx + rHeadX * 1.06f, scarfY + 1.0f * s, cx + rHeadX * 0.92f, scarfY + 2.3f * s)
        quadraticTo(cx, scarfY + 3.4f * s, cx - rHeadX * 0.94f, scarfY + 2.1f * s)
        quadraticTo(cx - rHeadX * 1.04f, scarfY + 0.6f * s, cx - rHeadX * 0.96f, scarfY - 1.2f * s)
        close()
    }
    drawPath(
        collarPath,
        brush = Brush.horizontalGradient(
            colorStops = if (isDark) arrayOf(0.0f to Color(0xFF680E18), 0.48f to Color(0xFFAC1B2A), 1.0f to Color(0xFFDA3838))
            else arrayOf(0.0f to Color(0xFF7A111D), 0.48f to Color(0xFFB41B2A), 1.0f to Color(0xFFC82232)),
            startX = cx - rHeadX,
            endX = cx + rHeadX
        )
    )
    for (k in -3..3) {
        val kx = cx + k * 1.45f * s
        drawLine(Color(0x29000000), Offset(kx, scarfY - 0.4f * s), Offset(kx - 0.2f * s, scarfY + 2.3f * s), strokeWidth = maxOf(0.45f, 0.5f * s))
    }
    drawCenteredOval(cx - 2.2f * s, scarfY + 1.2f * s, 2.2f * s, 1.75f * s, if (isDark) Color(0xFFBE2232) else Color(0xFFC21E2E), rotDeg = -14.3f)

    // 6. Coal eyes & 3D shaded garden carrot with subtle organic root grooves
    drawCoal(cx - 1.3f * s, yHead - 1.1f * s, 0.76f * s, 23f, true)
    drawCoal(cx + 2.2f * s, yHead - 1.1f * s, 0.76f * s, -17f, true)

    val carShadow = Path().apply {
        moveTo(cx + 0.7f * s, yHead + 1.2f * s); lineTo(cx + 5.7f * s, yHead + 1.9f * s); lineTo(cx + 0.8f * s, yHead + 2.5f * s); close()
    }
    drawPath(carShadow, color = if (isDark) Color(0x6114263C) else Color(0x4254728A))

    val carPath = Path().apply {
        moveTo(cx + 0.7f * s, yHead - 0.05f * s)
        quadraticTo(cx + 3.5f * s, yHead + 0.15f * s, cx + 6.4f * s, yHead + 1.05f * s)
        quadraticTo(cx + 3.4f * s, yHead + 1.72f * s, cx + 0.7f * s, yHead + 1.85f * s)
        quadraticTo(cx + 0.2f * s, yHead + 0.9f * s, cx + 0.7f * s, yHead - 0.05f * s)
        close()
    }
    drawPath(
        carPath,
        brush = Brush.verticalGradient(
            colorStops = arrayOf(0.0f to Color(0xFFFFA248), 0.55f to Color(0xFFDF641E), 1.0f to Color(0xFF8A320A)),
            startY = yHead - 0.2f * s,
            endY = yHead + 2.1f * s
        )
    )
    drawLine(Color(0x59742A0A), Offset(cx + 2.1f * s, yHead + 0.3f * s), Offset(cx + 2.0f * s, yHead + 1.45f * s), strokeWidth = maxOf(0.4f, 0.45f * s))
    drawLine(Color(0x59742A0A), Offset(cx + 3.6f * s, yHead + 0.5f * s), Offset(cx + 3.5f * s, yHead + 1.40f * s), strokeWidth = maxOf(0.4f, 0.45f * s))

    // 7. Brushed wool-felt coachman top hat with crimson silk ribbon, holly sprig & snow pillow
    translate(left = cx - 0.3f * s, top = yHead - rHeadY * 0.74f) {
        rotate(degrees = -4.9f, pivot = Offset.Zero) {
            val brimPath = Path().apply {
                moveTo(-7.6f * s, -0.4f * s); quadraticTo(0f, 1.4f * s, 7.6f * s, -0.4f * s)
                quadraticTo(8.0f * s, 0.8f * s, 6.8f * s, 1.4f * s); quadraticTo(0f, 2.5f * s, -6.8f * s, 1.4f * s)
                quadraticTo(-8.0f * s, 0.8f * s, -7.6f * s, -0.4f * s); close()
            }
            drawPath(
                brimPath,
                brush = Brush.horizontalGradient(
                    colorStops = if (isDark) arrayOf(0.0f to Color(0xFF111822), 0.7f to Color(0xFF242F3B), 1.0f to Color(0xFF3D342E))
                    else arrayOf(0.0f to Color(0xFF1E272C), 0.7f to Color(0xFF354047), 1.0f to Color(0xFF404A50)),
                    startX = -7.5f * s,
                    endX = 7.5f * s
                )
            )
            val crownPath = Path().apply {
                moveTo(-4.5f * s, 0.2f * s); quadraticTo(-4.7f * s, -3.8f * s, -5.2f * s, -7.4f * s)
                quadraticTo(0f, -8.3f * s, 5.2f * s, -7.4f * s); quadraticTo(4.7f * s, -3.8f * s, 4.5f * s, 0.2f * s)
                quadraticTo(0f, 1.0f * s, -4.5f * s, 0.2f * s); close()
            }
            drawPath(
                crownPath,
                brush = Brush.horizontalGradient(
                    colorStops = if (isDark) arrayOf(0.0f to Color(0xFF141C26), 0.45f to Color(0xFF263442), 0.75f to Color(0xFF1D2630), 1.0f to Color(0xFF3E332D))
                    else arrayOf(0.0f to Color(0xFF242E34), 0.45f to Color(0xFF38454D), 0.75f to Color(0xFF2C373E), 1.0f to Color(0xFF47525A)),
                    startX = -5f * s,
                    endX = 5f * s
                )
            )
            val bandPath = Path().apply {
                moveTo(-4.55f * s, -1.6f * s); quadraticTo(0f, -0.8f * s, 4.55f * s, -1.6f * s)
                lineTo(4.5f * s, 0f); quadraticTo(0f, 0.8f * s, -4.5f * s, 0f); close()
            }
            drawPath(bandPath, color = if (isDark) Color(0xFFB61E2C) else Color(0xFFB81C2B))

            val hollyCol = if (isDark) Color(0xFF1A5E36) else Color(0xFF186238)
            drawCenteredOval(2.6f * s, -1.5f * s, 2.0f * s, 0.85f * s, hollyCol, rotDeg = -25.8f)
            drawCenteredOval(3.6f * s, -0.8f * s, 1.6f * s, 0.75f * s, hollyCol, rotDeg = 14.3f)
            drawCircle(color = Color(0xFFE8293A), radius = 0.56f * s, center = Offset(2.5f * s, -1.0f * s))
            drawCircle(color = Color(0xFFE8293A), radius = 0.50f * s, center = Offset(3.2f * s, -1.4f * s))
            drawCircle(color = Color(0xA6FFFFFF), radius = 0.18f * s, center = Offset(2.35f * s, -1.15f * s))

            val snowCap = Path().apply {
                moveTo(-5.4f * s, -7.1f * s); cubicTo(-3.2f * s, -9.4f * s, 1.4f * s, -8.9f * s, 4.0f * s, -7.6f * s)
                quadraticTo(0.2f * s, -7.1f * s, -5.0f * s, -6.3f * s); close()
            }
            drawPath(snowCap, color = if (isDark) Color(0xFFDDF0FA) else Color.White)
        }
    }
}

private fun DrawScope.drawCenteredOval(
    cx: Float,
    cy: Float,
    rx: Float,
    ry: Float,
    color: Color,
    rotDeg: Float = 0f
) {
    if (rx <= 0f || ry <= 0f) return
    if (rotDeg == 0f) {
        drawOval(color = color, topLeft = Offset(cx - rx, cy - ry), size = Size(rx * 2f, ry * 2f))
    } else {
        rotate(degrees = rotDeg, pivot = Offset(cx, cy)) {
            drawOval(color = color, topLeft = Offset(cx - rx, cy - ry), size = Size(rx * 2f, ry * 2f))
        }
    }
}

private fun DrawScope.drawSoftEllipticalGlow(
    cx: Float,
    cy: Float,
    rx: Float,
    ry: Float,
    rotDeg: Float,
    innerColor: Color,
    midColor: Color
) {
    val safeRx = rx.coerceAtLeast(1f)
    val safeRy = ry.coerceAtLeast(1f)
    translate(left = cx, top = cy) {
        rotate(degrees = rotDeg, pivot = Offset.Zero) {
            scale(scaleX = safeRx, scaleY = safeRy, pivot = Offset.Zero) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colorStops = arrayOf(0.0f to innerColor, 0.58f to midColor, 1.0f to Color.Transparent),
                        center = Offset.Zero,
                        radius = 1f
                    ),
                    radius = 1f,
                    center = Offset.Zero
                )
            }
        }
    }
}
