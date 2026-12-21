package com.pixel.intelligentsearch.feature.search.today

import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.pixel.intelligentsearch.core.theme.mcu.Hct
import com.pixel.intelligentsearch.core.ui.RuntimeShaderPool
import org.intellij.lang.annotations.Language
import java.util.Random
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The voice nebula that floats above the search bar while its Voice Nebula shortcut listens
 * ([com.pixel.intelligentsearch.feature.widget.VoiceNebulaActivity]) by **NG Designs**:
 *
 * Preserves the exact Voice Nebula DNA — four spring-driven light volumes orbiting and stretching into
 * organic triangle/heart plumes, a luminous centroid core, Material Morph 45° diamond halftone stipple
 * masked inside the mass, and outward-drifting pinpoint stardust — upgraded with:
 * - **AGSL Volumetric Silk Shader (API 33+ via [VoiceNebulaShaders])**: fuses the 4 spring-driven lobes
 *   into a two-scale domain-warped silk metaball volume with internal overlap filaments, iridescent
 *   primary-to-tertiary edge sheen, strictly `[0, 1]` premultiplied exponential tonemapping in Dark mode,
 *   and translucent Murano jewel clarity in Light mode (plus an upgraded HCT multi-lobe Canvas fallback
 *   on Android 12).
 * - **Real Material You HCT Color Harmony**: derives deep, mid, iridescent tertiary, and pastel core tones
 *   directly from the active `ColorScheme` (`primary`, `secondary`, `tertiary`) in perceptual HCT space.
 * - **Acoustic Stipple Ripple & 3-Layer Stardust**: onset waves gently modulate the 45° diamond stipple,
 *   while 3 depth layers of luminous pinpoint stardust drift along curved orbital wakes with needle-fine
 *   optical diffraction glints on sibilant/twinkle peaks.
 * - **Lifecycle Choreography**: joyful core-condensing commit + expanding harmonic silk shockwave when
 *   words are recognized, distinct from a soft outward exhale dissolve on cancel.
 *
 * Every shader, paint, path, and particle array is allocated once per session so drawing allocates nothing.
 */
internal class NebulaPainter {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val silkPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val trailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val glintPath = Path()
    private val matrix = Matrix()

    private val lobeShaders = arrayOfNulls<Shader>(LOBES)
    private var haloShader: Shader? = null
    private var coreShader: Shader? = null

    private var paletteInitialized = false
    private var lastPrimaryArgb = 0
    private var lastTertiaryArgb = 0
    private var lastHasPrimary = false
    private var lastHasTertiary = false
    private var lastDark = false
    private var lastHueBits = 0
    private var colDeep = 0
    private var colMid = 0
    private var colTert = 0
    private var colCore = 0

    // Normalized lobe spring physics (in units of r, fed directly into AGSL & stipple/stardust density)
    private val ox = FloatArray(LOBES)
    private val oy = FloatArray(LOBES)
    private val vx = FloatArray(LOBES)
    private val vy = FloatArray(LOBES)
    private val lx = FloatArray(LOBES)
    private val ly = FloatArray(LOBES)
    private val lr = FloatArray(LOBES) { SIZE[it] }
    private val lw = FloatArray(LOBES) { if (it < 3) 1f else 0.5f }

    private val bands = FloatArray(3)
    private var onset = 0f
    private var onsetWave = 0f
    private var onsetWaveR = 0f
    private var energy = 0f
    private var sparkle = 0f
    private var spin = 0f
    private var lastT = Float.NaN

    // 3-depth-layer stardust SoA (layer 0 = deep dust, 1 = mid curved trails, 2 = hero diffraction glints)
    private val random = Random(19)
    private val starLayer = IntArray(STARS)
    private val starAng = FloatArray(STARS)
    private val starR = FloatArray(STARS)
    private val starTw = FloatArray(STARS)
    private val starPh = FloatArray(STARS)
    private val starDrift = FloatArray(STARS)
    private val starSwirlSign = FloatArray(STARS)
    private val starSizeMul = FloatArray(STARS)

    init {
        for (i in 0 until STARS) {
            val layer = when {
                i < 42 -> 0
                i < 106 -> 1
                else -> 2
            }
            starLayer[i] = layer
            starAng[i] = random.nextFloat() * TAU
            starR[i] = (if (layer == 0) 0.14f else 0.10f) + sqrt(random.nextFloat()) * (if (layer == 2) 0.90f else 0.94f)
            starTw[i] = (if (layer == 2) 2.4f else 1.4f) + random.nextFloat() * 3.2f
            starPh[i] = random.nextFloat() * TAU
            starSwirlSign[i] = (if (i % 2 == 0) 1f else -1f) * (0.28f + random.nextFloat() * 0.35f)
            starSizeMul[i] = when (layer) {
                0 -> 0.46f + random.nextFloat() * 0.26f
                1 -> 0.64f + random.nextFloat() * 0.38f
                else -> 0.80f + random.nextFloat() * 0.34f
            }
        }
    }

