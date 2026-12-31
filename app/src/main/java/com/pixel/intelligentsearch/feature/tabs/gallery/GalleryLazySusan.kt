package com.pixel.intelligentsearch.feature.tabs.gallery

import android.content.SharedPreferences
import android.graphics.BlurMaskFilter
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.edit
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.get
import com.pixel.intelligentsearch.core.data.settings.put
import com.pixel.intelligentsearch.core.ui.rememberAnimationsEnabled
import com.pixel.intelligentsearch.core.ui.symbols.Symbols as CoreSymbols
import com.pixel.intelligentsearch.feature.tabs.ui.Springs
import com.pixel.intelligentsearch.feature.tabs.ui.Symbols
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Invisible lazy Susan rotation for Gallery's swatch fan (NG Designs).
 *
 * The swatch fan floats freely on the open page with no platter, ring, or circular frame around it. Dragging or
 * tapping the capsule handle underneath spins the entire fan around an invisible vertical lazy-Susan axis in 3D,
 * swapping cleanly at ±90° across three curated swatch sets (Signature, Fresh Picks, Seasonal Vault) and settling
 * into 0° on an M3 Expressive spatial spring. A curved double-headed glowing comet arrow underneath mirrors
 * [GalleryFanHint] using the same [HintColors] and [HintPaints] shaders.
 */

/** SharedPreferences key (in [GalleryLive.prefs]) tracking manual lazy-Susan rotations for hint auto-dismiss. */
internal const val SUSAN_HINT_TURNS_KEY = "gallery_susan_hint_turns"

/** Manual lazy-Susan rotations before its gesture hint shrinks away. */
internal const val SUSAN_HINT_TURNS = 3

/**
 * Drives the invisible lazy Susan's 3D Y-axis rotation across [deckCount] swatch sets.
 *
 * Negative angles correspond to spinning counter-clockwise (dragging left -> bringing the next set in from the right);
 * positive angles correspond to spinning clockwise (dragging right -> bringing the previous set in from the left).
 */
