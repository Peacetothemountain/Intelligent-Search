package com.pixel.intelligentsearch.feature.search

import android.graphics.Color as AndroidColor
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path as AndroidPath
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.core.graphics.withSave
import androidx.core.graphics.withTranslation
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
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
import com.pixel.intelligentsearch.core.ui.WindowFramePacing
import com.pixel.intelligentsearch.core.ui.rememberAnimationsEnabled
import com.pixel.intelligentsearch.core.ui.rememberPowerSaveMode
import com.pixel.intelligentsearch.core.util.findActivity
import com.pixel.intelligentsearch.feature.voice.Dictation
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Floating 3D gravitational voice presence orb shown over the open results region while
 * [OverlayVoice.active] is true (NG Designs):
 * - **Standby** (listening in silence): sculpted two-circle centered 3D Material You velvet orb
 *   with true z-occluded 220-dot orbital shell, while selective tapered velvet micro-pills arrive
 *   in smoothly drifting asymmetric gusts and ignite localized rim absorption blooms at their exact
 *   on-screen entry angle.
 * - **Speaking**: organic non-repetitive breathing gravitational orb whose cadence, depth, 3D tilt,
 *   shortest-arc directional suction focus, and warm/cool harmonic drift vary across every pulse
 *   modulated by live PCM voice levels (`voice.speechLevel` & `voice.level`) with hysteresis.
 * - **Finishing**: smooth gravitational collapse into center glow as dictation commits.
 * - **Zero-Allocation & Fallbacks**: immutable unit `RadialGradient`s transformed via Canvas
 *   `translate`/`scale` (0 JNI shader reallocations/sec), Ciura-gap Shell sort, decoupled `stepSeq`
 *   spring integration, feathered seamless scrim (zero rectangular borders), 30 Hz + reduced
 *   particle pacing in Battery Saver / `MODERATE` thermal, and crisp static freeze under Remove
 *   Animations or physical `SEVERE` thermal load.
 */
@Composable
internal fun OverlayVoiceOrbStage(
    voice: OverlayVoice,
    modifier: Modifier = Modifier,
    featherTopEdge: Boolean = false
) {
    // Hold the stage mounted for the full 560 ms 3-beat convergence (vortex pull-in -> singularity
    // flash -> confirmation shockwave) whenever the user taps the check button (commitSeq), even when
    // Pixel on-device speech delivers words in 0–30 ms. Touches pass through once voice.active is false.
    val animationsEnabled by rememberAnimationsEnabled()
    val rawThermal by ADPFThermalManager.sharedRawThermalThrottleLevel.collectAsStateWithLifecycle()
    val allowConvergence = animationsEnabled && rawThermal < ADPFThermalManager.ThermalThrottleLevel.SEVERE
    val latestAllowConvergence by rememberUpdatedState(allowConvergence)
    var commitHold by remember { mutableStateOf(false) }
    var lastCommitSeq by remember { mutableIntStateOf(voice.commitSeq) }
    LaunchedEffect(voice.commitSeq) {
        if (voice.commitSeq != lastCommitSeq) {
            lastCommitSeq = voice.commitSeq
            if (latestAllowConvergence) {
                commitHold = true
                try {
                    delay(CONVERGENCE_HOLD_MS)
                } finally {
                    commitHold = false
                }
            } else {
                commitHold = false
            }
        }
    }
    LaunchedEffect(allowConvergence, voice.phase) {
        if (!allowConvergence ||
            voice.phase == Dictation.Phase.Starting ||
            voice.phase == Dictation.Phase.Listening
        ) {
            commitHold = false
        }
    }
    LaunchedEffect(voice.cancelSeq) {
        if (voice.cancelSeq > 0) commitHold = false
    }

    val stageVisible = voice.active || commitHold
    // Fade the feathered atmospheric scrim smoothly without scaling the outer box (zero hard inset edges).
    val orbScaleState = animateFloatAsState(
        targetValue = if (stageVisible) 1f else 0.88f,
        animationSpec = tween(if (stageVisible) 280 else 160),
        label = "voice_orb_scale"
    )
    AnimatedVisibility(
        visible = stageVisible,
        enter = fadeIn(tween(220)),
        exit = fadeOut(tween(140)),
        modifier = modifier
    ) {
        OverlayVoiceOrbContent(
            voice = voice,
            orbScale = { orbScaleState.value },
            featherTopEdge = featherTopEdge,
            forceFinishing = commitHold,
            interactive = voice.active,
            modifier = Modifier.fillMaxSize()
        )
    }
}

internal const val CONVERGENCE_HOLD_MS = 560L
internal const val CONVERGENCE_EXTERNAL_LAUNCH_MS = 440L

@Immutable
private data class VoiceOrbPalette(
    val isDark: Boolean,
    val scrimTint: Color,
    val core: Color,
    val mid: Color,
    val rim: Color,
    val aura: Color,
    val dot: Color,
    val warm: Color,
    val cool: Color,
    val coreLight: Color,
    val underLight: Color
)

private fun voiceOrbPalette(scheme: ColorScheme): VoiceOrbPalette {
    val dark = scheme.isDark
    return if (dark) {
        VoiceOrbPalette(
            isDark = true,
            scrimTint = scheme.surface.copy(alpha = 0.78f),
            core = lerp(Color(0xFF060408), scheme.primaryContainer, 0.08f),
            mid = lerp(Color(0xFF140D18), scheme.primaryContainer, 0.55f),
            rim = lerp(scheme.primaryContainer, scheme.primary, 0.44f),
            aura = lerp(scheme.primary, scheme.tertiary, 0.18f),
            dot = lerp(scheme.primary, Color.White, 0.44f),
            warm = lerp(scheme.tertiary, Color.White, 0.22f),
            cool = lerp(scheme.secondary, scheme.primary, 0.52f),
            coreLight = lerp(scheme.primary, Color.White, 0.76f),
            underLight = lerp(scheme.primary, scheme.tertiary, 0.34f)
        )
    } else {
        VoiceOrbPalette(
            isDark = false,
            scrimTint = scheme.surface.copy(alpha = 0.82f),
            core = Color.White,
            mid = lerp(scheme.surfaceContainerLowest, scheme.primaryContainer, 0.56f),
            rim = lerp(scheme.primaryContainer, scheme.primary, 0.36f),
            aura = lerp(scheme.primary, scheme.tertiary, 0.16f),
            dot = lerp(scheme.primary, scheme.onPrimaryContainer, 0.24f),
            warm = lerp(scheme.tertiary, scheme.primary, 0.25f),
            cool = lerp(scheme.secondary, scheme.primary, 0.58f),
            coreLight = lerp(scheme.primary, Color.White, 0.42f),
            underLight = lerp(scheme.primary, scheme.tertiary, 0.38f)
        )
    }
}

