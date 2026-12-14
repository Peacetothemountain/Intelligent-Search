package com.pixel.intelligentsearch.core.occasion

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.Year
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.cos
import kotlin.math.pow

/**
 * Which [Occasion], if any, a day is. Most days are the same everywhere. A few are kept only where they're
 * celebrated, going by the phone's region (its language setting's country): Groundhog Day, Mother's and Father's Day,
 * Canada Day, the Fourth of July and Thanksgiving. Where the Orthodox Church's dates are kept, Easter is its Easter and
 * Christmas may be on January 7 ([easter], [christmas]). The first day of each season is the local date of the equinox or
 * solstice, named for the hemisphere the phone's time zone is in.
 *
 * Local festivals, such as Diwali in India or Midsummer in Sweden and Finland, are shown only in their regions too (see
 * [buildYearRegionIndex]).
 */
object OccasionCalendar {

    /**
     * Unit tests set this system property (see app/build.gradle.kts) to a day without a doodle, so no screenshot
     * changes on a holiday. Nothing sets it on a phone.
     */
    const val PINNED_DATE_PROPERTY = "intelligentsearch.doodleDate"

    /** The time doodles go by: the phone's clock and time zone. Tests replace it. */
    @Volatile
    internal var now: () -> ZonedDateTime = {
        if (com.pixel.intelligentsearch.BuildConfig.DEBUG) {
            System.getProperty(PINNED_DATE_PROPERTY)?.let { LocalDate.parse(it).atTime(12, 0).atZone(ZoneId.systemDefault()) }
                ?: ZonedDateTime.now()
        } else {
            ZonedDateTime.now()
        }
    }

    /** The phone's region, an ISO country code such as "US" (empty when unknown). Tests replace it. */
    @Volatile
    internal var region: () -> String = { Locale.getDefault().country.uppercase(Locale.ROOT) }

    /** Today's primary occasion where the phone is, or null on an ordinary day. */
    fun today(): Occasion? = now().let { on(it.toLocalDate(), it.zone, region()) }

    /** The primary occasion [date] is in [zone] and [region]; when two fall on one day, the rarer one wins. */
    fun on(date: LocalDate, zone: ZoneId, region: String = ""): Occasion? = allOn(date, zone, region).firstOrNull()

    /**
     * Every occasion that falls on [date] in [zone] and [region], ordered from rarest/most specific to broadest.
     * When multiple occasions share a day, the widget rotates randomly among them through the day instead of hiding
     * the rest. Equinox/solstice-sharing fun days ([Occasion.HAPPINESS_DAY], [Occasion.MUSIC_DAY]) still yield to
     * their season when both fall on the same date.
     */
    fun allOn(date: LocalDate, zone: ZoneId, region: String = ""): List<Occasion> {
        val year = date.year
        val index = yearRegionIndex(year, normalizeRegion(region))
        val seasons = yearZoneSeasons(year, zone)
        return allOnDoy(index, seasons, date.dayOfYear)
    }

    /** The next time the day's occasions change after [from]: the start of the first later day whose set differs. */
    fun nextChange(from: ZonedDateTime, region: String = ""): ZonedDateTime =
        nextChangeFrom(from, region, allOn(from.toLocalDate(), from.zone, region))

    /** Like [nextChange], reusing [todayOccasions] already computed for [from]'s date. */
    internal fun nextChangeFrom(from: ZonedDateTime, region: String, todayOccasions: List<Occasion>): ZonedDateTime {
        val startDate = from.toLocalDate()
        val zone = from.zone
        val effRegion = normalizeRegion(region)
        var year = startDate.year
        var doy = startDate.dayOfYear + 1
        if (todayOccasions.isEmpty()) {
            // Jump straight to the next active occasion or season day instead of walking empty days one by one.
            while (true) {
                val index = yearRegionIndex(year, effRegion)
                if (doy <= index.yearLength) {
                    val seasons = yearZoneSeasons(year, zone)
                    val active = index.activeDays
                    val ai = active.binarySearch(doy).let { if (it < 0) -(it + 1) else it }
                    var candidate = if (ai < active.size) active[ai] else Int.MAX_VALUE
                    for (si in 0 until 4) {
                        val sDoy = seasons.doyAt(si)
                        if (sDoy >= doy && sDoy < candidate) candidate = sDoy
                    }
                    if (candidate <= index.yearLength) {
                        return LocalDate.ofYearDay(year, candidate).atStartOfDay(zone)
                    }
                }
                year++
                doy = 1
            }
        }
        // Starting on an occasion day: step until a day with a different occasion set (almost always 1 or 2 days).
        while (true) {
            val index = yearRegionIndex(year, effRegion)
            val seasons = yearZoneSeasons(year, zone)
            while (doy <= index.yearLength) {
                if (allOnDoy(index, seasons, doy) != todayOccasions) {
                    return LocalDate.ofYearDay(year, doy).atStartOfDay(zone)
                }
                doy++
            }
            year++
            doy = 1
        }
    }

