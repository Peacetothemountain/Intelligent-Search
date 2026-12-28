package com.pixel.intelligentsearch.core.ui

import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.graphics.Path as AndroidPath
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.core.graphics.withTranslation
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.pixel.intelligentsearch.core.performance.ADPFThermalManager
import com.pixel.intelligentsearch.core.theme.isDark
import com.pixel.intelligentsearch.core.ui.expressive.ExpressiveCornerTokens
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Motion phase rendered by [ParticlePresenceMedallion] and [ParticlePresenceVaultStage] (NG Designs).
 * - [Converging]: smooth `C¹` breathing gravitational sphere collapse & expansion (AI Asking / Sealing AES-256).
 * - [Reading]: tilted latitude-band scanner globe with traveling luminous band (Reading / Verifying Archive).
 * - [DraftingMobius]: true 3D parametric Möbius strip with depth-sorted normal-lit velvet ribbon quads,
 *   continuous `4π` boundary hairline, symmetric cross-seam tint, and streaming woven dots.
 */
internal enum class ParticlePresenceMode {
    Converging,
    Reading,
    DraftingMobius
}

@Immutable
private data class ParticlePresencePalette(
    val isDark: Boolean,
    val wellCenter: Color,
    val wellEdge: Color,
    val plateCore: Color,
    val plateMid: Color,
    val plateRim: Color,
    val auroraMain: Color,
    val auroraWarm: Color,
    val auroraCool: Color,
    val auroraDeep: Color,
    val primaryDot: Color,
    val miniDot: Color,
    val coreLight: Color
)

private fun particlePresencePalette(scheme: ColorScheme): ParticlePresencePalette {
    val dark = scheme.isDark
    return if (dark) {
        ParticlePresencePalette(
            isDark = true,
            wellCenter = lerp(Color(0xFF181920), scheme.primaryContainer, 0.14f),
            wellEdge = lerp(Color(0xFF0B0C10), scheme.surfaceContainerLowest, 0.20f),
            plateCore = lerp(Color(0xFF080608), scheme.primaryContainer, 0.08f),
            plateMid = lerp(Color(0xFF281B26), scheme.primaryContainer, 0.56f),
            plateRim = lerp(scheme.primaryContainer, scheme.primary, 0.44f),
            auroraMain = lerp(scheme.primary, scheme.tertiary, 0.16f),
            auroraWarm = lerp(scheme.tertiary, Color.White, 0.22f),
            auroraCool = lerp(scheme.secondary, scheme.primary, 0.52f),
            auroraDeep = lerp(scheme.primaryContainer, scheme.primary, 0.30f),
            primaryDot = lerp(scheme.primary, Color.White, 0.44f),
            miniDot = lerp(scheme.onPrimaryContainer, Color.White, 0.22f),
            coreLight = lerp(scheme.primary, Color.White, 0.78f)
        )
    } else {
        ParticlePresencePalette(
            isDark = false,
            wellCenter = Color.White,
            wellEdge = lerp(scheme.surfaceContainerHigh, scheme.primaryContainer, 0.26f),
            plateCore = Color.White,
            plateMid = lerp(scheme.surfaceContainerLowest, scheme.primaryContainer, 0.54f),
            plateRim = lerp(scheme.primaryContainer, scheme.primary, 0.36f),
            auroraMain = lerp(scheme.primary, scheme.tertiary, 0.16f),
            auroraWarm = lerp(scheme.tertiary, scheme.primary, 0.24f),
            auroraCool = lerp(scheme.secondary, scheme.primary, 0.58f),
            auroraDeep = lerp(scheme.primary, scheme.onPrimaryContainer, 0.24f),
            primaryDot = lerp(scheme.primary, scheme.onPrimaryContainer, 0.26f),
            miniDot = scheme.onPrimaryContainer,
            coreLight = scheme.primaryContainer
        )
    }
}

/**
 * Compact `48.dp` M3 Expressive medallion for live streaming AI answer headers (`AiAnswerCard`).
 * Uses [ExpressiveCornerTokens.ShapeMedium] to match [AnswerHeader]'s static badge shape seamlessly,
 * harmonizes dot colors directly with `onPrimaryContainer`, paces smoothly at ~45 Hz without
 * waking Choreographer on skipped frames, and yields back to the static icon on completion.
 */
@Composable
internal fun ParticlePresenceMedallion(
    mode: ParticlePresenceMode,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(48.dp)
            .clip(ExpressiveCornerTokens.ShapeMedium)
            .background(scheme.primaryContainer)
            .clearAndSetSemantics {}
    ) {
        ParticlePresenceCanvas(
            mode = mode,
            isMini = true,
            showVelvetBackdrop = false,
            paused = false,
            modifier = Modifier.fillMaxSize()
        )
    }
}

/**
 * Full-size interactive 3D particle presence sculpture for the Encrypted Backup Vault Hero card.
 * Supports smooth 300ms crossfade morphs between modes, pointer magnetic parting, viewport &
 * IME/dialog auto-pausing, and automatic fallbacks for Remove Animations, Battery Saver (30 Hz),
 * and physical thermal throttle.
 */
@Composable
internal fun ParticlePresenceVaultStage(
    mode: ParticlePresenceMode,
    modifier: Modifier = Modifier,
    paused: Boolean = false
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.clearAndSetSemantics {}
    ) {
        ParticlePresenceCanvas(
            mode = mode,
            isMini = false,
            showVelvetBackdrop = true,
            paused = paused,
            modifier = Modifier.fillMaxSize()
        )
    }
}

