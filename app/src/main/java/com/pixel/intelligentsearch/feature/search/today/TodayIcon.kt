package com.pixel.intelligentsearch.feature.search.today

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.IntSize
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin

/** The sun's arc in the Today icon's 24-unit box: its center on the horizon, and its radius. */
private const val ARC_CENTER_X = 12f
private const val HORIZON_Y = 17.6f
private const val ARC_RADIUS = 8.4f

/** Whether [hour] (0 to 24, local time) is day on the icon: the sun's half of the day, 6 AM to 6 PM. */
internal fun isDayHour(hour: Float): Boolean = hour in 6f..18f

/**
 * How far along its arc the sun (by day) or the moon (by night) is at [hour]: 0 at the arc's start on the left, 1 at
 * its end on the right. The sun crosses from 6 AM to 6 PM and the moon from 6 PM to 6 AM, a little inside the ends so
 * neither sits off the horizon's tip.
 */
internal fun dayArcFraction(hour: Float): Float {
    val h = ((hour % 24f) + 24f) % 24f
    val f = if (isDayHour(h)) (h - 6f) / 12f else ((h + 6f) % 24f) / 12f
    return f.coerceIn(0.001f, 0.999f)
}

/** The point at [fraction] along the arc, in the icon's 24-unit box. */
internal fun dayArcPoint(fraction: Float): Offset {
    val angle = PI * (1 - fraction)
    return Offset(ARC_CENTER_X + ARC_RADIUS * cos(angle).toFloat(), HORIZON_Y - ARC_RADIUS * sin(angle).toFloat())
}

/** The hour of day now, as a fraction (14.5 at 2:30 PM). */
internal fun hourOfDay(epochMs: Long, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): Float {
    val t = java.time.Instant.ofEpochMilli(epochMs).atZone(zone).toLocalTime()
    return t.hour + t.minute / 60f
}

/**
 * Today's icon: the sun on its arc across the sky, placed by the time of day ([hour]), the arc solid behind it and
 * dotted ahead of it, so it shows how much of the day has gone; at night a crescent moon with a small sparkle. The sun
 * keeps a little clear sky around it so the arc never runs into it. When [rise] is on it glides up its arc from
 * the start of the day (or night) to now as it first appears, in about half a second.
 */
@Composable
internal fun TodayIcon(
    hour: Float,
    color: Color,
    modifier: Modifier = Modifier,
    rise: Boolean = false,
    /** The sun's (or moon's) own color; the arc's [color] by default. */
    sunColor: Color = color,
    /** Whether the sun's glow swells and settles, every three seconds. */
    pulse: Boolean = false
) {
    val target = dayArcFraction(hour)
    val shown = remember { Animatable(if (rise) 0f else target) }
    LaunchedEffect(target, rise) {
        if (rise && shown.value == 0f) {
            shown.animateTo(target, tween(RISE_MS, easing = EmphasizedDecelerate))
        } else {
            shown.snapTo(target)
        }
    }
    val day = isDayHour(hour)
    val wantsPulse = pulse && day
    var onScreen by remember { mutableStateOf(false) }
    val containerSize = LocalWindowInfo.current.containerSize
    // Only the sun has a glow: by night or while scrolled off-screen nothing moves, so no frames are requested.
    val glow = if (wantsPulse && onScreen) rememberLoop(1_500, reverse = true) else null
    val cutoutLayer = rememberGraphicsLayer()
    // The arc and its clear-sky cutout live in a cached offscreen layer recorded only when size/colors/fraction change,
    // while the pulsing sun glow draws outside the cutout layer so pulsing never re-composites the offscreen FBO.
    Spacer(
        modifier
            .then(
                if (wantsPulse) {
                    Modifier.onGloballyPositioned {
                        val visible = it.isInViewport(containerSize)
                        if (onScreen != visible) onScreen = visible
                    }
                } else Modifier
            )
            .drawWithCache {
                if (size.width <= 0f || size.height <= 0f) return@drawWithCache onDrawBehind {}
                val unit = size.minDimension / 24f
                val inset = Offset((size.width - unit * 24f) / 2f, (size.height - unit * 24f) / 2f)
                val layerSize = IntSize(ceil(size.width).toInt().coerceAtLeast(1), ceil(size.height).toInt().coerceAtLeast(1))
                val horizonStroke = HORIZON_STROKE * unit
                val arcStroke = Stroke(width = ARC_STROKE * unit, cap = StrokeCap.Round)
                val topLeft = Offset(inset.x + (ARC_CENTER_X - ARC_RADIUS) * unit, inset.y + (HORIZON_Y - ARC_RADIUS) * unit)
                val arcSize = Size(ARC_RADIUS * 2 * unit, ARC_RADIUS * 2 * unit)
                val dotRadius = ARC_STROKE / 2f * unit
                val dotColor = color.copy(alpha = color.alpha * 0.75f)
                val glowColor = sunColor.copy(alpha = sunColor.alpha * 0.2f)
                cutoutLayer.compositingStrategy = CompositingStrategy.Offscreen
                var recordedFraction = Float.NaN
                onDrawBehind {
                    val fraction = shown.value
                    if (fraction != recordedFraction) {
                        recordedFraction = fraction
                        cutoutLayer.record(layerSize) {
                            drawDayArcBase(
                                fraction = fraction,
                                day = day,
                                color = color,
                                sunColor = sunColor,
                                unit = unit,
                                inset = inset,
                                horizonStroke = horizonStroke,
                                topLeft = topLeft,
                                arcSize = arcSize,
                                arcStroke = arcStroke,
                                dotRadius = dotRadius,
                                dotColor = dotColor
                            )
                        }
                    }
                    drawLayer(cutoutLayer)
                    if (day) {
                        val c = dayArcPoint(fraction)
                        val center = Offset(inset.x + c.x * unit, inset.y + c.y * unit)
                        val glowScale = if (glow != null) 0.82f + 0.30f * glow() else 1f
                        drawCircle(glowColor, radius = 3.4f * unit * glowScale, center = center)
                        drawCircle(sunColor, radius = 2.2f * unit, center = center)
                    }
                }
            }
    )
}