    /** The first day from [from] (inclusive) to [until] (exclusive) that each doodle shows in [region]. */
    internal fun firstDays(from: LocalDate, until: LocalDate, zone: ZoneId, region: String): Map<Occasion, LocalDate> {
        val totalOccasions = Occasion.entries.size
        val first = HashMap<Occasion, LocalDate>(totalOccasions)
        if (!from.isBefore(until)) return first
        val effRegion = normalizeRegion(region)
        val endYear = until.year
        val endDoyExclusive = until.dayOfYear
        for (year in from.year..endYear) {
            if (first.size >= totalOccasions) break
            val index = yearRegionIndex(year, effRegion)
            val seasons = yearZoneSeasons(year, zone)
            val minDoy = if (year == from.year) from.dayOfYear else 1
            val maxDoy = if (year == endYear) endDoyExclusive - 1 else index.yearLength
            if (minDoy > maxDoy) continue
            val active = index.activeDays
            var ai = active.binarySearch(minDoy).let { if (it < 0) -(it + 1) else it }
            var si = 0
            while (si < 4 && seasons.doyAt(si) < minDoy) si++
            while (first.size < totalOccasions) {
                val aDoy = if (ai < active.size && active[ai] <= maxDoy) active[ai] else Int.MAX_VALUE
                val sDoy = if (si < 4 && seasons.doyAt(si) <= maxDoy) seasons.doyAt(si) else Int.MAX_VALUE
                val doy = minOf(aDoy, sDoy)
                if (doy == Int.MAX_VALUE) break
                if (aDoy == doy) ai++
                if (sDoy == doy) si++
                val occasions = allOnDoy(index, seasons, doy)
                var date: LocalDate? = null
                for (i in occasions.indices) {
                    val occ = occasions[i]
                    if (!first.containsKey(occ)) {
                        val d = date ?: LocalDate.ofYearDay(year, doy).also { date = it }
                        first[occ] = d
                    }
                }
            }
        }
        return first
    }

    private data class RegionYearKey(val year: Int, val region: String)
    private data class ZoneYearKey(val year: Int, val zone: ZoneId)

    private class YearRegionIndex(
        val yearLength: Int,
        val fullByDoy: Array<List<Occasion>>,
        val mar20Doy: Int,
        val mar20Base: List<Occasion>,
        val jun21Doy: Int,
        val jun21Base: List<Occasion>,
        val activeDays: IntArray
    )

    private class YearZoneSeasons(
        val marDoy: Int,
        val junDoy: Int,
        val sepDoy: Int,
        val decDoy: Int,
        val southern: Boolean
    ) {
        fun seasonOn(doy: Int): Occasion? = when (doy) {
            marDoy -> if (southern) Occasion.FIRST_DAY_OF_AUTUMN else Occasion.FIRST_DAY_OF_SPRING
            junDoy -> if (southern) Occasion.FIRST_DAY_OF_WINTER else Occasion.FIRST_DAY_OF_SUMMER
            sepDoy -> if (southern) Occasion.FIRST_DAY_OF_SPRING else Occasion.FIRST_DAY_OF_AUTUMN
            decDoy -> if (southern) Occasion.FIRST_DAY_OF_SUMMER else Occasion.FIRST_DAY_OF_WINTER
            else -> null
        }

        fun doyAt(index: Int): Int = when (index) {
            0 -> marDoy
            1 -> junDoy
            2 -> sepDoy
            else -> decDoy
        }
    }

    private val SINGLETON_LISTS: Array<List<Occasion>> = Array(Occasion.entries.size) { listOf(Occasion.entries[it]) }
    private val MONTH_START_DOY = intArrayOf(0, 0, 31, 59, 90, 120, 151, 181, 212, 243, 273, 304, 334)
    private val MONTH_LENGTH = intArrayOf(0, 31, 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31)

    private val yearRegionIndexCache = ConcurrentHashMap<RegionYearKey, YearRegionIndex>()
    private val yearZoneSeasonsCache = ConcurrentHashMap<ZoneYearKey, YearZoneSeasons>()
    private val westernEasterByYear = ConcurrentHashMap<Int, LocalDate>()
    private val orthodoxEasterByYear = ConcurrentHashMap<Int, LocalDate>()

    private val KNOWN_REGIONS: Set<String> by lazy {
        REGIONS + JANUARY_CHRISTMAS_REGIONS + ORTHODOX_EASTER_REGIONS
    }

    private fun normalizeRegion(region: String): String =
        if (region.isEmpty() || region !in KNOWN_REGIONS) "" else region

    private fun dayOfYear(isLeap: Boolean, month: Int, day: Int): Int =
        MONTH_START_DOY[month] + (if (isLeap && month > 2) 1 else 0) + day

    private fun nthDoy(isLeap: Boolean, jan1Dow0: Int, month: Int, targetDow0: Int, n: Int): Int {
        val firstDoy = dayOfYear(isLeap, month, 1)
        val firstDow0 = (jan1Dow0 + firstDoy - 1) % 7
        val delta = (targetDow0 - firstDow0 + 7) % 7
        return firstDoy + delta + (n - 1) * 7
    }

    private fun lastInMonthDoy(isLeap: Boolean, jan1Dow0: Int, month: Int, targetDow0: Int): Int {
        val length = if (isLeap && month == 2) 29 else MONTH_LENGTH[month]
        val lastDoy = dayOfYear(isLeap, month, length)
        val lastDow0 = (jan1Dow0 + lastDoy - 1) % 7
        val back = (lastDow0 - targetDow0 + 7) % 7
        return lastDoy - back
    }