@Composable
private fun ParticlePresenceCanvas(
    mode: ParticlePresenceMode,
    isMini: Boolean,
    showVelvetBackdrop: Boolean,
    paused: Boolean,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val palette = remember(scheme) { particlePresencePalette(scheme) }
    val animationsEnabled by rememberAnimationsEnabled()
    val powerSave by rememberPowerSaveMode()
    val rawThermal by ADPFThermalManager.sharedRawThermalThrottleLevel.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    val view = LocalView.current
    val density = LocalDensity.current

    val staticMode = !animationsEnabled || rawThermal >= ADPFThermalManager.ThermalThrottleLevel.SEVERE
    val lowPower = powerSave || rawThermal >= ADPFThermalManager.ThermalThrottleLevel.MODERATE

    var inViewport by remember { mutableStateOf(true) }
    val isPaused by rememberUpdatedState(paused)
    val scene = remember { ParticlePresenceScene(mode) }
    val renderer = remember { ParticlePresenceRenderer() }
    val frameTick = remember { mutableIntStateOf(0) }

    LaunchedEffect(mode, staticMode) {
        if (staticMode || isPaused) {
            scene.snapToMode(mode)
            frameTick.intValue++
        } else {
            scene.transitionTo(mode)
        }
    }

    LaunchedEffect(staticMode, paused) {
        if (staticMode || paused) scene.setPointer(0f, 0f, false)
    }

    LaunchedEffect(staticMode, lowPower, inViewport, paused, isMini, lifecycleOwner) {
        if (staticMode) {
            scene.snapToMode(mode)
            frameTick.intValue++
            return@LaunchedEffect
        }
        if (!inViewport || paused) return@LaunchedEffect

        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var lastNanos = 0L
            // Sleep cleanly before withFrameNanos so Choreographer never wakes just to drop frames:
            // ~30 Hz in Battery Saver/MODERATE, ~45 Hz for compact medallion, ~60 Hz for Vault Hero.
            val delayMs = when {
                lowPower -> 28L
                isMini -> 18L
                else -> 12L
            }
            val minStepNanos = when {
                lowPower -> 29_000_000L
                isMini -> 19_000_000L
                else -> 14_000_000L
            }
            while (isActive) {
                if (lastNanos != 0L) delay(delayMs)
                withFrameNanos { frameNanos ->
                    if (lastNanos == 0L) {
                        lastNanos = frameNanos
                    } else if (frameNanos - lastNanos >= minStepNanos) {
                        val dt = ((frameNanos - lastNanos) * 1e-9f).coerceIn(0.001f, 0.05f)
                        lastNanos = frameNanos
                        scene.stepClock(dt)
                        frameTick.intValue++
                    }
                }
            }
        }
    }

    Canvas(
        modifier = modifier
            .onGloballyPositioned { coords ->
                val bounds = coords.boundsInWindow()
                val winH = view.height.toFloat().coerceAtLeast(1f)
                val winW = view.width.toFloat().coerceAtLeast(1f)
                inViewport = bounds.width > 0f && bounds.height > 0f &&
                    bounds.bottom > 0f && bounds.top < winH &&
                    bounds.right > 0f && bounds.left < winW
            }
            .then(
                if (!isMini && !staticMode && !paused) {
                    Modifier.pointerInput(Unit) {
                        try {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    val active = event.changes.firstOrNull { it.pressed }
                                    if (active != null) {
                                        scene.setPointer(active.position.x, active.position.y, true)
                                    } else if (scene.pointerActive) {
                                        scene.setPointer(0f, 0f, false)
                                    }
                                }
                            }
                        } finally {
                            scene.setPointer(0f, 0f, false)
                        }
                    }
                } else {
                    Modifier
                }
            )
    ) {
        val tick = frameTick.intValue
        @Suppress("UNUSED_EXPRESSION")
        tick
        if (size.width <= 1f || size.height <= 1f) return@Canvas
        drawIntoCanvas { canvas ->
            renderer.draw(
                canvas = canvas.nativeCanvas,
                width = size.width,
                height = size.height,
                dpPx = density.density,
                scene = scene,
                palette = palette,
                isMini = isMini,
                showVelvetBackdrop = showVelvetBackdrop,
                lowPower = lowPower,
                staticMode = staticMode
            )
        }
    }
}

private const val VAULT_N = 220
private const val MOBIUS_MAX_SEGS = 72
private const val MOBIUS_MAX_EDGE = 144
private const val MOBIUS_MAX_LANES = 5
private const val MOBIUS_MAX_PER_LANE = 36
private const val MAX_MOBIUS_ITEMS = MOBIUS_MAX_SEGS + MOBIUS_MAX_EDGE + MOBIUS_MAX_LANES * MOBIUS_MAX_PER_LANE + 8
private const val ITEM_QUAD = 0
private const val ITEM_DOT = 1
private const val TWO_PI = (PI * 2.0).toFloat()
private const val FOUR_PI = (PI * 4.0).toFloat()
private val MOBIUS_LANES_FULL = floatArrayOf(-0.66f, -0.33f, 0f, 0.33f, 0.66f)
private val MOBIUS_LANES_COMPACT = floatArrayOf(-0.45f, 0f, 0.45f)
private val CIURA_GAPS = intArrayOf(301, 132, 57, 23, 10, 4, 1)

/**
 * Pure Kotlin Structure-of-Arrays 3D state for [ParticlePresenceCanvas] with smooth crossfade
 * mode transitions and zero per-frame allocations.
 */
private class ParticlePresenceScene(initialMode: ParticlePresenceMode) {
    var clock = 1.65f
        private set
    var lastDt = 0.016f
        private set
    var stepSeq = 0
        private set
    var currentMode: ParticlePresenceMode = initialMode
        private set
    var previousMode: ParticlePresenceMode? = null
        private set
    var modeBlend = 1f
        private set

    var pointerActive = false
        private set
    var pointerX = 0f
        private set
    var pointerY = 0f
        private set

