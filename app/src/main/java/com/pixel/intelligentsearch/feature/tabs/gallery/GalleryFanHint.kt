package com.pixel.intelligentsearch.feature.tabs.gallery

import android.content.SharedPreferences
import android.graphics.BlurMaskFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.edit
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.get
import com.pixel.intelligentsearch.core.data.settings.put
import com.pixel.intelligentsearch.core.ui.rememberAnimationsEnabled
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The fan's gesture hint (Gesture Hints in How Looks Work): a double-headed arrow on a curve around the rivet, drawn
 * through the deck's lens behind the strips, with a light that glides along it. Left alone, the light glides from the
 * upright strip's end to the spread's while the fan turns a little toward the next look, draws in at the head, rests,
 * glides back while the fan turns a little back, then rests longer. Under a finger the light follows the drag along the
 * curve and reaches the head when the push is far enough to turn a look. It is one steady light: it grows out of
 * nothing and draws in to nothing, and never changes brightness. The demo starts 1.2 s after the fan is left alone and
 * stops at a touch. After three turns that change the look the arrow shrinks away for good; the switch brings it back
 * with its count started again.
 */
@Stable
internal class FanHint(private val prefs: SharedPreferences) {
    private fun isEnabled(sp: SharedPreferences): Boolean =
        sp[SettingsManager.GALLERY_HINTS] && sp[SettingsManager.GALLERY_HINT_TURNS] < FanDims.HINT_TURNS

    var on by mutableStateOf(isEnabled(prefs))
    /** Its size: 1 shown, 0 gone (it shrinks away; it never fades). */
    val size = Animatable(if (on) 1f else 0f)
    /** The small turn it gives the fan, in strips. */
    val ghost = Animatable(0f)
    /** The light: where its head and the tail it trails are on the curve (percent of it, from the upright strip's end), and its own size. */
    var head by mutableFloatStateOf(F0)
        private set
    var tail by mutableFloatStateOf(F0)
        private set
    var light by mutableFloatStateOf(0f)
        private set
    private val headF = Follower(F0)
    private val tailF = Follower(F0)
    private val lightF = Follower(0f)

    internal fun refresh(sp: SharedPreferences = prefs) {
        on = isEnabled(sp)
    }

    /** The fan came to rest on another look: one of the three turns that put the hint away. */
    fun turned() {
        if (!on) return
        val turns = (prefs[SettingsManager.GALLERY_HINT_TURNS] + 1).coerceAtMost(FanDims.HINT_TURNS)
        val susanDone = prefs.getInt(SUSAN_HINT_TURNS_KEY, 0) >= SUSAN_HINT_TURNS
        prefs.edit {
            put(SettingsManager.GALLERY_HINT_TURNS, turns)
            if (turns >= FanDims.HINT_TURNS && susanDone) put(SettingsManager.GALLERY_HINTS, false)
        }
        if (turns >= FanDims.HINT_TURNS) on = false
    }

    /**
     * One frame of the light, [lit] or going out, its head making for [to]: the head follows where it should be, the
     * tail follows the head, so the light is a comet that grows as it sets off and draws in as it arrives. While it is
     * nothing it is wherever it sets off from next. Returns whether it is still moving.
     */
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

    companion object {
        /** The light's run stops short of the heads; its glow is also wiped away around them ([HintPaints.clear]). */
        const val F0 = 14f
        const val F1 = 86f
        /** Seconds: a glide, the tail drawing in after it, when the glide back starts, and the whole loop. */
        const val GLIDE = 1.1f
        const val TAIL = 0.5f
        const val BACK = 2.1f
        const val LOOP = 6.4f
    }
}

/** A value that follows its target on a critically damped spring (stiffness [k]), integrated at 480 Hz. */
internal class Follower(var x: Float) {
    var v = 0f

    fun at(to: Float) {
        x = to
        v = 0f
    }

    fun step(to: Float, dt: Float, k: Float, eps: Float): Boolean {
        val n = max(1, ceil(dt * 480f).toInt())
        val h = dt / n
        val c = 2f * sqrt(k)
        for (i in 0 until n) {
            v += (-k * (x - to) - c * v) * h
            x += v * h
        }
        if (abs(x - to) > eps || abs(v) > eps * 10f) return true
        at(to)
        return false
    }
}

private val hintSpring = spring<Float>(dampingRatio = 0.9f, stiffness = 300f)

