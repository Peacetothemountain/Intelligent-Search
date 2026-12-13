package com.pixel.intelligentsearch.feature.search.today

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pixel.intelligentsearch.R
import com.pixel.intelligentsearch.core.ui.rememberAnimationsEnabled
import java.util.WeakHashMap
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** The page's cards let a little of the living light through. */
internal const val CARD_ALPHA = 0.88f

/**
 * The quieter text drawn on the page itself rather than on a card (the date, section titles, control labels). The
 * living light drifts under it and brings onSurfaceVariant down to about 3:1 on Android 17's schemes, light and dark,
 * so it takes onSurface, which stays over 5:1 with [LivingLight]'s glows no stronger than they are.
 */
internal val ColorScheme.onPage: Color
    get() = onSurface

/** The page's spring for things arriving: quick, with a little bounce. */
internal fun <T> arriveSpring() = spring<T>(dampingRatio = 0.62f, stiffness = 240f)

/** Reads a loop where it is drawn. A plain `() -> Float` would box its value on every read, so every frame. */
internal fun interface LoopReader {
    operator fun invoke(): Float
}

/** A [LoopClock]'s endless loop: [duration] nanoseconds each way, eased by [easing], back and forth when [reverse]. */
internal class Loop(val duration: Long, val easing: Easing, val reverse: Boolean) {
    /** The frame it started on, the first after it joined its clock. */
    var start = UNSET
}

private const val UNSET = Long.MIN_VALUE

/** Minimum interval between ambient loop ticks (~60 Hz cap so 90/120/144 Hz LTPO panels can step down when idle). */
private const val LOOP_MIN_STEP_NANOS = 15_500_000L
private const val LOOP_FRAME_DELAY_MS = 15L

/**
 * One frame loop for all of the page's endless motion: the living light, the sun's glow, the weather line, the sheen
 * and the rest. Each of them ran an infinite transition, a frame loop of its own, so the page woke several coroutines
 * and boxed several values on every frame while it sat open. Each [Loop] keeps its own start, from the first frame
 * after it joins, as an infinite transition does, so the motion is the same.
 */
/**
 * Shared ref-counted observer for Battery Saver ([PowerManager.isPowerSaveMode]) per application [Context], so
 * Discover's loops, idle glow, and ambient cards share a single broadcast receiver and stop ticking immediately when
 * Battery Saver is active.
 */
private object SharedPowerSaveObserver {
    private class Entry(initialPowerSave: Boolean) {
        val state = mutableStateOf(initialPowerSave)
        var refCount = 0
        var receiver: BroadcastReceiver? = null

        fun attach(context: Context) {
            if (refCount++ > 0) return
            val current = readPowerSaveNow(context)
            if (state.value != current) state.value = current
            val br = object : BroadcastReceiver() {
                override fun onReceive(c: Context, intent: Intent) {
                    state.value = readPowerSaveNow(context)
                }
            }
            receiver = br
            runCatching {
                ContextCompat.registerReceiver(
                    context,
                    br,
                    IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
                    ContextCompat.RECEIVER_NOT_EXPORTED
                )
            }
            val after = readPowerSaveNow(context)
            if (state.value != after) state.value = after
        }

        fun detach(context: Context) {
            if (--refCount > 0) return
            refCount = 0
            val br = receiver
            receiver = null
            if (br != null) {
                runCatching { context.unregisterReceiver(br) }
            }
        }
    }

    private val entries = WeakHashMap<Context, Entry>()

    private fun readPowerSaveNow(context: Context): Boolean =
        runCatching { context.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true }.getOrDefault(false)

    fun stateFor(context: Context): State<Boolean> = synchronized(entries) {
        val entry = entries.getOrPut(context) { Entry(readPowerSaveNow(context)) }
        if (entry.refCount == 0) {
            val current = readPowerSaveNow(context)
            if (entry.state.value != current) entry.state.value = current
        }
        entry.state
    }

    fun acquire(context: Context) {
        synchronized(entries) {
            val entry = entries.getOrPut(context) { Entry(readPowerSaveNow(context)) }
            entry.attach(context)
        }
    }

    fun release(context: Context) {
        synchronized(entries) {
            val entry = entries[context] ?: return
            entry.detach(context)
        }
    }
}

