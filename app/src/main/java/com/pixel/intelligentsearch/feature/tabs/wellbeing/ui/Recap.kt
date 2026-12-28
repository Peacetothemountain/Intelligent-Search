package com.pixel.intelligentsearch.feature.tabs.wellbeing.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import androidx.core.graphics.createBitmap
import com.pixel.intelligentsearch.feature.settings.oneLineAutoSize
import com.pixel.intelligentsearch.feature.tabs.ui.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.pixel.intelligentsearch.core.ui.wheelSteps
import com.pixel.intelligentsearch.core.wellbeing.Attribution
import com.pixel.intelligentsearch.feature.tabs.wellbeing.model.Fmt
import com.pixel.intelligentsearch.feature.tabs.wellbeing.model.Period
import com.pixel.intelligentsearch.feature.tabs.wellbeing.model.Range
import com.pixel.intelligentsearch.feature.tabs.wellbeing.model.WellbeingModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class Tone { P, S, T, H }

private data class SlideShareData(
    val eyebrow: String,
    val title: String,
    val heroValue: String,
    val subtitle: String,
    val detailLines: List<String>
)

private class Slide(
    val title: String,
    val tone: Tone,
    val share: SlideShareData,
    val body: @Composable () -> Unit
)

/**
 * "Your Week in Review": any completed past week (defaulting to the last full week) as swipeable full-screen slides.
 * Supports touch swipe, tap navigation, mouse/trackpad scroll, hardware keyboard navigation (Left/Right/Escape),
 * and one-tap visual Share Slide export.
 */