@Stable
internal class LazySusanController(
    initialDeck: Int,
    private val scope: CoroutineScope,
    val deckCount: Int = FAN_DECK_COUNT
) {
    /** Index of the active swatch set (0..[deckCount]-1). */
    var activeDeck by mutableIntStateOf(Math.floorMod(initialDeck, deckCount))
        private set

    /** Current 3D lazy-Susan rotation around the vertical Y axis in degrees (`-90f..+90f`, resting at `0f`). */
    val angle = Animatable(0f)

    /** Live synchronous drag angle while [dragging] is true so pointer tracking needs zero suspension latency. */
    private var dragAngle by mutableFloatStateOf(0f)

    /** Subtle idle demo nudge in degrees applied on top of [angle] while calm. */
    var ghostAngle by mutableFloatStateOf(0f)

    /** True while a finger is actively dragging the rotation handle. */
    var dragging by mutableStateOf(false)
        private set

    /**
     * Normalized horizontal drag progress `-1f..+1f` (negative = dragging left, positive = dragging right), reaching
     * `±1f` at [COMMIT_DEG] so the curved arrow's comet light tracks the finger live toward each arrowhead.
     */
    var dragProgress by mutableFloatStateOf(0f)
        private set

    /** True while a programmatic spin or spring settle is running. */
    var spinning by mutableStateOf(false)
        private set

    /** Nothing moving: the idle hint demo runs only while calm. */
    val calm: Boolean get() = !dragging && !spinning && abs(angle.value) < 0.25f

    /** Effective Y-rotation in degrees drawn by [lazySusanStage]. */
    val displayAngle: Float get() = if (dragging) dragAngle else angle.value + if (spinning) 0f else ghostAngle

    /** Wired by the page: swaps [FanEngine] to [deckIndex] at [startLookIndex] right at the invisible ±90° crossing. */
    var onSwapDeck: (deckIndex: Int, startLookIndex: Int) -> Unit = { _, _ -> }
    var onGrabHaptic: () -> Unit = {}
    var onPassHaptic: () -> Unit = {}
    var onLandHaptic: (byHand: Boolean) -> Unit = {}
    var animationsEnabled: () -> Boolean = { true }

    private var spinJob: Job? = null
    private var swappedDuringDrag = false

    /** Smoothly spins around the invisible lazy-Susan axis to [targetDeck], swapping decks at ±90°. */
    fun spinTo(
        targetDeck: Int,
        direction: Int = 0,
        startLookIndex: Int = 0,
        byHand: Boolean = false,
        startAngle: Float? = null
    ) {
        val target = Math.floorMod(targetDeck, deckCount)
        val initialAngle = startAngle ?: angle.value
        if (target == activeDeck && abs(initialAngle) < 0.5f && !spinning) return
        val dir = when {
            direction != 0 -> if (direction > 0) 1 else -1
            target == Math.floorMod(activeDeck + 1, deckCount) -> 1
            else -> -1
        }
        spinJob?.cancel()
        ghostAngle = 0f
        if (!animationsEnabled()) {
            spinning = false
            activeDeck = target
            onSwapDeck(target, startLookIndex)
            scope.launch { angle.snapTo(0f) }
            onLandHaptic(byHand)
            return
        }
        spinJob = scope.launch {
            spinning = true
            try {
                if (startAngle != null) angle.snapTo(startAngle)
                val exitEdge = -90f * dir
                val remaining = abs(exitEdge - angle.value).coerceIn(0f, 180f)
                val outMs = (remaining / 90f * SPIN_OUT_MS).roundToInt().coerceIn(55, SPIN_OUT_MS)
                angle.animateTo(exitEdge, tween(durationMillis = outMs, easing = FastOutLinearInEasing))
                activeDeck = target
                onSwapDeck(target, startLookIndex)
                onPassHaptic()
                angle.snapTo(90f * dir)
                angle.animateTo(0f, LAND_SPRING)
                onLandHaptic(byHand)
            } finally {
                spinning = false
            }
        }
    }

    /** Steps forward (`+1`) or backward (`-1`) by one swatch set on the invisible lazy Susan. */
    fun stepDeck(delta: Int, byHand: Boolean = true) {
        val dir = if (delta >= 0) 1 else -1
        val targetDeck = Math.floorMod(activeDeck + dir, deckCount)
        spinTo(
            targetDeck = targetDeck,
            direction = dir,
            startLookIndex = defaultStartLookIndex(targetDeck),
            byHand = byHand
        )
    }

    /** Signature opens on Yours Now (0); Fresh Picks & Seasonal Vault open straight on their first featured look (1). */
    private fun defaultStartLookIndex(deckIndex: Int): Int = if (deckIndex == 0) 0 else 1

    /** Instantly snaps to [targetDeck] at 0° (used behind a covering full-screen preview before shrink-back). */
    fun snapTo(targetDeck: Int) {
        spinJob?.cancel()
        spinning = false
        dragging = false
        dragAngle = 0f
        dragProgress = 0f
        ghostAngle = 0f
        activeDeck = Math.floorMod(targetDeck, deckCount)
        scope.launch { angle.snapTo(0f) }
    }

    /** Begins a continuous horizontal drag on the rotation handle. */
    internal fun onDragStart() {
        spinJob?.cancel()
        spinning = false
        ghostAngle = 0f
        dragAngle = angle.value
        dragging = true
        swappedDuringDrag = false
        dragProgress = 0f
        onGrabHaptic()
    }

    /** Applies [deltaDp] horizontal finger movement directly to the invisible lazy Susan in real time. */
    internal fun onDragDelta(deltaDp: Float) {
        if (!dragging) return
        var next = dragAngle + deltaDp * DEG_PER_DP
        if (next <= -90f) {
            val nextDeck = Math.floorMod(activeDeck + 1, deckCount)
            activeDeck = nextDeck
            onSwapDeck(nextDeck, defaultStartLookIndex(nextDeck))
            onPassHaptic()
            next += 180f
            swappedDuringDrag = true
        } else if (next >= 90f) {
            val prevDeck = Math.floorMod(activeDeck - 1, deckCount)
            activeDeck = prevDeck
            onSwapDeck(prevDeck, defaultStartLookIndex(prevDeck))
            onPassHaptic()
            next -= 180f
            swappedDuringDrag = true
        }
        dragAngle = next
        dragProgress = if (swappedDuringDrag) 0f else (next / COMMIT_DEG).coerceIn(-1f, 1f)
    }

    /** Ends a drag with release speed [velocityDpPerSec] (positive = rightward), committing or springing back. */
    internal fun onDragEnd(velocityDpPerSec: Float) {
        if (!dragging) return
        val cur = dragAngle
        dragging = false
        dragProgress = 0f
        if (swappedDuringDrag) {
            swappedDuringDrag = false
            spinJob?.cancel()
            spinJob = scope.launch {
                spinning = true
                try {
                    angle.snapTo(cur)
                    angle.animateTo(0f, LAND_SPRING)
                    onLandHaptic(true)
                } finally {
                    spinning = false
                }
            }
            return
        }
        val dirFromAngle = if (cur < 0f) 1 else -1
        val dirFromVel = if (velocityDpPerSec < 0f) 1 else -1
        val fastFling = abs(velocityDpPerSec) >= FLING_DP_PER_SEC
        val pullingBack = abs(velocityDpPerSec) >= BACK_DP_PER_SEC && dirFromVel != dirFromAngle
        val committed = (abs(cur) >= COMMIT_DEG && !pullingBack) || fastFling
        if (committed) {
            val dir = if (fastFling) dirFromVel else dirFromAngle
            val targetDeck = Math.floorMod(activeDeck + dir, deckCount)
            spinTo(
                targetDeck = targetDeck,
                direction = dir,
                startLookIndex = defaultStartLookIndex(targetDeck),
                byHand = true,
                startAngle = cur
            )
        } else {
            spinJob?.cancel()
            spinJob = scope.launch {
                spinning = true
                try {
                    angle.snapTo(cur)
                    angle.animateTo(0f, CANCEL_SPRING)
                } finally {
                    spinning = false
                }
            }
        }
    }

    companion object {
        /** 90° of turntable rotation per ~128 dp of horizontal handle drag. */
        private const val DEG_PER_DP = 90f / 128f
        private const val COMMIT_DEG = 26f
        private const val FLING_DP_PER_SEC = 420f
        private const val BACK_DP_PER_SEC = 220f
        private const val SPIN_OUT_MS = 165
        private val LAND_SPRING = spring<Float>(dampingRatio = 0.80f, stiffness = 360f)
        private val CANCEL_SPRING = spring<Float>(dampingRatio = 0.84f, stiffness = 520f)
    }
}

