package com.pixel.intelligentsearch.feature.search

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pixel.intelligentsearch.core.data.CalendarEvent
import com.pixel.intelligentsearch.core.search.CalendarSearchMatcher
import com.pixel.intelligentsearch.core.security.SafeWebLaunch
import com.pixel.intelligentsearch.core.system.launchSafeIntent
import com.pixel.intelligentsearch.core.theme.GoogleSansFlex
import com.pixel.intelligentsearch.core.theme.raisedContainer
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import com.pixel.intelligentsearch.core.util.Durations
import com.pixel.intelligentsearch.feature.settings.expressiveRowClickable
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

private const val CALENDAR_NOW_BUCKET_MS = 15_000L

private class CalendarDateFormatters(
    val locale: Locale,
    val month: DateTimeFormatter,
    val allDaySameYear: DateTimeFormatter,
    val allDayOtherYear: DateTimeFormatter
)

@Volatile
private var cachedCalendarFormatters: CalendarDateFormatters? = null

private fun calendarFormatters(locale: Locale): CalendarDateFormatters {
    val existing = cachedCalendarFormatters
    if (existing != null && existing.locale == locale) return existing
    return CalendarDateFormatters(
        locale = locale,
        month = DateTimeFormatter.ofPattern("MMM", locale),
        allDaySameYear = DateTimeFormatter.ofPattern("EEE, MMM d", locale),
        allDayOtherYear = DateTimeFormatter.ofPattern("EEE, MMM d, yyyy", locale)
    ).also { cachedCalendarFormatters = it }
}

/**
 * Opens an external calendar HTTPS URL (Join Call or Tor/web Directions) fail-closed: routes strictly
 * through [SafeWebLaunch.forAddress] and never falls back to a web search engine on invalid URLs.
 */
internal fun openCalendarExternalUrl(context: Context, s: OverlayScope, url: String) {
    when (val launch = SafeWebLaunch.forAddress(context, url, s.settingsState.searchEngine)) {
        is SafeWebLaunch.Launch.Open -> launchSafeIntent(context, launch.intent)
        SafeWebLaunch.Launch.NeedsTorBrowser -> s.ui.showTorInstallPopup = true
        SafeWebLaunch.Launch.NotAWebAddress -> Unit
    }
}

/**
 * Renders matching Calendar events in a Material 3 Expressive segmented card group with
 * a date badge, relative day/time detail, and optional 1-tap Join Call & Directions chips.
 *
 * Engineered by NG Designs.
 */
internal fun LazyListScope.calendarResultItems(
    events: List<CalendarEvent>,
    is24Hour: Boolean,
    torSelected: Boolean,
    highlight: @Composable @androidx.compose.ui.UiComposable (CalendarEvent, Shape) -> Modifier,
    onOpenExternalUrl: (String) -> Unit,
    onOpened: () -> Unit
) {
    if (events.isEmpty()) return
    val distinctEvents = if (events.size <= 1) events else events.distinctBy(ResultListKeys::calendarEvent)
    val count = distinctEvents.size
    val nowBucket = (System.currentTimeMillis() / CALENDAR_NOW_BUCKET_MS) * CALENDAR_NOW_BUCKET_MS
    resultRow(key = "calendar_events_header", contentType = "section_label") {
        OverlaySectionLabel("Calendar")
    }
    distinctEvents.forEachIndexed { index, event ->
        val itemKey = ResultListKeys.calendarEvent(event)
        resultRow(key = itemKey, contentType = "calendar_event") {
            val shape = segmentedCardShape(index, count)
            CalendarEventResultRow(
                event = event,
                nowMs = nowBucket,
                is24Hour = is24Hour,
                torSelected = torSelected,
                onOpenExternalUrl = onOpenExternalUrl,
                onOpened = onOpened,
                modifier = Modifier
                    .padding(horizontal = 16.dp)
                    .padding(top = if (index == 0) 2.dp else 1.dp, bottom = if (index == count - 1) 6.dp else 1.dp)
                    .background(MaterialTheme.colorScheme.raisedContainer, shape)
                    .clip(shape)
                    .then(highlight(event, shape))
            )
        }
    }
}