    private fun kingsDayDoy(isLeap: Boolean, jan1Dow0: Int): Int {
        val apr27 = dayOfYear(isLeap, 4, 27)
        val dow0 = (jan1Dow0 + apr27 - 1) % 7
        return if (dow0 == 6) apr27 - 1 else apr27
    }

    private fun midsummerDoy(isLeap: Boolean, jan1Dow0: Int, region: String): Int = when (region) {
        "SE" -> {
            val jun19 = dayOfYear(isLeap, 6, 19)
            val dow0 = (jan1Dow0 + jun19 - 1) % 7
            jun19 + (4 - dow0 + 7) % 7
        }
        "FI" -> {
            val jun20 = dayOfYear(isLeap, 6, 20)
            val dow0 = (jan1Dow0 + jun20 - 1) % 7
            jun20 + (5 - dow0 + 7) % 7
        }
        else -> -1
    }

    private fun allOnDoy(index: YearRegionIndex, seasons: YearZoneSeasons, doy: Int): List<Occasion> {
        val seasonOccasion = seasons.seasonOn(doy) ?: return index.fullByDoy[doy]
        val base = when (doy) {
            index.mar20Doy -> index.mar20Base
            index.jun21Doy -> index.jun21Base
            else -> {
                val full = index.fullByDoy[doy]
                if (full.isNotEmpty() && (full.last() == Occasion.PROGRAMMERS_DAY || full.last() == Occasion.SMILE_DAY)) {
                    full.dropLast(1)
                } else {
                    full
                }
            }
        }
        if (base.isEmpty()) return SINGLETON_LISTS[seasonOccasion.ordinal]
        return ArrayList<Occasion>(base.size + 1).apply {
            addAll(base)
            add(seasonOccasion)
        }
    }

    private fun yearZoneSeasons(year: Int, zone: ZoneId): YearZoneSeasons {
        val key = ZoneYearKey(year, zone)
        yearZoneSeasonsCache[key]?.let { return it }
        if (yearZoneSeasonsCache.size > 128) yearZoneSeasonsCache.clear()
        return yearZoneSeasonsCache.computeIfAbsent(key) {
            val marDoy = seasonStart(year, 0).atZone(zone).toLocalDate().dayOfYear
            val junDoy = seasonStart(year, 1).atZone(zone).toLocalDate().dayOfYear
            val sepDoy = seasonStart(year, 2).atZone(zone).toLocalDate().dayOfYear
            val decDoy = seasonStart(year, 3).atZone(zone).toLocalDate().dayOfYear
            YearZoneSeasons(marDoy, junDoy, sepDoy, decDoy, isSouthern(zone))
        }
    }

    private fun yearRegionIndex(year: Int, region: String): YearRegionIndex {
        val key = RegionYearKey(year, region)
        yearRegionIndexCache[key]?.let { return it }
        if (yearRegionIndexCache.size > 512) yearRegionIndexCache.clear()
        return yearRegionIndexCache.computeIfAbsent(key) { buildYearRegionIndex(year, region) }
    }