@Composable
internal fun rememberLazySusanController(initialDeck: Int = 0): LazySusanController {
    val scope = rememberCoroutineScope()
    return remember(scope) { LazySusanController(initialDeck, scope) }
}

/**
 * Rotates the floating swatch fan around an invisible vertical lazy-Susan axis (zero visible platter, ring, or frame):
 * perspective Y-rotation, subtle orbital horizontal shift, depth scale `0.86f..1f`, and a clean opacity cross across
 * `±76°..89°` so the deck swap at `±90°` is seamless.
 */
internal fun Modifier.lazySusanStage(controller: LazySusanController): Modifier = graphicsLayer {
    val deg = controller.displayAngle
    val absDeg = abs(deg).coerceIn(0f, 90f)
    if (absDeg < 0.01f) return@graphicsLayer
    val t = absDeg / 90f
    val rad = Math.toRadians(deg.toDouble())
    cameraDistance = 14f * density
    rotationY = deg * 0.92f
    translationX = (sin(rad) * 34.dp.toPx()).toFloat()
    val depthScale = 1f - 0.14f * (t * t)
    scaleX = depthScale
    scaleY = depthScale
    alpha = when {
        absDeg <= 76f -> 1f
        absDeg >= 89f -> 0f
        else -> 1f - ((absDeg - 76f) / 13f)
    }
}

