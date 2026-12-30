package com.pixel.intelligentsearch.feature.search.today.cards.shape

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.pixel.intelligentsearch.core.ui.rememberAnimationsEnabled
import com.pixel.intelligentsearch.core.util.Durations
import com.pixel.intelligentsearch.feature.search.today.cards.AppCardState
import com.pixel.intelligentsearch.feature.search.today.cards.ShapedContent
import com.pixel.intelligentsearch.feature.search.today.cards.SnapLayout
import com.pixel.intelligentsearch.feature.search.today.LocalTodayNow
import com.pixel.intelligentsearch.feature.search.today.isInViewport
import com.pixel.intelligentsearch.feature.search.today.rememberIs24HourFormat
import kotlinx.coroutines.delay
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import kotlin.math.min

/*
 * A shaped card: one of Discover's small designs drawn inside a Material shape that morphs when the shape changes. It
 * draws in once when it first comes on screen (count-ups included) and then holds still, unless it holds one of the
 * page's ambient slots (see AmbientBudget).
 *
 * NG Designs
 */

/** How long a shaped design's drawing in lasts at most; past this everything is in place. */
internal const val TIMELINE_MS = 3_000f

/** Step cadence for draw-in timeline redraws (60 Hz so 120 Hz panels do not double-draw canvas vector frames). */
private const val TIMELINE_FRAME_MS = 1000f / 60f

/** How long a count-up runs. */
private const val COUNT_MS = 900

/**
 * Draws [content]'s shaped design inside the Material shape [shape] (a name from CARD_SHAPES), filling the largest
 * square the [modifier]'s bounds hold, centered. The design is laid out on 180 units and scaled to that square; text
 * too small to read steps aside, the main value always stays. A [private] card is covered by stripes (never a blur)
 * until it is [revealed]. The caller sets the card's content description: the drawing itself has no semantics.
 */
