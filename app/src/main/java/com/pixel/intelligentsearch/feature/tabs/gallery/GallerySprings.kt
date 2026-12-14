package com.pixel.intelligentsearch.feature.tabs.gallery

import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.channels.Channel
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.sqrt

/*
 * The swatch fan's and the full preview's motion, as the approved mockup (Direction B, refined) runs it: damped harmonic
 * oscillators integrated at 240 Hz on the frame clock, with staged moves ([After]) counted on the same clock, so a slow
 * frame can never pull a stage and the springs apart. Many springs, one draw per frame.
 */

/** A spring's stiffness and damping ratio: the M3 Expressive tokens. */
internal class SpringTok(val k: Float, val z: Float)

/*
 * The cards move as stiff paper with weight: Android 18's M3 Expressive spatial springs at 0.9 damping (no wobble, no
 * jelly), and [land] for the last settle into a slot, which overshoots once, slightly, and stops.
 */
internal object SP {
    /** Spatial default: a card picked up, slid out, turned toward the pull, nudged by the card filed over it. */
    val spatial = SpringTok(700f, 0.9f)
    /** Spatial slow: the stack stepping back, the lapping edge, a full-screen card sliding in. */
    val slow = SpringTok(300f, 0.9f)
    /** The landing: a card coming down into its slot and turning straight, one slight overshoot (about 1%). */
    val land = SpringTok(600f, 0.82f)
}

internal interface Stepper {
    fun step(dt: Float)
}

/**
 * The frame clock everything here moves on. [run] steps the active springs and timers once a frame, then calls the
 * frame's draw once if anything moved. Idle, it waits without asking for frames.
 */
internal class MotionClock {
    private val active = LinkedHashSet<Stepper>()
    private val stepScratch = ArrayList<Stepper>(16)
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var kickedAt = -1L
    /** Something moved: the frame's draw runs. */
    var dirty = false

    fun add(s: Stepper) {
        if (active.add(s)) kick()
    }

    fun remove(s: Stepper) { active.remove(s) }
    fun has(s: Stepper) = s in active

    /** Asks for a frame (the draw runs in it). */
    fun kick() {
        dirty = true
        if (kickedAt < 0) kickedAt = System.nanoTime()
        wake.trySend(Unit)
    }

    suspend fun run(onFrame: () -> Unit) {
        var last = -1L
        while (true) {
            if (active.isEmpty() && !dirty) {
                last = -1L
                kickedAt = -1L
                wake.receive()
            }
            withFrameNanos { t ->
                val from = if (last >= 0) last else if (kickedAt >= 0) kickedAt else t - 16_000_000L
                val dt = ((t - from) / 1e9f).coerceIn(0.001f, 0.05f)
                last = t
                kickedAt = -1L
                stepScratch.clear()
                stepScratch.addAll(active)
                for (i in 0 until stepScratch.size) {
                    val s = stepScratch[i]
                    if (s in active) s.step(dt)
                }
                stepScratch.clear()
                if (dirty) {
                    dirty = false
                    onFrame()
                }
            }
        }
    }
}

/** A critically-damped harmonic spring from [x] toward its target [t]. */
internal class Spr(var x: Float, o: SpringTok, private val clock: MotionClock, private val eps: Float = 0.002f) : Stepper {
    var v = 0f
    var t = x
    private var k = 0f
    private var c = 0f
    private var done: (() -> Unit)? = null

    init { use(o) }

    fun use(o: SpringTok): Spr {
        k = o.k
        c = 2f * o.z * sqrt(o.k)
        return this
    }

    val active: Boolean get() = clock.has(this)

    fun to(target: Float, vel: Float? = null, o: SpringTok? = null, done: (() -> Unit)? = null): Spr {
        if (o != null) use(o)
        t = target
        if (vel != null) v = vel
        this.done = done
        clock.add(this)
        clock.kick()
        return this
    }

    fun set(nx: Float): Spr {
        x = nx
        t = nx
        v = 0f
        clock.remove(this)
        clock.kick()
        return this
    }

    fun stop() = clock.remove(this)

    override fun step(dt: Float) {
        val n = max(1, ceil(dt * 240f).toInt())
        val h = dt / n
        for (i in 0 until n) {
            val a = -k * (x - t) - c * v
            v += a * h
            x += v * h
        }
        clock.dirty = true
        if (abs(x - t) < eps && abs(v) < eps * 20f) {
            x = t
            v = 0f
            clock.remove(this)
            val d = done
            done = null
            d?.invoke()
        }
    }
}

