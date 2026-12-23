package com.pixel.intelligentsearch.feature.search.today

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AndroidColor
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path as AndroidPath
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withSave
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.pixel.intelligentsearch.feature.search.today.cards.shape.CardType
import com.pixel.intelligentsearch.core.answers.TemperatureUnit
import com.pixel.intelligentsearch.core.answers.WeatherCodes
import com.pixel.intelligentsearch.core.answers.WeatherHour
import com.pixel.intelligentsearch.core.answers.WeatherReport
import com.pixel.intelligentsearch.core.haptics.PixelHapticEngine
import com.pixel.intelligentsearch.core.performance.ADPFThermalManager
import com.pixel.intelligentsearch.core.theme.mcu.Hct
import com.pixel.intelligentsearch.core.ui.WindowFramePacing
import com.pixel.intelligentsearch.core.ui.rememberAnimationsEnabled
import com.pixel.intelligentsearch.core.ui.rememberPowerSaveMode
import com.pixel.intelligentsearch.core.util.findActivity
import com.pixel.intelligentsearch.feature.search.today.cards.shape.AMBIENT_PERIOD_MS
import com.pixel.intelligentsearch.feature.search.today.cards.shape.rememberAmbientTime
import com.pixel.intelligentsearch.feature.settings.bouncyClickable
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/*
 * Material 3 Expressive 24-Hour Weather Dial card for Discover (CardForm.CARD and CardForm.SHAPE) by NG Designs.
 *
 * Turning the borderless chamfered Material You bezel smoothly scrubs from 12 AM today through 12 AM the next day
 * with living procedural skies (sunbeams, backlit drifting cumulus strata, 2-pass rain streaks, volumetric sheet
 * lightning, golden-ratio snow bokeh, twinkling star vault + shooting star, dawn/dusk horizon blush), a seamless
 * 24-hour thermal conic arc, spring odometer digits, and Pixel haptic hour detents. Powered solely by the existing
 * Open-Meteo WeatherReport data with full 12/24-hour and °F/°C support.
 */

private const val TAU = (PI * 2.0).toFloat()
private const val ARC_START = (0.72 * PI).toFloat()
private const val ARC_SPAN = (1.56 * PI).toFloat()
private const val BEZEL_GAIN = 2.0f
private const val AMBIENT_PERIOD_SEC = AMBIENT_PERIOD_MS / 1000f

private enum class DialWeatherIcon { SUN, PARTLY, CLOUD, RAIN, STORM, SNOW, MOON }

@Immutable
private data class DialHourSlot(
    val hourIndex: Int,
    val temp: Float,
    val feels: Float,
    val code: Int,
    val isDay: Boolean,
    val precipPct: Int,
    val solar: Float,
    val cloud: Float,
    val precip: Float,
    val storm: Float,
    val snow: Float,
    val icon: DialWeatherIcon
)

@Immutable
private data class DialTimeline(
    val placeName: String,
    val unit: TemperatureUnit,
    val zone: ZoneId,
    val nowTemp: Float,
    val nowFeels: Float,
    val nowCode: Int,
    val nowIsDay: Boolean,
    val high: Int,
    val low: Int,
    val sunriseHour: Float,
    val sunsetHour: Float,
    val sunriseInstant: Instant?,
    val sunsetInstant: Instant?,
    val slots: List<DialHourSlot>,
    val precipSpans: List<Pair<Float, Float>>,
    val precipIsSnow: Boolean,
    val minTemp: Float,
    val maxTemp: Float
)

private fun buildDialTimeline(report: WeatherReport): DialTimeline {
    val sourceHours = if (report.dayHours.size >= 4) report.dayHours else report.hours
    val zone = sourceHours.firstOrNull()?.time?.zone ?: ZoneId.systemDefault()
    val sunriseHour = report.sunrise?.atZone(zone)?.let { it.hour + it.minute / 60f } ?: 6.6f
    val sunsetHour = report.sunset?.atZone(zone)?.let { it.hour + it.minute / 60f } ?: 18.2f

    // Bucket available forecast hours into 25 canonical slots (0 = 12 AM today .. 24 = 12 AM next day).
    val bucketed = arrayOfNulls<WeatherHour>(25)
    if (sourceHours.isNotEmpty()) {
        val anchorDate = sourceHours.first().time.withZoneSameInstant(zone).toLocalDate()
        for (h in sourceHours) {
            val zt = h.time.withZoneSameInstant(zone)
            val dayDiff = java.time.temporal.ChronoUnit.DAYS.between(anchorDate, zt.toLocalDate()).toInt()
            val slotIdx = dayDiff * 24 + zt.hour
            if (slotIdx in 0..24 && bucketed[slotIdx] == null) {
                bucketed[slotIdx] = h
            }
        }
    }

    val fallbackNowTemp = report.temperature.toFloat()
    val fallbackNowFeels = (report.feelsLike ?: report.temperature).toFloat()
    val fallbackLo = min(report.low.toFloat(), fallbackNowTemp)
    val fallbackHi = max(report.high.toFloat(), fallbackNowTemp)

    val slots = ArrayList<DialHourSlot>(25)
    for (idx in 0..24) {
        val exact = bucketed[idx]
        val nearest = exact ?: findNearestBucket(bucketed, idx)
        val isDay = nearest?.isDay ?: (idx.toFloat() in sunriseHour..sunsetHour)
        val temp = if (exact != null) {
            exact.temperature.toFloat()
        } else if (nearest != null) {
            // Interpolate cleanly between surrounding known buckets when a partial list is supplied.
            interpolateTemp(bucketed, idx, fallbackLo, fallbackHi)
        } else {
            val diurnal = 0.5f - 0.5f * cos(((idx - 4f) / 24f) * TAU)
            fallbackLo + (fallbackHi - fallbackLo) * diurnal.coerceIn(0f, 1f)
        }
        val feels = exact?.feelsLike?.toFloat()
            ?: nearest?.feelsLike?.toFloat()
            ?: (temp + (fallbackNowFeels - fallbackNowTemp))
        val code = nearest?.code ?: report.code
        val precipPct = (nearest?.precipitation ?: defaultPrecipForCode(code)).coerceIn(0, 100)
        val kind = WeatherCodes.kind(code)
        val weights = atmosphericWeights(kind, isDay, precipPct)
        slots += DialHourSlot(
            hourIndex = idx,
            temp = temp,
            feels = feels,
            code = code,
            isDay = isDay,
            precipPct = precipPct,
            solar = weights.solar,
            cloud = weights.cloud,
            precip = weights.precip,
            storm = weights.storm,
            snow = weights.snow,
            icon = weights.icon
        )
    }

    val precipSpans = ArrayList<Pair<Float, Float>>(2)
    var spanStart = -1
    var snowCount = 0
    var rainCount = 0
    for (i in 0..24) {
        val s = slots[i]
        val wet = s.precipPct >= 35 || s.precip >= 0.40f || s.snow >= 0.40f
        if (wet) {
            if (s.snow > s.precip) snowCount++ else rainCount++
            if (spanStart < 0) spanStart = i
        } else if (spanStart >= 0) {
            if (precipSpans.size < 2) {
                precipSpans += spanStart.toFloat() to (i - 0.35f).coerceAtLeast(spanStart + 0.5f)
            }
            spanStart = -1
        }
    }
    if (spanStart >= 0 && precipSpans.size < 2) {
        precipSpans += spanStart.toFloat() to 24f
    }

    var minT = slots[0].temp
    var maxT = slots[0].temp
    for (i in 1..24) {
        val t = slots[i].temp
        if (t < minT) minT = t
        if (t > maxT) maxT = t
    }

    return DialTimeline(
        placeName = report.placeName.substringBefore(',').trim().ifEmpty { report.placeName },
        unit = report.unit,
        zone = zone,
        nowTemp = fallbackNowTemp,
        nowFeels = fallbackNowFeels,
        nowCode = report.code,
        nowIsDay = report.isDay,
        high = report.high.roundToInt(),
        low = report.low.roundToInt(),
        sunriseHour = sunriseHour,
        sunsetHour = sunsetHour,
        sunriseInstant = report.sunrise,
        sunsetInstant = report.sunset,
        slots = slots,
        precipSpans = precipSpans,
        precipIsSnow = snowCount > rainCount,
        minTemp = minT,
        maxTemp = maxT
    )
}

private fun findNearestBucket(buckets: Array<WeatherHour?>, index: Int): WeatherHour? {
    for (d in 1..24) {
        val lo = index - d
        if (lo >= 0 && buckets[lo] != null) return buckets[lo]
        val hi = index + d
        if (hi <= 24 && buckets[hi] != null) return buckets[hi]
    }
    return null
}

private fun interpolateTemp(buckets: Array<WeatherHour?>, index: Int, loFallback: Float, hiFallback: Float): Float {
    var left = index - 1
    while (left >= 0 && buckets[left] == null) left--
    var right = index + 1
    while (right <= 24 && buckets[right] == null) right++
    return when {
        left >= 0 && right <= 24 -> {
            val f = (index - left).toFloat() / (right - left).toFloat()
            lerpF(buckets[left]!!.temperature.toFloat(), buckets[right]!!.temperature.toFloat(), f)
        }
        left >= 0 -> buckets[left]!!.temperature.toFloat()
        right <= 24 -> buckets[right]!!.temperature.toFloat()
        else -> (loFallback + hiFallback) * 0.5f
    }
}

private fun defaultPrecipForCode(code: Int): Int = when (WeatherCodes.kind(code)) {
    WeatherCodes.Kind.THUNDERSTORM -> 88
    WeatherCodes.Kind.RAIN, WeatherCodes.Kind.SHOWERS, WeatherCodes.Kind.SNOW, WeatherCodes.Kind.FREEZING_RAIN -> 74
    WeatherCodes.Kind.DRIZZLE -> 48
    else -> 0
}

private data class AtmosWeights(
    val solar: Float,
    val cloud: Float,
    val precip: Float,
    val storm: Float,
    val snow: Float,
    val icon: DialWeatherIcon
)

private fun atmosphericWeights(kind: WeatherCodes.Kind, isDay: Boolean, precipPct: Int): AtmosWeights = when (kind) {
    WeatherCodes.Kind.CLEAR -> AtmosWeights(
        solar = if (isDay) 1.0f else 0.0f,
        cloud = 0.0f,
        precip = 0.0f,
        storm = 0.0f,
        snow = 0.0f,
        icon = if (isDay) DialWeatherIcon.SUN else DialWeatherIcon.MOON
    )
    WeatherCodes.Kind.PARTLY_CLOUDY -> AtmosWeights(
        solar = if (isDay) 0.68f else 0.0f,
        cloud = 0.44f,
        precip = 0.0f,
        storm = 0.0f,
        snow = 0.0f,
        icon = if (isDay) DialWeatherIcon.PARTLY else DialWeatherIcon.MOON
    )
    WeatherCodes.Kind.CLOUDY -> AtmosWeights(
        solar = if (isDay) 0.14f else 0.0f,
        cloud = 0.88f,
        precip = 0.0f,
        storm = 0.0f,
        snow = 0.0f,
        icon = DialWeatherIcon.CLOUD
    )
    WeatherCodes.Kind.FOG -> AtmosWeights(
        solar = if (isDay) 0.18f else 0.0f,
        cloud = 0.72f,
        precip = 0.0f,
        storm = 0.0f,
        snow = 0.0f,
        icon = DialWeatherIcon.CLOUD
    )
    WeatherCodes.Kind.DRIZZLE -> AtmosWeights(
        solar = 0.0f,
        cloud = 0.68f,
        precip = max(0.46f, precipPct / 100f),
        storm = 0.0f,
        snow = 0.0f,
        icon = DialWeatherIcon.RAIN
    )
    WeatherCodes.Kind.RAIN, WeatherCodes.Kind.SHOWERS -> AtmosWeights(
        solar = 0.0f,
        cloud = 0.84f,
        precip = max(0.78f, precipPct / 100f),
        storm = 0.0f,
        snow = 0.0f,
        icon = DialWeatherIcon.RAIN
    )
    WeatherCodes.Kind.FREEZING_RAIN -> AtmosWeights(
        solar = 0.0f,
        cloud = 0.84f,
        precip = 0.62f,
        storm = 0.0f,
        snow = 0.48f,
        icon = DialWeatherIcon.SNOW
    )
    WeatherCodes.Kind.SNOW -> AtmosWeights(
        solar = 0.0f,
        cloud = 0.74f,
        precip = 0.0f,
        storm = 0.0f,
        snow = max(0.86f, precipPct / 100f),
        icon = DialWeatherIcon.SNOW
    )
    WeatherCodes.Kind.THUNDERSTORM -> AtmosWeights(
        solar = 0.0f,
        cloud = 0.96f,
        precip = 0.92f,
        storm = 0.96f,
        snow = 0.0f,
        icon = DialWeatherIcon.STORM
    )
}

/** Dynamic Material You palette tuned for WCAG AA/AAA across Dark & Light domes and all 24 hours. */
@Immutable
private data class WeatherDialPalette(
    val isDark: Boolean,
    val rimHi: Int,
    val rimLo: Int,
    val rimBase: Int,
    val darkSkyTop: Int,
    val darkSkyMid: Int,
    val darkSkyBot: Int,
    val lightSkyTop: Int,
    val lightSkyMid: Int,
    val lightSkyBot: Int,
    val sunGlow: Int,
    val cloudGlow: Int,
    val rainGlow: Int,
    val stormGlow: Int,
    val snowGlow: Int,
    val darkInkSun: Int,
    val darkInkCloud: Int,
    val darkInkRain: Int,
    val darkInkStorm: Int,
    val darkInkSnow: Int,
    val darkInkNight: Int,
    val lightInkSun: Int,
    val lightInkCloud: Int,
    val lightInkRain: Int,
    val lightInkStorm: Int,
    val lightInkSnow: Int,
    val lightInkNight: Int,
    val lightSunGlyph: Int
)

private fun weatherDialPalette(scheme: ColorScheme): WeatherDialPalette {
    val isDark = scheme.surface.luminance() < 0.5f
    val primaryHct = Hct.fromInt(scheme.primary.toArgb())
    val hue = primaryHct.hue
    val chroma = primaryHct.chroma.coerceIn(16.0, 52.0)

    return WeatherDialPalette(
        isDark = isDark,
        rimHi = if (isDark) Hct.from(hue, chroma * 0.42, 42.0).toInt() else Hct.from(hue, chroma * 0.36, 98.0).toInt(),
        rimLo = if (isDark) Hct.from(hue, chroma * 0.34, 15.0).toInt() else Hct.from(hue, chroma * 0.42, 76.0).toInt(),
        rimBase = if (isDark) Hct.from(hue, chroma * 0.38, 25.0).toInt() else Hct.from(hue, chroma * 0.35, 88.0).toInt(),
        darkSkyTop = Hct.from(hue, chroma * 0.36, 17.0).toInt(),
        darkSkyMid = Hct.from(hue, chroma * 0.30, 12.0).toInt(),
        darkSkyBot = Hct.from(hue, chroma * 0.24, 7.0).toInt(),
        lightSkyTop = Hct.from(218.0, 32.0, 88.0).toInt(),
        lightSkyMid = Hct.from(hue, chroma * 0.16, 94.0).toInt(),
        lightSkyBot = Hct.from(hue, chroma * 0.20, 89.0).toInt(),
        sunGlow = 0xFFFFCA6C.toInt(),
        cloudGlow = Hct.from(hue, chroma * 0.48, 72.0).toInt(),
        rainGlow = 0xFF7EB8FF.toInt(),
        stormGlow = 0xFFA2C4FF.toInt(),
        snowGlow = 0xFFDAE9FF.toInt(),
        darkInkSun = 0xFFF2C882.toInt(),
        darkInkCloud = Hct.from(hue, chroma * 0.55, 84.0).toInt(),
        darkInkRain = 0xFF9AC9FF.toInt(),
        darkInkStorm = 0xFFB8CEFF.toInt(),
        darkInkSnow = 0xFFE6F2FF.toInt(),
        darkInkNight = Hct.from(hue, chroma * 0.48, 86.0).toInt(),
        lightInkSun = 0xFF8C4600.toInt(),
        lightInkCloud = Hct.from(hue, max(28.0, chroma * 0.72), 32.0).toInt(),
        lightInkRain = 0xFF0E4F9E.toInt(),
        lightInkStorm = 0xFF2B3E8C.toInt(),
        lightInkSnow = 0xFF14568C.toInt(),
        lightInkNight = Hct.from(hue, max(28.0, chroma * 0.68), 30.0).toInt(),
        lightSunGlyph = 0xFFA85400.toInt()
    )
}

