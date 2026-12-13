package com.pixel.intelligentsearch.core.glance

import android.app.Notification
import android.media.session.PlaybackState
import com.pixel.intelligentsearch.core.util.Durations
import com.pixel.intelligentsearch.core.system.MediaSessionAccess
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/** When each At a Glance item shows, and in what order. */
@RunWith(RobolectricTestRunner::class)
class AtAGlanceTest {

    private val now = 1_800_000_000_000L
    private val hour = 60 * 60 * 1000L

    private object NoControls : MediaControls {
        override fun play() {}
        override fun pause() {}
        override fun next() {}
        override fun previous() {}
        override fun seekTo(positionMs: Long) {}
        override fun open(from: android.content.Context) {}
    }

    private val timer = GlanceTimer("t", GlanceTimer.Kind.Timer, "5 min timer", now + 120_000L, "Clock", "com.google.android.deskclock", null)
    private val media = GlanceMedia("Song", "Artist", "Music", "com.example.music", isPlaying = true, artwork = null, controls = NoControls)
    private val birthday = GlanceBirthday(1, "lk", "Ana", 0, LocalDate.of(2027, 1, 15), turning = 30)
    private val everything = GlanceSnapshot(
        alarm = GlanceAlarm(now + 2 * hour),
        timers = listOf(timer),
        media = media,
        birthdays = listOf(birthday)
    )
    private val allOn = GlanceToggles(notifications = true, contacts = true)

    private fun kinds(items: List<GlanceItem>) = items.map { it::class.simpleName }

    @Test
    fun itemsShowInOrderTimersAlarmMediaBirthdays() {
        assertEquals(
            listOf("Timer", "Alarm", "Media", "Birthday"),
            kinds(glanceItems(everything, allOn, now))
        )
    }

    @Test
    fun turningAtAGlanceOffShowsNothing() {
        assertTrue(glanceItems(everything, allOn.copy(enabled = false), now).isEmpty())
        assertFalse(allOn.copy(enabled = false).anyOn)
    }

    /** With At a Glance and their own switches on, the alarm and media need nothing else. */
    @Test
    fun theAlarmAndMediaShowWithOnlyAtAGlanceOn() {
        val onlyGlance = GlanceToggles(enabled = true, notifications = false, contacts = false)
        assertTrue(onlyGlance.anyOn)
        assertEquals(listOf("Alarm", "Media"), kinds(glanceItems(everything, onlyGlance, now)))
    }

    @Test
    fun timersNeedNotificationAccess() {
        val withoutOptIn = GlanceToggles(notifications = false, contacts = true)
        assertEquals(listOf("Alarm", "Media", "Birthday"), kinds(glanceItems(everything, withoutOptIn, now)))
        assertFalse(withoutOptIn.timersOn)
        assertTrue(allOn.timersOn)
        assertFalse("nothing is read with At a Glance off", allOn.copy(enabled = false).timersOn)
    }

    @Test
    fun birthdaysNeedContactSearch() {
        assertEquals(listOf("Timer", "Alarm", "Media"), kinds(glanceItems(everything, allOn.copy(contacts = false), now)))
        assertFalse(allOn.copy(contacts = false).birthdaysOn)
        assertTrue(allOn.birthdaysOn)
        assertFalse("nothing is read with At a Glance off", allOn.copy(enabled = false).birthdaysOn)
    }

    @Test
    fun eachItemHasItsOwnSwitch() {
        assertEquals(listOf("Alarm", "Media", "Birthday"), kinds(glanceItems(everything, allOn.copy(timers = false), now)))
        assertEquals(listOf("Timer", "Media", "Birthday"), kinds(glanceItems(everything, allOn.copy(alarm = false), now)))
        assertEquals(listOf("Timer", "Alarm", "Birthday"), kinds(glanceItems(everything, allOn.copy(media = false), now)))
        assertEquals(listOf("Timer", "Alarm", "Media"), kinds(glanceItems(everything, allOn.copy(birthdays = false), now)))
        assertFalse(allOn.copy(timers = false).timersOn)
        assertFalse(allOn.copy(media = false).mediaOn)
        assertFalse(allOn.copy(alarm = false).alarmOn)
        assertFalse(allOn.copy(birthdays = false).birthdaysOn)
    }

    @Test
    fun withEveryItemOffNothingIsRead() {
        val none = allOn.copy(alarm = false, timers = false, media = false, birthdays = false)
        assertFalse(none.anyOn)
        assertTrue(glanceItems(everything, none, now).isEmpty())
        // One item on is enough to read.
        assertTrue(none.copy(media = true).anyOn)
    }

