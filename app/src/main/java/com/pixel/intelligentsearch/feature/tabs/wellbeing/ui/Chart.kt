package com.pixel.intelligentsearch.feature.tabs.wellbeing.ui

import androidx.core.content.edit
import com.pixel.intelligentsearch.feature.tabs.ui.*
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.indication
import com.pixel.intelligentsearch.core.ui.expressive.expressivePress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.pixel.intelligentsearch.core.wellbeing.DaySummary
import com.pixel.intelligentsearch.feature.tabs.wellbeing.model.Fmt
import com.pixel.intelligentsearch.feature.tabs.wellbeing.model.Period
import com.pixel.intelligentsearch.feature.tabs.wellbeing.model.Range
import com.pixel.intelligentsearch.feature.tabs.wellbeing.model.WellbeingModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

private val PLOT = 132.dp

/** Consistent intensity levels for the Month calendar heatmap anchored to Daily Goal or Usual Day. */
internal enum class HeatmapLevel { Empty, Calm, Moderate, Usual, Over }

/**
 * Maps a day's screen time [sec] onto a fixed tonal ramp relative to [anchorSec] (the user's Daily Goal or Usual Day)
 * so every month uses the same visual scale instead of rescaling to its own maximum.
 */
internal fun monthHeatmapLevel(sec: Int, anchorSec: Double): HeatmapLevel {
    if (sec < 60) return HeatmapLevel.Empty
    val base = anchorSec.coerceAtLeast(1800.0)
    val ratio = sec.toDouble() / base
    return when {
        ratio <= 0.60 -> HeatmapLevel.Calm
        ratio <= 0.90 -> HeatmapLevel.Moderate
        ratio <= 1.10 -> HeatmapLevel.Usual
        else -> HeatmapLevel.Over
    }
}

/** What Month's tiles are measured against with no daily goal and too few days for a usual one: 3 hours. */
private const val NO_USUAL_ANCHOR_SEC = 3 * 3600.0

