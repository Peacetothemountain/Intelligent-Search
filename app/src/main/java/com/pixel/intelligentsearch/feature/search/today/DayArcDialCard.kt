package com.pixel.intelligentsearch.feature.search.today

import android.Manifest
import android.content.Intent
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.pixel.intelligentsearch.core.answers.WeatherCodes
import com.pixel.intelligentsearch.core.answers.WeatherReport
import com.pixel.intelligentsearch.core.data.CalendarEvent
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.rememberSetting
import com.pixel.intelligentsearch.core.haptics.PixelHapticEngine
import com.pixel.intelligentsearch.core.search.CalendarSearchMatcher
import com.pixel.intelligentsearch.core.security.NetworkPolicy
import com.pixel.intelligentsearch.core.security.SafeWebLaunch
import com.pixel.intelligentsearch.core.system.launchSafeIntent
import com.pixel.intelligentsearch.core.system.openSettingsPageToGrant
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import com.pixel.intelligentsearch.core.util.findActivity
import com.pixel.intelligentsearch.di.appEntryPoint
import com.pixel.intelligentsearch.feature.search.calendarEventIntent
import com.pixel.intelligentsearch.feature.search.today.cards.shape.CardType
import com.pixel.intelligentsearch.feature.settings.declinedForGood
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/*
 * Material 3 Expressive 24-Hour Day Arc / Schedule Dial for Discover by NG Designs.
 *
 * Shares MaterialDialEngine's chamfered bezel, zero-alloc Canvas rendering, viewport-gated
 * Channel.CONFLATED zero-wakeup idle loop, and tangential-vs-vertical scroll yield. Maps today's
 * timed calendar blocks across local wall-clock hours (DST-safe) with travel-buffer arcs, subtle
 * weather-condition pips (from WeatherReport), sunrise/sunset ticks, free-time gap detection,
 * reactive Tor-safe Join Call & Directions chips via SafeWebLaunch, and an opt-in Android 16-18
 * Live Updates Leave-By countdown tracker pill.
 */

@Immutable
internal data class DayArcBlock(
    val event: CalendarEvent,
    val startHour: Float,
    val endHour: Float,
    val travelBufferHours: Float,
    val isWetWeather: Boolean,
    val weatherTemp: Int?,
    val weatherLabel: String?,
    val hasPhysicalLocation: Boolean
)

@Immutable
internal data class DayArcSnapshot(
    val blocks: List<DayArcBlock>,
    val sunriseHour: Float,
    val sunsetHour: Float,
    val nowHour: Float
)

private class DayArcHourWeather(val wet: Boolean, val temp: Int, val label: String)

private sealed interface DayArcSlot {
    data class EventSlot(val block: DayArcBlock, val inBuffer: Boolean) : DayArcSlot
    data class FreeSlot(val fromHour: Float, val toHour: Float, val nextBlock: DayArcBlock?) : DayArcSlot
}

internal fun buildDayArcSnapshot(
    events: List<CalendarEvent>,
    weather: WeatherReport?,
    sunsetMs: Long?,
    nowMs: Long
): DayArcSnapshot {
    val zone = ZoneId.systemDefault()
    val nowZoned = Instant.ofEpochMilli(nowMs).atZone(zone)
    val today: LocalDate = nowZoned.toLocalDate()
    val dayStartMs = today.atStartOfDay(zone).toInstant().toEpochMilli()
    val dayEndMs = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    val nowHour = (nowZoned.hour + nowZoned.minute / 60f).coerceIn(0f, 24f)

    val sunriseHour = weather?.sunrise?.atZone(zone)?.let { it.hour + it.minute / 60f } ?: 6.5f
    val sunsetHour = weather?.sunset?.atZone(zone)?.let { it.hour + it.minute / 60f }
        ?: sunsetMs?.let { Instant.ofEpochMilli(it).atZone(zone).let { z -> z.hour + z.minute / 60f } }
        ?: 18.4f

    val weatherByHour = HashMap<Int, DayArcHourWeather>(24)
    weather?.let { report ->
        val src = if (report.dayHours.size >= 4) report.dayHours else report.hours
        for (h in src) {
            val zt = h.time.withZoneSameInstant(zone)
            if (zt.toLocalDate() == today) {
                val fallsNow = WeatherCodes.kind(h.code) in WET_WEATHER_KINDS
                val likelyRain = !fallsNow && (h.precipitation ?: 0) >= 40
                weatherByHour[zt.hour] = DayArcHourWeather(
                    wet = fallsNow || likelyRain,
                    temp = h.temperature.roundToInt(),
                    label = if (likelyRain) "Rain" else WeatherCodes.describe(h.code)
                )
            }
        }
    }

    val blocks = events.asSequence()
        .filter { !it.allDay }
        .mapNotNull { ev ->
            val begin = CalendarSearchMatcher.effectiveBeginMillis(ev, zone)
            val end = CalendarSearchMatcher.effectiveEndMillis(ev, zone).coerceAtLeast(begin + 15 * 60_000L)
            if (end <= dayStartMs || begin >= dayEndMs) return@mapNotNull null
            // Decode local wall-clock hours via ZonedDateTime so spring-forward/fall-back DST days align accurately.
            val sH = if (begin <= dayStartMs) {
                0f
            } else {
                val sz = Instant.ofEpochMilli(begin).atZone(zone)
                (sz.hour + sz.minute / 60f).coerceIn(0f, 23.75f)
            }
            val eH = if (end >= dayEndMs) {
                24f
            } else {
                val ez = Instant.ofEpochMilli(end).atZone(zone)
                (ez.hour + ez.minute / 60f).coerceIn(sH + 0.25f, 24f)
            }
            val physicalLoc = CalendarSearchMatcher.hasPhysicalLocation(ev.location)
            val midHourInt = ((sH + eH) * 0.5f).toInt().coerceIn(0, 23)
            val wInfo = weatherByHour[midHourInt]
            DayArcBlock(
                event = ev,
                startHour = sH,
                endHour = eH,
                travelBufferHours = if (physicalLoc) 0.42f else 0f,
                isWetWeather = wInfo?.wet == true,
                weatherTemp = wInfo?.temp,
                weatherLabel = wInfo?.label,
                hasPhysicalLocation = physicalLoc
            )
        }
        .sortedBy { it.startHour }
        .take(32)
        .toList()

    return DayArcSnapshot(blocks = blocks, sunriseHour = sunriseHour, sunsetHour = sunsetHour, nowHour = nowHour)
}