@Composable
internal fun RecapLayer(m: WellbeingModel, view: ViewState, actions: WellbeingActions, pad: PaddingValues) {
    val open = view.recap
    var shown by remember { mutableStateOf(open) }
    LaunchedEffect(open) { if (open) shown = true }
    val yState = animateFloatAsState(if (open) 0f else 1f, Springs.spatial(), label = "recap") { if (!open) shown = false }
    val activeWeekStart = view.recapWeekStart?.takeIf { m.isWeekRecapReady(it) } ?: m.recapWeek[0]
    if ((!shown && !open) || !m.isWeekRecapReady(activeWeekStart)) return
    val completeDays = remember(m.h.days, m.today) {
        val thisWeekStart = m.weekStart(m.today)
        m.h.days.entries
            .filter { it.value.complete && it.key.isBefore(thisWeekStart) }
            .associate { it.key to it.value }
    }
    val slides = remember(activeWeekStart, completeDays, m.h.is24, m.h.labels, m.h.dailyGoalMin, actions) {
        recapSlides(m, activeWeekStart, view, actions)
    }
    val n = slides.size
    val slideIndex = view.recapSlide.coerceIn(0, (n - 1).coerceAtLeast(0))
    LaunchedEffect(slideIndex) {
        if (view.recapSlide != slideIndex) view.recapSlide = slideIndex
    }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val c = MaterialTheme.colorScheme
    val tertiaryColors = aiContainer()
    val focusRequester = remember { FocusRequester() }
    var sharingSlide by remember { mutableStateOf(false) }
    LaunchedEffect(open) {
        if (open) runCatching { focusRequester.requestFocus() }
    }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .graphicsLayer { translationY = yState.value * size.height }
            .background(c.background)
            .clickable(remember { MutableInteractionSource() }, null) {}
            .focusRequester(focusRequester)
            .focusable()
            .semantics { contentDescription = Fmt.say("Your week in review, ${m.recapName(activeWeekStart)}") }
    ) {
        val w = constraints.maxWidth.toFloat()
        // The floating tab pill is hidden while the recap covers the page, so the toolbar sits above the navigation bar.
        val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        // The slides are a window wide: when the width changes (a fold opening, a window resized) the strip is laid
        // out again at the new width, still on the same slide.
        val x = remember(w) { Animatable(-slideIndex * w) }
        fun to(i: Int) {
            val t = i.coerceIn(0, n - 1)
            view.recapSlide = t
            scope.launch { x.animateTo(-t * w, Springs.spatial()) }
        }
        val content = rememberGraphicsLayer()
        val blur by rememberSystemBlurEnabled()
        Box(
            Modifier
                .fillMaxSize()
                .onPreviewKeyEvent { ev ->
                    if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    val cur = view.recapSlide.coerceIn(0, n - 1)
                    when (ev.key) {
                        Key.Escape -> {
                            view.recap = false
                            true
                        }
                        Key.DirectionLeft -> {
                            val delta = if (isRtl) 1 else -1
                            if (cur + delta in 0 until n) to(cur + delta)
                            true
                        }
                        Key.DirectionRight -> {
                            val delta = if (isRtl) -1 else 1
                            if (cur + delta in 0 until n) to(cur + delta)
                            true
                        }
                        else -> false
                    }
                }
        ) {
            // The slides. Only when the glass blurs what is under it are they recorded into a layer for it to read; with
            // blur off the bars are solid and the slides draw straight to the screen, with no second copy of them.
            Box(
                Modifier.fillMaxSize()
                    .then(if (blur) Modifier.drawWithContent { content.record { this@drawWithContent.drawContent() }; drawLayer(content) } else Modifier)
                    // A tap on the left third goes back, anywhere else on: the slides read like a story.
                    .pointerInput(n, w, isRtl) {
                        detectTapGestures { o ->
                            val cur = view.recapSlide.coerceIn(0, n - 1)
                            val backTap = if (isRtl) o.x > w * 2f / 3f else o.x < w / 3f
                            if (backTap) { if (cur > 0) to(cur - 1) }
                            else if (cur < n - 1) to(cur + 1)
                        }
                    }
                    // A mouse wheel or trackpad turns the slides too, down or right for the next (a slide's own words
                    // scroll first while they can).
                    .wheelSteps(n, w, minGapMillis = 300L, canStep = { d -> view.recapSlide.coerceIn(0, n - 1) + d in 0 until n }, step = { d -> to(view.recapSlide.coerceIn(0, n - 1) + d) })
                    .pointerInput(n, w, isRtl) {
                        val tracker = VelocityTracker()
                        detectHorizontalDragGestures(
                            onDragStart = { tracker.resetTracking() },
                            onDragEnd = {
                                val rawV = tracker.calculateVelocity().x
                                val v = if (isRtl) -rawV else rawV
                                val raw = -x.value / w
                                to(if (abs(v) > 400f) (if (v < 0) kotlin.math.ceil(raw).toInt() else kotlin.math.floor(raw).toInt()) else raw.roundToInt())
                            },
                            onDragCancel = { to(view.recapSlide.coerceIn(0, n - 1)) }
                        ) { change, dx ->
                            tracker.addPosition(change.uptimeMillis, change.position)
                            val signedDx = if (isRtl) -dx else dx
                            val min = -(n - 1) * w
                            val cur = x.value
                            val k = if (cur > 0f || cur < min) 0.3f else 1f
                            scope.launch { x.snapTo(cur + signedDx * k) }
                            change.consume()
                        }
                    }
            ) {
                slides.forEachIndexed { i, s ->
                    val (bg, fg) = when (s.tone) {
                        Tone.P -> c.primaryContainer to c.onPrimaryContainer
                        Tone.S -> c.secondaryContainer to c.onSecondaryContainer
                        Tone.T -> tertiaryColors
                        Tone.H -> c.surfaceContainerHigh to c.onSurface
                    }
                    Box(
                        Modifier.fillMaxSize().graphicsLayer { translationX = x.value + i * w }.background(bg)
                            .then(if (i != slideIndex) Modifier.clearAndSetSemantics {} else Modifier.semantics { contentDescription = "${i + 1} of $n: ${s.title}" })
                    ) {
                        CompositionLocalProvider(LocalContentColor provides fg) {
                            Column(
                                Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                                    .padding(start = 24.dp, end = 24.dp, top = pad.calculateTopPadding() + 88.dp, bottom = navBottom + 104.dp),
                                verticalArrangement = Arrangement.Center
                            ) { s.body() }
                        }
                    }
                }
            }
            // Top bar: close, and where you are.
            GlassBar(content, blur, { x.value }, RoundedCornerShape(28.dp), Modifier.align(Alignment.TopCenter).padding(top = pad.calculateTopPadding() + 10.dp, start = 12.dp, end = 12.dp)) {
                Row(Modifier.fillMaxWidth().height(56.dp).padding(start = 4.dp, end = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                    PreviewIconButton(Symbols.Close, "Close", tint = c.onSurface, onClick = { view.recap = false })
                    HGap(12.dp)
                    Row(Modifier.weight(1f).clearAndSetSemantics {}, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (i in 0 until n) {
                            val grow by animateFloatAsState(if (i == slideIndex) 3f else 1f, Springs.spatial(), label = "seg")
                            Box(
                                Modifier.weight(grow).height(6.dp).clip(RoundedCornerShape(3.dp)).background(
                                    when { i == slideIndex -> c.primary; i < slideIndex -> c.onSurface.copy(alpha = 0.64f); else -> c.onSurface.copy(alpha = 0.22f) }
                                )
                            )
                        }
                    }
                }
            }
            // Floating toolbar: back, centered slide counter, share slide, next (Done on the last).
            GlassBar(content, blur, { x.value }, RoundedCornerShape(32.dp), Modifier.align(Alignment.BottomCenter).padding(bottom = navBottom + 16.dp, start = 16.dp, end = 16.dp)) {
                Box(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(8.dp)) {
                    PreviewIconButton(
                        Symbols.ArrowBack,
                        "Previous slide",
                        modifier = Modifier.align(Alignment.CenterStart),
                        enabled = slideIndex > 0,
                        tint = c.onSurface,
                        onClick = { to(slideIndex - 1) }
                    )
                    Text(
                        "${slideIndex + 1} of $n",
                        style = WbType.label14,
                        color = c.onSurface,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .semantics { liveRegion = LiveRegionMode.Polite; contentDescription = "${slideIndex + 1} of $n: ${slides[slideIndex].title}" }
                    )
                    Row(
                        modifier = Modifier.align(Alignment.CenterEnd),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        PreviewIconButton(
                            Symbols.IosShare,
                            "Share slide",
                            enabled = !sharingSlide,
                            tint = c.onSurface,
                            onClick = {
                                val activeSlide = slides[slideIndex]
                                val (slideBg, slideFg) = when (activeSlide.tone) {
                                    Tone.P -> c.primaryContainer to c.onPrimaryContainer
                                    Tone.S -> c.secondaryContainer to c.onSecondaryContainer
                                    Tone.T -> tertiaryColors
                                    Tone.H -> c.surfaceContainerHigh to c.onSurface
                                }
                                val slideAccent = when (activeSlide.tone) {
                                    Tone.P -> c.primary
                                    Tone.S -> c.secondary
                                    Tone.T -> c.tertiary
                                    Tone.H -> c.primary
                                }
                                sharingSlide = true
                                scope.launch {
                                    val fallback = buildString {
                                        appendLine(activeSlide.share.eyebrow)
                                        appendLine(activeSlide.share.heroValue)
                                        if (activeSlide.share.subtitle.isNotBlank()) appendLine(activeSlide.share.subtitle)
                                        activeSlide.share.detailLines.forEach { appendLine(it) }
                                    }.trim()
                                    withContext(Dispatchers.Default) {
                                        val flex = runCatching {
                                            context.applicationContext.resources.getFont(com.pixel.intelligentsearch.R.font.google_sans_flex)
                                        }.getOrNull()
                                        val bmp = renderRecapSlideCard(activeSlide.share, slideBg, slideFg, slideAccent, flex)
                                        try {
                                            shareRenderedCard(
                                                context = context,
                                                bitmap = bmp,
                                                fileBaseName = "wellbeing_recap_slide_${slideIndex + 1}",
                                                fallbackText = fallback,
                                                chooserTitle = "Share recap slide"
                                            )
                                        } finally {
                                            bmp.recycle()
                                        }
                                    }
                                    sharingSlide = false
                                }
                            }
                        )
                        HGap(4.dp)
                        val last = slideIndex == n - 1
                        PreviewButton(if (last) "Done" else "Next", ButtonKind.Filled, trailingIcon = if (last) null else Symbols.ArrowForward, contentDescription = if (last) "Done, close the recap" else "Next slide", onClick = { if (last) view.recap = false else to(slideIndex + 1) })
                    }
                }
            }
        }
    }
}

