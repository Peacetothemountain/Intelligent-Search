package com.pixel.intelligentsearch.feature.search.today

import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withSave
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pixel.intelligentsearch.core.performance.ADPFThermalManager
import com.pixel.intelligentsearch.core.theme.mcu.Hct
import com.pixel.intelligentsearch.core.ui.rememberAnimationsEnabled
import com.pixel.intelligentsearch.core.ui.rememberPowerSaveMode
import com.pixel.intelligentsearch.feature.settings.bouncyClickable
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/*
 * Shared MaterialDialEngine for Discover's Tactile Rotary Instruments by NG Designs.
 *
 * Provides the unified chamfered Material You bezel geometry, RenderThread-safe immutable pre-baked
 * bezel ring sprite cache (zero per-frame Bitmap or Shader allocations), tangential-vs-vertical
 * scroll-yield rotary gesture controller with LocalOverlayGestureLock coordination, thermal/power
 * animation policy, and WCAG 48dp touch-box pill buttons shared by DayArcDialCard and FocusDialCard.
 */

internal const val DIAL_TAU = (PI * 2.0).toFloat()
internal const val DIAL_ARC_START_RAD = (0.72 * PI).toFloat()
internal const val DIAL_ARC_SPAN_RAD = (1.56 * PI).toFloat()
internal const val DIAL_ARC_START_DEG = 129.6f
internal const val DIAL_ARC_SPAN_DEG = 280.8f

@Immutable
internal data class MaterialDialPalette(
    val isDark: Boolean,
    val rimHi: Int,
    val rimMid: Int,
    val rimLo: Int,
    val domeTop: Int,
    val domeMid: Int,
    val domeBot: Int,
    val primary: Int,
    val onPrimary: Int,
    val tertiary: Int,
    val inkMain: Int,
    val inkSub: Int,
    val trackMuted: Int,
    val sunGold: Int,
    val rainBlue: Int,
    val nowGreen: Int
)

internal fun materialDialPalette(scheme: ColorScheme): MaterialDialPalette {
    val isDark = scheme.surface.luminance() < 0.5f
    val primaryHct = Hct.fromInt(scheme.primary.toArgb())
    val hue = primaryHct.hue
    val chroma = primaryHct.chroma.coerceIn(16.0, 52.0)
    return MaterialDialPalette(
        isDark = isDark,
        rimHi = if (isDark) Hct.from(hue, chroma * 0.42, 42.0).toInt() else Hct.from(hue, chroma * 0.36, 98.0).toInt(),
        rimMid = if (isDark) Hct.from(hue, chroma * 0.38, 25.0).toInt() else Hct.from(hue, chroma * 0.35, 88.0).toInt(),
        rimLo = if (isDark) Hct.from(hue, chroma * 0.34, 15.0).toInt() else Hct.from(hue, chroma * 0.42, 76.0).toInt(),
        domeTop = if (isDark) Hct.from(hue, chroma * 0.36, 17.0).toInt() else Hct.from(hue, chroma * 0.20, 95.0).toInt(),
        domeMid = if (isDark) Hct.from(hue, chroma * 0.30, 12.0).toInt() else Hct.from(hue, chroma * 0.14, 98.0).toInt(),
        domeBot = if (isDark) Hct.from(hue, chroma * 0.24, 7.0).toInt() else Hct.from(hue, chroma * 0.20, 91.0).toInt(),
        primary = scheme.primary.toArgb(),
        onPrimary = scheme.onPrimary.toArgb(),
        tertiary = scheme.tertiary.toArgb(),
        inkMain = if (isDark) 0xFFEEF1F8.toInt() else 0xFF191C22.toInt(),
        inkSub = if (isDark) 0xFFB0B7C8.toInt() else 0xFF4B505E.toInt(),
        trackMuted = if (isDark) 0x1FFFFFFF else 0x1A1E2D50,
        sunGold = if (isDark) 0xFFFFCA6C.toInt() else 0xFFB25C00.toInt(),
        rainBlue = if (isDark) 0xFF7EB8FF.toInt() else 0xFF0E4F9E.toInt(),
        nowGreen = if (isDark) 0xFF7DD9A8.toInt() else 0xFF146C3E.toInt()
    )
}

@Immutable
internal data class DialPowerPolicy(
    val staticMode: Boolean,
    val lowPower: Boolean
)