    /**
     * Builds the compact day-of-year occasion table for ([year], [region]) directly from the calendar's rules in
     * exact category precedence order (`local`, `movable`, `regional`, `fixed`, `givingWay`, `worldDay`), with zero
     * day-by-day scanning.
     */
    private fun buildYearRegionIndex(year: Int, region: String): YearRegionIndex {
        val isLeap = Year.isLeap(year.toLong())
        val yearLen = if (isLeap) 366 else 365
        val jan1Dow0 = LocalDate.of(year, 1, 1).dayOfWeek.value - 1
        val fullByDoy = Array<List<Occasion>>(yearLen + 1) { emptyList() }

        fun append(doy: Int, occ: Occasion) {
            if (doy !in 1..yearLen) return
            val cur = fullByDoy[doy]
            when (cur.size) {
                0 -> fullByDoy[doy] = SINGLETON_LISTS[occ.ordinal]
                1 -> if (cur[0] != occ) fullByDoy[doy] = listOf(cur[0], occ)
                else -> if (occ !in cur) fullByDoy[doy] = cur + occ
            }
        }

        val westernEasterDoy = easter(year).dayOfYear
        val shroveTuesdayDoy = westernEasterDoy - 47

        // 1. local(date, region)
        when (region) {
            "US" -> {
                // US federal holidays (5 U.S.C. 6103) + US local days (all in disjoint date ranges)
                append(nthDoy(isLeap, jan1Dow0, 1, 0, 3), Occasion.MLK_DAY)
                append(nthDoy(isLeap, jan1Dow0, 2, 0, 3), Occasion.PRESIDENTS_DAY)
                append(lastInMonthDoy(isLeap, jan1Dow0, 4, 4), Occasion.ARBOR_DAY)
                append(lastInMonthDoy(isLeap, jan1Dow0, 5, 0), Occasion.MEMORIAL_DAY)
                append(nthDoy(isLeap, jan1Dow0, 6, 4, 1), Occasion.DONUT_DAY)
                append(dayOfYear(isLeap, 6, 19), Occasion.JUNETEENTH)
                append(nthDoy(isLeap, jan1Dow0, 7, 6, 3), Occasion.ICE_CREAM_DAY)
                append(nthDoy(isLeap, jan1Dow0, 9, 0, 1), Occasion.LABOR_DAY)
                if (year % 2 == 0) append(nthDoy(isLeap, jan1Dow0, 11, 0, 1) + 1, Occasion.ELECTION_DAY)
                append(dayOfYear(isLeap, 11, 11), Occasion.VETERANS_DAY)
            }
            "BR" -> append(shroveTuesdayDoy, Occasion.CARNIVAL)
            "TH" -> append(dayOfYear(isLeap, 4, 13), Occasion.SONGKRAN)
            "NL" -> append(kingsDayDoy(isLeap, jan1Dow0), Occasion.KINGS_DAY)
            "JP" -> {
                append(dayOfYear(isLeap, 5, 5), Occasion.CHILDRENS_DAY)
                append(dayOfYear(isLeap, 7, 7), Occasion.TANABATA)
            }
            "SE", "FI" -> append(midsummerDoy(isLeap, jan1Dow0, region), Occasion.MIDSUMMER)
            "FR" -> append(dayOfYear(isLeap, 7, 14), Occasion.BASTILLE_DAY)
            "KR" -> CHUSEOK[year]?.let { append(it.dayOfYear, Occasion.CHUSEOK) }
            "DE" -> append(dayOfYear(isLeap, 10, 3), Occasion.GERMAN_UNITY_DAY)
            "MX" -> append(dayOfYear(isLeap, 11, 2), Occasion.DAY_OF_THE_DEAD)
            "IN" -> DIWALI[year]?.let { append(it.dayOfYear, Occasion.DIWALI) }
            "GB" -> {
                append(shroveTuesdayDoy, Occasion.PANCAKE_DAY)
                append(dayOfYear(isLeap, 11, 5), Occasion.BONFIRE_NIGHT)
            }
            else -> {
                if (region in PANCAKE_DAY_REGIONS) append(shroveTuesdayDoy, Occasion.PANCAKE_DAY)
                if (region in MID_AUTUMN_REGIONS) MID_AUTUMN_FESTIVAL[year]?.let { append(it.dayOfYear, Occasion.MID_AUTUMN_FESTIVAL) }
            }
        }

        // 2. movable(date, region) — at most one per day, first match wins (e.g. Orthodox Easter on May 8 beats Mother's Day)
        val easterDoy = if (region in ORTHODOX_EASTER_REGIONS) orthodoxEaster(year).dayOfYear else westernEasterDoy
        append(easterDoy, Occasion.EASTER)
        LUNAR_NEW_YEAR[year]?.let { lny ->
            val lnyDoy = lny.dayOfYear
            if (lnyDoy != easterDoy) append(lnyDoy, Occasion.LUNAR_NEW_YEAR)
        }
        when (region) {
            "US" -> append(nthDoy(isLeap, jan1Dow0, 11, 3, 4), Occasion.THANKSGIVING)
            "CA" -> append(nthDoy(isLeap, jan1Dow0, 10, 0, 2), Occasion.THANKSGIVING)
        }
        val mothersDayDoy = when (region) {
            in MOTHERING_SUNDAY_REGIONS -> westernEasterDoy - 21
            in MAY_MOTHERS_DAY_REGIONS -> nthDoy(isLeap, jan1Dow0, 5, 6, 2)
            else -> -1
        }
        if (mothersDayDoy > 0 && mothersDayDoy != easterDoy) append(mothersDayDoy, Occasion.MOTHERS_DAY)
        val fathersDayDoy = when (region) {
            in SEPTEMBER_FATHERS_DAY_REGIONS -> nthDoy(isLeap, jan1Dow0, 9, 6, 1)
            in JUNE_FATHERS_DAY_REGIONS -> nthDoy(isLeap, jan1Dow0, 6, 6, 3)
            else -> -1
        }
        if (fathersDayDoy > 0) append(fathersDayDoy, Occasion.FATHERS_DAY)

        // 3. regional(date, region)
        val isJanChristmas = region in JANUARY_CHRISTMAS_REGIONS
        if (region == "US" || region == "CA") append(dayOfYear(isLeap, 2, 2), Occasion.GROUNDHOG_DAY)
        if (region == "US" || region == "MX") append(dayOfYear(isLeap, 5, 5), Occasion.CINCO_DE_MAYO)
        if (region == "US") {
            append(dayOfYear(isLeap, 6, 14), Occasion.FLAG_DAY)
            append(dayOfYear(isLeap, 7, 4), Occasion.INDEPENDENCE_DAY)
            append(dayOfYear(isLeap, 9, 17), Occasion.CONSTITUTION_DAY)
            append(dayOfYear(isLeap, 12, 26), Occasion.KWANZAA)
        } else if (region == "CA") {
            append(dayOfYear(isLeap, 7, 1), Occasion.CANADA_DAY)
        } else if (isJanChristmas) {
            append(dayOfYear(isLeap, 1, 6), Occasion.HOLIDAYS)
            append(dayOfYear(isLeap, 1, 7), Occasion.HOLIDAYS)
        }

        // 4. fixed(date, region)
        append(dayOfYear(isLeap, 1, 1), Occasion.NEW_YEARS_DAY)
        append(dayOfYear(isLeap, 1, 21), Occasion.HUGGING_DAY)
        append(dayOfYear(isLeap, 2, 9), Occasion.PIZZA_DAY)
        append(dayOfYear(isLeap, 2, 14), Occasion.VALENTINES_DAY)
        if (isLeap) append(dayOfYear(true, 2, 29), Occasion.LEAP_DAY)
        append(dayOfYear(isLeap, 3, 8), Occasion.WOMENS_DAY)
        append(dayOfYear(isLeap, 3, 14), Occasion.PI_DAY)
        append(dayOfYear(isLeap, 3, 17), Occasion.ST_PATRICKS_DAY)
        append(dayOfYear(isLeap, 4, 1), Occasion.APRIL_FOOLS_DAY)
        append(dayOfYear(isLeap, 4, 22), Occasion.EARTH_DAY)
        append(dayOfYear(isLeap, 4, 23), Occasion.BOOK_DAY)
        append(dayOfYear(isLeap, 4, 25), Occasion.PENGUIN_DAY)
        append(dayOfYear(isLeap, 4, 30), Occasion.JAZZ_DAY)
        append(dayOfYear(isLeap, 5, 16), Occasion.LIGHT_DAY)
        append(dayOfYear(isLeap, 5, 20), Occasion.BEE_DAY)
        append(dayOfYear(isLeap, 6, 3), Occasion.BICYCLE_DAY)
        append(dayOfYear(isLeap, 6, 8), Occasion.OCEANS_DAY)
        append(dayOfYear(isLeap, 7, 7), Occasion.CHOCOLATE_DAY)
        append(dayOfYear(isLeap, 7, 17), Occasion.EMOJI_DAY)
        append(dayOfYear(isLeap, 7, 20), Occasion.MOON_DAY)
        append(dayOfYear(isLeap, 7, 30), Occasion.FRIENDSHIP_DAY)
        append(dayOfYear(isLeap, 8, 8), Occasion.CAT_DAY)
        append(dayOfYear(isLeap, 8, 10), Occasion.LION_DAY)
        append(dayOfYear(isLeap, 8, 19), Occasion.PHOTOGRAPHY_DAY)
        append(dayOfYear(isLeap, 8, 26), Occasion.DOG_DAY)
        append(dayOfYear(isLeap, 9, 19), Occasion.PIRATE_DAY)
        append(dayOfYear(isLeap, 10, 1), Occasion.COFFEE_DAY)
        append(dayOfYear(isLeap, 10, 5), Occasion.TEACHERS_DAY)
        append(dayOfYear(isLeap, 10, 31), Occasion.HALLOWEEN)
        append(dayOfYear(isLeap, 11, 13), Occasion.KINDNESS_DAY)
        append(dayOfYear(isLeap, 11, 21), Occasion.HELLO_DAY)
        if (!isJanChristmas) {
            append(dayOfYear(isLeap, 12, 24), Occasion.HOLIDAYS)
            append(dayOfYear(isLeap, 12, 25), Occasion.HOLIDAYS)
        }
        append(dayOfYear(isLeap, 12, 31), Occasion.NEW_YEARS_EVE)

        // 5. givingWay(date, region)
        if (region == "US") append(shroveTuesdayDoy, Occasion.MARDI_GRAS)
        HANUKKAH[year]?.let { append(it.dayOfYear, Occasion.HANUKKAH) }

        // Snapshot Mar 20 and Jun 21 before worldDay so equinox/solstice overrides Happiness Day / Music Day cleanly.
        val mar20Doy = dayOfYear(isLeap, 3, 20)
        val mar20Base = fullByDoy[mar20Doy]
        val jun21Doy = dayOfYear(isLeap, 6, 21)
        val jun21Base = fullByDoy[jun21Doy]

        // 6. worldDay(date)
        append(256, Occasion.PROGRAMMERS_DAY)
        append(nthDoy(isLeap, jan1Dow0, 10, 4, 1), Occasion.SMILE_DAY)
        append(mar20Doy, Occasion.HAPPINESS_DAY)
        append(jun21Doy, Occasion.MUSIC_DAY)

        var activeCount = 0
        for (d in 1..yearLen) if (fullByDoy[d].isNotEmpty()) activeCount++
        val activeDays = IntArray(activeCount)
        var pos = 0
        for (d in 1..yearLen) if (fullByDoy[d].isNotEmpty()) activeDays[pos++] = d

        return YearRegionIndex(yearLen, fullByDoy, mar20Doy, mar20Base, jun21Doy, jun21Base, activeDays)
    }