/**
 * Interactive 24-hour physics & single-source readout state for [WeatherDialCard] and [WeatherDialShapedSlot].
 * Uses a single authoritative `readoutAtNow` boolean so Canvas typography and Compose card chrome stay 100% locked.
 */
private class WeatherDialController(initialNowHour: Float, initialTemp: Int) {
    var nowHour: Float = initialNowHour.coerceIn(0f, 24f)
    var targetHour: Float = nowHour
    var displayHour: Float = nowHour
    var activeHourInt: Int = nowHour.roundToInt().coerceIn(0, 24)
    var readoutAtNow: Boolean = true
    var explicitAnchorLock: Boolean = false

    var hourVel: Float = 0f
    var bezelAngle: Float = 0f
    var bezelVel: Float = 0f
    var turnEnergy: Float = 0f
    var tickPulse: Float = 0f
    var nowBloom: Float = 0f
    var lastCrossedNow: Boolean = true

    var dragging: Boolean = false
    var coasting: Boolean = false
    var coastVelH: Float = 0f
    var inDeadZone: Boolean = false
    var lastMoveMs: Long = 0L

    var parallaxX: Float = 0f
    var parallaxY: Float = 0f
    var windShear: Float = 0f
    var windDrift: Float = 0f
    var clockSec: Float = 1.8f
    // Non-snapshot drawing bookkeeping for AmbientBudget delta tracking (never triggers snapshot self-invalidation!)
    var lastAmbientMs: Float = -1f

    // Smooth atmospheric weight followers
    var wSolar: Float = 0.5f
    var wCloud: Float = 0.2f
    var wPrecip: Float = 0f
    var wStorm: Float = 0f
    var wSnow: Float = 0f
    var atmosInitialized: Boolean = false

    // Spring odometer digits
    var curTemp: Int = initialTemp
    var prevTemp: Int = initialTemp
    var rollDir: Int = 1
    var rollProgress: Float = 1f

    // Compose-observable readout mirror (updated strictly on discrete hour / Now / timeline transitions -> 0 idle recompositions!)
    val uiReadoutVersion = mutableIntStateOf(0)

    // Conflated zero-wakeup physics wake signal (replaces polling delay; 0 idle wakeups, 0 ms wake latency!)
    private val wakeSignal = Channel<Unit>(Channel.CONFLATED)

    // Pre-allocated mutable sample scratchpad for step() (0 allocations at 120 Hz!)
    private val stepSample = MutableDialSample()
    private var lastSyncedTimeline: DialTimeline? = null

    // Fixed-size 60 ms sliding velocity tracker (zero allocations)
    private val velTime = LongArray(8)
    private val velHour = FloatArray(8)
    private var velCount = 0

    // Gesture rubber-band integration accumulator
    private var rawHourAccum = nowHour
    private var prevTouchAng = 0f

    val needsHighRefreshLoop: Boolean
        get() = dragging || coasting ||
            abs(targetHour - displayHour) > 0.004f ||
            abs(hourVel) > 0.015f ||
            rollProgress < 0.995f ||
            tickPulse > 0.015f ||
            turnEnergy > 0.015f ||
            nowBloom > 0.015f

    fun wake() {
        wakeSignal.trySend(Unit)
    }

    suspend fun awaitWake() {
        wakeSignal.receive()
    }

    fun isInNowWindow(hourF: Float): Boolean =
        !explicitAnchorLock && abs(hourF.coerceIn(0f, 24f) - nowHour) < 0.22f

    /** Synchronizes live wall clock and new [DialTimeline] (refresh, city, or °F↔°C change) cleanly from an Effect. */
    fun syncLiveState(newNowHour: Float, timeline: DialTimeline) {
        val clamped = newNowHour.coerceIn(0f, 24f)
        val timelineChanged = lastSyncedTimeline !== timeline
        val clockChanged = abs(clamped - nowHour) >= 0.008f
        if (!timelineChanged && !clockChanged) return

        lastSyncedTimeline = timeline
        if (clockChanged) {
            nowHour = clamped
            if (readoutAtNow && !dragging && !coasting) {
                targetHour = clamped
                displayHour = clamped
                activeHourInt = clamped.roundToInt().coerceIn(0, 24)
            }
        }
        if (timelineChanged || (readoutAtNow && !dragging && !coasting)) {
            snapAtmosphere(timeline)
        }
        uiReadoutVersion.intValue++
    }

    fun snapAtmosphere(timeline: DialTimeline) {
        sampleTimelineInto(timeline, displayHour, readoutAtNow, stepSample)
        wSolar = stepSample.solar
        wCloud = stepSample.cloud
        wPrecip = stepSample.precip
        wStorm = stepSample.storm
        wSnow = stepSample.snow
        curTemp = stepSample.temp.roundToInt()
        prevTemp = curTemp
        rollProgress = 1f
        atmosInitialized = true
    }

    fun snapStatic(timeline: DialTimeline) {
        dragging = false
        coasting = false
        hourVel = 0f
        bezelVel = 0f
        turnEnergy = 0f
        tickPulse = 0f
        nowBloom = 0f
        windShear = 0f
        parallaxX = 0f
        parallaxY = 0f
        displayHour = targetHour.coerceIn(0f, 24f)
        snapAtmosphere(timeline)
        uiReadoutVersion.intValue++
    }

    fun springTo(hour: Float, toNow: Boolean, explicitAnchor: Boolean, staticMode: Boolean, timeline: DialTimeline) {
        val clamped = hour.coerceIn(0f, 24f)
        coasting = false
        dragging = false
        explicitAnchorLock = explicitAnchor
        targetHour = if (toNow) nowHour else clamped
        activeHourInt = targetHour.roundToInt().coerceIn(0, 24)
        readoutAtNow = toNow || (!explicitAnchor && isInNowWindow(targetHour))
        if (toNow) {
            nowBloom = 1f
            // Prevent step() from firing a delayed duplicate onLandNow() haptic when programmatically returning to Now.
            lastCrossedNow = true
        }
        if (staticMode) {
            displayHour = targetHour
            hourVel = 0f
            turnEnergy = 0f
            nowBloom = 0f
            snapAtmosphere(timeline)
        } else {
            wake()
        }
        uiReadoutVersion.intValue++
    }

    fun beginDrag(touchX: Float, touchY: Float, cx: Float, cy: Float, nowMs: Long) {
        dragging = true
        coasting = false
        hourVel = 0f
        explicitAnchorLock = false
        prevTouchAng = atan2(touchY - cy, touchX - cx)
        rawHourAccum = inverseRubberBandHour(displayHour)
        velCount = 0
        recordVelocitySample(displayHour, nowMs)
        lastMoveMs = nowMs
        wake()
    }

    fun updateDrag(
        touchX: Float,
        touchY: Float,
        cx: Float,
        cy: Float,
        dialR: Float,
        nowMs: Long,
        staticMode: Boolean,
        timeline: DialTimeline,
        onDetent: () -> Unit
    ) {
        val dx = touchX - cx
        val dy = touchY - cy
        val dist = hypot(dx, dy)
        val ang = atan2(dy, dx)
        var dAng = ang - prevTouchAng
        if (dAng > PI) dAng -= TAU
        if (dAng < -PI) dAng += TAU
        prevTouchAng = ang

        parallaxX = (dx / max(1f, dialR)).coerceIn(-1f, 1f)
        parallaxY = (dy / max(1f, dialR)).coerceIn(-1f, 1f)

        val deadR = dialR * 0.24f
        if (dist < deadR) {
            inDeadZone = true
            return
        }
        inDeadZone = false
        val gain = smoothstepF(deadR, dialR * 0.52f, dist)
        val rawDeltaH = (dAng / ARC_SPAN) * 24f * gain
        rawHourAccum = (rawHourAccum + rawDeltaH).coerceIn(-2.2f, 26.2f)
        val prevDisplay = displayHour
        displayHour = rubberBandHour(rawHourAccum)

        val dtSec = max(0.004f, (nowMs - lastMoveMs) / 1000f)
        lastMoveMs = nowMs
        val dH = displayHour - prevDisplay
        val dBezel = (dH / 24f) * ARC_SPAN * BEZEL_GAIN
        bezelAngle += dBezel
        bezelVel = dBezel / dtSec
        turnEnergy = max(turnEnergy, min(1f, abs(bezelVel) * 0.14f))

        recordVelocitySample(displayHour, nowMs)

        val clamped = displayHour.coerceIn(0f, 24f)
        val nowWin = isInNowWindow(clamped)
        var dirty = nowWin != readoutAtNow
        if (abs(clamped - activeHourInt) >= 0.58f) {
            activeHourInt = clamped.roundToInt().coerceIn(0, 24)
            targetHour = if (nowWin) nowHour else activeHourInt.toFloat()
            tickPulse = 1f
            onDetent()
            dirty = true
        } else if (dirty) {
            targetHour = if (nowWin) nowHour else activeHourInt.toFloat()
        }
        if (staticMode) {
            readoutAtNow = nowWin
            snapAtmosphere(timeline)
        }
        if (dirty) {
            readoutAtNow = nowWin
            uiReadoutVersion.intValue++
        }
    }

    fun endDrag(cancelled: Boolean, nowMs: Long, staticMode: Boolean, timeline: DialTimeline) {
        if (!dragging) return
        dragging = false
        inDeadZone = false
        val velH = if (cancelled) 0f else computeDragVelocity(nowMs)
        if (!staticMode && !cancelled && abs(velH) > 2.4f && displayHour in 0.05f..23.95f) {
            coasting = true
            coastVelH = velH.coerceIn(-24f, 24f)
            wake()
            return
        }
        settleTargetAfterMotion(carryVel = 0f, staticMode = staticMode, timeline = timeline)
    }

    private fun settleTargetAfterMotion(carryVel: Float, staticMode: Boolean, timeline: DialTimeline) {
        coasting = false
        hourVel = carryVel
        val clamped = displayHour.coerceIn(0f, 24f)
        val snapNow = abs(clamped - nowHour) < 0.45f
        explicitAnchorLock = false
        readoutAtNow = snapNow
        if (snapNow) {
            targetHour = nowHour
            activeHourInt = nowHour.roundToInt().coerceIn(0, 24)
            nowBloom = 1f
        } else {
            activeHourInt = clamped.roundToInt().coerceIn(0, 24)
            targetHour = activeHourInt.toFloat()
        }
        if (staticMode) {
            displayHour = targetHour
            hourVel = 0f
            turnEnergy = 0f
            nowBloom = 0f
            snapAtmosphere(timeline)
        } else {
            wake()
        }
        uiReadoutVersion.intValue++
    }

    fun step(dt: Float, nowMs: Long, timeline: DialTimeline, onDetent: () -> Unit, onLandNow: () -> Unit) {
        if (!atmosInitialized) snapAtmosphere(timeline)
        clockSec = (clockSec + dt) % AMBIENT_PERIOD_SEC

        if (coasting) {
            val prev = displayHour
            displayHour = (displayHour + coastVelH * dt).coerceIn(-0.35f, 24.35f)
            val dH = displayHour - prev
            val dAng = (dH / 24f) * ARC_SPAN * BEZEL_GAIN
            bezelAngle += dAng
            bezelVel = dAng / max(0.004f, dt)
            turnEnergy = max(turnEnergy, min(1f, abs(coastVelH) * 0.08f))
            coastVelH *= exp(-dt * 4.5f)

            val clamped = displayHour.coerceIn(0f, 24f)
            val nowWin = isInNowWindow(clamped)
            var dirty = nowWin != readoutAtNow
            if (abs(clamped - activeHourInt) >= 0.58f) {
                activeHourInt = clamped.roundToInt().coerceIn(0, 24)
                targetHour = if (nowWin) nowHour else activeHourInt.toFloat()
                tickPulse = 1f
                onDetent()
                dirty = true
            } else if (dirty) {
                targetHour = if (nowWin) nowHour else activeHourInt.toFloat()
            }
            if (dirty) {
                readoutAtNow = nowWin
                uiReadoutVersion.intValue++
            }
            if (displayHour <= 0f || displayHour >= 24f || abs(coastVelH) < 0.85f) {
                val carry = coastVelH * 0.45f
                val wasNow = readoutAtNow
                settleTargetAfterMotion(carry, staticMode = false, timeline = timeline)
                if (readoutAtNow && !wasNow) onLandNow()
            }
        } else if (!dragging) {
            // Unified 2-substep semi-implicit Euler spring (omega = 16, zeta = 0.86)
            val omega = 16.0f
            val zeta = 0.86f
            val h = dt * 0.5f
            val prev = displayHour
            repeat(2) {
                val accel = (targetHour - displayHour) * (omega * omega) - hourVel * (2f * zeta * omega)
                hourVel += accel * h
                displayHour += hourVel * h
            }
            if (abs(targetHour - displayHour) < 0.003f && abs(hourVel) < 0.01f) {
                displayHour = targetHour
                hourVel = 0f
            }
            val dH = displayHour - prev
            val dAng = (dH / 24f) * ARC_SPAN * BEZEL_GAIN
            bezelAngle += dAng
            val smoothK = exp(-dt * 10f)
            bezelVel = bezelVel * smoothK + (dAng / max(0.004f, dt)) * (1f - smoothK)
            parallaxX *= exp(-dt * 7.0f)
            parallaxY *= exp(-dt * 7.0f)
        } else if (inDeadZone || (nowMs - lastMoveMs > 32L)) {
            bezelVel *= exp(-dt * 14f)
        }

        val targetWind = (bezelVel * 0.20f).coerceIn(-1f, 1f)
        windShear += (targetWind - windShear) * min(1f, dt * 6.5f)
        windDrift += windShear * dt * 0.55f

        sampleTimelineInto(timeline, displayHour, readoutAtNow, stepSample)
        val blend = min(1f, dt * 5.8f)
        wSolar += (stepSample.solar - wSolar) * blend
        wCloud += (stepSample.cloud - wCloud) * blend
        wPrecip += (stepSample.precip - wPrecip) * blend
        wStorm += (stepSample.storm - wStorm) * blend
        wSnow += (stepSample.snow - wSnow) * blend

        val clampedH = displayHour.coerceIn(0f, 24f)
        val nearNow = abs(clampedH - nowHour) < 0.16f
        // Gate the Now-crossing landing haptic strictly to live manual motion (drag or coast); programmatic
        // returns and settle snaps already emit their single tactile confirmation up front (zero double-buzz!).
        if (nearNow && !lastCrossedNow && (dragging || coasting)) {
            nowBloom = 1f
            tickPulse = max(tickPulse, 1f)
            onLandNow()
        }
        lastCrossedNow = nearNow

        val roundedTemp = stepSample.temp.roundToInt()
        if (roundedTemp != curTemp) {
            prevTemp = curTemp
            curTemp = roundedTemp
            rollDir = if (roundedTemp > prevTemp) 1 else -1
            rollProgress = if (rollProgress < 0.5f) 0.25f else 0f
        }
        if (rollProgress < 1f) {
            rollProgress = min(1f, rollProgress + dt * 6.8f)
        }

        tickPulse *= exp(-dt * 11.5f)
        turnEnergy *= exp(-dt * 3.4f)
        nowBloom *= exp(-dt * 3.8f)
    }