@Composable
internal fun ShapedCard(
    content: ShapedContent,
    shape: String,
    modifier: Modifier = Modifier,
    private: Boolean = false,
    revealed: Boolean = false,
    editTitle: String? = null
) {
    val animate by rememberAnimationsEnabled()
    val colors = rememberShapedColors()
    val type = rememberCardType()
    val outline = rememberMorphingOutline(shape)
    val density = LocalDensity.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val covered = private && !revealed
    var onScreen by remember { mutableStateOf(false) }

    // Drawing in: run only for this design's actual draw-in duration (0 ms for static designs) while the card is on
    // screen and uncovered, then snap to TIMELINE_MS so settled cards perform zero redundant animation frames.
    val timelineDuration = remember(content, shape) { timelineDurationMs(content, shape) }
    val timeline = remember(designOf(content)) {
        Animatable(if (animate && timelineDuration > 0f) 0f else TIMELINE_MS)
    }
    LaunchedEffect(timeline, animate, onScreen, covered, timelineDuration) {
        when {
            !animate || timelineDuration <= 0f -> timeline.snapTo(TIMELINE_MS)
            onScreen && !covered && timeline.value < timelineDuration -> {
                val remaining = (timelineDuration - timeline.value).toInt().coerceAtLeast(1)
                timeline.animateTo(timelineDuration, tween(remaining, easing = LinearEasing))
                timeline.snapTo(TIMELINE_MS)
            }
            timeline.value >= timelineDuration && timeline.value < TIMELINE_MS -> timeline.snapTo(TIMELINE_MS)
        }
    }
    val timelineStep = remember(timeline, timelineDuration) {
        derivedStateOf {
            val v = timeline.value
            when {
                timelineDuration <= 0f || v >= timelineDuration -> TIMELINE_MS
                v <= 0f -> 0f
                else -> (v / TIMELINE_FRAME_MS).toInt() * TIMELINE_FRAME_MS
            }
        }
    }
    val counter = rememberCountUp(content, animate, onScreen && !covered)

    // Covering is instant, so nothing private ever shows; uncovering fades the stripes away.
    val cover = remember { Animatable(if (covered) 1f else 0f) }
    LaunchedEffect(covered, animate) {
        when {
            covered -> cover.snapTo(1f)
            animate -> cover.animateTo(0f, tween(250))
            else -> cover.snapTo(0f)
        }
    }

    val ambient = rememberAmbientTime(wants = !covered && wantsAmbient(content), onScreen = onScreen)
    val extras = rememberCardExtras(content)
    val alarmDegrees = remember(content) {
        if (content is ShapedContent.Alarm) {
            val now = LocalTime.now()
            (((now.hour + now.minute / 60f) - 12f) / 24f * 360f + 360f) % 360f
        } else {
            0f
        }
    }
    val stage = remember(type) { Stage(type) }
    val held = remember { HeldTime() }
    val minText = with(density) { 8.5.dp.toPx() }
    val minIcon = with(density) { 9.dp.toPx() }
    val textScale = shapedTextScale(density.fontScale)
    val windowInfo = LocalWindowInfo.current

    val trackVisibility = wantsAmbient(content) || !onScreen
    Box(
        modifier.then(
            if (trackVisibility) {
                Modifier.onGloballyPositioned {
                    val shown = it.isInViewport(windowInfo.containerSize)
                    if (shown != onScreen) onScreen = shown
                }
            } else Modifier
        )
    ) {
        Spacer(
            Modifier
                .fillMaxSize()
                .clearAndSetSemantics { }
                .drawWithCache {
                    val side = min(size.width, size.height)
                    if (side <= 0f) return@drawWithCache onDrawBehind {}
                    val k = side / DESIGN
                    val offsetX = (size.width - side) / 2f
                    val offsetY = (size.height - side) / 2f
                    onDrawBehind {
                        stage.scope = this
                        stage.colors = colors
                        stage.outline = outline.current
                        stage.k = k
                        stage.t = timelineStep.value
                        stage.ambient = ambient != null
                        stage.now = held.at(ambient?.invoke())
                        stage.count = counter.value
                        stage.countDone = counter.done
                        stage.animate = animate
                        stage.rtl = rtl
                        stage.textScale = textScale
                        stage.minText = minText
                        stage.minIcon = minIcon
                        stage.alpha = 1f
                        stage.shapeName = shape
                        val coverAlpha = if (covered) 1f else cover.value
                        translate(offsetX, offsetY) {
                            scale(k, Offset.Zero) {
                                if (coverAlpha < 1f) stage.design(content, extras, alarmDegrees)
                                if (coverAlpha > 0f) stage.privateCover(coverAlpha, showLabels = editTitle == null)
                            }
                        }
                    }
                }
        )
        if (covered && editTitle != null) {
            val scheme = MaterialTheme.colorScheme
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 18.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(scheme.surfaceContainerHigh.copy(alpha = 0.94f))
                    .padding(horizontal = 12.dp, vertical = 7.dp)
                    .clearAndSetSemantics {}
            ) {
                Icon(Symbols.Filled.Lock, contentDescription = null, tint = scheme.onSurface, modifier = Modifier.size(16.dp))
                Text(
                    editTitle,
                    style = MaterialTheme.typography.labelMedium,
                    color = scheme.onSurface,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    "Private",
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
        }
    }
}

/**
 * A card's ambient time, held where its motion stopped: still at 0 until the card first holds an ambient slot, moving
 * with the page's loop while it holds one, and kept where it was when it lets the slot go, so the light, the record and
 * the drift pick up where they left off rather than jumping. Drawing bookkeeping only, never state.
 */
private class HeldTime {
    private var base = 0f
    private var held = 0f
    private var moving = false

    /** The time to draw at, given the loop's time [loop] now (null while the card holds no slot). */
    fun at(loop: Float?): Float {
        if (loop == null) {
            moving = false
            return held
        }
        if (!moving) {
            base = held - loop
            moving = true
        }
        held = base + loop
        return held
    }
}

/** Draws [content]'s design. */
private fun Stage.design(content: ShapedContent, extras: CardExtras, alarmDegrees: Float) {
    when (content) {
        is ShapedContent.Weather -> weather(content)
        is ShapedContent.Timer -> timer(content)
        is ShapedContent.Alarm -> alarm(content, alarmDegrees)
        is ShapedContent.Delivery -> delivery(content)
        is ShapedContent.Media -> media(content)
        is ShapedContent.Battery -> battery(content)
        is ShapedContent.Word -> word(content)
        is ShapedContent.Countdown -> countdown(content)
        is ShapedContent.Event -> event(content)
        is ShapedContent.Agenda -> agenda(content)
        is ShapedContent.CatchUp -> catchUp(content)
        is ShapedContent.Search -> search(content)
        is ShapedContent.SavedSearch -> savedSearch(content)
        is ShapedContent.Tomorrow -> tomorrow(content)
        is ShapedContent.App -> app(content, extras)
        is ShapedContent.Site -> site(content, extras)
    }
}

/** Exact draw-in timeline duration in ms for [content] in [shape], or 0 when the design has no timeline steps. */
internal fun timelineDurationMs(content: ShapedContent, shape: String): Float = when (content) {
    is ShapedContent.Battery,
    is ShapedContent.Word,
    is ShapedContent.Search,
    is ShapedContent.SavedSearch,
    is ShapedContent.Delivery,
    is ShapedContent.Tomorrow -> 0f
    is ShapedContent.Weather -> {
        val n = min(8, min(content.hours.size, content.rain.size.takeIf { it > 0 } ?: content.hours.size))
        if (n > 0) 150f + (n - 1) * 90f + 500f else 0f
    }
    is ShapedContent.Timer -> 1_050f
    is ShapedContent.Alarm -> 1_350f
    is ShapedContent.Media -> if (content.progress != null) 1_000f else 0f
    is ShapedContent.Countdown -> {
        val n = content.days.coerceIn(1, 30)
        200f + (n - 1) * 28f + 260f
    }
    is ShapedContent.Event -> 1_050f
    is ShapedContent.Agenda ->
        if (content.hours.isEmpty()) 0f
        else (200f + (content.hours.size - 1) * 120f + 360f).coerceAtMost(TIMELINE_MS)
    is ShapedContent.CatchUp -> 850f
    is ShapedContent.Site -> 580f
    is ShapedContent.App -> {
        val d = content.data
        val model = d.model
        val ready = d.state == AppCardState.READY || d.state == AppCardState.STALE
        if (!ready || model == null) {
            if (d.state == AppCardState.UPDATING || d.state == AppCardState.STALE) 2_800f else 580f
        } else if (model.layout == SnapLayout.LIST && model.rows.isNotEmpty() && CardShapes.shapeClass(shape) == ShapeClass.LOBED) {
            850f
        } else {
            580f
        }
    }
}

/** What the card shows, as far as drawing in again goes: a new kind, or an app card in a new state or layout. */
private fun designOf(content: ShapedContent): String = when (content) {
    is ShapedContent.App -> {
        val d = content.data
        "app:${d.state}:${d.model?.layout}"
    }
    else -> content::class.java.simpleName
}

/** Whether [content]'s design has ambient motion to keep (the living light, a spinning record, a shimmer). */
private fun wantsAmbient(content: ShapedContent): Boolean = when (content) {
    is ShapedContent.Battery, is ShapedContent.Word, is ShapedContent.Search, is ShapedContent.SavedSearch -> true
    is ShapedContent.Media -> content.playing
    is ShapedContent.App -> (content.data.state == AppCardState.READY && content.data.model != null) || content.data.state == AppCardState.STALE || content.data.state == AppCardState.UPDATING
    else -> false
}

/** The number a design counts up to, if it has one. */
internal fun mainNumber(content: ShapedContent): Double? = when (content) {
    is ShapedContent.Battery -> content.level.toDouble()
    is ShapedContent.Countdown -> content.days.toDouble().takeIf { content.days > 0 }
    is ShapedContent.Weather -> splitNumber(content.temperature)?.first?.toDouble()
    is ShapedContent.App -> content.data.model?.takeIf { it.layout == SnapLayout.HERO }?.number
    else -> null
}

/** A count-up: from [from] to [to] as [progress] runs, eased. */
@Stable
private class CountUp(from: Double, to: Double?, start: Float) {
    var from by mutableDoubleStateOf(from)
    var to by mutableStateOf(to)
    var first = true
    val progress = Animatable(start)

    /** The number now, or null with nothing to count. Read in drawing. */
    val value: Double?
        get() = to?.let { from + (it - from) * easeOut(progress.value) }

    val done: Boolean get() = progress.value >= 1f
}

/**
 * Counts up to [content]'s number: from 0 (or the widget's number before its update) when the card first shows,
 * and from the old number to the new one on each change. At once with animations off; only while [canStart].
 */
@Composable
private fun rememberCountUp(content: ShapedContent, animate: Boolean, canStart: Boolean): CountUp {
    val target = mainNumber(content)
    val modelFrom = (content as? ShapedContent.App)?.data?.model?.from
    val count = remember { CountUp(modelFrom ?: 0.0, target, if (animate && target != null) 0f else 1f) }
    LaunchedEffect(target, animate, canStart) {
        if (target != count.to) {
            val old = count.to
            count.from = modelFrom ?: (if (old == null) 0.0 else count.value ?: 0.0)
            count.first = old == null
            count.to = target
            count.progress.snapTo(if (target == null) 1f else 0f)
        }
        when {
            !animate -> count.progress.snapTo(1f)
            canStart && count.progress.value < 1f ->
                count.progress.animateTo(1f, tween(COUNT_MS, delayMillis = if (count.first) 150 else 0, easing = LinearEasing))
        }
    }
    return count
}

/**
 * The time now as a clock widget shows it, in the phone's 12- or 24-hour format without AM or PM, changing on the
 * minute while [enabled] (empty otherwise). Only this recomposes, once a minute.
 */
@Composable
internal fun rememberClockText(enabled: Boolean): String {
    val is24 = rememberIs24HourFormat()
    val locale = LocalConfiguration.current.locales[0]
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val clock by produceState("", enabled, locale, is24, lifecycle) {
        if (!enabled) {
            value = ""
            return@produceState
        }
        val pattern = if (is24) "H:mm" else "h:mm"
        val format = java.time.format.DateTimeFormatter.ofPattern(pattern, locale)
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val now = LocalTime.now()
                value = format.format(now)
                delay(((60 - now.second) * 1000L - now.nano / 1_000_000L).coerceAtLeast(200L))
            }
        }
    }
    return clock
}