private const val RISE_MS = 560

private fun DrawScope.drawDayArcBase(
    fraction: Float,
    day: Boolean,
    color: Color,
    sunColor: Color,
    unit: Float,
    inset: Offset,
    horizonStroke: Float,
    topLeft: Offset,
    arcSize: Size,
    arcStroke: Stroke,
    dotRadius: Float,
    dotColor: Color
) {
    fun p(x: Float, y: Float) = Offset(inset.x + x * unit, inset.y + y * unit)
    // The horizon.
    drawLine(color, p(2.4f, HORIZON_Y), p(21.6f, HORIZON_Y), strokeWidth = horizonStroke, cap = StrokeCap.Round)
    // The arc already travelled, solid.
    drawArc(
        color,
        startAngle = 180f,
        sweepAngle = 180f * fraction,
        useCenter = false,
        topLeft = topLeft,
        size = arcSize,
        style = arcStroke
    )
    // The arc still ahead, as dots every 2.6 units.
    val ahead = (PI * ARC_RADIUS * (1 - fraction)).toFloat()
    val dots = (ahead / DOT_SPACING).toInt()
    for (i in 1..dots) {
        val f = fraction + (1 - fraction) * (i * DOT_SPACING / ahead)
        val d = dayArcPoint(f.coerceAtMost(1f))
        drawCircle(dotColor, radius = dotRadius, center = p(d.x, d.y))
    }
    val c = dayArcPoint(fraction)
    val center = p(c.x, c.y)
    // A little clear sky around the sun or moon, so the arc stops short of it: cut out of what is drawn so far, so
    // it works on any background (the search bar's plate is a gradient).
    drawCircle(Color.Black, radius = 3.4f * unit, center = center, blendMode = BlendMode.Clear)
    if (!day) {
        drawGlyph(MOON_PATH, c.x, c.y, sunColor, unit, inset)
        val sx = if (c.x < 12f) c.x + 5.2f else c.x - 5.4f
        drawGlyph(SPARKLE_PATH, sx, c.y - 1.6f, color, unit, inset)
    }
}

private const val DOT_SPACING = 2.6f

/** Line weights in the 24-unit box: the search bar's Settings bars are a 1.3 stroke, and these match them. */
private const val HORIZON_STROKE = 1.4f
private const val ARC_STROKE = 1.35f

/** A crescent moon centered near (0, 0): a disc with a bite out of its upper right, parsed once. */
private val MOON_PATH: Path by lazy {
    PathParser().parsePathString("M0.9 -2.75A2.9 2.9 0 1 0 2.75 1.05A2.25 2.25 0 0 1 0.9 -2.75Z").toPath()
}

/** A small four-pointed sparkle centered on (0, 0), parsed once. */
private val SPARKLE_PATH: Path by lazy {
    PathParser().parsePathString(
        "M0 -1.3Q0.2 -0.2 1.3 0Q0.2 0.2 0 1.3Q-0.2 0.2 -1.3 0Q-0.2 -0.2 0 -1.3Z"
    ).toPath()
}

private fun DrawScope.drawGlyph(path: Path, x: Float, y: Float, color: Color, unit: Float, inset: Offset) {
    translate(left = inset.x + x * unit, top = inset.y + y * unit) {
        scale(unit, unit, pivot = Offset.Zero) { drawPath(path, color) }
    }
}

/**
 * The moon as it shows tonight, [age] through its cycle ([MoonPhase.age]): the lit part in [color] over a faint whole
 * disc, lit on the right while it waxes and on the left as it wanes, as it looks from the northern hemisphere; from the
 * [southern] one it is the other way round.
 */
@Composable
internal fun MoonPhaseIcon(age: Double, southern: Boolean, color: Color, modifier: Modifier = Modifier) {
    Spacer(
        modifier.drawWithCache {
            val radius = size.minDimension / 2f * 0.84f
            val center = Offset(size.width / 2f, size.height / 2f)
            val lit = moonLitPath(center, radius, age)
            val dimColor = color.copy(alpha = 0.3f)
            val flip = if (southern) -1f else 1f
            onDrawBehind {
                drawCircle(dimColor, radius, center)
                scale(flip, 1f, pivot = center) { drawPath(lit, color) }
            }
        }
    )
}

/** The lit part of a moon of [radius] at [center], [age] through its cycle. */
private fun moonLitPath(center: Offset, radius: Float, age: Double): Path {
    val waxing = age < 0.5
    // 1 at new moon, 0 at the quarters, -1 at full: how far the terminator bows from the middle, and which way.
    val bow = cos(2 * PI * age).toFloat()
    val halfWidth = radius * abs(bow)
    return Path().apply {
        moveTo(center.x, center.y - radius)
        // The lit edge of the disc, top to bottom on the lit side.
        arcTo(Rect(center, radius), -90f, if (waxing) 180f else -180f, false)
        // Back up the terminator: bowing toward the lit side for a crescent, away from it once past a quarter.
        val bowsRight = waxing == (bow > 0)
        arcTo(
            Rect(center.x - halfWidth, center.y - radius, center.x + halfWidth, center.y + radius),
            90f, if (bowsRight) -180f else 180f, false
        )
        close()
    }
}