    val x = FloatArray(VAULT_N)
    val y = FloatArray(VAULT_N)
    val z = FloatArray(VAULT_N)
    val vx = FloatArray(VAULT_N)
    val vy = FloatArray(VAULT_N)
    val vz = FloatArray(VAULT_N)
    val sphX = FloatArray(VAULT_N)
    val sphY = FloatArray(VAULT_N)
    val sphZ = FloatArray(VAULT_N)
    val sphR = FloatArray(VAULT_N)
    val lat = FloatArray(VAULT_N)
    val lon = FloatArray(VAULT_N)
    val seed = FloatArray(VAULT_N)
    val sat = BooleanArray(VAULT_N)

    private var rng = 0x73C19E25L

    init {
        val golden = (PI * (3.0 - sqrt(5.0))).toFloat()
        for (i in 0 until VAULT_N) {
            val yy = 1f - ((i + 0.5f) / VAULT_N) * 2f
            val rr = sqrt(max(0f, 1f - yy * yy))
            val th = golden * i
            val band = ((i.toFloat() / VAULT_N) * 11f).toInt().coerceIn(0, 10)
            val bLat = ((band / 10f) * 2f - 1f) * (PI.toFloat() * 0.42f)
            val sx = cos(th) * rr
            val sz = sin(th) * rr
            val sR = 0.78f + nextRand() * 0.24f
            sphX[i] = sx
            sphY[i] = yy
            sphZ[i] = sz
            sphR[i] = sR
            x[i] = sx * sR
            y[i] = yy * sR
            z[i] = sz * sR
            lat[i] = bLat
            lon[i] = ((i % 24) / 24f) * TWO_PI + band * 0.35f
            seed[i] = nextRand()
            sat[i] = nextRand() < 0.16f
        }
    }

    private fun nextRand(): Float {
        rng = (rng * 1664525L + 1013904223L) and 0xFFFFFFFFL
        return (rng.toDouble() / 4294967296.0).toFloat()
    }

    fun stepClock(dt: Float) {
        lastDt = dt
        stepSeq++
        clock += dt
        if (modeBlend < 1f) {
            modeBlend = (modeBlend + dt / 0.30f).coerceAtMost(1f)
            if (modeBlend >= 1f) previousMode = null
        }
    }

    fun setPointer(px: Float, py: Float, active: Boolean) {
        pointerX = px
        pointerY = py
        pointerActive = active
    }

    fun transitionTo(next: ParticlePresenceMode) {
        if (next == currentMode) return
        val involvesMobius = next == ParticlePresenceMode.DraftingMobius ||
            currentMode == ParticlePresenceMode.DraftingMobius
        if (involvesMobius) {
            previousMode = currentMode
            currentMode = next
            modeBlend = 0f
            // Soft spring bloom when entering orb mode from Möbius so particles never clip the 132dp card
            if (next != ParticlePresenceMode.DraftingMobius) {
                scatterSoft()
            }
        } else {
            previousMode = null
            currentMode = next
            modeBlend = 1f
            scatterSoft()
        }
    }

    private fun scatterSoft() {
        for (i in 0 until VAULT_N) {
            val a = seed[i] * TWO_PI
            vx[i] += cos(a) * 1.10f
            vy[i] += sin(a) * 1.10f
            vz[i] += (seed[i] - 0.5f) * 1.25f
        }
    }

    fun snapToMode(mode: ParticlePresenceMode) {
        currentMode = mode
        previousMode = null
        modeBlend = 1f
        clock = 1.65f
        val tilt = 0.24f
        val ct = cos(tilt)
        val st = sin(tilt)
        for (i in 0 until VAULT_N) {
            if (mode == ParticlePresenceMode.Reading) {
                val l = lon[i] + clock * 0.55f
                val cl = cos(lat[i])
                val bx = 0.94f * cl * cos(l)
                val by = 0.94f * sin(lat[i])
                val bz = 0.94f * cl * sin(l)
                x[i] = bx
                y[i] = by * ct - bz * st
                z[i] = by * st + bz * ct
            } else {
                x[i] = sphX[i] * sphR[i]
                y[i] = sphY[i] * sphR[i]
                z[i] = sphZ[i] * sphR[i]
            }
            vx[i] = 0f
            vy[i] = 0f
            vz[i] = 0f
        }
    }
}

/**
 * Zero-allocation native Canvas renderer for [ParticlePresenceMode.Converging],
 * [ParticlePresenceMode.Reading], and [ParticlePresenceMode.DraftingMobius].
 * Uses immutable two-circle unit `RadialGradient`s via Canvas `translate`/`scale` (0 JNI shader
 * churn), Ciura-gap Shell sort, overlapping seam-free Möbius quads, symmetric `abs(vNorm)` tint,
 * smooth `C¹` collapse curve, and `stepSeq`-decoupled spring stepping.
 */
private class ParticlePresenceRenderer {
    private val itemKind = IntArray(MAX_MOBIUS_ITEMS)
    private val itemZ = FloatArray(MAX_MOBIUS_ITEMS)
    private val q00x = FloatArray(MAX_MOBIUS_ITEMS)
    private val q00y = FloatArray(MAX_MOBIUS_ITEMS)
    private val q01x = FloatArray(MAX_MOBIUS_ITEMS)
    private val q01y = FloatArray(MAX_MOBIUS_ITEMS)
    private val q11x = FloatArray(MAX_MOBIUS_ITEMS)
    private val q11y = FloatArray(MAX_MOBIUS_ITEMS)
    private val q10x = FloatArray(MAX_MOBIUS_ITEMS)
    private val q10y = FloatArray(MAX_MOBIUS_ITEMS)
    private val qFacing = FloatArray(MAX_MOBIUS_ITEMS)
    private val qKeyLight = FloatArray(MAX_MOBIUS_ITEMS)
    private val qDepth = FloatArray(MAX_MOBIUS_ITEMS)
    private val qUm = FloatArray(MAX_MOBIUS_ITEMS)

