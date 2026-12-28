package com.pixel.intelligentsearch.feature.search.today

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import com.pixel.intelligentsearch.core.data.CalendarEvent
import com.pixel.intelligentsearch.core.glance.GlanceItem
import com.pixel.intelligentsearch.core.glance.GlanceMedia
import com.pixel.intelligentsearch.core.glance.GlanceTimer
import com.pixel.intelligentsearch.core.glance.timerReading
import com.pixel.intelligentsearch.core.system.launchSafeIntent
import com.pixel.intelligentsearch.core.ui.rememberAnimationsEnabled
import com.pixel.intelligentsearch.core.util.Durations
import com.pixel.intelligentsearch.feature.search.SquigglySeekBar
import com.pixel.intelligentsearch.feature.search.calendarEventIntent
import com.pixel.intelligentsearch.feature.search.matteRing
import com.pixel.intelligentsearch.feature.search.openGlanceItem
import com.pixel.intelligentsearch.feature.search.rememberGlanceNow
import com.pixel.intelligentsearch.feature.settings.bouncyClickable
import androidx.compose.ui.graphics.luminance
import kotlin.math.abs

/*
 * The page's own card designs at their full size: Up Next, the rest of the day, timer and alarm tiles, Now Playing,
 * and the chips and details they share.
 *
 * NG Designs
 */

/** Up Next's corners, rounder than the other cards'. */
private val HeroShape = RoundedCornerShape(28.dp)

/** Sunset's label on Rest of Your Day. */
private const val SUNSET = "Sunset"

/**
 * A small one-line detail: [parts] (blank ones left out) drawn with dots between them. TalkBack hears them with pauses
 * instead, as it would otherwise be handed each dot to speak.
 */
@Composable
internal fun DetailLine(vararg parts: String?, modifier: Modifier = Modifier) {
    val shown = parts.filterNotNull().filter { it.isNotBlank() }
    Text(
        shown.joinToString(" · "),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.clearAndSetSemantics { text = AnnotatedString(shown.joinToString(", ")) }
    )
}

@Composable
internal fun TodayChip(
    icon: ImageVector?,
    text: String,
    detail: String?,
    /** What TalkBack hears for [detail], when its short drawn form would read as letters. */
    spokenDetail: String? = detail,
    spin: Boolean = false,
    leading: (@Composable (Color) -> Unit)? = null,
    /** A second line under [text] (the weather's moon); the pill grows a little to hold it. */
    below: (@Composable () -> Unit)? = null,
    onClick: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val tall = below != null
    val animate by rememberAnimationsEnabled()
    val wantsSpin = spin && icon != null && animate
    var onScreen by remember { mutableStateOf(false) }
    val containerSize = LocalWindowInfo.current.containerSize
    Box(
        Modifier
            .heightIn(min = 48.dp)
            .clip(CircleShape)
            .bouncyClickable(shape = CircleShape, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Row(
            Modifier
                .then(
                    if (wantsSpin) {
                        Modifier.onGloballyPositioned {
                            val visible = it.isInViewport(containerSize)
                            if (onScreen != visible) onScreen = visible
                        }
                    } else Modifier
                )
                .clip(CircleShape)
                .background(scheme.surfaceContainerHigh)
                .heightIn(min = 38.dp)
                .padding(start = if (tall) 8.dp else 6.dp, end = if (tall) 18.dp else 12.dp, top = if (tall) 9.dp else 6.dp, bottom = if (tall) 9.dp else 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
        Box(Modifier.size(if (tall) 34.dp else 26.dp).background(scheme.tertiaryContainer, CircleShape), contentAlignment = Alignment.Center) {
            val turn = rememberSlowTurn(wantsSpin && onScreen)
            if (icon != null) {
                Icon(
                    icon,
                    contentDescription = null,
                    tint = scheme.onTertiaryContainer,
                    modifier = Modifier.size(if (tall) 21.dp else 17.dp).then(
                        if (wantsSpin && onScreen) Modifier.graphicsLayer { rotationZ = turn() } else Modifier
                    )
                )
            } else {
                leading?.invoke(scheme.onTertiaryContainer)
            }
        }
        Spacer(Modifier.width(if (tall) 10.dp else 8.dp))
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(text, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurface)
                if (detail != null) {
                    Text(
                        " · $detail",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                        // TalkBack hears the detail, not the drawn separator before it.
                        modifier = Modifier.clearAndSetSemantics { this.text = AnnotatedString(spokenDetail ?: detail) }
                    )
                }
            }
            below?.invoke()
        }
    }
    }
}