private val WET_WEATHER_KINDS = setOf(
    WeatherCodes.Kind.DRIZZLE, WeatherCodes.Kind.RAIN, WeatherCodes.Kind.FREEZING_RAIN,
    WeatherCodes.Kind.SNOW, WeatherCodes.Kind.SHOWERS, WeatherCodes.Kind.THUNDERSTORM
)

/**
 * Zero-allocation primitive slot lookup: returns `idx * 2` when inside block `idx`,
 * `idx * 2 + 1` when inside block `idx`'s travel buffer, or `-1` when inside an open window. A block's end belongs to
 * what follows it, and of blocks that overlap the one that started last wins, so a meeting inside a longer one shows.
 */
private fun resolveDayArcBlockEncoded(snapshot: DayArcSnapshot, hour: Float): Int {
    val blocks = snapshot.blocks
    // Sorted by start, so the last one that holds the hour started last.
    for (i in blocks.indices.reversed()) {
        val b = blocks[i]
        if (hour >= b.startHour && (hour < b.endHour || hour >= 24f && b.endHour >= 24f)) return i * 2
    }
    for (i in blocks.indices) {
        val b = blocks[i]
        if (b.travelBufferHours > 0f && hour >= (b.startHour - b.travelBufferHours).coerceAtLeast(0f) && hour < b.startHour) {
            return i * 2 + 1
        }
    }
    return -1
}

private fun resolveDayArcSlot(snapshot: DayArcSnapshot, hour: Float): DayArcSlot {
    val encoded = resolveDayArcBlockEncoded(snapshot, hour)
    if (encoded >= 0) {
        return DayArcSlot.EventSlot(snapshot.blocks[encoded ushr 1], inBuffer = (encoded and 1) == 1)
    }
    var prevEnd = 0f
    var nextBlock: DayArcBlock? = null
    for (b in snapshot.blocks) {
        if (b.endHour <= hour) prevEnd = max(prevEnd, b.endHour)
        if (b.startHour > hour && nextBlock == null) nextBlock = b
    }
    val toH = nextBlock?.startHour ?: 24f
    return DayArcSlot.FreeSlot(fromHour = max(prevEnd, hour), toHour = toH, nextBlock = nextBlock)
}

private fun formatMinuteLabel(totalMinClamped: Int, is24Hour: Boolean): String {
    val hh = (totalMinClamped / 60) % 24
    val mm = totalMinClamped % 60
    return if (is24Hour) {
        String.format(java.util.Locale.US, "%02d:%02d", hh, mm)
    } else {
        val ampm = if (hh < 12) "AM" else "PM"
        val h12 = if (hh % 12 == 0) 12 else hh % 12
        String.format(java.util.Locale.US, "%d:%02d %s", h12, mm, ampm)
    }
}

private fun formatHourLabel(hourFloat: Float, is24Hour: Boolean): String {
    val totalMin = (hourFloat.coerceIn(0f, 24f) * 60f).roundToInt().coerceIn(0, 24 * 60)
    return formatMinuteLabel(totalMin, is24Hour)
}

private class DayArcController(initialHour: Float) {
    var targetHour = initialHour.coerceIn(0f, 24f)
    var displayHour = targetHour
    var velHour = 0f
    var bezelAngle = 0f
    var turnEnergy = 0f
    var dragging = false
    var trackingNow = true
    var lastDetentHalfHour = (targetHour * 2f).roundToInt()
    private var lastReadoutKey = Int.MIN_VALUE
    val readoutVersion = mutableIntStateOf(0)
    private val wakeSignal = Channel<Unit>(Channel.CONFLATED)

    val needsLoop: Boolean
        get() = dragging || abs(targetHour - displayHour) > 0.004f || abs(velHour) > 0.015f || turnEnergy > 0.015f

    fun wake() { wakeSignal.trySend(Unit) }
    suspend fun awaitWake() { wakeSignal.receive() }

    fun snapStatic(snapshot: DayArcSnapshot) {
        displayHour = targetHour
        velHour = 0f
        turnEnergy = 0f
        syncReadoutSlot(snapshot, forceSettle = true)
    }

    fun step(dtSec: Float, staticMode: Boolean, snapshot: DayArcSnapshot): Boolean {
        val dt = dtSec.coerceIn(0.001f, 0.05f)
        if (staticMode) {
            snapStatic(snapshot)
            return false
        }
        val force = (targetHour - displayHour) * 195f - velHour * 24f
        velHour += force * dt
        displayHour = (displayHour + velHour * dt).coerceIn(0f, 24f)
        turnEnergy *= kotlin.math.exp(-dt * 5.2f)
        val running = needsLoop
        // Rest exactly on the target: a hair short of a meeting's start would still read as the one before it.
        if (!running) displayHour = targetHour
        syncReadoutSlot(snapshot, forceSettle = !running)
        return running
    }