    private val dotX = FloatArray(MAX_MOBIUS_ITEMS)
    private val dotY = FloatArray(MAX_MOBIUS_ITEMS)
    private val dotR = FloatArray(MAX_MOBIUS_ITEMS)
    private val dotAlpha = FloatArray(MAX_MOBIUS_ITEMS)
    private val dotColor = IntArray(MAX_MOBIUS_ITEMS)
    private val sortIdx = IntArray(MAX_MOBIUS_ITEMS)

    private val tmp3 = FloatArray(3)
    private val p00 = FloatArray(3)
    private val p01 = FloatArray(3)
    private val p11 = FloatArray(3)
    private val p10 = FloatArray(3)

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val gradPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val quadPath = AndroidPath()

    private var cachedPalette: ParticlePresencePalette? = null
    private var wellGrad: RadialGradient? = null
    private var coreBodyGrad: RadialGradient? = null
    private var lastIntegratedStepSeq = -1

    private fun ensureBackdropGradients(p: ParticlePresencePalette) {
        if (cachedPalette == p && wellGrad != null && coreBodyGrad != null) return
        cachedPalette = p
        wellGrad = RadialGradient(
            0f, 0f, 1f,
            intArrayOf(p.wellCenter.toArgb(), p.wellEdge.toArgb()),
            floatArrayOf(0.08f, 1f),
            Shader.TileMode.CLAMP
        )
        // Two-circle API 31+ focal RadialGradient: specular highlight shifted (-0.22, -0.28),
        // outer rim strictly centered at (0, 0, r=1f) so the velvet backdrop sphere is perfectly centered!
        coreBodyGrad = if (p.isDark) {
            RadialGradient(
                -0.22f, -0.28f, 0f,
                0f, 0f, 1f,
                longArrayOf(
                    AndroidColor.pack(withAlphaArgb(p.plateMid, 0.72f)),
                    AndroidColor.pack(withAlphaArgb(p.plateCore, 0.92f)),
                    AndroidColor.pack(withAlphaArgb(p.plateRim, 0.34f)),
                    AndroidColor.pack(withAlphaArgb(p.plateRim, 0f))
                ),
                floatArrayOf(0f, 0.68f, 0.94f, 1f),
                Shader.TileMode.CLAMP
            )
        } else {
            RadialGradient(
                -0.22f, -0.28f, 0f,
                0f, 0f, 1f,
                longArrayOf(
                    AndroidColor.pack(AndroidColor.WHITE),
                    AndroidColor.pack(withAlphaArgb(p.plateMid, 0.62f)),
                    AndroidColor.pack(withAlphaArgb(p.plateRim, 0.30f)),
                    AndroidColor.pack(withAlphaArgb(p.plateRim, 0f))
                ),
                floatArrayOf(0f, 0.70f, 0.93f, 1f),
                Shader.TileMode.CLAMP
            )
        }
    }

    private fun evalMobius3D(
        u: Float,
        vNorm: Float,
        rMob: Float,
        halfW: Float,
        cxR: Float,
        sxR: Float,
        cyR: Float,
        syR: Float,
        czR: Float,
        szR: Float,
        out: FloatArray
    ) {
        val h = u * 0.5f
        val ch = cos(h)
        val sh = sin(h)
        val cu = cos(u)
        val su = sin(u)
        val v = vNorm * halfW
        val rad = rMob + v * ch
        val x0 = rad * cu
        val y0 = rad * su
        val z0 = v * sh

        val y1 = y0 * cxR - z0 * sxR
        val z1 = y0 * sxR + z0 * cxR

        val x2 = x0 * cyR + z1 * syR
        val z2 = -x0 * syR + z1 * cyR

        out[0] = x2 * czR - y1 * szR
        out[1] = x2 * szR + y1 * czR
        out[2] = z2
    }

    fun draw(
        canvas: android.graphics.Canvas,
        width: Float,
        height: Float,
        dpPx: Float,
        scene: ParticlePresenceScene,
        palette: ParticlePresencePalette,
        isMini: Boolean,
        showVelvetBackdrop: Boolean,
        lowPower: Boolean,
        staticMode: Boolean
    ) {
        val cx = width * 0.5f
        val cy = if (showVelvetBackdrop) height * 0.51f else height * 0.5f
        val scR = if (isMini) min(width, height) * 0.34f else min(width, height) * 0.42f

        if (showVelvetBackdrop) {
            ensureBackdropGradients(palette)
            // Transform Canvas instead of mutating Shader.setLocalMatrix (0 native JNI reallocations!)
            val wellR = max(width, height) * 0.72f
            gradPaint.shader = wellGrad
            gradPaint.alpha = 255
            canvas.withTranslation(cx, height * 0.55f) {
                scale(wellR, wellR)
                drawRect(-1.5f, -1.5f, 1.5f, 1.5f, gradPaint)
            }

            val bodyR = scR * 1.02f
            gradPaint.shader = coreBodyGrad
            gradPaint.alpha = 255
            canvas.withTranslation(cx, cy) {
                scale(bodyR, bodyR)
                drawCircle(0f, 0f, 1f, gradPaint)
            }
        }

        val t = if (staticMode) 1.65f else scene.clock
        val renderR = if (isMini) scR else scR * 0.98f
        val shouldIntegrate = !staticMode && scene.stepSeq != lastIntegratedStepSeq
        if (shouldIntegrate) lastIntegratedStepSeq = scene.stepSeq

        val prev = scene.previousMode
        val blend = smoothStep(0f, 1f, scene.modeBlend)
        if (prev != null && blend < 0.995f) {
            val outAlpha = 1f - blend
            val outScale = 1f - 0.08f * blend
            if (outAlpha > 0.01f) {
                drawMode(canvas, cx, cy, renderR * outScale, dpPx, scene, palette, prev, t, isMini, lowPower, staticMode, false, outAlpha)
            }
            val inScale = 0.92f + 0.08f * blend
            drawMode(canvas, cx, cy, renderR * inScale, dpPx, scene, palette, scene.currentMode, t, isMini, lowPower, staticMode, shouldIntegrate, blend)
        } else {
            drawMode(canvas, cx, cy, renderR, dpPx, scene, palette, scene.currentMode, t, isMini, lowPower, staticMode, shouldIntegrate, 1f)
        }
    }