/** True while Android Battery Saver ([PowerManager.isPowerSaveMode]) is enabled, updating cleanly via broadcast. */
@Composable
internal fun rememberPowerSaveMode(): State<Boolean> {
    val context = LocalContext.current
    val appContext = remember(context) { context.applicationContext ?: context }
    val state = remember(appContext) { SharedPowerSaveObserver.stateFor(appContext) }
    DisposableEffect(appContext) {
        SharedPowerSaveObserver.acquire(appContext)
        onDispose { SharedPowerSaveObserver.release(appContext) }
    }
    return state
}

internal class LoopClock {
    private val loops = ArrayList<Loop>()
    private var waiting: CancellableContinuation<Unit>? = null
    private var scale by mutableFloatStateOf(1f)

    /** The latest frame's time. Reading it is what redraws a loop's reader on every frame. */
    private var frameNanos by mutableLongStateOf(0L)

    /** Number of loops currently attached to this clock. */
    internal val activeLoopCount: Int get() = loops.size

    /** Whether [run] is currently active on this clock. */
    internal var isRunning: Boolean = false
        private set

    /** Number of frame ticks published while running; advances only when at least one loop is attached and ticking. */
    internal var tickCount: Long = 0L
        private set

    fun add(loop: Loop) {
        loop.start = UNSET
        loops += loop
        waiting?.let {
            waiting = null
            it.resume(Unit)
        }
    }

    fun remove(loop: Loop) {
        loops -= loop
    }

    /** Ticks while any loop is in it, and waits without asking for frames while none is. */
    suspend fun run() {
        var hadFrame = false
        isRunning = true
        try {
            while (true) {
                while (loops.isEmpty()) {
                    hadFrame = false
                    suspendCancellableCoroutine { cont ->
                        waiting = cont
                        cont.invokeOnCancellation { waiting = null }
                    }
                }
                if (hadFrame) {
                    delay(LOOP_FRAME_DELAY_MS)
                    if (loops.isEmpty()) continue
                }
                // Animator duration scale, as an infinite transition reads it: stop ticking cleanly when animations are 0x.
                val s = coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
                if (s == 0f) {
                    scale = 0f
                    return
                }
                withInfiniteAnimationFrameNanos { now ->
                    if (loops.isEmpty()) return@withInfiniteAnimationFrameNanos
                    hadFrame = true
                    var changed = false
                    if (s != scale) {
                        scale = s
                        for (loop in loops) loop.start = UNSET
                        changed = true
                    }
                    for (loop in loops) {
                        if (loop.start == UNSET) {
                            loop.start = now
                            changed = true
                        }
                    }
                    if (changed || frameNanos == 0L || now < frameNanos || now - frameNanos >= LOOP_MIN_STEP_NANOS) {
                        frameNanos = now
                        tickCount++
                    }
                }
            }
        } finally {
            isRunning = false
            waiting = null
        }
    }

    /** Where [loop] is now, from 0 to 1 after its easing. Read it in drawing or layout. */
    fun fraction(loop: Loop): Float {
        val s = scale
        if (s == 0f) return 1f
        val now = frameNanos
        val start = loop.start
        if (start == UNSET) return loop.easing.transform(0f)
        val played = ((now - start) / s).toLong()
        val turns = played / loop.duration
        var f = (played - turns * loop.duration).toFloat() / loop.duration
        if (loop.reverse && turns % 2 == 1L) f = 1f - f
        return loop.easing.transform(f)
    }
}

/** The page's one [LoopClock]; without one, each loop has its own. */
internal val LocalLoopClock = staticCompositionLocalOf<LoopClock?> { null }

/**
 * Gives [content] one [LoopClock] for all of its endless motion, paused cleanly while inactive, animations are
 * disabled, Battery Saver is enabled, or the device is thermally throttled.
 */
@Composable
internal fun SharedLoops(active: Boolean = true, content: @Composable () -> Unit) {
    val animate by rememberAnimationsEnabled()
    val powerSave by rememberPowerSaveMode()
    val throttle by com.pixel.intelligentsearch.core.performance.ADPFThermalManager.sharedThermalThrottleLevel.collectAsStateWithLifecycle()
    val hot = throttle >= com.pixel.intelligentsearch.core.performance.ADPFThermalManager.ThermalThrottleLevel.SEVERE
    val running = active && animate && !hot && !powerSave
    val clock = remember { LoopClock() }
    LaunchedEffect(clock, running) {
        if (running) clock.run()
    }
    CompositionLocalProvider(LocalLoopClock provides clock, content = content)
}