@Composable
private fun OverlayVoiceOrbContent(
    voice: OverlayVoice,
    orbScale: () -> Float,
    featherTopEdge: Boolean,
    forceFinishing: Boolean,
    interactive: Boolean,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val palette = remember(scheme) { voiceOrbPalette(scheme) }
    val animationsEnabled by rememberAnimationsEnabled()
    val powerSave by rememberPowerSaveMode()
    val rawThermal by ADPFThermalManager.sharedRawThermalThrottleLevel.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    val view = LocalView.current
    val density = LocalDensity.current

    val staticMode = !animationsEnabled || rawThermal >= ADPFThermalManager.ThermalThrottleLevel.SEVERE
    val lowPower = powerSave || rawThermal >= ADPFThermalManager.ThermalThrottleLevel.MODERATE

    val scene = remember { OverlayVoiceOrbScene() }
    val renderer = remember { OverlayVoiceOrbRenderer() }
    val frameTick = remember { mutableIntStateOf(0) }
    val latestForceFinishing by rememberUpdatedState(forceFinishing)

    LaunchedEffect(staticMode, interactive) {
        if (staticMode || !interactive) scene.setPointer(0f, 0f, false)
    }
    LaunchedEffect(voice.phase) {
        if (voice.phase == Dictation.Phase.Starting) {
            scene.resetSession()
            frameTick.intValue++
        }
    }

    LaunchedEffect(staticMode, lowPower, lifecycleOwner) {
        if (staticMode) {
            scene.snapStatic()
            frameTick.intValue++
            return@LaunchedEffect
        }
        val act = view.context.findActivity()
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            // Acquire high-refresh lease strictly while RESUMED (never held across split-screen pause).
            val pacing = if (!lowPower) WindowFramePacing.acquireHighRefreshRate(act) else null
            try {
                var lastNanos = 0L
                val minStepNanos = if (lowPower) 29_000_000L else 0L
                while (isActive) {
                    if (lowPower && lastNanos != 0L) delay(28L)
                    withFrameNanos { frameNanos ->
                        if (lastNanos == 0L) {
                            lastNanos = frameNanos
                        } else if (frameNanos - lastNanos >= minStepNanos) {
                            val dt = ((frameNanos - lastNanos) * 1e-9f).coerceIn(0.001f, 0.05f)
                            lastNanos = frameNanos
                            val phase = voice.phase
                            val speechLevel = voice.speechLevel.coerceIn(0f, 1f)
                            // Latch finishing collapse through both commitHold and the Idle exit fade so the
                            // full implosion + flash always completes even on synchronous 0 ms dictation delivery.
                            val finishing = latestForceFinishing ||
                                phase == Dictation.Phase.Finishing ||
                                (phase == Dictation.Phase.Idle && scene.finishProgress > 0.01f)
                            scene.step(
                                dt = dt,
                                engineSpeechActive = voice.isSpeechActive,
                                speechLevel = speechLevel,
                                lowPower = lowPower,
                                finishing = finishing
                            )
                            frameTick.intValue++
                        }
                    }
                }
            } finally {
                pacing?.release()
            }
        }
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .clearAndSetSemantics {}
            .then(
                if (interactive) {
                    Modifier.pointerInput(staticMode) {
                        if (staticMode) {
                            scene.setPointer(0f, 0f, false)
                            return@pointerInput
                        }
                        try {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    val active = event.changes.firstOrNull { it.pressed }
                                    if (active != null) {
                                        scene.setPointer(active.position.x, active.position.y, true)
                                        if (event.changes.any { it.pressed && !it.previousPressed }) {
                                            scene.triggerTapPulse()
                                        }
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
        Canvas(modifier = Modifier.fillMaxSize()) {
            // Read frameTick strictly inside DrawScope so only Draw invalidates (0 recompositions/frame).
            val tick = frameTick.intValue
            @Suppress("UNUSED_EXPRESSION")
            tick
            if (size.width <= 1f || size.height <= 1f) return@Canvas
            val scale = orbScale().coerceIn(0.5f, 1.05f)
            val minDim = min(size.width, size.height)
            val minFloor = min(48.dp.toPx(), minDim * 0.34f)
            val baseR = min(minDim * 0.255f, 84.dp.toPx()).coerceAtLeast(minFloor) * scale
            val cx = size.width * 0.5f
            val cy = size.height * 0.48f
            drawIntoCanvas { canvas ->
                renderer.draw(
                    canvas = canvas.nativeCanvas,
                    width = size.width,
                    height = size.height,
                    scene = scene,
                    palette = palette,
                    cx = cx,
                    cy = cy,
                    baseR = baseR,
                    dpPx = density.density,
                    lowPower = lowPower,
                    staticMode = staticMode,
                    featherTopEdge = featherTopEdge
                )
            }
        }
    }
}

private const val SP_N = 220
private const val PILL_N = 32
private const val SUCK_N = 120
private const val MAX_BLOOMS = 8
private const val MAX_DRAW = SP_N + PILL_N + SUCK_N * 3 + 8
private const val KIND_DOT = 0
private const val KIND_PILL = 1
private const val TWO_PI = (PI * 2.0).toFloat()
private val CIURA_GAPS = intArrayOf(301, 132, 57, 23, 10, 4, 1)

/**
 * Pure Kotlin Structure-of-Arrays 3D gravitational kinematics state for [OverlayVoiceOrbStage].
 * Allocated once per active voice session; stepping a frame allocates zero objects.
 */
private class OverlayVoiceOrbScene {
    var clock = 1.4f
        private set
    var lastDt = 0.016f
        private set
    var stepSeq = 0
        private set
    var breathLevel = 0.14f
        private set
    var breathPulse = 0f
        private set
    var speakBlend = 0f
        private set
    var finishProgress = 0f
        private set

    // Speech hysteresis prevents highlight/mode chatter near threshold
    private var speechActiveLatched = false
    private var speechHoldSec = 0f

    // Organic golden-ratio per-pulse character (same calm orb, subtly distinct on every breath)
    private var pulseAge = 0.6f
    private var pulseDuration = 2.85f
    private var pulseDepth = 0.86f
    private var pulseDoubleCrest = false
    private var pulseAsymmetry = 0.48f
    private var cycleCount = 0

    var focusAng = 0.6f
        private set
    private var targetFocusAng = 0.6f
    var tiltX = 0.22f
        private set
    private var targetTiltX = 0.24f
    var tiltZ = 0.04f
        private set
    private var targetTiltZ = 0.06f
    var warmth = 0.36f
        private set
    private var targetWarmth = 0.42f

    var gustAng = -0.7f
        private set
    private var targetGustAng = -0.7f
    private var gustTimer = 0f
    var gustStrength = 0.85f
        private set

    var pointerActive = false
        private set
    var pointerX = 0f
        private set
    var pointerY = 0f
        private set

    // 220-dot 3D orbital sphere SoA
    val spLat = FloatArray(SP_N)
    val spLon = FloatArray(SP_N)
    val spSuctionLag = FloatArray(SP_N)
    val spSeed = FloatArray(SP_N)
    val spSat = BooleanArray(SP_N)
    val spRx = FloatArray(SP_N)
    val spRy = FloatArray(SP_N)
    val spRvx = FloatArray(SP_N)
    val spRvy = FloatArray(SP_N)

    // 32 selective Standby micro-pills SoA (+ zero-alloc commit snapshot for coherent vortex pull-in)
    val pillDx = FloatArray(PILL_N)
    val pillDy = FloatArray(PILL_N)
    val pillDz = FloatArray(PILL_N)
    val pillAng = FloatArray(PILL_N)
    val pillR = FloatArray(PILL_N)
    val pillStartR = FloatArray(PILL_N)
    val pillCommitSwirl = FloatArray(PILL_N)
    val pillVisibleAtCommit = BooleanArray(PILL_N)
    val pillSwirlDir = FloatArray(PILL_N)
    val pillSpeedMul = FloatArray(PILL_N)
    val pillThickness = FloatArray(PILL_N)
    val pillDelay = FloatArray(PILL_N)

    // 120 Speaking ambient suction stream SoA (+ zero-alloc commit snapshot to avoid double-collapse)
    val suckDx = FloatArray(SUCK_N)
    val suckDy = FloatArray(SUCK_N)
    val suckDz = FloatArray(SUCK_N)
    val suckAng = FloatArray(SUCK_N)
    val suckR = FloatArray(SUCK_N)
    val suckStartR = FloatArray(SUCK_N)
    val suckSpeedMul = FloatArray(SUCK_N)
    val suckSizeSeed = FloatArray(SUCK_N)

    private var wasFinishing = false
    var commitSpeakMix = 0f
        private set

    // Localized rim absorption blooms triggered at each pill's exact projected screen entry angle
    val bloomAng = FloatArray(MAX_BLOOMS)
    val bloomLife = FloatArray(MAX_BLOOMS)

    private var rng = 0x51A7F0C3L

    init {
        val golden = (PI * (3.0 - sqrt(5.0))).toFloat()
        val latBands = 11
        val bandLats = FloatArray(latBands)
        var cosSum = 0f
        for (b in 0 until latBands) {
            val frac = (b.toFloat() / (latBands - 1)) * 2f - 1f
            val lat = frac * (PI.toFloat() * 0.41f)
            bandLats[b] = lat
            cosSum += cos(lat)
        }
        var idx = 0
        for (b in 0 until latBands) {
            val lat = bandLats[b]
            val c = if (b == latBands - 1) (SP_N - idx)
            else max(8, ((cos(lat) / cosSum) * SP_N + 0.5f).toInt())
            for (k in 0 until c) {
                if (idx >= SP_N) break
                spLat[idx] = lat
                spLon[idx] = (k.toFloat() / c) * TWO_PI + (b % 2) * (PI.toFloat() / c)
                spSuctionLag[idx] = nextRand() * 0.24f
                spSeed[idx] = nextRand()
                spSat[idx] = nextRand() < 0.14f
                idx++
            }
        }

        for (i in 0 until PILL_N) {
            val y = 1f - ((i + 0.5f) / PILL_N) * 2f
            val rr = sqrt(max(0f, 1f - y * y))
            val th = golden * i + (nextRand() - 0.5f) * 0.42f
            pillDx[i] = cos(th) * rr
            pillDy[i] = y
            pillDz[i] = sin(th) * rr
            pillAng[i] = atan2(y, pillDx[i])
            pillR[i] = 0.78f + (i.toFloat() / PILL_N) * 1.56f
            pillSwirlDir[i] = (if (i % 2 == 0) 1f else -1f) * (0.28f + nextRand() * 0.36f)
            pillSpeedMul[i] = 0.72f + nextRand() * 0.54f
            pillThickness[i] = 0.80f + nextRand() * 0.52f
            // Pills spawned already inside the visible radius start moving immediately (no mid-field pop-in).
            val randDelay = nextRand() * 1.4f
            pillDelay[i] = if (pillR[i] < 2.28f) 0f else randDelay
        }

        for (i in 0 until SUCK_N) {
            val y = 1f - ((i + 0.5f) / SUCK_N) * 2f
            val rr = sqrt(max(0f, 1f - y * y))
            val th = golden * i + (nextRand() - 0.5f) * 0.35f
            suckDx[i] = cos(th) * rr
            suckDy[i] = y
            suckDz[i] = sin(th) * rr
            suckAng[i] = th
            suckR[i] = 0.80f + nextRand().pow(0.72f) * 1.40f
            suckSpeedMul[i] = 0.74f + nextRand() * 0.54f
            suckSizeSeed[i] = 0.72f + nextRand() * 0.58f
        }
    }

    private fun nextRand(): Float {
        rng = (rng * 1664525L + 1013904223L) and 0xFFFFFFFFL
        return (rng.toDouble() / 4294967296.0).toFloat()
    }

    fun setPointer(x: Float, y: Float, active: Boolean) {
        pointerX = x
        pointerY = y
        pointerActive = active
    }

    fun triggerTapPulse() {
        breathPulse = 0.92f
        advancePulseCharacter()
    }

    fun resetSession() {
        wasFinishing = false
        finishProgress = 0f
        commitSpeakMix = 0f
        speakBlend = 0f
        speechActiveLatched = false
        speechHoldSec = 0f
        breathLevel = 0f
        breathPulse = 0f
        pointerActive = false
        for (i in 0 until MAX_BLOOMS) bloomLife[i] = 0f
        for (i in 0 until SP_N) {
            spRx[i] = 0f
            spRy[i] = 0f
            spRvx[i] = 0f
            spRvy[i] = 0f
        }
        for (i in 0 until PILL_N) {
            pillR[i] = 0.78f + (i.toFloat() / PILL_N) * 1.56f
            pillDelay[i] = if (pillR[i] < 2.28f) 0f else nextRand() * 1.2f
        }
        for (i in 0 until SUCK_N) {
            suckR[i] = 0.80f + nextRand().pow(0.72f) * 1.40f
        }
    }

    fun snapStatic() {
        resetSession()
        clock = 1.6f
        breathLevel = 0.24f
        tiltX = 0.22f
        tiltZ = 0.04f
        focusAng = 0.6f
        gustAng = -0.7f
        targetGustAng = -0.7f
        warmth = 0.36f
    }

    private fun advancePulseCharacter() {
        cycleCount++
        val n = cycleCount.toFloat()
        val h1 = (n * 0.6180339887f) % 1f
        val h2 = (n * 0.7548776662f) % 1f
        val h3 = (n * 0.5698402910f) % 1f
        pulseAge = 0f
        pulseDuration = 2.25f + h1 * 1.55f
        pulseDepth = 0.56f + h2 * 0.44f
        pulseDoubleCrest = h3 > 0.62f
        pulseAsymmetry = 0.40f + h3 * 0.20f
        targetFocusAng = wrapAngle(focusAng + 1.45f + h1 * 2.4f)
        targetTiltX = 0.13f + h2 * 0.22f
        targetTiltZ = (h3 - 0.5f) * 0.42f
        targetWarmth = 0.18f + h1 * 0.52f
    }

    private fun addRimBloom(screenAng: Float) {
        var slot = 0
        var minLife = bloomLife[0]
        for (i in 1 until MAX_BLOOMS) {
            if (bloomLife[i] < minLife) {
                minLife = bloomLife[i]
                slot = i
            }
        }
        bloomAng[slot] = screenAng
        bloomLife[slot] = 0.80f
    }

    fun step(
        dt: Float,
        engineSpeechActive: Boolean,
        speechLevel: Float,
        lowPower: Boolean,
        finishing: Boolean
    ) {
        lastDt = dt
        stepSeq++
        clock += dt

        // Speech-activity hysteresis gated strictly on calibrated SpeechGate / fallback speechLevel
        // (never raw unfiltered broadband RMS, so ordinary room noise keeps calm Standby infall pills).
        val wantsSpeak = engineSpeechActive || speechLevel > 0.05f
        val quiet = !engineSpeechActive && speechLevel < 0.025f
        if (wantsSpeak) {
            speechActiveLatched = true
            speechHoldSec = 0.18f
        } else if (speechActiveLatched) {
            if (quiet) {
                speechHoldSec -= dt
                if (speechHoldSec <= 0f) speechActiveLatched = false
            } else {
                speechHoldSec = 0.12f
            }
        }
        val speaking = speechActiveLatched && !finishing
        val liveLevel = speechLevel

        // Shortest-arc angular smoothing (zero 2pi wrap-around snap or backward sweep!)
        tiltX += (targetTiltX - tiltX) * min(1f, dt * 0.85f)
        tiltZ += (targetTiltZ - tiltZ) * min(1f, dt * 0.75f)
        focusAng = wrapAngle(focusAng + shortestAngleDelta(focusAng, targetFocusAng) * min(1f, dt * 1.15f))
        gustAng = wrapAngle(gustAng + shortestAngleDelta(gustAng, targetGustAng) * min(1f, dt * 1.05f))
        warmth += (targetWarmth - warmth) * min(1f, dt * 0.80f)

        val targetSpeak = if (speaking) 1f else 0f
        val kSpeak = 1f - exp(-dt * if (speaking) 5.5f else 2.2f)
        speakBlend += (targetSpeak - speakBlend) * kSpeak

        if (finishing) {
            if (!wasFinishing) {
                wasFinishing = true
                finishProgress = 0.001f
                commitSpeakMix = speakBlend
                for (i in 0 until PILL_N) {
                    pillStartR[i] = pillR[i]
                    // Snapshot exact commit-time swirl angle so odd-indexed pills never whip-snap backward!
                    pillCommitSwirl[i] = clock * 0.12f + max(0f, 2.25f - pillR[i]).pow(1.34f) * pillSwirlDir[i]
                    pillVisibleAtCommit[i] = pillR[i] < 2.24f && !(pillDelay[i] > 0f && pillR[i] > 1.85f)
                }
                for (i in 0 until SUCK_N) {
                    suckStartR[i] = suckR[i]
                }
            }
            // 560 ms 3-beat convergence: Beat 1 (0..0.52) vortex pull-in -> Beat 2 (0.54 peak) flash -> Beat 3 (0.52..0.98) shockwave
            finishProgress = (finishProgress + dt * 1.78f).coerceAtMost(1f)
            breathLevel += (0f - breathLevel) * min(1f, dt * 4.5f)
            val pullEase = smoothStepF(0f, 0.52f, finishProgress).pow(1.42f)
            for (i in 0 until PILL_N) {
                if (pillVisibleAtCommit[i]) {
                    pillR[i] = mixF(pillStartR[i], 0.08f, pullEase)
                }
            }
            if (commitSpeakMix > 0.02f) {
                for (i in 0 until SUCK_N) {
                    suckR[i] = mixF(suckStartR[i], 0.08f, pullEase)
                }
            }
        } else {
            if (wasFinishing) {
                resetSession()
            } else {
                finishProgress = 0f
            }
            if (speaking) {
                pulseAge += dt
                if (pulseAge >= pulseDuration) advancePulseCharacter()
                val ph = (pulseAge / pulseDuration).coerceIn(0f, 1f)
                var wave = if (ph < pulseAsymmetry) {
                    sin((ph / pulseAsymmetry) * PI.toFloat() * 0.5f).coerceAtLeast(0f).pow(1.35f)
                } else {
                    cos(((ph - pulseAsymmetry) / (1f - pulseAsymmetry)) * PI.toFloat() * 0.5f)
                        .coerceAtLeast(0f).pow(1.25f)
                }
                if (pulseDoubleCrest) {
                    val d2 = (ph - (pulseAsymmetry + 0.17f)) / 0.095f
                    wave = (wave + exp(-(d2 * d2)) * 0.34f).coerceIn(0f, 1.05f)
                }
                val organic = (wave * pulseDepth).coerceIn(0.10f, 0.92f)
                val targetBreath = (organic * 0.45f + liveLevel * 0.78f).coerceIn(0.10f, 1f)
                breathLevel += (targetBreath - breathLevel) * min(1f, dt * 5.2f)
            } else {
                gustTimer += dt
                if (gustTimer > 2.6f + (cycleCount % 3) * 0.75f) {
                    gustTimer = 0f
                    cycleCount++
                    targetGustAng = wrapAngle(targetGustAng + 1.45f + ((cycleCount * 0.618f) % 1f) * 1.9f)
                    gustStrength = 0.55f + ((cycleCount * 0.754f) % 1f) * 0.65f
                    targetTiltX = 0.16f + ((cycleCount * 0.382f) % 1f) * 0.18f
                    targetTiltZ = (((cycleCount * 0.569f) % 1f) - 0.5f) * 0.30f
                }
                breathLevel += (0.14f - breathLevel) * min(1f, dt * 2.4f)
            }
        }
        breathPulse *= 0.16f.pow(dt)

        for (i in 0 until MAX_BLOOMS) {
            if (bloomLife[i] > 0f) {
                bloomLife[i] = (bloomLife[i] - dt * 1.45f).coerceAtLeast(0f)
            }
        }

        // Advance all PILL_N pills cleanly (even in lowPower only first 14 are drawn -> zero stale pop on recovery)
        if (speakBlend < 0.95f && !finishing) {
            val visiblePillCount = if (lowPower) 14 else PILL_N
            val pullBoost = 1f + breathPulse * 1.45f
            val cxT = cos(tiltX)
            val sxT = sin(tiltX)
            val czT = cos(tiltZ)
            val szT = sin(tiltZ)
            for (i in 0 until PILL_N) {
                val align = 0.5f + 0.5f * cos(pillAng[i] - gustAng)
                val gustMul = 0.55f + align * gustStrength * 0.85f
                if (pillDelay[i] > 0f) {
                    pillDelay[i] -= dt
                } else {
                    val nearAccel = 0.22f + 0.74f / max(0.36f, pillR[i] - 0.18f).pow(1.42f)
                    pillR[i] -= nearAccel * 0.36f * pillSpeedMul[i] * gustMul * pullBoost * dt
                    if (pillR[i] < 0.66f) {
                        // Only ignite a rim absorption bloom for pills that are actually visible (no phantom flashes in lowPower).
                        if (i < visiblePillCount) {
                            val rHit = 0.66f
                            val swirl = clock * 0.12f + max(0f, 2.25f - rHit).pow(1.38f) * pillSwirlDir[i]
                            val cs = cos(swirl)
                            val ss = sin(swirl)
                            val x0 = pillDx[i] * cs - pillDz[i] * ss
                            val z0 = pillDx[i] * ss + pillDz[i] * cs
                            val y1 = pillDy[i] * cxT - z0 * sxT
                            val x2 = x0 * czT - y1 * szT
                            val y2 = x0 * szT + y1 * czT
                            addRimBloom(atan2(y2, x2))
                        }
                        // Respawn strictly past outerFade (2.28f) so newly spawned pills fade in invisibly!
                        pillR[i] = 2.30f + nextRand() * 0.32f
                        pillDelay[i] = nextRand() * (1.25f - align * 0.65f)
                    }
                }
            }
        }

        val totalInhale = (breathLevel * 0.88f + breathPulse * 0.65f).coerceIn(0f, 1f)
        if (speakBlend > 0.04f && !finishing) {
            for (i in 0 until SUCK_N) {
                val dirBias = 0.65f + 0.55f * (0.5f + 0.5f * cos(suckAng[i] - focusAng))
                val nearBoost = 1f + 1.15f / max(0.35f, suckR[i]).pow(1.4f)
                val vIn = (0.14f + totalInhale * 0.58f * dirBias) * nearBoost * suckSpeedMul[i]
                suckR[i] -= vIn * dt
                if (suckR[i] < 0.72f) {
                    // Respawn strictly past outerIn fade (2.08f) -> zero sudden pop-in!
                    suckR[i] = 2.10f + nextRand() * 0.32f
                }
            }
        }
    }
}

/**
 * Zero-allocation native-Canvas renderer for [OverlayVoiceOrbScene].
 * - Immutable unit two-circle `RadialGradient`s positioned strictly via Canvas `translate`/`scale`
 *   (0 native `SkRadialGradient` reallocations/sec at 120 Hz!).
 * - Feathered vertical atmospheric scrim (zero hard inset rectangular edges).
 * - True z = 0 back/orb/front painter split so back-hemisphere dots pass naturally behind the orb.
 * - Zero-allocation Ciura-gap Shell sort (~20x fewer array ops than insertion sort at 120 Hz).
 */
private class OverlayVoiceOrbRenderer {
    private val drawKind = IntArray(MAX_DRAW)
    private val drawX = FloatArray(MAX_DRAW)
    private val drawY = FloatArray(MAX_DRAW)
    private val drawX2 = FloatArray(MAX_DRAW)
    private val drawY2 = FloatArray(MAX_DRAW)
    private val drawZ = FloatArray(MAX_DRAW)
    private val drawR = FloatArray(MAX_DRAW)
    private val drawAlpha = FloatArray(MAX_DRAW)
    private val drawColor = IntArray(MAX_DRAW)
    private val sortIdx = IntArray(MAX_DRAW)

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val gradPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val clipPath = AndroidPath()

    private var cachedPalette: VoiceOrbPalette? = null
    private var cachedFeatherTopEdge: Boolean? = null
    private var scrimGrad: LinearGradient? = null
    private var auraGrad: RadialGradient? = null
    private var darkSphereGrad: RadialGradient? = null
    private var lightSphereGrad: RadialGradient? = null
    private var highlightGrad: RadialGradient? = null
    private var bloomGrad: RadialGradient? = null
    private var underGrad: RadialGradient? = null
    private var coreGlowGrad: RadialGradient? = null

    private var lastIntegratedStepSeq = -1

    private fun ensureGradients(p: VoiceOrbPalette, featherTopEdge: Boolean) {
        val palChanged = cachedPalette != p
        if (palChanged) {
            cachedPalette = p
            auraGrad = RadialGradient(
                0f, 0f, 1f,
                intArrayOf(withAlpha(p.aura, if (p.isDark) 0.34f else 0.24f), AndroidColor.TRANSPARENT),
                floatArrayOf(0.25f, 1f),
                Shader.TileMode.CLAMP
            )
            // Two-circle API 31+ focal RadialGradient: inner highlight offset (-0.14, -0.16),
            // outer edge strictly centered at (0, 0, r=1f) so the orb is 100% circular & centered!
            darkSphereGrad = RadialGradient(
                -0.14f, -0.16f, 0f,
                0f, 0f, 1f,
                longArrayOf(
                    AndroidColor.pack(0xFF040306.toInt()),
                    AndroidColor.pack(withAlpha(p.core, 0.99f)),
                    AndroidColor.pack(withAlpha(p.mid, 0.90f)),
                    AndroidColor.pack(withAlpha(p.rim, 0.64f)),
                    AndroidColor.pack(withAlpha(p.rim, 0.26f)),
                    AndroidColor.pack(withAlpha(p.rim, 0f))
                ),
                floatArrayOf(0f, 0.56f, 0.80f, 0.91f, 0.965f, 1f),
                Shader.TileMode.CLAMP
            )
            lightSphereGrad = RadialGradient(
                -0.14f, -0.16f, 0f,
                0f, 0f, 1f,
                longArrayOf(
                    AndroidColor.pack(AndroidColor.WHITE),
                    AndroidColor.pack(withAlpha(p.mid, 0.82f)),
                    AndroidColor.pack(withAlpha(p.rim, 0.54f)),
                    AndroidColor.pack(withAlpha(p.rim, 0.20f)),
                    AndroidColor.pack(withAlpha(p.rim, 0f))
                ),
                floatArrayOf(0f, 0.62f, 0.88f, 0.96f, 1f),
                Shader.TileMode.CLAMP
            )
            highlightGrad = RadialGradient(
                0f, 0f, 1f,
                intArrayOf(withAlpha(p.dot, if (p.isDark) 0.40f else 0.28f), AndroidColor.TRANSPARENT),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP
            )
            bloomGrad = RadialGradient(
                0f, 0f, 1f,
                intArrayOf(withAlpha(if (p.isDark) p.coreLight else p.aura, if (p.isDark) 0.56f else 0.40f), AndroidColor.TRANSPARENT),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP
            )
            underGrad = RadialGradient(
                0f, 0f, 1f,
                intArrayOf(withAlpha(p.underLight, if (p.isDark) 0.30f else 0.22f), AndroidColor.TRANSPARENT),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP
            )
            coreGlowGrad = RadialGradient(
                0f, 0f, 1f,
                intArrayOf(withAlpha(p.coreLight, 0.92f), AndroidColor.TRANSPARENT),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        if (palChanged || cachedFeatherTopEdge != featherTopEdge || scrimGrad == null) {
            cachedFeatherTopEdge = featherTopEdge
            val peak = p.scrimTint.toArgb()
            val mid = withAlpha(p.scrimTint, p.scrimTint.alpha * 0.92f)
            val topEdge = withAlpha(p.scrimTint, if (featherTopEdge) 0f else p.scrimTint.alpha * 0.56f)
            val topRamp = if (featherTopEdge) 0.11f else 0.06f
            val botEdge = withAlpha(p.scrimTint, 0f)
            // Unit vertical LinearGradient scaled via Canvas transform -> 0 allocations across IME height animations!
            scrimGrad = LinearGradient(
                0f, 0f, 0f, 1f,
                intArrayOf(topEdge, mid, peak, mid, botEdge),
                floatArrayOf(0f, topRamp, 0.50f, 0.86f, 1f),
                Shader.TileMode.CLAMP
            )
            scrimPaint.shader = scrimGrad
        }
    }

    /** Draws an immutable unit-radius RadialGradient via Canvas transform (0 native shader reallocations!). */
    private fun drawUnitGradient(
        canvas: android.graphics.Canvas,
        grad: RadialGradient,
        cx: Float,
        cy: Float,
        radius: Float,
        alpha: Float
    ) {
        val a = (alpha * 255f).toInt().coerceIn(0, 255)
        if (a <= 1 || radius <= 0.5f) return
        gradPaint.shader = grad
        gradPaint.alpha = a
        canvas.withTranslation(cx, cy) {
            scale(radius, radius)
            drawCircle(0f, 0f, 1f, gradPaint)
        }
    }

    private fun paintPrimitive(
        canvas: android.graphics.Canvas,
        idx: Int,
        headRgb: Int
    ) {
        val aInt = (drawAlpha[idx] * 255f).toInt().coerceIn(0, 255)
        if (aInt <= 1) return
        if (drawKind[idx] == KIND_PILL) {
            val hx = drawX[idx]
            val hy = drawY[idx]
            val tx = drawX2[idx]
            val ty = drawY2[idx]
            val mx = (hx + tx) * 0.5f
            val my = (hy + ty) * 0.5f
            val w = drawR[idx]
            val col = drawColor[idx]

            // 3-pass zero-alloc tapered velvet comet-pill (outer soft bloom -> fading tail -> luminous head)
            strokePaint.color = col
            strokePaint.alpha = (aInt * 0.22f).toInt()
            strokePaint.strokeWidth = w * 1.85f
            canvas.drawLine(hx, hy, tx, ty, strokePaint)

            strokePaint.alpha = (aInt * 0.46f).toInt()
            strokePaint.strokeWidth = w * 0.78f
            canvas.drawLine(mx, my, tx, ty, strokePaint)

            strokePaint.alpha = (aInt * 0.92f).toInt()
            strokePaint.strokeWidth = w
            canvas.drawLine(hx, hy, mx, my, strokePaint)

            fillPaint.color = headRgb
            fillPaint.alpha = (aInt * 0.94f).toInt()
            canvas.drawCircle(hx, hy, w * 0.52f, fillPaint)
        } else {
            fillPaint.color = drawColor[idx]
            fillPaint.alpha = aInt
            canvas.drawCircle(drawX[idx], drawY[idx], drawR[idx], fillPaint)
        }
    }

    fun draw(
        canvas: android.graphics.Canvas,
        width: Float,
        height: Float,
        scene: OverlayVoiceOrbScene,
        palette: VoiceOrbPalette,
        cx: Float,
        cy: Float,
        baseR: Float,
        dpPx: Float,
        lowPower: Boolean,
        staticMode: Boolean,
        featherTopEdge: Boolean
    ) {
        ensureGradients(palette, featherTopEdge)
        val collapseP = scene.finishProgress.coerceIn(0f, 1f)
        // Fade the feathered atmospheric scrim cleanly as the shockwave clears so fresh search
        // results reveal directly behind the collapsing core.
        val scrimVis = 1f - smoothStepF(0.46f, 0.90f, collapseP)
        if (scrimVis > 0.01f && width > 0f && height > 0f) {
            scrimPaint.alpha = (scrimVis * 255f).toInt().coerceIn(0, 255)
            val saveCount = canvas.save()
            canvas.scale(width, height)
            canvas.drawRect(0f, 0f, 1f, 1f, scrimPaint)
            canvas.restoreToCount(saveCount)
        }
        if (collapseP >= 0.995f) return

        val t = scene.clock
        val totalInhale = (scene.breathLevel * 0.88f + scene.breathPulse * 0.65f).coerceIn(0f, 1f)
        val gentleBreath = 0.5f + 0.32f * sin(t * 1.13f) + 0.18f * sin(t * 1.83f + 1.4f)
        val speakMix = if (collapseP > 0.001f) scene.commitSpeakMix.coerceIn(0f, 1f) else scene.speakBlend.coerceIn(0f, 1f)
        val collapseEase = smoothStepF(0f, 0.52f, collapseP).pow(1.40f)

        val cxT = cos(scene.tiltX)
        val sxT = sin(scene.tiltX)
        val czT = cos(scene.tiltZ)
        val szT = sin(scene.tiltZ)

        val standbyBodyR = baseR * (0.72f + gentleBreath * 0.03f + scene.breathPulse * 0.04f)
        val speakBodyR = baseR * (0.72f + totalInhale * 0.085f)
        val orbBodyR = mixF(standbyBodyR, speakBodyR, speakMix) * (1f - collapseEase * 0.76f)
        // Fade core cleanly by collapseP = 0.54 so back/front dots never pop across z = 0 inside an opaque sphere.
        val coreVis = 1f - smoothStepF(0.28f, 0.54f, collapseP)
        val rimLift = mixF(0.22f + gentleBreath * 0.18f + scene.breathPulse * 0.35f, totalInhale, speakMix)
        val focusBlend = smoothStepF(0.20f, 0.50f, speakMix)
        val activeFocus = wrapAngle(scene.gustAng + shortestAngleDelta(scene.gustAng, scene.focusAng) * focusBlend)

        // 1) Assemble all 3D primitives into flat arrays
        var count = 0
        val dotRgb = palette.dot.toArgb()
        val warmRgb = palette.warm.toArgb()
        val coolRgb = palette.cool.toArgb()
        val coreLightRgb = palette.coreLight.toArgb()
        val toneShiftRgb = mixArgb(coolRgb, warmRgb, scene.warmth)
        val pillHiRgb = mixArgb(warmRgb, coreLightRgb, 0.42f)
        val ptrActive = scene.pointerActive && !staticMode && collapseP <= 0.01f
        val ptrRadiusPx = 62f * dpPx
        val ptrRadiusSq = ptrRadiusPx * ptrRadiusPx
        val ptrPushPx = 20f * dpPx

        val shouldIntegrateSprings = !staticMode && scene.stepSeq != lastIntegratedStepSeq
        if (shouldIntegrateSprings) lastIntegratedStepSeq = scene.stepSeq
        val stepDt = scene.lastDt

        // (A) 220-dot 3D orbital shell (spirals tight into singularity & fades cleanly before Beat 2 peak!)
        val dotFadeOut = 1f - smoothStepF(0.46f, 0.62f, collapseP)
        if (dotFadeOut > 0.01f) {
            for (i in 0 until SP_N) {
                val localInhale = (totalInhale - scene.spSuctionLag[i] * 0.22f).coerceIn(0f, 1f) * speakMix
                val lon = scene.spLon[i] + t * (0.125f + 0.035f * speakMix) + localInhale * 0.46f + collapseEase * 2.1f
                val lat = scene.spLat[i]
                val cl = cos(lat)

                val standbyShellR = 1.15f + gentleBreath * 0.045f
                val quadBias = 0.045f * cos(lon - scene.focusAng) * localInhale
                val speakShellR = mixF(1.26f, 0.98f, localInhale) - quadBias
                val baseShellR = mixF(standbyShellR, speakShellR, speakMix)
                val minR = if (scene.spSat[i]) (0.08f + scene.spSeed[i] * 0.08f) else (0.02f + scene.spSeed[i] * 0.04f)
                val rad = mixF(baseShellR, minR, collapseEase)

                val bx = rad * cl * cos(lon)
                val by = rad * sin(lat)
                val bz = rad * cl * sin(lon)
                val y1 = by * cxT - bz * sxT
                val z1 = by * sxT + bz * cxT
                val x2 = bx * czT - y1 * szT
                val y2 = bx * szT + y1 * czT

                val persp = 2.7f / max(0.85f, 3.1f - z1)
                var sx = cx + x2 * baseR * persp
                var sy = cy + y2 * baseR * persp

                if (shouldIntegrateSprings) {
                    var trx = 0f
                    var try_ = 0f
                    if (ptrActive) {
                        val dx = sx - scene.pointerX
                        val dy = sy - scene.pointerY
                        val d2 = dx * dx + dy * dy
                        if (d2 < ptrRadiusSq && d2 > 0.01f) {
                            val d = sqrt(d2)
                            val f = 1f - d / ptrRadiusPx
                            trx = (dx / d) * f * f * ptrPushPx
                            try_ = (dy / d) * f * f * ptrPushPx
                        }
                    }
                    scene.spRvx[i] += ((trx - scene.spRx[i]) * 32f - scene.spRvx[i] * 9.2f) * stepDt
                    scene.spRvy[i] += ((try_ - scene.spRy[i]) * 32f - scene.spRvy[i] * 9.2f) * stepDt
                    scene.spRx[i] += scene.spRvx[i] * stepDt
                    scene.spRy[i] += scene.spRvy[i] * stepDt
                }
                if (!staticMode) {
                    sx += scene.spRx[i] * (1f - collapseEase)
                    sy += scene.spRy[i] * (1f - collapseEase)
                }

                val depth = ((z1 + 1.05f) / 2.1f).coerceIn(0f, 1f)
                val suctionGlow = localInhale * 0.42f + collapseEase * 0.55f
                val alpha = ((0.10f + depth.pow(1.42f) * 0.74f + suctionGlow * 0.24f) * dotFadeOut).coerceIn(0.01f, 0.96f)
                val rDot = max(0.42f, (0.54f + depth.pow(1.22f) * 1.15f) * (0.94f + localInhale * 0.24f) * (1f - collapseEase * 0.28f)) * dpPx

                drawKind[count] = KIND_DOT
                drawX[count] = sx
                drawY[count] = sy
                drawZ[count] = z1
                drawR[count] = rDot
                drawAlpha[count] = alpha
                drawColor[count] = mixArgb(
                    mixArgb(dotRgb, toneShiftRgb, (localInhale * 0.38f).coerceIn(0f, 0.48f)),
                    coreLightRgb,
                    (collapseEase * 0.72f).coerceIn(0f, 0.80f)
                )
                sortIdx[count] = count
                count++
            }
        }

        // (B) Selective Standby rounded micro-pills: coherent clockwise vortex + tapered comet tail on convergence!
        val standbyAlpha = (1f - speakMix) * (1f - smoothStepF(0.42f, 0.56f, collapseP))
        if (standbyAlpha > 0.02f) {
            val pillCount = if (lowPower) 14 else PILL_N
            val vortexTwist = collapseEase * 1.75f
            for (i in 0 until pillCount) {
                if (collapseP > 0.001f) {
                    if (!scene.pillVisibleAtCommit[i]) continue
                } else if (scene.pillDelay[i] > 0f && scene.pillR[i] > 1.85f) {
                    continue
                }
                val rHead = scene.pillR[i]
                val outerFade = 1f - smoothStepF(1.68f, 2.28f, rHead)
                val absorbFade = if (collapseP > 0.001f) {
                    smoothStepF(0.18f, 0.44f, rHead)
                } else {
                    smoothStepF(0.66f, 0.84f, rHead)
                }
                if (outerFade * absorbFade <= 0.02f) continue

                // Continue smoothly from exact commit-time swirl angle during convergence (zero odd-pill whip-snap!).
                val swirlH = if (collapseP > 0.001f) {
                    scene.pillCommitSwirl[i] + vortexTwist + max(0f, scene.pillStartR[i] - rHead) * 0.55f
                } else {
                    t * 0.12f + max(0f, 2.25f - rHead).pow(1.34f) * scene.pillSwirlDir[i]
                }
                val csH = cos(swirlH)
                val ssH = sin(swirlH)
                val x0H = scene.pillDx[i] * csH - scene.pillDz[i] * ssH
                val z0H = scene.pillDx[i] * ssH + scene.pillDz[i] * csH
                val y1H = scene.pillDy[i] * cxT - z0H * sxT
                val z1H = scene.pillDy[i] * sxT + z0H * cxT
                val x2H = x0H * czT - y1H * szT
                val y2H = x0H * szT + y1H * czT
                val perspH = 2.7f / max(0.85f, 3.1f - z1H * rHead * 0.65f)
                val hx = cx + x2H * rHead * baseR * perspH
                val hy = cy + y2H * rHead * baseR * perspH
                val hz = z1H * rHead

                val stretchP = 1f - smoothStepF(0.45f, 1.88f, rHead)
                val baseTail = mixF(0.025f, 0.135f, stretchP)
                val tailScale = if (collapseP > 0.001f) smoothStepF(0.14f, 0.82f, rHead) * (1f + collapseEase * 0.25f) else 1f
                val rTail = rHead + baseTail * tailScale
                val swirlT = if (collapseP > 0.001f) {
                    scene.pillCommitSwirl[i] + vortexTwist * 0.90f + max(0f, scene.pillStartR[i] - rTail) * 0.55f
                } else {
                    t * 0.12f + max(0f, 2.25f - rTail).pow(1.34f) * scene.pillSwirlDir[i]
                }
                val csT = cos(swirlT)
                val ssT = sin(swirlT)
                val x0T = scene.pillDx[i] * csT - scene.pillDz[i] * ssT
                val z0T = scene.pillDx[i] * ssT + scene.pillDz[i] * csT
                val y1T = scene.pillDy[i] * cxT - z0T * sxT
                val z1T = scene.pillDy[i] * sxT + z0T * cxT
                val x2T = x0T * czT - y1T * szT
                val y2T = x0T * szT + y1T * czT
                val perspT = 2.7f / max(0.85f, 3.1f - z1T * rTail * 0.65f)
                val tx = cx + x2T * rTail * baseR * perspT
                val ty = cy + y2T * rTail * baseR * perspT

                val rimGlow = exp(-((rHead - 0.90f) / 0.24f).let { it * it })
                val depth = ((hz + 1.2f) / 2.4f).coerceIn(0f, 1f)
                val alpha = ((0.26f + depth * 0.54f + rimGlow * 0.30f + collapseEase * 0.22f) * outerFade * absorbFade * standbyAlpha)
                    .coerceIn(0f, 0.94f)
                if (alpha <= 0.02f) continue

                val wPill = ((0.96f + depth * 0.72f + rimGlow * 0.34f) *
                    scene.pillThickness[i] * (0.55f + 0.45f * absorbFade)).coerceIn(0.82f, 2.15f) * dpPx

                drawKind[count] = KIND_PILL
                drawX[count] = hx
                drawY[count] = hy
                drawX2[count] = tx
                drawY2[count] = ty
                drawZ[count] = hz
                drawR[count] = wPill
                drawAlpha[count] = alpha
                drawColor[count] = mixArgb(dotRgb, pillHiRgb, (0.24f + rimGlow * 0.56f + collapseEase * 0.45f).coerceIn(0f, 0.92f))
                sortIdx[count] = count
                count++
            }
        }

        // (C) Speaking ambient suction streams (only drawn when actually speaking — zero cold swap from Standby!)
        val speakStreamAlpha = speakMix * (1f - smoothStepF(0.42f, 0.56f, collapseP))
        if (speakStreamAlpha > 0.02f) {
            val suckCount = if (lowPower) 56 else SUCK_N
            for (i in 0 until suckCount) {
                val rNow = scene.suckR[i]
                val outerIn = 1f - smoothStepF(1.48f, 2.08f, rNow)
                val absorb = if (collapseP > 0.001f) smoothStepF(0.16f, 0.42f, rNow) else smoothStepF(0.72f, 0.94f, rNow)
                if (outerIn * absorb <= 0.02f) continue

                val dirBias = 0.65f + 0.55f * (0.5f + 0.5f * cos(scene.suckAng[i] - scene.focusAng))
                val rot = t * 0.14f + (2.0f - rNow) * (0.34f + totalInhale * 0.26f) + collapseEase * 1.85f
                val cr = cos(rot)
                val sr = sin(rot)
                val x0 = scene.suckDx[i] * cr - scene.suckDz[i] * sr
                val z0 = scene.suckDx[i] * sr + scene.suckDz[i] * cr
                val y1 = scene.suckDy[i] * cxT - z0 * sxT
                val z1 = scene.suckDy[i] * sxT + z0 * cxT
                val x2 = x0 * czT - y1 * szT
                val y2 = x0 * szT + y1 * czT

                val persp = 2.7f / max(0.85f, 3.1f - z1 * rNow * 0.65f)
                val sx = cx + x2 * rNow * baseR * persp
                val sy = cy + y2 * rNow * baseR * persp

                val depth = ((z1 + 1.0f) / 2.0f).coerceIn(0f, 1f)
                val alpha = ((0.18f + depth * 0.58f) * outerIn * absorb *
                    (0.50f + totalInhale * 0.50f * dirBias) * speakStreamAlpha).coerceIn(0f, 0.92f)
                if (alpha <= 0.02f) continue

                val rDot = max(0.42f, (0.48f + depth * 0.85f) * scene.suckSizeSeed[i] * (0.65f + 0.35f * absorb)) * dpPx
                val col = mixArgb(dotRgb, toneShiftRgb, ((1f - absorb) * 0.45f + totalInhale * 0.20f).coerceIn(0f, 0.85f))

                drawKind[count] = KIND_DOT
                drawX[count] = sx
                drawY[count] = sy
                drawZ[count] = z1 * rNow
                drawR[count] = rDot
                drawAlpha[count] = alpha
                drawColor[count] = col
                sortIdx[count] = count
                count++

                if (!lowPower && !staticMode && collapseEase < 0.45f) {
                    val wakeStr = (totalInhale * 0.92f * dirBias + 0.20f).coerceIn(0f, 1f) * outerIn * absorb * (1f - collapseEase)
                    if (wakeStr > 0.12f) {
                        for (step in 1..2) {
                            val wr = rNow + step * (0.070f + totalInhale * 0.055f * dirBias)
                            val wRot = rot - step * 0.045f
                            val wcr = cos(wRot)
                            val wsr = sin(wRot)
                            val wx0 = scene.suckDx[i] * wcr - scene.suckDz[i] * wsr
                            val wz0 = scene.suckDx[i] * wsr + scene.suckDz[i] * wcr
                            val wy1 = scene.suckDy[i] * cxT - wz0 * sxT
                            val wz1 = scene.suckDy[i] * sxT + wz0 * cxT
                            val wx2 = wx0 * czT - wy1 * szT
                            val wy2 = wx0 * szT + wy1 * czT
                            val wPersp = 2.7f / max(0.85f, 3.1f - wz1 * wr * 0.65f)

                            drawKind[count] = KIND_DOT
                            drawX[count] = cx + wx2 * wr * baseR * wPersp
                            drawY[count] = cy + wy2 * wr * baseR * wPersp
                            drawZ[count] = wz1 * wr - 0.005f
                            drawR[count] = max(0.32f * dpPx, rDot * if (step == 1) 0.64f else 0.40f)
                            drawAlpha[count] = alpha * wakeStr * if (step == 1) 0.44f else 0.20f
                            drawColor[count] = col
                            sortIdx[count] = count
                            count++
                        }
                    }
                }
            }
        }

        // 2) Zero-allocation Ciura-gap Shell sort (~20x faster than insertion sort on shuffled Z arrays)
        shellSortByZ(sortIdx, drawZ, count)

        val headRgb = if (palette.isDark) coreLightRgb else dotRgb

        // 3a) Back-hemisphere particles (z < 0) drawn BEHIND the sculpted 3D velvet core orb!
        var split = 0
        while (split < count && drawZ[sortIdx[split]] < 0f) {
            paintPrimitive(canvas, sortIdx[split], headRgb)
            split++
        }

        // 3b) Sculpted centered 3D velvet core orb (occludes rear particles naturally!)
        if (coreVis > 0.01f) {
            drawUnitGradient(
                canvas,
                auraGrad!!,
                cx,
                cy,
                orbBodyR * (1.58f + rimLift * 0.26f),
                coreVis * (0.52f + rimLift * 0.48f)
            )
            drawUnitGradient(
                canvas,
                if (palette.isDark) darkSphereGrad!! else lightSphereGrad!!,
                cx,
                cy,
                orbBodyR,
                coreVis
            )
            canvas.withSave {
                clipPath.rewind()
                clipPath.addCircle(cx, cy, orbBodyR * 0.965f, AndroidPath.Direction.CW)
                clipPath(clipPath)

                val hlX = cx + cos(activeFocus) * orbBodyR * 0.88f
                val hlY = cy + sin(activeFocus) * orbBodyR * 0.88f
                drawUnitGradient(this, highlightGrad!!, hlX, hlY, orbBodyR * 0.72f, coreVis * (0.28f + rimLift * 0.72f))

                for (i in 0 until MAX_BLOOMS) {
                    val life = scene.bloomLife[i]
                    if (life <= 0.01f) continue
                    val bx = cx + cos(scene.bloomAng[i]) * orbBodyR * 0.92f
                    val by = cy + sin(scene.bloomAng[i]) * orbBodyR * 0.92f
                    drawUnitGradient(this, bloomGrad!!, bx, by, orbBodyR * 0.44f, life * coreVis)
                }

                drawUnitGradient(
                    this,
                    underGrad!!,
                    cx,
                    cy + orbBodyR * 0.84f,
                    orbBodyR * 0.82f,
                    coreVis * (0.48f + rimLift * 0.52f)
                )
            }
        }

        // 3c) Front-hemisphere particles (z >= 0) drawn IN FRONT of the velvet core orb!
        for (k in split until count) {
            paintPrimitive(canvas, sortIdx[k], headRgb)
        }

        // 4) Sequenced Beats 2 & 3: Singularity core flash peaks at 0.54 -> expanding shockwave + harmonic echo (0.52..0.98)
        if (collapseP > 0.26f) {
            val dCore = (collapseP - 0.54f) / 0.14f
            val coreGlow = exp(-(dCore * dCore))
            if (coreGlow > 0.02f) {
                drawUnitGradient(canvas, coreGlowGrad!!, cx, cy, (58f * coreGlow + 10f) * dpPx, coreGlow * 0.96f)
            }
            val ringP = smoothStepF(0.52f, 0.98f, collapseP)
            if (ringP > 0.01f && ringP < 0.99f) {
                val ringAlpha = (1f - ringP).pow(1.35f) * if (palette.isDark) 0.84f else 0.72f
                val ringR = baseR * (0.14f + ringP * 1.52f)
                strokePaint.color = if (palette.isDark) palette.coreLight.toArgb() else palette.rim.toArgb()
                strokePaint.alpha = (ringAlpha * 255f).toInt().coerceIn(0, 255)
                strokePaint.strokeWidth = (3.2f - ringP * 2.2f).coerceAtLeast(0.9f) * dpPx
                canvas.drawCircle(cx, cy, ringR, strokePaint)

                if (ringP > 0.14f) {
                    val r2p = smoothStepF(0.14f, 0.96f, ringP)
                    val echoAlpha = (1f - r2p).pow(1.6f) * 0.42f
                    strokePaint.color = palette.warm.toArgb()
                    strokePaint.alpha = (echoAlpha * 255f).toInt().coerceIn(0, 255)
                    strokePaint.strokeWidth = (1.8f - r2p * 1.2f).coerceAtLeast(0.7f) * dpPx
                    canvas.drawCircle(cx, cy, baseR * (0.10f + r2p * 1.04f), strokePaint)
                }
            }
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

private fun wrapAngle(a: Float): Float {
    var r = a % TWO_PI
    if (r < 0f) r += TWO_PI
    return r
}

private fun shortestAngleDelta(from: Float, to: Float): Float {
    val pi = PI.toFloat()
    var d = (to - from + pi) % TWO_PI
    if (d < 0f) d += TWO_PI
    return d - pi
}

private fun mixF(a: Float, b: Float, t: Float): Float = a + (b - a) * t

private fun smoothStepF(e0: Float, e1: Float, x: Float): Float {
    val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

private fun withAlpha(color: Color, alpha: Float): Int {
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