/**
 * Floating chrome over the slides, in the preview's one frosted glass ([frostedGlass]): the slides passing under it
 * ([content], recorded once a frame), blurred and made richer under the neutral scrim and rim. With blur off it is the
 * solid surface container high.
 */
@Composable
private fun GlassBar(
    content: androidx.compose.ui.graphics.layer.GraphicsLayer, blur: Boolean, track: () -> Float, shape: RoundedCornerShape,
    modifier: Modifier, inner: @Composable () -> Unit
) {
    var pos by remember { mutableStateOf(Offset.Zero) }
    val backdrop = remember(content) {
        GlassBackdrop(size = { content.size.let { androidx.compose.ui.geometry.Size(it.width.toFloat(), it.height.toFloat()) } }) {
            drawLayer(content)
        }
    }
    Box(
        modifier.fillMaxWidth().onGloballyPositioned { pos = it.positionInParent() }
            .frostedGlass(shape, blur, backdrop, positionInBackdrop = { track(); pos })
    ) { inner() }
}

// ---------------------------------------------------------------------- slides
private fun recapSlides(m: WellbeingModel, weekStartDate: LocalDate, view: ViewState, actions: WellbeingActions): List<Slide> {
    val r = m.recap(weekStartDate)
    val days = r.weekDays.ifEmpty { m.weekDays(weekStartDate) }
    val ld = r.lightestDay
    val underGoalLine = if (r.goalSec != null && r.underGoalDays != null) {
        buildString {
            append("${r.underGoalDays} of 7 days under your ${Fmt.dur(r.goalSec)} goal")
            if ((r.goalStreak ?: 0) >= 2) append(" · ${r.goalStreak}-day streak")
        }
    } else null
    val topOpenKey = r.topOpen
    val topOpenOpens = topOpenKey?.let { r.opens[it] ?: 0 } ?: 0
    val ldAiSec = ld.apps.filterKeys { it !in m.h.hiddenApps && com.pixel.intelligentsearch.core.wellbeing.AiApps.isAi(it) }
        .values.filter { it.totalSec >= 60 }.sumOf { it.totalSec }
    val ldDetails = listOf(
        Fmt.pl(ld.unlockTotal, "unlock"),
        Fmt.pl(ld.notificationTotal, "notification"),
        if (ldAiSec >= 60) "${Fmt.dur(ldAiSec)} in AI apps" else "No AI apps"
    ).joinToString(" · ")

    return listOf(
        Slide(
            title = "Your week",
            tone = Tone.P,
            share = SlideShareData(
                eyebrow = "YOUR WEEK · ${r.name.uppercase()}",
                title = "Average screen time",
                heroValue = "${Fmt.dur(r.avgSec)} / day",
                subtitle = r.cmp.text,
                detailLines = listOfNotNull(
                    "${Fmt.dur(r.totalSec)} in all · Lightest: ${Fmt.weekday(r.lightest)}",
                    underGoalLine
                )
            )
        ) {
            val c = MaterialTheme.colorScheme
            Eye("Your week · ${r.name}")
            Text(bigNumber(r.avgSec, 0.45f), style = WbType.display57, maxLines = 1)
            Unit("a day")
            if (r.cmp.text.isNotEmpty()) Line(r.cmp.text)
            if (underGoalLine != null) {
                Gap(12.dp)
                Row(
                    Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(LocalContentColor.current.copy(alpha = 0.12f))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Symbols.TaskAlt, null, modifier = Modifier.size(18.dp))
                    Text(underGoalLine, style = WbType.label14)
                }
            }
            Gap(24.dp)
            val top = maxOf(1, r.daysSec.maxOrNull() ?: 1)
            Row(Modifier.fillMaxWidth().clearAndSetSemantics {}, verticalAlignment = Alignment.Bottom) {
                r.daysSec.forEachIndexed { i, sec ->
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        val lo = days[i] == r.lightest
                        Box(Modifier.padding(horizontal = 3.dp).fillMaxWidth().widthIn(max = 32.dp).height((168f * sec / top).dp.coerceAtLeast(4.dp)).clip(RoundedCornerShape(16.dp, 16.dp, 4.dp, 4.dp)).background(if (lo) LocalContentColor.current else c.primary))
                        Gap(6.dp)
                        Text(Fmt.weekdayLetter(days[i].dayOfWeek), style = WbType.label12)
                    }
                }
            }
            Small("${Fmt.dur(r.totalSec)} in all. ${Fmt.weekday(r.lightest)} was the lightest.")
        },
        Slide(
            title = "Lightest day",
            tone = Tone.T,
            share = SlideShareData(
                eyebrow = "LIGHTEST DAY · ${r.name.uppercase()}",
                title = "${Fmt.weekday(r.lightest)}, ${Fmt.month(r.lightest)} ${r.lightest.dayOfMonth}",
                heroValue = Fmt.dur(ld.totalSec),
                subtitle = if (r.lightest4) "Your lightest day in 4 weeks." else "Your lightest day of the week.",
                detailLines = listOf(ldDetails)
            )
        ) {
            Eye("Lightest day")
            // The day's time inside its shape, at a scale that fills the slide and shrinks to stay inside at large text.
            InShape(Range.Week, MaterialTheme.colorScheme.tertiary, MaterialTheme.colorScheme.onTertiary) {
                Text(bigNumber(ld.totalSec, 0.45f), style = WbType.display36, maxLines = 1, autoSize = oneLineAutoSize(WbType.display36), modifier = Modifier.padding(horizontal = 16.dp))
            }
            Gap(20.dp)
            Text(Fmt.weekday(r.lightest), style = WbType.display36)
            Unit("${Fmt.month(r.lightest)} ${r.lightest.dayOfMonth}")
            Line(if (r.lightest4) "Your lightest day in 4 weeks." else "Your lightest day of the week.")
            Small(ldDetails)
        },
        Slide(
            title = "Most opened",
            tone = Tone.S,
            share = SlideShareData(
                eyebrow = "MOST OPENED · ${r.name.uppercase()}",
                title = topOpenKey?.let { m.h.label(it) } ?: "No app opens",
                heroValue = if (topOpenKey != null) Fmt.pl(topOpenOpens, "open") else "None",
                subtitle = if (topOpenKey != null) "About ${(topOpenOpens / 7.0).roundToInt()} times a day." else "No app opens recorded that week.",
                detailLines = listOfNotNull(
                    r.topTime?.let { "Most time: ${m.h.label(it)} (${Fmt.dur(r.time[it] ?: 0)})" }
                )
            )
        ) {
            val k = r.topOpen
            Eye("Most opened")
            if (k != null) {
                InShape(Range.Month, MaterialTheme.colorScheme.secondary, MaterialTheme.colorScheme.onSecondary) { AppIcon(k, 96.dp) }
                Gap(20.dp)
                Text(m.h.label(k), style = WbType.display36)
                val o = r.opens[k] ?: 0
                Line("Opened ${Fmt.pl(o, "time")}, about ${(o / 7.0).roundToInt()} a day.")
                val tt = r.topTime
                Small(if (tt == null || tt == k) "Also where most of your time went: ${Fmt.dur(r.time[k] ?: 0)}." else "Most time went to ${m.h.label(tt)}: ${Fmt.dur(r.time[tt] ?: 0)}. ${m.h.label(k)} had ${Fmt.dur(r.time[k] ?: 0)}.")
            } else {
                Text("None", style = WbType.display57)
                Line("No app opens recorded that week.")
            }
        },
        Slide(
            title = "AI apps",
            tone = Tone.T,
            share = SlideShareData(
                eyebrow = "AI APPS · ${r.name.uppercase()}",
                title = "AI app screen time",
                heroValue = if (r.aiSec < 60) "None" else Fmt.dur(r.aiSec),
                subtitle = if (r.aiSec < 60) "No time in AI apps that week." else if (r.aiPct == 0) "Under 1% of your screen time" else "${r.aiPct}% of your screen time",
                detailLines = r.aiRows.map { "${m.h.label(it.key)}: ${Fmt.dur(it.sec)}" }
            )
        ) {
            Eye("AI apps")
            if (r.aiSec < 60) {
                Text("None", style = WbType.display57)
                Line("No time in AI apps that week.")
            } else {
                InShape(Range.Day, MaterialTheme.colorScheme.tertiary, MaterialTheme.colorScheme.onTertiary, 168.dp) {
                    Icon(Symbols.AutoAwesome, null, Modifier.size(72.dp))
                }
                Gap(20.dp)
                Text(bigNumber(r.aiSec, 0.45f), style = WbType.display45, maxLines = 1)
                Unit(if (r.aiPct == 0) "Under 1% of your screen time" else "${r.aiPct}% of your screen time")
                Gap(20.dp)
                RowList(r.aiRows.map { it.key to Fmt.dur(it.sec) }, m)
                Small(listOf("${Fmt.pl(r.aiVisits, "visit")}.", r.aiMostly, r.aiVsUsual).filter { it.isNotEmpty() }.joinToString(" "))
            }
            Small("AI inside other apps isn't counted.")
        },
        Slide(
            title = "Interruptions",
            tone = Tone.S,
            share = SlideShareData(
                eyebrow = "INTERRUPTIONS · ${r.name.uppercase()}",
                title = "Weekly notifications",
                heroValue = Fmt.pl(r.received, "notification"),
                subtitle = openedAfter(m, r.followed, r.senders),
                detailLines = r.senders.map { "${m.h.label(it.key)}: ${Fmt.num(it.received)}" }
            )
        ) {
            Eye("Interruptions")
            InShape(Range.Month, MaterialTheme.colorScheme.secondary, MaterialTheme.colorScheme.onSecondary, 168.dp) {
                Text(Fmt.num(r.received), style = WbType.display45, maxLines = 1, autoSize = oneLineAutoSize(WbType.display45), modifier = Modifier.padding(horizontal = 16.dp))
            }
            Gap(12.dp)
            Unit("notifications")
            Line(openedAfter(m, r.followed, r.senders))
            Gap(20.dp)
            RowList(r.senders.map { it.key to Fmt.num(it.received) }, m)
            r.never?.let { s ->
                Gap(12.dp)
                InsightRow(s.key, "${m.h.label(s.key)} sent ${Fmt.num(s.received)}. You opened none.", m.h.label(s.key), LocalContentColor.current.copy(alpha = 0.09f), actions)
            }
        },
        Slide(
            title = "That's your week",
            tone = Tone.H,
            share = SlideShareData(
                eyebrow = "WEEK IN REVIEW · ${r.name.uppercase()}",
                title = "Weekly summary",
                heroValue = "${Fmt.dur(r.avgSec)} / day",
                subtitle = "${Fmt.dur(r.totalSec)} total · ${Fmt.pl(r.received, "notification")}",
                detailLines = listOfNotNull(
                    "Lightest day: ${Fmt.weekday(r.lightest)} (${Fmt.dur(ld.totalSec)})",
                    underGoalLine
                )
            )
        ) {
            StillShape(Range.Day, 168.dp, MaterialTheme.colorScheme.primary)
            Gap(20.dp)
            Text("That's your week", style = WbType.display36, modifier = Modifier.semantics { heading() })
            Line("Your next recap is ready ${Fmt.weekday(r.nextOn)}, ${Fmt.shortDate(r.nextOn)}.")
            Gap(24.dp)
            PreviewButton("See the week's details", ButtonKind.Filled, modifier = Modifier.fillMaxWidth(), tall = true, onClick = { view.recap = false; view.go(Period(Range.Week, days[0])) })
            Gap(12.dp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Symbols.Lock, null, Modifier.size(16.dp))
                HGap(6.dp)
                Text("Worked out on your phone. Nothing leaves it.", style = WbType.body14)
            }
        }
    )
}