/** The next event: how long until it starts, when and where, and one tap to directions (when it has a place) or the event. */
@Composable
internal fun UpNextCard(event: CalendarEvent, now: () -> Long, trip: TodayTrip?, askLocation: (() -> Unit)?) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val config = LocalConfiguration.current
    val is24 = rememberIs24HourFormat()
    val time = remember(event.beginMillis, config, is24) {
        android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(event.beginMillis))
    }
    val animate by rememberAnimationsEnabled()
    var onScreen by remember { mutableStateOf(false) }
    val containerSize = LocalWindowInfo.current.containerSize
    Column(
        Modifier
            .fillMaxWidth()
            .then(
                if (animate) {
                    Modifier.onGloballyPositioned {
                        val visible = it.isInViewport(containerSize)
                        if (onScreen != visible) onScreen = visible
                    }
                } else Modifier
            )
            .clip(HeroShape)
            .background(scheme.primaryContainer)
            .sheen(active = onScreen)
            .bouncyClickable(shape = HeroShape) { launchSafeIntent(context, calendarEventIntent(event)) }
            .padding(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 18.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Up next",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = scheme.onPrimaryContainer,
                modifier = Modifier.weight(1f)
            )
            UpNextCountdown(event.beginMillis, now, onScreen)
        }
        Text(
            event.title,
            style = if (config.fontScale <= 1.3f) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.headlineSmall,
            color = scheme.onPrimaryContainer,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 8.dp, bottom = 2.dp)
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Symbols.Outlined.Schedule, null, tint = scheme.onPrimaryContainer, modifier = Modifier.size(17.dp))
            Text(" $time", style = MaterialTheme.typography.bodyMedium, color = scheme.onPrimaryContainer)
            if (event.location.isNotBlank()) {
                // Drawn only: TalkBack hears the time and the place with a pause between them.
                Text("  ·  ", style = MaterialTheme.typography.bodyMedium, color = scheme.onPrimaryContainer.copy(alpha = 0.6f), modifier = Modifier.clearAndSetSemantics {})
                Icon(Symbols.Outlined.LocationOn, null, tint = scheme.onPrimaryContainer, modifier = Modifier.size(17.dp))
                Text(
                    " ${event.location}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onPrimaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (trip != null) {
            LeaveBy(trip, now)
        } else if (askLocation != null && event.location.isNotBlank()) {
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "See when to leave",
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onPrimaryContainer,
                    modifier = Modifier.weight(1f)
                )
                PillButton("Allow location", Symbols.Outlined.LocationOn, filled = false, onClick = askLocation)
            }
        }
        FlowRow(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (event.location.isNotBlank()) {
                PillButton("Directions", Symbols.Filled.Directions, filled = true) {
                    launchSafeIntent(context, Intent(Intent.ACTION_VIEW, "geo:0,0?q=${Uri.encode(event.location)}".toUri()))
                }
            }
            if (event.phone.isNotBlank()) {
                PillButton("Call", Symbols.Filled.Call, filled = event.location.isBlank()) {
                    launchSafeIntent(context, Intent(Intent.ACTION_DIAL, "tel:${Uri.encode(event.phone)}".toUri()))
                }
            }
            // With both Directions and Call there is no room for a third; the card itself opens the event.
            if (event.location.isBlank() || event.phone.isBlank()) {
                PillButton("Open event", Symbols.Outlined.Event, filled = event.location.isBlank() && event.phone.isBlank()) {
                    launchSafeIntent(context, calendarEventIntent(event))
                }
            }
        }
    }
}

@Composable
private fun UpNextCountdown(beginMillis: Long, now: () -> Long, onScreen: Boolean) {
    val scheme = MaterialTheme.colorScheme
    val label by remember(beginMillis, now) {
        derivedStateOf { Durations.until(beginMillis - now()).replaceFirstChar { it.lowercase() } }
    }
    Text(
        label,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        color = scheme.onPrimary,
        modifier = Modifier.breathe(active = onScreen).clip(CircleShape).background(scheme.primary).padding(horizontal = 10.dp, vertical = 4.dp)
    )
}

/**
 * When to leave: the time, a bar filling over the hour before it, and about how long the trip takes. Past the time
 * it says to leave now.
 */