    /**
     * Bumps [readoutVersion] ONLY when the active event/buffer, NOW status, or 15-minute free bucket
     * changes — or once when the spring settles — eliminating 120Hz full-card Compose recompositions.
     */
    private fun syncReadoutSlot(snapshot: DayArcSnapshot, forceSettle: Boolean) {
        val encoded = resolveDayArcBlockEncoded(snapshot, displayHour)
        val isNowBit = if (abs(displayHour - snapshot.nowHour) < 0.14f) 1 else 0
        val key = if (encoded >= 0) {
            (encoded shl 1) or isNowBit
        } else {
            val quarterHour = (displayHour * 4f).toInt().coerceIn(0, 96)
            -((quarterHour shl 1) or isNowBit) - 1
        }
        if (forceSettle || key != lastReadoutKey) {
            lastReadoutKey = key
            readoutVersion.intValue++
        }
    }
}

private class DayArcCanvasRenderer(baseTypeface: Typeface) {
    private val bezelCache = MaterialDialBezelCache()
    private val ovalRect = RectF()
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val boldTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = baseTypeface
        fontVariationSettings = "'wght' 700, 'wdth' 100, 'slnt' 0, 'GRAD' 0, 'ROND' 0"
    }
    private val mediumTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = baseTypeface
        fontVariationSettings = "'wght' 500, 'wdth' 100, 'slnt' 0, 'GRAD' 0, 'ROND' 0"
    }

    // Zero-GC frame caches for 120Hz bezel scrub & spring frames
    private var cachedMinute = -1
    private var cachedIs24Hour = false
    private var cachedTimeText = "12:00 PM"
    private var cachedHeadlineSnap: DayArcSnapshot? = null
    private var cachedHeadlineEncoded = Int.MIN_VALUE
    private var cachedHeadlineWidthPx = -1f
    private var cachedHeadlineTextSize = -1f
    private var cachedHeadline = ""

    fun draw(
        canvas: android.graphics.Canvas,
        width: Float,
        height: Float,
        palette: MaterialDialPalette,
        snapshot: DayArcSnapshot,
        controller: DayArcController,
        is24Hour: Boolean,
        compact: Boolean
    ) {
        val cx = width * 0.5f
        val cy = height * 0.5f
        val domeR = bezelCache.drawBezelAndDome(canvas, width, height, palette, controller.bezelAngle, controller.turnEnergy)
        val trackR = domeR * 0.80f
        val strokeW = (domeR * 0.052f).coerceAtLeast(4f)
        ovalRect.set(cx - trackR, cy - trackR, cx + trackR, cy + trackR)

        // 1. Base 24h track arc
        trackPaint.color = palette.trackMuted
        trackPaint.strokeWidth = strokeW
        trackPaint.strokeCap = Paint.Cap.ROUND
        canvas.drawArc(ovalRect, DIAL_ARC_START_DEG, DIAL_ARC_SPAN_DEG, false, trackPaint)

        // 2. Subtle daytime span glow from sunrise to sunset
        val srDeg = DIAL_ARC_START_DEG + (snapshot.sunriseHour / 24f) * DIAL_ARC_SPAN_DEG
        val ssDeg = DIAL_ARC_START_DEG + (snapshot.sunsetHour / 24f) * DIAL_ARC_SPAN_DEG
        if (ssDeg > srDeg) {
            trackPaint.color = palette.sunGold.withAlphaFloat(if (palette.isDark) 0.13f else 0.18f)
            canvas.drawArc(ovalRect, srDeg, ssDeg - srDeg, false, trackPaint)
        }

        // 3. Hour tick marks (every 2 hours; major at 6, 12, 18)
        for (hr in 0..24 step 2) {
            val a = dialFractionToAngleRad(hr / 24f)
            val major = hr % 6 == 0
            val r0 = trackR - domeR * (if (major) 0.070f else 0.048f)
            val r1 = trackR - domeR * 0.028f
            trackPaint.strokeWidth = if (major) (domeR * 0.011f).coerceAtLeast(1.8f) else (domeR * 0.006f).coerceAtLeast(1.1f)
            trackPaint.color = palette.inkSub.withAlphaFloat(if (major) 0.48f else 0.22f)
            canvas.drawLine(dialPointX(cx, r0, a), dialPointY(cy, r0, a), dialPointX(cx, r1, a), dialPointY(cy, r1, a), trackPaint)
        }

        // 4. Sunrise & sunset horizon dots (zero array allocations)
        fillPaint.color = palette.sunGold
        val sunDotR = (domeR * 0.018f).coerceAtLeast(2.4f)
        val sunPipR = trackR + domeR * 0.064f
        val srA = dialFractionToAngleRad(snapshot.sunriseHour / 24f)
        canvas.drawCircle(dialPointX(cx, sunPipR, srA), dialPointY(cy, sunPipR, srA), sunDotR, fillPaint)
        val ssA = dialFractionToAngleRad(snapshot.sunsetHour / 24f)
        canvas.drawCircle(dialPointX(cx, sunPipR, ssA), dialPointY(cy, sunPipR, ssA), sunDotR, fillPaint)

        // 5. Event arcs + travel buffers + weather pips
        for (idx in snapshot.blocks.indices) {
            val b = snapshot.blocks[idx]
            if (b.travelBufferHours > 0f) {
                val b0 = DIAL_ARC_START_DEG + ((b.startHour - b.travelBufferHours).coerceAtLeast(0f) / 24f) * DIAL_ARC_SPAN_DEG
                val b1 = DIAL_ARC_START_DEG + (b.startHour / 24f) * DIAL_ARC_SPAN_DEG
                trackPaint.strokeCap = Paint.Cap.BUTT
                trackPaint.strokeWidth = strokeW * 0.65f
                trackPaint.color = palette.sunGold.withAlphaFloat(0.45f)
                canvas.drawArc(ovalRect, b0, (b1 - b0).coerceAtLeast(1.5f), false, trackPaint)
            }
            val a0 = DIAL_ARC_START_DEG + (b.startHour / 24f) * DIAL_ARC_SPAN_DEG
            val a1 = DIAL_ARC_START_DEG + (b.endHour / 24f) * DIAL_ARC_SPAN_DEG
            val active = controller.displayHour >= (b.startHour - b.travelBufferHours) && controller.displayHour <= b.endHour
            trackPaint.strokeCap = Paint.Cap.ROUND
            trackPaint.strokeWidth = if (active) strokeW * 1.32f else strokeW
            trackPaint.color = when {
                b.isWetWeather -> palette.rainBlue
                idx % 2 == 0 -> palette.primary
                else -> palette.tertiary
            }
            canvas.drawArc(ovalRect, a0, (a1 - a0).coerceAtLeast(2.5f), false, trackPaint)

            // Subtle weather pip outside event midpoint
            if (b.weatherTemp != null) {
                val midA = dialFractionToAngleRad(((b.startHour + b.endHour) * 0.5f) / 24f)
                fillPaint.color = if (b.isWetWeather) palette.rainBlue else palette.sunGold
                canvas.drawCircle(
                    dialPointX(cx, trackR + domeR * 0.072f, midA),
                    dialPointY(cy, trackR + domeR * 0.072f, midA),
                    (domeR * 0.020f).coerceAtLeast(2.6f),
                    fillPaint
                )
            }
        }

        // 6. Live NOW anchor pip
        val nowA = dialFractionToAngleRad(snapshot.nowHour / 24f)
        fillPaint.color = palette.nowGreen
        canvas.drawCircle(dialPointX(cx, trackR, nowA), dialPointY(cy, trackR, nowA), (domeR * 0.028f).coerceAtLeast(3.5f), fillPaint)

        // 7. Interactive scrub thumb
        val curA = dialFractionToAngleRad(controller.displayHour / 24f)
        val tx = dialPointX(cx, trackR, curA)
        val ty = dialPointY(cy, trackR, curA)
        val thumbR = domeR * (0.048f + controller.turnEnergy * 0.011f)
        fillPaint.color = palette.primary
        canvas.drawCircle(tx, ty, thumbR, fillPaint)
        fillPaint.color = palette.onPrimary
        canvas.drawCircle(tx, ty, thumbR * 0.42f, fillPaint)

        // 8. Center dome readout (single source of truth; cached per minute/slot for 0 per-frame GC!)
        val isNow = abs(controller.displayHour - snapshot.nowHour) < 0.14f
        val totalMin = (controller.displayHour.coerceIn(0f, 24f) * 60f).roundToInt().coerceIn(0, 24 * 60)
        if (totalMin != cachedMinute || is24Hour != cachedIs24Hour) {
            cachedMinute = totalMin
            cachedIs24Hour = is24Hour
            cachedTimeText = formatMinuteLabel(totalMin, is24Hour)
        }

        boldTextPaint.textSize = domeR * (if (compact) 0.115f else 0.095f)
        boldTextPaint.color = if (isNow) palette.nowGreen else palette.primary
        canvas.drawText(if (isNow) "Now" else "Day arc", cx, cy - domeR * 0.28f, boldTextPaint)

        mediumTextPaint.textSize = domeR * (if (compact) 0.23f else 0.21f)
        mediumTextPaint.color = palette.inkMain
        canvas.drawText(cachedTimeText, cx, cy + domeR * 0.02f, mediumTextPaint)

        if (!compact) {
            val encoded = resolveDayArcBlockEncoded(snapshot, controller.displayHour)
            val headlineSize = domeR * 0.092f
            val maxHeadlineW = domeR * 1.18f
            mediumTextPaint.textSize = headlineSize
            mediumTextPaint.color = palette.inkSub
            if (cachedHeadlineSnap !== snapshot ||
                cachedHeadlineEncoded != encoded ||
                abs(cachedHeadlineWidthPx - maxHeadlineW) > 1f ||
                abs(cachedHeadlineTextSize - headlineSize) > 0.5f
            ) {
                cachedHeadlineSnap = snapshot
                cachedHeadlineEncoded = encoded
                cachedHeadlineWidthPx = maxHeadlineW
                cachedHeadlineTextSize = headlineSize
                val rawHeadline = if (encoded >= 0) {
                    val block = snapshot.blocks[encoded ushr 1]
                    if ((encoded and 1) == 1) "Leave · ${block.event.title}" else block.event.title
                } else {
                    if (snapshot.blocks.isEmpty()) "Clear day" else "Open window"
                }
                cachedHeadline = fitEllipsis(rawHeadline, mediumTextPaint, maxHeadlineW)
            }
            canvas.drawText(cachedHeadline, cx, cy + domeR * 0.24f, mediumTextPaint)

            // Bottom open-gap anchor labels tucked safely inside the gap clear of arc endpoints and thumb
            mediumTextPaint.textSize = domeR * 0.068f
            mediumTextPaint.color = palette.inkSub.withAlphaFloat(0.85f)
            val startLbl = if (is24Hour) "00" else "12a"
            val endLbl = if (is24Hour) "24" else "12a+"
            canvas.drawText(startLbl, cx - domeR * 0.24f, cy + domeR * 0.76f, mediumTextPaint)
            canvas.drawText(endLbl, cx + domeR * 0.24f, cy + domeR * 0.76f, mediumTextPaint)
        }
    }

    private fun fitEllipsis(text: String, paint: Paint, maxWidthPx: Float): String {
        if (paint.measureText(text) <= maxWidthPx) return text
        val ellipsisW = paint.measureText("…")
        val target = (maxWidthPx - ellipsisW).coerceAtLeast(0f)
        val count = paint.breakText(text, true, target, null)
        return if (count <= 0) "…" else text.substring(0, count).trimEnd() + "…"
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DayArcDialCard(
    events: List<CalendarEvent>,
    weather: WeatherReport?,
    sunsetMs: Long?,
    nowMs: Long,
    editing: Boolean = false,
    onEditDiscover: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val view = LocalView.current
    val scheme = MaterialTheme.colorScheme
    val palette = remember(scheme) { materialDialPalette(scheme) }
    val is24Hour = rememberIs24HourFormat()
    val power = rememberDialPowerPolicy()
    val overlayLock = LocalOverlayGestureLock.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val containerSize = LocalWindowInfo.current.containerSize
    val searchEngine by rememberSetting(SettingsManager.SEARCH_ENGINE)

    val snapshot = remember(events, weather, sunsetMs, nowMs / 60_000L) {
        buildDayArcSnapshot(events, weather, sunsetMs, nowMs)
    }
    val controller = remember { DayArcController(snapshot.nowHour) }
    val renderer = remember(context) { DayArcCanvasRenderer(CardType.typeface(context)) }
    val frameTick = remember { mutableIntStateOf(0) }
    var onScreen by remember { mutableStateOf(false) }
    var pinnedNotice by remember { mutableStateOf<Pair<Pair<Long, Long>, String>?>(null) }
    var pendingTrackEvent by remember { mutableStateOf<Pair<CalendarEvent, Long>?>(null) }
    var notifRationaleBefore by remember { mutableStateOf(false) }

    fun postLeaveByNow(ev: CalendarEvent, effBegin: Long) {
        val notifier = context.appEntryPoint.liveUpdateNotifier()
        val now = System.currentTimeMillis()
        val minsLeft = ceil((effBegin - now) / 60_000.0).toInt().coerceAtLeast(1)
        val shortTxt = if (minsLeft >= 60) "${minsLeft / 60}h ${minsLeft % 60}m" else "${minsLeft}m"
        val startZoned = Instant.ofEpochMilli(effBegin).atZone(ZoneId.systemDefault())
        val startTimeLabel = formatMinuteLabel(startZoned.hour * 60 + startZoned.minute, is24Hour)
        val progress = ((1f - (minsLeft / 120f).coerceIn(0f, 1f)) * 1000f).roundToInt()
        val posted = notifier.postLeaveBy(
            eventTitle = ev.title,
            detail = "Starts at $startTimeLabel${ev.location.takeIf { it.isNotBlank() }?.let { " · ${it.trim()}" }.orEmpty()}",
            progressPermille = progress,
            eventStartMs = effBegin,
            accentArgb = scheme.primary.toArgb()
        )
        if (posted) pinnedNotice = (ev.eventId to ev.beginMillis) to "Pinned live countdown · $shortTxt"
    }

    val notifPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        val pending = pendingTrackEvent
        pendingTrackEvent = null
        val notifier = context.appEntryPoint.liveUpdateNotifier()
        if (granted || notifier.canPostNotifications()) {
            if (pending != null) postLeaveByNow(pending.first, pending.second)
        } else {
            val activity = context.findActivity()
            if (activity != null && declinedForGood(activity, Manifest.permission.POST_NOTIFICATIONS, notifRationaleBefore)) {
                openSettingsPageToGrant(
                    context,
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                )
            }
        }
    }

    LaunchedEffect(pinnedNotice) {
        if (pinnedNotice != null) {
            delay(4_000L)
            pinnedNotice = null
        }
    }

    LaunchedEffect(snapshot.nowHour) {
        if (controller.trackingNow && !controller.dragging) {
            controller.targetHour = snapshot.nowHour
            controller.displayHour = snapshot.nowHour
            controller.velHour = 0f
            controller.readoutVersion.intValue++
            frameTick.intValue++
        }
    }

    LaunchedEffect(lifecycleOwner, controller, snapshot, onScreen, power.staticMode, power.lowPower) {
        if (!onScreen) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (isActive) {
                if (!controller.needsLoop) {
                    controller.awaitWake()
                    continue
                }
                if (power.staticMode) {
                    controller.snapStatic(snapshot)
                    frameTick.intValue++
                    controller.awaitWake()
                    continue
                }
                var prevNs = 0L
                while (isActive && controller.needsLoop) {
                    val running = withFrameNanos { ns ->
                        val dt = if (prevNs == 0L) 0.016f else ((ns - prevNs) / 1_000_000_000f)
                        prevNs = ns
                        val cont = controller.step(dt, staticMode = false, snapshot = snapshot)
                        frameTick.intValue++
                        cont
                    }
                    if (!running) break
                    if (power.lowPower) delay(30L)
                }
            }
        }
    }

    // Recompose strip strictly on discrete minute/detent transitions (never on 120Hz frameTick!)
    val ver = controller.readoutVersion.intValue
    val slot = remember(snapshot, ver) { resolveDayArcSlot(snapshot, controller.displayHour) }
    val timeLabel = formatHourLabel(controller.displayHour, is24Hour)
    val isNow = abs(controller.displayHour - snapshot.nowHour) < 0.14f
    val torSelected = NetworkPolicy.isTorEngine(searchEngine)

    val spokenState = when (slot) {
        is DayArcSlot.EventSlot -> "${slot.block.event.title} at ${formatHourLabel(slot.block.startHour, is24Hour)}"
        is DayArcSlot.FreeSlot -> "Open window at $timeLabel"
    }

    fun openExternalSafe(evKey: Pair<Long, Long>, url: String) {
        when (val launch = SafeWebLaunch.forAddress(context, url, searchEngine)) {
            is SafeWebLaunch.Launch.Open -> launchSafeIntent(context, launch.intent)
            SafeWebLaunch.Launch.NeedsTorBrowser -> pinnedNotice = evKey to "Install Tor Browser to open links under Tor"
            SafeWebLaunch.Launch.NotAWebAddress -> Unit
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .onGloballyPositioned { coords ->
                val vis = coords.isInViewport(containerSize)
                if (onScreen != vis) onScreen = vis
            }
            .clip(RoundedCornerShape(28.dp))
            .background(scheme.surfaceContainer.copy(alpha = CARD_ALPHA))
            .padding(16.dp)
            .semantics(mergeDescendants = false) {
                contentDescription = "24-hour day schedule dial"
                stateDescription = spokenState
                customActions = buildList {
                    add(CustomAccessibilityAction("Earlier 30 minutes") {
                        controller.trackingNow = false
                        controller.targetHour = (controller.targetHour - 0.5f).coerceIn(0f, 24f)
                        controller.readoutVersion.intValue++
                        controller.wake()
                        true
                    })
                    add(CustomAccessibilityAction("Later 30 minutes") {
                        controller.trackingNow = false
                        controller.targetHour = (controller.targetHour + 0.5f).coerceIn(0f, 24f)
                        controller.readoutVersion.intValue++
                        controller.wake()
                        true
                    })
                    add(CustomAccessibilityAction("Reset to now") {
                        controller.trackingNow = true
                        controller.targetHour = snapshot.nowHour
                        controller.readoutVersion.intValue++
                        controller.wake()
                        true
                    })
                    if (onEditDiscover != null) {
                        add(CustomAccessibilityAction("Edit Discover") { onEditDiscover(); true })
                    }
                }
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = 264.dp)
                .fillMaxWidth()
                .aspectRatio(1f)
                .materialDialRotaryGesture(
                    enabled = !editing,
                    overlayLock = overlayLock,
                    onTurnStart = {
                        controller.dragging = true
                        controller.trackingNow = false
                        controller.wake()
                    },
                    onTurnDelta = { deltaRad ->
                        controller.bezelAngle += deltaRad
                        controller.targetHour = (controller.targetHour + (deltaRad / DIAL_ARC_SPAN_RAD) * 24f * 1.45f).coerceIn(0f, 24f)
                        controller.turnEnergy = (controller.turnEnergy + abs(deltaRad) * 2.1f).coerceAtMost(1f)
                        val det = (controller.targetHour * 2f).roundToInt()
                        if (det != controller.lastDetentHalfHour) {
                            controller.lastDetentHalfHour = det
                            PixelHapticEngine.get(context).performFanPass(view)
                            controller.readoutVersion.intValue++
                        }
                        controller.wake()
                    },
                    onTurnEnd = {
                        controller.dragging = false
                        controller.readoutVersion.intValue++
                        controller.wake()
                    },
                    onCenterTap = {
                        controller.trackingNow = true
                        controller.targetHour = snapshot.nowHour
                        PixelHapticEngine.get(context).performFanLand(view)
                        controller.readoutVersion.intValue++
                        controller.wake()
                    }
                )
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                // Read physics tick strictly inside DrawScope (zero 120Hz card recompositions!)
                @Suppress("UNUSED_EXPRESSION")
                frameTick.intValue
                drawIntoCanvas { canvas ->
                    renderer.draw(
                        canvas = canvas.nativeCanvas,
                        width = size.width,
                        height = size.height,
                        palette = palette,
                        snapshot = snapshot,
                        controller = controller,
                        is24Hour = is24Hour,
                        compact = false
                    )
                }
            }
        }

        // Single-source readout strip
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(scheme.surfaceContainerLow)
                .padding(horizontal = 13.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            val primaryLine = when (slot) {
                is DayArcSlot.EventSlot -> "${slot.block.event.title} · ${formatHourLabel(slot.block.startHour, is24Hour)} – ${formatHourLabel(slot.block.endHour, is24Hour)}"
                is DayArcSlot.FreeSlot -> {
                    val mins = ((slot.toHour - slot.fromHour) * 60f).roundToInt().coerceAtLeast(15)
                    val hrs = mins / 60
                    val rem = mins % 60
                    val dur = if (hrs > 0) "${hrs}h ${if (rem > 0) "${rem}m" else ""}".trim() else "${rem}m"
                    "Open window · $dur free"
                }
            }
            val secondaryLine = when (slot) {
                is DayArcSlot.EventSlot -> buildList {
                    if (slot.inBuffer) add("Leave-by window")
                    if (slot.block.hasPhysicalLocation) add(slot.block.event.location.trim())
                    slot.block.weatherTemp?.let { t ->
                        add("${slot.block.weatherLabel} · $t°")
                    }
                }.joinToString(" · ").ifEmpty { "Scheduled today" }
                is DayArcSlot.FreeSlot -> slot.nextBlock?.let {
                    "Next: ${it.event.title} at ${formatHourLabel(it.startHour, is24Hour)}"
                } ?: "Rest of day clear"
            }
            val activeNotice = (slot as? DayArcSlot.EventSlot)?.let { s ->
                val key = s.block.event.eventId to s.block.event.beginMillis
                pinnedNotice?.takeIf { it.first == key }?.second
            }
            Text(
                text = primaryLine,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = scheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = activeNotice ?: secondaryLine,
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            if (slot is DayArcSlot.EventSlot) {
                val ev = slot.block.event
                val evKey = ev.eventId to ev.beginMillis
                if (ev.meetingUrl.isNotBlank()) {
                    DialPillButton(
                        label = "Join call",
                        icon = Symbols.AutoMirrored.Outlined.OpenInNew,
                        emphasized = true,
                        contentDesc = "Join call for ${ev.title}"
                    ) {
                        openExternalSafe(evKey, ev.meetingUrl)
                    }
                } else if (slot.block.hasPhysicalLocation) {
                    DialPillButton(
                        label = "Directions",
                        icon = Symbols.Filled.Directions,
                        emphasized = true,
                        contentDesc = "Directions to ${ev.location.trim()}"
                    ) {
                        if (torSelected) {
                            openExternalSafe(evKey, CalendarSearchMatcher.directionsWebUrl(ev.location))
                        } else {
                            val opened = launchSafeIntent(context, CalendarSearchMatcher.directionsIntent(ev.location))
                            if (!opened) {
                                openExternalSafe(evKey, CalendarSearchMatcher.directionsWebUrl(ev.location))
                            }
                        }
                    }
                } else {
                    DialPillButton(
                        label = "Open event",
                        icon = Symbols.Filled.Event,
                        emphasized = true,
                        contentDesc = "Open ${ev.title}"
                    ) {
                        launchSafeIntent(context, calendarEventIntent(ev))
                    }
                }

                // Opt-in Android 16-18 Live Updates Leave-By tracker pill
                val zone = ZoneId.systemDefault()
                val effBegin = CalendarSearchMatcher.effectiveBeginMillis(ev, zone)
                if (effBegin > nowMs) {
                    DialPillButton(
                        label = "Track live",
                        icon = Symbols.Outlined.Notifications,
                        contentDesc = "Pin live countdown for ${ev.title}"
                    ) {
                        val notifier = context.appEntryPoint.liveUpdateNotifier()
                        if (!notifier.canPostNotifications()) {
                            pendingTrackEvent = ev to effBegin
                            val hostActivity = context.findActivity()
                            notifRationaleBefore = hostActivity
                                ?.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS) == true
                            if (hostActivity == null) {
                                // Hand off Leave-by event payload for -1 overlay -> DiscoverActivity permission flow.
                                val minsLeft = ceil((effBegin - nowMs) / 60_000.0).toInt().coerceAtLeast(1)
                                val startZoned = Instant.ofEpochMilli(effBegin).atZone(ZoneId.systemDefault())
                                val startTimeLabel = formatMinuteLabel(startZoned.hour * 60 + startZoned.minute, is24Hour)
                                val progress = ((1f - (minsLeft / 120f).coerceIn(0f, 1f)) * 1000f).roundToInt()
                                DiscoverOverlayService.pendingOverlayLeaveBy = DiscoverOverlayService.PendingOverlayLeaveBy(
                                    eventTitle = ev.title,
                                    detail = "Starts at $startTimeLabel${ev.location.takeIf { it.isNotBlank() }?.let { " · ${it.trim()}" }.orEmpty()}",
                                    progressPermille = progress,
                                    eventStartMs = effBegin,
                                    accentArgb = scheme.primary.toArgb()
                                )
                                DiscoverOverlayService.pendingOverlayNotifOrigin = DiscoverOverlayService.NOTIF_ORIGIN_DAY_ARC
                            }
                            try {
                                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } finally {
                                DiscoverOverlayService.pendingOverlayNotifOrigin = null
                                DiscoverOverlayService.pendingOverlayLeaveBy = null
                            }
                        } else {
                            postLeaveByNow(ev, effBegin)
                        }
                    }
                }
            }
            if (!isNow) {
                DialPillButton(label = "Now", icon = Symbols.Outlined.Schedule) {
                    controller.trackingNow = true
                    controller.targetHour = snapshot.nowHour
                    controller.readoutVersion.intValue++
                    controller.wake()
                }
            }
            snapshot.blocks.firstOrNull { it.startHour > controller.displayHour + 0.08f }?.let { next ->
                DialPillButton(label = "Next event") {
                    controller.trackingNow = false
                    controller.targetHour = next.startHour
                    controller.readoutVersion.intValue++
                    controller.wake()
                }
            }
        }
    }
}