/**
 * An endless loop from 0 to 1 over [durationMs], eased by [easing], back and forth when [reverse], as
 * `infiniteRepeatable(tween(durationMs, easing = easing))` would run it. Returns a reader: read it in drawing or layout,
 * so the loop redraws and never recomposes. Detaches cleanly when animations are disabled or Battery Saver is active.
 */
@Composable
internal fun rememberLoop(durationMs: Int, easing: Easing = FastOutSlowInEasing, reverse: Boolean = false): LoopReader {
    val animate by rememberAnimationsEnabled()
    val powerSave by rememberPowerSaveMode()
    val enabled = animate && !powerSave
    val clock = LocalLoopClock.current ?: run {
        val own = remember { LoopClock() }
        LaunchedEffect(own, enabled) {
            if (enabled) own.run()
        }
        own
    }
    val loop = remember(durationMs, easing, reverse) { Loop(durationMs * 1_000_000L, easing, reverse) }
    DisposableEffect(clock, loop, enabled) {
        if (enabled) clock.add(loop)
        onDispose { clock.remove(loop) }
    }
    return remember(clock, loop, enabled) {
        if (enabled) LoopReader { clock.fraction(loop) } else LoopReader { loop.easing.transform(0f) }
    }
}

/**
 * The light behind the page: three soft glows (the accent, the tertiary and a warm one) drifting very slowly on
 * their own paths, 40 to 60 seconds each way. Still with animations off. In dark mode the accent and tertiary glows
 * are as strong as text drawn over them ([onPage]) allows while keeping over 5:1.
 */
@Composable
internal fun LivingLight(warm: Color, modifier: Modifier = Modifier, moving: Boolean = true) {
    val scheme = MaterialTheme.colorScheme
    val animate by rememberAnimationsEnabled()
    val powerSave by rememberPowerSaveMode()
    val throttle by com.pixel.intelligentsearch.core.performance.ADPFThermalManager.sharedThermalThrottleLevel.collectAsStateWithLifecycle()
    val hot = throttle >= com.pixel.intelligentsearch.core.performance.ADPFThermalManager.ThermalThrottleLevel.SEVERE
    val dark = scheme.surface.luminance() < 0.5f
    val a = androidx.compose.ui.graphics.lerp(scheme.primaryContainer, scheme.primary, 0.3f).copy(alpha = if (dark) 0.65f else 0.6f)
    val b = androidx.compose.ui.graphics.lerp(scheme.tertiaryContainer, scheme.tertiary, 0.3f).copy(alpha = if (dark) 0.4f else 0.5f)
    val c = warm.copy(alpha = if (dark) 0.18f else 0.3f)
    // Quantize the 40–60s sweeps at 24 Hz (< 0.4 px step on 500–1000 px soft gradients) so full-screen redraws run
    // 5x less often on 120 Hz displays, and hold still when off-page, in Battery Saver, or thermally throttled.
    val last = remember { floatArrayOf(0.3f, 0.3f, 0.3f) }
    val t = when {
        !animate || powerSave -> remember { LoopReader { 0.3f }.let { Triple(it, it, it) } }
        !moving || hot -> remember(last) {
            Triple(LoopReader { last[0] }, LoopReader { last[1] }, LoopReader { last[2] })
        }
        else -> {
            val l0 = rememberLoop(48_000, reverse = true)
            val l1 = rememberLoop(60_000, reverse = true)
            val l2 = rememberLoop(40_000, reverse = true)
            val q0 = remember(l0) { derivedStateOf { (l0() * 1152f).toInt() / 1152f } }
            val q1 = remember(l1) { derivedStateOf { (l1() * 1440f).toInt() / 1440f } }
            val q2 = remember(l2) { derivedStateOf { (l2() * 960f).toInt() / 960f } }
            remember(q0, q1, q2, last) {
                Triple(
                    LoopReader { q0.value.also { last[0] = it } },
                    LoopReader { q1.value.also { last[1] = it } },
                    LoopReader { q2.value.also { last[2] = it } }
                )
            }
        }
    }
    // Each glow's gradient is made once per size, around the origin at its smallest radius, then moved and scaled to
    // where the glow is on each frame. A gradient made new every frame kept the collector busy while the page sat open.
    Spacer(
        modifier.fillMaxSize().drawWithCache {
            val w = size.width
            if (w <= 0f) return@drawWithCache onDrawBehind {}
            val ra = w * 0.75f
            val rb = w * 0.62f
            val rc = w * 0.5f
            val ga = Brush.radialGradient(listOf(a, Color.Transparent), center = Offset.Zero, radius = ra)
            val gb = Brush.radialGradient(listOf(b, Color.Transparent), center = Offset.Zero, radius = rb)
            val gc = Brush.radialGradient(listOf(c, Color.Transparent), center = Offset.Zero, radius = rc)
            onDrawBehind {
                val pa = t.first()
                glow(ga, ra, w * (-0.05f + 0.16f * pa), size.height * (0.02f + 0.1f * pa), w * (0.75f + 0.08f * sin(pa * 3.14f)))
                val pb = t.second()
                glow(gb, rb, w * (1.02f - 0.18f * pb), size.height * (0.22f + 0.07f * pb), w * (0.62f + 0.1f * pb))
                val pc = t.third()
                glow(gc, rc, w * (0.2f + 0.3f * pc), size.height * (0.1f - 0.02f * pc), w * (0.5f + 0.06f * pc))
            }
        }
    )
}

