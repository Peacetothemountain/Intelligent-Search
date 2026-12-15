package com.pixel.intelligentsearch.feature.search

import android.content.ContentUris
import android.content.Context
import com.pixel.intelligentsearch.core.util.Durations
import com.pixel.intelligentsearch.core.system.launchSafeIntent
import android.content.Intent
import android.os.SystemClock
import android.provider.AlarmClock
import android.provider.CalendarContract
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.pixel.intelligentsearch.core.data.CalendarEvent
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.rememberSetting
import com.pixel.intelligentsearch.core.glance.AndroidGlanceSource
import com.pixel.intelligentsearch.core.glance.GlanceBirthday
import com.pixel.intelligentsearch.core.glance.GlanceItem
import com.pixel.intelligentsearch.core.glance.GlanceMedia
import com.pixel.intelligentsearch.core.glance.GlanceSnapshot
import com.pixel.intelligentsearch.core.glance.GlanceSource
import com.pixel.intelligentsearch.core.glance.GlanceTimer
import com.pixel.intelligentsearch.core.glance.GlanceToggles
import com.pixel.intelligentsearch.core.glance.glanceItems
import com.pixel.intelligentsearch.core.system.openPendingOrApp
import com.pixel.intelligentsearch.core.glance.timerReading
import com.pixel.intelligentsearch.core.ui.expressive.ExpressiveMotionTokens
import com.pixel.intelligentsearch.core.ui.geminiPlateIdleFlow
import com.pixel.intelligentsearch.core.ui.materialYouGeminiPlate
import com.pixel.intelligentsearch.core.ui.rememberAnimationsEnabled
import com.pixel.intelligentsearch.di.appEntryPoint
import com.pixel.intelligentsearch.feature.settings.bouncyClickable
import com.pixel.intelligentsearch.feature.settings.calendarAllowed
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/** Test tag on the At a Glance section's heading. */
internal const val GLANCE_HEADER_TAG = "glance_header"

/**
 * Where At a Glance reads from. Null (the app) reads the phone; screenshot and layout tests hand in fixed data so
 * nothing depends on the machine's battery, alarms or media.
 */
internal val LocalGlanceSource = staticCompositionLocalOf<GlanceSource?> { null }

/**
 * The clocks At a Glance reads: [now] the wall clock, [elapsed] the time since boot that media positions are kept
 * in; [ticks] false holds them still (screenshot tests pass fixed times).
 */
@Immutable
internal class GlanceClock(val now: () -> Long, val ticks: Boolean, val elapsed: () -> Long = SystemClock::elapsedRealtime)

internal val LocalGlanceClock = staticCompositionLocalOf { GlanceClock(System::currentTimeMillis, ticks = true) }

/**
 * True while the search overlay is hidden or fully occluded (e.g. by the opaque Discover/Today layer),
 * pausing background idle-flow shaders, festive clocks, At a Glance clock ticks, and media seek animations.
 */
internal val LocalOverlayPaused = compositionLocalOf { false }

/**
 * The time now, updated every [periodMs] (on the whole period) while composed and ticking, and only while the search
 * is on screen (started): the search is kept between looks, and its rows shouldn't wake the phone in the background.
 */
@Composable
internal fun rememberGlanceNow(periodMs: Long, enabled: Boolean = true): Long {
    val clock = LocalGlanceClock.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    return produceState(clock.now(), clock, periodMs, enabled, lifecycle) {
        value = clock.now()
        if (!clock.ticks) return@produceState
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            value = clock.now()
            if (!enabled) return@repeatOnLifecycle
            while (true) {
                delay((periodMs - clock.now() % periodMs).coerceAtLeast(1L))
                value = clock.now()
            }
        }
    }.value
}

/**
 * Whether Android allows the calendar, read again each time the screen resumes: the user can take it back in
 * Android's settings while the search is kept between looks.
 */
@Composable
internal fun rememberCalendarAllowed(): Boolean {
    val context = LocalContext.current
    var granted by remember(context) { mutableStateOf(calendarAllowed(context)) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) granted = calendarAllowed(context)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    return granted
}