/** Formats how long ago [readAt] was relative to [nowMs]; empty before a first read. */
internal fun formatAgo(readAt: Long, nowMs: Long): String =
    if (readAt > 0L) Durations.ago((nowMs - readAt).coerceAtLeast(0L)) else ""

/**
 * How long ago [readAt] (wall clock) was, as "2 min ago"; empty before a first read. Reads [now] inside
 * [derivedStateOf] so stale app/site timestamps update live as Discover's clock ticks without freezing.
 */
@Composable
internal fun rememberAgo(
    readAt: Long,
    now: () -> Long = LocalTodayNow.current ?: System::currentTimeMillis
): String {
    val ago by remember(readAt, now) {
        derivedStateOf { formatAgo(readAt, now()) }
    }
    return ago
}

/** The extras an app or site card needs as it composes: its icon, the clock, how long ago it was read, the week. */
@Composable
private fun rememberCardExtras(content: ShapedContent): CardExtras {
    val locale = LocalConfiguration.current.locales[0]
    val app = content as? ShapedContent.App
    val model = app?.data?.model
    val clock = rememberClockText(model?.layout == SnapLayout.CLOCK)
    val readAt = app?.data?.updatedAt ?: (content as? ShapedContent.Site)?.data?.readAt ?: 0L
    val ago = rememberAgo(readAt)
    val week = remember(locale, model?.weekday) {
        val first = WeekFields.of(locale).firstDayOfWeek
        val letters = (0 until 7).map { first.plus(it.toLong()).getDisplayName(TextStyle.NARROW, locale) }
        val weekday = model?.weekday ?: 0
        val today = if (weekday in 1..7) (0 until 7).firstOrNull { first.plus(it.toLong()) == DayOfWeek.of(weekday) } ?: -1 else -1
        letters to today
    }
    val number = remember(locale, model?.decimals) { model?.let { numberFormat(locale, it.decimals) } }
    return remember(app?.icon, clock, ago, week, number, locale) {
        CardExtras(app?.icon, clock, ago, week.first, week.second, number, locale)
    }
}