/** Away slowly, and slowly in to the head. */
internal fun glideEase(t: Float): Float {
    val u = t.coerceIn(0f, 1f)
    return if (u < 0.5f) 4f * u * u * u else 1f - (-2f * u + 2f).pow(3) / 2f
}

/**
 * Runs the light for [ms], [lit] or going out, its head making for [to] (given the seconds since this began); with
 * [ms] negative, until it has come to rest. Only the hint's own layer is drawn again while it runs.
 */
private suspend fun FanHint.light(ms: Long, lit: Boolean, to: (Float) -> Float) {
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

/** One glide of the demo, the fan turned [nudge] of a strip meanwhile: from [from] to [to], then the tail draws in and the light goes. */
private suspend fun FanHint.glide(nudge: Float, from: Float, to: Float) = coroutineScope {
    val turn = if (ghost.value != nudge || ghost.isRunning) launch { ghost.animateTo(nudge, hintSpring) } else null
    light((FanHint.GLIDE * 1000).toLong(), true) { t -> from + (to - from) * glideEase(t / FanHint.GLIDE) }
    turn?.cancel()
    if (ghost.value != 0f) launch { ghost.animateTo(0f, hintSpring) }
    light((FanHint.TAIL * 1000).toLong(), true) { to }
    light(-1, false) { to }
}

@Composable
internal fun rememberFanHint(engine: FanEngine): FanHint {
    val context = LocalContext.current
    val hint = remember { FanHint(GalleryLive.prefs(context.applicationContext)) }
    val animate by rememberAnimationsEnabled()
    // The switch in How Looks Work (or a restore) turns it on or off while Gallery is kept.
    DisposableEffect(hint) {
        val prefs = GalleryLive.prefs(context.applicationContext)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { sp, k ->
            if (k == null || k in SettingsManager.GALLERY_HINTS.allNames || k in SettingsManager.GALLERY_HINT_TURNS.allNames) {
                hint.refresh(sp)
            }
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        hint.refresh(prefs)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    LaunchedEffect(hint) { snapshotFlow { hint.on }.collect { hint.size.animateTo(if (it) 1f else 0f, spring(dampingRatio = 0.82f, stiffness = 600f)) } }
    LaunchedEffect(engine, hint) { snapshotFlow { hint.ghost.value }.collect { engine.ghost = it } }
    LaunchedEffect(engine, hint, animate) {
        snapshotFlow { Triple(hint.on, engine.pulling, engine.calm) }.collectLatest { (on, pulling, calm) ->
            if (on && pulling) {
                // Under a finger the light is the finger's: from the middle of the curve toward the head the fan is being
                // turned to, there when the push is far enough to turn a look (FanDims.COMMIT of a strip).
                coroutineScope {
                    launch { hint.ghost.animateTo(0f, hintSpring) }
                    hint.light(Long.MAX_VALUE, true) { 50f + (engine.pull / FanDims.COMMIT * 0.5f).coerceIn(-0.5f, 0.5f) * (FanHint.F1 - FanHint.F0) }
                }
                return@collectLatest
            }
            // A touch, a turn or the switch: the light goes out where it is and the fan is left as it stands.
            coroutineScope {
                launch { hint.ghost.animateTo(0f, hintSpring) }
                hint.light(-1, false) { hint.head }
            }
            if (!(on && calm && animate)) return@collectLatest
            delay(1200)
            // Toward the next look, a rest, back, a longer rest. Only the first run turns the fan (that redraws every
            // strip); the later ones run the light alone, which redraws just the hint, and after a few it sleeps until
            // the fan is next left alone.
            for (run in 0 until FanDims.HINT_RUNS) {
                val nudge = if (run == 0) FanDims.HINT_NUDGE else 0f
                val began = System.nanoTime()
                suspend fun until(seconds: Float) = delay(((seconds * 1e9f - (System.nanoTime() - began)) / 1e6f).toLong().coerceAtLeast(0L))
                hint.glide(-nudge, FanHint.F0, FanHint.F1)
                until(FanHint.BACK)
                hint.glide(nudge * 0.75f, FanHint.F1, FanHint.F0)
                until(FanHint.LOOP)
            }
        }
    }
    return hint
}

/**
 * Where the hint's arrow lies at full size in the fan's box (mockup px): its curve as [drawFanHint] draws it, widened
 * by its heads and stroke. The fan's caption beside the strips must stay clear of it.
 */
internal fun fanHintBounds(engine: FanEngine): androidx.compose.ui.geometry.Rect {
    val e0 = arcPoint(FanDims.HINT_A0)
    val e1 = arcPoint(FanDims.HINT_A1)
    val ctl = arcPoint((FanDims.HINT_A0 + FanDims.HINT_A1) / 2f, FanDims.HINT_BOW_R)
    var l = Float.MAX_VALUE
    var t = Float.MAX_VALUE
    var r = -Float.MAX_VALUE
    var b = -Float.MAX_VALUE
    for (j in 0..24) {
        val u = j / 24f
        val p = e0 * ((1 - u) * (1 - u)) + ctl * (2 * u * (1 - u)) + e1 * (u * u)
        val (x, y) = M3.ap(engine.hintPlane, p.x, p.y)
        l = min(l, x); t = min(t, y); r = max(r, x); b = max(b, y)
    }
    val reach = HINT_HEAD_REACH
    return androidx.compose.ui.geometry.Rect(l - reach, t - reach, r + reach, b + reach)
}

/** How far the arrow's heads and stroke reach past its curve (mockup px). */
private const val HINT_HEAD_REACH = 14f

/** The arc's point [deg] degrees clockwise from upright, [r] from the rivet, in the rivet's plane (mockup px). */
private fun arcPoint(deg: Float, r: Float = FanDims.HINT_R): Offset {
    val a = Math.toRadians(deg.toDouble())
    return Offset((r * sin(a)).toFloat(), (-r * cos(a)).toFloat())
}

/** Constant hint curve control points in the rivet's plane (mockup px). */
private val HINT_E0 = arcPoint(FanDims.HINT_A0)
private val HINT_E1 = arcPoint(FanDims.HINT_A1)
private val HINT_CTL = arcPoint((FanDims.HINT_A0 + FanDims.HINT_A1) / 2f, FanDims.HINT_BOW_R)
private val COMET_STOPS = floatArrayOf(0f, 0.55f, 1f)
private val CLEAR_COLORS = intArrayOf(android.graphics.Color.BLACK, android.graphics.Color.BLACK, android.graphics.Color.TRANSPARENT)
private val CLEAR_STOPS = floatArrayOf(0f, 12f / 20f, 1f)
private val WING_COS = cos(Math.toRadians(32.0)).toFloat()
private val WING_SIN = sin(Math.toRadians(32.0)).toFloat()

/** The hint's colors: the arrow (solid, so the light can't tint its heads), the light's glow and its bright core. */
internal class HintColors(val arrow: Color, val glow: Color, val core: Color)

/** What the light is painted with: made once, its shaders, matrices and scratch paths reused each frame the light moves. */
internal class HintPaints {
    val glow = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE
        strokeCap = android.graphics.Paint.Cap.ROUND
        strokeJoin = android.graphics.Paint.Join.ROUND
    }
    val core = android.graphics.Paint(glow)
    var blur = 0f
    private val clearShader = RadialGradient(0f, 0f, 1f, CLEAR_COLORS, CLEAR_STOPS, Shader.TileMode.CLAMP)
    /** Wipes the light away around each head, softly, so its glow never tints them. */
    val clear = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_OUT)
        shader = clearShader
    }
    val bounds = android.graphics.RectF()
    val shaftPath = Path()
    val cometPath = Path()
    val headsPath = Path()
    private val cometMatrix = Matrix()
    private val cometMatrixValues = FloatArray(9)
    private val clearMatrix = Matrix()
    private val cometColors = IntArray(3)
    private var cachedGlowArgb = 0
    private var cachedCoreArgb = 0
    private var hasCometShaders = false
    private var glowShader: LinearGradient? = null
    private var coreShader: LinearGradient? = null
    var lastPlane: FloatArray? = null
    var lastUnit = Float.NaN
    var lastScale = Float.NaN
    var tip0X = 0f
    var tip0Y = 0f
    var tip1X = 0f
    var tip1Y = 0f
    var strokeWidth = -1f
    var stroke = Stroke(width = 0f, cap = StrokeCap.Round, join = StrokeJoin.Round)

    /** Creates unit-space comet shaders once per theme color pair; frames only update their local matrix. */
    fun ensureCometShaders(glowColor: Color, coreColor: Color) {
        val gArgb = glowColor.toArgb()
        val cArgb = coreColor.toArgb()
        if (hasCometShaders && cachedGlowArgb == gArgb && cachedCoreArgb == cArgb) return
        cachedGlowArgb = gArgb
        cachedCoreArgb = cArgb
        hasCometShaders = true
        glowShader = unitCometGradient(glowColor, 0.62f).also { glow.shader = it }
        coreShader = unitCometGradient(coreColor, 1f).also { core.shader = it }
    }

    /** Maps unit-space (0,0)->(1,0) comet gradients onto (x0,y0)->(x1,y1) without per-frame shader allocations. */
    fun positionCometShaders(x0: Float, y0: Float, x1: Float, y1: Float) {
        var dx = x1 - x0
        var dy = y1 - y0
        if (dx * dx + dy * dy < 1e-6f) {
            dx = 0.01f
            dy = 0f
        }
        val v = cometMatrixValues
        v[0] = dx; v[1] = -dy; v[2] = x0
        v[3] = dy; v[4] = dx;  v[5] = y0
        v[6] = 0f; v[7] = 0f;  v[8] = 1f
        cometMatrix.setValues(v)
        glowShader?.let {
            it.setLocalMatrix(cometMatrix)
            glow.shader = it
        }
        coreShader?.let {
            it.setLocalMatrix(cometMatrix)
            core.shader = it
        }
    }

    /** Maps the single cached unit-space radial clear gradient onto (cx,cy) with [radius]. */
    fun positionClearShader(cx: Float, cy: Float, radius: Float) {
        clearMatrix.setScale(radius, radius)
        clearMatrix.postTranslate(cx, cy)
        clearShader.setLocalMatrix(clearMatrix)
        clear.shader = clearShader
    }

    private fun unitCometGradient(c: Color, o: Float): LinearGradient {
        val cc = cometColors
        cc[0] = c.copy(alpha = 0f).toArgb()
        cc[1] = c.copy(alpha = o * 0.45f).toArgb()
        cc[2] = c.copy(alpha = o).toArgb()
        return LinearGradient(0f, 0f, 1f, 0f, cc, COMET_STOPS, Shader.TileMode.CLAMP)
    }
}