    private fun recordVelocitySample(hour: Float, nowMs: Long) {
        if (velCount < velTime.size) {
            velTime[velCount] = nowMs
            velHour[velCount] = hour
            velCount++
        } else {
            for (i in 1 until velTime.size) {
                velTime[i - 1] = velTime[i]
                velHour[i - 1] = velHour[i]
            }
            velTime[velTime.lastIndex] = nowMs
            velHour[velHour.lastIndex] = hour
        }
    }

    private fun computeDragVelocity(nowMs: Long): Float {
        if (velCount < 2) return 0f
        var oldestIdx = velCount - 1
        while (oldestIdx > 0 && nowMs - velTime[oldestIdx - 1] <= 65L) {
            oldestIdx--
        }
        val dtSec = (velTime[velCount - 1] - velTime[oldestIdx]) / 1000f
        if (dtSec < 0.008f) return 0f
        return (velHour[velCount - 1] - velHour[oldestIdx]) / dtSec
    }

    private fun rubberBandHour(raw: Float): Float = when {
        raw < 0f -> -0.55f * tanh((-raw) / 1.15f)
        raw > 24f -> 24f + 0.55f * tanh((raw - 24f) / 1.15f)
        else -> raw
    }

    private fun inverseRubberBandHour(disp: Float): Float = when {
        disp < 0f -> -1.15f * atanhF((-disp / 0.55f).coerceIn(0f, 0.96f))
        disp > 24f -> 24f + 1.15f * atanhF(((disp - 24f) / 0.55f).coerceIn(0f, 0.96f))
        else -> disp
    }
}

private class MutableDialSample {
    var temp: Float = 0f
    var feels: Float = 0f
    var solar: Float = 0f
    var cloud: Float = 0f
    var precip: Float = 0f
    var storm: Float = 0f
    var snow: Float = 0f
    var nearestIndex: Int = 0
}

private fun sampleTimelineInto(timeline: DialTimeline, hourF: Float, atNow: Boolean, out: MutableDialSample) {
    val c = hourF.coerceIn(0f, 24f)
    val i0 = floor(c).toInt().coerceIn(0, 24)
    val i1 = min(24, i0 + 1)
    val frac = c - i0
    val a = timeline.slots[i0]
    val b = timeline.slots[i1]
    val baseTemp = lerpF(a.temp, b.temp, frac)
    val baseFeels = lerpF(a.feels, b.feels, frac)
    out.temp = if (atNow) timeline.nowTemp else baseTemp
    out.feels = if (atNow) timeline.nowFeels else baseFeels
    out.solar = lerpF(a.solar, b.solar, frac)
    out.cloud = lerpF(a.cloud, b.cloud, frac)
    out.precip = lerpF(a.precip, b.precip, frac)
    out.storm = lerpF(a.storm, b.storm, frac)
    out.snow = lerpF(a.snow, b.snow, frac)
    out.nearestIndex = c.roundToInt().coerceIn(0, 24)
}

/**
 * Full Material 3 Expressive 24-Hour Weather Dial card (`CardForm.CARD` / `CardMode.NATURAL`).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WeatherDialCard(
    report: WeatherReport,
    editing: Boolean,
    onOpenWeather: () -> Unit,
    modifier: Modifier = Modifier,
    onEditDiscover: (() -> Unit)? = null
) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val is24 = rememberIs24HourFormat()
    val readNow = LocalTodayNow.current ?: { System.currentTimeMillis() }

    val timeline = remember(report) { buildDialTimeline(report) }
    val initialNowHour = remember { currentHourInZone(readNow(), timeline.zone) }
    val controller = remember { WeatherDialController(initialNowHour, timeline.nowTemp.roundToInt()) }
    val liveNowMs = readNow()
    LaunchedEffect(timeline, liveNowMs) {
        controller.syncLiveState(currentHourInZone(liveNowMs, timeline.zone), timeline)
    }

    val palette = remember(scheme) { weatherDialPalette(scheme) }
    val animationsEnabled by rememberAnimationsEnabled()
    val powerSave by rememberPowerSaveMode()
    val rawThermal by ADPFThermalManager.sharedRawThermalThrottleLevel.collectAsStateWithLifecycle()
    val staticMode = !animationsEnabled || rawThermal >= ADPFThermalManager.ThermalThrottleLevel.SEVERE
    val lowPower = powerSave || rawThermal >= ADPFThermalManager.ThermalThrottleLevel.MODERATE

    // Read discrete readout version so card metadata updates ONLY on hour / Now changes (0 per-frame recompositions!).
    val readoutTick = controller.uiReadoutVersion.intValue
    @Suppress("UNUSED_EXPRESSION")
    readoutTick

    val atNow = controller.readoutAtNow
    val activeHour = controller.activeHourInt.coerceIn(0, 24)
    val slot = timeline.slots[activeHour]
    val skyDesc = if (atNow) WeatherCodes.describe(timeline.nowCode) else WeatherCodes.describe(slot.code)
    val feelsInt = (if (atNow) timeline.nowFeels else slot.feels).roundToInt()
    val nowTimeText = remember(controller.nowHour, is24, locale) {
        formatExactHour(controller.nowHour, is24, locale)
    }
    val pillText = if (atNow) {
        "Now · $nowTimeText"
    } else if (activeHour == 24) {
        if (is24) "24:00 · Next" else "12 AM · Next"
    } else {
        formatShortHour(activeHour, is24, locale)
    }

    val sunEventText = remember(timeline.sunriseInstant, timeline.sunsetInstant, controller.nowHour, is24, locale) {
        val fmt = DateTimeFormatter.ofPattern(if (is24) "HH:mm" else "h:mm a", locale)
        val showSunrise = controller.nowHour < timeline.sunriseHour || controller.nowHour >= timeline.sunsetHour
        val instant = if (showSunrise) timeline.sunriseInstant else timeline.sunsetInstant
        val label = if (showSunrise) "Sunrise" else "Sunset"
        instant?.atZone(timeline.zone)?.let { "$label ${it.format(fmt)}" }
    }
    val secondaryMeta = if (atNow) {
        if (sunEventText != null) "Feels $feelsInt° · $sunEventText" else "Feels $feelsInt°"
    } else {
        val precipStr = if (slot.precipPct >= 20) {
            val kind = if (slot.snow > slot.precip) "Snow" else "Rain"
            " · $kind ${slot.precipPct}%"
        } else {
            ""
        }
        "Feels $feelsInt°$precipStr"
    }

    val anchors = remember(is24) {
        if (is24) listOf(0 to "00", 6 to "06", 12 to "12", 18 to "18", 24 to "24")
        else listOf(0 to "12a", 6 to "6a", 12 to "12p", 18 to "6p", 24 to "12a+")
    }
    val nowAnchorIndex = remember(controller.nowHour) {
        when {
            controller.nowHour < 6f -> 0
            controller.nowHour < 12f -> 1
            controller.nowHour < 18f -> 2
            else -> 3
        }
    }

    val view = LocalView.current
    val haptic: () -> Unit = remember(context, view) {
        { PixelHapticEngine.get(context).performFanPass(view) }
    }
    val confirmHaptic: () -> Unit = remember(context, view) {
        { PixelHapticEngine.get(context).performFanLand(view) }
    }

    val spokenTemp = if (atNow) timeline.nowTemp.roundToInt() else slot.temp.roundToInt()
    val a11yPrecip = if (!atNow && slot.precipPct >= 20) {
        val kind = if (slot.snow > slot.precip) "Snow" else "Rain"
        ", $kind ${slot.precipPct} percent"
    } else ""
    val a11ySummary = "$pillText, ${timeline.placeName}, $spokenTemp degrees, $skyDesc$a11yPrecip, High ${timeline.high}, Low ${timeline.low}"

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(scheme.surfaceContainer.copy(alpha = CARD_ALPHA))
            .semantics {
                contentDescription = "Weather dial"
                stateDescription = a11ySummary
                if (!editing) {
                    val actions = ArrayList<CustomAccessibilityAction>(5)
                    actions.add(CustomAccessibilityAction("Next hour") {
                        val next = (controller.activeHourInt + 1).coerceAtMost(24)
                        controller.springTo(next.toFloat(), toNow = false, explicitAnchor = true, staticMode = staticMode, timeline = timeline)
                        haptic()
                        true
                    })
                    actions.add(CustomAccessibilityAction("Previous hour") {
                        val prev = (controller.activeHourInt - 1).coerceAtLeast(0)
                        controller.springTo(prev.toFloat(), toNow = false, explicitAnchor = true, staticMode = staticMode, timeline = timeline)
                        haptic()
                        true
                    })
                    actions.add(CustomAccessibilityAction("Return to now") {
                        controller.springTo(controller.nowHour, toNow = true, explicitAnchor = false, staticMode = staticMode, timeline = timeline)
                        confirmHaptic()
                        true
                    })
                    actions.add(CustomAccessibilityAction("Open weather") {
                        onOpenWeather()
                        true
                    })
                    if (onEditDiscover != null) {
                        actions.add(CustomAccessibilityAction("Edit Discover") {
                            onEditDiscover()
                            true
                        })
                    }
                    customActions = actions
                }
            }
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            WeatherDialCanvas(
                timeline = timeline,
                controller = controller,
                palette = palette,
                standalone = false,
                is24Hour = is24,
                locale = locale,
                editing = editing,
                staticMode = staticMode,
                lowPower = lowPower,
                onDetent = haptic,
                onLandNow = confirmHaptic,
                onTapAtNow = onOpenWeather,
                modifier = Modifier.size(118.dp)
            )

            Column(
                modifier = Modifier
                    .weight(1f)
                    .then(
                        if (!editing) {
                            Modifier.bouncyClickable(
                                shape = RoundedCornerShape(14.dp),
                                onClickLabel = "Open weather",
                                onClick = onOpenWeather
                            )
                        } else Modifier
                    )
                    .padding(vertical = 2.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                // Wrapping top pill row handles narrow 360dp / 1.3x font scale cleanly
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(if (atNow) scheme.primaryContainer else scheme.secondaryContainer)
                            .then(
                                if (!editing) {
                                    Modifier.bouncyClickable(
                                        shape = CircleShape,
                                        role = Role.Button,
                                        onClickLabel = if (atNow) "Open weather" else "Return to now",
                                        onClick = {
                                            if (atNow) {
                                                onOpenWeather()
                                            } else {
                                                // bouncyClickable already provides tactile click haptic (avoid double/triple buzz).
                                                controller.springTo(controller.nowHour, toNow = true, explicitAnchor = false, staticMode = staticMode, timeline = timeline)
                                            }
                                        }
                                    )
                                } else Modifier
                            )
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(if (atNow) scheme.primary else scheme.secondary)
                        )
                        Text(
                            text = pillText,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (atNow) scheme.onPrimaryContainer else scheme.onSecondaryContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Spacer(Modifier.height(2.dp))
                Text(
                    text = timeline.placeName,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = skyDesc,
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = secondaryMeta,
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // Chronological 24-hour anchor rail [12a | 6a | 12p | 6p | 12a+] with honest now-pip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(scheme.surfaceContainerHigh.copy(alpha = 0.78f))
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            anchors.forEachIndexed { idx, (anchorHour, label) ->
                val isSelected = !atNow && activeHour == anchorHour
                val showNowPip = atNow && idx == nowAnchorIndex
                val spokenAnchor = when {
                    is24 -> when (anchorHour) {
                        24 -> "24:00 next day"
                        else -> String.format(java.util.Locale.US, "%02d:00", anchorHour)
                    }
                    else -> when (anchorHour) {
                        0 -> "12 AM"
                        6 -> "6 AM"
                        12 -> "12 PM"
                        18 -> "6 PM"
                        else -> "12 AM next day"
                    }
                }
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 34.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (isSelected) scheme.primaryContainer else Color.Transparent)
                        .then(
                            if (!editing) {
                                Modifier.bouncyClickable(
                                    shape = RoundedCornerShape(12.dp),
                                    role = Role.Button,
                                    onClickLabel = "Jump to $spokenAnchor",
                                    onClick = {
                                        // bouncyClickable already provides tactile click haptic (avoid double buzz).
                                        controller.springTo(
                                            hour = anchorHour.toFloat(),
                                            toNow = false,
                                            explicitAnchor = true,
                                            staticMode = staticMode,
                                            timeline = timeline
                                        )
                                    }
                                )
                            } else Modifier
                        )
                        .semantics {
                            contentDescription = spokenAnchor
                            selected = isSelected
                        }
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    if (showNowPip) {
                        Box(
                            modifier = Modifier
                                .size(5.dp)
                                .clip(CircleShape)
                                .background(scheme.primary)
                        )
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (isSelected || showNowPip) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (isSelected) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
                        maxLines = 1,
                        modifier = Modifier.clearAndSetSemantics {}
                    )
                }
            }
        }
    }
}

/**
 * Pure Circle / Material-Shape interactive 24-Hour Weather Dial (`CardForm.SHAPE` & narrowed compact cards).
 * Clips cleanly to the card's active Material shape outline while preserving full rotary scrubbing.
 */
@Composable
internal fun WeatherDialShapedContent(
    report: WeatherReport,
    outlineShape: Shape,
    editing: Boolean,
    onOpenWeather: () -> Unit,
    modifier: Modifier = Modifier,
    onEditDiscover: (() -> Unit)? = null
) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val is24 = rememberIs24HourFormat()
    val readNow = LocalTodayNow.current ?: { System.currentTimeMillis() }

    val timeline = remember(report) { buildDialTimeline(report) }
    val initialNowHour = remember { currentHourInZone(readNow(), timeline.zone) }
    val controller = remember { WeatherDialController(initialNowHour, timeline.nowTemp.roundToInt()) }
    val liveNowMs = readNow()
    LaunchedEffect(timeline, liveNowMs) {
        controller.syncLiveState(currentHourInZone(liveNowMs, timeline.zone), timeline)
    }

    val palette = remember(scheme) { weatherDialPalette(scheme) }
    val animationsEnabled by rememberAnimationsEnabled()
    val powerSave by rememberPowerSaveMode()
    val rawThermal by ADPFThermalManager.sharedRawThermalThrottleLevel.collectAsStateWithLifecycle()
    val staticMode = !animationsEnabled || rawThermal >= ADPFThermalManager.ThermalThrottleLevel.SEVERE
    val lowPower = powerSave || rawThermal >= ADPFThermalManager.ThermalThrottleLevel.MODERATE

    val view = LocalView.current
    val haptic: () -> Unit = remember(context, view) {
        { PixelHapticEngine.get(context).performFanPass(view) }
    }
    val confirmHaptic: () -> Unit = remember(context, view) {
        { PixelHapticEngine.get(context).performFanLand(view) }
    }

    val readoutTick = controller.uiReadoutVersion.intValue
    @Suppress("UNUSED_EXPRESSION")
    readoutTick
    val atNow = controller.readoutAtNow
    val activeHour = controller.activeHourInt.coerceIn(0, 24)
    val slot = timeline.slots[activeHour]
    val tempVal = (if (atNow) timeline.nowTemp else slot.temp).roundToInt()
    val desc = if (atNow) WeatherCodes.describe(timeline.nowCode) else WeatherCodes.describe(slot.code)
    val spokenTime = if (atNow) {
        "Now, ${formatExactHour(controller.nowHour, is24, locale)}"
    } else if (activeHour == 24) {
        if (is24) "24:00 next day" else "12 AM next day"
    } else {
        formatShortHour(activeHour, is24, locale)
    }
    val spokenPrecip = if (!atNow && slot.precipPct >= 20) {
        val kind = if (slot.snow > slot.precip) "Snow" else "Rain"
        ", $kind ${slot.precipPct} percent"
    } else ""

    Box(
        modifier = modifier
            .fillMaxSize()
            .clip(outlineShape)
            .background(scheme.surfaceContainer.copy(alpha = CARD_ALPHA))
            .semantics {
                contentDescription = "Weather dial"
                stateDescription = "$spokenTime, ${timeline.placeName}, $tempVal degrees, $desc$spokenPrecip"
                if (!editing) {
                    val actions = ArrayList<CustomAccessibilityAction>(5)
                    actions.add(CustomAccessibilityAction("Next hour") {
                        val next = (controller.activeHourInt + 1).coerceAtMost(24)
                        controller.springTo(next.toFloat(), toNow = false, explicitAnchor = true, staticMode = staticMode, timeline = timeline)
                        haptic()
                        true
                    })
                    actions.add(CustomAccessibilityAction("Previous hour") {
                        val prev = (controller.activeHourInt - 1).coerceAtLeast(0)
                        controller.springTo(prev.toFloat(), toNow = false, explicitAnchor = true, staticMode = staticMode, timeline = timeline)
                        haptic()
                        true
                    })
                    actions.add(CustomAccessibilityAction("Return to now") {
                        controller.springTo(controller.nowHour, toNow = true, explicitAnchor = false, staticMode = staticMode, timeline = timeline)
                        confirmHaptic()
                        true
                    })
                    actions.add(CustomAccessibilityAction("Open weather") {
                        onOpenWeather()
                        true
                    })
                    if (onEditDiscover != null) {
                        actions.add(CustomAccessibilityAction("Edit Discover") {
                            onEditDiscover()
                            true
                        })
                    }
                    customActions = actions
                }
            },
        contentAlignment = Alignment.Center
    ) {
        WeatherDialCanvas(
            timeline = timeline,
            controller = controller,
            palette = palette,
            standalone = true,
            is24Hour = is24,
            locale = locale,
            editing = editing,
            staticMode = staticMode,
            lowPower = lowPower,
            onDetent = haptic,
            onLandNow = confirmHaptic,
            onTapAtNow = onOpenWeather,
            modifier = Modifier.fillMaxSize().padding(4.dp)
        )
    }
}