@Composable
private fun CalendarEventResultRow(
    event: CalendarEvent,
    nowMs: Long,
    is24Hour: Boolean,
    torSelected: Boolean,
    onOpenExternalUrl: (String) -> Unit,
    onOpened: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val density = LocalDensity.current
    val scheme = MaterialTheme.colorScheme
    val locale = androidx.compose.ui.platform.LocalLocale.current.platformLocale
    val monthFormatter = calendarFormatters(locale).month
    val isUpcoming = CalendarSearchMatcher.isUpcoming(event, nowMs)
    val badgeDate = calendarBadgeDate(event)
    val monthText = badgeDate.format(monthFormatter).uppercase(locale)
    val dayText = badgeDate.dayOfMonth.toString()
    val subtitle = calendarEventSubtitle(event, nowMs, is24Hour, locale)
    val hasMeeting = event.meetingUrl.isNotBlank()
    val hasLocation = CalendarSearchMatcher.hasPhysicalLocation(event.location)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .expressiveRowClickable {
                focusManager.clearFocus(force = true)
                keyboardController?.hide()
                onOpened()
                launchSafeIntent(context, CalendarSearchMatcher.openEventIntent(event))
            }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Decorative month/day badge (subtitle already announces full date/time for TalkBack).
        // Capped decorative font scale + min-size ensures clean rendering even at 200% system font size.
        val badgeShape = RoundedCornerShape(14.dp)
        CompositionLocalProvider(
            LocalDensity provides Density(density.density, fontScale = density.fontScale.coerceAtMost(1.25f))
        ) {
            Box(
                modifier = Modifier
                    .sizeIn(minWidth = 42.dp, minHeight = 42.dp)
                    .clearAndSetSemantics {}
                    .clip(badgeShape)
                    .background(
                        color = if (isUpcoming) scheme.primaryContainer else scheme.surfaceContainerHighest,
                        shape = badgeShape
                    )
                    .padding(horizontal = 5.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = monthText,
                        fontSize = 9.sp,
                        lineHeight = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.4.sp,
                        fontFamily = GoogleSansFlex,
                        color = if (isUpcoming) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false
                    )
                    Text(
                        text = dayText,
                        fontSize = 15.sp,
                        lineHeight = 17.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = GoogleSansFlex,
                        color = if (isUpcoming) scheme.onPrimaryContainer else scheme.onSurface,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
        Spacer(modifier = Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = event.title,
                color = scheme.onSurface,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                fontFamily = GoogleSansFlex,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                color = scheme.onSurfaceVariant,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                fontFamily = GoogleSansFlex,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (hasMeeting || hasLocation) {
                Spacer(modifier = Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (hasMeeting) {
                        AssistChip(
                            onClick = {
                                focusManager.clearFocus(force = true)
                                keyboardController?.hide()
                                onOpened()
                                onOpenExternalUrl(event.meetingUrl)
                            },
                            modifier = Modifier.semantics {
                                contentDescription = "Join call for ${event.title}"
                            },
                            label = {
                                Text(
                                    "Join Call",
                                    fontFamily = GoogleSansFlex,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.clearAndSetSemantics {}
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Symbols.Filled.Link,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            colors = AssistChipDefaults.assistChipColors(
                                containerColor = scheme.primaryContainer,
                                labelColor = scheme.onPrimaryContainer,
                                leadingIconContentColor = scheme.onPrimaryContainer
                            ),
                            border = null,
                            shape = RoundedCornerShape(16.dp)
                        )
                    }
                    if (hasLocation) {
                        val trimmedLocation = event.location.trim()
                        AssistChip(
                            onClick = {
                                focusManager.clearFocus(force = true)
                                keyboardController?.hide()
                                onOpened()
                                if (torSelected) {
                                    onOpenExternalUrl(CalendarSearchMatcher.directionsWebUrl(trimmedLocation))
                                } else {
                                    val opened = launchSafeIntent(context, CalendarSearchMatcher.directionsIntent(trimmedLocation))
                                    if (!opened) {
                                        onOpenExternalUrl(CalendarSearchMatcher.directionsWebUrl(trimmedLocation))
                                    }
                                }
                            },
                            modifier = Modifier.semantics {
                                contentDescription = "Directions to $trimmedLocation"
                            },
                            label = {
                                Text(
                                    "Directions",
                                    fontFamily = GoogleSansFlex,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.clearAndSetSemantics {}
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Symbols.Filled.Directions,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            colors = AssistChipDefaults.assistChipColors(
                                containerColor = scheme.surfaceContainerHighest,
                                labelColor = scheme.onSurface,
                                leadingIconContentColor = scheme.primary
                            ),
                            border = BorderStroke(1.dp, scheme.outlineVariant.copy(alpha = 0.35f)),
                            shape = RoundedCornerShape(16.dp)
                        )
                    }
                }
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        Icon(
            imageVector = Symbols.AutoMirrored.Filled.ArrowForward,
            contentDescription = null,
            tint = scheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp)
        )
    }
}

private fun calendarBadgeDate(event: CalendarEvent): java.time.LocalDate {
    val zone = if (event.allDay) ZoneOffset.UTC else ZoneId.systemDefault()
    return Instant.ofEpochMilli(event.beginMillis).atZone(zone).toLocalDate()
}

internal fun calendarEventSubtitle(
    event: CalendarEvent,
    nowMs: Long,
    is24Hour: Boolean,
    locale: Locale = Locale.getDefault()
): String {
    val whenText = if (event.allDay) {
        val date = calendarBadgeDate(event)
        val today = Instant.ofEpochMilli(nowMs).atZone(ZoneId.systemDefault()).toLocalDate()
        val formatters = calendarFormatters(locale)
        val dayLabel = when (date) {
            today -> "Today"
            today.plusDays(1) -> "Tomorrow"
            today.minusDays(1) -> "Yesterday"
            else -> date.format(if (date.year == today.year) formatters.allDaySameYear else formatters.allDayOtherYear)
        }
        "$dayLabel · All day"
    } else {
        Durations.dayAndTime(event.beginMillis, nowMs, is24Hour)
    }
    return if (CalendarSearchMatcher.hasPhysicalLocation(event.location)) "$whenText · ${event.location.trim()}" else whenText
}