@Composable
private fun LeaveBy(trip: TodayTrip, now: () -> Long) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val config = LocalConfiguration.current
    val is24 = rememberIs24HourFormat()
    val time = remember(trip.leaveAt, config, is24) {
        android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(trip.leaveAt))
    }
    val window = 60 * 60_000L
    val target by remember(trip.leaveAt, now) {
        derivedStateOf { ((now() - (trip.leaveAt - window)).toFloat() / window).coerceIn(0f, 1f) }
    }
    val leaveNow by remember(trip.leaveAt, now) {
        derivedStateOf { trip.leaveAt <= now() }
    }
    val animate by rememberAnimationsEnabled()
    // Read as the bar is laid out, so filling it never rebuilds the card.
    val fill = animateFloatAsState(target, if (animate) tween(800, delayMillis = 300) else snap(), label = "leave by")
    val about = "About ${Durations.minutes(trip.minutes * 60_000L)}"
    // Whether the drive's length had no room left on the line (the largest text on a narrow screen broke it a
    // letter to a line). Only then does it go under the line; wherever it fits, the row is as it always was.
    var squeezed by remember(time, about) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (leaveNow) "Leave now" else "Leave by $time",
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onPrimaryContainer
            )
            Box(
                Modifier
                    .weight(1f)
                    .padding(horizontal = 10.dp)
                    .height(6.dp)
                    .clip(CircleShape)
                    .background(scheme.onPrimaryContainer.copy(alpha = 0.18f))
            ) {
                Box(Modifier.fillWidth { fill.value }.height(6.dp).clip(CircleShape).background(scheme.onPrimaryContainer))
            }
            if (!squeezed) {
                Text(
                    about,
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onPrimaryContainer,
                    onTextLayout = { if (it.lineCount > 1) squeezed = true }
                )
            }
        }
        if (squeezed) Text(about, style = MaterialTheme.typography.bodyMedium, color = scheme.onPrimaryContainer)
    }
}

