package com.pixel.intelligentsearch.feature.tabs.wellbeing

import com.pixel.intelligentsearch.core.wellbeing.AppDay
import com.pixel.intelligentsearch.core.wellbeing.DaySummary
import com.pixel.intelligentsearch.feature.tabs.wellbeing.model.Dir
import com.pixel.intelligentsearch.feature.tabs.wellbeing.model.History
import com.pixel.intelligentsearch.feature.tabs.wellbeing.model.Period
import com.pixel.intelligentsearch.feature.tabs.wellbeing.model.Range
import com.pixel.intelligentsearch.feature.tabs.wellbeing.model.WellbeingModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId

class WellbeingModelAccuracyTest {

    private val chatGpt = "com.openai.chatgpt"
    private val chrome = "com.android.chrome"

    private fun appDay(totalSec: Int): AppDay = AppDay(
        totalSec = totalSec,
        hours = IntArray(24) { if (it == 10) totalSec else 0 },
        opens = if (totalSec > 0) 2 else 0,
        longestSec = totalSec,
        over15 = if (totalSec >= 900) 1 else 0,
        notifications = 0,
        followed = 0
    )

    private fun daySummary(
        date: LocalDate,
        apps: Map<String, Int>,
        complete: Boolean,
        longestOnStartMin: Int? = null,
        longestOnLenMin: Int? = null,
        awayStartMin: Int? = null,
        awayLenMin: Int? = null
    ): DaySummary {
        val total = apps.values.sum()
        return DaySummary(
            date = date,
            totalSec = total,
            hours = IntArray(24) { if (it == 10) total else 0 },
            unlocks = IntArray(24),
            notifications = IntArray(24),
            apps = apps.mapValues { appDay(it.value) },
            unlocksAfterNotification = 0,
            firstAfterOwnUnlock = emptyMap(),
            firstUseMin = if (total > 0) 600 else null,
            firstApp = apps.keys.firstOrNull(),
            lastUseMin = if (total > 0) 660 else null,
            phoneDownStartMin = null,
            awayStartMin = awayStartMin,
            awayLenMin = awayLenMin,
            notificationsWhileDown = 0,
            complete = complete,
            longestOnStartMin = longestOnStartMin,
            longestOnLenMin = longestOnLenMin
        )
    }

    @Test
    fun todayOnlyAppsAppearInWeekMostUsedConsistentlyWithAiApps() {
        val today = LocalDate.of(2026, 10, 21) // Wednesday
        val days = buildMap<LocalDate, DaySummary> {
            // Prior week for usual-day baseline (only Chrome, never ChatGPT).
            for (d in 1L..7L) {
                val prev = today.minusDays(d + 2)
                put(prev, daySummary(prev, mapOf(chrome to 1800), complete = true))
            }
            // This week: Monday & Tuesday complete (Chrome only), Wednesday (today, incomplete) uses ChatGPT for 45 min.
            val mon = LocalDate.of(2026, 10, 19)
            val tue = LocalDate.of(2026, 10, 20)
            put(mon, daySummary(mon, mapOf(chrome to 1800), complete = true))
            put(tue, daySummary(tue, mapOf(chrome to 1800), complete = true))
            put(today, daySummary(today, mapOf(chatGpt to 2700), complete = false))
        }
        val model = WellbeingModel(
            History(
                days = days,
                today = today,
                nowMin = 15 * 60.0,
                labels = mapOf(chrome to "Chrome", chatGpt to "ChatGPT"),
                weekStart = DayOfWeek.MONDAY
            )
        )
        val week = Period(Range.Week, today)

        val ai = model.ai(week)
        assertNotNull(ai)
        assertTrue(ai!!.rows.any { it.key == chatGpt })

        val mostUsed = model.apps(week, sel = null)
        val chatRow = mostUsed.rows.firstOrNull { it.key == chatGpt }
        assertNotNull("Today-only app must not vanish from Week Most Used", chatRow)
        assertEquals(2700, chatRow!!.totalSec)
        assertEquals(900, chatRow.sec) // 2700s / 3 days = 15 min/day
        assertTrue(chatRow.perDay)
        assertEquals(Dir.New, chatRow.delta?.dir)
    }

