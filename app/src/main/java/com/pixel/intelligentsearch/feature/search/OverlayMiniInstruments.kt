package com.pixel.intelligentsearch.feature.search

import android.content.Intent
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pixel.intelligentsearch.core.haptics.PixelHapticEngine
import com.pixel.intelligentsearch.core.search.ColorContrastMath
import com.pixel.intelligentsearch.core.search.CurrencyInstrumentData
import com.pixel.intelligentsearch.core.search.SearchMiniInstrument
import com.pixel.intelligentsearch.core.search.WorldClockInstrumentData
import com.pixel.intelligentsearch.core.system.launchSafeIntent
import com.pixel.intelligentsearch.core.theme.GoogleSansFlex
import com.pixel.intelligentsearch.core.theme.mcu.Hct
import com.pixel.intelligentsearch.core.theme.raisedContainer
import com.pixel.intelligentsearch.core.ui.copyAnswerText
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import com.pixel.intelligentsearch.feature.search.today.DialPillButton
import com.pixel.intelligentsearch.feature.settings.bouncyClickable
import kotlinx.coroutines.delay
import java.text.DecimalFormatSymbols
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.util.Currency
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/*
 * Phase 3 Interactive Tactile Search Mini-Instruments by NG Designs:
 * 1. World-Clock Overlap Scrubber (24h twilight bar, 15-min shared-daytime bracket, haptic detents, Schedule Meeting)
 * 2. Live Tip / Split-Bill Stepper (15/18/20/25% pills, ÷ 1..20 stepper, Copy & live Feed into =)
 * 3. Live Currency Conversion Stepper (USD ⇄ EUR swap, amount presets, Copy & live Feed into =)
 * 4. Material You Color & Contrast Studio (live HCT T0-T100 slider, alpha-aware WCAG Light/Dark badges, HEX/RGB/HSL copy)
 */