@Composable
internal fun rememberDialPowerPolicy(): DialPowerPolicy {
    val animationsEnabled by rememberAnimationsEnabled()
    val powerSave by rememberPowerSaveMode()
    val rawThermal by ADPFThermalManager.sharedRawThermalThrottleLevel.collectAsStateWithLifecycle()
    val staticMode = !animationsEnabled || rawThermal >= ADPFThermalManager.ThermalThrottleLevel.SEVERE
    val lowPower = powerSave || rawThermal >= ADPFThermalManager.ThermalThrottleLevel.MODERATE
    return DialPowerPolicy(staticMode = staticMode, lowPower = lowPower)
}

/**
 * RenderThread-safe immutable pre-baked chamfered Material You bezel + recessed dome sprite cache.
 * Baked at a fixed 512x512 resolution per [MaterialDialPalette] (zero multi-megabyte Bitmap churn
 * while pinch-resizing in Edit Mode) and scaled cleanly via hardware bilinear filtering; never
 * recycles a Bitmap previously drawn to a hardware Canvas.
 */
internal class MaterialDialBezelCache {
    private var cachedPalette: MaterialDialPalette? = null
    private var bakedBitmap: Bitmap? = null
    private val dstRect = RectF()
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val specPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private var specShader: LinearGradient? = null
    private var specShaderPalette: MaterialDialPalette? = null
    private var specRadius = 0f

    fun drawBezelAndDome(
        canvas: AndroidCanvas,
        width: Float,
        height: Float,
        palette: MaterialDialPalette,
        bezelAngleRad: Float,
        turnEnergy: Float
    ): Float {
        val side = min(width, height).coerceAtLeast(32f)
        val cx = width * 0.5f
        val cy = height * 0.5f
        val outerR = side * 0.468f
        val domeR = outerR * 0.875f

        if (bakedBitmap == null || cachedPalette != palette) {
            cachedPalette = palette
            bakedBitmap = bakeBezelBitmap(BEZEL_SPRITE_SIDE, palette)
        }

        val targetSpecRadius = outerR - side * 0.004f
        if (specShader == null || specShaderPalette != palette || abs(specRadius - targetSpecRadius) > 1f) {
            specShaderPalette = palette
            specRadius = targetSpecRadius
            specShader = LinearGradient(
                -outerR, -outerR, outerR, outerR,
                intArrayOf(
                    if (palette.isDark) 0x38FFFFFF else 0xC0FFFFFF.toInt(),
                    0x00FFFFFF,
                    0x00FFFFFF,
                    if (palette.isDark) 0x1AFFFFFF else 0x59FFFFFF
                ),
                floatArrayOf(0f, 0.34f, 0.68f, 1f),
                Shader.TileMode.CLAMP
            )
        }

        bakedBitmap?.let { bmp ->
            val half = side * 0.5f
            dstRect.set(cx - half, cy - half, cx + half, cy + half)
            canvas.drawBitmap(bmp, null, dstRect, bitmapPaint)
        }

        // Dynamic machined specular rim glint rotating smoothly with the bezel (0 per-frame allocations!)
        specPaint.shader = specShader
        specPaint.strokeWidth = side * (0.005f + turnEnergy.coerceIn(0f, 1f) * 0.003f)
        canvas.withSave {
            translate(cx, cy)
            rotate(Math.toDegrees((bezelAngleRad * 0.35f).toDouble()).toFloat())
            drawCircle(0f, 0f, specRadius, specPaint)
        }

        return domeR
    }