/** Draws [brush], a radial gradient of [made] radius around the origin, as a glow of [radius] centered at [x], [y]. */
private fun DrawScope.glow(brush: Brush, made: Float, x: Float, y: Float, radius: Float) {
    translate(x, y) {
        scale(radius / made, pivot = Offset.Zero) {
            drawCircle(brush, made, Offset.Zero)
        }
    }
}

/** Whether these positioned coordinates currently intersect the visible window viewport. */
internal fun LayoutCoordinates.isInViewport(containerSize: IntSize): Boolean {
    if (!isAttached) return false
    val bounds = boundsInWindow()
    return bounds.width > 0f && bounds.height > 0f &&
        (containerSize.height <= 0 || (bounds.bottom > 0f && bounds.top < containerSize.height)) &&
        (containerSize.width <= 0 || (bounds.right > 0f && bounds.left < containerSize.width))
}

/**
 * Calls [onSeen] once, the first time this comes onto the screen (its top 40 dp above the window's bottom), so
 * a part can start its animation when the user gets to it rather than off screen.
 */
internal fun Modifier.onFirstSeen(onSeen: () -> Unit): Modifier = composed {
    var seen by remember { mutableStateOf(false) }
    if (seen) return@composed this
    val height = LocalWindowInfo.current.containerSize.height
    val margin = with(LocalDensity.current) { 40.dp.toPx() }
    onGloballyPositioned { coordinates ->
        if (!seen && coordinates.boundsInWindow().top < height - margin) {
            seen = true
            onSeen()
        }
    }
}

/**
 * [text], each letter rising into place one after another as it first shows, inking in from a light 250 weight to
 * [style]'s own as it rises (all at once with animations off). A settled letter is drawn in [style] itself.
 */
@Composable
internal fun SettleText(text: String, style: TextStyle, color: Color, modifier: Modifier = Modifier, delayMs: Long = 120) {
    val animate by rememberAnimationsEnabled()
    val density = LocalDensity.current
    val letters = remember(text) { text.map { Animatable(if (animate) 0f else 1f) } }
    LaunchedEffect(text, animate) {
        if (!animate) {
            letters.forEach { it.snapTo(1f) }
            return@LaunchedEffect
        }
        delay(delayMs)
        letters.forEachIndexed { i, letter ->
            launchLater(i * 28L) { letter.animateTo(1f, arriveSpring()) }
        }
    }
    val rest = (style.fontWeight ?: FontWeight.Normal).weight
    // Word by word, so a line wider than its place (the largest text on a narrow screen) wraps between words
    // where it was cut off mid-word; on one line it is drawn as before.
    val words = remember(text) { wordSpans(text) }
    FlowRow(modifier.clearAndSetSemantics { contentDescription = text }) {
        words.forEach { word ->
            Row {
                for (i in word) {
                    // Recomposes only when the letter reaches the next weight step, not on every frame.
                    val weight by remember(letters, rest) { derivedStateOf { settleWeight(letters[i].value, rest) } }
                    Text(
                        text[i].toString(),
                        style = if (weight >= rest) style else style.copy(fontFamily = SettleFamily, fontWeight = FontWeight(weight)),
                        color = color,
                        modifier = Modifier.graphicsLayer {
                            val p = letters[i].value
                            alpha = (p * 2f).coerceIn(0f, 1f)
                            translationY = (1f - p) * with(density) { 12.dp.toPx() }
                        }
                    )
                }
            }
        }
    }
}