    /**
     * Calendar events show in the card, after what's playing and before birthdays as their switches are ordered, only
     * with Calendar Events on and the calendar allowed; a permission taken back hides them with the switch still on.
     */
    @Test
    fun calendarEventsNeedTheirSwitchAndTheCalendar() {
        val standup = com.pixel.intelligentsearch.core.data.CalendarEvent("Standup", "10:00", eventId = 8, beginMillis = now + hour)
        val withEvents = everything.copy(events = listOf(standup, standup))
        val allowed = allOn.copy(calendarAccess = true)
        assertEquals(listOf("Timer", "Alarm", "Media", "Event", "Birthday"), kinds(glanceItems(withEvents, allowed, now)))
        assertTrue(allowed.calendarOn)
        assertFalse("the switch off", allowed.copy(calendar = false).calendarOn)
        assertFalse("the calendar not allowed", allOn.calendarOn)
        assertFalse("At a Glance off", allowed.copy(enabled = false).calendarOn)
        assertEquals(listOf("Timer", "Alarm", "Media", "Birthday"), kinds(glanceItems(withEvents, allOn, now)))
        assertEquals(listOf("Timer", "Alarm", "Media", "Birthday"), kinds(glanceItems(withEvents, allowed.copy(calendar = false), now)))
        // Calendar Events alone is enough to read.
        assertTrue(GlanceToggles(alarm = false, timers = false, media = false, birthdays = false, calendarAccess = true).anyOn)
    }

    @Test
    fun theAlarmShowsOnlyInTheNextTwelveHours() {
        fun shows(at: Long) = glanceItems(GlanceSnapshot(alarm = GlanceAlarm(at)), allOn, now).isNotEmpty()
        assertTrue(shows(now + 11 * hour + 59 * 60_000L))
        assertTrue(shows(now + 12 * hour))
        assertFalse(shows(now + 12 * hour + 60_000L))
        assertFalse("an alarm already past", shows(now - 60_000L))
    }

    @Test
    fun aPausedPlayerStaysForHalfAnHour() {
        assertEquals(true, MediaSessionAccess.playingState(PlaybackState.STATE_PLAYING, null, 0L))
        assertEquals(true, MediaSessionAccess.playingState(PlaybackState.STATE_BUFFERING, null, 0L))
        assertEquals(false, MediaSessionAccess.playingState(PlaybackState.STATE_PAUSED, 1_000L, 1_000L + MediaSessionAccess.PAUSED_MEDIA_MS))
        assertNull(MediaSessionAccess.playingState(PlaybackState.STATE_PAUSED, 1_000L, 1_001L + MediaSessionAccess.PAUSED_MEDIA_MS))
        assertNull(MediaSessionAccess.playingState(PlaybackState.STATE_STOPPED, 1_000L, 1_000L))
        assertNull(MediaSessionAccess.playingState(null, null, 0L))
    }

    /** At a Glance and the widget's media row pick the session to show by one rule. */
    @Test
    fun theSessionShownIsThePlayingOneElseOneRecentlyPaused() {
        val now = 10_000_000L
        val pausedRecently = MediaSessionAccess.SessionState("Podcast", PlaybackState.STATE_PAUSED, now - 60_000)
        val pausedLongAgo = MediaSessionAccess.SessionState("Old Song", PlaybackState.STATE_PAUSED, now - 2 * MediaSessionAccess.PAUSED_MEDIA_MS)
        val playing = MediaSessionAccess.SessionState("Song", PlaybackState.STATE_PLAYING, now)
        val untitled = MediaSessionAccess.SessionState(null, PlaybackState.STATE_PLAYING, now)
        assertEquals(2, MediaSessionAccess.pickIndex(listOf(pausedRecently, untitled, playing), now))
        assertEquals(1, MediaSessionAccess.pickIndex(listOf(pausedLongAgo, pausedRecently), now))
        assertNull(MediaSessionAccess.pickIndex(listOf(pausedLongAgo, untitled), now))
        assertNull(MediaSessionAccess.pickIndex(emptyList(), now))
    }