@Composable
private fun PillButton(label: String, icon: ImageVector, filled: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val container = if (filled) scheme.primary else scheme.onPrimaryContainer.copy(alpha = 0.13f)
    val content = if (filled) scheme.onPrimary else scheme.onPrimaryContainer
    Box(
        Modifier
            .heightIn(min = 48.dp)
            .clip(CircleShape)
            .bouncyClickable(shape = CircleShape, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Row(
            Modifier
                .clip(CircleShape)
                .background(container)
                .heightIn(min = 40.dp)
                .padding(start = 13.dp, end = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, contentDescription = null, tint = content, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(7.dp))
            Text(label, style = MaterialTheme.typography.labelLarge, color = content)
        }
    }
}

/** Computed placement for one label along [RestOfDayTimeline] without overlapping neighbors. */
internal data class TimelineLabelPlacement(val index: Int, val xDp: Float, val above: Boolean)

/**
 * Places labels along a timeline of [totalWidthDp] alternating above and below the line, nudging slightly within
 * bounds when neighbors are close. Returns placed labels plus any [overflow] indices that could not fit cleanly so
 * the UI renders them in an interactive chip row instead of silently dropping events.
 */
internal fun placeRestOfDayLabels(
    positions: List<Float>,
    totalWidthDp: Float,
    labelWidthDp: Float
): Pair<List<TimelineLabelPlacement>, List<Int>> {
    if (positions.isEmpty()) return emptyList<TimelineLabelPlacement>() to emptyList()
    if (totalWidthDp < labelWidthDp) return emptyList<TimelineLabelPlacement>() to positions.indices.toList()
    val maxX = (totalWidthDp - labelWidthDp).coerceAtLeast(0f)
    val gap = 4f
    var aboveEnd = -gap
    var belowEnd = -gap
    var preferAbove = true
    val placed = ArrayList<TimelineLabelPlacement>(positions.size)
    val overflow = ArrayList<Int>()
    positions.forEachIndexed { idx, frac ->
        val ideal = (totalWidthDp * frac - labelWidthDp / 2f).coerceIn(0f, maxX)
        val firstAbove = preferAbove
        val firstEnd = if (firstAbove) aboveEnd else belowEnd
        val secondEnd = if (firstAbove) belowEnd else aboveEnd
        val placedRow: Pair<Boolean, Float>? = when {
            ideal >= firstEnd + gap -> firstAbove to ideal
            ideal >= secondEnd + gap -> !firstAbove to ideal
            firstEnd + gap <= maxX -> firstAbove to (firstEnd + gap)
            secondEnd + gap <= maxX -> !firstAbove to (secondEnd + gap)
            else -> null
        }
        if (placedRow != null) {
            val (above, x) = placedRow
            if (above) aboveEnd = x + labelWidthDp else belowEnd = x + labelWidthDp
            preferAbove = !above
            placed += TimelineLabelPlacement(idx, x, above)
        } else {
            overflow += idx
        }
    }
    return placed to overflow
}

/** Finds the nearest event index along [RestOfDayTimeline] to [touchFrac] (0..1). */
internal fun nearestTimelineEventIndex(positions: List<Float>, touchFrac: Float): Int {
    if (positions.isEmpty()) return -1
    var best = 0
    var bestDist = abs(positions[0] - touchFrac)
    for (i in 1 until positions.size) {
        val d = abs(positions[i] - touchFrac)
        if (d < bestDist) {
            bestDist = d
            best = i
        }
    }
    return best
}

/**
 * The rest of today's events on an interactive timeline from now: tap or scrub any pin to inspect and open its
 * Calendar event (or Weather for Sunset), tap the header to open Calendar, and show any tightly clustered events in a
 * compact interactive chip row instead of silently dropping labels.
 */
@Composable
internal fun RestOfDay(calendar: List<CalendarEvent>, now: () -> Long, sunset: Long?) {
    val events = remember(calendar, sunset) {
        (calendar.take(4) + listOfNotNull(sunset?.let { CalendarEvent(SUNSET, "", -1L, it) })).sortedBy { it.beginMillis }
    }
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val config = LocalConfiguration.current
    val is24 = rememberIs24HourFormat()
    val timeFormat = remember(context, config, is24) { android.text.format.DateFormat.getTimeFormat(context) }
    var selectedIndex by remember(events) { mutableIntStateOf(-1) }

    fun openEvent(event: CalendarEvent) {
        if (event.eventId == -1L) {
            openWeather(context)
        } else {
            launchSafeIntent(context, calendarEventIntent(event))
        }
    }

    fun openCalendarToday() {
        launchSafeIntent(
            context,
            Intent(Intent.ACTION_VIEW, "content://com.android.calendar/time/${now()}".toUri())
        )
    }

    Column(
        Modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(scheme.surfaceContainer.copy(alpha = CARD_ALPHA))
            .animateContentSize()
            .padding(14.dp)
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .bouncyClickable(shape = RoundedCornerShape(12.dp), onClickLabel = "Open calendar") { openCalendarToday() }
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CardLabel(
                Symbols.Outlined.Schedule,
                "Rest of your day",
                detail = if (calendar.size == 1) "1 event" else "${calendar.size} events",
                modifier = Modifier.weight(1f)
            )
            Icon(Symbols.Outlined.ChevronRight, contentDescription = null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
        }
        RestOfDayTimeline(
            events = events,
            now = now,
            selectedIndex = selectedIndex,
            timeFormat = timeFormat,
            onSelect = { idx ->
                if (selectedIndex == idx && idx in events.indices) {
                    openEvent(events[idx])
                } else {
                    selectedIndex = idx
                }
            },
            onScrub = { idx -> selectedIndex = idx }
        )
        val inspected = events.getOrNull(selectedIndex)
        AnimatedVisibility(visible = inspected != null) {
            if (inspected != null) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(scheme.surfaceContainerHigh)
                        .bouncyClickable(shape = RoundedCornerShape(16.dp)) { openEvent(inspected) }
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            inspected.title,
                            style = MaterialTheme.typography.titleSmall,
                            color = scheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        DetailLine(
                            timeFormat.format(java.util.Date(inspected.beginMillis)),
                            inspected.location.takeIf { it.isNotBlank() }
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (inspected.eventId == -1L) "Weather" else "Open",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = scheme.primary
                    )
                }
            }
        }
    }
}