private val TWILIGHT_STOPS = listOf(
    Color(0xFF141933),
    Color(0xFF1D2752),
    Color(0xFF7B5785),
    Color(0xFFF0A45E),
    Color(0xFF7CB7F4),
    Color(0xFF5EA6F0),
    Color(0xFFF09565),
    Color(0xFF5A3F75),
    Color(0xFF182046),
    Color(0xFF141933)
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WorldClockOverlapCard(
    data: WorldClockInstrumentData,
    is24Hour: Boolean,
    onCloseKeyboard: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val view = LocalView.current
    val scheme = MaterialTheme.colorScheme
    val localZone = remember { ZoneId.systemDefault() }
    val sourceZone = remember(data.sourceZoneId, localZone) {
        data.sourceZoneId?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: localZone
    }
    val targetZone = remember(data.targetZoneId, localZone) {
        runCatching { ZoneId.of(data.targetZoneId) }.getOrDefault(localZone)
    }
    val sourceTitle = data.sourceLabel ?: "Your Time"

    val baseInstant = remember(data.sourceZoneId, data.targetZoneId, data.initialEpochMillis) {
        data.initialEpochMillis?.let(Instant::ofEpochMilli) ?: Instant.now()
    }
    val baseSourceZdt = remember(baseInstant, sourceZone) { baseInstant.atZone(sourceZone) }
    val defaultMinute = remember(baseSourceZdt) {
        (baseSourceZdt.hour * 60 + baseSourceZdt.minute).coerceIn(0, 23 * 60 + 59)
    }

    var scrubbedMinute by remember(data.sourceZoneId, data.targetZoneId, data.initialEpochMillis) {
        mutableIntStateOf(defaultMinute)
    }
    var lastDetentHalfHour by remember(data.sourceZoneId, data.targetZoneId, data.initialEpochMillis) {
        mutableIntStateOf(defaultMinute / 30)
    }

    val sourceDate = baseSourceZdt.toLocalDate()
    val scrubbedSource = remember(sourceDate, scrubbedMinute, sourceZone) {
        ZonedDateTime.of(sourceDate, LocalTime.of(scrubbedMinute / 60, scrubbedMinute % 60), sourceZone)
    }
    val scrubbedTarget = remember(scrubbedSource, targetZone) {
        scrubbedSource.withZoneSameInstant(targetZone)
    }
    val todayInLocal = remember(localZone) { Instant.now().atZone(localZone).toLocalDate() }
    val sourceDayDiff = ChronoUnit.DAYS.between(todayInLocal, scrubbedSource.toLocalDate())
    val sourceDayTag = relativeDayTag(sourceDayDiff)
    // Always compute both tiles' day badges relative to todayInLocal so two-zone conversions never contradict each other.
    val targetDayDiff = ChronoUnit.DAYS.between(todayInLocal, scrubbedTarget.toLocalDate())
    val targetDayTag = relativeDayTag(targetDayDiff)

    val offsetMinutes = (scrubbedTarget.offset.totalSeconds - scrubbedSource.offset.totalSeconds) / 60
    val offsetLabel = remember(offsetMinutes) {
        val sign = if (offsetMinutes >= 0) "+" else "−"
        val absM = abs(offsetMinutes)
        val h = absM / 60
        val m = absM % 60
        if (m == 0) "${sign}${h}h" else "${sign}${h}h ${m}m"
    }

    val sourceHourFloat = scrubbedSource.hour + scrubbedSource.minute / 60f
    val targetHourFloat = scrubbedTarget.hour + scrubbedTarget.minute / 60f
    val goodOverlap = sourceHourFloat >= 8f && sourceHourFloat < 21f &&
        targetHourFloat >= 8f && targetHourFloat < 21f

    // 96 15-minute slots matching the 15-minute scrubber snaps and fractional zones like Nepal (+5:45).
    val overlapSpans = remember(sourceDate, sourceZone, targetZone) {
        computeSharedDaytimeSpans(sourceDate, sourceZone, targetZone)
    }

    val isAtInitial = abs(scrubbedMinute - defaultMinute) < 15
    val resetLabel = if (data.isLiveClock) "Now" else "Reset"

    val scrubToMinute: (Int) -> Unit = { rawMin ->
        val snapped = ((rawMin / 15f).roundToInt() * 15).coerceIn(0, 23 * 60 + 45)
        if (snapped != scrubbedMinute) {
            scrubbedMinute = snapped
            val half = snapped / 30
            if (half != lastDetentHalfHour) {
                lastDetentHalfHour = half
                runCatching { PixelHapticEngine.get(context).performFanPass(view) }
            }
        }
    }
    val latestScrubToMinute by rememberUpdatedState(scrubToMinute)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(scheme.raisedContainer)
            .border(1.dp, scheme.outlineVariant.copy(alpha = 0.24f), RoundedCornerShape(24.dp))
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = "WORLD CLOCK OVERLAP",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp,
                color = scheme.primary
            )
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        if (goodOverlap) scheme.tertiaryContainer else scheme.surfaceContainerHighest
                    )
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            ) {
                Text(
                    text = if (goodOverlap) "Good overlap window" else "Off-hours for one side",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (goodOverlap) scheme.onTertiaryContainer else scheme.onSurfaceVariant
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ClockReadoutTile(
                city = sourceTitle,
                dayTag = sourceDayTag,
                timeText = formatClockTime(scrubbedSource.toLocalTime(), is24Hour),
                note = dayPeriodNote(sourceHourFloat),
                modifier = Modifier.weight(1f)
            )
            ClockReadoutTile(
                city = data.targetLabel,
                dayTag = targetDayTag,
                timeText = formatClockTime(scrubbedTarget.toLocalTime(), is24Hour),
                note = "$offsetLabel · ${dayPeriodNote(targetHourFloat)}",
                modifier = Modifier.weight(1f)
            )
        }

        // Tactile 24-hour Twilight Gradient Slider (48 dp target + standard TalkBack adjustable semantics)
        val twilightBrush = remember { Brush.horizontalGradient(TWILIGHT_STOPS) }
        val overlapFill = scheme.tertiary.copy(alpha = 0.30f)
        val overlapEdge = scheme.tertiary
        val thumbFill = scheme.primary
        val thumbRing = scheme.onPrimary

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .semantics(mergeDescendants = true) {
                        contentDescription = "World clock time scrubber for $sourceTitle and ${data.targetLabel}"
                        stateDescription = "$sourceTitle ${formatClockTime(scrubbedSource.toLocalTime(), is24Hour)}, ${data.targetLabel} ${formatClockTime(scrubbedTarget.toLocalTime(), is24Hour)} $targetDayTag"
                        progressBarRangeInfo = ProgressBarRangeInfo(
                            current = scrubbedMinute.toFloat(),
                            range = 0f..1425f,
                            steps = 95
                        )
                        setProgress { targetVal ->
                            latestScrubToMinute(targetVal.roundToInt().coerceIn(0, 1425))
                            true
                        }
                        customActions = listOf(
                            CustomAccessibilityAction("Earlier 1 hour") {
                                scrubbedMinute = (scrubbedMinute - 60 + 1440) % 1440
                                true
                            },
                            CustomAccessibilityAction("Later 1 hour") {
                                scrubbedMinute = (scrubbedMinute + 60) % 1440
                                true
                            },
                            CustomAccessibilityAction(if (data.isLiveClock) "Reset to now" else "Reset time") {
                                scrubbedMinute = defaultMinute
                                true
                            }
                        )
                    }
                    .pointerInput(data.sourceZoneId, data.targetZoneId, data.initialEpochMillis) {
                        detectTapGestures { offset ->
                            if (size.width > 0) {
                                val frac = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                                latestScrubToMinute((frac * 1439f).roundToInt())
                            }
                        }
                    }
                    .pointerInput(data.sourceZoneId, data.targetZoneId, data.initialEpochMillis) {
                        detectHorizontalDragGestures { change, _ ->
                            if (size.width > 0) {
                                val frac = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                                latestScrubToMinute((frac * 1439f).roundToInt())
                                change.consume()
                            }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.fillMaxWidth().height(42.dp)) {
                    val barH = 30.dp.toPx()
                    val barTop = (size.height - barH) * 0.5f
                    val radius = CornerRadius(barH * 0.5f, barH * 0.5f)
                    drawRoundRect(
                        brush = twilightBrush,
                        topLeft = Offset(0f, barTop),
                        size = Size(size.width, barH),
                        cornerRadius = radius
                    )
                    for ((startFrac, endFrac) in overlapSpans) {
                        val x0 = startFrac * size.width
                        val w = ((endFrac - startFrac) * size.width).coerceAtLeast(2f)
                        drawRect(
                            color = overlapFill,
                            topLeft = Offset(x0, barTop),
                            size = Size(w, barH)
                        )
                        drawLine(
                            color = overlapEdge,
                            start = Offset(x0, barTop),
                            end = Offset(x0, barTop + barH),
                            strokeWidth = 2.dp.toPx()
                        )
                        drawLine(
                            color = overlapEdge,
                            start = Offset(x0 + w, barTop),
                            end = Offset(x0 + w, barTop + barH),
                            strokeWidth = 2.dp.toPx()
                        )
                    }
                    val thumbFrac = (scrubbedMinute / 1440f).coerceIn(0f, 1f)
                    val tx = (thumbFrac * size.width).coerceIn(9.dp.toPx(), size.width - 9.dp.toPx())
                    val thumbW = 16.dp.toPx()
                    val thumbH = 38.dp.toPx()
                    drawRoundRect(
                        color = thumbRing,
                        topLeft = Offset(tx - thumbW * 0.5f - 2.dp.toPx(), (size.height - thumbH) * 0.5f - 2.dp.toPx()),
                        size = Size(thumbW + 4.dp.toPx(), thumbH + 4.dp.toPx()),
                        cornerRadius = CornerRadius(thumbW * 0.6f, thumbW * 0.6f)
                    )
                    drawRoundRect(
                        color = thumbFill,
                        topLeft = Offset(tx - thumbW * 0.5f, (size.height - thumbH) * 0.5f),
                        size = Size(thumbW, thumbH),
                        cornerRadius = CornerRadius(thumbW * 0.5f, thumbW * 0.5f)
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                val ticks = if (is24Hour) {
                    arrayOf("00", "04", "08", "12", "16", "20", "24")
                } else {
                    arrayOf("12a", "4a", "8a", "12p", "4p", "8p", "12a")
                }
                for (t in ticks) {
                    Text(
                        text = t,
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant,
                        fontSize = 10.sp
                    )
                }
            }
        }

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            DialPillButton(
                label = "Schedule Meeting",
                icon = Symbols.Filled.Event,
                emphasized = true
            ) {
                onCloseKeyboard()
                // Never schedule a live-clock scrubbed meeting in the past: roll earlier-than-now picks forward +1 day.
                val nowMs = System.currentTimeMillis()
                var startZdt = scrubbedSource
                if (startZdt.toInstant().toEpochMilli() < nowMs - 60_000L) {
                    startZdt = startZdt.plusDays(1)
                }
                val startMs = startZdt.toInstant().toEpochMilli()
                val intent = Intent(Intent.ACTION_INSERT)
                    .setData(CalendarContract.Events.CONTENT_URI)
                    .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, startMs)
                    .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, startMs + 3_600_000L)
                    .putExtra(CalendarContract.Events.TITLE, "Meeting (${data.targetLabel})")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (!launchSafeIntent(context, intent)) {
                    Toast.makeText(context, "Install a calendar app to schedule meetings.", Toast.LENGTH_SHORT).show()
                }
            }
            if (!isAtInitial) {
                DialPillButton(label = resetLabel, icon = Symbols.Outlined.Schedule) {
                    scrubbedMinute = defaultMinute
                }
            }
            DialPillButton(label = "Clock", icon = Symbols.Filled.Alarm) {
                onCloseKeyboard()
                if (!launchSafeIntent(context, Intent(AlarmClock.ACTION_SHOW_ALARMS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))) {
                    Toast.makeText(context, "Install a clock app to open alarms.", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}

private fun relativeDayTag(dayDiff: Long): String = when {
    dayDiff == 0L -> "Today"
    dayDiff == 1L -> "Tomorrow"
    dayDiff == -1L -> "Yesterday"
    dayDiff > 1L -> "+${dayDiff}d"
    else -> "${dayDiff}d"
}

@Composable
private fun ClockReadoutTile(
    city: String,
    dayTag: String,
    timeText: String,
    note: String,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(scheme.surfaceContainerLow)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = city,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = scheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = dayTag,
                style = MaterialTheme.typography.labelSmall,
                color = scheme.primary,
                maxLines = 1
            )
        }
        Text(
            text = timeText,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            fontFamily = GoogleSansFlex,
            color = scheme.onSurface,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(
                minFontSize = 10.sp,
                maxFontSize = 22.sp,
                stepSize = 0.5.sp
            )
        )
        Text(
            text = note,
            style = MaterialTheme.typography.labelSmall,
            color = scheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private fun computeSharedDaytimeSpans(
    sourceDate: LocalDate,
    sourceZone: ZoneId,
    targetZone: ZoneId
): List<Pair<Float, Float>> {
    val spans = ArrayList<Pair<Float, Float>>(2)
    var spanStart: Float? = null
    for (slot in 0 until 96) {
        val src = ZonedDateTime.of(sourceDate, LocalTime.of(slot / 4, (slot % 4) * 15), sourceZone)
        val target = src.withZoneSameInstant(targetZone)
        val sh = src.hour + src.minute / 60f
        val th = target.hour + target.minute / 60f
        val good = sh >= 8f && sh < 21f && th >= 8f && th < 21f
        if (good && spanStart == null) {
            spanStart = slot / 96f
        } else if (!good && spanStart != null) {
            spans.add(spanStart to (slot / 96f))
            spanStart = null
        }
    }
    if (spanStart != null) spans.add(spanStart to 1f)
    return spans
}

private fun formatClockTime(time: LocalTime, is24Hour: Boolean): String = if (is24Hour) {
    String.format(Locale.US, "%02d:%02d", time.hour, time.minute)
} else {
    val ampm = if (time.hour < 12) "AM" else "PM"
    val h12 = if (time.hour % 12 == 0) 12 else time.hour % 12
    String.format(Locale.US, "%d:%02d %s", h12, time.minute, ampm)
}

private fun dayPeriodNote(hour: Float): String = when {
    hour in 9f..17.99f -> "Work hours"
    hour in 7f..21.99f -> "Awake hours"
    else -> "Late night"
}

// -------------------------------------------------------------------------------------------------
// 2. LIVE TIP / SPLIT-BILL STEPPER
// -------------------------------------------------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TipSplitInstrumentCard(
    data: SearchMiniInstrument.TipSplit,
    onFeedIntoCalculator: (String) -> Unit,
    onCopiedText: (String) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    var tipPercent by remember(data) { mutableIntStateOf(data.initialTipPercent) }
    var splitWays by remember(data) { mutableIntStateOf(data.initialSplitWays) }
    var copiedFeedback by remember { mutableStateOf(false) }

    LaunchedEffect(copiedFeedback) {
        if (copiedFeedback) {
            delay(1_800L)
            copiedFeedback = false
        }
    }

    val tipAmount = data.billAmount * (tipPercent / 100.0)
    val totalAmount = data.billAmount + tipAmount
    val perPerson = totalAmount / splitWays.coerceAtLeast(1)
    val sym = data.currencySymbol
    val perPersonStr = formatMoney(sym, perPerson)
    val totalStr = formatMoney(sym, totalAmount)
    val tipStr = formatMoney(sym, tipAmount)
    val subtotalStr = formatMoney(sym, data.billAmount)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(scheme.raisedContainer)
            .border(1.dp, scheme.outlineVariant.copy(alpha = 0.24f), RoundedCornerShape(24.dp))
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = "TIP & SPLIT CALCULATOR",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.8.sp,
            color = scheme.primary
        )

        // FlowRow reflows gracefully at 360dp / 2.0x font scale so the hero figure never clips mid-digit.
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(modifier = Modifier.widthIn(min = 140.dp)) {
                Text(
                    text = perPersonStr,
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    fontFamily = GoogleSansFlex,
                    color = scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (splitWays == 1) "total on $subtotalStr" else "per person · $splitWays ways on $subtotalStr",
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            SplitStepper(
                value = splitWays,
                onDecrement = { if (splitWays > 1) splitWays-- },
                onIncrement = { if (splitWays < 20) splitWays++ }
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            MiniStatTile("Subtotal", subtotalStr, Modifier.weight(1f))
            MiniStatTile("Tip ($tipPercent%)", tipStr, Modifier.weight(1f))
            MiniStatTile("Total", totalStr, Modifier.weight(1f))
        }

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            for (pct in intArrayOf(15, 18, 20, 25)) {
                DialPillButton(
                    label = "$pct%",
                    emphasized = tipPercent == pct,
                    toggledOn = tipPercent == pct
                ) { tipPercent = pct }
            }
            val copyLabel = if (splitWays > 1) "Copy Each" else "Copy Total"
            DialPillButton(
                label = if (copiedFeedback) "Copied" else copyLabel,
                icon = if (copiedFeedback) Symbols.Filled.Check else Symbols.Filled.ContentCopy
            ) {
                val value = String.format(Locale.US, "%.2f", if (splitWays > 1) perPerson else totalAmount)
                if (copyAnswerText(context, value, if (splitWays > 1) "Per Person Total" else "Bill Total")) {
                    onCopiedText(value)
                    copiedFeedback = true
                }
            }
            DialPillButton(
                label = "Feed into =",
                icon = Symbols.Filled.Calculate
            ) {
                // Feed a real evaluable expression so MathResultOneBox renders live immediately alongside the keypad.
                val billExpr = formatFeedNumber(data.billAmount)
                val expr = when {
                    tipPercent == 0 && splitWays == 1 -> "$billExpr + 0"
                    tipPercent == 0 -> "$billExpr / $splitWays"
                    splitWays == 1 -> "$billExpr + $tipPercent%"
                    else -> "($billExpr + $tipPercent%) / $splitWays"
                }
                onFeedIntoCalculator(expr)
            }
        }
    }
}