@Composable
internal fun DayArcDialShapedContent(
    events: List<CalendarEvent>,
    weather: WeatherReport?,
    sunsetMs: Long?,
    nowMs: Long,
    outlineShape: Shape,
    editing: Boolean,
    onEditDiscover: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val view = LocalView.current
    val scheme = MaterialTheme.colorScheme
    val palette = remember(scheme) { materialDialPalette(scheme) }
    val is24Hour = rememberIs24HourFormat()
    val power = rememberDialPowerPolicy()
    val overlayLock = LocalOverlayGestureLock.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val containerSize = LocalWindowInfo.current.containerSize

    val snapshot = remember(events, weather, sunsetMs, nowMs / 60_000L) {
        buildDayArcSnapshot(events, weather, sunsetMs, nowMs)
    }
    val controller = remember { DayArcController(snapshot.nowHour) }
    val renderer = remember(context) { DayArcCanvasRenderer(CardType.typeface(context)) }
    val frameTick = remember { mutableIntStateOf(0) }
    var onScreen by remember { mutableStateOf(false) }

    LaunchedEffect(snapshot.nowHour) {
        if (controller.trackingNow && !controller.dragging) {
            controller.targetHour = snapshot.nowHour
            controller.displayHour = snapshot.nowHour
            controller.velHour = 0f
            controller.readoutVersion.intValue++
            frameTick.intValue++
        }
    }

    LaunchedEffect(lifecycleOwner, controller, snapshot, onScreen, power.staticMode, power.lowPower) {
        if (!onScreen) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (isActive) {
                if (!controller.needsLoop) {
                    controller.awaitWake()
                    continue
                }
                if (power.staticMode) {
                    controller.snapStatic(snapshot)
                    frameTick.intValue++
                    controller.awaitWake()
                    continue
                }
                var prevNs = 0L
                while (isActive && controller.needsLoop) {
                    val running = withFrameNanos { ns ->
                        val dt = if (prevNs == 0L) 0.016f else ((ns - prevNs) / 1_000_000_000f)
                        prevNs = ns
                        val cont = controller.step(dt, staticMode = false, snapshot = snapshot)
                        frameTick.intValue++
                        cont
                    }
                    if (!running) break
                    if (power.lowPower) delay(30L)
                }
            }
        }
    }

    val ver = controller.readoutVersion.intValue
    val spokenState = remember(snapshot, ver, is24Hour) {
        when (val slot = resolveDayArcSlot(snapshot, controller.displayHour)) {
            is DayArcSlot.EventSlot -> "${slot.block.event.title} at ${formatHourLabel(slot.block.startHour, is24Hour)}"
            is DayArcSlot.FreeSlot -> "Open window at ${formatHourLabel(controller.displayHour, is24Hour)}"
        }
    }

    Box(
        modifier = modifier
            .onGloballyPositioned { coords ->
                val vis = coords.isInViewport(containerSize)
                if (onScreen != vis) onScreen = vis
            }
            .clip(outlineShape)
            .background(scheme.surfaceContainer)
            .materialDialRotaryGesture(
                enabled = !editing,
                overlayLock = overlayLock,
                onTurnStart = {
                    controller.dragging = true
                    controller.trackingNow = false
                    controller.wake()
                },
                onTurnDelta = { deltaRad ->
                    controller.bezelAngle += deltaRad
                    controller.targetHour = (controller.targetHour + (deltaRad / DIAL_ARC_SPAN_RAD) * 24f * 1.45f).coerceIn(0f, 24f)
                    controller.turnEnergy = (controller.turnEnergy + abs(deltaRad) * 2.1f).coerceAtMost(1f)
                    val det = (controller.targetHour * 2f).roundToInt()
                    if (det != controller.lastDetentHalfHour) {
                        controller.lastDetentHalfHour = det
                        PixelHapticEngine.get(context).performFanPass(view)
                        controller.readoutVersion.intValue++
                    }
                    controller.wake()
                },
                onTurnEnd = {
                    controller.dragging = false
                    controller.readoutVersion.intValue++
                    controller.wake()
                },
                onCenterTap = {
                    controller.trackingNow = true
                    controller.targetHour = snapshot.nowHour
                    PixelHapticEngine.get(context).performFanLand(view)
                    controller.readoutVersion.intValue++
                    controller.wake()
                }
            )
            .semantics(mergeDescendants = false) {
                contentDescription = "24-hour day schedule dial"
                stateDescription = spokenState
                customActions = listOf(
                    CustomAccessibilityAction("Earlier 30 minutes") {
                        controller.trackingNow = false
                        controller.targetHour = (controller.targetHour - 0.5f).coerceIn(0f, 24f)
                        controller.readoutVersion.intValue++
                        controller.wake()
                        true
                    },
                    CustomAccessibilityAction("Later 30 minutes") {
                        controller.trackingNow = false
                        controller.targetHour = (controller.targetHour + 0.5f).coerceIn(0f, 24f)
                        controller.readoutVersion.intValue++
                        controller.wake()
                        true
                    },
                    CustomAccessibilityAction("Reset to now") {
                        controller.trackingNow = true
                        controller.targetHour = snapshot.nowHour
                        controller.readoutVersion.intValue++
                        controller.wake()
                        true
                    },
                    CustomAccessibilityAction("Edit Discover") { onEditDiscover(); true }
                )
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize().padding(4.dp)) {
            @Suppress("UNUSED_EXPRESSION")
            frameTick.intValue
            drawIntoCanvas { canvas ->
                renderer.draw(
                    canvas = canvas.nativeCanvas,
                    width = size.width,
                    height = size.height,
                    palette = palette,
                    snapshot = snapshot,
                    controller = controller,
                    is24Hour = is24Hour,
                    compact = true
                )
            }
        }
    }
}