/** Renders a clean 1080×1350 visual card PNG for sharing a single Weekly Recap slide. */
private fun renderRecapSlideCard(
    data: SlideShareData,
    bg: Color,
    fg: Color,
    accent: Color,
    typeface: Typeface? = null
): Bitmap {
    val width = 1080
    val height = 1350
    val flexBold = "'wght' 700, 'wdth' 100, 'slnt' 0, 'GRAD' 0, 'ROND' 0"
    val flexRegular = "'wght' 400, 'wdth' 100, 'slnt' 0, 'GRAD' 0, 'ROND' 0"
    val bitmap = createBitmap(width, height)
    val canvas = Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    // Matte editorial gradient wash
    paint.shader = LinearGradient(0f, 0f, 0f, height.toFloat(), bg.toArgb(), bg.copy(alpha = 0.92f).toArgb(), Shader.TileMode.CLAMP)
    canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
    paint.shader = null

    val accentWash = accent.copy(alpha = 0.16f).toArgb()
    paint.shader = LinearGradient(width.toFloat(), 0f, 0f, height * 0.5f, accentWash, android.graphics.Color.TRANSPARENT, Shader.TileMode.CLAMP)
    canvas.drawRect(0f, 0f, width.toFloat(), height * 0.5f, paint)
    paint.shader = null

    val cardRect = RectF(64f, 64f, width - 64f, height - 64f)
    paint.style = Paint.Style.STROKE
    paint.strokeWidth = 3f
    paint.color = fg.copy(alpha = 0.16f).toArgb()
    canvas.drawRoundRect(cardRect, 64f, 64f, paint)
    paint.style = Paint.Style.FILL

    val eyebrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = accent.toArgb()
        textSize = 34f
        if (typeface != null) this.typeface = typeface
        fontVariationSettings = flexBold
        letterSpacing = 0.06f
    }
    canvas.drawText(data.eyebrow.take(36), 120f, 184f, eyebrowPaint)

    val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = fg.copy(alpha = 0.82f).toArgb()
        textSize = 48f
        if (typeface != null) this.typeface = typeface
        fontVariationSettings = flexRegular
    }
    val maxTitleWidth = width - 240f
    canvas.drawText(ellipsizeSingleLine(data.title, titlePaint, maxTitleWidth), 120f, 286f, titlePaint)

    val heroPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = fg.toArgb()
        textSize = 112f
        if (typeface != null) this.typeface = typeface
        fontVariationSettings = flexBold
    }
    val heroText = data.heroValue
    val maxHeroWidth = width - 240f
    while (heroPaint.measureText(heroText) > maxHeroWidth && heroPaint.textSize > 48f) {
        heroPaint.textSize -= 4f
    }
    canvas.drawText(heroText, 120f, 456f, heroPaint)

    val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = fg.copy(alpha = 0.88f).toArgb()
        textSize = 42f
        if (typeface != null) this.typeface = typeface
        fontVariationSettings = flexRegular
    }
    var yPos = 556f
    for (line in wrapTextLines(data.subtitle, subPaint, maxHeroWidth)) {
        canvas.drawText(line, 120f, yPos, subPaint)
        yPos += 58f
    }

    yPos += 40f
    val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fg.copy(alpha = 0.09f).toArgb() }
    val detailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = fg.toArgb()
        textSize = 36f
        if (typeface != null) this.typeface = typeface
        fontVariationSettings = flexRegular
    }
    val maxDetailWidth = width - 304f
    for (detail in data.detailLines.take(4)) {
        if (yPos > height - 220f) break
        val rect = RectF(120f, yPos - 44f, width - 120f, yPos + 32f)
        canvas.drawRoundRect(rect, 24f, 24f, pillPaint)
        canvas.drawText(ellipsizeSingleLine(detail, detailPaint, maxDetailWidth), 152f, yPos + 6f, detailPaint)
        yPos += 100f
    }

    val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = fg.copy(alpha = 0.62f).toArgb()
        textSize = 30f
        if (typeface != null) this.typeface = typeface
        fontVariationSettings = flexRegular
    }
    canvas.drawText("Intelligent Search · Wellbeing", 120f, height - 120f, footerPaint)
    return bitmap
}