    private fun bakeBezelBitmap(side: Int, palette: MaterialDialPalette): Bitmap {
        val bmp = createBitmap(side, side, Bitmap.Config.ARGB_8888)
        val c = AndroidCanvas(bmp)
        val cx = side * 0.5f
        val cy = side * 0.5f
        val outerR = side * 0.468f
        val domeR = outerR * 0.875f
        val p = Paint(Paint.ANTI_ALIAS_FLAG)

        // 1. Soft grounded shadow under the chamfered bezel
        p.shader = RadialGradient(
            cx, cy + outerR * 0.045f, outerR * 1.07f,
            intArrayOf(
                if (palette.isDark) 0x66000000 else 0x2414223C,
                0x00000000
            ),
            floatArrayOf(0.84f, 1f),
            Shader.TileMode.CLAMP
        )
        c.drawCircle(cx, cy + outerR * 0.045f, outerR * 1.07f, p)

        // 2. Machined Material You outer chamfered ring
        p.shader = LinearGradient(
            cx - outerR, cy - outerR, cx + outerR, cy + outerR,
            intArrayOf(palette.rimHi, palette.rimMid, palette.rimLo),
            floatArrayOf(0f, 0.46f, 1f),
            Shader.TileMode.CLAMP
        )
        c.drawCircle(cx, cy, outerR, p)

        // 3. Recessed dome fill
        p.shader = LinearGradient(
            cx, cy - domeR, cx, cy + domeR,
            intArrayOf(palette.domeTop, palette.domeMid, palette.domeBot),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        c.drawCircle(cx, cy, domeR, p)

        // 4. Inner chamfer lip shadow
        p.shader = null
        p.style = Paint.Style.STROKE
        p.strokeWidth = (side * 0.0045f).coerceAtLeast(1.5f)
        p.color = if (palette.isDark) 0x7A000000 else 0x1C142341
        c.drawCircle(cx, cy, domeR, p)

        return bmp
    }

    private companion object {
        const val BEZEL_SPRITE_SIDE = 512
    }
}

/** Wraps an angular delta cleanly into [-PI, +PI]. */
internal fun wrapAngleDelta(delta: Float): Float {
    var d = delta
    while (d > PI.toFloat()) d -= DIAL_TAU
    while (d < -PI.toFloat()) d += DIAL_TAU
    return d
}

/** Converts a normalized dial fraction [0..1] into the bezel arc angle in radians. */
internal fun dialFractionToAngleRad(fraction: Float): Float =
    DIAL_ARC_START_RAD + fraction.coerceIn(0f, 1f) * DIAL_ARC_SPAN_RAD

/**
 * Shared tangential-vs-vertical scroll-yield rotary gesture for circular Material dials.
 *
 * Uses [rememberUpdatedState] on all callbacks and [canDrag] so closures never go stale inside
 * [pointerInput], acquires [LocalOverlayGestureLock] immediately on ACTION_DOWN so the `-1`
 * Discover overlay never steals leftward bezel turns, runs drag detection on [PointerEventPass.Main]
 * honoring already-consumed events, yields vertical page scrolls cleanly back to Discover's
 * ScrollState (releasing the overlay lock early), and routes clean center vs outer-ring taps.
 */
@Composable
internal fun Modifier.materialDialRotaryGesture(
    enabled: Boolean,
    overlayLock: OverlayGestureLock?,
    canDrag: Boolean = true,
    requireOuterRingForDrag: Boolean = false,
    onTurnStart: () -> Unit,
    onTurnDelta: (deltaRad: Float) -> Unit,
    onTurnEnd: () -> Unit,
    onCenterTap: () -> Unit,
    onOuterTap: (() -> Unit)? = null
): Modifier {
    if (!enabled) return this
    val latestCanDrag by rememberUpdatedState(canDrag)
    val latestOnTurnStart by rememberUpdatedState(onTurnStart)
    val latestOnTurnDelta by rememberUpdatedState(onTurnDelta)
    val latestOnTurnEnd by rememberUpdatedState(onTurnEnd)
    val latestOnCenterTap by rememberUpdatedState(onCenterTap)
    val latestOnOuterTap by rememberUpdatedState(onOuterTap)
    return this.pointerInput(overlayLock, requireOuterRingForDrag) {
        val touchSlop = viewConfiguration.touchSlop
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val cx = size.width * 0.5f
            val cy = size.height * 0.5f
            val radius = min(size.width, size.height) * 0.5f
            if (radius <= 1f) return@awaitEachGesture

            val dx0 = down.position.x - cx
            val dy0 = down.position.y - cy
            val dist0 = hypot(dx0, dy0)
            if (dist0 > radius * 1.08f) return@awaitEachGesture

            val allowDrag = latestCanDrag && (!requireOuterRingForDrag || dist0 >= radius * 0.48f)
            var prevAng = atan2(dy0, dx0)
            var exceededSlop = false
            var claimedTurn = false
            var cancelled = false
            var lockedOverlay = false
            if (allowDrag) {
                // Acquire immediately on ACTION_DOWN (matching WeatherDialCard) so -1 Discover overlay's
                // onInterceptTouchEvent does not hijack leftward bezel turns before Main sees ACTION_MOVE.
                overlayLock?.acquireScrubber()
                lockedOverlay = true
            }

            try {
                while (true) {
                    val ev = awaitPointerEvent(PointerEventPass.Main)
                    val change = ev.changes.firstOrNull { it.id == down.id }
                    if (change == null) {
                        cancelled = true
                        break
                    }
                    if (!change.pressed) {
                        if (!exceededSlop && !cancelled && !change.isConsumed) {
                            if (dist0 <= radius * 0.58f) {
                                change.consume()
                                latestOnCenterTap()
                            } else {
                                val outer = latestOnOuterTap
                                if (outer != null) {
                                    change.consume()
                                    outer()
                                }
                            }
                        }
                        break
                    }
                    if (change.isConsumed && !claimedTurn) {
                        cancelled = true
                        break
                    }
                    val dx = change.position.x - down.position.x
                    val dy = change.position.y - down.position.y
                    val movedDist = hypot(dx, dy)
                    if (!exceededSlop && movedDist >= touchSlop) {
                        exceededSlop = true
                        if (!allowDrag) break
                        // Yield cleanly to vertical Discover scrolling & PullToRefresh (matching WeatherDialCard).
                        val verticalInDeadCenter = dist0 < radius * 0.30f && abs(dy) > abs(dx)
                        val len = max(1f, dist0)
                        val tx = -dy0 / len
                        val ty = dx0 / len
                        val tangentialMag = abs(dx * tx + dy * ty)
                        val mostlyVerticalSideScroll = abs(dy0) < radius * 0.42f &&
                            abs(dy) > abs(dx) * 1.65f &&
                            abs(dx0) > radius * 0.55f
                        if (verticalInDeadCenter || mostlyVerticalSideScroll ||
                            (tangentialMag < movedDist * 0.36f && abs(dy) > abs(dx) * 1.4f)
                        ) {
                            if (lockedOverlay) {
                                overlayLock?.releaseScrubber()
                                lockedOverlay = false
                            }
                            break
                        }
                        claimedTurn = true
                        latestOnTurnStart()
                    }
                    if (claimedTurn) {
                        val ang = atan2(change.position.y - cy, change.position.x - cx)
                        val delta = wrapAngleDelta(ang - prevAng)
                        prevAng = ang
                        if (abs(delta) > 0.0005f) {
                            latestOnTurnDelta(delta)
                        }
                        change.consume()
                    }
                }
            } finally {
                if (claimedTurn) latestOnTurnEnd()
                if (lockedOverlay) overlayLock?.releaseScrubber()
            }
        }
    }
}