    /** Christmas Day in [region]: January 7 where the Julian calendar's December 25 is kept, else December 25. */
    internal fun christmas(year: Int, region: String): LocalDate =
        if (region in JANUARY_CHRISTMAS_REGIONS) LocalDate.of(year, 1, 7) else LocalDate.of(year, 12, 25)

    /**
     * Where Christmas is kept on the Julian calendar's December 25, January 7 (with its Eve on the 6th). Ukraine moved
     * to December 25 in 2023; Greece, Cyprus, Romania and Bulgaria keep December 25 too.
     */
    private val JANUARY_CHRISTMAS_REGIONS = setOf("RU", "RS", "GE", "BY", "ME", "MK")

    /** Where Easter is the Orthodox one ([orthodoxEaster]). */
    private val ORTHODOX_EASTER_REGIONS = setOf("GR", "CY", "RO", "BG", "RS", "RU", "UA", "BY", "GE", "MK", "ME", "MD")

    /** Every region some doodle is kept only in, so a doodle's regions can be found by asking each of them. */
    internal val REGIONS: Set<String> by lazy {
        setOf("US", "CA", "BR", "TH", "NL", "JP", "SE", "FI", "FR", "KR", "DE", "MX", "IN", "GB") +
            PANCAKE_DAY_REGIONS + MID_AUTUMN_REGIONS + MOTHERING_SUNDAY_REGIONS + MAY_MOTHERS_DAY_REGIONS +
            SEPTEMBER_FATHERS_DAY_REGIONS + JUNE_FATHERS_DAY_REGIONS
    }