/**
 * When the time went: one chart on a shared axis for screen time (bars), unlocks (circles) and notifications (squares),
 * scrubbed with a finger. Day: 24 hours. Week: 7 days with a toggleable Usual Day / Daily Goal line. Month: a readable
 * calendar heatmap anchored to Daily Goal or Usual Day.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChartCard(
    m: WellbeingModel,
    p: Period,
    view: ViewState,
    intro: Boolean,
    effectiveSel: Int? = m.validSel(p, view.sel),
    onStepPeriod: ((Int) -> Unit)? = null
) {
    val c = MaterialTheme.colorScheme
    val safeSel = m.validSel(p, effectiveSel)
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val weekUsual = if (p.range == Range.Week) m.weekUsual(p) else null
    val goalSec = m.dailyGoalSec?.toDouble()
    val showGoalRef = p.range == Range.Week && goalSec != null && (view.showGoalLine || weekUsual == null)
    val monthUsual = if (p.range == Range.Month && goalSec == null) m.usual(m.usualFrom(p))?.sec else null
    val monthAnchor = goalSec ?: monthUsual ?: NO_USUAL_ANCHOR_SEC
    val monthAnchorLabel = if (goalSec != null) "Daily goal" else if (monthUsual != null) "Usual day" else Fmt.dur(NO_USUAL_ANCHOR_SEC)
    val monthAnchorSpoken = if (goalSec != null) "your daily goal" else if (monthUsual != null) "your usual day" else Fmt.say("${Fmt.dur(NO_USUAL_ANCHOR_SEC)} a day")

    MatteCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(4.dp, 4.dp, 28.dp, 28.dp)) {
        // Horizontal swipe-to-step periods lives on the header/readout container (and Month heatmap) so BarPlot's scrub drag stays untouched.
        Column(
            Modifier
                .fillMaxWidth()
                .then(
                    if (onStepPeriod != null) {
                        Modifier.pointerInput(p, isRtl, onStepPeriod) {
                            var dragX = 0f
                            val threshold = 48.dp.toPx()
                            detectHorizontalDragGestures(
                                onDragStart = { dragX = 0f },
                                onDragEnd = {
                                    if (kotlin.math.abs(dragX) >= threshold) {
                                        val dir = if (dragX > 0f) (if (isRtl) 1 else -1) else (if (isRtl) -1 else 1)
                                        onStepPeriod(dir)
                                    }
                                    dragX = 0f
                                },
                                onDragCancel = { dragX = 0f }
                            ) { _, delta ->
                                dragX += delta
                            }
                        }
                    } else Modifier
                )
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                CardTitle(if (p.range == Range.Day) "By hour" else "By day", Modifier.weight(1f))
                if (p.range == Range.Week && weekUsual != null && goalSec != null) {
                    val toggleShape = RoundedCornerShape(16.dp)
                    val toggleInteractions = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
                    val tick = rememberTick()
                    Box(
                        Modifier
                            .heightIn(min = 48.dp)
                            .clickable(
                                interactionSource = toggleInteractions,
                                indication = null,
                                role = Role.Button,
                                onClickLabel = "Toggle reference line"
                            ) {
                                tick()
                                view.showGoalLine = !view.showGoalLine
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            Modifier
                                .heightIn(min = 32.dp)
                                .expressivePress(toggleInteractions, toggleShape, onPressDownTick = tick)
                                .indication(toggleInteractions, androidx.compose.material3.ripple())
                                .background(if (showGoalRef) c.secondaryContainer else c.surfaceContainerHigh, toggleShape)
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            DashGlyph(if (showGoalRef) c.primary else c.tertiary)
                            Text(
                                if (showGoalRef) "Daily goal" else "Usual day",
                                style = WbType.label12,
                                color = if (showGoalRef) c.onSecondaryContainer else c.onSurfaceVariant
                            )
                        }
                    }
                }
            }
            Readout(m, p, view, safeSel)
        }
        when (p.range) {
            Range.Day, Range.Week -> BarPlot(m, p, view, safeSel, goalSec = goalSec, showGoalRef = showGoalRef)
            Range.Month -> MonthPlot(m, p, view, safeSel, anchorSec = monthAnchor, anchorSpoken = monthAnchorSpoken, onStepPeriod = onStepPeriod)
        }
        // Under Goal streak pill in Month view when a daily goal is configured.
        val ids = m.periodDays(p)
        if (p.range == Range.Month && goalSec != null) {
            val streak = m.goalStreak(ids)
            if (streak != null && streak.totalFullDays > 0) {
                Gap(12.dp)
                val currentStreak = if (m.isCurrent(p)) m.currentGoalStreak() else 0
                val bestOrCurrent = if (currentStreak >= 2) {
                    "$currentStreak-day streak"
                } else if (streak.bestStreak >= 2) {
                    "Best streak: ${streak.bestStreak} days"
                } else null
                val streakText = buildString {
                    append("${streak.underDays} of ${streak.totalFullDays} days under goal")
                    if (bestOrCurrent != null) {
                        append(" · ")
                        append(bestOrCurrent)
                    }
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(c.secondaryContainer)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Symbols.TaskAlt, null, tint = c.onSecondaryContainer, modifier = Modifier.size(18.dp))
                    Text(streakText, style = WbType.label14, color = c.onSecondaryContainer)
                }
            }
        }
        // Legend: the totals live here.
        Gap(14.dp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (p.range != Range.Month) {
                LegendItem("Unlocks", Fmt.num(ids.sumOf { m.h.days[it]!!.unlockTotal })) { Box(Modifier.size(10.dp).clip(CircleShape).background(c.tertiary)) }
                LegendItem("Notifications", Fmt.num(ids.sumOf { m.h.days[it]!!.notificationTotal })) { Box(Modifier.size(10.dp).clip(RoundedCornerShape(2.dp)).background(c.secondary)) }
            }
            if (p.range == Range.Week) {
                if (goalSec != null && (view.showGoalLine || weekUsual == null)) {
                    LegendItem("Daily goal", Fmt.dur(goalSec)) { DashGlyph(c.primary) }
                } else if (weekUsual != null) {
                    LegendItem("Your usual day", Fmt.dur(weekUsual)) { DashGlyph(c.tertiary) }
                }
            }
            if (p.range == Range.Month) {
                HeatmapLegend(anchorLabel = monthAnchorLabel)
            }
            if (p.range != Range.Day && m.allDays(p).any { it.isBefore(m.h.first) }) {
                LegendItem("No record", null) {
                    if (p.range == Range.Month) {
                        Box(Modifier.size(12.dp).clip(RoundedCornerShape(3.dp)).border(1.dp, c.outlineVariant, RoundedCornerShape(3.dp)))
                    } else {
                        Ring(c.outlineVariant)
                    }
                }
            }
        }
        val moments = m.moments(p)
        if (moments.isNotEmpty()) {
            Gap(16.dp)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                moments.forEach { mo ->
                    Column {
                        Text(mo.label, style = WbType.label12, color = c.onSurfaceVariant)
                        Text(mo.value, style = WbType.value14)
                        if (mo.note.isNotEmpty()) Text(mo.note, style = WbType.body12, color = c.onSurfaceVariant)
                    }
                }
            }
        }
        if (p.range == Range.Month && m.allDays(p).any { it.isBefore(m.h.first) }) {
            Gap(8.dp)
            Text("Since ${Fmt.shortDate(m.h.first)}. Fills in as days pass.", style = WbType.body12, color = c.onSurfaceVariant)
        }
    }
}

@Composable
private fun HeatmapLegend(anchorLabel: String) {
    val c = MaterialTheme.colorScheme
    val surface = c.pageContainer
    val levels = listOf(
        HeatmapLevel.Calm to "Calm",
        HeatmapLevel.Moderate to "Light",
        HeatmapLevel.Usual to "Usual",
        HeatmapLevel.Over to "Over"
    )
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 24.dp)) {
        Text("Compared to $anchorLabel · Less", style = WbType.label12, color = c.onSurfaceVariant)
        HGap(6.dp)
        levels.forEach { (lvl, _) ->
            val bg = heatmapTileColors(lvl, c, surface).first
            Box(Modifier.padding(end = 3.dp).size(12.dp).clip(RoundedCornerShape(3.dp)).background(bg))
        }
        HGap(4.dp)
        Text("More", style = WbType.label12, color = c.onSurfaceVariant)
    }
}

/** A legend key: its glyph, then label and value as one text, so at large text it wraps as words (a value never splits). */
@Composable
private fun LegendItem(label: String, value: String?, glyph: @Composable () -> Unit) {
    val strong = WbType.value14.toSpanStyle().copy(color = MaterialTheme.colorScheme.onSurface)
    val text = buildAnnotatedString {
        append(label)
        if (value != null) {
            append(" ")
            withStyle(strong) { append(value.replace(' ', '\u00A0')) }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 24.dp).then(if (largeText()) Modifier.fillMaxWidth() else Modifier)) {
        glyph()
        HGap(6.dp)
        Text(text, style = WbType.label12, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable private fun DashGlyph(color: Color) = Spacer(
    Modifier.size(16.dp, 10.dp).drawWithCache {
        val dash = 4.dp.toPx()
        val effect = PathEffect.dashPathEffect(floatArrayOf(dash, dash))
        val strokeWidth = 2.dp.toPx()
        onDrawBehind {
            drawLine(color, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), strokeWidth, pathEffect = effect)
        }
    }
)
@Composable private fun Ring(color: Color) = Spacer(
    Modifier.size(8.dp).drawWithCache {
        val stroke = Stroke(2.dp.toPx())
        val inset = 1.dp.toPx()
        onDrawBehind {
            drawCircle(color, size.minDimension / 2 - inset, style = stroke)
        }
    }
)

// ---------------------------------------------------------------------- readout
@Composable
private fun Readout(m: WellbeingModel, p: Period, view: ViewState, selectedSel: Int?) {
    val c = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val minH = with(density) { WbType.title16.lineHeight.toDp() + WbType.body14.lineHeight.toDp() } + 22.dp
    val sel = m.validSel(p, selectedSel)
    // A tapped day (Week and Month) lands with a small spring rather than swapping in place. The day chart's hours are
    // scrubbed, so there the reading follows the finger without one.
    val animate by rememberAnimationsEnabled()
    val pop = remember { Animatable(0f) }
    // The hint goes once the chart has been used. Read prefs off-main on real devices to avoid disk I/O in composition.
    val context = LocalContext.current
    var hinted by remember {
        mutableStateOf(
            ChartHint.peekUsed() ?: if (com.pixel.intelligentsearch.core.util.isRobolectricTest) {
                ChartHint.used(context)
            } else {
                true
            }
        )
    }
    LaunchedEffect(context) {
        if (ChartHint.peekUsed() == null) {
            hinted = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { ChartHint.used(context) }
        }
    }
    var firstRun by remember { mutableStateOf(true) }
    LaunchedEffect(sel) {
        if (sel != null && !hinted) { ChartHint.markUsed(context); hinted = true }
        // Coming back to the page with a day picked isn't a new pick: no spring.
        val back = firstRun
        firstRun = false
        if (back || !animate || p.range == Range.Day) { pop.snapTo(0f); return@LaunchedEffect }
        pop.snapTo(1f)
        pop.animateTo(0f, Springs.bouncy())
    }
    Row(Modifier.fillMaxWidth().heightIn(min = minH).padding(top = 2.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).graphicsLayer {
            translationY = pop.value * 10.dp.toPx()
            val k = 1f - 0.04f * pop.value
            scaleX = k; scaleY = k
            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0.5f)
        }) {
            if (sel == null) {
                val line = m.restingLine(p)
                if (line.isNotEmpty()) Text(line, style = WbType.body14, color = c.onSurfaceVariant)
                if (!hinted) Text(if (p.range == Range.Day) "Drag across the chart to read any hour." else "Tap a day to read it.", style = WbType.body12, color = c.onSurfaceVariant)
            } else if (p.range == Range.Day) {
                val d = m.h.days[p.day] ?: DaySummary.empty(p.day)
                // The apps the list below shows for the hour: a minute or more.
                val top = d.apps.filter { it.key !in m.h.hiddenApps && it.value.hours.getOrElse(sel) { 0 } >= 60 }
                    .entries.sortedByDescending { it.value.hours[sel] }.take(3).map { it.key }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(Fmt.span(sel, 1, m.h.is24), style = WbType.title16)
                    HGap(10.dp)
                    top.forEach { AppIcon(it, 24.dp, Modifier.padding(end = 4.dp)) }
                }
                val hrSec = d.hours.getOrElse(sel) { 0 }
                val hrUnlocks = d.unlocks.getOrElse(sel) { 0 }
                val hrNotifs = d.notifications.getOrElse(sel) { 0 }
                Text(
                    listOfNotNull(if (hrSec >= 30) Fmt.dur(hrSec) else "Nothing on screen", hrUnlocks.takeIf { it > 0 }?.let { Fmt.pl(it, "unlock") }, hrNotifs.takeIf { it > 0 }?.let { Fmt.pl(it, "notification") }).joinToString(" · "),
                    style = WbType.body14, color = c.onSurfaceVariant
                )
            } else {
                val day = m.selectedDay(p, sel)
                val d = m.h.days[day]
                val goal = m.dailyGoalSec
                Text(Fmt.weekday(day) + if (p.range == Range.Month) ", ${Fmt.shortDate(day)}" else "", style = WbType.title16)
                if (d != null) {
                    val goalStatus = if (goal != null && d.complete) {
                        if (d.totalSec <= goal) "Under goal" else "Over goal"
                    } else null
                    Text(
                        listOfNotNull(
                            Fmt.dur(d.totalSec) + if (day == m.today) " so far" else "",
                            Fmt.pl(d.unlockTotal, "unlock"),
                            Fmt.pl(d.notificationTotal, "notification"),
                            goalStatus
                        ).joinToString(" · "),
                        style = WbType.body14, color = c.onSurfaceVariant
                    )
                }
            }
        }
        if (sel != null) {
            if (p.range == Range.Day) PreviewIconButton(Symbols.Close, "Clear selection", onClick = { view.sel = null; view.open = null })
            else PreviewButton("Open day", ButtonKind.Tonal, onClick = { view.go(Period(Range.Day, m.selectedDay(p, sel))) })
        }
    }
}

