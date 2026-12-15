package com.pixel.intelligentsearch.core.theme

import com.pixel.intelligentsearch.core.backup.BackupPreferenceSchema
import com.pixel.intelligentsearch.core.data.SettingsManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class ThemeModeHolidaySeasonTest {

    private val est = ThemeMode.HOLIDAY_THEME_ZONE
    private val pst = ZoneId.of("America/Los_Angeles")

    private fun estInstant(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int): Instant =
        ZonedDateTime.of(year, month, day, hour, minute, second, 0, est).toInstant()

    @Test
    fun holidaySeasonStartIsAlwaysDayAfterUsThanksgiving() {
        assertEquals(LocalDate.of(2026, 11, 27), ThemeMode.holidaySeasonStart(2026))
        assertEquals(LocalDate.of(2027, 11, 26), ThemeMode.holidaySeasonStart(2027))
        assertEquals(LocalDate.of(2028, 11, 24), ThemeMode.holidaySeasonStart(2028))
        assertEquals(LocalDate.of(2029, 11, 23), ThemeMode.holidaySeasonStart(2029))
        assertEquals(LocalDate.of(2030, 11, 29), ThemeMode.holidaySeasonStart(2030))
    }

    @Test
    fun unlocksAtMidnightEstTheDayAfterThanksgivingAndEndsAtJan2Est() {
        // One second before day after Thanksgiving (EST) -> still locked
        assertFalse(ThemeMode.isHolidaySeason(estInstant(2026, 11, 26, 23, 59, 59)))
        assertNull(ThemeMode.holidaySeasonYear(estInstant(2026, 11, 26, 23, 59, 59)))
        // Exact midnight EST day after Thanksgiving -> unlocked
        assertTrue(ThemeMode.isHolidaySeason(estInstant(2026, 11, 27, 0, 0, 0)))
        assertEquals(2026, ThemeMode.holidaySeasonYear(estInstant(2026, 11, 27, 0, 0, 0)))
        // Mid-December -> unlocked
        assertTrue(ThemeMode.isHolidaySeason(estInstant(2026, 12, 8, 23, 10, 0)))
        assertEquals(2026, ThemeMode.holidaySeasonYear(estInstant(2026, 12, 8, 23, 10, 0)))
        // Final second of December (EST) -> still unlocked
        assertTrue(ThemeMode.isHolidaySeason(estInstant(2026, 12, 31, 23, 59, 59)))
        assertEquals(2026, ThemeMode.holidaySeasonYear(estInstant(2026, 12, 31, 23, 59, 59)))
        // All of New Year's Day (January 1st EST) -> still unlocked and belongs to the 2026 season
        assertTrue(ThemeMode.isHolidaySeason(estInstant(2027, 1, 1, 0, 0, 0)))
        assertEquals(2026, ThemeMode.holidaySeasonYear(estInstant(2027, 1, 1, 0, 0, 0)))
        assertTrue(ThemeMode.isHolidaySeason(estInstant(2027, 1, 1, 23, 59, 59)))
        assertEquals(2026, ThemeMode.holidaySeasonYear(estInstant(2027, 1, 1, 23, 59, 59)))
        // Exact midnight January 2nd of the following year (EST) -> locked again
        assertFalse(ThemeMode.isHolidaySeason(estInstant(2027, 1, 2, 0, 0, 0)))
        assertNull(ThemeMode.holidaySeasonYear(estInstant(2027, 1, 2, 0, 0, 0)))
        // Summer -> locked
        assertFalse(ThemeMode.isHolidaySeason(estInstant(2027, 7, 4, 12, 0, 0)))
        assertNull(ThemeMode.holidaySeasonYear(estInstant(2027, 7, 4, 12, 0, 0)))
    }

    @Test
    fun enforcesEstCutoffAcrossOtherTimeZones() {
        // 8:59:59 PM PST on Nov 26 = 11:59:59 PM EST on Nov 26 -> locked
        val beforeStartPst = ZonedDateTime.of(2026, 11, 26, 20, 59, 59, 0, pst).toInstant()
        assertFalse(ThemeMode.isHolidaySeason(beforeStartPst))
        // 9:00:00 PM PST on Nov 26 = 12:00:00 AM EST on Nov 27 -> unlocked
        val atStartPst = ZonedDateTime.of(2026, 11, 26, 21, 0, 0, 0, pst).toInstant()
        assertTrue(ThemeMode.isHolidaySeason(atStartPst))

        // 8:59:59 PM PST on Jan 1 = 11:59:59 PM EST on Jan 1 -> unlocked
        val beforeEndPst = ZonedDateTime.of(2027, 1, 1, 20, 59, 59, 0, pst).toInstant()
        assertTrue(ThemeMode.isHolidaySeason(beforeEndPst))
        // 9:00:00 PM PST on Jan 1 = 12:00:00 AM EST on Jan 2 -> locked
        val atEndPst = ZonedDateTime.of(2027, 1, 1, 21, 0, 0, 0, pst).toInstant()
        assertFalse(ThemeMode.isHolidaySeason(atEndPst))
    }

    @Test
    fun nextHolidaySeasonEndReturnsJan2EstOnlyDuringSeason() {
        assertNull(ThemeMode.nextHolidaySeasonEnd(estInstant(2026, 11, 26, 23, 59, 59)))
        assertEquals(
            estInstant(2027, 1, 2, 0, 0, 0),
            ThemeMode.nextHolidaySeasonEnd(estInstant(2026, 12, 8, 23, 10, 0))
        )
        assertEquals(
            estInstant(2027, 1, 2, 0, 0, 0),
            ThemeMode.nextHolidaySeasonEnd(estInstant(2027, 1, 1, 12, 0, 0))
        )
        assertNull(ThemeMode.nextHolidaySeasonEnd(estInstant(2027, 1, 2, 0, 0, 0)))
    }

    @Test
    fun selectableEntriesAndResolveRespectSeasonAndDebugOverride() {
        val offSeason = estInstant(2027, 1, 2, 0, 0, 0)
        val inSeason = estInstant(2027, 1, 1, 23, 59, 59)

        // Off-season with debug toggle off: holiday options hidden and stored holiday themes fall back to System
        assertEquals(
            listOf(ThemeMode.SYSTEM, ThemeMode.DARK, ThemeMode.LIGHT),
            ThemeMode.selectableEntries(debugIncludeHolidayThemes = false, now = offSeason)
        )
        assertEquals(ThemeMode.SYSTEM, ThemeMode.resolve(ThemeMode.FESTIVE.storedValue, false, offSeason))
        assertEquals(ThemeMode.SYSTEM, ThemeMode.resolve(ThemeMode.TIS_THE_SEASON.storedValue, false, offSeason))
        assertEquals(ThemeMode.DARK, ThemeMode.resolve(ThemeMode.DARK.storedValue, false, offSeason))

        // Off-season with debug toggle on: holiday options included and active
        assertEquals(
            ThemeMode.entries,
            ThemeMode.selectableEntries(debugIncludeHolidayThemes = true, now = offSeason)
        )
        assertEquals(ThemeMode.FESTIVE, ThemeMode.resolve(ThemeMode.FESTIVE.storedValue, true, offSeason))
        assertEquals(ThemeMode.TIS_THE_SEASON, ThemeMode.resolve(ThemeMode.TIS_THE_SEASON.storedValue, true, offSeason))

        // In-season with debug toggle off: holiday options included and active
        assertEquals(
            ThemeMode.entries,
            ThemeMode.selectableEntries(debugIncludeHolidayThemes = false, now = inSeason)
        )
        assertEquals(ThemeMode.FESTIVE, ThemeMode.resolve(ThemeMode.FESTIVE.storedValue, false, inSeason))
        assertEquals(ThemeMode.TIS_THE_SEASON, ThemeMode.resolve(ThemeMode.TIS_THE_SEASON.storedValue, false, inSeason))
    }

    @Test
    fun debugHolidayOverrideKeyIsExcludedFromBackups() {
        assertTrue(BackupPreferenceSchema.isDebugKey(SettingsManager.DEBUG_INCLUDE_HOLIDAY_THEMES.name))
    }
}