    /** Where Shrove Tuesday is Pancake Day; in Brazil the same day is Carnival's. */
    private val PANCAKE_DAY_REGIONS = setOf("GB", "IE", "AU", "NZ", "CA")

    /** Where the Mid-Autumn Festival is kept on the Chinese calendar's date; Korea keeps it as Chuseok. */
    private val MID_AUTUMN_REGIONS = setOf("CN", "HK", "MO", "TW", "SG", "MY")

    /**
     * The Mid-Autumn Festival, the 15th day of the 8th month of the Chinese calendar, as the Hong Kong Observatory's
     * Gregorian-lunar conversion tables give it for each year; there's no doodle for it after 2040.
     */
    private val MID_AUTUMN_FESTIVAL = mapOf(
        2026 to LocalDate.of(2026, 9, 25), 2027 to LocalDate.of(2027, 9, 15), 2028 to LocalDate.of(2028, 10, 3),
        2029 to LocalDate.of(2029, 9, 22), 2030 to LocalDate.of(2030, 9, 12), 2031 to LocalDate.of(2031, 10, 1),
        2032 to LocalDate.of(2032, 9, 19), 2033 to LocalDate.of(2033, 9, 8), 2034 to LocalDate.of(2034, 9, 27),
        2035 to LocalDate.of(2035, 9, 16), 2036 to LocalDate.of(2036, 10, 4), 2037 to LocalDate.of(2037, 9, 24),
        2038 to LocalDate.of(2038, 9, 13), 2039 to LocalDate.of(2039, 10, 2), 2040 to LocalDate.of(2040, 9, 20)
    )

    /**
     * Chuseok, the same lunar date on the Korean calendar, which is reckoned at UTC+9: a day after the Chinese date in
     * 2040, when the new moon falls just before midnight in Beijing and just after it in Seoul. No doodle after 2040.
     */
    private val CHUSEOK = MID_AUTUMN_FESTIVAL + (2040 to LocalDate.of(2040, 9, 21))

    /**
     * Diwali (the day of Lakshmi Puja) for New Delhi, as both Drik Panchang and AstroSage give it (and India's list of
     * public holidays for 2026 and 2027). From 2036 the new moon ends close to sunset and the almanacs may disagree, so
     * there's no doodle for it after 2035.
     */
    private val DIWALI = mapOf(
        2026 to LocalDate.of(2026, 11, 8), 2027 to LocalDate.of(2027, 10, 29), 2028 to LocalDate.of(2028, 10, 17),
        2029 to LocalDate.of(2029, 11, 5), 2030 to LocalDate.of(2030, 10, 26), 2031 to LocalDate.of(2031, 11, 14),
        2032 to LocalDate.of(2032, 11, 2), 2033 to LocalDate.of(2033, 10, 22), 2034 to LocalDate.of(2034, 11, 10),
        2035 to LocalDate.of(2035, 10, 30)
    )

    /**
     * First full day of Hanukkah (25 Kislev, candles lit the evening before), verified against Hebcal for 2026–2040;
     * there's no doodle for it after 2040.
     */
    private val HANUKKAH = mapOf(
        2026 to LocalDate.of(2026, 12, 5), 2027 to LocalDate.of(2027, 12, 25), 2028 to LocalDate.of(2028, 12, 13),
        2029 to LocalDate.of(2029, 12, 2), 2030 to LocalDate.of(2030, 12, 21), 2031 to LocalDate.of(2031, 12, 10),
        2032 to LocalDate.of(2032, 11, 28), 2033 to LocalDate.of(2033, 12, 17), 2034 to LocalDate.of(2034, 12, 7),
        2035 to LocalDate.of(2035, 12, 26), 2036 to LocalDate.of(2036, 12, 14), 2037 to LocalDate.of(2037, 12, 3),
        2038 to LocalDate.of(2038, 12, 22), 2039 to LocalDate.of(2039, 12, 12), 2040 to LocalDate.of(2040, 11, 30)
    )

    /** The [n]th [day] of [month] in [year], e.g. the fourth Thursday of November. */
    internal fun nth(year: Int, month: Int, day: DayOfWeek, n: Int): LocalDate =
        LocalDate.of(year, month, 1).with(TemporalAdjusters.dayOfWeekInMonth(n, day))