// ---------------------------------------------------------------------- bars
@Composable
private fun BarPlot(
    m: WellbeingModel,
    p: Period,
    view: ViewState,
    selectedSel: Int?,
    goalSec: Double? = null,
    showGoalRef: Boolean = false
) {
    val c = MaterialTheme.colorScheme
    val day = p.range == Range.Day
    val n = if (day) 24 else 7
    val isToday = day && p.day == m.today
    val nowHour = (m.h.nowMin / 60).toInt().coerceIn(0, 23)
    val weekIds: List<LocalDate> = if (day) emptyList() else m.weekDays(p.day)
    val s = if (day) (m.h.days[p.day] ?: DaySummary.empty(p.day)) else m.h.days[p.day]
    // Bar values in seconds, the top of the scale, unlock and notification counts.
    val values: IntArray = if (day) s!!.hours else IntArray(7) { m.h.days[weekIds[it]]?.totalSec ?: 0 }
    val usual = if (day) null else m.weekUsual(p)
    val activeRefSec = if (day) null else if (showGoalRef && goalSec != null) goalSec else usual
    val activeRefColor = if (showGoalRef && goalSec != null) c.primary else c.tertiary
    val top = if (day) 3600.0 else max(7200.0, ceil(max(activeRefSec ?: 0.0, (values.maxOrNull() ?: 0).toDouble()) / 3600.0) * 3600.0)
    val unlocks = if (day) s!!.unlocks else IntArray(7) { m.h.days[weekIds[it]]?.unlockTotal ?: 0 }
    val notifs = if (day) s!!.notifications else IntArray(7) { m.h.days[weekIds[it]]?.notificationTotal ?: 0 }
    fun selectable(i: Int) = if (day) !(isToday && i > nowHour) else m.h.has(weekIds[i])
    fun near(i: Int): Int? { for (k in 0 until n) { if (i - k >= 0 && selectable(i - k)) return i - k; if (i + k < n && selectable(i + k)) return i + k }; return null }

    val animate by rememberAnimationsEnabled()
    // The bars rise for a period not shown before; coming back to the tab, they are already up, as everything else is.
    val shouldRise = remember(p) { animate && view.risen != p }
    val rise = remember(p) { List(n) { Animatable(if (shouldRise) 0f else 1f) } }
    LaunchedEffect(p, shouldRise) {
        view.risen = p
        if (!shouldRise) return@LaunchedEffect
        rise.forEachIndexed { i, a -> launch { delay(i * if (day) 10L else 30L); a.animateTo(1f, Springs.bouncy()) } }
    }
    val colX = remember { Animatable(0f) }
    val colOn = remember { Animatable(0f) }
    var scrubbing by remember { mutableStateOf(false) }
    var width by remember { mutableFloatStateOf(0f) }
    val sel = selectedSel?.takeIf { it in 0 until n && it in values.indices && (day || it in weekIds.indices) }
    val gutter = if (day) 0.dp else with(LocalDensity.current) { (WbType.label12.fontSize * 2.9f).toDp() }
    val gutterPx = with(LocalDensity.current) { gutter.toPx() }
    val dens = LocalDensity.current.density
    val scope = rememberCoroutineScope()
    LaunchedEffect(sel, width) {
        val slot = (width - gutterPx) / n
        if (sel != null && !scrubbing) { val target = gutterPx + sel * slot - 3 * dens; if (colOn.value == 0f) colX.snapTo(target) else launch { colX.animateTo(target, Springs.fast()) } }
        colOn.animateTo(if (sel != null) 1f else 0f, Springs.spatial())
    }
    val currentSel by rememberUpdatedState(sel)
    val currentNear by rememberUpdatedState(::near)
    val currentGutterPx by rememberUpdatedState(gutterPx)
    val currentDens by rememberUpdatedState(dens)
    val measurer = rememberTextMeasurer()
    val labelStyle = remember(c.onSurfaceVariant) { WbType.label12.copy(color = c.onSurfaceVariant) }
    val dayTopLabel = remember(measurer, labelStyle, day) {
        if (day) measurer.measure("60 min", labelStyle) else null
    }
    val weekYLabels = remember(measurer, labelStyle, day, top) {
        if (day) emptyList() else buildList {
            var v = 7200.0
            while (v <= top) {
                add(v to measurer.measure("${(v / 3600).toInt()} hr", labelStyle))
                v += 7200.0
            }
        }
    }
    val nightPath = remember { Path() }
    val nightTint = remember(c.onSurfaceVariant) { ColorFilter.tint(c.onSurfaceVariant) }
    val headroom = with(LocalDensity.current) { (WbType.label12.fontSize * 1.2f).toDp() } + 8.dp
    val nightPainter = rememberVectorPainter(Symbols.Bedtime)
    val night = if (day) m.night(p.day) else null
    val described = if (day) Fmt.say("Screen time by hour. ${if (!isToday && s!!.totalSec > 0) "Busiest ${Fmt.span(m.busiest2(s.hours), 2, m.h.is24)}. " else ""}${Fmt.pl(unlocks.sum(), "unlock")}. ${Fmt.pl(notifs.sum(), "notification")}.")
    else Fmt.say("Screen time by day, ${m.title(p)}.${usual?.let { " Your usual day ${Fmt.dur(it)}." } ?: ""}")
    val state = if (sel == null) "No ${if (day) "hour" else "day"} selected" else if (day) Fmt.say("${Fmt.span(sel, 1, m.h.is24)}: ${if (values[sel] >= 30) Fmt.dur(values[sel]) else "nothing on screen"}, ${Fmt.pl(unlocks[sel], "unlock")}, ${Fmt.pl(notifs[sel], "notification")}")
    else Fmt.say("${Fmt.weekday(weekIds[sel])}: ${Fmt.dur(values[sel])}, ${Fmt.pl(unlocks[sel], "unlock")}, ${Fmt.pl(notifs[sel], "notification")}")

    Column(
        Modifier.fillMaxWidth()
            .onSizeChanged { width = it.width.toFloat() }
            .clearAndSetSemantics {
                contentDescription = described
                stateDescription = state
                progressBarRangeInfo = ProgressBarRangeInfo((currentSel ?: 0).toFloat(), 0f..(n - 1).toFloat(), n - 2)
                setProgress { v -> near(v.roundToInt().coerceIn(0, n - 1))?.let { view.sel = it; true } ?: false }
            }
            .pointerInput(p) {
                detectTapGestures { o ->
                    val gPx = currentGutterPx
                    val slot = (size.width - gPx) / n
                    val i = currentNear(((o.x - gPx) / slot).toInt().coerceIn(0, n - 1)) ?: return@detectTapGestures
                    view.sel = if (currentSel == i) null else i
                }
            }
            .pointerInput(p) {
                detectHorizontalDragGestures(
                    onDragStart = { scrubbing = true },
                    onDragEnd = {
                        scrubbing = false
                        currentSel?.let { s0 ->
                            val gPx = currentGutterPx
                            val d = currentDens
                            val slot = (size.width - gPx) / n
                            scope.launch { colX.animateTo(gPx + s0 * slot - 3 * d, Springs.fast()) }
                        }
                    },
                    onDragCancel = { scrubbing = false }
                ) { change, _ ->
                    // Scrub: the column follows the finger exactly; the reading snaps hour by hour.
                    val gPx = currentGutterPx
                    val d = currentDens
                    val slot = (size.width - gPx) / n
                    val x = change.position.x
                    val cx = (x - (slot + 6 * d) / 2).coerceIn(gPx - 3 * d, size.width - slot - 3 * d)
                    scope.launch { colX.snapTo(cx) }
                    val i = currentNear(((x - gPx) / slot).toInt().coerceIn(0, n - 1))
                    if (i != null && i != currentSel) view.sel = i
                    change.consume()
                }
            }
            .drawBehind {
                // Phone-down night, behind the bars and under the selection column.
                night?.let { (a, b) ->
                    val base = (PLOT + headroom).toPx()
                    val plotH = PLOT.toPx()
                    val x0 = (max(0, a) / 1440f) * size.width
                    val x1 = (b.coerceAtMost(1440) / 1440f) * size.width
                    // A night that began the evening before runs off the chart's start: square there, round where it ends.
                    val r = CornerRadius(8.dp.toPx())
                    val open = if (a < 0) CornerRadius.Zero else r
                    nightPath.reset()
                    nightPath.addRoundRect(RoundRect(x0, base - plotH, x1, base, open, r, r, open))
                    drawPath(nightPath, c.surfaceContainerHigh)
                    val ic = 16.dp.toPx()
                    translate((x0 + x1) / 2 - ic / 2, base - plotH + 8.dp.toPx()) { with(nightPainter) { draw(Size(ic, ic), colorFilter = nightTint) } }
                }
                // The column that ties bars, unlocks and notifications into one reading.
                val k = colOn.value
                if (k > 0.001f) {
                    val slot = (size.width - gutterPx) / n
                    val top0 = 16.dp.toPx()
                    val h = (size.height - top0 + 4.dp.toPx()) * k.coerceIn(0f, 1.2f)
                    drawRoundRect(c.surfaceContainerHighest, Offset(colX.value, size.height + 4.dp.toPx() - h), Size(slot + 6.dp.toPx(), h), CornerRadius(8.dp.toPx()))
                }
            }
    ) {
        Spacer(
            Modifier.fillMaxWidth().height(PLOT + headroom).drawWithCache {
                val noRecordStroke = Stroke(2.dp.toPx())
                val dash = 4.dp.toPx()
                val usualDash = PathEffect.dashPathEffect(floatArrayOf(dash, dash))
                val barPath = Path()
                onDrawBehind {
                    val base = size.height
                    val plotH = PLOT.toPx()
                    val left = gutterPx
                    val slot = (size.width - left) / n
                    // Hairlines.
                    if (day) {
                        val hairStroke = 1.dp.toPx()
                        drawLine(c.outlineVariant, Offset(0f, base - plotH), Offset(size.width, base - plotH), hairStroke)
                        drawLine(c.outlineVariant, Offset(0f, base - 0.5f * plotH), Offset(size.width, base - 0.5f * plotH), hairStroke)
                        dayTopLabel?.let { t ->
                            drawText(t, topLeft = Offset(0f, base - plotH - 2.dp.toPx() - t.size.height))
                        }
                    } else {
                        val hairStroke = 1.dp.toPx()
                        val labelPad = 6.dp.toPx()
                        for ((v, t) in weekYLabels) {
                            val y = (base - v / top * plotH).toFloat()
                            drawLine(c.outlineVariant, Offset(left, y), Offset(size.width, y), hairStroke)
                            drawText(t, topLeft = Offset(left - labelPad - t.size.width, y - t.size.height / 2))
                        }
                    }
                    // Bars: round tops, square-ish feet; selected one wider, the rest in outline.
                    for (i in 0 until n) {
                        val cx = left + (i + 0.5f) * slot
                        val future = if (day) isToday && i > nowHour else weekIds[i].isAfter(m.today)
                        val noRecord = !day && !future && !m.h.has(weekIds[i])
                        if (future) { drawCircle(c.outline, 1.dp.toPx(), Offset(cx, base)); continue }
                        if (noRecord) { drawCircle(c.outlineVariant, 3.dp.toPx(), Offset(cx, base - 4.dp.toPx()), style = noRecordStroke); continue }
                        val v = values[i]
                        if (v >= 30) {
                            // Never past the top of the scale (the hour the clocks go back is two hours long).
                            val hgt = max(4.dp.toPx(), (minOf(v.toDouble(), top) / top * plotH).toFloat()) * rise[i].value.coerceAtLeast(0f)
                            val selected = sel == i
                            val w = if (day) (if (selected) slot else slot - (if (slot < 10.dp.toPx()) 2 else 4).dp.toPx()) else minOf(if (selected) 32.dp.toPx() else 28.dp.toPx(), slot - (if (selected) 2 else 6).dp.toPx())
                            val topR = if (day) w / 2 else 14.dp.toPx()
                            val botR = if (day) 2.dp.toPx() else 4.dp.toPx()
                            val color = if (sel != null && !selected) c.outline else c.primary
                            barPath.reset()
                            barPath.addRoundRect(RoundRect(cx - w / 2, base - hgt, cx + w / 2, base, CornerRadius(minOf(topR, hgt / 2)), CornerRadius(minOf(topR, hgt / 2)), CornerRadius(botR), CornerRadius(botR)))
                            drawPath(barPath, color)
                        }
                    }
                    // The active dashed reference line (Week): Daily Goal or Your Usual Day.
                    if (activeRefSec != null) {
                        val y = (base - activeRefSec / top * plotH).toFloat()
                        drawLine(activeRefColor, Offset(left, y), Offset(size.width, y), 2.dp.toPx(), pathEffect = usualDash)
                    }
                    if (isToday) drawCircle(c.primary, 3.dp.toPx(), Offset(left + (nowHour + 0.5f) * slot, base + 7.dp.toPx()))
                }
            }
        )
        // Axis.
        Gap(14.dp)
        Row(Modifier.fillMaxWidth().padding(start = gutter)) {
            if (day) {
                val labels = if (m.h.is24) listOf("00", "06", "12", "18") else listOf("12 AM", "6 AM", "12 PM", "6 PM")
                val shown = if (largeText()) listOf(labels[0], labels[2]) else labels
                shown.forEach { Text(it, style = WbType.label12, color = c.onSurfaceVariant, modifier = Modifier.weight(1f), maxLines = 1) }
            } else weekIds.forEach { d ->
                val t = d == m.today
                Text(Fmt.weekdayLetter(d.dayOfWeek), style = WbType.label12.copy(fontWeight = if (t) FontWeight.Bold else FontWeight.Medium), color = if (t) c.onSurface else c.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
            }
        }
        Gap(8.dp)
        Strip(unlocks, c.tertiary, round = true, big = !day, rise = rise, gutter = gutter)
        Gap(4.dp)
        Strip(notifs, c.secondary, round = false, big = !day, rise = rise, gutter = gutter)
    }
}


/** One row of marks sized by count (area in proportion), sharing the bars' slots: circles for unlocks, squares for notifications. */
@Composable
internal fun Strip(counts: IntArray, color: Color, round: Boolean, big: Boolean, rise: List<Animatable<Float, *>>? = null, gutter: androidx.compose.ui.unit.Dp = 0.dp) {
    val max = max(1, counts.maxOrNull() ?: 0)
    Canvas(Modifier.fillMaxWidth().height(20.dp).padding(start = gutter)) {
        val slot = size.width / counts.size
        counts.forEachIndexed { i, v ->
            if (v <= 0) return@forEachIndexed
            val k = rise?.getOrNull(i)?.value?.coerceIn(0f, 1.2f) ?: 1f
            val d = minOf(slot - 2.dp.toPx(), maxOf((if (big) 4f else 3f).dp.toPx(), (if (big) 16f else 9.5f).dp.toPx() * sqrt(v.toFloat() / max))) * k
            val cx = (i + 0.5f) * slot
            if (round) drawCircle(color, d / 2, Offset(cx, size.height / 2))
            else drawRoundRect(color, Offset(cx - d / 2, size.height / 2 - d / 2), Size(d, d), CornerRadius(2.dp.toPx()))
        }
    }
}

// ---------------------------------------------------------------------- month heatmap
private fun heatmapTileColors(
    level: HeatmapLevel,
    c: androidx.compose.material3.ColorScheme,
    surface: Color
): Pair<Color, Color> = when (level) {
    HeatmapLevel.Empty -> c.surfaceContainerHigh to c.onSurfaceVariant
    HeatmapLevel.Calm -> c.primaryContainer.copy(alpha = 0.50f).compositeOver(surface) to c.onSurface
    HeatmapLevel.Moderate -> c.primaryContainer to c.onPrimaryContainer
    HeatmapLevel.Usual -> c.primary.copy(alpha = 0.78f).compositeOver(surface) to c.onPrimary
    HeatmapLevel.Over -> c.tertiary to c.onTertiary
}

@Composable
private fun MonthPlot(
    m: WellbeingModel,
    p: Period,
    view: ViewState,
    selectedSel: Int?,
    anchorSec: Double,
    anchorSpoken: String,
    onStepPeriod: ((Int) -> Unit)? = null
) {
    val c = MaterialTheme.colorScheme
    val surface = c.pageContainer
    val days = m.monthDays(p.day)
    val sel = selectedSel?.takeIf { it in days.indices }
    val first = days.first()
    val lead = ((first.dayOfWeek.value - m.h.weekStart.value) + 7) % 7
    val rows = ceil((lead + days.size) / 7.0).toInt()
    val animate by rememberAnimationsEnabled()
    val shouldRise = remember(p) { animate && view.risen != p }
    val rise = remember(p) { Animatable(if (shouldRise) 0f else 1f) }
    LaunchedEffect(p, shouldRise) {
        view.risen = p
        if (shouldRise) rise.animateTo(1f, Springs.bouncy())
    }
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val goalSec = m.dailyGoalSec

    Column(
        Modifier
            .fillMaxWidth()
            .then(
                if (onStepPeriod != null) {
                    Modifier.pointerInput(p, isRtl, onStepPeriod) {
                        var dragX = 0f
                        val threshold = 48.dp.toPx()
                        detectHorizontalDragGestures(
                            onDragStart = { dragX = 0f },
                            onDragEnd = {
                                if (kotlin.math.abs(dragX) >= threshold) {
                                    val dir = if (dragX > 0f) (if (isRtl) 1 else -1) else (if (isRtl) -1 else 1)
                                    onStepPeriod(dir)
                                }
                                dragX = 0f
                            },
                            onDragCancel = { dragX = 0f }
                        ) { _, delta ->
                            dragX += delta
                        }
                    }
                } else Modifier
            )
            .semantics { contentDescription = "${Fmt.month(p.day)} calendar heatmap compared against $anchorSpoken." }
    ) {
        Row(Modifier.fillMaxWidth()) {
            (0 until 7).forEach { k ->
                Text(
                    Fmt.weekdayLetter(m.h.weekStart.plus(k.toLong())),
                    style = WbType.label12,
                    color = c.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f).padding(bottom = 6.dp).clearAndSetSemantics {}
                )
            }
        }
        val large = largeText()
        val cellHeight = if (large) 56.dp else 48.dp
        val tileSize = if (large) 44.dp else 38.dp
        for (r in 0 until rows) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            for (col in 0 until 7) {
                val k = r * 7 + col - lead
                val d = days.getOrNull(k)
                val mod = Modifier.weight(1f).height(cellHeight)
                if (k < 0 || d == null) { Box(mod); continue }
                val name = "${Fmt.weekday(d)}, ${Fmt.month(d)} ${d.dayOfMonth}"
                when {
                    d.isAfter(m.today) -> Box(mod, contentAlignment = Alignment.Center) {
                        Text(
                            "${d.dayOfMonth}",
                            style = WbType.label12,
                            color = c.onSurfaceVariant.copy(alpha = 0.34f),
                            modifier = Modifier.clearAndSetSemantics {}
                        )
                    }
                    !m.h.has(d) -> Box(
                        mod.clearAndSetSemantics { contentDescription = "$name: no record" },
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            Modifier
                                .size(tileSize)
                                .clip(RoundedCornerShape(12.dp))
                                .border(1.dp, c.outlineVariant.copy(alpha = 0.7f), RoundedCornerShape(12.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("${d.dayOfMonth}", style = WbType.label12, color = c.onSurfaceVariant.copy(alpha = 0.55f))
                        }
                    }
                    else -> {
                        val selected = sel == k
                        val summary = m.h.days[d]!!
                        val sec = summary.totalSec
                        val level = monthHeatmapLevel(sec, anchorSec)
                        val (tileBg, tileFg) = heatmapTileColors(level, c, surface)
                        val dimmed = sel != null && !selected
                        val shownBg = if (dimmed) tileBg.copy(alpha = 0.45f).compositeOver(surface) else tileBg
                        val shownFg = if (dimmed) c.onSurfaceVariant else tileFg
                        val isToday = d == m.today
                        val tileShape = RoundedCornerShape(if (selected) 16.dp else 12.dp)
                        val goalSpoken = if (goalSec != null && summary.complete) {
                            if (sec <= goalSec) ", under goal" else ", over goal"
                        } else ""
                        Box(
                            mod
                                .clip(RoundedCornerShape(16.dp))
                                .bouncyClickable(RoundedCornerShape(16.dp), role = Role.Button, onClickLabel = null) {
                                    view.sel = if (selected) null else k
                                }
                                .semantics {
                                    this.selected = selected
                                    contentDescription = Fmt.say(
                                        "$name: ${Fmt.dur(sec)}${if (isToday) " so far" else ""}, ${Fmt.pl(summary.unlockTotal, "unlock")}, ${Fmt.pl(summary.notificationTotal, "notification")}$goalSpoken"
                                    )
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                Modifier
                                    .size(tileSize)
                                    .graphicsLayer {
                                        val s = (0.75f + 0.25f * rise.value).coerceAtLeast(0.5f)
                                        scaleX = s
                                        scaleY = s
                                    }
                                    .clip(tileShape)
                                    .background(shownBg)
                                    .then(
                                        when {
                                            selected -> Modifier.border(2.dp, c.onSurface, tileShape)
                                            isToday -> Modifier.border(2.dp, c.primary, tileShape)
                                            else -> Modifier
                                        }
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    "${d.dayOfMonth}",
                                    style = WbType.label12.copy(
                                        fontWeight = if (selected || isToday) FontWeight.Bold else FontWeight.SemiBold
                                    ),
                                    color = shownFg,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Whether the chart has been used once (a bar picked or an hour read): its hint is shown until then. */
internal object ChartHint {
    private const val PREFS = "wellbeing"
    private const val KEY = "chart_used"
    @Volatile private var used: Boolean? = null

    fun peekUsed(): Boolean? = used

    fun used(context: android.content.Context): Boolean =
        used ?: runCatching { context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).getBoolean(KEY, false) }.getOrDefault(false).also { used = it }

    fun markUsed(context: android.content.Context) {
        used = true
        runCatching { context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).edit { putBoolean(KEY, true) } }
    }
}