    private fun drawMode(
        canvas: android.graphics.Canvas,
        cx: Float,
        cy: Float,
        rPx: Float,
        dpPx: Float,
        scene: ParticlePresenceScene,
        palette: ParticlePresencePalette,
        mode: ParticlePresenceMode,
        t: Float,
        isMini: Boolean,
        lowPower: Boolean,
        staticMode: Boolean,
        shouldIntegrate: Boolean,
        alphaMul: Float
    ) {
        if (mode == ParticlePresenceMode.DraftingMobius) {
            drawMobiusStrip(canvas, cx, cy, rPx, dpPx, scene, palette, t, isMini, lowPower, staticMode, alphaMul)
        } else {
            drawOrbParticles(canvas, cx, cy, rPx, dpPx, scene, palette, mode, t, isMini, lowPower, staticMode, shouldIntegrate, alphaMul)
        }
    }

    private fun drawMobiusStrip(
        canvas: android.graphics.Canvas,
        cx: Float,
        cy: Float,
        rPx: Float,
        dpPx: Float,
        scene: ParticlePresenceScene,
        p: ParticlePresencePalette,
        t: Float,
        isMini: Boolean,
        lowPower: Boolean,
        staticMode: Boolean,
        alphaMul: Float
    ) {
        val rMob = 0.68f
        val halfW = 0.39f
        val rotX = 1.04f + sin(t * 0.34f) * 0.10f
        val rotY = 0.58f + if (staticMode) 0f else t * 0.36f
        val rotZ = -0.34f
        val cxR = cos(rotX)
        val sxR = sin(rotX)
        val cyR = cos(rotY)
        val syR = sin(rotY)
        val czR = cos(rotZ)
        val szR = sin(rotZ)

        val primaryDot = (if (isMini) p.miniDot else p.primaryDot).toArgb()
        val warmDot = p.auroraWarm.toArgb()
        val coolDot = p.auroraCool.toArgb()
        val coreLight = p.coreLight.toArgb()
        val plateMid = p.plateMid.toArgb()
        val auroraMain = p.auroraMain.toArgb()
        val auroraDeep = p.auroraDeep.toArgb()
        val edgeStrokeRgb = mixArgb(primaryDot, warmDot, 0.25f)

        val ptrActive = !isMini && scene.pointerActive && !staticMode
        val ptrRadPx = 56f * dpPx
        val ptrRadSq = ptrRadPx * ptrRadPx
        val ptrPushPx = 14f * dpPx

        var count = 0
        val segs = when {
            isMini -> 40
            lowPower -> 44
            else -> MOBIUS_MAX_SEGS
        }
        val du = TWO_PI / segs
        // Tiny overlap eliminates faint anti-alias hairline gaps between adjacent translucent segments
        val duOverlap = du * 0.018f

        // 1) Depth-sorted translucent normal-lit velvet ribbon quads
        for (i in 0 until segs) {
            val u0 = i * du - duOverlap
            val u1 = (i + 1) * du + duOverlap
            val um = (i + 0.5f) * du

            evalMobius3D(u0, -1f, rMob, halfW, cxR, sxR, cyR, syR, czR, szR, p00)
            evalMobius3D(u0, 1f, rMob, halfW, cxR, sxR, cyR, syR, czR, szR, p01)
            evalMobius3D(u1, 1f, rMob, halfW, cxR, sxR, cyR, syR, czR, szR, p11)
            evalMobius3D(u1, -1f, rMob, halfW, cxR, sxR, cyR, syR, czR, szR, p10)

            val ux = p10[0] - p00[0]
            val uy = p10[1] - p00[1]
            val uz = p10[2] - p00[2]
            val vx = p01[0] - p00[0]
            val vy = p01[1] - p00[1]
            val vz = p01[2] - p00[2]
            var nx = uy * vz - uz * vy
            var ny = uz * vx - ux * vz
            var nz = ux * vy - uy * vx
            val nLen = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-4f)
            nx /= nLen
            ny /= nLen
            nz /= nLen

            val facing = abs(nz)
            val keyLight = abs(nx * -0.45f + ny * -0.52f + nz * 0.72f)
            val cz3 = (p00[2] + p01[2] + p11[2] + p10[2]) * 0.25f
            val depth = ((cz3 + 1.05f) / 2.1f).coerceIn(0f, 1f)

            val pr00 = 2.65f / max(0.85f, 3.05f - p00[2])
            val pr01 = 2.65f / max(0.85f, 3.05f - p01[2])
            val pr11 = 2.65f / max(0.85f, 3.05f - p11[2])
            val pr10 = 2.65f / max(0.85f, 3.05f - p10[2])

            itemKind[count] = ITEM_QUAD
            itemZ[count] = cz3
            q00x[count] = cx + p00[0] * rPx * pr00
            q00y[count] = cy + p00[1] * rPx * pr00
            q01x[count] = cx + p01[0] * rPx * pr01
            q01y[count] = cy + p01[1] * rPx * pr01
            q11x[count] = cx + p11[0] * rPx * pr11
            q11y[count] = cy + p11[1] * rPx * pr11
            q10x[count] = cx + p10[0] * rPx * pr10
            q10y[count] = cy + p10[1] * rPx * pr10
            qFacing[count] = facing
            qKeyLight[count] = keyLight
            qDepth[count] = depth
            qUm[count] = um
            sortIdx[count] = count
            count++
        }

