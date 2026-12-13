package com.pixel.intelligentsearch.core.wellbeing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class DayCalculatorPhoneDownTest {

    private val utc: ZoneId = ZoneId.of("UTC")
    private val date: LocalDate = LocalDate.of(2026, 10, 18)
    private val yesterday: LocalDate = date.minusDays(1)
    private val hourStarts: LongArray = WellbeingRepository.hourStarts(date, utc)
    private val dayEnd: Long = hourStarts[24]
    private val prevDayStart: Long = yesterday.atStartOfDay(utc).toInstant().toEpochMilli()

    private fun at(d: LocalDate, hour: Int, minute: Int, second: Int = 0, zone: ZoneId = utc): Long =
        d.atTime(LocalTime.of(hour, minute, second)).atZone(zone).toInstant().toEpochMilli()

    private fun clockMin(d: LocalDate, zone: ZoneId): (Long) -> Int {
        val dayStart = d.atStartOfDay(zone).toInstant().toEpochMilli()
        val epochDay = d.toEpochDay()
        return { t ->
            if (t == dayStart) 0 else Instant.ofEpochMilli(t).atZone(zone).let {
                ((it.toLocalDate().toEpochDay() - epochDay) * 1440 + it.toLocalTime().toSecondOfDay() / 60).toInt()
            }
        }
    }

    private fun appUse(pkg: String, from: Long, to: Long, screenOffAtEnd: Boolean = true): List<UsageEvent> = buildList {
        add(UsageEvent(pkg, EventKind.RESUMED, from, "Main", 1))
        add(UsageEvent(pkg, EventKind.PAUSED, to, "Main", 1))
        add(UsageEvent(pkg, EventKind.STOPPED, to, "Main", 1))
        if (screenOffAtEnd) add(UsageEvent("", EventKind.SCREEN_OFF, to))
    }

    @Test
    fun sleepingPastNoonPreservesPhoneDown() {
        val events = buildList {
            addAll(appUse("com.example.chat", at(yesterday, 23, 0), at(yesterday, 23, 30)))
            addAll(appUse("com.example.maps", at(date, 13, 30), at(date, 13, 45)))
        }

        val summary = DayCalculator.compute(
            date = date,
            events = events,
            hourStarts = hourStarts,
            nowMs = dayEnd,
            eventsFromMs = prevDayStart,
            packageCounts = { true },
            clockMinute = clockMin(date, utc)
        )

        assertEquals(-30, summary.phoneDownStartMin)
        assertEquals(13 * 60 + 30, summary.firstUseMin)
        assertEquals(14 * 60, summary.phoneDownLenMin)
    }

    @Test
    fun lateBedtimeSleepingPastNoonPreservesPhoneDown() {
        val events = buildList {
            addAll(appUse("com.example.video", at(date, 3, 0), at(date, 3, 30)))
            addAll(appUse("com.example.maps", at(date, 13, 0), at(date, 13, 20)))
        }

        val summary = DayCalculator.compute(
            date = date,
            events = events,
            hourStarts = hourStarts,
            nowMs = dayEnd,
            eventsFromMs = prevDayStart,
            packageCounts = { true },
            clockMinute = clockMin(date, utc)
        )

        assertEquals(3 * 60 + 30, summary.phoneDownStartMin)
        assertEquals(13 * 60, summary.firstUseMin)
        assertEquals(9 * 60 + 30, summary.phoneDownLenMin)
    }

    @Test
    fun daytimeWorkStretchPastNoonDoesNotBeatOvernightSleep() {
        val events = buildList {
            addAll(appUse("com.example.chat", at(yesterday, 22, 30), at(yesterday, 23, 0)))
            addAll(appUse("com.example.mail", at(date, 6, 30), at(date, 7, 0)))
            addAll(appUse("com.example.maps", at(date, 15, 30), at(date, 15, 50)))
        }

        val summary = DayCalculator.compute(
            date = date,
            events = events,
            hourStarts = hourStarts,
            nowMs = dayEnd,
            eventsFromMs = prevDayStart,
            packageCounts = { true },
            clockMinute = clockMin(date, utc)
        )

        assertEquals(-60, summary.phoneDownStartMin)
        assertEquals(6 * 60 + 30, summary.firstUseMin)
        assertEquals(7 * 60 + 30, summary.phoneDownLenMin)
        assertEquals(7 * 60, summary.awayStartMin)
        assertEquals(8 * 60 + 30, summary.awayLenMin)
    }

    @Test
    fun noEveningAppUseStillDetectsPhoneDownAcrossAmbientWake() {
        val events = buildList {
            // Yesterday evening: unlocked home screen only (no counted app), then turned screen off at 11:00 PM.
            add(UsageEvent("", EventKind.KEYGUARD_HIDDEN, at(yesterday, 22, 55)))
            add(UsageEvent("", EventKind.SCREEN_OFF, at(yesterday, 23, 0)))
            // Passive ambient notification wake on lock screen (no unlock) at 3:00 AM.
            add(UsageEvent("", EventKind.SCREEN_ON, at(date, 3, 0)))
            add(UsageEvent("", EventKind.SCREEN_OFF, at(date, 3, 0, 5)))
            // Morning unlock and first counted app at 7:15 AM.
            add(UsageEvent("", EventKind.KEYGUARD_HIDDEN, at(date, 7, 14, 55)))
            addAll(appUse("com.example.maps", at(date, 7, 15), at(date, 7, 30)))
        }

        val summary = DayCalculator.compute(
            date = date,
            events = events,
            hourStarts = hourStarts,
            nowMs = dayEnd,
            eventsFromMs = prevDayStart,
            packageCounts = { true },
            clockMinute = clockMin(date, utc)
        )

        assertEquals(-60, summary.phoneDownStartMin)
        assertEquals(7 * 60 + 15, summary.firstUseMin)
        assertEquals(8 * 60 + 15, summary.phoneDownLenMin)
    }

    @Test
    fun noEveningAppUseWithOnlyScreenOffDetectsPhoneDown() {
        val events = buildList {
            add(UsageEvent("", EventKind.SCREEN_OFF, at(yesterday, 23, 0)))
            addAll(appUse("com.example.maps", at(date, 7, 0), at(date, 7, 15)))
        }

        val summary = DayCalculator.compute(
            date = date,
            events = events,
            hourStarts = hourStarts,
            nowMs = dayEnd,
            eventsFromMs = prevDayStart,
            packageCounts = { true },
            clockMinute = clockMin(date, utc)
        )

        assertEquals(-60, summary.phoneDownStartMin)
        assertEquals(7 * 60, summary.firstUseMin)
        assertEquals(8 * 60, summary.phoneDownLenMin)
    }

    @Test
    fun missingPriorRecordsWithNoScreenOffDoesNotFabricatePhoneDown() {
        val events = appUse("com.example.maps", at(date, 7, 30), at(date, 7, 45))

        val summary = DayCalculator.compute(
            date = date,
            events = events,
            hourStarts = hourStarts,
            nowMs = dayEnd,
            eventsFromMs = hourStarts[0],
            packageCounts = { true },
            clockMinute = clockMin(date, utc)
        )

        assertNull(summary.phoneDownStartMin)
        assertNull(summary.phoneDownLenMin)
    }

    @Test
    fun briefCheckAt415AmDoesNotTruncateNight() {
        val events = buildList {
            addAll(appUse("com.example.chat", at(yesterday, 22, 30), at(yesterday, 23, 0)))
            // Brief 2-minute check at 4:15 AM (past the old hard 4 AM cutoff), followed by sleeping until 7:30 AM.
            addAll(appUse("com.example.chat", at(date, 4, 15), at(date, 4, 17)))
            addAll(appUse("com.example.maps", at(date, 7, 30), at(date, 7, 50)))
        }

        val summary = DayCalculator.compute(
            date = date,
            events = events,
            hourStarts = hourStarts,
            nowMs = dayEnd,
            eventsFromMs = prevDayStart,
            packageCounts = { true },
            clockMinute = clockMin(date, utc)
        )

        assertEquals(-60, summary.phoneDownStartMin)
        assertEquals(7 * 60 + 30, summary.firstUseMin)
        assertEquals(8 * 60 + 30, summary.phoneDownLenMin)
        assertEquals(1, summary.nightPickups)
        assertEquals(120, summary.nightUseSec)
    }

    @Test
    fun briefCheckAt415AmWithNoEveningAppUseBridgesNight() {
        val events = buildList {
            add(UsageEvent("", EventKind.SCREEN_OFF, at(yesterday, 23, 0)))
            addAll(appUse("com.example.chat", at(date, 4, 15), at(date, 4, 17)))
            addAll(appUse("com.example.maps", at(date, 7, 30), at(date, 7, 50)))
        }

        val summary = DayCalculator.compute(
            date = date,
            events = events,
            hourStarts = hourStarts,
            nowMs = dayEnd,
            eventsFromMs = prevDayStart,
            packageCounts = { true },
            clockMinute = clockMin(date, utc)
        )

        assertEquals(-60, summary.phoneDownStartMin)
        assertEquals(7 * 60 + 30, summary.firstUseMin)
        assertEquals(8 * 60 + 30, summary.phoneDownLenMin)
        assertEquals(1, summary.nightPickups)
    }

    @Test
    fun briefMorningCheckFollowedByShortCommuteDoesNotExtendNight() {
        val events = buildList {
            addAll(appUse("com.example.chat", at(yesterday, 22, 30), at(yesterday, 23, 0)))
            addAll(appUse("com.example.mail", at(date, 7, 0), at(date, 7, 2)))
            addAll(appUse("com.example.maps", at(date, 8, 15), at(date, 8, 30)))
        }

        val summary = DayCalculator.compute(
            date = date,
            events = events,
            hourStarts = hourStarts,
            nowMs = dayEnd,
            eventsFromMs = prevDayStart,
            packageCounts = { true },
            clockMinute = clockMin(date, utc)
        )

        assertEquals(-60, summary.phoneDownStartMin)
        assertEquals(7 * 60, summary.firstUseMin)
        assertEquals(0, summary.nightPickups)
    }

    @Test
    fun dstSpringForwardRecordsExactWallClockStretchEnd() {
        val ny = ZoneId.of("America/New_York")
        val dstDay = LocalDate.of(2026, 3, 8)
        val dstHours = WellbeingRepository.hourStarts(dstDay, ny)
        val startMs = dstDay.atTime(1, 30).atZone(ny).toInstant().toEpochMilli()
        val endMs = startMs + 60 * 60_000L // 60 real minutes -> 3:30 AM EDT after 2:00->3:00 spring forward.
        val events = appUse("com.example.reader", startMs, endMs)

        val summary = DayCalculator.compute(
            date = dstDay,
            events = events,
            hourStarts = dstHours,
            nowMs = dstHours[24],
            eventsFromMs = dstHours[0],
            packageCounts = { true },
            clockMinute = clockMin(dstDay, ny)
        )

        assertEquals(90, summary.longestOnStartMin)
        assertEquals(60, summary.longestOnLenMin)
        assertNotNull(summary.longestOnEndMin)
        assertEquals(210, summary.longestOnEndMin)
    }
}