    /**
     * Draws the upgraded Voice Nebula centered on ([cx], [cy]) in a square [w] pixels wide at [t] seconds.
     *
     * [sound] holds `[loud, low, mid, high, onset]`. [shown] is the reveal progress `0..1`, [commitProgress]
     * (`0..1`) drives joyful core condensation + harmonic shockwave when words are recognized, and
     * [cancelProgress] (`0..1`) drives a gentle outward dissolve when dismissed. Pass [silkShader] on API 33+
     * for the AGSL volumetric silk pass; when null (Android 12 or software preview), the upgraded HCT
     * multi-lobe Canvas path renders seamlessly.
     */
    fun draw(
        c: Canvas,
        cx: Float,
        cy: Float,
        w: Float,
        t: Float,
        sound: FloatArray,
        talking: Boolean,
        dark: Boolean,
        hue: Float,
        moving: Boolean,
        shown: Float,
        commitProgress: Float = 0f,
        cancelProgress: Float = 0f,
        primary: Color = Color.Unspecified,
        tertiary: Color = Color.Unspecified,
        silkShader: RuntimeShader? = null
    ) {
        if (shown <= 0.005f || w <= 1f) return
        ensurePalette(hue, dark, primary, tertiary)

        val dt = if (lastT.isNaN() || !moving) 0f else (t - lastT).coerceIn(0f, 0.05f)
        lastT = t

        val loud = sound[0].coerceIn(0f, 1f)
        val bLow = sound[1].coerceIn(0f, 1f)
        val bMid = sound[2].coerceIn(0f, 1f)
        val bHigh = sound[3].coerceIn(0f, 1f)
        val rawOnset = sound[4].coerceIn(0f, 1f)

        if (!moving) {
            bands[0] = if (talking) max(0.55f, bLow) else 0.12f
            bands[1] = if (talking) max(0.48f, bMid) else 0.10f
            bands[2] = if (talking) max(0.42f, bHigh) else 0.08f
            energy = if (talking) 0.54f else 0.10f
            sparkle = if (talking) 0.72f else 0.16f
            onset = 0f
            onsetWave = 0f
        } else {
            val targets0 = bLow
            val targets1 = bMid
            val targets2 = bHigh
            bands[0] += (targets0 - bands[0]) * (1f - fastNegExp(dt * if (targets0 > bands[0]) 16f else 6f))
            bands[1] += (targets1 - bands[1]) * (1f - fastNegExp(dt * if (targets1 > bands[1]) 16f else 6f))
            bands[2] += (targets2 - bands[2]) * (1f - fastNegExp(dt * if (targets2 > bands[2]) 16f else 6f))

            if (rawOnset > 0.24f && onset < 0.24f) {
                onsetWave = min(1f, rawOnset * 1.35f)
                onsetWaveR = 0.10f
            }
            onset = max(rawOnset, onset * 0.06f.pow(dt))
            if (onsetWave > 0.01f) {
                onsetWaveR += dt * 1.85f
                onsetWave *= 0.16f.pow(dt)
            }

            val targetEnergy = if (talking) loud else 0f
            energy += (targetEnergy - energy) * (1f - fastNegExp(dt * if (targetEnergy > energy) 14f else 4.2f))
            val targetSparkle = if (talking) (0.36f + loud * 0.85f + bands[2] * 0.36f) else 0.10f
            sparkle += (targetSparkle - sparkle) * (1f - fastNegExp(dt * if (talking) 7f else 2.2f))
            spin += dt * (0.20f + energy * 0.58f + commitProgress * 1.45f)
        }

        val e = energy
        val cp = commitProgress.coerceIn(0f, 1f)
        val xp = cancelProgress.coerceIn(0f, 1f)
        val u = w / 190f
        val breathe = 1f + 0.046f * sin(t * 0.92f) + 0.025f * sin(t * 1.68f + 1.1f)
        val commitTighten = 1f - smoothstep(0f, 0.85f, cp) * 0.44f
        val cancelExhale = 1f + smoothstep(0f, 1f, xp) * 0.15f
        val r = w * 0.215f * breathe * (1f - 0.05f * (1f - min(1f, e * 3f)) + e * 0.18f) *
            (0.58f + 0.42f * shown) * commitTighten * cancelExhale

        // 1) Step the 4 orbiting spring lobes in normalized coordinates (units of r)
        val idleWobble = 1f - min(1f, e * 2f)
        for (i in 0 until LOBES) {
            val band = when (i) {
                0 -> bands[0]
                1 -> bands[1]
                2 -> bands[2]
                else -> bands[1] * 0.45f + bands[2] * 0.78f
            }
            val show = if (i < 3) 1f else {
                (0.30f + 0.70f * max(0f, sin(t * 0.26f + 1.2f))) * (0.54f + e * 0.65f + bands[2] * 0.45f)
            }
            val a = PHASE[i] + t * (0.20f + 0.075f * i) * 0.36f + spin * 0.42f
            val dBase = (DIST[i] + 0.095f * sin(t * 0.52f + i * 2.1f) + 0.065f * sin(t * 0.19f + i * 1.8f) * idleWobble) *
                (1f - cp * 0.80f)
            val push = (0.48f * band + 0.28f * onset) * (if (i % 2 == 1) 1.05f else 0.78f) * (1f - cp)
            val ta = a + (i - 1) * 0.44f
            val kx = cos(ta) * push
            val ky = sin(ta) * push
            if (moving && dt > 0f) {
                vx[i] += (SPRING * (kx - ox[i]) - DAMP * vx[i]) * dt
                vy[i] += (SPRING * (ky - oy[i]) - DAMP * vy[i]) * dt
                ox[i] += vx[i] * dt
                oy[i] += vy[i] * dt
            }
            lx[i] = cos(a) * dBase + ox[i]
            ly[i] = sin(a) * dBase + oy[i]
            lr[i] = SIZE[i] * (1f + 0.11f * sin(t * 0.72f + i) + band * 0.28f)
            lw[i] = show.coerceIn(0f, 1.15f)
        }

        val mxN = (lx[0] + lx[1] + lx[2]) / 3f
        val myN = (ly[0] + ly[1] + ly[2]) / 3f
        val mx = cx + mxN * r
        val my = cy + myN * r

        // 2) Volumetric silk nebula pass (AGSL RuntimeShader on API 33+, upgraded HCT Canvas fallback on API 31–32)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && silkShader != null) {
            drawAgslSilk(c, silkShader, cx, cy, r, if (moving) t else 3.4f, dark, shown, cp)
        } else {
            drawCanvasFallbackVolume(c, cx, cy, mx, my, r, e, dark, shown, cp)
        }