        // 2) Single-edge 4pi boundary contour pearls (locked onto the edge contour so they never detach from the hairline)
        val edgeN = when {
            isMini -> 56
            lowPower -> 84
            else -> MOBIUS_MAX_EDGE
        }
        val flowShift = if (staticMode) 0f else t * 0.68f
        val dotScale = if (isMini) 1f else (rPx / (52f * dpPx)).coerceIn(0.66f, 1.0f)
        val edgeTargetCol = if (p.isDark) coreLight else warmDot
        for (i in 0 until edgeN) {
            val s = ((i.toFloat() / edgeN) * FOUR_PI + flowShift) % FOUR_PI
            evalMobius3D(s, 1f, rMob, halfW, cxR, sxR, cyR, syR, czR, szR, tmp3)
            val persp = 2.65f / max(0.85f, 3.05f - tmp3[2])
            val sx = cx + tmp3[0] * rPx * persp
            val sy = cy + tmp3[1] * rPx * persp
            val depth = ((tmp3[2] + 1.05f) / 2.1f).coerceIn(0f, 1f)
            val rawPhase = (s - t * 2.2f) % FOUR_PI
            val wavePhase = if (rawPhase < 0f) rawPhase + FOUR_PI else rawPhase
            val dW = min(wavePhase, FOUR_PI - wavePhase)
            val pulseW = exp(-(dW * dW) * 0.90f)

            itemKind[count] = ITEM_DOT
            itemZ[count] = tmp3[2] + 0.015f
            dotX[count] = sx
            dotY[count] = sy
            dotR[count] = ((if (isMini) 0.62f else 0.85f) + depth * (if (isMini) 0.68f else 1.18f) +
                pulseW * (if (isMini) 0.35f else 0.62f)) * dpPx * dotScale
            dotAlpha[count] = (0.26f + depth.pow(1.15f) * 0.68f + pulseW * 0.36f).coerceIn(0.10f, 1f) * alphaMul
            dotColor[count] = mixArgb(primaryDot, edgeTargetCol, (0.28f + pulseW * 0.65f).coerceIn(0f, 0.95f))
            sortIdx[count] = count
            count++
        }

        // 3) Structured interior woven dot-matrix lanes (symmetric abs(vNorm) tint -> zero seam color pop!)
        val lanes = if (isMini || lowPower) MOBIUS_LANES_COMPACT else MOBIUS_LANES_FULL
        val perLane = when {
            isMini -> 18
            lowPower -> 24
            else -> MOBIUS_MAX_PER_LANE
        }
        for (li in lanes.indices) {
            val vNorm = lanes[li]
            val isCenter = abs(vNorm) < 0.05f
            val laneTint = mixArgb(primaryDot, coolDot, abs(vNorm) * 0.42f)
            for (k in 0 until perLane) {
                val u = ((k.toFloat() / perLane) * TWO_PI + flowShift * 0.55f) % TWO_PI
                evalMobius3D(u, vNorm, rMob, halfW, cxR, sxR, cyR, syR, czR, szR, tmp3)
                val persp = 2.65f / max(0.85f, 3.05f - tmp3[2])
                var sx = cx + tmp3[0] * rPx * persp
                var sy = cy + tmp3[1] * rPx * persp
                if (ptrActive) {
                    val dx = sx - scene.pointerX
                    val dy = sy - scene.pointerY
                    val d2 = dx * dx + dy * dy
                    if (d2 < ptrRadSq && d2 > 0.01f) {
                        val d = sqrt(d2)
                        val f = 1f - d / ptrRadPx
                        sx += (dx / d) * f * f * ptrPushPx
                        sy += (dy / d) * f * f * ptrPushPx
                    }
                }
                val depth = ((tmp3[2] + 1.05f) / 2.1f).coerceIn(0f, 1f)
                // Center spine (vNorm == 0) is a 2pi-periodic closed circle; paired off-center lanes
                // traverse 4pi across the half-twist. Matching each topology eliminates any seam snap.
                val dW = if (isCenter) {
                    val rawPhase = (u - t * 2.2f) % TWO_PI
                    val wavePhase = if (rawPhase < 0f) rawPhase + TWO_PI else rawPhase
                    min(wavePhase, TWO_PI - wavePhase)
                } else {
                    val sEquiv = if (vNorm >= 0f) u else u + TWO_PI
                    val rawPhase = (sEquiv - t * 2.2f) % FOUR_PI
                    val wavePhase = if (rawPhase < 0f) rawPhase + FOUR_PI else rawPhase
                    min(wavePhase, FOUR_PI - wavePhase)
                }
                val pulseW = exp(-(dW * dW) * 0.80f)

                itemKind[count] = ITEM_DOT
                itemZ[count] = tmp3[2] + 0.008f
                dotX[count] = sx
                dotY[count] = sy
                dotR[count] = ((if (isMini) 0.44f else 0.56f) + depth * (if (isMini) 0.50f else 0.88f) +
                    pulseW * (if (isMini) 0.22f else 0.42f)) * dpPx * dotScale
                dotAlpha[count] = ((if (isCenter) 0.24f else 0.16f) + depth.pow(1.35f) * 0.62f + pulseW * 0.34f)
                    .coerceIn(0.06f, 0.94f) * alphaMul
                dotColor[count] = mixArgb(laneTint, warmDot, (pulseW * 0.72f).coerceIn(0f, 0.85f))
                sortIdx[count] = count
                count++
            }
        }