@Composable
private fun WeatherDialCanvas(
    timeline: DialTimeline,
    controller: WeatherDialController,
    palette: WeatherDialPalette,
    standalone: Boolean,
    is24Hour: Boolean,
    locale: Locale,
    editing: Boolean,
    staticMode: Boolean,
    lowPower: Boolean,
    onDetent: () -> Unit,
    onLandNow: () -> Unit,
    onTapAtNow: () -> Unit,
    modifier: Modifier = Modifier
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current
    val view = LocalView.current
    val density = LocalDensity.current
    val containerSize = LocalWindowInfo.current.containerSize
    val overlayLock = LocalOverlayGestureLock.current

    var onScreen by remember { mutableStateOf(false) }
    val renderer = remember(context) { WeatherDialRenderer(CardType.typeface(context)) }
    val frameTick = remember { mutableIntStateOf(0) }
    val latestTimeline by rememberUpdatedState(timeline)
    val latestDetent by rememberUpdatedState(onDetent)
    val latestLandNow by rememberUpdatedState(onLandNow)
    val latestTapAtNow by rememberUpdatedState(onTapAtNow)

    DisposableEffect(Unit) {
        // Drop bitmap references without calling Bitmap.recycle() so RenderThread never reads a recycled bitmap.
        onDispose { renderer.clearReferences() }
    }

    // Shared 60 Hz AmbientBudget clock for idle living skies (yields automatically in Edit Mode, Private Cover, Battery Saver, or off-screen!)
    val ambientLoop = rememberAmbientTime(wants = !staticMode && !lowPower && !editing, onScreen = onScreen)

    // Active 120 Hz (or 30 Hz low-power) physics loop sleeps with ZERO idle wakeups via Conflated Channel until touched/tapped!
    LaunchedEffect(staticMode, lowPower, editing, lifecycleOwner, onScreen) {
        if (staticMode || editing) {
            controller.snapStatic(latestTimeline)
            frameTick.intValue++
            return@LaunchedEffect
        }
        if (!onScreen) return@LaunchedEffect
        val act = view.context.findActivity()
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var pacing: WindowFramePacing.PacingHandle? = null
            try {
                var lastNanos = 0L
                val minStepNanos = if (lowPower) 29_000_000L else 0L
                while (isActive) {
                    if (!controller.needsHighRefreshLoop) {
                        if (pacing != null) {
                            pacing.release()
                            pacing = null
                        }
                        lastNanos = 0L
                        // Suspend cleanly with 0 wakeups/sec until drag, coast, or anchor spring wakes us!
                        controller.awaitWake()
                        continue
                    }
                    if (pacing == null && !lowPower) {
                        pacing = WindowFramePacing.acquireHighRefreshRate(act)
                    }
                    if (lowPower && lastNanos != 0L) delay(28L)
                    withFrameNanos { frameNanos ->
                        if (lastNanos == 0L) {
                            lastNanos = frameNanos
                        } else if (frameNanos - lastNanos >= minStepNanos) {
                            val dt = ((frameNanos - lastNanos) * 1e-9f).coerceIn(0.001f, 0.05f)
                            lastNanos = frameNanos
                            controller.step(
                                dt = dt,
                                nowMs = SystemClock.uptimeMillis(),
                                timeline = latestTimeline,
                                onDetent = latestDetent,
                                onLandNow = latestLandNow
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

    // Gesture handling: complete bypass in Edit Mode / Private Cover; immediate Initial overlay lock so -1 swipe-back
    // never steals leftward turns, paired with dead-center & tangential-vs-vertical scroll yield to Discover!
    val gestureMod = if (editing) {
        Modifier
    } else {
        Modifier.pointerInput(staticMode, overlayLock) {
            val slop = viewConfiguration.touchSlop
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                val cx = size.width * 0.5f
                val cy = size.height * 0.5f
                val dialR = min(size.width, size.height) * 0.5f
                val downDx = down.position.x - cx
                val downDy = down.position.y - cy
                val downDist = hypot(downDx, downDy)
                if (downDist > dialR * 1.06f) return@awaitEachGesture

                // Acquire overlay scrubber lock immediately on ACTION_DOWN (matching WeatherAhead & NowPlaying)
                // so DiscoverOverlayService.onInterceptTouchEvent never steals leftward dial turns!
                var lockedOverlay = true
                overlayLock?.acquireScrubber()
                var claimedTurn = false
                var exceededSlop = false
                var cancelled = false
                var releaseChange: androidx.compose.ui.input.pointer.PointerInputChange? = null

                try {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Main)
                        val change = event.changes.firstOrNull { it.id == down.id }
                        if (change == null || !change.pressed) {
                            cancelled = change == null || change.isConsumed || down.isConsumed
                            releaseChange = change
                            break
                        }
                        if (change.isConsumed && !claimedTurn) {
                            cancelled = true
                            break
                        }
                        val moveX = change.position.x - down.position.x
                        val moveY = change.position.y - down.position.y
                        val movedDist = hypot(moveX, moveY)

                        if (!claimedTurn) {
                            if (movedDist < slop) continue
                            exceededSlop = true
                            // Yield cleanly to Discover vertical scroll & PullToRefresh when starting inside the
                            // non-rotatable dead center with a vertical swipe, or dragging vertically on left/right sides.
                            val verticalInDeadCenter = downDist < dialR * 0.30f && abs(moveY) > abs(moveX)
                            val len = max(1f, downDist)
                            val tx = -downDy / len
                            val ty = downDx / len
                            val tangentialMag = abs(moveX * tx + moveY * ty)
                            val radialOrVert = abs(moveY)
                            val mostlyVerticalSideScroll = abs(downDy) < dialR * 0.42f &&
                                abs(moveY) > abs(moveX) * 1.65f &&
                                abs(downDx) > dialR * 0.55f
                            if (verticalInDeadCenter || mostlyVerticalSideScroll ||
                                (tangentialMag < movedDist * 0.36f && radialOrVert > abs(moveX) * 1.4f)
                            ) {
                                // Release overlay lock early and yield cleanly to Discover vertical scroll.
                                overlayLock?.releaseScrubber()
                                lockedOverlay = false
                                return@awaitEachGesture
                            }
                            claimedTurn = true
                            controller.beginDrag(down.position.x, down.position.y, cx, cy, SystemClock.uptimeMillis())
                            controller.updateDrag(
                                touchX = change.position.x,
                                touchY = change.position.y,
                                cx = cx,
                                cy = cy,
                                dialR = dialR,
                                nowMs = SystemClock.uptimeMillis(),
                                staticMode = staticMode,
                                timeline = latestTimeline,
                                onDetent = latestDetent
                            )
                            frameTick.intValue++
                            change.consume()
                        } else {
                            controller.updateDrag(
                                touchX = change.position.x,
                                touchY = change.position.y,
                                cx = cx,
                                cy = cy,
                                dialR = dialR,
                                nowMs = SystemClock.uptimeMillis(),
                                staticMode = staticMode,
                                timeline = latestTimeline,
                                onDetent = latestDetent
                            )
                            frameTick.intValue++
                            change.consume()
                        }
                    }

                    if (claimedTurn) {
                        controller.endDrag(cancelled = cancelled, nowMs = SystemClock.uptimeMillis(), staticMode = staticMode, timeline = latestTimeline)
                        frameTick.intValue++
                    } else if (!exceededSlop && !cancelled) {
                        releaseChange?.consume()
                        // Clean tap on dial: spring back to Now when scrubbed, or open Weather when already at Now.
                        if (!controller.readoutAtNow) {
                            controller.springTo(controller.nowHour, toNow = true, explicitAnchor = false, staticMode = staticMode, timeline = latestTimeline)
                            latestLandNow()
                            frameTick.intValue++
                        } else {
                            latestTapAtNow()
                        }
                    }
                } finally {
                    if (claimedTurn && controller.dragging) {
                        controller.endDrag(cancelled = true, nowMs = SystemClock.uptimeMillis(), staticMode = staticMode, timeline = latestTimeline)
                    }
                    if (lockedOverlay) overlayLock?.releaseScrubber()
                }
            }
        }
    }

    Canvas(
        modifier = modifier
            .aspectRatio(1f)
            .onGloballyPositioned { coords ->
                val vis = coords.isInViewport(containerSize)
                if (onScreen != vis) onScreen = vis
            }
            .then(gestureMod)
    ) {
        // Read active physics tick AND discrete readout version strictly inside DrawScope (0 recompositions/frame;
        // ensures staticMode anchor/pill/TalkBack/refresh changes always redraw immediately!).
        val activeTick = frameTick.intValue
        val readoutDrawTick = controller.uiReadoutVersion.intValue
        @Suppress("UNUSED_EXPRESSION")
        activeTick
        @Suppress("UNUSED_EXPRESSION")
        readoutDrawTick
        if (ambientLoop != null && !controller.needsHighRefreshLoop) {
            val nowAmbientMs = ambientLoop()
            val prevAmbientMs = controller.lastAmbientMs
            if (prevAmbientMs >= 0f) {
                var deltaMs = nowAmbientMs - prevAmbientMs
                if (deltaMs < 0f) deltaMs += AMBIENT_PERIOD_MS.toFloat()
                if (deltaMs in 0f..120f) {
                    controller.clockSec = (controller.clockSec + deltaMs * 0.001f) % AMBIENT_PERIOD_SEC
                }
            }
            controller.lastAmbientMs = nowAmbientMs
        } else {
            controller.lastAmbientMs = -1f
        }
        if (size.width <= 4f || size.height <= 4f) return@Canvas
        drawIntoCanvas { canvas ->
            renderer.draw(
                canvas = canvas.nativeCanvas,
                width = size.width,
                height = size.height,
                timeline = timeline,
                controller = controller,
                palette = palette,
                dpPx = density.density,
                standalone = standalone,
                is24Hour = is24Hour,
                locale = locale,
                staticMode = staticMode
            )
        }
    }
}

/**
 * Zero-allocation native-Canvas renderer for the 24-Hour Material You Weather Dial.
 * Caches pre-baked seamless outer-shoulder glass (`shBitmap`), snow bokeh sprites, quantized cumulus sprite,
 * thermal `SweepGradient`, and lens vignette (`rimDepth`) strictly per `(size, palette, timeline)` change.
 */
private class WeatherDialRenderer(baseTypeface: Typeface) {
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = baseTypeface
        fontVariationSettings = "'wght' 500, 'wdth' 100, 'slnt' 0, 'GRAD' 0, 'ROND' 0"
    }
    private val numPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = baseTypeface
        fontVariationSettings = "'wght' 400, 'wdth' 100, 'slnt' 0, 'GRAD' 0, 'ROND' 0"
        fontFeatureSettings = "tnum"
    }
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val clipPath = AndroidPath()
    private val starPath = AndroidPath()
    private val ovalRect = RectF()
    private val shaderMatrix = Matrix()
    private val drawSample = MutableDialSample()

    // Immutable per-palette cumulus sprites (never mutated in-place, never explicitly recycled -> RenderThread-safe!)
    private var cloudDarkCalm: Bitmap? = null
    private var cloudLightCalm: Bitmap? = null
    private var cloudDarkStorm: Bitmap? = null
    private var cloudLightStorm: Bitmap? = null
    private var cloudStormFlash: Bitmap? = null

    // Per-size & per-palette/timeline cached optical assets
    private var cachedCx: Float = Float.NaN
    private var cachedCy: Float = Float.NaN
    private var cachedR: Float = Float.NaN
    private var cachedPalette: WeatherDialPalette? = null
    private var cachedMinTemp: Float = Float.NaN
    private var cachedMaxTemp: Float = Float.NaN
    private var cachedUnit: TemperatureUnit? = null
    private var cachedTimelineRef: DialTimeline? = null

    private var rimSweepGrad: SweepGradient? = null
    private var rimDepthGrad: RadialGradient? = null
    private var thermalArcGrad: SweepGradient? = null
    private var lightSkyGrad: LinearGradient? = null
    private var darkSkyGrad: LinearGradient? = null
    private var shBitmap: Bitmap? = null

    // Zero-alloc unit gradient cache (transformed via Canvas translate/scale + Paint.alpha)
    private val dawnUnitGrad = makeUnitRadial(0xFFFFB878.toInt())
    private val duskUnitGrad = makeUnitRadial(0xFFFF8866.toInt())
    private val sunBeamUnitGrad = LinearGradient(
        0f, 0f, 1f, 0f,
        0xFFFFF2CC.toInt(), AndroidColor.TRANSPARENT,
        Shader.TileMode.CLAMP
    )
    private val darkCaptionScrimGrad = makeUnitRadial(0xFF120C1C.toInt())
    private val stormCaptionScrimGrad = makeUnitRadial(0xFF0E1220.toInt())
    private val snowFloorUnitGrad = makeUnitRadial(AndroidColor.WHITE)

    private var sunCoronaDarkUnit: RadialGradient? = null
    private var sunCoronaLightUnit: RadialGradient? = null
    private var lightningFlashUnit: RadialGradient? = null
    private var glowSunUnit: RadialGradient? = null
    private var glowCloudUnit: RadialGradient? = null
    private var glowRainUnit: RadialGradient? = null
    private var glowStormUnit: RadialGradient? = null
    private var glowSnowUnit: RadialGradient? = null

    // Cached strings so 120 Hz frames allocate zero Strings
    private var lastCurTemp = Int.MIN_VALUE
    private var cachedCurDigits = ""
    private var lastPrevTemp = Int.MIN_VALUE
    private var cachedPrevDigits = ""
    private var lastTopKey = Long.MIN_VALUE
    private var cachedTopLabel = ""
    private var lastCapKey = Long.MIN_VALUE
    private var lastCapPlace = ""
    private var cachedCapText = ""

    fun clearReferences() {
        // Release strong references cleanly so ART's NativeAllocationRegistry reclaims native pixels strictly after
        // RenderThread finishes any in-flight RenderNode frame (zero "trying to use a recycled bitmap" crashes).
        shBitmap = null
        cloudDarkCalm = null
        cloudLightCalm = null
        cloudDarkStorm = null
        cloudLightStorm = null
        cloudStormFlash = null
    }

    private fun ensureCachedAssets(
        faceR: Float,
        cx: Float,
        cy: Float,
        palette: WeatherDialPalette,
        timeline: DialTimeline
    ) {
        val geomChanged = abs(faceR - cachedR) > 1.5f || abs(cx - cachedCx) > 0.5f || abs(cy - cachedCy) > 0.5f
        val palChanged = palette != cachedPalette
        val tempChanged = cachedTimelineRef !== timeline ||
            abs(timeline.minTemp - cachedMinTemp) > 0.1f ||
            abs(timeline.maxTemp - cachedMaxTemp) > 0.1f ||
            timeline.unit != cachedUnit

        if (!geomChanged && !palChanged && !tempChanged && shBitmap != null) return

        if (palChanged) {
            cloudDarkCalm = null
            cloudLightCalm = null
            cloudDarkStorm = null
            cloudLightStorm = null
            cloudStormFlash = null
            sunCoronaDarkUnit = RadialGradient(
                0f, 0f, 1f,
                intArrayOf(0xFFFFE6A8.toInt(), withAlphaInt(palette.sunGlow, 0.38f), AndroidColor.TRANSPARENT),
                floatArrayOf(0f, 0.42f, 1f),
                Shader.TileMode.CLAMP
            )
            sunCoronaLightUnit = RadialGradient(
                0f, 0f, 1f,
                intArrayOf(0xFFFFDC88.toInt(), withAlphaInt(palette.sunGlow, 0.42f), AndroidColor.TRANSPARENT),
                floatArrayOf(0f, 0.42f, 1f),
                Shader.TileMode.CLAMP
            )
            lightningFlashUnit = RadialGradient(
                0f, 0f, 1f,
                intArrayOf(0xFFEAF2FF.toInt(), withAlphaInt(palette.stormGlow, 0.37f), AndroidColor.TRANSPARENT),
                floatArrayOf(0f, 0.48f, 1f),
                Shader.TileMode.CLAMP
            )
            glowSunUnit = makeUnitRadial(palette.sunGlow)
            glowCloudUnit = makeUnitRadial(palette.cloudGlow)
            glowRainUnit = makeUnitRadial(palette.rainGlow)
            glowStormUnit = makeUnitRadial(palette.stormGlow)
            glowSnowUnit = makeUnitRadial(palette.snowGlow)
        }

        if (geomChanged || palChanged || shBitmap == null) {
            cachedCx = cx
            cachedCy = cy
            cachedR = faceR
            cachedPalette = palette
            rimSweepGrad = SweepGradient(
                0f, 0f,
                intArrayOf(palette.rimHi, palette.rimBase, palette.rimLo, palette.rimBase, palette.rimHi),
                floatArrayOf(0f, 0.25f, 0.50f, 0.75f, 1f)
            )
            rimDepthGrad = RadialGradient(
                cx, cy, max(1f, faceR),
                intArrayOf(
                    AndroidColor.TRANSPARENT,
                    AndroidColor.TRANSPARENT,
                    if (palette.isDark) 0x30000000 else 0x161E1432
                ),
                floatArrayOf(0f, 0.80f, 1f),
                Shader.TileMode.CLAMP
            )
            lightSkyGrad = LinearGradient(
                cx, cy - faceR, cx, cy + faceR,
                intArrayOf(palette.lightSkyTop, palette.lightSkyMid, palette.lightSkyBot),
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP
            )
            darkSkyGrad = LinearGradient(
                cx, cy - faceR, cx, cy + faceR,
                intArrayOf(palette.darkSkyTop, palette.darkSkyMid, palette.darkSkyBot),
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP
            )
        }

        if (palChanged || shBitmap == null) {
            // Fixed 512px shoulder-glass sprite scaled via FILTER_BITMAP_FLAG: zero reallocs during Edit Mode resize.
            shBitmap = buildShoulderGlassSprite(512, palette.isDark)
        }

        if (geomChanged || palChanged || tempChanged) {
            cachedTimelineRef = timeline
            cachedMinTemp = timeline.minTemp
            cachedMaxTemp = timeline.maxTemp
            cachedUnit = timeline.unit
            thermalArcGrad = buildThermalArcGradient(cx, cy, palette, timeline)
        }
    }

    private fun baseCumulusSprite(effectiveDark: Boolean, storming: Boolean, palette: WeatherDialPalette): Bitmap = when {
        storming && effectiveDark -> cloudDarkStorm ?: buildCumulusSprite(
            topRgb = mixRgbInt(0xFFE0E0F6.toInt(), palette.cloudGlow, 0.45f),
            baseRgb = 0xFF2C3652.toInt()
        ).also { cloudDarkStorm = it }
        storming -> cloudLightStorm ?: buildCumulusSprite(
            topRgb = 0xFFFCFDFF.toInt(),
            baseRgb = 0xFF2C3652.toInt()
        ).also { cloudLightStorm = it }
        effectiveDark -> cloudDarkCalm ?: buildCumulusSprite(
            topRgb = mixRgbInt(0xFFE0E0F6.toInt(), palette.cloudGlow, 0.45f),
            baseRgb = mixRgbInt(palette.cloudGlow, 0xFF9290AA.toInt(), 0.36f)
        ).also { cloudDarkCalm = it }
        else -> cloudLightCalm ?: buildCumulusSprite(
            topRgb = 0xFFFCFDFF.toInt(),
            baseRgb = 0xFFA8B0C6.toInt()
        ).also { cloudLightCalm = it }
    }

    private fun flashCumulusSprite(palette: WeatherDialPalette): Bitmap =
        cloudStormFlash ?: buildCumulusSprite(
            topRgb = mixRgbInt(0xFFE2F0FF.toInt(), palette.rainGlow, 0.22f),
            baseRgb = 0xFF2C3652.toInt()
        ).also { cloudStormFlash = it }

    private fun drawUnitRadial(
        canvas: AndroidCanvas,
        grad: RadialGradient?,
        x: Float,
        y: Float,
        rx: Float,
        ry: Float,
        alpha: Float
    ) {
        if (grad == null || alpha <= 0.005f || rx <= 0.5f || ry <= 0.5f) return
        canvas.withSave {
            translate(x, y)
            scale(rx, ry)
            fillPaint.shader = grad
            fillPaint.alpha = (alpha * 255f).toInt().coerceIn(0, 255)
            drawCircle(0f, 0f, 1f, fillPaint)
            fillPaint.shader = null
            fillPaint.alpha = 255
        }
    }

    private fun buildThermalArcGradient(
        cx: Float,
        cy: Float,
        palette: WeatherDialPalette,
        timeline: DialTimeline
    ): SweepGradient {
        val span = max(1f, timeline.maxTemp - timeline.minTemp)
        val freezeCut = if (timeline.unit == TemperatureUnit.CELSIUS) 5.5f else 42f
        val colCold = if (palette.isDark) 0xFF8CC4FF.toInt() else 0xFF2870D0.toInt()
        val colMild = if (palette.isDark) palette.darkInkCloud else palette.lightInkCloud
        val colWarm = if (palette.isDark) 0xFFF2C882.toInt() else 0xFFC26A18.toInt()
        val colFreeze = if (palette.isDark) 0xFFDAEFFF.toInt() else 0xFF3E8CD8.toInt()

        val stops = 13
        val colors = IntArray(stops)
        val positions = FloatArray(stops)
        for (i in 0 until stops) {
            val frac = i.toFloat() / (stops - 1)
            val hr = frac * 24f
            val slot = timeline.slots[hr.roundToInt().coerceIn(0, 24)]
            val norm = ((slot.temp - timeline.minTemp) / span).coerceIn(0f, 1f)
            colors[i] = when {
                slot.temp <= freezeCut -> colFreeze
                norm < 0.5f -> mixRgbInt(colCold, colMild, norm * 2f)
                else -> mixRgbInt(colMild, colWarm, (norm - 0.5f) * 2f)
            }
            positions[i] = (frac * (ARC_SPAN / TAU)).coerceIn(0f, 1f)
        }
        return SweepGradient(cx, cy, colors, positions).also { grad ->
            shaderMatrix.reset()
            shaderMatrix.setRotate(Math.toDegrees(ARC_START.toDouble()).toFloat(), cx, cy)
            grad.setLocalMatrix(shaderMatrix)
        }
    }

    private fun buildCumulusSprite(topRgb: Int, baseRgb: Int): Bitmap {
        val w = 240
        val h = 92
        val bmp = createBitmap(w, h)
        val g = AndroidCanvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val cx = w * 0.5f
        val cy = h * 0.58f

        g.withSave {
            translate(cx, cy)
            scale(1f, 0.34f)
            p.shader = RadialGradient(
                0f, 4f, w * 0.48f,
                intArrayOf(withAlphaInt(baseRgb, 0.48f), withAlphaInt(baseRgb, 0.24f), AndroidColor.TRANSPARENT),
                floatArrayOf(0f, 0.60f, 1f),
                Shader.TileMode.CLAMP
            )
            drawCircle(0f, 0f, w * 0.48f, p)
        }

        val domeOx = floatArrayOf(-w * 0.23f, w * 0.01f, w * 0.24f)
        val domeOy = floatArrayOf(-h * 0.06f, -h * 0.16f, -h * 0.05f)
        val domeRx = floatArrayOf(w * 0.24f, w * 0.30f, w * 0.23f)
        val domeRy = floatArrayOf(h * 0.34f, h * 0.44f, h * 0.33f)
        for (i in 0 until 3) {
            g.withSave {
                translate(cx + domeOx[i], cy + domeOy[i])
                scale(1f, domeRy[i] / domeRx[i])
                p.shader = RadialGradient(
                    0f, -domeRx[i] * 0.22f, domeRx[i],
                    intArrayOf(withAlphaInt(topRgb, 0.72f), withAlphaInt(baseRgb, 0.30f), AndroidColor.TRANSPARENT),
                    floatArrayOf(0f, 0.50f, 1f),
                    Shader.TileMode.CLAMP
                )
                drawCircle(0f, 0f, domeRx[i], p)
            }
        }
        return bmp
    }

    fun draw(
        canvas: AndroidCanvas,
        width: Float,
        height: Float,
        timeline: DialTimeline,
        controller: WeatherDialController,
        palette: WeatherDialPalette,
        dpPx: Float,
        standalone: Boolean,
        is24Hour: Boolean,
        locale: Locale,
        staticMode: Boolean
    ) {
        val cx = width * 0.5f
        val cy = height * 0.5f
        val outerR = min(width, height) * 0.485f
        val faceR = outerR * 0.962f
        val trackR = faceR * 0.755f
        if (faceR <= 12f) return

        ensureCachedAssets(faceR, cx, cy, palette, timeline)

        sampleTimelineInto(timeline, controller.displayHour, controller.readoutAtNow, drawSample)
        val nearestSlot = timeline.slots[drawSample.nearestIndex]
        val solarW = controller.wSolar.coerceIn(0f, 1f)
        val cloudW = controller.wCloud.coerceIn(0f, 1f)
        val rainW = controller.wPrecip.coerceIn(0f, 1f)
        val stormW = controller.wStorm.coerceIn(0f, 1f)
        val snowW = controller.wSnow.coerceIn(0f, 1f)

        // Crisp twilight S-curve centered around actual sunrise/sunset (handles high-latitude post-midnight sunset!)
        val hMod = controller.displayHour.coerceIn(0f, 24f)
        val dayRise = smoothstepF(timeline.sunriseHour - 0.85f, timeline.sunriseHour + 0.85f, hMod)
        val dayFall = 1f - smoothstepF(timeline.sunsetHour - 0.85f, timeline.sunsetHour + 0.85f, hMod)
        val dayW = if (timeline.sunsetHour <= timeline.sunriseHour) {
            max(dayRise, dayFall).coerceIn(0f, 1f)
        } else {
            (dayRise * dayFall).coerceIn(0f, 1f)
        }
        val skyDay = smoothstepF(0.34f, 0.38f, dayW)
        val dawnW = exp(-((hMod - timeline.sunriseHour) / 1.05f).let { it * it })
        val duskW = exp(-((hMod - timeline.sunsetHour) / 1.05f).let { it * it })
        val twilightW = max(dawnW, duskW)

        // Adaptive sky dome: crisp S-curves for both twilight AND daytime thunderstorm so WCAG contrast stays >= 4.5:1!
        val nightBlend = (1f - skyDay).coerceIn(0f, 1f)
        val stormDarkPull = smoothstepF(0.32f, 0.40f, stormW) * 0.94f
        val darkDomeAmt = if (palette.isDark) 1f else max(nightBlend, stormDarkPull).coerceIn(0f, 1f)

        val skyMid = mixRgbInt(palette.lightSkyMid, palette.darkSkyMid, darkDomeAmt)
        val effectiveDark = relLum(skyMid) < 0.191f

        val numColor = if (effectiveDark) 0xFFF5F0FA.toInt() else 0xFF1A1422.toInt()
        val subColor = if (effectiveDark) 0xFFD0C5DC.toInt() else 0xFF473E54.toInt()
        val trackColor = if (effectiveDark) 0x2EFFFFFF else 0x241E1432

        val activeInk = when {
            stormW > 0.38f -> if (effectiveDark) palette.darkInkStorm else palette.lightInkStorm
            snowW > 0.38f -> if (effectiveDark) palette.darkInkSnow else palette.lightInkSnow
            rainW > 0.38f -> if (effectiveDark) palette.darkInkRain else palette.lightInkRain
            solarW > 0.45f && dayW > 0.4f -> if (effectiveDark) palette.darkInkSun else palette.lightInkSun
            nightBlend > 0.55f -> if (effectiveDark) palette.darkInkNight else palette.lightInkNight
            else -> if (effectiveDark) palette.darkInkCloud else palette.lightInkCloud
        }
        val activeGlyphColor = if (!effectiveDark && (nearestSlot.icon == DialWeatherIcon.SUN || nearestSlot.icon == DialWeatherIcon.PARTLY)) {
            palette.lightSunGlyph
        } else {
            activeInk
        }
        val skyGlowRgb = when {
            stormW > 0.38f -> palette.stormGlow
            snowW > 0.38f -> palette.snowGlow
            rainW > 0.38f -> palette.rainGlow
            solarW > 0.45f && dayW > 0.4f -> palette.sunGlow
            else -> palette.cloudGlow
        }
        val skyGlowUnit = when {
            stormW > 0.38f -> glowStormUnit
            snowW > 0.38f -> glowSnowUnit
            rainW > 0.38f -> glowRainUnit
            solarW > 0.45f && dayW > 0.4f -> glowSunUnit
            else -> glowCloudUnit
        }

        // 1) Slim 3.8% borderless Material You chamfer rim rotating strictly with bezelAngle
        canvas.withSave {
            translate(cx, cy)
            rotate(Math.toDegrees(controller.bezelAngle.toDouble()).toFloat())
            fillPaint.shader = rimSweepGrad
            fillPaint.alpha = 255
            drawCircle(0f, 0f, outerR, fillPaint)
            fillPaint.shader = null
        }

        // Recessed inner optical gasket when an adaptive dark dome sits inside a Light Material You rim
        if (!palette.isDark && effectiveDark) {
            strokePaint.shader = null
            strokePaint.color = 0x55120D1C
            strokePaint.strokeWidth = 1.6f * dpPx
            canvas.drawCircle(cx, cy, faceR + 0.6f * dpPx, strokePaint)
        }

        // 2) Clipped domed sky canvas
        canvas.withSave {
            clipPath.rewind()
            clipPath.addCircle(cx, cy, faceR, AndroidPath.Direction.CW)
            clipPath(clipPath)

            // Base vertical atmospheric sky gradient (two pre-cached LinearGradients crossfaded -> 0 allocs!)
            if (darkDomeAmt <= 0.004f) {
                fillPaint.shader = lightSkyGrad
                fillPaint.alpha = 255
                drawRect(cx - faceR, cy - faceR, cx + faceR, cy + faceR, fillPaint)
            } else if (darkDomeAmt >= 0.996f) {
                fillPaint.shader = darkSkyGrad
                fillPaint.alpha = 255
                drawRect(cx - faceR, cy - faceR, cx + faceR, cy + faceR, fillPaint)
            } else {
                fillPaint.shader = lightSkyGrad
                fillPaint.alpha = 255
                drawRect(cx - faceR, cy - faceR, cx + faceR, cy + faceR, fillPaint)
                fillPaint.shader = darkSkyGrad
                fillPaint.alpha = (darkDomeAmt * 255f).roundToInt().coerceIn(0, 255)
                drawRect(cx - faceR, cy - faceR, cx + faceR, cy + faceR, fillPaint)
            }
            fillPaint.shader = null
            fillPaint.alpha = 255

            val breathe = if (staticMode) 0.5f else (0.5f + 0.5f * sin(controller.clockSec * (12f / AMBIENT_PERIOD_SEC) * TAU))
            val curAng = hourToAngle(controller.displayHour)
            val wind = controller.windShear

            // 2a. Dawn / Dusk warm Rayleigh horizon blush (unit radial -> 0 allocs)
            if (twilightW > 0.05f && stormW < 0.5f) {
                drawUnitRadial(
                    canvas = this,
                    grad = if (dawnW >= duskW) dawnUnitGrad else duskUnitGrad,
                    x = cx + (if (dawnW >= duskW) -faceR * 0.25f else faceR * 0.25f),
                    y = cy + faceR * 0.72f,
                    rx = faceR * 0.95f,
                    ry = faceR * 0.95f,
                    alpha = (if (effectiveDark) 0.34f else 0.26f) * twilightW
                )
            }

            // 2b. Starry Night Vault + Downward Shooting Star
            val starVis = (nightBlend * (1f - cloudW * 0.70f) * (1f - stormW)).coerceIn(0f, 1f)
            if (starVis > 0.04f) {
                for (i in STAR_X.indices) {
                    val sx = cx + STAR_X[i] * faceR
                    val sy = cy + STAR_Y[i] * faceR
                    val tw = if (staticMode) 0.78f else (0.42f + 0.58f * sin((controller.clockSec * STAR_CYC[i] / AMBIENT_PERIOD_SEC) * TAU + STAR_PH[i]).let { it * 0.5f + 0.5f })
                    val a = (starVis * tw * if (STAR_HERO[i]) 0.94f else 0.64f).coerceIn(0f, 1f)
                    if (a < 0.03f) continue
                    val sr = STAR_R[i] * dpPx * (faceR / 88f).coerceIn(0.68f, 1.15f)
                    if (STAR_HERO[i]) {
                        drawSparkleStar(this, sx, sy, sr * 2.4f, withAlphaInt(0xFFF6F2FF.toInt(), a))
                    } else {
                        fillPaint.color = withAlphaInt(0xFFEAE2FF.toInt(), a)
                        drawCircle(sx, sy, sr, fillPaint)
                    }
                }
                if (!staticMode && starVis > 0.35f) {
                    val metPhase = posMod1(controller.clockSec * (12f / AMBIENT_PERIOD_SEC))
                    if (metPhase < 0.14f) {
                        val mp = metPhase / 0.14f
                        val mx = cx + lerpF(-0.55f, 0.32f, mp) * faceR
                        val my = cy + lerpF(-0.62f, -0.22f, mp) * faceR
                        val alpha = sin(mp * PI.toFloat()) * starVis * 0.85f
                        strokePaint.shader = null
                        strokePaint.color = withAlphaInt(0xFFFFFFFF.toInt(), alpha)
                        strokePaint.strokeWidth = 1.25f * dpPx
                        drawLine(mx, my, mx - faceR * 0.16f, my - faceR * 0.07f, strokePaint)
                    }
                }
            }

            // 2c. Sunny Radiant Corona + 3 Soft Downward Light Shafts + Dark Top-Caption Scrim (0 allocs)
            val sunVis = (solarW * dayW * (1f - rainW * 0.7f)).coerceIn(0f, 1f)
            if (sunVis > 0.04f) {
                val sunX = cx + cos(curAng) * faceR * 0.62f
                val sunY = cy + sin(curAng) * faceR * 0.62f
                val coronaR = faceR * (0.92f + breathe * 0.06f)
                drawUnitRadial(
                    canvas = this,
                    grad = if (effectiveDark) sunCoronaDarkUnit else sunCoronaLightUnit,
                    x = sunX,
                    y = sunY,
                    rx = coronaR,
                    ry = coronaR,
                    alpha = (if (effectiveDark) 0.42f else 0.52f) * sunVis
                )

                // 3 gentle downward directional light shafts using cached unit LinearGradient
                val beamLen = faceR * 1.15f
                fillPaint.shader = sunBeamUnitGrad
                fillPaint.alpha = (((if (effectiveDark) 0.08f else 0.14f) * sunVis) * 255f).toInt().coerceIn(0, 255)
                for (b in 0 until 3) {
                    val beamAng = 0.68f + b * 0.24f + if (staticMode) 0f else sin(controller.clockSec * (4f / AMBIENT_PERIOD_SEC) * TAU + b) * 0.04f
                    val halfW = faceR * (0.07f + b * 0.015f)
                    withSave {
                        translate(sunX, sunY)
                        rotate(Math.toDegrees(beamAng.toDouble()).toFloat())
                        scale(beamLen, halfW)
                        drawRect(0f, -1f, 1f, 1f, fillPaint)
                    }
                }
                fillPaint.shader = null
                fillPaint.alpha = 255

                if (effectiveDark) {
                    // Wide horizontal elliptical caption scrim keeping NOW / time crisp over solar corona
                    drawUnitRadial(
                        canvas = this,
                        grad = darkCaptionScrimGrad,
                        x = cx,
                        y = cy - faceR * 0.30f,
                        rx = faceR * 0.38f * 1.35f,
                        ry = faceR * 0.38f * 0.72f,
                        alpha = 0.36f * sunVis
                    )
                }
            }

            // 2d. Volumetric Sheet Lightning + 5 Airy Backlit Cumulus Strata
            if (cloudW > 0.04f || stormW > 0.04f) {
                val lightningFlash = if (stormW > 0.1f) {
                    if (staticMode) {
                        0.14f * stormW
                    } else {
                        val lp = posMod1(controller.clockSec * (9f / AMBIENT_PERIOD_SEC))
                        val f1 = exp(-((lp - 0.12f) / 0.014f).let { it * it })
                        val f2 = exp(-((lp - 0.155f) / 0.020f).let { it * it }) * 0.72f
                        ((f1 + f2) * stormW).coerceIn(0f, 0.92f)
                    }
                } else {
                    0f
                }

                if (lightningFlash > 0.02f) {
                    drawUnitRadial(
                        canvas = this,
                        grad = lightningFlashUnit,
                        x = cx,
                        y = cy - faceR * 0.42f,
                        rx = faceR * 0.68f * 1.25f,
                        ry = faceR * 0.68f * 0.65f,
                        alpha = 0.76f * lightningFlash
                    )
                }

                val baseSprite = baseCumulusSprite(effectiveDark, stormW > 0.25f, palette)
                val flashSprite = if (lightningFlash > 0.02f) flashCumulusSprite(palette) else null
                val cloudAlpha = (if (effectiveDark) 0.38f else 0.64f) * max(cloudW, stormW)

                for (i in CLOUD_Y.indices) {
                    val drift = if (staticMode) {
                        CLOUD_PH[i]
                    } else {
                        posMod1(CLOUD_PH[i] + controller.clockSec * (CLOUD_CYC[i] / AMBIENT_PERIOD_SEC) + controller.bezelAngle * 0.045f * CLOUD_DEPTH[i])
                    }
                    val cxPos = cx + (-1.65f + drift * 3.30f) * faceR
                    val cyPos = cy + CLOUD_Y[i] * faceR
                    val dw = CLOUD_W[i] * faceR * 1.15f
                    val dh = CLOUD_H[i] * faceR * 1.75f
                    ovalRect.set(cxPos - dw * 0.5f, cyPos - dh * 0.5f, cxPos + dw * 0.5f, cyPos + dh * 0.5f)
                    val baseA = cloudAlpha * CLOUD_DEPTH[i]
                    bitmapPaint.alpha = (baseA * (1f - lightningFlash * 0.65f) * 255f).toInt().coerceIn(0, 255)
                    drawBitmap(baseSprite, null, ovalRect, bitmapPaint)
                    if (flashSprite != null) {
                        bitmapPaint.alpha = (baseA * lightningFlash * 255f).toInt().coerceIn(0, 255)
                        drawBitmap(flashSprite, null, ovalRect, bitmapPaint)
                    }
                }
                bitmapPaint.alpha = 255

                if (stormW > 0.1f) {
                    drawUnitRadial(
                        canvas = this,
                        grad = stormCaptionScrimGrad,
                        x = cx,
                        y = cy - faceR * 0.30f,
                        rx = faceR * 0.38f,
                        ry = faceR * 0.38f,
                        alpha = 0.42f * stormW
                    )
                }
            }

            // Full-face twilight / storm-dome crossfade veil protecting WCAG contrast across mid-transition!
            val crossfadeMid = 1f - abs(darkDomeAmt - 0.5f) * 2f
            if (!palette.isDark && crossfadeMid > 0.02f) {
                fillPaint.color = withAlphaInt(if (effectiveDark) 0xFF0C0916.toInt() else 0xFFF8F6FC.toInt(), 0.48f * crossfadeMid)
                drawRect(cx - faceR, cy - faceR, cx + faceR, cy + faceR, fillPaint)
            }

            // 2e. Rain & Storm: 68 Constant-Integer-Harmonic 2-Pass Tapered Rain Streaks
            if (rainW > 0.04f) {
                val slant = -0.22f - stormW * 0.14f + wind * 0.30f
                val rainRgb = if (effectiveDark) 0xFFA4D8FF.toInt() else 0xFF1A4C9E.toInt()
                strokePaint.shader = null
                val scaleW = (faceR / 88f).coerceIn(0.68f, 1.15f) * dpPx
                for (i in RAIN_X.indices) {
                    val layerWeight = if (RAIN_STORM_ONLY[i]) stormW else rainW
                    if (layerWeight < 0.04f) continue
                    val prog = if (staticMode) RAIN_PHASE[i] else posMod1(RAIN_PHASE[i] + controller.clockSec * (RAIN_CYC[i] / AMBIENT_PERIOD_SEC))
                    val y0 = -0.98f + prog * 1.96f
                    val rawX = RAIN_X[i] + prog * slant * 1.45f
                    val x0 = -0.98f + posMod1((rawX + 0.98f) / 1.96f) * 1.96f
                    val a = RAIN_ALPHA[i] * layerWeight * sin(prog * PI.toFloat()) * centerSafeAtten(x0, y0)
                    if (a < 0.02f) continue

                    val dx = slant * RAIN_LEN[i]
                    val dy = RAIN_LEN[i]
                    val xS = cx + x0 * faceR
                    val yS = cy + y0 * faceR
                    val xM = cx + (x0 + dx * 0.58f) * faceR
                    val yM = cy + (y0 + dy * 0.58f) * faceR
                    val xE = cx + (x0 + dx) * faceR
                    val yE = cy + (y0 + dy) * faceR

                    strokePaint.strokeWidth = RAIN_WIDTH[i] * 0.78f * scaleW
                    strokePaint.color = withAlphaInt(rainRgb, a * 0.38f)
                    drawLine(xS, yS, xM, yM, strokePaint)

                    strokePaint.strokeWidth = RAIN_WIDTH[i] * scaleW
                    strokePaint.color = withAlphaInt(rainRgb, a)
                    drawLine(xM, yM, xE, yE, strokePaint)
                }
            }

            // 2f. Snow Flurries: 34 Golden-Ratio Low-Discrepancy Bokeh Sprites
            if (snowW > 0.04f) {
                drawUnitRadial(
                    canvas = this,
                    grad = snowFloorUnitGrad,
                    x = cx,
                    y = cy + faceR * 0.78f,
                    rx = faceR * 0.76f,
                    ry = faceR * 0.76f,
                    alpha = (if (effectiveDark) 0.22f else 0.48f) * snowW
                )

                val sprite = if (effectiveDark) SNOW_DARK_SPRITE else SNOW_LIGHT_SPRITE
                val scaleR = (faceR / 88f).coerceIn(0.68f, 1.15f) * dpPx
                for (i in SNOW_X.indices) {
                    val prog = if (staticMode) SNOW_PHASE[i] else posMod1(SNOW_PHASE[i] + controller.clockSec * (SNOW_CYC[i] / AMBIENT_PERIOD_SEC))
                    val fy = -0.96f + prog * 1.92f
                    val swayArg = (if (staticMode) SNOW_PHASE[i] * TAU else (controller.clockSec * SNOW_SWAY_CYC[i] / AMBIENT_PERIOD_SEC) * TAU) + SNOW_X[i] * 4f
                    val sway = sin(swayArg) * SNOW_SWAY_AMP[i]
                    val rawX = SNOW_X[i] + sway + controller.windDrift * (if (SNOW_NEAR[i]) 0.42f else 0.22f)
                    val fx = -1.04f + posMod1((rawX + 1.04f) / 2.08f) * 2.08f
                    val alpha = snowW * sin(prog * PI.toFloat()) * centerSafeAtten(fx, fy) * if (SNOW_NEAR[i]) 0.96f else 0.68f
                    if (alpha < 0.02f) continue

                    val sx = cx + fx * faceR
                    val sy = cy + fy * faceR
                    val flR = SNOW_R[i] * scaleR
                    if (SNOW_GLINT[i]) {
                        drawSparkleStar(this, sx, sy, flR * 1.25f, withAlphaInt(AndroidColor.WHITE, min(1f, alpha * 1.08f)))
                    } else {
                        val halfD = flR * if (effectiveDark) 1.4f else 1.6f
                        ovalRect.set(sx - halfD, sy - halfD, sx + halfD, sy + halfD)
                        bitmapPaint.alpha = (alpha * 255f).toInt().coerceIn(0, 255)
                        drawBitmap(sprite, null, ovalRect, bitmapPaint)
                    }
                }
                bitmapPaint.alpha = 255
            }

            // 3) Dormant precision bezel micro-ticks waking up during active turn
            val tickAlpha = 0.06f + controller.turnEnergy * 0.40f
            strokePaint.shader = null
            strokePaint.color = withAlphaInt(if (effectiveDark) 0xFFF4ECFF.toInt() else 0xFF2E2044.toInt(), tickAlpha)
            strokePaint.strokeWidth = 0.95f * dpPx
            for (i in 0 until 48) {
                val a = controller.bezelAngle + (i / 48f) * TAU
                val ca = cos(a)
                val sa = sin(a)
                val rIn = faceR * if (i % 4 == 0) 0.922f else 0.950f
                val rOut = faceR * 0.982f
                drawLine(cx + ca * rIn, cy + sa * rIn, cx + ca * rOut, cy + sa * rOut, strokePaint)
            }

            // 4) Pure 24-Hour Thermal Conic Arc + Neutral Elapsed-Time Sweep + Precip Whisper Arc
            val trackW = max(2.0f * dpPx, faceR * 0.034f)
            val nowAng = hourToAngle(controller.nowHour)
            val startDeg = Math.toDegrees(ARC_START.toDouble()).toFloat()
            val spanDeg = Math.toDegrees(ARC_SPAN.toDouble()).toFloat()
            val nowSweepDeg = Math.toDegrees((nowAng - ARC_START).toDouble()).toFloat().coerceIn(0f, spanDeg)

            ovalRect.set(cx - trackR, cy - trackR, cx + trackR, cy + trackR)
            strokePaint.shader = null
            strokePaint.color = trackColor
            strokePaint.strokeWidth = trackW
            drawArc(ovalRect, startDeg, spanDeg, false, strokePaint)

            strokePaint.shader = thermalArcGrad
            strokePaint.alpha = (0.30f * 255f).toInt()
            if (nowSweepDeg > 0.5f) drawArc(ovalRect, startDeg, nowSweepDeg, false, strokePaint)
            strokePaint.alpha = ((if (effectiveDark) 0.78f else 0.74f) * 255f).toInt()
            if (spanDeg - nowSweepDeg > 0.5f) drawArc(ovalRect, startDeg + nowSweepDeg, spanDeg - nowSweepDeg, false, strokePaint)

            if (!staticMode && nowSweepDeg > 4f) {
                val sweepPhase = posMod1(controller.clockSec * (15f / AMBIENT_PERIOD_SEC))
                val headDeg = startDeg + nowSweepDeg * sweepPhase
                val tailDeg = max(startDeg, headDeg - 29.5f)
                val sweepFade = sin(sweepPhase * PI.toFloat())
                if (headDeg - tailDeg > 1f) {
                    strokePaint.alpha = (((if (effectiveDark) 0.62f else 0.58f) * sweepFade) * 255f).toInt().coerceIn(0, 255)
                    strokePaint.strokeWidth = trackW * 1.15f
                    drawArc(ovalRect, tailDeg, headDeg - tailDeg, false, strokePaint)
                }
            }
            strokePaint.shader = null
            strokePaint.alpha = 255

            // Sunrise & sunset ticks on clear/partly-cloudy skies
            if (rainW < 0.35f && snowW < 0.35f) {
                strokePaint.color = withAlphaInt(subColor, 0.36f)
                strokePaint.strokeWidth = 1.4f * dpPx
                for (tIdx in 0..1) {
                    val a = hourToAngle(if (tIdx == 0) timeline.sunriseHour else timeline.sunsetHour)
                    val ca = cos(a)
                    val sa = sin(a)
                    drawLine(
                        cx + ca * (trackR - trackW), cy + sa * (trackR - trackW),
                        cx + ca * (trackR + trackW), cy + sa * (trackR + trackW),
                        strokePaint
                    )
                }
            }

            // Proportional precip whisper arc on outer track shoulder
            if (timeline.precipSpans.isNotEmpty()) {
                val prR = trackR + faceR * 0.082f
                ovalRect.set(cx - prR, cy - prR, cx + prR, cy + prR)
                val pColor = if (timeline.precipIsSnow) {
                    if (effectiveDark) palette.darkInkSnow else palette.lightInkSnow
                } else {
                    if (effectiveDark) palette.darkInkRain else palette.lightInkRain
                }
                strokePaint.color = withAlphaInt(pColor, if (effectiveDark) 0.74f else 0.70f)
                strokePaint.strokeWidth = max(1.35f * dpPx, faceR * 0.018f)
                val spans = timeline.precipSpans
                for (i in 0 until spans.size) {
                    val span = spans[i]
                    val sDeg = Math.toDegrees(hourToAngle(span.first).toDouble()).toFloat()
                    val eDeg = Math.toDegrees(hourToAngle(span.second).toDouble()).toFloat()
                    if (eDeg > sDeg) drawArc(ovalRect, sDeg, eDeg - sDeg, false, strokePaint)
                }
            }

            // 12a / 12a+ endpoints (shifted to ±0.36, +0.730 -> verified clear down to 114dp compact dials!)
            val endPx = if (standalone) max(9.5f * dpPx, faceR * 0.104f) else max(8.5f * dpPx, faceR * 0.10f)
            textPaint.color = subColor
            textPaint.textSize = endPx
            val endY = cy + faceR * 0.730f - (textPaint.descent() + textPaint.ascent()) * 0.5f
            drawText(if (is24Hour) "00" else "12a", cx - faceR * 0.36f, endY, textPaint)
            drawText(if (is24Hour) "24" else "12a+", cx + faceR * 0.36f, endY, textPaint)

            // Now marker halo & hollow anchor ring when scrubbed away from Now
            val markerAtNow = controller.isInNowWindow(controller.displayHour)
            val atNow = controller.readoutAtNow
            val nx = cx + cos(nowAng) * trackR
            val ny = cy + sin(nowAng) * trackR
            if (markerAtNow || controller.nowBloom > 0.02f) {
                val bloomAmt = max(if (markerAtNow) (0.40f + breathe * 0.22f) else 0f, controller.nowBloom * 0.80f)
                val pulseR = trackW * (2.6f + breathe * 1.1f + controller.nowBloom * 2.0f)
                drawUnitRadial(this, skyGlowUnit, nx, ny, pulseR, pulseR, bloomAmt)
            }
            if (!markerAtNow) {
                fillPaint.color = skyMid
                drawCircle(nx, ny, trackW * 0.82f, fillPaint)
                strokePaint.color = withAlphaInt(numColor, 0.86f)
                strokePaint.strokeWidth = 1.5f * dpPx
                drawCircle(nx, ny, trackW * 0.82f, strokePaint)
            }

            // Pure Nest jewel dot (borderless on dark domes, crisp white rim on light domes)
            val ax = cx + cos(curAng) * trackR
            val ay = cy + sin(curAng) * trackR
            if (!staticMode && (controller.turnEnergy > 0.02f || controller.tickPulse > 0.02f)) {
                val hR = trackW * 3.6f
                drawUnitRadial(this, skyGlowUnit, ax, ay, hR, hR, 0.66f)
            }
            val knobR = trackW * (1.28f + if (staticMode) 0f else controller.tickPulse * 0.20f)
            fillPaint.color = activeGlyphColor
            drawCircle(ax, ay, knobR, fillPaint)
            if (!effectiveDark) {
                strokePaint.color = 0xE0FFFFFF.toInt()
                strokePaint.strokeWidth = 1.2f * dpPx
                drawCircle(ax, ay, knobR, strokePaint)
            }

            // Dynamic lower-shoulder glyph clearance
            val hClamped = controller.displayHour.coerceIn(0f, 24f)
            var glyphAng = curAng
            if (hClamped < 2.6f) glyphAng += (1f - hClamped / 2.6f) * 0.28f
            else if (hClamped > 21.4f) glyphAng -= ((hClamped - 21.4f) / 2.6f) * 0.28f
            val glyphR = trackR - faceR * 0.142f
            drawWeatherGlyph(
                canvas = this,
                icon = nearestSlot.icon,
                x = cx + cos(glyphAng) * glyphR,
                y = cy + sin(glyphAng) * glyphR,
                size = faceR * 0.122f,
                color = activeGlyphColor,
                sunColor = if (effectiveDark) 0xFFFFE28A.toInt() else 0xFFE08A00.toInt(),
                clockSec = controller.clockSec,
                staticMode = staticMode,
                dpPx = dpPx
            )

            // 5) Sculptural Optically Centered Tabular Typography + Place-Value Spring Odometer
            val hInt = controller.activeHourInt.coerceIn(0, 24)
            val showTopTime = standalone || !atNow
            if (showTopTime) {
                val nowMin = (controller.nowHour.coerceIn(0f, 24f) * 60f).roundToInt()
                val topKey = (if (atNow) 1L else 0L) or
                    (if (is24Hour) 2L else 0L) or
                    (hInt.toLong() shl 2) or
                    (nowMin.toLong() shl 8)
                if (topKey != lastTopKey) {
                    lastTopKey = topKey
                    cachedTopLabel = if (atNow) {
                        "NOW · ${formatExactHour(controller.nowHour, is24Hour, locale)}"
                    } else if (hInt == 24) {
                        if (is24Hour) "24:00 · NEXT" else "12 AM · NEXT"
                    } else {
                        formatShortHour(hInt, is24Hour, locale)
                    }
                }
                val topPx = if (standalone) max(10f * dpPx, faceR * 0.112f) else max(9.5f * dpPx, faceR * 0.116f)
                textPaint.color = if (atNow) (if (effectiveDark) 0xFFF4ECF9.toInt() else subColor) else activeInk
                textPaint.textSize = topPx
                val topY = cy - faceR * 0.32f - (textPaint.descent() + textPaint.ascent()) * 0.5f
                drawText(cachedTopLabel, cx, topY, textPaint)
            }

            if (controller.curTemp != lastCurTemp) {
                lastCurTemp = controller.curTemp
                cachedCurDigits = controller.curTemp.toString()
            }
            if (controller.prevTemp != lastPrevTemp) {
                lastPrevTemp = controller.prevTemp
                cachedPrevDigits = controller.prevTemp.toString()
            }
            val curDigits = cachedCurDigits
            val prevDigits = cachedPrevDigits
            val charScale = when {
                curDigits.length >= 4 -> 0.34f
                curDigits.length == 3 -> 0.40f
                else -> 0.49f
            }
            val tempPx = faceR * charScale
            val bounce = if (staticMode) 1f else (1f + controller.tickPulse * 0.030f)
            val yNumCenter = if (showTopTime) cy else cy - faceR * 0.04f

            withSave {
                translate(cx, yNumCenter)
                scale(bounce, bounce)
                numPaint.textSize = tempPx
                numPaint.color = numColor
                val baseShift = -(numPaint.descent() + numPaint.ascent()) * 0.5f
                val digitW = numPaint.measureText("0")
                val signW = numPaint.measureText("-")
                fun calcW(s: String): Float {
                    var sum = 0f
                    for (k in s.indices) sum += if (s[k] == '-') signW else digitW
                    return sum
                }
                val rollT = if (staticMode) 1f else easeOutBackLight(controller.rollProgress)
                val totalW = lerpF(calcW(prevDigits), calcW(curDigits), min(1f, controller.rollProgress * 1.4f))

                val clipH = tempPx * 1.16f
                withSave {
                    clipRect(-faceR * 0.72f, -clipH * 0.5f, faceR * 0.72f, clipH * 0.5f)
                    val maxLen = max(curDigits.length, prevDigits.length)
                    val offsetMag = tempPx * 0.45f
                    var rightEdge = totalW * 0.5f
                    for (pIdx in 0 until maxLen) {
                        val curIdx = curDigits.length - 1 - pIdx
                        val prevIdx = prevDigits.length - 1 - pIdx
                        val chCur = if (curIdx >= 0) curDigits[curIdx] else '\u0000'
                        val chPrev = if (prevIdx >= 0) prevDigits[prevIdx] else '\u0000'
                        val cellW = if (chCur == '-' || (chCur == '\u0000' && chPrev == '-')) signW else digitW
                        val cellCx = rightEdge - cellW * 0.5f
                        rightEdge -= cellW
                        if (chCur == chPrev || controller.rollProgress >= 0.995f) {
                            if (curIdx >= 0) {
                                numPaint.alpha = 255
                                drawText(curDigits, curIdx, curIdx + 1, cellCx, baseShift, numPaint)
                            }
                        } else {
                            if (prevIdx >= 0) {
                                numPaint.alpha = (max(0f, 1f - controller.rollProgress * 1.45f) * 255f).toInt()
                                drawText(prevDigits, prevIdx, prevIdx + 1, cellCx, baseShift - controller.rollDir * offsetMag * rollT, numPaint)
                            }
                            if (curIdx >= 0) {
                                numPaint.alpha = (min(1f, controller.rollProgress * 1.35f) * 255f).toInt()
                                drawText(curDigits, curIdx, curIdx + 1, cellCx, baseShift + controller.rollDir * offsetMag * (1f - rollT), numPaint)
                            }
                        }
                    }
                }

                // Isolated superscript degree sign so digits stay dead-center!
                numPaint.textSize = tempPx * 0.56f
                numPaint.textAlign = Paint.Align.LEFT
                numPaint.alpha = (0.88f * 255f).toInt()
                val degShift = -(numPaint.descent() + numPaint.ascent()) * 0.5f
                drawText("°", totalW * 0.5f + faceR * 0.015f, degShift - tempPx * 0.17f, numPaint)
                numPaint.textAlign = Paint.Align.CENTER
                numPaint.alpha = 255
            }

            // Inner bottom caption (cached -> 0 allocs on steady frames)
            val capPx = if (standalone) max(10.5f * dpPx, faceR * 0.118f) else max(9.0f * dpPx, faceR * 0.115f)
            val capMaxW = if (standalone) faceR * 0.95f else faceR * 1.16f
            textPaint.color = if (rainW > 0.45f || snowW > 0.45f) activeInk else subColor
            textPaint.textSize = capPx
            val feelsRounded = drawSample.feels.roundToInt()
            val capKey = (if (standalone) 1L else 0L) or
                (if (atNow) 2L else 0L) or
                (nearestSlot.icon.ordinal.toLong() shl 2) or
                (nearestSlot.precipPct.toLong() shl 6) or
                ((feelsRounded + 200).toLong() shl 14) or
                ((timeline.high + 200).toLong() shl 24) or
                ((timeline.low + 200).toLong() shl 34) or
                (capMaxW.roundToInt().toLong() shl 44)
            if (capKey != lastCapKey || timeline.placeName != lastCapPlace) {
                lastCapKey = capKey
                lastCapPlace = timeline.placeName
                val innerCaption = if (standalone) {
                    when {
                        !atNow && nearestSlot.icon == DialWeatherIcon.SNOW -> "Snow ${nearestSlot.precipPct}%"
                        !atNow && nearestSlot.precipPct >= 30 -> "Rain ${nearestSlot.precipPct}%"
                        else -> timeline.placeName
                    }
                } else {
                    when {
                        atNow -> "H ${timeline.high}° · L ${timeline.low}°"
                        nearestSlot.icon == DialWeatherIcon.SNOW -> "Snow ${nearestSlot.precipPct}%"
                        nearestSlot.precipPct >= 25 -> "Rain ${nearestSlot.precipPct}%"
                        else -> "Feels $feelsRounded°"
                    }
                }
                cachedCapText = fitEllipsis(textPaint, innerCaption, capMaxW)
            }
            val capY = cy + faceR * 0.34f - (textPaint.descent() + textPaint.ascent()) * 0.5f
            drawText(cachedCapText, cx, capY, textPaint)

            // 6) Seamless Feathered Liquid-Glass Outer Shoulder Wrap
            fillPaint.shader = rimDepthGrad
            fillPaint.alpha = 255
            drawRect(cx - faceR, cy - faceR, cx + faceR, cy + faceR, fillPaint)
            fillPaint.shader = null

            shBitmap?.let { sh ->
                val pxAngRad = if (staticMode) -0.22f else (-0.22f + controller.parallaxX * 0.14f - (controller.bezelVel * 0.015f).coerceIn(-0.14f, 0.14f))
                withSave {
                    translate(cx, cy)
                    rotate(Math.toDegrees(pxAngRad.toDouble()).toFloat())
                    ovalRect.set(-faceR, -faceR, faceR, faceR)
                    bitmapPaint.alpha = 255
                    drawBitmap(sh, null, ovalRect, bitmapPaint)
                }
            }

            ovalRect.set(cx - faceR * 0.988f, cy - faceR * 0.988f, cx + faceR * 0.988f, cy + faceR * 0.988f)
            strokePaint.color = if (effectiveDark) 0x24FFFFFF else 0x9EFFFFFF.toInt()
            strokePaint.strokeWidth = 1.0f * dpPx
            drawArc(ovalRect, -144f, 108f, false, strokePaint)

            strokePaint.color = withAlphaInt(skyGlowRgb, if (effectiveDark) 0.20f else 0.24f)
            drawArc(ovalRect, 50f, 80f, false, strokePaint)
        }
    }

    private fun drawSparkleStar(canvas: AndroidCanvas, x: Float, y: Float, r: Float, color: Int) {
        val w = max(0.3f, r * 0.14f)
        starPath.rewind()
        starPath.moveTo(x, y - r)
        starPath.quadTo(x + w, y - w, x + r, y)
        starPath.quadTo(x + w, y + w, x, y + r)
        starPath.quadTo(x - w, y + w, x - r, y)
        starPath.quadTo(x - w, y - w, x, y - r)
        starPath.close()
        fillPaint.shader = null
        fillPaint.color = color
        canvas.drawPath(starPath, fillPaint)
    }

    private fun drawWeatherGlyph(
        canvas: AndroidCanvas,
        icon: DialWeatherIcon,
        x: Float,
        y: Float,
        size: Float,
        color: Int,
        sunColor: Int,
        clockSec: Float,
        staticMode: Boolean,
        dpPx: Float
    ) {
        val sw = max(1.1f * dpPx, size * 0.14f)
        strokePaint.shader = null
        fillPaint.shader = null
        when (icon) {
            DialWeatherIcon.SUN -> {
                fillPaint.color = color
                canvas.drawCircle(x, y, size * 0.42f, fillPaint)
                strokePaint.color = color
                strokePaint.strokeWidth = sw
                val rot = if (staticMode) 0f else clockSec * (2f / AMBIENT_PERIOD_SEC) * TAU
                for (i in 0 until 8) {
                    val a = rot + i * (PI.toFloat() / 4f)
                    val ca = cos(a); val sa = sin(a)
                    canvas.drawLine(x + ca * size * 0.62f, y + sa * size * 0.62f, x + ca * size * 0.90f, y + sa * size * 0.90f, strokePaint)
                }
            }
            DialWeatherIcon.PARTLY -> {
                fillPaint.color = sunColor
                canvas.drawCircle(x + size * 0.28f, y - size * 0.24f, size * 0.34f, fillPaint)
                fillPaint.color = color
                canvas.drawCircle(x - size * 0.24f, y + size * 0.14f, size * 0.32f, fillPaint)
                canvas.drawCircle(x + size * 0.08f, y + size * 0.06f, size * 0.38f, fillPaint)
                canvas.drawCircle(x + size * 0.38f, y + size * 0.18f, size * 0.26f, fillPaint)
            }
            DialWeatherIcon.CLOUD -> {
                fillPaint.color = color
                canvas.drawCircle(x - size * 0.28f, y + size * 0.10f, size * 0.34f, fillPaint)
                canvas.drawCircle(x + size * 0.02f, y - size * 0.08f, size * 0.42f, fillPaint)
                canvas.drawCircle(x + size * 0.34f, y + size * 0.10f, size * 0.30f, fillPaint)
            }
            DialWeatherIcon.RAIN -> {
                fillPaint.color = color
                canvas.drawCircle(x - size * 0.26f, y - size * 0.10f, size * 0.28f, fillPaint)
                canvas.drawCircle(x + size * 0.04f, y - size * 0.22f, size * 0.34f, fillPaint)
                canvas.drawCircle(x + size * 0.32f, y - size * 0.08f, size * 0.24f, fillPaint)
                strokePaint.color = color
                strokePaint.strokeWidth = sw
                for (d in -1..1) {
                    val rx = x + d * size * 0.28f
                    canvas.drawLine(rx, y + size * 0.26f, rx - size * 0.12f, y + size * 0.62f, strokePaint)
                }
            }
            DialWeatherIcon.STORM -> {
                fillPaint.color = color
                canvas.drawCircle(x - size * 0.26f, y - size * 0.14f, size * 0.28f, fillPaint)
                canvas.drawCircle(x + size * 0.04f, y - size * 0.26f, size * 0.34f, fillPaint)
                canvas.drawCircle(x + size * 0.32f, y - size * 0.12f, size * 0.24f, fillPaint)
                strokePaint.color = sunColor
                strokePaint.strokeWidth = sw * 1.15f
                canvas.drawLine(x + size * 0.08f, y + size * 0.10f, x - size * 0.10f, y + size * 0.38f, strokePaint)
                canvas.drawLine(x - size * 0.10f, y + size * 0.38f, x + size * 0.12f, y + size * 0.38f, strokePaint)
                canvas.drawLine(x + size * 0.12f, y + size * 0.38f, x - size * 0.04f, y + size * 0.68f, strokePaint)
            }
            DialWeatherIcon.SNOW -> {
                // True 6-armed dendritic snowflake
                strokePaint.color = color
                strokePaint.strokeWidth = max(1.0f * dpPx, size * 0.12f)
                for (i in 0 until 6) {
                    val a = i * (PI.toFloat() / 3f)
                    val ca = cos(a); val sa = sin(a)
                    val ex = x + ca * size * 0.78f
                    val ey = y + sa * size * 0.78f
                    canvas.drawLine(x, y, ex, ey, strokePaint)
                    val bx = x + ca * size * 0.46f
                    val by = y + sa * size * 0.46f
                    val b1 = a + 0.68f; val b2 = a - 0.68f
                    canvas.drawLine(bx, by, bx + cos(b1) * size * 0.26f, by + sin(b1) * size * 0.26f, strokePaint)
                    canvas.drawLine(bx, by, bx + cos(b2) * size * 0.26f, by + sin(b2) * size * 0.26f, strokePaint)
                }
            }
            DialWeatherIcon.MOON -> {
                // Clean crescent moon
                starPath.rewind()
                val mr = size * 0.62f
                ovalRect.set(x - mr, y - mr, x + mr, y + mr)
                starPath.addArc(ovalRect, 40f, 240f)
                starPath.quadTo(x - mr * 0.12f, y + mr * 0.12f, x + cos(Math.toRadians(40.0)).toFloat() * mr, y + sin(Math.toRadians(40.0)).toFloat() * mr)
                starPath.close()
                fillPaint.color = color
                canvas.drawPath(starPath, fillPaint)
            }
        }
    }

    private companion object {
        // Process-wide immutable 48x48 snow bokeh sprites (~18 KB total, never recycled -> RenderThread-safe!)
        val SNOW_DARK_SPRITE: Bitmap by lazy { makeSnowSprite(forLightSky = false) }
        val SNOW_LIGHT_SPRITE: Bitmap by lazy { makeSnowSprite(forLightSky = true) }

        fun makeUnitRadial(rgb: Int): RadialGradient = RadialGradient(
            0f, 0f, 1f,
            intArrayOf(rgb or (0xFF shl 24), AndroidColor.TRANSPARENT),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )

        // Pre-baked seamless outer-shoulder liquid-glass sprite fading to 0.000 at equator (zero center veil!)
        fun buildShoulderGlassSprite(size: Int, isDark: Boolean): Bitmap {
            val bmp = createBitmap(size, size)
            val c = AndroidCanvas(bmp)
            val half = size * 0.5f
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            p.shader = RadialGradient(
                half, half, half,
                intArrayOf(
                    AndroidColor.TRANSPARENT,
                    AndroidColor.TRANSPARENT,
                    withAlphaInt(AndroidColor.WHITE, if (isDark) 0.055f else 0.18f),
                    withAlphaInt(AndroidColor.WHITE, if (isDark) 0.20f else 0.48f),
                    withAlphaInt(AndroidColor.WHITE, if (isDark) 0.06f else 0.16f)
                ),
                floatArrayOf(0f, 0.72f, 0.86f, 0.955f, 1f),
                Shader.TileMode.CLAMP
            )
            c.drawCircle(half, half, half, p)

            val mask = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
                shader = LinearGradient(
                    0f, 0f, 0f, half,
                    intArrayOf(AndroidColor.WHITE, withAlphaInt(AndroidColor.WHITE, 0.55f), AndroidColor.TRANSPARENT),
                    floatArrayOf(0f, 0.58f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            c.drawRect(0f, 0f, size.toFloat(), size.toFloat(), mask)
            return bmp
        }

        fun makeSnowSprite(forLightSky: Boolean): Bitmap {
            val size = 48
            val bmp = createBitmap(size, size)
            val g = AndroidCanvas(bmp)
            val c = size * 0.5f
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            p.shader = if (forLightSky) {
                RadialGradient(
                    c, c, c,
                    intArrayOf(0xFFFFFFFF.toInt(), 0xEBFFFFFF.toInt(), 0x3D6896D2, 0x006896D2),
                    floatArrayOf(0.12f, 0.42f, 0.72f, 1f),
                    Shader.TileMode.CLAMP
                )
            } else {
                RadialGradient(
                    c, c, c,
                    intArrayOf(0xFFFFFFFF.toInt(), 0x94E8F4FF.toInt(), 0x00FFFFFF),
                    floatArrayOf(0f, 0.55f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            g.drawRect(0f, 0f, size.toFloat(), size.toFloat(), p)
            return bmp
        }

        val STAR_X = floatArrayOf(-0.52f, -0.22f, 0.26f, 0.50f, -0.40f, -0.05f, 0.12f, 0.42f, -0.58f, 0.56f, -0.18f, 0.38f, -0.48f, 0.48f)
        val STAR_Y = floatArrayOf(-0.28f, -0.58f, -0.52f, -0.22f, -0.48f, -0.64f, -0.58f, -0.38f, -0.04f, -0.02f, -0.46f, -0.14f, 0.18f, 0.20f)
        val STAR_R = floatArrayOf(1.45f, 1.58f, 1.48f, 1.32f, 0.92f, 1.02f, 0.84f, 0.92f, 0.82f, 0.86f, 0.78f, 0.78f, 0.76f, 0.80f)
        val STAR_HERO = booleanArrayOf(true, true, true, true, false, false, false, false, false, false, false, false, false, false)
        val STAR_PH = floatArrayOf(0.4f, 1.9f, 3.1f, 4.5f, 0.8f, 2.4f, 3.7f, 1.1f, 5.0f, 2.9f, 4.2f, 0.3f, 3.3f, 5.4f)
        val STAR_CYC = floatArrayOf(14f, 12f, 15f, 13f, 19f, 17f, 21f, 18f, 20f, 16f, 22f, 20f, 15f, 18f)

        val CLOUD_Y = floatArrayOf(-0.62f, -0.48f, -0.38f, -0.52f, -0.30f)
        val CLOUD_W = floatArrayOf(0.92f, 1.06f, 0.96f, 0.98f, 0.86f)
        val CLOUD_H = floatArrayOf(0.22f, 0.25f, 0.23f, 0.24f, 0.20f)
        val CLOUD_CYC = floatArrayOf(2f, 3f, 4f, 2f, 3f)
        val CLOUD_PH = floatArrayOf(0.14f, 0.36f, 0.58f, 0.78f, 0.94f)
        val CLOUD_DEPTH = floatArrayOf(0.56f, 0.84f, 0.78f, 0.68f, 0.52f)

        val RAIN_X = FloatArray(68) { i -> -0.96f + ((i * 0.351f) % 1.92f) }
        val RAIN_PHASE = FloatArray(68) { i -> (i * 0.137f) % 1f }
        val RAIN_LEN = FloatArray(68) { i ->
            when {
                i >= 52 -> 0.17f + (i % 3) * 0.04f
                i >= 24 -> 0.14f + (i % 3) * 0.035f
                else -> 0.10f + (i % 3) * 0.025f
            }
        }
        val RAIN_CYC = FloatArray(68) { i ->
            when {
                i >= 52 -> 72f + (i % 4) * 6f
                i >= 24 -> 54f + (i % 4) * 6f
                else -> 36f + (i % 3) * 4f
            }
        }
        val RAIN_WIDTH = FloatArray(68) { i -> if (i >= 52) 1.1f else if (i >= 24) 1.02f else 0.76f }
        val RAIN_ALPHA = FloatArray(68) { i -> if (i >= 52) 0.76f else if (i >= 24) 0.72f else 0.44f }
        val RAIN_STORM_ONLY = BooleanArray(68) { it >= 52 }

        val SNOW_X = FloatArray(34) { i -> -0.98f + posMod1(i * 0.61803398875f + 0.13f) * 1.96f }
        val SNOW_PHASE = FloatArray(34) { i -> posMod1(i * 0.38196601125f + 0.07f) }
        val SNOW_R = FloatArray(34) { i -> if (i >= 17) (2.25f + (i % 3) * 0.58f) else (1.28f + (i % 3) * 0.36f) }
        val SNOW_CYC = FloatArray(34) { i -> if (i >= 17) (15f + ((i * 2) % 4) * 3f) else (10f + ((i * 3) % 4) * 2f) }
        val SNOW_SWAY_AMP = FloatArray(34) { i -> 0.055f + (i % 4) * 0.022f }
        val SNOW_SWAY_CYC = FloatArray(34) { i -> 10f + (i % 5) * 3f }
        val SNOW_GLINT = BooleanArray(34) { i -> i >= 17 && (i % 5 == 0) }
        val SNOW_NEAR = BooleanArray(34) { it >= 17 }
    }
}

private fun currentHourInZone(nowMs: Long, zone: ZoneId): Float {
    val zt = Instant.ofEpochMilli(nowMs).atZone(zone)
    return zt.hour + zt.minute / 60f
}

private fun formatExactHour(hourF: Float, is24Hour: Boolean, locale: Locale): String {
    val c = hourF.coerceIn(0f, 24f)
    val totalMin = (c * 60f).roundToInt().coerceIn(0, 1440)
    val h24 = (totalMin / 60) % 24
    val min = totalMin % 60
    if (is24Hour) {
        return String.format(locale, "%02d:%02d", h24, min)
    }
    val suffix = if (h24 < 12) "AM" else "PM"
    val h12 = if (h24 % 12 == 0) 12 else h24 % 12
    return if (min == 0) "$h12 $suffix" else String.format(locale, "%d:%02d %s", h12, min, suffix)
}

private fun formatShortHour(hInt: Int, is24Hour: Boolean, locale: Locale): String {
    val h = hInt.coerceIn(0, 24)
    if (is24Hour) return String.format(locale, "%02d:00", h % 24)
    return when {
        h == 0 || h == 24 -> "12 AM"
        h == 12 -> "12 PM"
        h < 12 -> "$h AM"
        else -> "${h - 12} PM"
    }
}

private fun hourToAngle(hourF: Float): Float {
    val f = (hourF / 24f).coerceIn(-0.024f, 1.024f)
    return ARC_START + f * ARC_SPAN
}

private fun posMod1(v: Float): Float = ((v % 1f) + 1f) % 1f

private fun lerpF(a: Float, b: Float, t: Float): Float = a + (b - a) * t

private fun smoothstepF(e0: Float, e1: Float, x: Float): Float {
    val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

private fun easeOutBackLight(x: Float): Float {
    val t = x.coerceIn(0f, 1f)
    val c1 = 0.72f
    val c3 = c1 + 1f
    val u = t - 1f
    return 1f + c3 * u * u * u + c1 * u * u
}

private fun atanhF(x: Float): Float = (0.5 * kotlin.math.ln((1.0 + x) / (1.0 - x))).toFloat()

private fun centerSafeAtten(nx: Float, ny: Float): Float {
    val d = hypot(nx / 0.48f, ny / 0.56f)
    return 0.14f + 0.86f * smoothstepF(0.68f, 1.15f, d)
}

private fun relLum(argb: Int): Float {
    fun lin(ch: Int): Float {
        val s = ch / 255f
        return if (s <= 0.03928f) s / 12.92f else ((s + 0.055f) / 1.055f).pow(2.4f)
    }
    return 0.2126f * lin(AndroidColor.red(argb)) +
        0.7152f * lin(AndroidColor.green(argb)) +
        0.0722f * lin(AndroidColor.blue(argb))
}

private fun withAlphaInt(argb: Int, alpha: Float): Int {
    val a = (alpha * 255f).toInt().coerceIn(0, 255)
    return (a shl 24) or (argb and 0x00FFFFFF)
}

private fun mixRgbInt(c1: Int, c2: Int, t: Float): Int {
    val f = t.coerceIn(0f, 1f)
    val r = (AndroidColor.red(c1) + (AndroidColor.red(c2) - AndroidColor.red(c1)) * f).toInt().coerceIn(0, 255)
    val g = (AndroidColor.green(c1) + (AndroidColor.green(c2) - AndroidColor.green(c1)) * f).toInt().coerceIn(0, 255)
    val b = (AndroidColor.blue(c1) + (AndroidColor.blue(c2) - AndroidColor.blue(c1)) * f).toInt().coerceIn(0, 255)
    return AndroidColor.rgb(r, g, b)
}

private fun fitEllipsis(paint: Paint, text: String, maxW: Float): String {
    if (paint.measureText(text) <= maxW) return text
    var lo = 0
    var hi = text.length
    while (lo < hi) {
        val mid = (lo + hi + 1) ushr 1
        if (paint.measureText(text.substring(0, mid) + "…") <= maxW) lo = mid else hi = mid - 1
    }
    return text.substring(0, max(1, lo)) + "…"
}