    @Test
    fun todayOnlyShortAppAppearsInMonthMostUsedEvenBelowOneMinutePerDayAverage() {
        val today = LocalDate.of(2026, 10, 21)
        val days = buildMap<LocalDate, DaySummary> {
            for (dayOfMonth in 1..20) {
                val d = LocalDate.of(2026, 10, dayOfMonth)
                put(d, daySummary(d, mapOf(chrome to 1800), complete = true))
            }
            // Today (day 21): 10 minutes of ChatGPT (600s / 21 days = 29s/day < 60s).
            put(today, daySummary(today, mapOf(chatGpt to 600), complete = false))
        }
        val model = WellbeingModel(
            History(
                days = days,
                today = today,
                nowMin = 12 * 60.0,
                labels = mapOf(chrome to "Chrome", chatGpt to "ChatGPT"),
                weekStart = DayOfWeek.MONDAY
            )
        )
        val month = Period(Range.Month, today)

        val ai = model.ai(month)
        assertNotNull(ai)
        assertTrue(ai!!.rows.any { it.key == chatGpt })

        val mostUsed = model.apps(month, sel = null)
        val chatRow = mostUsed.rows.firstOrNull { it.key == chatGpt }
        assertNotNull("Today-only app must appear in Month Most Used when total >= 60s", chatRow)
        assertEquals(600, chatRow!!.sec)
        assertEquals(600, chatRow.totalSec)
        assertFalse(chatRow.perDay)
        // Chrome (30 min/day over 20 full days) remains ranked above today-only 10 min ChatGPT.
        assertEquals(chrome, mostUsed.rows.first().key)
        assertEquals(chatGpt, mostUsed.rows.last().key)
    }

    @Test
    fun dstSpringForwardClockRangeUsesZonedWallClockWithoutOneHourDrift() {
        val ny = ZoneId.of("America/New_York")
        val springForward = LocalDate.of(2026, 3, 8) // 2:00 AM jumps to 3:00 AM
        val summary = daySummary(
            date = springForward,
            apps = mapOf(chrome to 3600),
            complete = true,
            longestOnStartMin = 90, // 1:30 AM EST
            longestOnLenMin = 60,   // 60 real min -> ends 3:30 AM EDT
            awayStartMin = 60,      // 1:00 AM EST
            awayLenMin = 120        // 120 real min -> ends 4:00 AM EDT
        )
        val model = WellbeingModel(
            History(
                days = mapOf(springForward to summary),
                today = springForward.plusDays(1),
                nowMin = 600.0,
                labels = mapOf(chrome to "Chrome"),
                is24 = false,
                zone = ny
            )
        )

        val moments = model.moments(Period(Range.Day, springForward))
        val onScreen = moments.first { it.label == "Longest Stretch on Screen" }
        val away = moments.first { it.label == "Longest Stretch Away" }
        assertEquals("1:30 to 3:30 AM", onScreen.note)
        assertEquals("1:00 to 4:00 AM", away.note)
    }

    @Test
    fun dstFallBackClockRangeUsesZonedWallClockWithoutOneHourDrift() {
        val ny = ZoneId.of("America/New_York")
        val fallBack = LocalDate.of(2026, 11, 1) // 2:00 AM repeats as 1:00 AM
        val summary = daySummary(
            date = fallBack,
            apps = mapOf(chrome to 3600),
            complete = true,
            awayStartMin = 30, // 12:30 AM EDT
            awayLenMin = 210   // 3h 30m real min -> ends 3:00 AM EST (not 4:00 AM)
        )
        val model = WellbeingModel(
            History(
                days = mapOf(fallBack to summary),
                today = fallBack.plusDays(1),
                nowMin = 600.0,
                labels = mapOf(chrome to "Chrome"),
                is24 = false,
                zone = ny
            )
        )

        val away = model.moments(Period(Range.Day, fallBack)).first { it.label == "Longest Stretch Away" }
        assertEquals("12:30 to 3:00 AM", away.note)
    }

    @Test
    fun validSelAndAppsSafelyHandleOutOfBoundsIndices() {
        val feb = LocalDate.of(2026, 2, 15) // 28-day February
        val model = WellbeingModel(
            History(
                days = mapOf(feb to daySummary(feb, mapOf(chrome to 1200), complete = false)),
                today = feb,
                nowMin = 660.0,
                labels = mapOf(chrome to "Chrome")
            )
        )

        assertNull(model.validSel(Period(Range.Day, feb), 24))
        assertNull(model.validSel(Period(Range.Day, feb), -1))
        assertNull(model.validSel(Period(Range.Week, feb), 7))
        assertNull(model.validSel(Period(Range.Month, feb), 28))
        assertEquals(27, model.validSel(Period(Range.Month, feb), 27))

        // Out-of-bounds sel falls back safely without throwing IndexOutOfBoundsException.
        val weekApps = model.apps(Period(Range.Week, feb), sel = 30)
        assertFalse(weekApps.scoped)
        assertEquals(listOf(chrome), weekApps.rows.map { it.key })

        val dayApps = model.apps(Period(Range.Day, feb), sel = 30)
        assertFalse(dayApps.scoped)
        assertEquals(listOf(chrome), dayApps.rows.map { it.key })
    }
}