/**
 * At a Glance's switches in Search Behavior, with notification access for the timers, the calendar permission for
 * calendar events and Contacts for birthdays.
 */
@Composable
private fun rememberGlanceToggles(
    notificationAccessGranted: Boolean
): GlanceToggles {
    val enabled by rememberSetting(SettingsManager.GLANCE_ENABLED)
    val alarm by rememberSetting(SettingsManager.GLANCE_ALARM)
    val timers by rememberSetting(SettingsManager.GLANCE_TIMERS)
    val media by rememberSetting(SettingsManager.GLANCE_MEDIA)
    val calendar by rememberSetting(SettingsManager.GLANCE_CALENDAR)
    val birthdays by rememberSetting(SettingsManager.GLANCE_BIRTHDAYS)
    val contacts by rememberSetting(SettingsManager.SEARCH_CONTACTS)
    val calendarAccess = rememberCalendarAllowed()
    return remember(enabled, alarm, timers, media, calendar, birthdays, notificationAccessGranted, contacts, calendarAccess) {
        GlanceToggles(enabled, alarm, timers, media, calendar, birthdays, notificationAccessGranted, contacts, calendarAccess)
    }
}

/**
 * What At a Glance shows now. Its sources are read off the main thread and only while the search is on screen
 * (started) and [active] (the query is empty, the only time the section shows); typing or leaving removes every
 * receiver and listener, and the last cards wait for the query to be cleared. Alarms come into range on a coarse
 * clock; timers tick in their own rows.
 */
@Composable
internal fun rememberGlanceItems(
    hiddenApps: Set<String>,
    active: Boolean,
    notificationAccessGranted: Boolean = rememberNotificationAccessGranted()
): List<GlanceItem> {
    val toggles = rememberGlanceToggles(notificationAccessGranted)
    val context = LocalContext.current
    val source = LocalGlanceSource.current ?: remember(context) {
        AndroidGlanceSource(context.applicationContext, context.appEntryPoint.notificationIndex())
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val snapshot by produceState(GlanceSnapshot.EMPTY, source, toggles, hiddenApps, lifecycle, active) {
        if (!toggles.anyOn) {
            value = GlanceSnapshot.EMPTY
            return@produceState
        }
        if (!active) return@produceState
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            source.snapshots(toggles, hiddenApps).collect { value = it }
        }
    }
    val now = rememberGlanceNow(GLANCE_COARSE_TICK_MS, enabled = active && (snapshot.alarm != null || snapshot.events.isNotEmpty()))
    val items = remember(snapshot, toggles, now) { glanceItems(snapshot, toggles, now) }
    // Once per holiday season until picked or dismissed: invite users to try the Christmas themes.
    // Never stack with the one-time rating card.
    val showHolidayPrompt = toggles.enabled && com.pixel.intelligentsearch.feature.settings.rememberHolidayThemePromptDue()
    // Once, a week in and after enough use: one line asking for a rating, ahead of the rest.
    val askForRating = toggles.enabled && !showHolidayPrompt && rememberRatingAskDue()
    return remember(items, showHolidayPrompt, askForRating) {
        when {
            showHolidayPrompt -> listOf(GlanceItem.HolidayThemes) + items
            askForRating -> listOf(GlanceItem.RateAsk) + items
            else -> items
        }
    }
}

/** The At a Glance card's corner radius: the recent-search pill's 28 dp, on a squarer card. */
private val GLANCE_CARD_RADIUS = 28.dp

/** The At a Glance card's shape. */
internal val GlanceCardShape = RoundedCornerShape(GLANCE_CARD_RADIUS)

/** The shape of one item's row inside the card, which its press and the keyboard's ring follow. */
internal val GlanceRowShape = RoundedCornerShape(20.dp)

/** How often the alarm's "in" time moves on. */
private const val GLANCE_COARSE_TICK_MS = 30_000L

/** Minimum card width at which At a Glance arranges multiple items in a 2-column interior. */
internal val GLANCE_TWO_COLUMN_MIN_WIDTH = 600.dp