    /** A player left paused leaves when its half hour is up, though nothing about the session changes then. */
    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun aPausedPlayerLeavesOnTimeWithoutAnyChangeToItsSession() = runTest {
        val start = 10_000_000L
        val paused = MediaSessionAccess.SessionState("Podcast", PlaybackState.STATE_PAUSED, start - MediaSessionAccess.PAUSED_MEDIA_MS + 60_000)
        val shown = mutableListOf<String?>()
        val job = launch {
            MediaSessionAccess.pickedBy(flowOf(listOf(paused)), { it }, { start + testScheduler.currentTime })
                .collect { shown += it?.title }
        }
        runCurrent()
        assertEquals(listOf("Podcast"), shown)
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals("still within its half hour", listOf("Podcast"), shown)
        advanceTimeBy(2)
        runCurrent()
        assertEquals(listOf("Podcast", null), shown)
        job.cancel()
    }

    @Test
    fun aPausedPlayerShowsUntilItsHalfHourIsUp() {
        val now = 10_000_000L
        val paused = MediaSessionAccess.SessionState("Podcast", PlaybackState.STATE_PAUSED, now - 60_000)
        val pausedLater = MediaSessionAccess.SessionState("Song", PlaybackState.STATE_PAUSED, now)
        val playing = MediaSessionAccess.SessionState("Radio", PlaybackState.STATE_PLAYING, now)
        assertEquals(now - 60_000 + MediaSessionAccess.PAUSED_MEDIA_MS + 1, MediaSessionAccess.pausedShownUntil(listOf(pausedLater, paused), now))
        assertNull("nothing paused, nothing runs out", MediaSessionAccess.pausedShownUntil(listOf(playing), now))
        assertNull(MediaSessionAccess.pausedShownUntil(listOf(paused.copy(title = null)), now))
    }

    private fun clockEntry(key: String, countDown: Boolean, category: String?, base: Long) = IndexedNotification(
        key, "com.google.android.deskclock", "Clock", "Timer", "", 0L, category = category,
        chronometer = IndexedNotification.Chronometer(countDown, base)
    )

    @Test
    fun timersComeFromTheClocksChronometers() {
        val timers = timersFrom(
            listOf(
                clockEntry("sw", countDown = false, category = Notification.CATEGORY_STOPWATCH, base = 10L),
                clockEntry("late", countDown = true, category = null, base = 900L),
                clockEntry("soon", countDown = true, category = null, base = 500L),
                clockEntry("up", countDown = false, category = Notification.CATEGORY_ALARM, base = 1L),
                IndexedNotification("plain", "com.google.android.deskclock", "Clock", "Bedtime", "", 0L)
            )
        )
        assertEquals(listOf("up", "soon", "late", "sw"), timers.map { it.key })
        assertEquals(
            listOf(GlanceTimer.Kind.TimesUp, GlanceTimer.Kind.Timer, GlanceTimer.Kind.Timer, GlanceTimer.Kind.Stopwatch),
            timers.map { it.kind }
        )
    }

    @Test
    fun timerReadings() {
        assertEquals("2:00 left", timerReading(timer, now))
        assertEquals("1:59 left", timerReading(timer, now + 1_000L))
        assertEquals("Time's up", timerReading(timer, now + 120_000L))
        assertEquals("1:02:03", timerReading(timer.copy(kind = GlanceTimer.Kind.Stopwatch, baseTime = now - 3_723_000L), now))
        assertEquals("0:05", Durations.clock(5_400L))
        assertEquals("12:30", Durations.clock(750_000L))
    }

    @Test
    fun alarmDistances() {
        assertEquals("In 1 min", Durations.until(10_000L))
        assertEquals("In 45 min", Durations.until(45 * 60_000L))
        assertEquals("In 2 hr", Durations.until(2 * hour))
        assertEquals("In 6 hr 20 min", Durations.until(6 * hour + 20 * 60_000L))
    }