/** The hint, drawn through the lens ([FanEngine.hintPlane]) at [unit] px per mockup px. */
internal fun DrawScope.drawFanHint(engine: FanEngine, hint: FanHint, unit: Float, colors: HintColors, paints: HintPaints) {
    val s = hint.size.value
    if (s < 0.004f || unit <= 0f) return
    val hp = engine.hintPlane
    // It grows and shrinks about a point in the wedge, as the mockup's does.
    val originX = 88f
    val originY = -109f
    val e0x = HINT_E0.x
    val e0y = HINT_E0.y
    val e1x = HINT_E1.x
    val e1y = HINT_E1.y
    val ctlX = HINT_CTL.x
    val ctlY = HINT_CTL.y

    fun mapX(px: Float, py: Float): Float {
        val qx = originX + (px - originX) * s
        val qy = originY + (py - originY) * s
        val w = hp[6] * qx + hp[7] * qy + hp[8]
        return (hp[0] * qx + hp[1] * qy + hp[2]) / w * unit
    }
    fun mapY(px: Float, py: Float): Float {
        val qx = originX + (px - originX) * s
        val qy = originY + (py - originY) * s
        val w = hp[6] * qx + hp[7] * qy + hp[8]
        return (hp[3] * qx + hp[4] * qy + hp[5]) / w * unit
    }
    fun curveX(t: Float): Float {
        val inv = 1f - t
        return e0x * inv * inv + ctlX * (2f * t * inv) + e1x * t * t
    }
    fun curveY(t: Float): Float {
        val inv = 1f - t
        return e0y * inv * inv + ctlY * (2f * t * inv) + e1y * t * t
    }
    fun fillRun(path: Path, from: Float, to: Float, steps: Int): Path {
        path.rewind()
        for (j in 0..steps) {
            val u = from + (to - from) * j / steps
            val cx = curveX(u)
            val cy = curveY(u)
            val mx = mapX(cx, cy)
            val my = mapY(cx, cy)
            if (j == 0) path.moveTo(mx, my) else path.lineTo(mx, my)
        }
        return path
    }
    // Cache static shaft, arrowheads, and tip positions across 120Hz comet frames while plane/unit/scale hold steady.
    if (paints.lastPlane !== hp || paints.lastUnit != unit || paints.lastScale != s) {
        paints.lastPlane = hp
        paints.lastUnit = unit
        paints.lastScale = s
        fillRun(paints.shaftPath, 0f, 1f, 24)
        paints.tip0X = mapX(e0x, e0y)
        paints.tip0Y = mapY(e0x, e0y)
        paints.tip1X = mapX(e1x, e1y)
        paints.tip1Y = mapY(e1x, e1y)
        val heads = paints.headsPath
        heads.rewind()
        fun addHead(tipX: Float, tipY: Float, backX: Float, backY: Float) {
            val len = sqrt(backX * backX + backY * backY).coerceAtLeast(0.001f)
            val tx = backX / len
            val ty = backY / len
            val ax = mapX(tipX, tipY)
            val ay = mapY(tipX, tipY)
            val posX = tipX + 9f * (tx * WING_COS - ty * WING_SIN)
            val posY = tipY + 9f * (tx * WING_SIN + ty * WING_COS)
            heads.moveTo(ax, ay)
            heads.lineTo(mapX(posX, posY), mapY(posX, posY))
            val negX = tipX + 9f * (tx * WING_COS + ty * WING_SIN)
            val negY = tipY + 9f * (-tx * WING_SIN + ty * WING_COS)
            heads.moveTo(ax, ay)
            heads.lineTo(mapX(negX, negY), mapY(negX, negY))
        }
        addHead(e0x, e0y, ctlX - e0x, ctlY - e0y)
        addHead(e1x, e1y, ctlX - e1x, ctlY - e1y)
    }
    val sw = 3.2f * unit * s
    if (paints.strokeWidth != sw) {
        paints.strokeWidth = sw
        paints.stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
    }
    val stroke = paints.stroke
    drawPath(paints.shaftPath, colors.arrow, style = stroke)
    // The light on the shaft: a soft glow and a bright core along the same stretch of the curve, each painted from
    // nothing at its tail to full at its head, so it is one smooth comet.
    val lz = hint.light
    if (lz >= 0.01f) {
        val h = hint.head / 100f
        val t = hint.tail / 100f
        val c1x = curveX(h)
        val c1y = curveY(h)
        val p1x = mapX(c1x, c1y)
        val p1y = mapY(c1x, c1y)
        val p0x: Float
        val p0y: Float
        if (abs(h - t) < 0.006f) {
            p0x = p1x - 0.01f
            p0y = p1y
        } else {
            val c0x = curveX(t)
            val c0y = curveY(t)
            p0x = mapX(c0x, c0y)
            p0y = mapY(c0x, c0y)
        }
        val path = fillRun(paints.cometPath, t, h, 12).asAndroidPath()
        val blur = 2.4f * unit
        if (paints.blur != blur && blur > 0f) {
            paints.blur = blur
            paints.glow.maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL)
        }
        paints.ensureCometShaders(colors.glow, colors.core)
        paints.positionCometShaders(p0x, p0y, p1x, p1y)
        paints.glow.strokeWidth = 13f * unit * s * lz
        paints.core.strokeWidth = 3.4f * unit * s * lz
        val nc = drawContext.canvas.nativeCanvas
        // In a layer of its own, wiped away around the heads: the glow is wider than the gap the run leaves them.
        path.computeBounds(paints.bounds, false)
        val reach = 16f * unit * s
        paints.bounds.inset(-reach, -reach)
        val layer = nc.saveLayer(paints.bounds, null)
        nc.drawPath(path, paints.glow)
        nc.drawPath(path, paints.core)
        val fadeR = 20f * unit * s
        if (fadeR > 0f) {
            paints.positionClearShader(paints.tip0X, paints.tip0Y, fadeR)
            nc.drawCircle(paints.tip0X, paints.tip0Y, fadeR, paints.clear)
            paints.positionClearShader(paints.tip1X, paints.tip1Y, fadeR)
            nc.drawCircle(paints.tip1X, paints.tip1Y, fadeR, paints.clear)
        }
        nc.restoreToCount(layer)
    }
    // The two heads, over the light: wings trailing back along the curve's own direction at each end.
    drawPath(paints.headsPath, colors.arrow, style = stroke)
}