        // 3) SRC_OVER optical detail pass: 45° Material Morph diamond stipple + 3-layer stardust + commit pulse
        dotPaint.blendMode = BlendMode.SRC_OVER
        trailPaint.blendMode = BlendMode.SRC_OVER

        // 3a. Legible 45° diamond halftone stipple modulated by onset acoustic wave
        val cell = r / 6.0f
        val h = cell * HALF_SQRT2
        val span = ceil(r * 1.55f / h).toInt()
        val stippleBase = 0.5f * cell * 0.33f
        val stippleAlpha = (if (dark) 0.20f else 0.25f) * shown * (1f - cp * 0.65f)
        if (stippleAlpha > 0.01f) {
            for (ga in -span..span) {
                val x = mx + ga * h
                var gc = -span + ((ga + span) and 1)
                while (gc <= span) {
                    val y = my + gc * h
                    val nx = (x - cx) / r
                    val ny = (y - cy) / r
                    val v = densityNorm(nx, ny)
                    if (v >= 0.16f) {
                        val dmx = nx - mxN
                        val dmy = ny - myN
                        val distFromCore = sqrt(dmx * dmx + dmy * dmy)
                        val coreCalm = 0.56f + 0.44f * smoothstep(0.16f, 0.64f, distFromCore)
                        val waveD = (distFromCore - onsetWaveR) / 0.24f
                        val waveRing = if (onsetWave > 0.01f) onsetWave * fastNegExp(waveD * waveD) else 0f
                        val dotRgb = if (dark) mixRgb(colCore, colTert, (distFromCore * 0.45f).coerceIn(0f, 0.55f)) else AndroidColor.WHITE
                        val sv = sqrt(v)
                        val dotR = stippleBase * (sv * sqrt(sv)) * (1f + waveRing * 0.52f)
                        dotPaint.color = dotRgb
                        dotPaint.alpha = (stippleAlpha * coreCalm * (0.82f + waveRing * 0.85f) * 255f).toInt().coerceIn(0, 255)
                        c.drawCircle(x, y, dotR, dotPaint)
                    }
                    gc += 2
                }
            }
        }

        // 3b. 3-Depth-Layer luminous pinpoint stardust (zero dark pepper flecks in Light mode!)
        val driftRate = if (moving && dt > 0f) {
            if (cp > 0.02f) {
                -dt * 1.48f * cp
            } else if (talking || sparkle > 0.05f) {
                dt * (0.04f + loud * 0.36f + bands[2] * 0.18f) * (if (talking) 1f else 0.32f)
            } else {
                0f
            }
        } else {
            0f
        }
        val spinBase = spin * 0.32f
        val highSpark = bands[2]
        val darkStarMidRgb = mixRgb(colCore, AndroidColor.WHITE, 0.45f)