    /** Western Easter Sunday: the anonymous Gregorian computus (Meeus, Astronomical Algorithms, chapter 8). */
    internal fun easter(year: Int): LocalDate {
        westernEasterByYear[year]?.let { return it }
        if (westernEasterByYear.size > 256) westernEasterByYear.clear()
        return westernEasterByYear.computeIfAbsent(year) { y ->
            val a = y % 19
            val b = y / 100
            val c = y % 100
            val d = b / 4
            val e = b % 4
            val f = (b + 8) / 25
            val g = (b - f + 1) / 3
            val h = (19 * a + b - d - g + 15) % 30
            val i = c / 4
            val k = c % 4
            val l = (32 + 2 * e + 2 * i - h - k) % 7
            val m = (a + 11 * h + 22 * l) / 451
            val month = (h + l - 7 * m + 114) / 31
            val day = (h + l - 7 * m + 114) % 31 + 1
            LocalDate.of(y, month, day)
        }
    }

    /** Easter Sunday as [region] keeps it: the Orthodox one in [ORTHODOX_EASTER_REGIONS], else the Western one. */
    internal fun easter(year: Int, region: String): LocalDate =
        if (region in ORTHODOX_EASTER_REGIONS) orthodoxEaster(year) else easter(year)

    /**
     * Orthodox Easter Sunday: the Julian computus (Meeus, Astronomical Algorithms, chapter 8), moved to the Gregorian
     * calendar by the days between the two, 13 from 1900 to 2099.
     */
    internal fun orthodoxEaster(year: Int): LocalDate {
        orthodoxEasterByYear[year]?.let { return it }
        if (orthodoxEasterByYear.size > 256) orthodoxEasterByYear.clear()
        return orthodoxEasterByYear.computeIfAbsent(year) { y ->
            val a = y % 4
            val b = y % 7
            val c = y % 19
            val d = (19 * c + 15) % 30
            val e = (2 * a + 4 * b - d + 34) % 7
            val month = (d + e + 114) / 31
            val day = (d + e + 114) % 31 + 1
            val century = y / 100
            LocalDate.of(y, month, day).plusDays((century - century / 4 - 2).toLong())
        }
    }

    /** Whether the time zone's place is south of the equator, where the seasons are the other way round. */
    internal fun isSouthern(zone: ZoneId): Boolean {
        val id = zone.id
        return id in SOUTHERN_ZONES || SOUTHERN_PREFIXES.any { id.startsWith(it) }
    }

    private val seasonStartsByYear = ConcurrentHashMap<Int, Array<Instant>>()

    /**
     * When the March equinox (event 0), June solstice (1), September equinox (2) or December solstice (3) of [year]
     * happens: Jean Meeus, Astronomical Algorithms, chapter 27, good to about a minute for years 1000 to 3000.
     */
    internal fun seasonStart(year: Int, event: Int): Instant {
        val starts = seasonStartsByYear.computeIfAbsent(year) { y ->
            Array(4) { e -> computeSeasonStart(y, e) }
        }
        return starts[event]
    }

    private fun computeSeasonStart(year: Int, event: Int): Instant {
        val y = (year - 2000) / 1000.0
        val c = MEAN_EVENT[event]
        val jde0 = c[0] + c[1] * y + c[2] * y.pow(2) + c[3] * y.pow(3) + c[4] * y.pow(4)
        val t = (jde0 - 2451545.0) / 36525
        val w = Math.toRadians(35999.373 * t - 2.47)
        val deltaLambda = 1 + 0.0334 * cos(w) + 0.0007 * cos(2 * w)
        var s = 0.0
        for (i in PERIODIC_A.indices) s += PERIODIC_A[i] * cos(Math.toRadians(PERIODIC_B[i] + PERIODIC_C[i] * t))
        val jde = jde0 + 0.00001 * s / deltaLambda
        // Julian Ephemeris Day to Unix time; dynamical time runs about 70 seconds ahead of UTC this century.
        val millis = (jde - 2440587.5) * 86_400_000.0 - TT_MINUS_UTC_MS
        return Instant.ofEpochMilli(millis.toLong())
    }

    private const val TT_MINUS_UTC_MS = 70_000.0

    /** Lunar New Year's Day (the first day of the Chinese calendar); there's no doodle for it after 2040. */
    private val LUNAR_NEW_YEAR = mapOf(
        2026 to LocalDate.of(2026, 2, 17), 2027 to LocalDate.of(2027, 2, 6), 2028 to LocalDate.of(2028, 1, 26),
        2029 to LocalDate.of(2029, 2, 13), 2030 to LocalDate.of(2030, 2, 3), 2031 to LocalDate.of(2031, 1, 23),
        2032 to LocalDate.of(2032, 2, 11), 2033 to LocalDate.of(2033, 1, 31), 2034 to LocalDate.of(2034, 2, 19),
        2035 to LocalDate.of(2035, 2, 8), 2036 to LocalDate.of(2036, 1, 28), 2037 to LocalDate.of(2037, 2, 15),
        2038 to LocalDate.of(2038, 2, 4), 2039 to LocalDate.of(2039, 1, 24), 2040 to LocalDate.of(2040, 2, 12)
    )