/** [text]'s words as index ranges, each with the spaces after it, so the ranges cover every letter in order. */
internal fun wordSpans(text: String): List<IntRange> {
    val spans = ArrayList<IntRange>()
    var start = 0
    for (i in text.indices) {
        val endsWord = text[i] == ' ' && (i + 1 == text.length || text[i + 1] != ' ')
        if (endsWord || i == text.lastIndex) {
            spans += start..i
            start = i + 1
        }
    }
    return spans
}

/** The lightest weight a [SettleText] letter starts from, as in the approved design. */
private const val SETTLE_FROM = 250

/** How far apart the weights a settling letter passes through are: fine enough to read as one smooth inking in. */
private const val SETTLE_STEP = 25

/** A letter's weight at [progress] of its settle toward [rest], on [SETTLE_STEP] steps from [SETTLE_FROM]. */
private fun settleWeight(progress: Float, rest: Int): Int {
    if (rest <= SETTLE_FROM) return rest
    val w = SETTLE_FROM + (rest - SETTLE_FROM) * progress.coerceIn(0f, 1f)
    return (SETTLE_FROM + ((w - SETTLE_FROM) / SETTLE_STEP).toInt() * SETTLE_STEP).coerceAtMost(rest)
}

/**
 * Google Sans Flex at each step a settling letter passes through, with the same axis settings as [GoogleSansFlex],
 * whose own weights start at 300. Each weight's typeface is made the first time it is drawn.
 */
@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
private val SettleFamily = FontFamily(
    (SETTLE_FROM until 700 step SETTLE_STEP).map { w ->
        Font(
            R.font.google_sans_flex,
            FontWeight(w),
            variationSettings = FontVariation.Settings(
                FontVariation.weight(w),
                FontVariation.width(100f),
                FontVariation.slant(0f),
                FontVariation.grade(0),
                FontVariation.Setting("ROND", 0f)
            )
        )
    }
)

/** [text] whose letters hop one after another each time [hops] changes. */
@Composable
internal fun HopText(text: String, hops: Int, style: TextStyle, color: Color, modifier: Modifier = Modifier) {
    val animate by rememberAnimationsEnabled()
    val density = LocalDensity.current
    val lift = remember(text) { text.map { Animatable(0f) } }
    LaunchedEffect(hops) {
        if (hops == 0 || !animate) return@LaunchedEffect
        lift.forEachIndexed { i, letter ->
            launchLater(i * 40L) {
                letter.animateTo(1f, tween(170, easing = FastOutSlowInEasing))
                letter.animateTo(0f, arriveSpring())
            }
        }
    }
    Row(modifier.clearAndSetSemantics { contentDescription = text }) {
        text.forEachIndexed { i, c ->
            Text(c.toString(), style = style, color = color, modifier = Modifier.graphicsLayer {
                translationY = -lift[i].value * with(density) { 9.dp.toPx() }
            })
        }
    }
}

/** Runs [block] in a child coroutine after [delayMs]. */
private fun kotlinx.coroutines.CoroutineScope.launchLater(delayMs: Long, block: suspend () -> Unit) {
    launch {
        delay(delayMs)
        block()
    }
}

/** A soft light sweeping across, every five seconds after the first. */
internal fun Modifier.sheen(active: Boolean = true): Modifier = composed {
    val animate by rememberAnimationsEnabled()
    if (!animate || !active) return@composed this
    val p = rememberLoop(5_000, LinearEasing)
    // Sweeps in the last 30% of each cycle. Until then this holds at 0, and what it is on isn't drawn again.
    val sweep = remember(p) { derivedStateOf { ((p() - 0.7f) / 0.3f).coerceIn(0f, 1f) } }
    drawWithCache {
        val halfBand = size.width * 0.25f
        val brush = Brush.linearGradient(
            listOf(Color.Transparent, Color.White.copy(alpha = 0.12f), Color.Transparent),
            start = Offset(-halfBand, 0f),
            end = Offset(halfBand, size.height)
        )
        onDrawWithContent {
            drawContent()
            val s = sweep.value
            if (s <= 0f || s >= 1f) return@onDrawWithContent
            val x = -size.width * 0.6f + s * size.width * 2.2f
            translate(left = x) {
                drawRect(brush, topLeft = Offset(-x, 0f), size = size)
            }
        }
    }
}