/** Whether an At a Glance card of width [availableWidthDp] uses its adaptive 2-column interior. */
internal fun glanceUsesTwoColumns(availableWidthDp: Float): Boolean =
    availableWidthDp >= GLANCE_TWO_COLUMN_MIN_WIDTH.value

/** The card's share of the list's width on phones, and the narrowest and widest it is drawn at ordinary text sizes. */
private const val GLANCE_WIDTH_FRACTION = 0.62f
private val GLANCE_MIN_WIDTH = 232.dp
private val GLANCE_MAX_WIDTH = 340.dp

/**
 * How wide the At a Glance corner card is in a list [available] wide (inside its margins) at [fontScale]: about 62%
 * of it, between 232 dp and 340 dp, so it sits as a signature squarish card in the top start corner on phones.
 */
internal fun glanceCardWidth(available: Dp, fontScale: Float): Dp {
    val min = GLANCE_MIN_WIDTH * fontScale.coerceAtLeast(1f)
    if (min >= available) return available
    return (available * GLANCE_WIDTH_FRACTION).coerceIn(min, maxOf(GLANCE_MAX_WIDTH, min))
}

/** Measures the card at [glanceCardWidth] of the width it is offered. */
private fun Modifier.glanceCardWidth(): Modifier = layout { measurable, constraints ->
    if (!constraints.hasBoundedWidth) {
        val placeable = measurable.measure(constraints)
        return@layout layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }
    val width = glanceCardWidth(constraints.maxWidth.toDp(), fontScale).roundToPx().coerceIn(constraints.minWidth, constraints.maxWidth)
    val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
}

/**
 * The At a Glance section of the empty search: one card in the top start corner holding every item.
 * It is one list item ([ResultListKeys.GLANCE]), so the keyboard's stop on any of its items scrolls the card into view.
 * [highlight] is the keyboard's ring for the item under a key; [onOpened] runs as an item opens something.
 */
internal fun LazyListScope.atAGlanceItems(items: List<GlanceItem>, highlight: @Composable (key: String) -> Modifier, onOpened: () -> Unit) {
    if (items.isEmpty()) return
    resultRow(key = ResultListKeys.GLANCE, contentType = "glance") {
        GlanceCard(items, onOpened = onOpened, highlight = highlight)
    }
}

/**
 * The At a Glance card, in the search bar's own design: the same Gemini plate (deep Material You interior, light
 * pooling and gently flowing along the bottom edge, rim glow) at the bar's opacity (Search Pill Opacity), sitting as
 * a squarish corner card on phones ([glanceCardWidth]) or full-width (`fullWidth = true`, with an adaptive 2-column
 * interior on `>= 600dp` detail panes).
 */