        // Zero-allocation Ciura-gap Shell sort (~15x faster than insertion sort on periodic Möbius Z arrays)
        shellSortByZ(sortIdx, itemZ, count)

        val edgeLineWidth = (if (isMini) 0.75f else 1.15f) * dpPx * dotScale
        val ribLineWidth = 0.75f * dpPx * dotScale
        val sideTintRgb = if (p.isDark) warmDot else auroraDeep
        for (k in 0 until count) {
            val idx = sortIdx[k]
            if (itemKind[idx] == ITEM_QUAD) {
                val baseRibbon = mixArgb(plateMid, auroraMain, 0.28f + qKeyLight[idx] * 0.52f)
                val litRibbon = mixArgb(baseRibbon, sideTintRgb, (1f - qFacing[idx]) * 0.45f)
                val qAlpha = ((if (p.isDark) 0.16f else 0.14f) +
                    qDepth[idx] * (if (p.isDark) 0.34f else 0.26f) +
                    (1f - qFacing[idx]) * 0.10f).coerceIn(0.08f, 0.62f) * alphaMul

                quadPath.rewind()
                quadPath.moveTo(q00x[idx], q00y[idx])
                quadPath.lineTo(q01x[idx], q01y[idx])
                quadPath.lineTo(q11x[idx], q11y[idx])
                quadPath.lineTo(q10x[idx], q10y[idx])
                quadPath.close()

                fillPaint.color = litRibbon
                fillPaint.alpha = (qAlpha * 255f).toInt().coerceIn(0, 255)
                canvas.drawPath(quadPath, fillPaint)

                val edgeA = (0.14f + qDepth[idx] * 0.44f).coerceIn(0.08f, 0.62f) * alphaMul
                strokePaint.color = edgeStrokeRgb
                strokePaint.alpha = (edgeA * 255f).toInt().coerceIn(0, 255)
                strokePaint.strokeWidth = edgeLineWidth
                canvas.drawLine(q00x[idx], q00y[idx], q10x[idx], q10y[idx], strokePaint)
                canvas.drawLine(q01x[idx], q01y[idx], q11x[idx], q11y[idx], strokePaint)

                val ribScale = segs / TWO_PI
                if (!isMini && ((qUm[idx] * ribScale).roundToInt() % 3 == 0)) {
                    val ribA = (0.06f + qDepth[idx] * 0.16f).coerceIn(0.04f, 0.24f) * alphaMul
                    strokePaint.color = primaryDot
                    strokePaint.alpha = (ribA * 255f).toInt().coerceIn(0, 255)
                    strokePaint.strokeWidth = ribLineWidth
                    canvas.drawLine(q00x[idx], q00y[idx], q01x[idx], q01y[idx], strokePaint)
                }
            } else {
                val aInt = (dotAlpha[idx] * 255f).toInt().coerceIn(0, 255)
                if (aInt <= 1) continue
                fillPaint.color = dotColor[idx]
                fillPaint.alpha = aInt
                canvas.drawCircle(dotX[idx], dotY[idx], dotR[idx], fillPaint)
            }
        }
    }

    private fun drawOrbParticles(
        canvas: android.graphics.Canvas,
        cx: Float,
        cy: Float,
        rPx: Float,
        dpPx: Float,
        scene: ParticlePresenceScene,
        p: ParticlePresencePalette,
        mode: ParticlePresenceMode,
        t: Float,
        isMini: Boolean,
        lowPower: Boolean,
        staticMode: Boolean,
        shouldIntegrate: Boolean,
        alphaMul: Float
    ) {
        val count = when {
            isMini -> 88
            lowPower -> 132
            else -> VAULT_N
        }
        val primaryDot = p.primaryDot.toArgb()
        val warmDot = p.auroraWarm.toArgb()
        val coolDot = p.auroraCool.toArgb()
        val miniBase = p.miniDot.toArgb()
        val dt = scene.lastDt
        val ptrActive = !isMini && scene.pointerActive && !staticMode
        val ptrRadPx = 60f * dpPx
        val ptrRadSq = ptrRadPx * ptrRadPx
        val ptrPushPx = 22f * dpPx
        val tilt = 0.24f
        val ct = cos(tilt)
        val st = sin(tilt)
        val scan = (t * 0.42f) % 1f

        // Smooth C1 collapse/expand curve (zero velocity slams at phase inflection points!)
        val period = 3.6f
        val ph = (t % period) / period
        val colAmt = when {
            ph < 0.44f -> smoothStep(0f, 0.44f, ph).let { s -> s * s }
            ph < 0.56f -> 1f
            else -> (1f - smoothStep(0.56f, 1f, ph)).let { s -> s * s }
        }
        val convRot = t * 0.45f + colAmt * 1.6f
        val cRot = cos(convRot)
        val sRot = sin(convRot)

        for (i in 0 until count) {
            val tx: Float
            val ty: Float
            val tz: Float
            val boost: Float

            if (mode == ParticlePresenceMode.Converging) {
                val rx = scene.sphX[i] * cRot - scene.sphZ[i] * sRot
                val rz = scene.sphX[i] * sRot + scene.sphZ[i] * cRot
                val minR = if (scene.sat[i]) (0.30f + scene.seed[i] * 0.25f) else (0.10f + scene.seed[i] * 0.14f)
                val rad = scene.sphR[i] + (minR - scene.sphR[i]) * colAmt
                tx = rx * rad
                ty = scene.sphY[i] * rad
                tz = rz * rad
                boost = colAmt * if (scene.sat[i]) 0.25f else 0.65f
            } else {
                val bFrac = if (isMini) (((((i.toFloat() / count) * 7f).toInt() / 6f) * 2f - 1f) * (PI.toFloat() * 0.40f)) else scene.lat[i]
                val l = (if (isMini) ((i % 13) / 13f) * TWO_PI else scene.lon[i]) + t * 0.55f
                val cl = cos(bFrac)
                val bx = 0.94f * cl * cos(l)
                val by = 0.94f * sin(bFrac)
                val bz = 0.94f * cl * sin(l)
                tx = bx
                ty = by * ct - bz * st
                tz = by * st + bz * ct
                val bandNorm = (bFrac / (PI.toFloat() * 0.42f) + 1f) * 0.5f
                var db = abs(bandNorm - scan)
                if (db > 0.5f) db = 1f - db
                boost = exp(-(db * db) * 34f) * 0.72f
            }

            val px3: Float
            val py3: Float
            val pz3: Float
            if (staticMode || isMini) {
                px3 = tx
                py3 = ty
                pz3 = tz
            } else {
                if (shouldIntegrate) {
                    scene.vx[i] += ((tx - scene.x[i]) * 30f - scene.vx[i] * 7.2f) * dt
                    scene.vy[i] += ((ty - scene.y[i]) * 30f - scene.vy[i] * 7.2f) * dt
                    scene.vz[i] += ((tz - scene.z[i]) * 30f - scene.vz[i] * 7.2f) * dt
                    scene.x[i] += scene.vx[i] * dt
                    scene.y[i] += scene.vy[i] * dt
                    scene.z[i] += scene.vz[i] * dt
                }
                px3 = scene.x[i]
                py3 = scene.y[i]
                pz3 = scene.z[i]
            }

            val persp = 2.6f / max(0.8f, 3.0f - pz3)
            var sx = cx + px3 * rPx * persp
            var sy = cy + py3 * rPx * persp
            if (ptrActive) {
                val dx = sx - scene.pointerX
                val dy = sy - scene.pointerY
                val d2 = dx * dx + dy * dy
                if (d2 < ptrRadSq && d2 > 0.01f) {
                    val d = sqrt(d2)
                    val f = 1f - d / ptrRadPx
                    sx += (dx / d) * f * f * ptrPushPx
                    sy += (dy / d) * f * f * ptrPushPx
                }
            }

            val depth = ((pz3 + 1f) * 0.5f).coerceIn(0f, 1f)
            val dotScale = if (isMini) 1f else (rPx / (52f * dpPx)).coerceIn(0.66f, 1.0f)
            val al = (if (isMini) {
                (0.22f + depth * 0.72f + boost * 0.30f).coerceIn(0.10f, 1f)
            } else {
                (0.12f + depth.pow(1.35f) * 0.76f + boost * 0.45f).coerceIn(0.05f, 1f)
            }) * alphaMul
            val rDot = (if (isMini) (0.52f + depth * 0.72f) else (0.65f + depth * 1.25f + boost * 0.42f)) * dpPx * dotScale
            val col = if (isMini) {
                mixArgb(miniBase, warmDot, scene.seed[i] * 0.28f)
            } else {
                mixArgb(
                    mixArgb(primaryDot, coolDot, scene.seed[i] * 0.4f),
                    warmDot,
                    (boost * 0.7f + (scene.lat[i] + 1f) * 0.2f).coerceIn(0f, 1f)
                )
            }

            itemZ[i] = pz3
            dotX[i] = sx
            dotY[i] = sy
            dotR[i] = rDot
            dotAlpha[i] = al
            dotColor[i] = col
            sortIdx[i] = i
        }

        shellSortByZ(sortIdx, itemZ, count)

        for (k in 0 until count) {
            val idx = sortIdx[k]
            val aInt = (dotAlpha[idx] * 255f).toInt().coerceIn(0, 255)
            if (aInt <= 1) continue
            fillPaint.color = dotColor[idx]
            fillPaint.alpha = aInt
            canvas.drawCircle(dotX[idx], dotY[idx], dotR[idx], fillPaint)
        }
    }
}