/** A gentle breath: up to 6% larger and back, every 2.4 seconds. */
internal fun Modifier.breathe(active: Boolean = true): Modifier = composed {
    val animate by rememberAnimationsEnabled()
    if (!animate || !active) return@composed this
    val breath = rememberLoop(1_200, reverse = true)
    graphicsLayer {
        val s = 1f + 0.06f * breath()
        scaleX = s
        scaleY = s
    }
}

/** A burst of confetti from a point, for a small celebration. */
internal fun interface Confetti {
    fun burst(at: Offset)
}

internal val LocalConfetti = staticCompositionLocalOf { Confetti { } }

private class Piece(val x: Float, val y: Float, val vx: Float, val vy: Float, val spin: Float, val color: Color, val born: Long)

private class ConfettiState {
    val pieces = mutableStateListOf<Piece>()
    var origin = Offset.Zero
    var colors: List<Color> = emptyList()
    var animate = true
}

/**
 * Where confetti flies: bursts of 26 pieces in the page's colors, thrown up and falling with gravity and fading over
 * 1.3 seconds. Nothing with animations off.
 */
@Composable
internal fun ConfettiHost(content: @Composable BoxScope.() -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val isFestive = com.pixel.intelligentsearch.core.theme.LocalThemeMode.current.isFestive
    val animate by rememberAnimationsEnabled()
    val state = remember { ConfettiState() }
    val colors = if (isFestive) {
        listOf(Color(0xFFFF3B4E), Color(0xFFFFD85E), Color(0xFF28DB82), Color(0xFFF4FAFF))
    } else {
        listOf(scheme.primary, scheme.tertiary, Color(0xFFF2B872), Color(0xFF9DD7A6))
    }
    SideEffect {
        state.animate = animate
        state.colors = colors
    }
    val confetti = remember(state) {
        Confetti { at ->
            if (!state.animate) return@Confetti
            val palette = state.colors
            if (palette.isEmpty()) return@Confetti
            val local = at - state.origin
            val t = System.nanoTime()
            repeat(26) { i ->
                val angle = -Math.PI / 2 + (Random.nextFloat() - 0.5f) * 2.2f
                val speed = 900f + Random.nextFloat() * 900f
                state.pieces += Piece(
                    local.x, local.y,
                    (cos(angle) * speed).toFloat(), (sin(angle) * speed).toFloat(),
                    Random.nextFloat() * 720f, palette[i % palette.size], t
                )
            }
        }
    }
    Box(Modifier.fillMaxSize().onGloballyPositioned { state.origin = it.boundsInWindow().topLeft }) {
        CompositionLocalProvider(LocalConfetti provides confetti) { content() }
        ConfettiLayer(state.pieces)
    }
}

/** Isolated confetti overlay so burst state and frame ticks never recompose the host's content. */
@Composable
private fun ConfettiLayer(pieces: SnapshotStateList<Piece>) {
    var now by remember { mutableLongStateOf(0L) }
    val active = pieces.isNotEmpty()
    LaunchedEffect(active) {
        if (!active) return@LaunchedEffect
        while (pieces.isNotEmpty()) {
            withFrameNanos { frame ->
                now = frame
                pieces.removeAll { (frame - it.born) / 1e9f > 1.3f }
            }
        }
    }
    if (!active) return
    Canvas(Modifier.fillMaxSize()) {
        val size7 = Size(7.dp.toPx(), 11.dp.toPx())
        for (p in pieces) {
            val age = ((now - p.born) / 1e9f).coerceAtLeast(0f)
            val x = p.x + p.vx * age
            val y = p.y + p.vy * age + 1600f * age * age
            val alpha = (1f - age / 1.3f).coerceIn(0f, 1f)
            rotate(p.spin * age, pivot = Offset(x, y)) {
                drawRect(p.color.copy(alpha = alpha), topLeft = Offset(x - size7.width / 2, y - size7.height / 2), size = size7)
            }
        }
    }
}