@Composable
internal fun GlanceCard(
    items: List<GlanceItem>,
    onOpened: () -> Unit,
    modifier: Modifier = Modifier,
    fullWidth: Boolean = false,
    horizontalPadding: Dp = 16.dp,
    isPaused: Boolean = LocalOverlayPaused.current,
    highlight: @Composable (key: String) -> Modifier = { Modifier }
) {
    val animate by rememberAnimationsEnabled()
    // The search bar's own design and opacity, so the two read as one family.
    val pillOpacity by rememberSetting(SettingsManager.PILL_OPACITY)
    val plateAlpha = pillAlpha(pillOpacity)
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding, vertical = 4.dp),
        contentAlignment = Alignment.TopStart
    ) {
        val twoColumns = fullWidth && glanceUsesTwoColumns(maxWidth.value) && items.size >= 2
        val cardWidthModifier = if (fullWidth) Modifier.fillMaxWidth() else Modifier.glanceCardWidth()
        Column(
            modifier = cardWidthModifier
                .clip(GlanceCardShape)
                .materialYouGeminiPlate(cornerRadius = GLANCE_CARD_RADIUS, alpha = plateAlpha)
                .geminiPlateIdleFlow(idle = !isPaused, alpha = plateAlpha)
                .then(if (animate) Modifier.animateContentSize(ExpressiveMotionTokens.Spatial.ExpressiveDefault()) else Modifier)
                .padding(6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            GlanceHeader(isPaused = isPaused)
            if (twoColumns) {
                items.chunked(2).forEach { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        for (item in pair) {
                            Box(modifier = Modifier.weight(1f)) {
                                key(item.key) {
                                    GlanceItemRow(item, onOpened, modifier = highlight(item.key), isPaused = isPaused)
                                }
                            }
                        }
                        if (pair.size == 1) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            } else {
                for (item in items) {
                    key(item.key) { GlanceItemRow(item, onOpened, modifier = highlight(item.key), isPaused = isPaused) }
                }
            }
        }
    }
}

/**
 * The top of the card: "At a Glance" in the top start corner, in the theme's accent colour (a heading for TalkBack),
 * as close to the card's edge as its rounded corner leaves room for, and the clock in the top end corner (unless
 * Show Clock is off, in the face Clock Style picks). The heading takes the room the clock leaves and wraps there at
 * large text, so the two never overlap.
 */
@Composable
private fun GlanceHeader(isPaused: Boolean = false) {
    val showClock by rememberSetting(SettingsManager.GLANCE_CLOCK)
    val clockStyle by rememberSetting(SettingsManager.GLANCE_CLOCK_STYLE)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = GLANCE_HEADER_START_INSET, end = 4.dp, top = GLANCE_HEADER_TOP_INSET, bottom = 2.dp),
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = "At a Glance",
            color = MaterialTheme.colorScheme.primary,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .weight(1f)
                .padding(end = 8.dp)
                .semantics { heading() }
                .testTag(GLANCE_HEADER_TAG)
        )
        if (showClock) {
            val baseClock = LocalGlanceClock.current
            if (isPaused && baseClock.ticks) {
                val pausedClock = remember(baseClock) { GlanceClock(baseClock.now, ticks = false, baseClock.elapsed) }
                CompositionLocalProvider(LocalGlanceClock provides pausedClock) {
                    GlanceClockFace(style = GlanceClockStyle.from(clockStyle))
                }
            } else {
                GlanceClockFace(style = GlanceClockStyle.from(clockStyle))
            }
        }
    }
}

/**
 * How far the heading sits in from the card's top start corner, inside the card's own 6 dp padding: 14 dp from the
 * side and 10 dp from the top in all, which keeps its first line clear of the 28 dp corner's curve.
 */
internal val GLANCE_HEADER_START_INSET = 8.dp
internal val GLANCE_HEADER_TOP_INSET = 4.dp

/** One item's row in the card; [modifier] carries the keyboard's ring on it. */
@Composable
private fun GlanceItemRow(item: GlanceItem, onOpened: () -> Unit, modifier: Modifier, isPaused: Boolean = false) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val hideImeAndOpen = {
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
        onOpened()
    }
    val open = {
        hideImeAndOpen()
        openGlanceItem(context, item)
    }
    when (item) {
        is GlanceItem.Timer -> TimerRow(item.timer, open, modifier, isPaused = isPaused)
        is GlanceItem.Alarm -> AlarmRow(item.alarm.triggerAt, open, modifier, isPaused = isPaused)
        is GlanceItem.Media -> MediaRow(item.media, open, modifier, isPaused = isPaused)
        is GlanceItem.Event -> EventRow(item.event, open, modifier, isPaused = isPaused)
        is GlanceItem.Birthday -> BirthdayRow(item.birthday, open, modifier)
        GlanceItem.RateAsk -> RateAskRow(hideImeAndOpen, open, modifier)
        GlanceItem.HolidayThemes -> HolidayThemesRow(modifier)
    }
}

/**
 * One-time seasonal row inviting users to try the Christmas themes with instant 1-tap switching.
 * Picking either theme or tapping Not Now hides the card until the next holiday season.
 */