    private fun utcMidnight(year: Int, month: Int, day: Int): Long =
        LocalDate.of(year, month, day).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    private fun localMillis(year: Int, month: Int, day: Int, hour: Int, minute: Int, zone: ZoneId): Long =
        LocalDateTime.of(year, month, day, hour, minute).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun allDayEventsRespectUtcDatesAndRollOverAtLocalMidnightWestOfUtc() {
        val la = ZoneId.of("America/Los_Angeles")
        val calendarOnly = GlanceToggles(alarm = false, timers = false, media = false, birthdays = false, calendarAccess = true)
        val holiday = com.pixel.intelligentsearch.core.data.CalendarEvent(
            title = "Holiday",
            startTime = "All day",
            eventId = 10L,
            beginMillis = utcMidnight(2026, 11, 6),
            endMillis = utcMidnight(2026, 11, 7),
            allDay = true
        )
        val twoDaysAhead = com.pixel.intelligentsearch.core.data.CalendarEvent(
            title = "Sunday Fair",
            startTime = "All day",
            eventId = 11L,
            beginMillis = utcMidnight(2026, 11, 8),
            endMillis = utcMidnight(2026, 11, 9),
            allDay = true
        )
        val snapshot = GlanceSnapshot(events = listOf(holiday, twoDaysAhead))

        // Late evening Nov 6 in LA is already Nov 7 UTC (past holiday.endMillis in UTC), yet still Nov 6 locally.
        val lateEvening = localMillis(2026, 11, 6, 23, 59, la)
        val shownBeforeMidnight = glanceItems(snapshot, calendarOnly, lateEvening, la)
            .filterIsInstance<GlanceItem.Event>()
            .map { it.event.title }
        assertEquals(listOf("Holiday"), shownBeforeMidnight)

        // At local midnight Nov 7, yesterday's all-day event drops off instead of staying pinned as "Today · All day",
        // while Nov 8 becomes tomorrow's all-day event.
        val afterMidnight = localMillis(2026, 11, 7, 0, 0, la)
        val shownAfterMidnight = glanceItems(snapshot, calendarOnly, afterMidnight, la)
            .filterIsInstance<GlanceItem.Event>()
            .map { it.event.title }
        assertEquals(listOf("Sunday Fair"), shownAfterMidnight)
    }

    @Test
    fun allDayEventsRollOverAtLocalMidnightEastOfUtc() {
        val tokyo = ZoneId.of("Asia/Tokyo")
        val calendarOnly = GlanceToggles(alarm = false, timers = false, media = false, birthdays = false, calendarAccess = true)
        val conference = com.pixel.intelligentsearch.core.data.CalendarEvent(
            title = "Conference",
            startTime = "All day",
            eventId = 20L,
            beginMillis = utcMidnight(2026, 11, 6),
            endMillis = utcMidnight(2026, 11, 7),
            allDay = true
        )
        val snapshot = GlanceSnapshot(events = listOf(conference))

        // 00:01 JST on Nov 6 is Nov 5 15:01 UTC (before beginMillis in UTC), yet is today locally.
        val earlyToday = localMillis(2026, 11, 6, 0, 1, tokyo)
        assertEquals(1, glanceItems(snapshot, calendarOnly, earlyToday, tokyo).size)

        // 00:00 JST on Nov 7 is Nov 6 15:00 UTC (9 hours before endMillis in UTC), yet yesterday ended locally.
        val localMidnightNextDay = localMillis(2026, 11, 7, 0, 0, tokyo)
        assertTrue(glanceItems(snapshot, calendarOnly, localMidnightNextDay, tokyo).isEmpty())
    }

    @Test
    fun multiDayAndSingleDayWithoutExplicitEndFollowUtcDates() {
        val ny = ZoneId.of("America/New_York")
        val calendarOnly = GlanceToggles(alarm = false, timers = false, media = false, birthdays = false, calendarAccess = true)
        val multiDay = com.pixel.intelligentsearch.core.data.CalendarEvent(
            title = "Summit",
            startTime = "All day",
            eventId = 30L,
            beginMillis = utcMidnight(2026, 11, 5),
            endMillis = utcMidnight(2026, 11, 8),
            allDay = true
        )
        val singleDefaultEnd = com.pixel.intelligentsearch.core.data.CalendarEvent(
            title = "Workshop",
            startTime = "All day",
            eventId = 31L,
            beginMillis = utcMidnight(2026, 11, 6),
            allDay = true
        )
        val snapshot = GlanceSnapshot(events = listOf(multiDay, singleDefaultEnd))

        // Nov 6: both are active.
        assertEquals(
            listOf("Summit", "Workshop"),
            glanceItems(snapshot, calendarOnly, localMillis(2026, 11, 6, 14, 0, ny), ny)
                .filterIsInstance<GlanceItem.Event>().map { it.event.title }
        )
        // Nov 7: Workshop ended at midnight, Summit still runs through Nov 7.
        assertEquals(
            listOf("Summit"),
            glanceItems(snapshot, calendarOnly, localMillis(2026, 11, 7, 9, 0, ny), ny)
                .filterIsInstance<GlanceItem.Event>().map { it.event.title }
        )
        // Nov 8: Summit's exclusive end reached; nothing remains.
        assertTrue(glanceItems(snapshot, calendarOnly, localMillis(2026, 11, 8, 0, 0, ny), ny).isEmpty())
    }
}