@Composable
private fun RestOfDayTimeline(
    events: List<CalendarEvent>,
    now: () -> Long,
    selectedIndex: Int,
    timeFormat: java.text.DateFormat,
    onSelect: (Int) -> Unit,
    onScrub: (Int) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val overlayLock = LocalOverlayGestureLock.current
    val currentNow = now()
    val start = currentNow - 20 * 60_000L
    val end = maxOf((events.lastOrNull()?.beginMillis ?: currentNow) + 45 * 60_000L, currentNow + 3 * 3_600_000L)
    fun at(ms: Long) = ((ms - start).toFloat() / (end - start)).coerceIn(0.03f, 0.97f)
    val positions = remember(events, start, end) { events.map { at(it.beginMillis) } }
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .padding(top = 6.dp)
    ) {
        val width = maxWidth
        val labelWidthDp = 92f
        val (placements, overflow) = remember(positions, width.value) {
            placeRestOfDayLabels(positions, width.value, labelWidthDp)
        }
        val line = scheme.surfaceContainerHighest
        val fill = scheme.primary
        val pin = scheme.onSurfaceVariant
        val pinFill = scheme.surfaceContainer
        val warm = if (scheme.surface.luminance() < 0.5f) Color(0xFFF2B872) else Color(0xFFB5651D)
        val nowAt = at(currentNow)
        val density = LocalDensity.current
        val pinStroke = remember(density) { Stroke(with(density) { 2.5.dp.toPx() }) }
        Column(Modifier.fillMaxWidth()) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(96.dp)
                    .pointerInput(positions) {
                        detectTapGestures { tap ->
                            val frac = (tap.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                            val nearest = nearestTimelineEventIndex(positions, frac)
                            if (nearest >= 0) onSelect(nearest)
                        }
                    }
                    .pointerInput(overlayLock) {
                        if (overlayLock == null) return@pointerInput
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            overlayLock.acquireScrubber()
                            try {
                                do {
                                    val ev = awaitPointerEvent(PointerEventPass.Initial)
                                } while (ev.changes.any { it.pressed })
                            } finally {
                                overlayLock.releaseScrubber()
                            }
                        }
                    }
                    .pointerInput(positions) {
                        detectHorizontalDragGestures(
                            onDragStart = { startOffset ->
                                val frac = (startOffset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                val nearest = nearestTimelineEventIndex(positions, frac)
                                if (nearest >= 0) onScrub(nearest)
                            },
                            onHorizontalDrag = { change, _ ->
                                change.consume()
                                val frac = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                val nearest = nearestTimelineEventIndex(positions, frac)
                                if (nearest >= 0) onScrub(nearest)
                            }
                        )
                    }
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    val y = 44.dp.toPx()
                    val stroke = 4.dp.toPx()
                    drawLine(line, Offset(0f, y), Offset(size.width, y), strokeWidth = stroke, cap = StrokeCap.Round)
                    drawLine(fill, Offset(0f, y), Offset(size.width * nowAt, y), strokeWidth = stroke, cap = StrokeCap.Round)
                    events.forEachIndexed { idx, event ->
                        val x = size.width * positions[idx]
                        val isSelected = idx == selectedIndex
                        val pinColor = if (event.eventId == -1L) warm else if (isSelected) fill else pin
                        if (isSelected) {
                            drawCircle(pinColor.copy(alpha = 0.24f), 11.dp.toPx(), Offset(x, y))
                        }
                        drawCircle(pinFill, (if (isSelected) 6.5.dp else 5.dp).toPx(), Offset(x, y))
                        drawCircle(pinColor, (if (isSelected) 6.5.dp else 5.dp).toPx() - 1.25.dp.toPx(), Offset(x, y), style = pinStroke)
                    }
                    drawCircle(fill.copy(alpha = 0.25f), 12.dp.toPx(), Offset(size.width * nowAt, y))
                    drawCircle(fill, 8.dp.toPx(), Offset(size.width * nowAt, y))
                }
                for (placement in placements) {
                    val event = events[placement.index]
                    val isSelected = placement.index == selectedIndex
                    Column(
                        Modifier
                            .width(labelWidthDp.dp)
                            .offset(x = placement.xDp.dp, y = if (placement.above) 0.dp else 54.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .bouncyClickable(shape = RoundedCornerShape(8.dp)) { onSelect(placement.index) }
                            .padding(horizontal = 2.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            event.title,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (isSelected) scheme.primary else scheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            timeFormat.format(java.util.Date(event.beginMillis)),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isSelected) scheme.primary else scheme.onSurfaceVariant
                        )
                    }
                }
            }
            if (overflow.isNotEmpty()) {
                val overflowScroll = rememberScrollState()
                val overflowCoords = remember { arrayOfNulls<LayoutCoordinates>(1) }
                DisposableEffect(overlayLock, overflowScroll) {
                    if (overlayLock == null) return@DisposableEffect onDispose {}
                    val region = OverlayGestureLock.HorizontalScrollRegion(
                        boundsInWindow = { overflowCoords[0]?.takeIf { it.isAttached }?.boundsInWindow() },
                        canScrollTowardHome = { overflowScroll.canScrollForward }
                    )
                    overlayLock.registerHorizontalRegion(region)
                    onDispose { overlayLock.unregisterHorizontalRegion(region) }
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp)
                        .onGloballyPositioned { overflowCoords[0] = it }
                        .horizontalScroll(overflowScroll),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    for (idx in overflow) {
                        val event = events.getOrNull(idx) ?: continue
                        val active = selectedIndex == idx
                        Row(
                            Modifier
                                .clip(CircleShape)
                                .background(if (active) scheme.primaryContainer else scheme.surfaceContainerHigh)
                                .bouncyClickable(shape = CircleShape) { onSelect(idx) }
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Text(
                                event.title,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (active) scheme.onPrimaryContainer else scheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                timeFormat.format(java.util.Date(event.beginMillis)),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (active) scheme.onPrimaryContainer.copy(alpha = 0.8f) else scheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

/** A running timer (counting down each second, a ring sweeping each minute) and the next alarm, side by side at the taller one's height. */
@Composable
internal fun TimerAlarmTiles(timer: GlanceTimer?, alarm: GlanceItem.Alarm?, delivery: TodayDelivery?, now: () -> Long) {
    val tiles = listOfNotNull<@Composable (Modifier) -> Unit>(
        timer?.let { { m: Modifier -> TimerTile(it, m) } },
        alarm?.let { { m: Modifier -> AlarmTile(it, now, m) } },
        // Last, so with all three its progress bar gets the full width.
        delivery?.let { { m: Modifier -> DeliveryTile(it, m) } }
    )
    if (tiles.size == 1) {
        tiles.first()(Modifier.fillMaxWidth())
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for (pair in tiles.chunked(2)) {
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (tile in pair) tile(Modifier.weight(1f).fillMaxHeight())
            }
        }
    }
}

@Composable
private fun Tile(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier, content: @Composable () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier
            .heightIn(min = 108.dp)
            .clip(CardShape)
            .background(scheme.surfaceContainer.copy(alpha = CARD_ALPHA))
            .bouncyClickable(shape = CardShape, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 13.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        content()
    }
}

@Composable
private fun TimerTile(timer: GlanceTimer, modifier: Modifier) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val now = rememberGlanceNow(1_000L, enabled = timer.kind != GlanceTimer.Kind.TimesUp)
    val kind = if (timer.kind == GlanceTimer.Kind.Stopwatch) "Stopwatch" else "Timer"
    val label = timer.label.takeIf { it.isNotBlank() && !it.equals(kind, ignoreCase = true) } ?: kind
    val reading = timerReading(timer, now).removeSuffix(" left")
    Tile(Symbols.Outlined.Timer, label, onClick = { openGlanceItem(context, GlanceItem.Timer(timer)) }, modifier = modifier) {
        Row(verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Text(reading, style = MaterialTheme.typography.headlineMedium, color = scheme.onSurface, modifier = Modifier.padding(top = 6.dp))
                // The kind only when the tile's name is the timer's own label: otherwise the name already says it.
                DetailLine(kind.takeIf { label != kind }, timer.appLabel)
            }
            // A ring sweeping once a minute, so the tile is visibly running.
            val sweep = (now % 60_000L) / 60_000f
            val track = scheme.surfaceContainerHighest
            val fill = scheme.primary
            val density = LocalDensity.current
            val strokePx = with(density) { 5.dp.toPx() }
            val trackStroke = remember(strokePx) { Stroke(strokePx) }
            val fillStroke = remember(strokePx) { Stroke(strokePx, cap = StrokeCap.Round) }
            Canvas(Modifier.size(44.dp)) {
                val inset = strokePx / 2
                val arcSize = Size(size.width - strokePx, size.height - strokePx)
                drawArc(track, 0f, 360f, false, Offset(inset, inset), arcSize, style = trackStroke)
                if (timer.kind != GlanceTimer.Kind.TimesUp) {
                    drawArc(fill, -90f, 360f * sweep, false, Offset(inset, inset), arcSize, style = fillStroke)
                }
            }
        }
    }
}

@Composable
private fun AlarmTile(alarm: GlanceItem.Alarm, now: () -> Long, modifier: Modifier) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val config = LocalConfiguration.current
    val is24 = rememberIs24HourFormat()
    val time = remember(alarm.alarm.triggerAt, config, is24) {
        android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(alarm.alarm.triggerAt))
    }
    Tile(Symbols.Outlined.Alarm, "Alarm", onClick = { openGlanceItem(context, alarm) }, modifier = modifier) {
        Text(time, style = MaterialTheme.typography.headlineMedium, color = scheme.onSurface, modifier = Modifier.padding(top = 6.dp))
        AlarmUntilText(alarm.alarm.triggerAt, now)
    }
}