        for (s in 0 until STARS) {
            val layer = starLayer[s]
            val layerSpeed = when (layer) {
                0 -> 0.45f
                1 -> 1.0f
                else -> 1.25f
            }
            if (driftRate != 0f) starDrift[s] += driftRate * layerSpeed
            var sr = starR[s] + starDrift[s]
            if (sr > 1.32f) {
                starR[s] = 0.08f + sqrt(random.nextFloat()) * 0.32f
                starDrift[s] = 0f
                starAng[s] = random.nextFloat() * TAU
                sr = starR[s]
            } else if (sr < 0.05f) {
                sr = 0.05f
            }

            val swirlSign = starSwirlSign[s]
            val ang = starAng[s] + spinBase * layerSpeed + starDrift[s] * swirlSign * 1.40f + cp * swirlSign * 1.85f
            val nx = mxN + cos(ang) * sr
            val ny = myN + sin(ang) * sr
            val dens = densityNorm(nx, ny)
            val edge = if (sr > 1.02f) max(0f, (1.32f - sr) / 0.30f) else 1f
            val twRaw = 0.5f + 0.5f * sin(t * starTw[s] + starPh[s])
            val tw = if (layer == 2) twRaw * twRaw * twRaw else twRaw * twRaw
            val baseA = (if (layer == 0) 0.16f else 0.22f) +
                sparkle * (if (layer == 2) 0.92f else 0.76f) +
                highSpark * (if (layer == 2) 0.32f else 0.14f)
            val alpha = (baseA * tw * edge * min(1f, dens * 1.85f + if (layer == 2) 0.12f else 0.03f) * shown)
                .coerceIn(0f, 1f)
            if (alpha < 0.03f) continue

            val sx = cx + nx * r
            val sy = cy + ny * r
            val sz = (0.40f + tw * (0.38f + sparkle * 0.36f)) * starSizeMul[s] * u
            val sCol = if (dark) {
                if (layer == 2) 0xFFFFFAFF.toInt() else darkStarMidRgb
            } else {
                if (layer == 0) colCore else AndroidColor.WHITE
            }

            // Gossamer curved velocity wake on mid/hero stardust during energetic speech
            if (layer >= 1 && e > 0.22f && moving && cp < 0.10f) {
                val prevAng = ang - 0.042f * swirlSign
                val prevR = max(0.05f, sr - 0.052f * (0.4f + e))
                val px = cx + (mxN + cos(prevAng) * prevR) * r
                val py = cy + (myN + sin(prevAng) * prevR) * r
                trailPaint.color = sCol
                trailPaint.alpha = (alpha * 0.30f * 255f).toInt().coerceIn(0, 255)
                trailPaint.strokeWidth = sz * 0.78f
                c.drawLine(sx, sy, px, py, trailPaint)
            }

            dotPaint.color = sCol
            dotPaint.alpha = (alpha * (if (dark) 0.96f else 0.90f) * 255f).toInt().coerceIn(0, 255)
            c.drawCircle(sx, sy, sz, dotPaint)

            // Needle-fine astronomical pinhole diffraction glint on peak hero twinkle
            if (layer == 2 && tw > 0.80f && (sparkle > 0.36f || highSpark > 0.26f)) {
                val arm = sz * (2.5f + highSpark * 1.1f)
                drawDiffractionGlint(c, sx, sy, arm, alpha * 0.65f)
            }
        }

