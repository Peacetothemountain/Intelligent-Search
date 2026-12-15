package com.pixel.intelligentsearch.core.theme

import android.content.SharedPreferences
import android.content.res.Configuration
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.get
import com.pixel.intelligentsearch.core.occasion.OccasionCalendar
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.Month
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/** The app's theme choice, stored as the label shown in Appearance -> App Theme. */
enum class ThemeMode(val storedValue: String) {
    SYSTEM("System"),
    DARK("Material Dark"),
    LIGHT("Material Light"),
    FESTIVE("Festive"),
    TIS_THE_SEASON("Tis the Season");

    /** Whether this theme follows the device's system dark/light mode (widgets emit native day/night RemoteViews). */
    val followsSystemDark: Boolean
        get() = this == SYSTEM || this == FESTIVE || this == TIS_THE_SEASON

    /** Whether to hang Christmas lights and trees throughout Intelligent Search. */
    val isFestive: Boolean
        get() = this == FESTIVE || this == TIS_THE_SEASON

    /** Whether to go all-out Christmas: full Christmas color palette, snowfall, search bar & widget makeover. */
    val isFullChristmas: Boolean
        get() = this == TIS_THE_SEASON

    /** Whether to draw dark, given whether the system itself is in dark mode. */
    fun isDark(systemIsDark: Boolean): Boolean = when (this) {
        DARK -> true
        LIGHT -> false
        SYSTEM, FESTIVE, TIS_THE_SEASON -> systemIsDark
    }

    companion object {
        /** Eastern Time zone used for seasonal holiday theme availability (day after Thanksgiving until Jan 2 EST). */
        val HOLIDAY_THEME_ZONE: ZoneId = ZoneId.of("America/New_York")

        /**
         * Clock for seasonal holiday theme checks. Honors [OccasionCalendar.PINNED_DATE_PROPERTY] in unit tests
         * so screenshots and Robolectric tests stay deterministic regardless of the calendar date.
         */
        @Volatile
        internal var holidayNow: () -> Instant = {
            if (com.pixel.intelligentsearch.BuildConfig.DEBUG) {
                System.getProperty(OccasionCalendar.PINNED_DATE_PROPERTY)?.let {
                    LocalDate.parse(it).atTime(12, 0).atZone(HOLIDAY_THEME_ZONE).toInstant()
                } ?: Instant.now()
            } else {
                Instant.now()
            }
        }

        /** The first day holiday themes unlock in [year]: the day after US Thanksgiving (4th Thursday of November). */
        fun holidaySeasonStart(year: Int): LocalDate =
            LocalDate.of(year, Month.NOVEMBER, 1)
                .with(TemporalAdjusters.dayOfWeekInMonth(4, DayOfWeek.THURSDAY))
                .plusDays(1)

        /**
         * The Thanksgiving year of the active holiday season at [now] in Eastern Time ([HOLIDAY_THEME_ZONE]), or null
         * outside the season. The season runs from 00:00 EST on the day after US Thanksgiving through all of January 1st
         * (ending at 00:00 EST on January 2nd), so January 1st belongs to the preceding year's season (e.g. Jan 1, 2027
         * returns 2026).
         */
        fun holidaySeasonYear(now: Instant = holidayNow()): Int? {
            val estDate = now.atZone(HOLIDAY_THEME_ZONE).toLocalDate()
            return when {
                estDate.month == Month.DECEMBER -> estDate.year
                estDate.month == Month.NOVEMBER && !estDate.isBefore(holidaySeasonStart(estDate.year)) -> estDate.year
                estDate.month == Month.JANUARY && estDate.dayOfMonth == 1 -> estDate.year - 1
                else -> null
            }
        }

        /**
         * Whether the seasonal holiday window is active at [now] in Eastern Time ([HOLIDAY_THEME_ZONE]):
         * starts at 00:00 EST on the day after US Thanksgiving and ends at 00:00 EST on January 2nd of the next year.
         */
        fun isHolidaySeason(now: Instant = holidayNow()): Boolean = holidaySeasonYear(now) != null

        /** When the active holiday season ends (Jan 2 00:00 EST of the following year), or null outside the season. */
        fun nextHolidaySeasonEnd(now: Instant = holidayNow()): Instant? {
            val seasonYear = holidaySeasonYear(now) ?: return null
            return LocalDate.of(seasonYear + 1, Month.JANUARY, 2).atStartOfDay(HOLIDAY_THEME_ZONE).toInstant()
        }

        /** Whether holiday themes ([FESTIVE], [TIS_THE_SEASON]) can be selected and rendered right now. */
        fun holidayThemesAvailable(debugIncludeHolidayThemes: Boolean, now: Instant = holidayNow()): Boolean =
            debugIncludeHolidayThemes || isHolidaySeason(now)

        /** Options shown in Appearance -> App Theme right now. */
        fun selectableEntries(debugIncludeHolidayThemes: Boolean, now: Instant = holidayNow()): List<ThemeMode> =
            if (holidayThemesAvailable(debugIncludeHolidayThemes, now)) entries
            else entries.filterNot { it.isFestive }

        /** Parses a stored value, including spellings older versions saved ("Dark mode", "Dark", "system", ...). */
        fun from(value: String?): ThemeMode = when (value?.trim()?.lowercase()) {
            "material dark", "dark mode", "dark" -> DARK
            "material light", "light mode", "light" -> LIGHT
            "festive" -> FESTIVE
            "tis the season", "tis_the_season", "'tis the season" -> TIS_THE_SEASON
            else -> SYSTEM
        }

        /**
         * Resolves the active [ThemeMode] from stored [value], falling back to [SYSTEM] when a holiday theme is
         * stored outside the seasonal window (after Jan 2 00:00 EST) and the Developer Settings override is off.
         */
        fun resolve(value: String?, debugIncludeHolidayThemes: Boolean, now: Instant = holidayNow()): ThemeMode {
            val parsed = from(value)
            return if (parsed.isFestive && !holidayThemesAvailable(debugIncludeHolidayThemes, now)) SYSTEM else parsed
        }

        /** Convenience overload reading [SettingsManager.THEME] and [SettingsManager.DEBUG_INCLUDE_HOLIDAY_THEMES]. */
        fun resolve(prefs: SharedPreferences, now: Instant = holidayNow()): ThemeMode =
            resolve(prefs[SettingsManager.THEME], prefs[SettingsManager.DEBUG_INCLUDE_HOLIDAY_THEMES], now)

        /** Whether [configuration] is in system dark mode, for code without Compose's isSystemInDarkTheme(). */
        fun systemIsDark(configuration: Configuration): Boolean =
            (configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    }
}