private fun ellipsizeSingleLine(text: String, paint: Paint, maxWidth: Float): String {
    if (paint.measureText(text) <= maxWidth) return text
    val ellipsisW = paint.measureText("…")
    val count = paint.breakText(text, true, (maxWidth - ellipsisW).coerceAtLeast(0f), null).coerceAtLeast(1)
    return text.take(count).trimEnd() + "…"
}

private fun wrapTextLines(text: String, paint: Paint, maxWidth: Float): List<String> {
    if (text.isBlank()) return emptyList()
    val words = text.split(' ')
    val lines = mutableListOf<String>()
    var current = ""
    for (word in words) {
        val candidate = if (current.isEmpty()) word else "$current $word"
        if (paint.measureText(candidate) <= maxWidth) {
            current = candidate
        } else {
            if (current.isNotEmpty()) lines += current
            current = word
        }
    }
    if (current.isNotEmpty()) lines += current
    return lines.take(3)
}

/** A slide's figure inside its range shape, at a size that fills the slide. */
@Composable
private fun InShape(range: Range, color: androidx.compose.ui.graphics.Color, on: androidx.compose.ui.graphics.Color, size: androidx.compose.ui.unit.Dp = 200.dp, content: @Composable () -> Unit) {
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        StillShape(range, size, color)
        CompositionLocalProvider(LocalContentColor provides on) { content() }
    }
}

@Composable private fun Eye(t: String) { Text(t, style = WbType.value14, modifier = Modifier.semantics { heading() }); Gap(12.dp) }
@Composable private fun Unit(t: String) { Gap(2.dp); Text(t, style = WbType.name16) }
@Composable private fun Line(t: String) { Gap(16.dp); Text(t, style = WbType.title20) }
@Composable private fun Small(t: String) { Gap(12.dp); Text(t, style = WbType.body14) }

@Composable
private fun RowList(rows: List<Pair<String, String>>, m: WellbeingModel) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        rows.forEachIndexed { i, (k, v) ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).background(LocalContentColor.current.copy(alpha = 0.09f), segmentShape(i, rows.size)).padding(start = 8.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AppIcon(k, 40.dp, fallback = if (k == Attribution.GEMINI) Symbols.AutoAwesome else null)
                HGap(12.dp)
                Text(m.h.label(k), style = WbType.name16, modifier = Modifier.weight(1f))
                Text(v, style = WbType.title16)
            }
        }
    }
}