        // 3c. Joyful commit harmonic silk shockwave as Nebula condenses into the search bar
        if (cp > 0.12f && cp < 0.98f) {
            val rp = smoothstep(0.12f, 0.96f, cp)
            val ringR = r * (0.42f + rp * 1.75f)
            val ringA = (1f - rp).pow(1.5f) * if (dark) 0.70f else 0.56f
            ringPaint.color = if (dark) colCore else colMid
            ringPaint.alpha = (ringA * 255f).toInt().coerceIn(0, 255)
            ringPaint.strokeWidth = max(0.9f, (2.5f - rp * 1.8f) * u)
            c.drawCircle(mx, my, ringR, ringPaint)
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun drawAgslSilk(
        c: Canvas,
        shader: RuntimeShader,
        cx: Float,
        cy: Float,
        r: Float,
        timeSec: Float,
        dark: Boolean,
        shown: Float,
        commitProgress: Float
    ) {
        shader.setFloatUniform("uCenter", cx, cy)
        shader.setFloatUniform("uR", r)
        shader.setFloatUniform("uTime", timeSec)
        shader.setFloatUniform("uSpin", spin)
        shader.setFloatUniform("uEnergy", energy)
        shader.setFloatUniform("uOnset", onset)
        shader.setFloatUniform("uShown", shown)
        shader.setFloatUniform("uCommit", commitProgress)
        shader.setFloatUniform("uDark", if (dark) 1f else 0f)
        shader.setFloatUniform("uLobe0", lx[0], ly[0], lr[0], lw[0])
        shader.setFloatUniform("uLobe1", lx[1], ly[1], lr[1], lw[1])
        shader.setFloatUniform("uLobe2", lx[2], ly[2], lr[2], lw[2])
        shader.setFloatUniform("uLobe3", lx[3], ly[3], lr[3], lw[3])
        shader.setFloatUniform("uBands", bands[0], bands[1], bands[2])
        shader.setColorUniform("uColDeep", colDeep)
        shader.setColorUniform("uColMid", colMid)
        shader.setColorUniform("uColTert", colTert)
        shader.setColorUniform("uColCore", colCore)

        silkPaint.shader = shader
        silkPaint.alpha = 255
        val half = r * 2.58f
        c.drawRect(cx - half, cy - half, cx + half, cy + half, silkPaint)
    }

    private fun drawCanvasFallbackVolume(
        c: Canvas,
        cx: Float,
        cy: Float,
        mx: Float,
        my: Float,
        r: Float,
        e: Float,
        dark: Boolean,
        shown: Float,
        commitProgress: Float
    ) {
        // Screen blend in Dark mode prevents additive RGB highlight blowout to flat white at loud speech.
        paint.blendMode = if (dark) BlendMode.SCREEN else BlendMode.SRC_OVER
        val ha = (if (dark) 0.16f else 0.10f) * (1f + e * 0.65f) * (1f - commitProgress * 0.5f) * shown
        disc(c, haloShader, cx, cy, r * 2.15f, ha)
        val lobeAlphaGain = (if (dark) 0.50f else 0.48f) * (1f + e * 0.22f) * shown
        for (i in 0 until LOBES) {
            val wLobe = lw[i]
            if (wLobe > 0.02f) {
                disc(c, lobeShaders[i], cx + lx[i] * r, cy + ly[i] * r, lr[i] * r * 1.62f, lobeAlphaGain * wLobe)
            }
        }
        val coreR = r * ((0.76f + e * 0.20f) * (1f - commitProgress * 0.34f))
        val coreAlpha = min(
            if (dark) 0.88f else 0.72f,
            (if (dark) 0.46f else 0.52f) * (0.48f + e * 0.68f + onset * 0.20f + commitProgress * 0.90f)
        ) * shown
        disc(c, coreShader, mx, my, coreR, coreAlpha)
    }

    private fun drawDiffractionGlint(c: Canvas, x: Float, y: Float, arm: Float, alpha: Float) {
        if (alpha <= 0.02f || arm <= 0.6f) return
        val waist = max(0.22f, arm * 0.062f)
        glintPath.rewind()
        glintPath.moveTo(x, y - arm)
        glintPath.quadTo(x + waist, y - waist, x + arm, y)
        glintPath.quadTo(x + waist, y + waist, x, y + arm)
        glintPath.quadTo(x - waist, y + waist, x - arm, y)
        glintPath.quadTo(x - waist, y - waist, x, y - arm)
        glintPath.close()
        dotPaint.color = AndroidColor.WHITE
        dotPaint.alpha = (alpha * 255f).toInt().coerceIn(0, 255)
        c.drawPath(glintPath, dotPaint)
    }

    private fun densityNorm(nx: Float, ny: Float): Float {
        var v = 0f
        for (i in 0 until LOBES) {
            val weight = lw[i]
            if (weight <= 0.01f) continue
            val dx = nx - lx[i]
            val dy = ny - ly[i]
            val rr = max(0.12f, lr[i])
            val q = (dx * dx + dy * dy) / (rr * rr * 0.85f)
            if (q < EXP_LUT_MAX) v += weight * fastNegExp(q * 1.25f)
        }
        return min(1f, v * 0.72f)
    }

    private fun disc(c: Canvas, shader: Shader?, x: Float, y: Float, radius: Float, alpha: Float) {
        if (shader == null || alpha <= 0.004f || radius <= 0.5f) return
        matrix.setScale(radius, radius)
        matrix.postTranslate(x, y)
        shader.setLocalMatrix(matrix)
        paint.shader = shader
        paint.alpha = (min(1f, alpha) * 255f).toInt()
        c.drawCircle(x, y, radius, paint)
    }

    /**
     * Derives rich perceptual Material You HCT volumes from [primary]/[tertiary] (or [hue] when omitted):
     * velvety deep primary, vibrant mid primary, iridescent tertiary rim, and saturated tinted pastel core.
     */
    private fun ensurePalette(hue: Float, dark: Boolean, primary: Color, tertiary: Color) {
        val hasPrimary = primary != Color.Unspecified
        val hasTertiary = tertiary != Color.Unspecified
        val pArgb = if (hasPrimary) primary.toArgb() else 0
        val tArgb = if (hasTertiary) tertiary.toArgb() else 0
        val hueBits = if (hasPrimary) 0 else hue.toRawBits()
        if (paletteInitialized &&
            hasPrimary == lastHasPrimary &&
            hasTertiary == lastHasTertiary &&
            pArgb == lastPrimaryArgb &&
            tArgb == lastTertiaryArgb &&
            dark == lastDark &&
            hueBits == lastHueBits
        ) return
        paletteInitialized = true
        lastHasPrimary = hasPrimary
        lastHasTertiary = hasTertiary
        lastPrimaryArgb = pArgb
        lastTertiaryArgb = tArgb
        lastDark = dark
        lastHueBits = hueBits

        val pHct = if (hasPrimary) Hct.fromInt(pArgb) else Hct.from(hue.toDouble(), 52.0, 56.0)
        val pHue = pHct.hue
        val tHue = if (hasTertiary) {
            val rawT = Hct.fromInt(tArgb).hue
            val delta = ((rawT - pHue + 540.0) % 360.0) - 180.0
            if (kotlin.math.abs(delta) < 18.0) (pHue + 42.0) % 360.0 else rawT
        } else {
            (pHue + 44.0) % 360.0
        }
        val chroma = max(44.0, min(74.0, pHct.chroma * 1.18))

        if (dark) {
            colDeep = Hct.from((pHue - 10.0 + 360.0) % 360.0, chroma * 0.92, 30.0).toInt()
            colMid = Hct.from(pHue, chroma * 1.05, 56.0).toInt()
            colTert = Hct.from(tHue, max(48.0, chroma * 0.98), 64.0).toInt()
            colCore = Hct.from(pHue, 26.0, 92.0).toInt()
        } else {
            // Light mode keeps rich jewel chroma and a saturated tinted pastel core (zero milky white cutout!).
            colDeep = Hct.from((pHue - 8.0 + 360.0) % 360.0, chroma * 0.96, 34.0).toInt()
            colMid = Hct.from(pHue, chroma * 1.04, 48.0).toInt()
            colTert = Hct.from(tHue, max(46.0, chroma * 0.95), 52.0).toInt()
            colCore = Hct.from(pHue, 42.0, 84.0).toInt()
        }

        // Rebuild API 31–32 Canvas fallback shaders strictly on palette change (0 per-frame allocations)
        haloShader = gradient(colDeep, GAUSS)
        coreShader = gradient(colCore, GAUSS)
        lobeShaders[0] = gradient(colDeep, LOBE_FALLOFF)
        lobeShaders[1] = gradient(colMid, LOBE_FALLOFF)
        lobeShaders[2] = gradient(colTert, LOBE_FALLOFF)
        lobeShaders[3] = gradient(mixRgb(colMid, colTert, 0.55f), LOBE_FALLOFF)
    }

    private fun gradient(color: Int, stops: Array<FloatArray>): Shader {
        val colors = IntArray(stops.size) { withAlpha(color, stops[it][1]) }
        val positions = FloatArray(stops.size) { stops[it][0] }
        return RadialGradient(0f, 0f, 1f, colors, positions, Shader.TileMode.CLAMP)
    }

    private companion object {
        const val LOBES = 4
        const val STARS = 120
        const val TAU = (2 * PI).toFloat()
        const val HALF_SQRT2 = 0.70710677f
        const val SPRING = 94f
        val DAMP = 2f * sqrt(SPRING) * 0.74f
        const val EXP_LUT_SIZE = 1024
        const val EXP_LUT_MAX = 12f
        const val EXP_LUT_SCALE = (EXP_LUT_SIZE - 1) / EXP_LUT_MAX
        val NEG_EXP_LUT = FloatArray(EXP_LUT_SIZE) { i ->
            exp(-(i * EXP_LUT_MAX / (EXP_LUT_SIZE - 1)))
        }
        val SIZE = floatArrayOf(0.78f, 0.64f, 0.52f, 0.46f)
        val DIST = floatArrayOf(0.30f, 0.44f, 0.52f, 0.50f)
        val PHASE = floatArrayOf(0.4f, 2.3f, 4.4f, 3.3f)
        val GAUSS = arrayOf(
            floatArrayOf(0f, 1f), floatArrayOf(0.12f, 0.93f), floatArrayOf(0.25f, 0.76f), floatArrayOf(0.38f, 0.55f),
            floatArrayOf(0.5f, 0.36f), floatArrayOf(0.62f, 0.20f), floatArrayOf(0.75f, 0.10f), floatArrayOf(0.87f, 0.035f),
            floatArrayOf(1f, 0f)
        )
        val LOBE_FALLOFF = arrayOf(
            floatArrayOf(0f, 1f), floatArrayOf(0.20f, 0.94f), floatArrayOf(0.40f, 0.78f), floatArrayOf(0.55f, 0.56f),
            floatArrayOf(0.68f, 0.34f), floatArrayOf(0.80f, 0.15f), floatArrayOf(0.90f, 0.05f), floatArrayOf(1f, 0f)
        )

        fun fastNegExp(x: Float): Float {
            if (!(x < EXP_LUT_MAX)) return 0f
            if (x <= 0f) return 1f
            val pos = x * EXP_LUT_SCALE
            val idx = pos.toInt()
            if (idx >= EXP_LUT_SIZE - 1) return NEG_EXP_LUT[EXP_LUT_SIZE - 1]
            val frac = pos - idx
            val a = NEG_EXP_LUT[idx]
            return a + (NEG_EXP_LUT[idx + 1] - a) * frac
        }

        fun smoothstep(e0: Float, e1: Float, x: Float): Float {
            val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
            return t * t * (3f - 2f * t)
        }

        fun withAlpha(color: Int, a: Float) =
            (color and 0x00FFFFFF) or ((a * 255f).toInt().coerceIn(0, 255) shl 24)

        fun mixRgb(c1: Int, c2: Int, t: Float): Int {
            val f = t.coerceIn(0f, 1f)
            val r = (AndroidColor.red(c1) + (AndroidColor.red(c2) - AndroidColor.red(c1)) * f).toInt().coerceIn(0, 255)
            val g = (AndroidColor.green(c1) + (AndroidColor.green(c2) - AndroidColor.green(c1)) * f).toInt().coerceIn(0, 255)
            val b = (AndroidColor.blue(c1) + (AndroidColor.blue(c2) - AndroidColor.blue(c1)) * f).toInt().coerceIn(0, 255)
            return AndroidColor.rgb(r, g, b)
        }
    }
}

/** Process-scoped AGSL pool for [AGSL_VOICE_NEBULA_SILK] (Android 13+ / API 33+). */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal object VoiceNebulaShaders {
    @Volatile
    private var initialized = false

    val pool: RuntimeShaderPool by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        initialized = true
        RuntimeShaderPool(AGSL_VOICE_NEBULA_SILK, maxSize = 2)
    }