private fun shellSortByZ(indices: IntArray, zValues: FloatArray, count: Int) {
    for (gIdx in CIURA_GAPS.indices) {
        val gap = CIURA_GAPS[gIdx]
        if (gap >= count) continue
        for (i in gap until count) {
            val key = indices[i]
            val keyZ = zValues[key]
            var j = i
            while (j >= gap && zValues[indices[j - gap]] > keyZ) {
                indices[j] = indices[j - gap]
                j -= gap
            }
            indices[j] = key
        }
    }
}

private fun smoothStep(e0: Float, e1: Float, x: Float): Float {
    val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

private fun withAlphaArgb(color: Color, alpha: Float): Int {
    val argb = color.toArgb()
    val a = (alpha * 255f).toInt().coerceIn(0, 255)
    return (a shl 24) or (argb and 0x00FFFFFF)
}

private fun mixArgb(c1: Int, c2: Int, t: Float): Int {
    val f = t.coerceIn(0f, 1f)
    val r1 = (c1 shr 16) and 0xFF
    val g1 = (c1 shr 8) and 0xFF
    val b1 = c1 and 0xFF
    val r2 = (c2 shr 16) and 0xFF
    val g2 = (c2 shr 8) and 0xFF
    val b2 = c2 and 0xFF
    val r = (r1 + (r2 - r1) * f).toInt().coerceIn(0, 255)
    val g = (g1 + (g2 - g1) * f).toInt().coerceIn(0, 255)
    val b = (b1 + (b2 - b1) * f).toInt().coerceIn(0, 255)
    return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
}