@Composable
private fun HolidayThemesRow(modifier: Modifier) {
    val context = LocalContext.current
    val applyFull = {
        com.pixel.intelligentsearch.feature.settings.HolidayThemePrompt.applyTheme(
            context,
            com.pixel.intelligentsearch.core.theme.ThemeMode.TIS_THE_SEASON
        )
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        GlanceRow(
            leading = { com.pixel.intelligentsearch.feature.settings.HolidayThemeBadge() },
            title = "Christmas Themes Are Here",
            subtitle = "Try Festive lights or full winter scenes until Jan 2",
            onClick = applyFull,
            modifier = modifier
        )
        // The card is narrow: the main button takes a line of its own, the two quieter ones share the next.
        Column(modifier = Modifier.fillMaxWidth().padding(start = 10.dp, end = 8.dp, bottom = 6.dp)) {
            com.pixel.intelligentsearch.feature.settings.Button(
                onClick = applyFull,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Tis the Season", textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                com.pixel.intelligentsearch.feature.settings.OutlinedButton(
                    onClick = {
                        com.pixel.intelligentsearch.feature.settings.HolidayThemePrompt.applyTheme(
                            context,
                            com.pixel.intelligentsearch.core.theme.ThemeMode.FESTIVE
                        )
                    }
                ) { Text("Festive") }
                com.pixel.intelligentsearch.feature.settings.TextButton(
                    onClick = { com.pixel.intelligentsearch.feature.settings.HolidayThemePrompt.dismiss(context) }
                ) { Text("Not Now") }
            }
        }
    }
}

/**
 * The one-time rating line: a tap on it, or on Rate on Google Play, opens the app's Play Store page. Send Feedback
 * opens an email to the developer, and Not Now only puts the line away. Any of the three is the last time it shows.
 */
@Composable
private fun RateAskRow(onOpened: () -> Unit, rate: () -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    Column(modifier = Modifier.fillMaxWidth()) {
        GlanceRow(
            leading = { GlanceBadge(com.pixel.intelligentsearch.core.ui.symbols.Symbols.Outlined.Star) },
            title = "Enjoying Intelligent Search?",
            subtitle = "A rating helps other people find it",
            onClick = rate,
            modifier = modifier
        )
        // The card is narrow: the main button takes a line of its own, the two quieter ones share the next.
        Column(modifier = Modifier.fillMaxWidth().padding(start = 10.dp, end = 8.dp, bottom = 6.dp)) {
            com.pixel.intelligentsearch.feature.settings.Button(
                onClick = rate,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Rate on Google Play", textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                com.pixel.intelligentsearch.feature.settings.OutlinedButton(
                    onClick = {
                        onOpened()
                        RatingAsk.feedback(context)
                    }
                ) { Text("Send Feedback") }
                com.pixel.intelligentsearch.feature.settings.TextButton(
                    onClick = { RatingAsk.finish(context) }
                ) { Text("Not Now") }
            }
        }
    }
}

/**
 * What an At a Glance item opens, by tap or by Enter: a timer's own page (else the clock's timers, else its app),
 * the alarm's own page (else the clock's alarms, else the app that set it), the player's page, the event in the
 * calendar app at this occurrence (else the calendar at its time), or the contact.
 */
internal fun openGlanceItem(context: Context, item: GlanceItem) {
    when (item) {
        is GlanceItem.Timer -> openPendingOrApp(context, item.timer.contentIntent, item.timer.packageName, fallback = Intent(AlarmClock.ACTION_SHOW_TIMERS))
        is GlanceItem.Alarm -> item.alarm.showIntent.let { show ->
            openPendingOrApp(context, show, show?.creatorPackage.orEmpty(), fallback = Intent(AlarmClock.ACTION_SHOW_ALARMS))
        }
        is GlanceItem.Media -> item.media.controls.open(context)
        GlanceItem.RateAsk -> RatingAsk.rate(context)
        GlanceItem.HolidayThemes -> com.pixel.intelligentsearch.feature.settings.HolidayThemePrompt.applyTheme(
            context,
            com.pixel.intelligentsearch.core.theme.ThemeMode.TIS_THE_SEASON
        )
        is GlanceItem.Event -> launchSafeIntent(context, calendarEventIntent(item.event))
        is GlanceItem.Birthday -> item.birthday.lookupUri.takeIf { it.isNotEmpty() }
            ?.let { launchSafeIntent(context, Intent(Intent.ACTION_VIEW, it.toUri())) }
    }
}