@Composable
private fun AlarmUntilText(triggerAt: Long, now: () -> Long) {
    val until by remember(triggerAt, now) {
        derivedStateOf { Durations.until(triggerAt - now()) }
    }
    Text(until, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** What is playing: the cover, title and artist (a tap opens the player), Play or Pause, and the flowing seek bar. */
@Composable
internal fun NowPlaying(media: GlanceMedia, isPaused: Boolean = false) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val animate by rememberAnimationsEnabled()
    val cornerState = animateDpAsState(
        if (media.isPlaying) 22.dp else 14.dp,
        if (animate) spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMedium) else snap(),
        label = "play button shape"
    )
    val playShape = remember(cornerState) {
        RoundedCornerShape(
            object : CornerSize {
                override fun toPx(shapeSize: Size, density: Density): Float =
                    with(density) { cornerState.value.toPx().coerceAtLeast(0f) }
            }
        )
    }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(scheme.surfaceContainer.copy(alpha = CARD_ALPHA))
            .padding(start = 12.dp, end = 12.dp, top = 11.dp, bottom = if (media.progress != null) 4.dp else 11.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(46.dp)
                    .clip(CircleShape)
                    .background(scheme.surfaceContainerHigh)
                    // The title beside it opens the same player and says what it is, so TalkBack stops there only.
                    .clearAndSetSemantics {}
                    .bouncyClickable(shape = CircleShape) { media.controls.open(context) },
                contentAlignment = Alignment.Center
            ) {
                val artwork = media.artwork
                if (artwork != null) {
                    Image(artwork, null, contentScale = ContentScale.Crop, modifier = Modifier.size(46.dp).clip(CircleShape).matteRing())
                } else {
                    Icon(Symbols.Outlined.MusicNote, null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(22.dp))
                }
            }
            Column(
                Modifier
                    .weight(1f)
                    .padding(horizontal = 12.dp)
                    .bouncyClickable { media.controls.open(context) }
            ) {
                Text(media.title, style = MaterialTheme.typography.titleMedium, color = scheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                DetailLine(media.artist, media.appLabel)
            }
            Box(
                Modifier
                    .size(48.dp)
                    .clip(playShape)
                    .bouncyClickable(shape = playShape) {
                        if (media.isPlaying) media.controls.pause() else media.controls.play()
                    }
                    .semantics { contentDescription = if (media.isPlaying) "Pause" else "Play" },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    Modifier
                        .size(44.dp)
                        .clip(playShape)
                        .background(scheme.primary),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(if (media.isPlaying) Symbols.Filled.Pause else Symbols.Filled.PlayArrow, null, tint = scheme.onPrimary)
                }
            }
        }
        media.progress?.let { progress ->
            val overlayLock = LocalOverlayGestureLock.current
            Box(
                Modifier
                    .fillMaxWidth()
                    .pointerInput(overlayLock) {
                        if (overlayLock == null) return@pointerInput
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            overlayLock.acquireScrubber()
                            try {
                                do {
                                    val ev = awaitPointerEvent(PointerEventPass.Initial)
                                } while (ev.changes.any { it.pressed })
                            } finally {
                                overlayLock.releaseScrubber()
                            }
                        }
                    }
            ) {
                SquigglySeekBar(
                    progress = progress,
                    playing = media.isPlaying,
                    onSeek = media.controls::seekTo,
                    modifier = Modifier.padding(top = 4.dp),
                    isPaused = isPaused
                )
            }
        }
    }
}
