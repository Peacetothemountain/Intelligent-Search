package com.pixel.intelligentsearch.core.glance

import com.pixel.intelligentsearch.core.util.Durations
import android.app.Notification
import android.app.PendingIntent
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap
import com.pixel.intelligentsearch.core.data.CalendarEvent
import com.pixel.intelligentsearch.core.system.MediaSessionAccess
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * The next alarm set in the clock app, ringing at [triggerAt] (wall clock); [showIntent] is the page its app asked
 * to open for it (AlarmClockInfo.getShowIntent), when it gave one.
 */
@Immutable
data class GlanceAlarm(val triggerAt: Long, val showIntent: PendingIntent? = null)

/** A clock app's running timer or stopwatch, read from its notification. */
@Immutable
data class GlanceTimer(
    val key: String,
    val kind: Kind,
    val label: String,
    /** The timer's end, or the stopwatch's start (wall clock). */
    val baseTime: Long,
    val appLabel: String,
    val packageName: String,
    val contentIntent: PendingIntent?
) {
    enum class Kind { Timer, TimesUp, Stopwatch }
}

/** What a media session is playing, and its controls. */
@Immutable
data class GlanceMedia(
    val title: String,
    val artist: String,
    val appLabel: String,
    val packageName: String,
    val isPlaying: Boolean,
    val artwork: ImageBitmap?,
    val controls: MediaControls,
    /** The track's length and position, for the seek bar; null when the session has no length (a live stream). */
    val progress: MediaSessionAccess.Progress? = null,
    /** Dominant album-art HCT accent ARGB computed once off-Main by [AndroidGlanceSource], or null. */
    val accentArgb: Int? = null
)

/** Play, pause, skip and seek for a [GlanceMedia]; equal for the same session, so a fresh snapshot doesn't redraw the card. */
interface MediaControls {
    fun play()
    fun pause()
    fun next()
    fun previous()
    /** Moves to [positionMs] into the track, when the player takes a seek. */
    fun seekTo(positionMs: Long)
    /** Opens the player from [from], the screen tapped: the session's own activity, or the app. */
    fun open(from: android.content.Context)
}

/** Everything At a Glance may show, as last read; [glanceItems] decides what does show. */
@Immutable
data class GlanceSnapshot(
    val alarm: GlanceAlarm? = null,
    val timers: List<GlanceTimer> = emptyList(),
    val media: GlanceMedia? = null,
    /** The next day's calendar events, soonest first. */
    val events: List<CalendarEvent> = emptyList(),
    val birthdays: List<GlanceBirthday> = emptyList()
) {
    companion object {
        val EMPTY = GlanceSnapshot()
    }
}

/**
 * What decides which At a Glance items can show: the section's switch and each item's own in Discover's settings, and
 * the sources the items read from: timers need notification access, calendar events the calendar permission,
 * birthdays contact search, and media notification access too (checked where the sessions are read).
 */
@Immutable
data class GlanceToggles(
    val enabled: Boolean = true,
    val alarm: Boolean = true,
    val timers: Boolean = true,
    val media: Boolean = true,
    val calendar: Boolean = true,
    val birthdays: Boolean = true,
    /** Android's notification access: timers are read from the clock's notifications. */
    val notifications: Boolean = false,
    /** Results -> Contacts: birthdays come from the contacts, so they show only while contact search is on. */
    val contacts: Boolean = false,
    /**
     * Android's calendar permission. It is asked for only as Calendar Events is turned on, and checked again here so
     * a permission taken back later hides the events, and stops their reading, though the switch is still on.
     */
    val calendarAccess: Boolean = false
) {
    val alarmOn: Boolean get() = enabled && alarm

    /** Whether timers are read: their switch on and notification access granted. */
    val timersOn: Boolean get() = enabled && timers && notifications

    val mediaOn: Boolean get() = enabled && media

    /** Whether calendar events are read: their switch on and the calendar allowed. */
    val calendarOn: Boolean get() = enabled && calendar && calendarAccess

    /** Whether birthdays are read: their switch and contact search on. */
    val birthdaysOn: Boolean get() = enabled && birthdays && contacts

    /** Whether anything at all can show, so nothing is read for an empty section. */
    val anyOn: Boolean get() = alarmOn || timersOn || mediaOn || calendarOn || birthdaysOn
}

/** One card in At a Glance; [key] keeps each in place in the list. */
@androidx.compose.runtime.Immutable
sealed interface GlanceItem {
    val key: String

    data class Timer(val timer: GlanceTimer) : GlanceItem {
        override val key get() = "glance_timer_${timer.key}"
    }
    data class Alarm(val alarm: GlanceAlarm) : GlanceItem {
        override val key get() = "glance_alarm"
    }
    data class Media(val media: GlanceMedia) : GlanceItem {
        override val key get() = "glance_media_${media.packageName}"
    }
    data class Event(val event: CalendarEvent) : GlanceItem {
        // Title and time can repeat (the same meeting on two calendars); the instance's event id and start cannot.
        override val key get() = "glance_event_${event.eventId}_${event.beginMillis}_${event.title}"
    }
    data class Birthday(val birthday: GlanceBirthday) : GlanceItem {
        override val key get() = "glance_birthday_${birthday.contactId}"
    }