/**
 * Gesture hint for the invisible lazy Susan rotation handle: shares [SettingsManager.GALLERY_HINTS] as the master
 * toggle, auto-dismisses independently after [SUSAN_HINT_TURNS] manual lazy-Susan rotations via
 * [SUSAN_HINT_TURNS_KEY], and uses the exact same glowing comet physics and shaders as [FanHint].
 */
@Stable
internal class SusanHint(private val prefs: SharedPreferences) {
    private fun isEnabled(sp: SharedPreferences): Boolean =
        sp[SettingsManager.GALLERY_HINTS] && sp.getInt(SUSAN_HINT_TURNS_KEY, 0) < SUSAN_HINT_TURNS

    var on by mutableStateOf(isEnabled(prefs))
    /** 1 shown, 0 shrunk away. */
    val size = Animatable(if (on) 1f else 0f)
    /** Subtle rotational nudge (degrees) applied to the lazy Susan during the first idle demo pass. */
    val ghost = Animatable(0f)
    /** Comet head & tail positions along the curved arrow (0..100%), plus comet light size (0..1). */
    var head by mutableFloatStateOf(FanHint.F0)
        private set
    var tail by mutableFloatStateOf(FanHint.F0)
        private set
    var light by mutableFloatStateOf(0f)
        private set

    private val headF = Follower(FanHint.F0)
    private val tailF = Follower(FanHint.F0)
    private val lightF = Follower(0f)

    internal fun refresh(sp: SharedPreferences = prefs) {
        on = isEnabled(sp)
    }

    /** Records one manual lazy-Susan rotation toward auto-dismissal. */
    fun rotated() {
        if (!on) return
        val turns = (prefs.getInt(SUSAN_HINT_TURNS_KEY, 0) + 1).coerceAtMost(SUSAN_HINT_TURNS)
        val fanDone = prefs[SettingsManager.GALLERY_HINT_TURNS] >= FanDims.HINT_TURNS
        prefs.edit {
            putInt(SUSAN_HINT_TURNS_KEY, turns)
            if (turns >= SUSAN_HINT_TURNS && fanDone) put(SettingsManager.GALLERY_HINTS, false)
        }
        if (turns >= SUSAN_HINT_TURNS) on = false
    }

    fun step(dt: Float, lit: Boolean, to: Float): Boolean {
        if (lightF.x < 0.02f) {
            headF.at(to)
            tailF.at(to)
        }
        var busy = lightF.step(if (lit) 1f else 0f, dt, 500f, 0.004f)
        busy = headF.step(to, dt, 900f, 0.02f) || busy
        busy = tailF.step(headF.x, dt, 40f, 0.02f) || busy
        light = lightF.x.coerceIn(0f, 1f)
        head = headF.x
        tail = tailF.x
        return busy
    }
}

private val susanHintSpring = spring<Float>(dampingRatio = 0.9f, stiffness = 300f)

private suspend fun SusanHint.runLight(ms: Long, lit: Boolean, to: (Float) -> Float) {
    var start = 0L
    var last = 0L
    while (true) {
        val moving = withFrameNanos { now ->
            if (start == 0L) {
                start = now
                last = now
            }
            val dt = ((now - last) / 1e9f).coerceIn(0.001f, 0.05f)
            last = now
            step(dt, lit, to((now - start) / 1e9f))
        }
        if (ms >= 0) {
            if ((last - start) / 1_000_000L >= ms) return
        } else if (!moving) return
    }
}

private suspend fun SusanHint.glide(nudgeDeg: Float, from: Float, to: Float) = coroutineScope {
    val turn = if (ghost.value != nudgeDeg || ghost.isRunning) launch { ghost.animateTo(nudgeDeg, susanHintSpring) } else null
    runLight((FanHint.GLIDE * 1000).toLong(), true) { t -> from + (to - from) * glideEase(t / FanHint.GLIDE) }
    turn?.cancel()
    if (ghost.value != 0f) launch { ghost.animateTo(0f, susanHintSpring) }
    runLight((FanHint.TAIL * 1000).toLong(), true) { to }
    runLight(-1, false) { to }
}