@Composable
private fun SplitStepper(
    value: Int,
    onDecrement: () -> Unit,
    onIncrement: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(22.dp))
            .background(scheme.surfaceContainerLow)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .then(
                    if (value > 1) {
                        Modifier.bouncyClickable(shape = CircleShape, role = Role.Button, onClick = onDecrement)
                    } else {
                        Modifier.semantics { disabled() }
                    }
                )
                .semantics { contentDescription = "Decrease people split" },
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(scheme.surfaceContainerHigh.copy(alpha = if (value > 1) 1f else 0.45f)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "−",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = scheme.onSurface.copy(alpha = if (value > 1) 1f else 0.45f)
                )
            }
        }
        Text(
            text = "÷ $value",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = scheme.onSurface,
            maxLines = 1,
            modifier = Modifier.widthIn(min = 38.dp).padding(horizontal = 4.dp)
        )
        Box(
            modifier = Modifier
                .size(48.dp)
                .then(
                    if (value < 20) {
                        Modifier.bouncyClickable(shape = CircleShape, role = Role.Button, onClick = onIncrement)
                    } else {
                        Modifier.semantics { disabled() }
                    }
                )
                .semantics { contentDescription = "Increase people split" },
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(scheme.surfaceContainerHigh.copy(alpha = if (value < 20) 1f else 0.45f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Symbols.Outlined.Add,
                    contentDescription = null,
                    tint = scheme.onSurface.copy(alpha = if (value < 20) 1f else 0.45f),
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

@Composable
private fun MiniStatTile(label: String, value: String, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(scheme.surfaceContainerLow)
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = scheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            value,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            fontFamily = GoogleSansFlex,
            color = scheme.onSurface,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(
                minFontSize = 9.sp,
                maxFontSize = 14.sp,
                stepSize = 0.5.sp
            )
        )
    }
}

private fun formatMoney(symbol: String, value: Double): String =
    "$symbol${String.format(Locale.US, "%,.2f", value)}"

/**
 * Compact decimal representation for calculator expressions using the device's decimal separator
 * (so European decimal-comma locales never misread 3-decimal dot rates like `1.365` as `1365`)
 * while preserving fractional precision on small or 3-decimal currency amounts.
 */
private fun formatFeedNumber(value: Double, maxDecimals: Int = 4): String {
    if (!value.isFinite() || value == 0.0) return "0"
    val decimals = when {
        abs(value) < 0.01 -> maxOf(maxDecimals, 6)
        abs(value) < 1.0 -> maxOf(maxDecimals, 4)
        else -> maxDecimals
    }
    val raw = String.format(Locale.US, "%.${decimals}f", value)
        .trimEnd('0')
        .trimEnd('.')
        .ifEmpty { "0" }
    val sep = DecimalFormatSymbols.getInstance(Locale.getDefault()).decimalSeparator
    return if (sep == ',') raw.replace('.', ',') else raw
}

// -------------------------------------------------------------------------------------------------
// 3. LIVE CURRENCY STEPPER (UPGRADES "100 usd to eur" WITH 1-TAP SWAP & QUICK PRESETS)
// -------------------------------------------------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CurrencyStepperCard(
    data: CurrencyInstrumentData,
    onFeedIntoCalculator: (String) -> Unit,
    onCopiedText: (String) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    // Key on query identity (from/to/amount) rather than full CurrencyInstrumentData so live ECB rate arrivals
    // update the conversion smoothly without wiping the user's active swap or chosen preset amount.
    var swapped by remember(data.fromCode, data.toCode, data.amount) { mutableStateOf(false) }
    var activeAmount by remember(data.fromCode, data.toCode, data.amount) { mutableDoubleStateOf(data.amount) }
    var copiedFeedback by remember { mutableStateOf(false) }

    LaunchedEffect(copiedFeedback) {
        if (copiedFeedback) {
            delay(1_800L)
            copiedFeedback = false
        }
    }

    val from = if (swapped) data.toCode else data.fromCode
    val to = if (swapped) data.fromCode else data.toCode
    val effRate = if (swapped) {
        if (data.unitRate > 0.0) 1.0 / data.unitRate else 0.0
    } else data.unitRate
    val converted = activeAmount * effRate

    val resultText = formatCurrencyAmount(converted, to)
    val amountText = formatCurrencyAmount(activeAmount, from)
    val rateDecimals = when {
        effRate > 0.0 && effRate < 0.001 -> 6
        effRate > 0.0 && effRate < 0.01 -> 5
        else -> 4
    }
    val rateStr = String.format(Locale.US, "1 %s = %,.${rateDecimals}f %s", from, effRate, to)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(scheme.raisedContainer)
            .border(1.dp, scheme.outlineVariant.copy(alpha = 0.24f), RoundedCornerShape(24.dp))
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = "CURRENCY CONVERSION",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp,
                color = scheme.primary
            )
            Text(
                text = data.ratesLabel,
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant
            )
        }

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(modifier = Modifier.widthIn(min = 140.dp)) {
                Text(
                    text = resultText,
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    fontFamily = GoogleSansFlex,
                    color = scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "$amountText · $rateStr",
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            DialPillButton(
                label = "$from ⇄ $to",
                icon = Symbols.Filled.SyncAlt,
                emphasized = true,
                contentDesc = "Swap $from and $to"
            ) { swapped = !swapped }
        }

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            for (preset in doubleArrayOf(50.0, 100.0, 250.0, 500.0)) {
                val selected = abs(activeAmount - preset) < 0.001
                DialPillButton(
                    label = preset.toInt().toString(),
                    toggledOn = selected
                ) { activeAmount = preset }
            }
            if (abs(activeAmount - data.amount) >= 0.001) {
                DialPillButton(label = "Reset") { activeAmount = data.amount }
            }
            DialPillButton(
                label = if (copiedFeedback) "Copied" else "Copy",
                icon = if (copiedFeedback) Symbols.Filled.Check else Symbols.Filled.ContentCopy
            ) {
                if (copyAnswerText(context, resultText, "Currency Conversion")) {
                    onCopiedText(resultText)
                    copiedFeedback = true
                }
            }
            DialPillButton(
                label = "Feed into =",
                icon = Symbols.Filled.Calculate,
                enabled = effRate > 0.0
            ) {
                // Feed an evaluable locale-safe multiplication expression so MathResultOneBox computes live with the keypad open.
                val amt = formatFeedNumber(activeAmount, maxDecimals = 4)
                val rt = formatFeedNumber(effRate, maxDecimals = 6)
                onFeedIntoCalculator("$amt * $rt")
            }
        }
    }
}