    fun clearIfInitialized() {
        if (initialized) pool.clear()
    }
}

/** Pre-compiles [AGSL_VOICE_NEBULA_SILK] off the main thread on Android 13+. */
internal fun prewarmVoiceNebulaShader() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        VoiceNebulaShaders.pool.prewarm(count = 1)
    }
}

/**
 * Premultiplied-alpha two-scale volumetric silk AGSL shader for [NebulaPainter] by **NG Designs**.
 *
 * Strictly `float` noise/fbm (zero mobile GPU half-precision banding), strictly `[0, 1]`-bounded
 * exponential tonemap in Dark mode (`0 <= rgb <= a` everywhere), and rich translucent Murano jewel
 * clarity in Light mode without flat white core clipping.
 */
@Language("AGSL")
private const val AGSL_VOICE_NEBULA_SILK = """
    uniform float2 uCenter;
    uniform float uR;
    uniform float uTime;
    uniform float uSpin;
    uniform float uEnergy;
    uniform float uOnset;
    uniform float uShown;
    uniform float uCommit;
    uniform float uDark;
    uniform float4 uLobe0;
    uniform float4 uLobe1;
    uniform float4 uLobe2;
    uniform float4 uLobe3;
    uniform float3 uBands;
    layout(color) uniform half4 uColDeep;
    layout(color) uniform half4 uColMid;
    layout(color) uniform half4 uColTert;
    layout(color) uniform half4 uColCore;

    float hash12(float2 p) {
        float3 p3 = fract(float3(p.x, p.y, p.x) * 0.1031);
        p3 += dot(p3, p3.yzx + 33.33);
        return fract((p3.x + p3.y) * p3.z);
    }

    float noise(float2 p) {
        float2 i = floor(p);
        float2 f = fract(p);
        f = f * f * (3.0 - 2.0 * f);
        return mix(
            mix(hash12(i), hash12(i + float2(1.0, 0.0)), f.x),
            mix(hash12(i + float2(0.0, 1.0)), hash12(i + float2(1.0, 1.0)), f.x),
            f.y
        );
    }

    float fbm(float2 p) {
        float v = 0.0;
        float a = 0.5;
        float2x2 rot = float2x2(0.80, 0.60, -0.60, 0.80);
        for (int i = 0; i < 3; i++) {
            v += a * noise(p);
            p = rot * p * 2.02;
            a *= 0.5;
        }
        return v;
    }

    float2 lobeFields(float2 q, float4 l, float stretch) {
        float2 d = q - l.xy;
        float rSafe = max(l.z, 0.08);
        float lLen = length(l.xy);
        float2 dir = lLen > 0.02 ? (l.xy / lLen) : float2(1.0, 0.0);
        float along = dot(d, dir);
        float2 perp = d - dir * along;
        float invStretch = 1.0 / (1.0 + stretch * min(lLen, 0.95));
        float2 sd = perp + dir * (along * invStretch);
        float d2 = dot(sd, sd) / (rSafe * rSafe);
        float veil = l.w * exp(-d2 * 0.88);
        float body = l.w * exp(-d2 * 1.72);
        return float2(veil, body);
    }

    half4 main(float2 fragCoord) {
        float r = max(uR, 1.0);
        float2 p = (fragCoord - uCenter) / r;
        float pr = length(p);
        if (pr > 2.55 || uShown <= 0.004) return half4(0.0);

        float flowT = uTime * 0.26 + uSpin * 0.34;
        float cs = cos(uSpin * 0.20);
        float ss = sin(uSpin * 0.20);
        float2 prRot = float2(p.x * cs - p.y * ss, p.x * ss + p.y * cs);
        float2 w = float2(
            fbm(prRot * 1.32 + float2(flowT, -flowT * 0.72)) - 0.5,
            fbm(prRot * 1.32 + float2(3.7 - flowT * 0.64, 1.9 + flowT * 0.82)) - 0.5
        );
        float warpAmt = (0.24 + uEnergy * 0.14 + uOnset * 0.09) * (1.0 - uCommit * 0.65);
        float2 q = p + w * warpAmt;

        float stretch = 0.28 * uEnergy + 0.18 * uOnset;
        float2 f0 = lobeFields(q, uLobe0, stretch);
        float2 f1 = lobeFields(q, uLobe1, stretch);
        float2 f2 = lobeFields(q, uLobe2, stretch);
        float2 f3 = lobeFields(q, uLobe3, stretch);

        float veilSum = f0.x + f1.x + f2.x + f3.x;
        float bodySum = f0.y + f1.y + f2.y + f3.y;

        float overlap = f0.y * f1.y + f1.y * f2.y + f2.y * f0.y + f3.y * (f0.y + f1.y + f2.y);
        float silk = fbm(q * 2.20 - w * 1.25 + float2(flowT * 0.42, -flowT * 0.32));
        float filament = pow(max(smoothstep(0.16, 0.86, silk), 1e-4), 1.45)
            * (0.30 + 0.70 * smoothstep(0.03, 0.46, overlap));

        float2 m = (uLobe0.xy + uLobe1.xy + uLobe2.xy) / 3.0;
        float dm = length(p - m);
        float coreTight = mix(0.66 + uEnergy * 0.18, 0.38, uCommit);
        float coreField = exp(-(dm * dm) / max(0.05, coreTight * coreTight * 0.48));

        float halo = exp(-(pr * pr) * 0.42) * (0.14 + uEnergy * 0.10) * (1.0 - uCommit * 0.50);

        float veilGas = 1.0 - exp(-veilSum * (0.52 + 0.24 * silk));
        float innerGas = 1.0 - exp(-bodySum * (0.95 + 0.36 * silk));
        float outerSheen = veilGas * (1.0 - innerGas * 0.72) * (0.45 + 0.55 * silk);

        float wSum = max(veilSum, 1e-4);
        float tertMix = clamp((f2.x * 0.88 + f3.x * 0.96) / wSum * 0.72 + outerSheen * 0.42 + uBands.z * 0.18, 0.0, 1.0);
        float midMix = clamp((f1.x * 0.76 + f0.x * 0.48) / wSum + filament * 0.34, 0.0, 1.0);

        float3 cDeep = float3(uColDeep.rgb);
        float3 cMid = float3(uColMid.rgb);
        float3 cTert = float3(uColTert.rgb);
        float3 cCore = float3(uColCore.rgb);

        float3 gasCol = mix(cDeep, cMid, midMix);
        gasCol = mix(gasCol, cTert, tertMix * 0.66);
        gasCol += cTert * filament * innerGas * (0.28 + uEnergy * 0.22 + uOnset * 0.16);

        float coreBoost = coreField * (0.36 + uEnergy * 0.44 + uOnset * 0.24 + uCommit * 0.90);
        float outerFade = 1.0 - smoothstep(1.25, 2.45, pr);

        if (uDark > 0.5) {
            float3 lum = cDeep * (halo * 0.95 + veilGas * 0.42)
                       + gasCol * (innerGas * (0.72 + uEnergy * 0.24) + filament * innerGas * 0.42)
                       + mix(cMid, cCore, 0.76) * coreBoost * 0.86;
            float3 mapped = clamp(1.0 - exp(-lum * 1.15), 0.0, 1.0);
            float a = clamp((halo * 0.52 + veilGas * 0.46 + innerGas * 0.68 + coreBoost * 0.46) * outerFade * uShown, 0.0, 0.90);
            half3 premul = clamp(half3(mapped * a), half3(0.0), half3(a));
            return half4(premul, half(a));
        } else {
            float3 jewel = mix(cDeep, cMid, smoothstep(0.15, 0.85, midMix));
            jewel = mix(jewel, cTert, tertMix * 0.60);
            float heartGlow = clamp(coreField * (0.28 + uEnergy * 0.28 + uOnset * 0.16 + uCommit * 0.48) + filament * innerGas * 0.22, 0.0, 0.52);
            float3 col = clamp(mix(jewel, cCore, heartGlow * 0.78), 0.0, 1.0);
            float a = clamp((halo * 0.22 + veilGas * 0.34 + innerGas * 0.74 + coreField * 0.20 * (0.4 + uCommit)) * outerFade * uShown, 0.0, 0.90);
            half3 premul = clamp(half3(col * a), half3(0.0), half3(a));
            return half4(premul, half(a));
        }
    }
"""

/** The hue of a theme color, for the nebula's tones. */
internal fun hueOf(color: Color): Float {
    val hsv = FloatArray(3)
    AndroidColor.colorToHSV(
        AndroidColor.argb(255, (color.red * 255).toInt(), (color.green * 255).toInt(), (color.blue * 255).toInt()),
        hsv
    )
    return hsv[0]
}