/**
 * The row all At a Glance items share inside the card: a 40 dp round badge or picture, a title and a line under it,
 * and any buttons of the item's own. It has no container of its own (the card is the container); its press and the
 * keyboard's ring follow the row's rounded shape.
 */
@Composable
private fun GlanceRow(
    leading: @Composable () -> Unit,
    title: String,
    subtitle: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = GlanceRowShape
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(modifier)
            .clip(shape)
            .bouncyClickable(shape = shape, onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(start = 10.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        leading()
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f).padding(vertical = 2.dp)) {
            Text(
                text = title,
                color = MaterialTheme.colorScheme.onSurface,
                // Tighter than body text's line height, so a title that wraps stays one item, as close as its subtitle.
                style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 1.3.em),
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/** The round badge on a row: the item's icon on the secondary container, as the OneBox cards badge theirs. */
@Composable
private fun GlanceBadge(icon: ImageVector) {
    Box(
        modifier = Modifier.size(40.dp).background(MaterialTheme.colorScheme.secondaryContainer, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.size(22.dp))
    }
}

/** A running timer counting down each second, a timer that has run out, or a stopwatch counting up. */
@Composable
private fun TimerRow(timer: GlanceTimer, open: () -> Unit, modifier: Modifier, isPaused: Boolean = false) {
    val now = rememberGlanceNow(1_000L, enabled = !isPaused && timer.kind != GlanceTimer.Kind.TimesUp)
    val kindLabel = if (timer.kind == GlanceTimer.Kind.Stopwatch) "Stopwatch" else "Timer"
    val label = timer.label.takeIf { it.isNotBlank() && !it.equals(kindLabel, ignoreCase = true) }
    GlanceRow(
        leading = { GlanceBadge(Symbols.Outlined.Timer) },
        title = "$kindLabel · ${timerReading(timer, now)}",
        subtitle = listOfNotNull(label, timer.appLabel.takeIf { it.isNotBlank() }).joinToString(" · "),
        onClick = open,
        modifier = modifier
    )
}

/** The next alarm, its time in the phone's 12 or 24 hour style; opens the alarm's own page, else the clock's alarms. */
@Composable
private fun AlarmRow(triggerAt: Long, open: () -> Unit, modifier: Modifier, isPaused: Boolean = false) {
    val now = rememberGlanceNow(GLANCE_COARSE_TICK_MS, enabled = !isPaused)
    val is24Hour = rememberIs24HourFormat(now / GLANCE_COARSE_TICK_MS)
    val locale = LocalLocale.current.platformLocale
    val zone = ZoneId.systemDefault()
    val time = remember(triggerAt, is24Hour, locale, zone) {
        formatGlanceTime(triggerAt, is24Hour, locale, zone)
    }
    GlanceRow(
        leading = { GlanceBadge(Symbols.Outlined.Alarm) },
        title = "Alarm · $time",
        subtitle = Durations.until(triggerAt - now),
        onClick = open,
        modifier = modifier
    )
}

/**
 * What is playing: the cover in the matte circle, title and artist (a tap opens the player), then the seek bar and
 * the pill of Previous, Play or Pause and Next ([GlanceMediaControls]).
 */
@Composable
private fun MediaRow(media: GlanceMedia, open: () -> Unit, modifier: Modifier, isPaused: Boolean = false) {
    Column(Modifier.fillMaxWidth()) {
        MediaTitleRow(media, open, modifier)
        GlanceMediaControls(media, isPaused = isPaused)
    }
}

@Composable
private fun MediaTitleRow(media: GlanceMedia, open: () -> Unit, modifier: Modifier) {
    GlanceRow(
        leading = {
            val artwork = media.artwork
            if (artwork != null) {
                Image(
                    bitmap = artwork,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(40.dp)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape)
                        .clip(CircleShape)
                        .matteRing()
                )
            } else {
                GlanceBadge(Symbols.Outlined.MusicNote)
            }
        },
        title = media.title,
        subtitle = listOf(media.artist, media.appLabel).filter { it.isNotBlank() }.joinToString(" · "),
        onClick = open,
        modifier = modifier
    )
}

/** A contact's birthday this week, with their photo when they have one; opens the contact. */
@Composable
private fun BirthdayRow(birthday: GlanceBirthday, open: () -> Unit, modifier: Modifier) {
    val lookupUri = birthday.lookupUri
    val day = birthdayDayLabel(birthday)
    GlanceRow(
        leading = {
            val source = lookupUri.takeIf { it.startsWith("content://") }?.let { ThumbnailSource.ContactPhoto(it) }
            ResultThumbnail(source, 40.dp) { GlanceBadge(Symbols.Outlined.Cake) }
        },
        title = "${birthday.name}'s birthday",
        subtitle = listOfNotNull(day, birthday.turning?.let { "Turns $it" }).joinToString(" · "),
        onClick = open,
        modifier = modifier
    )
}

/**
 * The calendar app on [event]: the event itself at this occurrence, or, for an instance without an event id, the
 * calendar at its time.
 */
internal fun calendarEventIntent(event: CalendarEvent): Intent =
    if (event.eventId > 0L) {
        Intent(Intent.ACTION_VIEW, ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, event.eventId))
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, event.beginMillis)
    } else {
        val time = CalendarContract.CONTENT_URI.buildUpon().appendPath("time")
        ContentUris.appendId(time, event.beginMillis)
        Intent(Intent.ACTION_VIEW, time.build())
    }