private fun formatCurrencyAmount(value: Double, code: String): String {
    val defaultDecimals = runCatching {
        Currency.getInstance(code.uppercase(Locale.ROOT)).defaultFractionDigits.coerceIn(0, 3)
    }.getOrDefault(2)
    val decimals = if (defaultDecimals > 0 && abs(value) > 0.0 && abs(value) < 0.01) 4 else defaultDecimals
    return String.format(Locale.US, "%,.${decimals}f %s", value, code)
}

// -------------------------------------------------------------------------------------------------
// 4. MATERIAL YOU COLOR & CONTRAST STUDIO CARD
// -------------------------------------------------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun ColorStudioCard(
    data: SearchMiniInstrument.ColorStudio,
    onCopiedText: (String) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val view = LocalView.current
    val scheme = MaterialTheme.colorScheme
    val baseAlpha = remember(data.argb) { (data.argb ushr 24) and 0xFF }
    val baseHct = remember(data.argb) { Hct.fromInt(data.argb) }
    val initialTone = remember(baseHct) { baseHct.tone.toFloat().coerceIn(0f, 100f) }

    var tone by remember(data.argb) { mutableFloatStateOf(initialTone) }
    var lastDetentTone by remember(data.argb) { mutableIntStateOf((initialTone / 5f).roundToInt()) }
    var copiedTag by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(copiedTag) {
        if (copiedTag != null) {
            delay(1_800L)
            copiedTag = null
        }
    }

    val activeArgb = remember(data.argb, baseHct, baseAlpha, tone) {
        if (abs(tone - initialTone) < 0.5f) data.argb
        else ColorContrastMath.atHctTone(baseHct, baseAlpha, tone.toDouble())
    }
    val activeHct = remember(activeArgb) { Hct.fromInt(activeArgb) }
    val hexStr = remember(activeArgb) { ColorContrastMath.formatHex(activeArgb) }
    val rgbStr = remember(activeArgb) { ColorContrastMath.formatRgb(activeArgb) }
    val hslStr = remember(activeArgb) { ColorContrastMath.formatHsl(activeArgb) }

    // Composite swatch over card backdrop before choosing WCAG-optimal ink (fixes translucent & mid-tone T52-T65 colors).
    val backdropArgb = scheme.raisedContainer.toArgb()
    val heroInk = remember(activeArgb, backdropArgb) {
        val composited = ColorContrastMath.compositeOver(activeArgb, backdropArgb)
        val darkInk = 0xFF14151A.toInt()
        val whiteInk = 0xFFFFFFFF.toInt()
        if (ColorContrastMath.contrastRatio(darkInk, composited) >= ColorContrastMath.contrastRatio(whiteInk, composited)) {
            Color(darkInk)
        } else {
            Color(whiteInk)
        }
    }

    val contrastLight = remember(activeArgb) { ColorContrastMath.contrastRatio(activeArgb, 0xFFFFFFFF.toInt()) }
    val contrastDark = remember(activeArgb) { ColorContrastMath.contrastRatio(activeArgb, 0xFF121216.toInt()) }

    val toneRampBrush = remember(baseHct, baseAlpha) {
        val stops = (0..10).map { idx ->
            Color(ColorContrastMath.atHctTone(baseHct, baseAlpha, idx * 10.0))
        }
        Brush.horizontalGradient(stops)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(scheme.raisedContainer)
            .border(1.dp, scheme.outlineVariant.copy(alpha = 0.24f), RoundedCornerShape(24.dp))
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = "MATERIAL YOU COLOR STUDIO",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp,
                color = scheme.primary
            )
            Text(
                text = "HCT T${tone.roundToInt()}",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = scheme.onSurfaceVariant
            )
        }

        // Dynamic Swatch Hero (FlowRow prevents long rgba/hsl labels from crushing #HEX at 360dp / 2.0x font scale)
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(Color(activeArgb))
                .border(1.dp, scheme.outlineVariant.copy(alpha = 0.28f), RoundedCornerShape(18.dp))
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Column(modifier = Modifier.widthIn(min = 132.dp)) {
                Text(
                    text = hexStr,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    color = heroInk,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "$rgbStr · $hslStr",
                    style = MaterialTheme.typography.bodySmall,
                    color = heroInk.copy(alpha = 0.90f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Column {
                Text(
                    text = "H ${activeHct.hue.roundToInt()}° · C ${activeHct.chroma.roundToInt()}",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = heroInk,
                    maxLines = 1
                )
                Text(
                    text = data.originalLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = heroInk.copy(alpha = 0.86f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // WCAG 2.1 Contrast Badges against Light & Dark Surfaces
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            WcagBadgeTile(
                surfaceLabel = "On Light",
                surfaceBg = Color.White,
                surfaceFg = Color(0xFF191C22),
                ratio = contrastLight,
                modifier = Modifier.weight(1f)
            )
            WcagBadgeTile(
                surfaceLabel = "On Dark",
                surfaceBg = Color(0xFF121216),
                surfaceFg = Color(0xFFF0EFF4),
                ratio = contrastDark,
                modifier = Modifier.weight(1f)
            )
        }

        // Material You T0-T100 HCT Tone Ramp + Slider
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(16.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(toneRampBrush)
                    .border(1.dp, scheme.outlineVariant.copy(alpha = 0.25f), RoundedCornerShape(8.dp))
            )
            val toneSliderState = remember(data.argb) {
                SliderState(tone, 0, 0f..100f)
            }
            LaunchedEffect(tone) {
                if (toneSliderState.value != tone) toneSliderState.value = tone
            }
            Slider(
                state = toneSliderState,
                onValueChange = { next ->
                    val clamped = next.coerceIn(0f, 100f)
                    toneSliderState.value = clamped
                    tone = clamped
                    val det = (clamped / 5f).roundToInt()
                    if (det != lastDetentTone) {
                        lastDetentTone = det
                        runCatching { PixelHapticEngine.get(context).performFanPass(view) }
                    }
                },
                colors = SliderDefaults.colors(
                    thumbColor = scheme.primary,
                    activeTrackColor = scheme.primary,
                    inactiveTrackColor = scheme.surfaceContainerHighest
                ),
                modifier = Modifier.semantics {
                    contentDescription = "Material You tone slider"
                    stateDescription = "Tone ${tone.roundToInt()}"
                }
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                for (t in arrayOf("T0", "T20", "T40", "T60", "T80", "T95", "T100")) {
                    Text(t, style = MaterialTheme.typography.labelSmall, fontSize = 10.sp, color = scheme.onSurfaceVariant)
                }
            }
        }

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            DialPillButton(
                label = if (copiedTag == "HEX") "Copied HEX" else "Copy HEX",
                icon = if (copiedTag == "HEX") Symbols.Filled.Check else Symbols.Filled.ContentCopy,
                emphasized = true
            ) {
                if (copyAnswerText(context, hexStr, "Hex Color")) {
                    onCopiedText(hexStr)
                    copiedTag = "HEX"
                }
            }
            DialPillButton(
                label = if (copiedTag == "RGB") "Copied RGB" else "Copy RGB",
                icon = if (copiedTag == "RGB") Symbols.Filled.Check else Symbols.Filled.ContentCopy
            ) {
                if (copyAnswerText(context, rgbStr, "RGB Color")) {
                    onCopiedText(rgbStr)
                    copiedTag = "RGB"
                }
            }
            DialPillButton(
                label = if (copiedTag == "HSL") "Copied HSL" else "Copy HSL",
                icon = if (copiedTag == "HSL") Symbols.Filled.Check else Symbols.Filled.ContentCopy
            ) {
                if (copyAnswerText(context, hslStr, "HSL Color")) {
                    onCopiedText(hslStr)
                    copiedTag = "HSL"
                }
            }
            if (abs(tone - initialTone) >= 1f) {
                DialPillButton(label = "Reset") {
                    tone = initialTone
                }
            }
        }
    }
}

@Composable
private fun WcagBadgeTile(
    surfaceLabel: String,
    surfaceBg: Color,
    surfaceFg: Color,
    ratio: Double,
    modifier: Modifier = Modifier
) {
    val grade = ColorContrastMath.wcagGrade(ratio)
    // Distinct WCAG-compliant badge hues: green for AAA/AA, dark amber for AA Large, crimson for Fail (all >= 5:1 vs white).
    val badgeBg = when {
        ratio >= 4.5 -> Color(0xFF1B5E38)
        ratio >= 3.0 -> Color(0xFF8A4B00)
        else -> Color(0xFF8C2214)
    }
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(surfaceBg)
            .border(1.dp, surfaceFg.copy(alpha = 0.14f), RoundedCornerShape(14.dp))
            .padding(horizontal = 11.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = surfaceLabel,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = surfaceFg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(badgeBg)
                .padding(horizontal = 7.dp, vertical = 2.dp)
        ) {
            Text(
                text = String.format(Locale.US, "%.1f:1 %s", ratio, grade),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