    // Where Mother's and Father's Day fall on these dates; elsewhere they're on other days, so there's no doodle.
    private val MOTHERING_SUNDAY_REGIONS = setOf("GB", "IE")
    private val MAY_MOTHERS_DAY_REGIONS = setOf(
        "US", "CA", "AU", "NZ", "IN", "JP", "CN", "HK", "TW", "SG", "MY", "PH", "DE", "IT", "CH", "AT", "NL", "BE",
        "DK", "FI", "BR", "ZA", "TR", "GR", "IS"
    )
    private val SEPTEMBER_FATHERS_DAY_REGIONS = setOf("AU", "NZ")
    private val JUNE_FATHERS_DAY_REGIONS = setOf(
        "US", "CA", "GB", "IE", "IN", "JP", "HK", "SG", "MY", "PH", "NL", "FR", "ZA", "TR", "GR", "MX"
    )

    // Meeus table 27.B: mean equinoxes and solstices, years 1000 to 3000.
    private val MEAN_EVENT = arrayOf(
        doubleArrayOf(2451623.80984, 365242.37404, 0.05169, -0.00411, -0.00057),
        doubleArrayOf(2451716.56767, 365241.62603, 0.00325, 0.00888, -0.00030),
        doubleArrayOf(2451810.21715, 365242.01767, -0.11575, 0.00337, 0.00078),
        doubleArrayOf(2451900.05952, 365242.74049, -0.06223, -0.00823, 0.00032)
    )

    // Meeus table 27.C: the periodic terms.
    private val PERIODIC_A = intArrayOf(485, 203, 199, 182, 156, 136, 77, 74, 70, 58, 52, 50, 45, 44, 29, 18, 17, 16, 14, 12, 12, 12, 9, 8)
    private val PERIODIC_B = doubleArrayOf(
        324.96, 337.23, 342.08, 27.85, 73.14, 171.52, 222.54, 296.72, 243.58, 119.81, 297.17, 21.02,
        247.54, 325.15, 60.93, 155.12, 288.79, 198.04, 199.76, 95.39, 287.11, 320.81, 227.73, 15.45
    )
    private val PERIODIC_C = doubleArrayOf(
        1934.136, 32964.467, 20.186, 445267.112, 45036.886, 22518.443, 65928.934, 3034.906, 9037.513,
        33718.147, 150.678, 2281.226, 29929.562, 31555.956, 4443.417, 67555.328, 4562.452, 62894.029,
        31436.921, 14577.848, 31931.756, 34777.259, 1222.114, 16859.074
    )

    private val SOUTHERN_PREFIXES = listOf("Australia/", "Antarctica/", "America/Argentina/", "Brazil/", "Chile/", "NZ")

    private val SOUTHERN_ZONES = setOf(
        // Americas
        "America/Buenos_Aires", "America/Cordoba", "America/Catamarca", "America/Jujuy", "America/Mendoza",
        "America/Rosario", "America/Santiago", "America/Punta_Arenas", "America/Sao_Paulo", "America/Montevideo",
        "America/Asuncion", "America/La_Paz", "America/Lima", "America/Bahia", "America/Recife", "America/Fortaleza",
        "America/Maceio", "America/Araguaina", "America/Belem", "America/Cuiaba", "America/Campo_Grande",
        "America/Manaus", "America/Porto_Velho", "America/Rio_Branco", "America/Eirunepe", "America/Santarem",
        "America/Noronha", "America/Guayaquil", "Atlantic/Stanley", "Atlantic/South_Georgia", "Atlantic/St_Helena",
        // Africa and the Indian Ocean
        "Africa/Johannesburg", "Africa/Maputo", "Africa/Harare", "Africa/Lusaka", "Africa/Windhoek",
        "Africa/Gaborone", "Africa/Maseru", "Africa/Mbabane", "Africa/Blantyre", "Africa/Lubumbashi",
        "Africa/Luanda", "Africa/Dar_es_Salaam", "Africa/Kinshasa", "Africa/Brazzaville", "Africa/Bujumbura",
        "Africa/Kigali", "Africa/Nairobi", "Indian/Mauritius", "Indian/Reunion", "Indian/Antananarivo",
        "Indian/Mayotte", "Indian/Comoro", "Indian/Mahe", "Indian/Chagos", "Indian/Cocos", "Indian/Christmas",
        "Indian/Kerguelen",
        // Asia and the Pacific
        "Asia/Jakarta", "Asia/Makassar", "Asia/Jayapura", "Asia/Dili", "Pacific/Auckland", "Pacific/Chatham",
        "Pacific/Fiji", "Pacific/Tongatapu", "Pacific/Apia", "Pacific/Noumea", "Pacific/Efate",
        "Pacific/Port_Moresby", "Pacific/Bougainville", "Pacific/Guadalcanal", "Pacific/Norfolk",
        "Pacific/Rarotonga", "Pacific/Tahiti", "Pacific/Pago_Pago", "Pacific/Niue", "Pacific/Fakaofo",
        "Pacific/Funafuti", "Pacific/Wallis", "Pacific/Easter", "Pacific/Galapagos", "Pacific/Gambier",
        "Pacific/Marquesas", "Pacific/Pitcairn", "Pacific/Nauru"
    )
}