/**
 * When an event is, under its title: "Now" once it has started, else "Today" or "Tomorrow" and its [time] (the
 * phone's 12 or 24 hour style), or "All day". An all-day event is kept on its own date, which calendars store at
 * midnight UTC, so it isn't read as the evening before west of UTC.
 */
internal fun calendarEventWhen(event: CalendarEvent, time: String, now: Long, zone: ZoneId = ZoneId.systemDefault()): String {
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val day: LocalDate = if (event.allDay) {
        Instant.ofEpochMilli(event.beginMillis).atOffset(ZoneOffset.UTC).toLocalDate()
    } else {
        if (event.beginMillis <= now) return "Now"
        Instant.ofEpochMilli(event.beginMillis).atZone(zone).toLocalDate()
    }
    val dayLabel = when {
        !day.isAfter(today) -> "Today"
        day == today.plusDays(1) -> "Tomorrow"
        else -> day.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.getDefault())
    }
    return "$dayLabel · ${if (event.allDay) "All day" else time}"
}

/** An upcoming calendar event: its title, then when it is ([calendarEventWhen]); opens the event in the calendar app. */
@Composable
private fun EventRow(event: CalendarEvent, open: () -> Unit, modifier: Modifier, isPaused: Boolean = false) {
    val now = rememberGlanceNow(GLANCE_COARSE_TICK_MS, enabled = !isPaused)
    val is24Hour = rememberIs24HourFormat(now / GLANCE_COARSE_TICK_MS)
    val locale = LocalLocale.current.platformLocale
    val zone = ZoneId.systemDefault()
    val time = remember(event.beginMillis, is24Hour, locale, zone) {
        formatGlanceTime(event.beginMillis, is24Hour, locale, zone)
    }
    GlanceRow(
        leading = { GlanceBadge(Symbols.Outlined.Event) },
        title = event.title,
        subtitle = calendarEventWhen(event, time, now, zone),
        onClick = open,
        modifier = modifier
    )
}

/** "Today", "Tomorrow", or the weekday it falls on. */
internal fun birthdayDayLabel(birthday: GlanceBirthday): String = when (birthday.daysAway) {
    0 -> "Today"
    1 -> "Tomorrow"
    else -> birthday.date.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.getDefault())
}