    /** The one-time line asking for a rating, once the app has been well used. */
    data object RateAsk : GlanceItem {
        override val key get() = "glance_rate_ask"
    }

    /** One-time seasonal card inviting users to try the Christmas themes during the holiday window. */
    data object HolidayThemes : GlanceItem {
        override val key get() = "glance_holiday_themes"
    }
}

/** How far ahead the next alarm shows: half a day, as the Pixel's own At a Glance does. */
const val GLANCE_ALARM_WINDOW_MS = 12 * 60 * 60 * 1000L
const val GLANCE_MAX_TIMERS = 3
const val GLANCE_MAX_EVENTS = 3

/** How far ahead calendar events show: the next day. */
const val GLANCE_EVENT_WINDOW_MS = 24 * 60 * 60 * 1000L

/**
 * What At a Glance shows at [now], in order: running timers and stopwatches, the next alarm within
 * [GLANCE_ALARM_WINDOW_MS], what is playing, the next day's calendar events and birthdays this week, the order of
 * their switches in Discover's settings. Each only with its switch on; timers also need notification access, calendar
 * events the calendar permission and birthdays contact search ([GlanceToggles]).
 */
fun glanceItems(
    snapshot: GlanceSnapshot,
    toggles: GlanceToggles,
    now: Long,
    zone: ZoneId = ZoneId.systemDefault()
): List<GlanceItem> {
    if (!toggles.enabled) return emptyList()
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val tomorrow = today.plusDays(1)
    return buildList {
        if (toggles.timersOn) snapshot.timers.take(GLANCE_MAX_TIMERS).forEach { add(GlanceItem.Timer(it)) }
        snapshot.alarm?.takeIf { toggles.alarmOn && it.triggerAt - now in 0..GLANCE_ALARM_WINDOW_MS }?.let { add(GlanceItem.Alarm(it)) }
        snapshot.media?.takeIf { toggles.mediaOn }?.let { add(GlanceItem.Media(it)) }
        if (toggles.calendarOn) snapshot.events.filter { event ->
            isGlanceEventUpcoming(event, now, today, tomorrow)
        }.map { GlanceItem.Event(it) }.distinctBy { it.key }.take(GLANCE_MAX_EVENTS).forEach(::add)
        if (toggles.birthdaysOn) snapshot.birthdays.forEach { add(GlanceItem.Birthday(it)) }
    }
}

/**
 * Whether [event] belongs in At a Glance at [now] on local date [today].
 *
 * Android's CalendarContract.Instances stores all-day BEGIN/END at UTC midnight (ZoneOffset.UTC) rather than local
 * time, so all-day instances are compared by their UTC calendar dates against local [today]..[tomorrow]: yesterday's
 * all-day events drop immediately at local midnight instead of staying pinned as "Today · All day", today's stay up
 * all local day west of UTC, and events two days out never leak in early.
 */
private fun isGlanceEventUpcoming(
    event: CalendarEvent,
    now: Long,
    today: LocalDate,
    tomorrow: LocalDate
): Boolean {
    if (!event.allDay) {
        return event.endMillis > now && event.beginMillis - now < GLANCE_EVENT_WINDOW_MS
    }
    val startDate = Instant.ofEpochMilli(event.beginMillis).atOffset(ZoneOffset.UTC).toLocalDate()
    val endDate = if (event.endMillis > event.beginMillis) {
        val rawEnd = Instant.ofEpochMilli(event.endMillis).atOffset(ZoneOffset.UTC).toLocalDate()
        if (rawEnd.isAfter(startDate)) rawEnd else startDate.plusDays(1)
    } else {
        startDate.plusDays(1)
    }
    return !startDate.isAfter(tomorrow) && endDate.isAfter(today)
}

/** The running timers and stopwatches among the indexed notifications, soonest-ending timers first. */
fun timersFrom(entries: List<IndexedNotification>): List<GlanceTimer> = entries.mapNotNull { entry ->
    val chronometer = entry.chronometer ?: return@mapNotNull null
    val kind = when {
        chronometer.countDown -> GlanceTimer.Kind.Timer
        entry.category == Notification.CATEGORY_STOPWATCH -> GlanceTimer.Kind.Stopwatch
        // A clock's alarm-category notification counting up is a timer that has run out.
        entry.category == Notification.CATEGORY_ALARM -> GlanceTimer.Kind.TimesUp
        else -> GlanceTimer.Kind.Stopwatch
    }
    GlanceTimer(entry.key, kind, entry.title, chronometer.baseTime, entry.appLabel, entry.packageName, entry.contentIntent)
}.sortedWith(compareBy<GlanceTimer> { it.kind != GlanceTimer.Kind.TimesUp }.thenBy { it.kind }.thenBy { it.baseTime })

/** What a timer card reads at [now]: the time left, "Time's up", or a stopwatch's time so far. */
fun timerReading(timer: GlanceTimer, now: Long): String = when (timer.kind) {
    GlanceTimer.Kind.Timer -> if (timer.baseTime > now) "${Durations.clock(timer.baseTime - now + 999)} left" else "Time's up"
    GlanceTimer.Kind.TimesUp -> "Time's up"
    GlanceTimer.Kind.Stopwatch -> Durations.clock(now - timer.baseTime)
}