@Composable
internal fun rememberSusanHint(
    controller: LazySusanController,
    engine: FanEngine,
    paused: Boolean = false
): SusanHint {
    val context = LocalContext.current
    val hint = remember { SusanHint(GalleryLive.prefs(context.applicationContext)) }
    val animate by rememberAnimationsEnabled()
    DisposableEffect(hint) {
        val prefs = GalleryLive.prefs(context.applicationContext)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { sp, k ->
            if (k == null || k in SettingsManager.GALLERY_HINTS.allNames || k == SUSAN_HINT_TURNS_KEY) {
                hint.refresh(sp)
            }
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        hint.refresh(prefs)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    LaunchedEffect(hint) {
        snapshotFlow { hint.on }.collect {
            hint.size.animateTo(if (it) 1f else 0f, spring(dampingRatio = 0.82f, stiffness = 600f))
        }
    }
    LaunchedEffect(controller, hint) {
        snapshotFlow { hint.ghost.value }.collect { controller.ghostAngle = it }
    }
    LaunchedEffect(controller, engine, hint, animate, paused) {
        snapshotFlow {
            Triple(hint.on && !paused, controller.dragging, controller.calm && engine.calm)
        }.collectLatest { (on, dragging, calm) ->
            if (on && dragging) {
                coroutineScope {
                    launch { hint.ghost.animateTo(0f, susanHintSpring) }
                    hint.runLight(Long.MAX_VALUE, true) {
                        50f + (controller.dragProgress * 0.5f).coerceIn(-0.5f, 0.5f) * (FanHint.F1 - FanHint.F0)
                    }
                }
                return@collectLatest
            }
            coroutineScope {
                launch { hint.ghost.animateTo(0f, susanHintSpring) }
                hint.runLight(-1, false) { hint.head }
            }
            if (!(on && calm && animate)) return@collectLatest
            // Slightly staggered after FanHint's 1.2s delay so the two hints feel rhythmically balanced.
            delay(1750)
            for (run in 0 until FanDims.HINT_RUNS) {
                val nudge = if (run == 0) 6.5f else 0f
                val began = System.nanoTime()
                suspend fun until(seconds: Float) =
                    delay(((seconds * 1e9f - (System.nanoTime() - began)) / 1e6f).toLong().coerceAtLeast(0L))
                hint.glide(-nudge, FanHint.F0, FanHint.F1)
                until(FanHint.BACK)
                hint.glide(nudge * 0.78f, FanHint.F1, FanHint.F0)
                until(FanHint.LOOP)
            }
        }
    }
    return hint
}

private val SUSAN_WING_COS = cos(Math.toRadians(32.0)).toFloat()
private val SUSAN_WING_SIN = sin(Math.toRadians(32.0)).toFloat()

/**
 * Draws the curved double-headed glowing comet arrow directly underneath the lazy Susan rotation handle, using the
 * exact same [HintColors] and [HintPaints] shaders, `BlurMaskFilter` halo, bright core, and `DST_OUT` head clear as
 * [drawFanHint].
 */
internal fun DrawScope.drawSusanHint(hint: SusanHint, colors: HintColors, paints: HintPaints) {
    val s = hint.size.value
    if (s < 0.004f || size.width <= 0f || size.height <= 0f) return
    val d = density
    val cx = size.width / 2f
    val cy = size.height * 0.42f
    val halfSpan = min(size.width * 0.39f, 76f * d)
    val bow = 14f * d

    val rawE0x = cx - halfSpan
    val rawE0y = cy - bow * 0.35f
    val rawE1x = cx + halfSpan
    val rawE1y = cy - bow * 0.35f
    val rawCtlX = cx
    val rawCtlY = cy + bow * 1.15f

    fun mapX(px: Float): Float = cx + (px - cx) * s
    fun mapY(py: Float): Float = cy + (py - cy) * s
    fun curveX(t: Float): Float {
        val inv = 1f - t
        return rawE0x * inv * inv + rawCtlX * (2f * t * inv) + rawE1x * t * t
    }
    fun curveY(t: Float): Float {
        val inv = 1f - t
        return rawE0y * inv * inv + rawCtlY * (2f * t * inv) + rawE1y * t * t
    }
    fun fillRun(path: Path, from: Float, to: Float, steps: Int): Path {
        path.rewind()
        for (j in 0..steps) {
            val u = from + (to - from) * j / steps
            val mx = mapX(curveX(u))
            val my = mapY(curveY(u))
            if (j == 0) path.moveTo(mx, my) else path.lineTo(mx, my)
        }
        return path
    }

    if (paints.lastUnit != size.width || paints.lastScale != s) {
        paints.lastUnit = size.width
        paints.lastScale = s
        fillRun(paints.shaftPath, 0f, 1f, 24)
        paints.tip0X = mapX(rawE0x)
        paints.tip0Y = mapY(rawE0y)
        paints.tip1X = mapX(rawE1x)
        paints.tip1Y = mapY(rawE1y)
        val heads = paints.headsPath
        heads.rewind()
        fun addHead(tipX: Float, tipY: Float, backX: Float, backY: Float) {
            val len = sqrt(backX * backX + backY * backY).coerceAtLeast(0.001f)
            val tx = backX / len
            val ty = backY / len
            val wing = 9f * d
            val ax = mapX(tipX)
            val ay = mapY(tipY)
            val posX = tipX + wing * (tx * SUSAN_WING_COS - ty * SUSAN_WING_SIN)
            val posY = tipY + wing * (tx * SUSAN_WING_SIN + ty * SUSAN_WING_COS)
            heads.moveTo(ax, ay)
            heads.lineTo(mapX(posX), mapY(posY))
            val negX = tipX + wing * (tx * SUSAN_WING_COS + ty * SUSAN_WING_SIN)
            val negY = tipY + wing * (-tx * SUSAN_WING_SIN + ty * SUSAN_WING_COS)
            heads.moveTo(ax, ay)
            heads.lineTo(mapX(negX), mapY(negY))
        }
        addHead(rawE0x, rawE0y, rawCtlX - rawE0x, rawCtlY - rawE0y)
        addHead(rawE1x, rawE1y, rawCtlX - rawE1x, rawCtlY - rawE1y)
    }

    val sw = 3.2f * d * s
    if (paints.strokeWidth != sw) {
        paints.strokeWidth = sw
        paints.stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
    }
    val stroke = paints.stroke
    drawPath(paints.shaftPath, colors.arrow, style = stroke)

    val lz = hint.light
    if (lz >= 0.01f) {
        val h = hint.head / 100f
        val t = hint.tail / 100f
        val p1x = mapX(curveX(h))
        val p1y = mapY(curveY(h))
        val p0x: Float
        val p0y: Float
        if (abs(h - t) < 0.006f) {
            p0x = p1x - 0.01f
            p0y = p1y
        } else {
            p0x = mapX(curveX(t))
            p0y = mapY(curveY(t))
        }
        val path = fillRun(paints.cometPath, t, h, 12).asAndroidPath()
        val blur = 2.4f * d
        if (paints.blur != blur && blur > 0f) {
            paints.blur = blur
            paints.glow.maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL)
        }
        paints.ensureCometShaders(colors.glow, colors.core)
        paints.positionCometShaders(p0x, p0y, p1x, p1y)
        paints.glow.strokeWidth = 13f * d * s * lz
        paints.core.strokeWidth = 3.4f * d * s * lz
        val nc = drawContext.canvas.nativeCanvas
        path.computeBounds(paints.bounds, false)
        val reach = 16f * d * s
        paints.bounds.inset(-reach, -reach)
        val layer = nc.saveLayer(paints.bounds, null)
        nc.drawPath(path, paints.glow)
        nc.drawPath(path, paints.core)
        val fadeR = 20f * d * s
        if (fadeR > 0f) {
            paints.positionClearShader(paints.tip0X, paints.tip0Y, fadeR)
            nc.drawCircle(paints.tip0X, paints.tip0Y, fadeR, paints.clear)
            paints.positionClearShader(paints.tip1X, paints.tip1Y, fadeR)
            nc.drawCircle(paints.tip1X, paints.tip1Y, fadeR, paints.clear)
        }
        nc.restoreToCount(layer)
    }
    drawPath(paints.headsPath, colors.arrow, style = stroke)
}

/**
 * Centered M3 Expressive rotation handle placed directly underneath [SwatchFan], paired with its curved glowing comet
 * arrow hint directly below. Supports both continuous horizontal drag to physically spin the invisible lazy Susan in
 * real time and taps on the capsule or its subtle left/right rotate affordances.
 */
@Composable
internal fun LazySusanHandle(
    controller: LazySusanController,
    decks: List<FanDeck>,
    engine: FanEngine,
    hintPaused: Boolean,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val view = LocalView.current
    val animate by rememberAnimationsEnabled()
    val hint = rememberSusanHint(controller, engine, paused = hintPaused)

    SideEffect {
        controller.animationsEnabled = { animate }
        controller.onGrabHaptic = { CardHaptics.start(view) }
        controller.onPassHaptic = { CardHaptics.pass(view) }
        controller.onLandHaptic = { byHand ->
            CardHaptics.land(view)
            if (byHand) hint.rotated()
        }
    }

    val hintColors = remember(scheme) {
        HintColors(
            arrow = scheme.primary.copy(alpha = 0.78f).compositeOver(scheme.background),
            glow = if (scheme.dark) scheme.tertiary else lerp(scheme.tertiary, Color(0xFFFF9A3D), 0.45f),
            core = if (scheme.dark) lerp(scheme.tertiary, Color.White, 0.55f) else scheme.tertiaryContainer
        )
    }
    val hintPaints = remember { HintPaints() }
    val active = decks.getOrElse(controller.activeDeck) { decks.first() }
    val pillBg = if (scheme.dark) scheme.surfaceContainerHigh else scheme.surfaceContainerLowest
    val pillBorder = scheme.outlineVariant.copy(alpha = if (scheme.dark) 0.55f else 0.75f)
    val pillShape = RoundedCornerShape(24.dp)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 4.dp, bottom = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Stationary outer gesture host so pointer coordinates and VelocityTracker never oscillate or jump when
        // the inner visual pill translates horizontally or wraps across +/-90 degree deck swaps.
        val handleRipple = remember { ripple() }
        Box(
            modifier = Modifier
                .pointerInput(controller) {
                    val slopPx = with(density) { 6.dp.toPx() }
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        val tracker = VelocityTracker()
                        tracker.addPosition(down.uptimeMillis, down.position)
                        var dragged = false
                        var decidedVertical = false
                        var lastX = down.position.x
                        try {
                            while (true) {
                                val ev = awaitPointerEvent(PointerEventPass.Initial)
                                val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                if (!ch.pressed) {
                                    if (dragged) {
                                        ch.consume()
                                        val vxDp = tracker.calculateVelocity().x / density.density
                                        controller.onDragEnd(vxDp)
                                    }
                                    break
                                }
                                val change = ch.positionChange()
                                if (change != Offset.Zero) {
                                    tracker.addPosition(ch.uptimeMillis, ch.position)
                                    if (!dragged && !decidedVertical) {
                                        val dx = ch.position.x - down.position.x
                                        val dy = ch.position.y - down.position.y
                                        val dist = sqrt(dx * dx + dy * dy)
                                        if (dist > slopPx) {
                                            if (abs(dx) >= abs(dy)) {
                                                dragged = true
                                                controller.onDragStart()
                                                ch.consume()
                                                controller.onDragDelta((ch.position.x - lastX) / density.density)
                                                lastX = ch.position.x
                                            } else {
                                                decidedVertical = true
                                            }
                                        }
                                    } else if (dragged) {
                                        ch.consume()
                                        controller.onDragDelta((ch.position.x - lastX) / density.density)
                                        lastX = ch.position.x
                                    }
                                } else if (dragged) {
                                    ch.consume()
                                }
                            }
                        } catch (ce: CancellationException) {
                            if (dragged) controller.onDragEnd(0f)
                            throw ce
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            // Sleek M3 Expressive capsule handle with flanking 48dp left/right rotate buttons.
            // Inner tap zones use ripple-only clickable so LazySusanController owns the single haptic sequence.
            Box(
                modifier = Modifier
                    .graphicsLayer {
                        val deg = controller.displayAngle
                        // Subtle lateral track feedback as the handle is dragged or nudged by the idle hint.
                        translationX = (deg.coerceIn(-40f, 40f) * 0.45f).dp.toPx()
                        val pressScale = if (controller.dragging) 0.97f else 1f
                        scaleX = pressScale
                        scaleY = pressScale
                    }
                    .heightIn(min = 48.dp)
                    .widthIn(min = 216.dp)
                    .clip(pillShape)
                    .background(pillBg, pillShape)
                    .border(1.dp, pillBorder, pillShape),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    // Previous swatch set affordance (full 48dp touch target)
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = handleRipple,
                                role = Role.Button,
                                onClickLabel = "Previous swatch set"
                            ) {
                                controller.stepDeck(-1, byHand = true)
                            }
                            .semantics { contentDescription = "Previous swatch set" },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Symbols.ChevronLeft,
                            contentDescription = null,
                            tint = scheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    // Center capsule: rotate glyph + active set label + 3 morphing dot indicators
                    Row(
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = handleRipple,
                                role = Role.Button,
                                onClickLabel = "Next swatch set"
                            ) {
                                controller.stepDeck(+1, byHand = true)
                            }
                            .semantics(mergeDescendants = true) {
                                contentDescription = "Swatch set selector"
                                stateDescription = "${active.name}, set ${active.index + 1} of ${decks.size}, ${active.ids.size} looks"
                                onClick(label = "Next swatch set") { controller.stepDeck(+1, byHand = true); true }
                                customActions = listOf(
                                    CustomAccessibilityAction("Next swatch set") { controller.stepDeck(+1, byHand = true); true },
                                    CustomAccessibilityAction("Previous swatch set") { controller.stepDeck(-1, byHand = true); true }
                                )
                            }
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            CoreSymbols.Outlined.Refresh,
                            contentDescription = null,
                            tint = scheme.primary,
                            modifier = Modifier
                                .size(17.dp)
                                .graphicsLayer { rotationZ = -controller.displayAngle * 1.4f }
                        )
                        Text(
                            text = active.name,
                            color = scheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 0.1.sp
                            )
                        )
                        Row(
                            modifier = Modifier.clearAndSetSemantics { },
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            for (idx in decks.indices) {
                                val selected = idx == controller.activeDeck
                                val dotW by animateDpAsState(
                                    targetValue = if (selected) 14.dp else 5.dp,
                                    animationSpec = Springs.fast(),
                                    label = "susanDot"
                                )
                                Box(
                                    Modifier
                                        .size(width = dotW, height = 5.dp)
                                        .clip(CircleShape)
                                        .background(if (selected) scheme.primary else scheme.outlineVariant)
                                )
                            }
                        }
                    }

                    // Next swatch set affordance (full 48dp touch target)
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = handleRipple,
                                role = Role.Button,
                                onClickLabel = "Next swatch set"
                            ) {
                                controller.stepDeck(+1, byHand = true)
                            }
                            .semantics { contentDescription = "Next swatch set" },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Symbols.ChevronRight,
                            contentDescription = null,
                            tint = scheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }

        // Curved double-headed glowing comet arrow hint directly underneath the handle (collapses smoothly when dismissed).
        val hintHeight = (30f * hint.size.value).coerceAtLeast(0f).dp
        if (hintHeight > 0.5.dp) {
            Box(
                modifier = Modifier
                    .width(216.dp)
                    .height(hintHeight)
                    .clearAndSetSemantics { }
                    .graphicsLayer {}
                    .drawBehind { drawSusanHint(hint, hintColors, hintPaints) }
            )
        }
    }
}