/**
 * Compact 32dp painted Material 3 Expressive pill wrapped in a full 48dp WCAG touch target box,
 * with full-contrast labels in both On and Off states and TalkBack stateDescription for toggles.
 */
@Composable
internal fun DialPillButton(
    label: String,
    icon: ImageVector? = null,
    emphasized: Boolean = false,
    toggledOn: Boolean? = null,
    enabled: Boolean = true,
    contentDesc: String = label,
    onClick: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val containerColor = when {
        !enabled -> scheme.surfaceContainerHigh.copy(alpha = 0.42f)
        emphasized -> scheme.primaryContainer
        toggledOn == true -> scheme.secondaryContainer
        toggledOn == false -> scheme.surfaceContainerHigh.copy(alpha = 0.72f)
        else -> scheme.surfaceContainerHighest
    }
    val contentColor = when {
        !enabled -> scheme.onSurfaceVariant.copy(alpha = 0.45f)
        emphasized -> scheme.onPrimaryContainer
        toggledOn == true -> scheme.onSecondaryContainer
        else -> scheme.onSurfaceVariant
    }
    val pillShape = RoundedCornerShape(16.dp)
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .then(
                if (enabled) {
                    Modifier.bouncyClickable(shape = pillShape, role = Role.Button, onClick = onClick)
                } else {
                    Modifier.semantics(mergeDescendants = true) {
                        role = Role.Button
                        disabled()
                    }
                }
            )
            .semantics {
                contentDescription = contentDesc
                if (toggledOn != null) {
                    stateDescription = if (toggledOn) "On" else "Off"
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 32.dp)
                .clip(pillShape)
                .background(containerColor)
                .then(
                    if (toggledOn == false) {
                        Modifier.border(1.dp, scheme.outlineVariant.copy(alpha = 0.55f), pillShape)
                    } else {
                        Modifier
                    }
                )
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(15.dp)
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clearAndSetSemantics {}
            )
        }
    }
}

/** Applies alpha cleanly to an ARGB color integer. */
internal fun Int.withAlphaFloat(alpha: Float): Int {
    val a = (alpha.coerceIn(0f, 1f) * 255f).toInt()
    return (this and 0x00FFFFFF) or (a shl 24)
}

/** Helper to draw a point on a circle at [angleRad] and [radius]. */
internal fun dialPointX(cx: Float, radius: Float, angleRad: Float): Float = cx + cos(angleRad) * radius
internal fun dialPointY(cy: Float, radius: Float, angleRad: Float): Float = cy + sin(angleRad) * radius
