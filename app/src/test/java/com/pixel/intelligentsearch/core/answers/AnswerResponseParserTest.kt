package com.pixel.intelligentsearch.core.answers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.Locale

/** The dictionary and weather services' answers, read from responses saved from the real services. */
class AnswerResponseParserTest {

    private fun fixture(name: String): String =
        requireNotNull(javaClass.classLoader?.getResource("answers/$name")) { "missing fixture $name" }.readText()

    // ---------------------------------------------------------------------------------------------
    // Free Dictionary API
    // ---------------------------------------------------------------------------------------------

    @Test
    fun aDefinitionWithItsPhoneticAndSource() {
        val entry = requireNotNull(DictionaryResponseParser.parse(fixture("dictionary_serendipity.json")))
        assertEquals("serendipity", entry.word)
        assertEquals("/ˌsɛ.ɹən.ˈdɪ.pɪ.ti/", entry.phonetic)
        assertEquals(2, entry.senses.size)
        assertEquals("noun", entry.senses[0].partOfSpeech)
        assertTrue(entry.senses[0].definition.startsWith("A combination of events which have come together by chance"))
        assertNull(entry.senses[0].example)
        assertEquals("https://en.wiktionary.org/wiki/serendipity", entry.sourceUrl)
    }

    @Test
    fun theTopSensesCoverEachPartOfSpeechBeforeASecondOfAny() {
        val entry = requireNotNull(DictionaryResponseParser.parse(fixture("dictionary_hello.json")))
        // No top-level phonetic here: the first phonetic with text stands in.
        assertEquals("/həˈləʊ/", entry.phonetic)
        assertEquals(listOf("noun", "verb", "interjection"), entry.senses.take(3).map { it.partOfSpeech })
        assertEquals("Hello, everyone.", entry.senses[2].example)
        assertEquals(7, entry.senses.size)
        assertEquals(listOf("interjection", "interjection"), entry.senses.drop(3).take(2).map { it.partOfSpeech })
    }

    @Test
    fun notFoundAndBrokenAnswersHaveNoDefinition() {
        assertNull(DictionaryResponseParser.parse(fixture("dictionary_not_found.json")))
        assertNull(DictionaryResponseParser.parse("error code: 1033"))
        assertNull(DictionaryResponseParser.parse("[]"))
        assertNull(DictionaryResponseParser.parse("[{\"word\":\"x\",\"meanings\":[]}]"))
        assertNull(DictionaryResponseParser.parse(""))
    }

    @Test
    fun theLookupAddressIsHttpsAndEncoded() {
        assertEquals("https://api.dictionaryapi.dev/api/v2/entries/en/serendipity", DictionaryResponseParser.urlFor("Serendipity"))
        assertEquals("https://api.dictionaryapi.dev/api/v2/entries/en/ice%20cream", DictionaryResponseParser.urlFor("ice cream"))
        assertEquals("https://api.dictionaryapi.dev/api/v2/entries/en/caf%C3%A9", DictionaryResponseParser.urlFor("café"))
    }

    // ---------------------------------------------------------------------------------------------
    // Open-Meteo
    // ---------------------------------------------------------------------------------------------

    @Test
    fun aForecastWithConditionsNowHoursAndDays() {
        val data = requireNotNull(OpenMeteoParser.parseForecast(fixture("openmeteo_forecast_johnson_city.json")))
        assertEquals(LocalDateTime.of(2026, 10, 22, 13, 15), data.now)
        assertEquals(62.5, data.temperature, 0.0)
        assertEquals(60.8, data.feelsLike!!, 0.0)
        assertEquals(0, data.code)
        assertTrue(data.isDay)
        assertEquals(48, data.hourly.size)
        assertEquals(listOf(LocalDate.of(2026, 10, 22), LocalDate.of(2026, 10, 23)), data.daily.map { it.date })
        assertEquals(68.4, data.daily[0].high, 0.0)
        assertEquals(38.9, data.daily[0].low, 0.0)
    }

    @Test
    fun todaysReportShowsTheNextSixHours() {
        val data = requireNotNull(OpenMeteoParser.parseForecast(fixture("openmeteo_forecast_johnson_city.json")))
        val report = requireNotNull(WeatherReport.from(data, "Johnson City, Tennessee", TemperatureUnit.FAHRENHEIT, ForecastDay.TODAY))
        assertEquals(62.5, report.temperature, 0.0)
        assertEquals(68.4, report.high, 0.0)
        assertEquals(38.9, report.low, 0.0)
        assertEquals((14..19).toList(), report.hours.map { it.time.hour })
        assertEquals(listOf(64.5, 66.4, 68.1, 68.4, 65.9, 59.8), report.hours.map { it.temperature })
        // Seven o'clock is after sunset in late October.
        assertEquals(false, report.hours.last().isDay)
    }

    @Test
    fun tomorrowsReportShowsTheDayEveryThreeHours() {
        val data = requireNotNull(OpenMeteoParser.parseForecast(fixture("openmeteo_forecast_johnson_city.json")))
        val report = requireNotNull(WeatherReport.from(data, "Home", TemperatureUnit.FAHRENHEIT, ForecastDay.TOMORROW))
        assertEquals(69.8, report.high, 0.0)
        assertEquals(40.2, report.low, 0.0)
        assertNull(report.feelsLike)
        assertEquals(listOf(6, 9, 12, 15, 18, 21), report.hours.map { it.time.hour })
        assertTrue(report.hours.all { it.time.toLocalDate() == LocalDate.of(2026, 10, 23) })
        assertEquals(listOf(40.6, 43.8, 64.6, 69.3, 66.7, 54.1), report.hours.map { it.temperature })
    }

    @Test
    fun brokenForecastsHaveNoReport() {
        assertNull(OpenMeteoParser.parseForecast("{}"))
        assertNull(OpenMeteoParser.parseForecast("{\"current\":{\"time\":\"not a time\"}}"))
        assertNull(OpenMeteoParser.parseForecast("<html>"))
    }

    @Test
    fun placesFoundByName() {
        val places = requireNotNull(OpenMeteoParser.parsePlaces(fixture("openmeteo_geocoding_johnson_city.json")))
        assertEquals(3, places.size)
        assertEquals("Johnson City, Texas, United States", places[0].fullName)
        assertEquals("Johnson City, Tennessee", places[1].shortName)
        assertEquals(36.31344, places[1].latitude, 0.0)
        assertEquals(-82.35347, places[1].longitude, 0.0)
        assertEquals(66027L, places[1].population)
    }

    @Test
    fun noPlacesIsAnEmptyListAndGarbageIsNull() {
        assertEquals(emptyList<GeoPlace>(), OpenMeteoParser.parsePlaces(fixture("openmeteo_geocoding_none.json")))
        assertNull(OpenMeteoParser.parsePlaces("error"))
    }

    @Test
    fun forecastRequestsCarryOnlyRoundedCoordinatesAndTheUnit() {
        val url = OpenMeteoParser.forecastUrl(36.31344, -82.35347, TemperatureUnit.FAHRENHEIT)
        assertTrue(url, url.startsWith("https://api.open-meteo.com/v1/forecast?latitude=36.31&longitude=-82.35&"))
        assertTrue(url.contains("&temperature_unit=fahrenheit"))
        assertTrue(!OpenMeteoParser.forecastUrl(48.8566, 2.3522, TemperatureUnit.CELSIUS).contains("temperature_unit"))
        assertEquals(
            "https://geocoding-api.open-meteo.com/v1/search?name=Johnson%20City&count=5&language=en&format=json",
            OpenMeteoParser.geocodeUrl(" Johnson City ", "en")
        )
    }

    @Test
    fun fahrenheitWhereItIsReadAndCelsiusElsewhere() {
        assertEquals(TemperatureUnit.FAHRENHEIT, TemperatureUnit.forLocale(Locale.US))
        assertEquals(TemperatureUnit.FAHRENHEIT, TemperatureUnit.forLocale(Locale.forLanguageTag("es-US")))
        assertEquals(TemperatureUnit.CELSIUS, TemperatureUnit.forLocale(Locale.UK))
        assertEquals(TemperatureUnit.CELSIUS, TemperatureUnit.forLocale(Locale.CANADA))
        assertEquals(TemperatureUnit.CELSIUS, TemperatureUnit.forLocale(Locale.GERMANY))
    }

    @Test
    fun theHomeLocationIsStoredRoundedAndReadBack() {
        val place = GeoPlace("Johnson City", "Tennessee", "United States", 36.31344, -82.35347)
        val stored = HomeLocationCodec.encode(place)
        assertEquals("36.31,-82.35;Johnson City, Tennessee", stored)
        val back = requireNotNull(HomeLocationCodec.decode(stored))
        assertEquals("Johnson City, Tennessee", back.shortName)
        assertEquals(36.31, back.latitude, 0.0)
        assertNull(HomeLocationCodec.decode(""))
        assertNull(HomeLocationCodec.decode("91,0;Nowhere"))
        assertNull(HomeLocationCodec.decode("1,2;"))
        assertNull(HomeLocationCodec.decode("garbage"))
    }

    @Test
    fun weatherCodesInWords() {
        assertEquals("Clear", WeatherCodes.describe(0))
        assertEquals("Partly Cloudy", WeatherCodes.describe(2))
        assertEquals("Thunderstorms with Hail", WeatherCodes.describe(99))
        assertEquals(WeatherCodes.Kind.SNOW, WeatherCodes.kind(75))
        assertEquals(WeatherCodes.Kind.CLOUDY, WeatherCodes.kind(12345))
    }

    // ---------------------------------------------------------------------------------------------
    // Geocoding ranking & comma-qualified places
    // ---------------------------------------------------------------------------------------------

    @Test
    fun exactCityMatchWinsOverLargerPartialMatch() {
        val candidates = listOf(
            GeoPlace("New York", "New York", "United States", 40.71, -74.01, population = 8_804_190L, countryCode = "US"),
            GeoPlace("North York", "Ontario", "Canada", 43.76, -79.41, population = 672_955L, countryCode = "CA"),
            GeoPlace("York", "England", "United Kingdom", 53.96, -1.08, population = 153_717L, countryCode = "GB"),
            GeoPlace("York", "Pennsylvania", "United States", 39.96, -76.73, population = 44_800L, countryCode = "US")
        )
        assertEquals("York, England", GeoPlaceMatcher.selectBest(candidates, "york")?.shortName)
        assertEquals("New York", GeoPlaceMatcher.selectBest(candidates, "new york")?.shortName)
        assertEquals("York, Pennsylvania", GeoPlaceMatcher.selectBest(candidates, "york, pa")?.shortName)
        assertEquals("York, England", GeoPlaceMatcher.selectBest(candidates, "york, uk")?.shortName)
    }

    @Test
    fun commaQualifiedPlacesMatchRegionStateAbbreviationAndCountry() {
        val portlands = listOf(
            GeoPlace("Portland", "Oregon", "United States", 45.52, -122.68, population = 652_503L, countryCode = "US"),
            GeoPlace("Portland", "Maine", "United States", 43.66, -70.26, population = 68_408L, countryCode = "US"),
            GeoPlace("Portland", "Victoria", "Australia", -38.35, 141.60, population = 10_900L, countryCode = "AU")
        )
        assertEquals("Portland, Maine", GeoPlaceMatcher.selectBest(portlands, "portland, maine")?.shortName)
        assertEquals("Portland, Maine", GeoPlaceMatcher.selectBest(portlands, "portland, me")?.shortName)
        assertEquals("Portland, Oregon", GeoPlaceMatcher.selectBest(portlands, "portland, or")?.shortName)
        assertEquals("Portland, Oregon", GeoPlaceMatcher.selectBest(portlands, "portland")?.shortName)

        val parises = listOf(
            GeoPlace("Paris", "Île-de-France", "France", 48.85, 2.35, population = 2_138_551L, countryCode = "FR"),
            GeoPlace("Paris", "Texas", "United States", 33.66, -95.56, population = 25_171L, countryCode = "US")
        )
        assertEquals("Paris, Texas", GeoPlaceMatcher.selectBest(parises, "paris, texas")?.shortName)
        assertEquals("Paris, Texas", GeoPlaceMatcher.selectBest(parises, "paris, tx")?.shortName)
        assertEquals("Paris, Île-de-France", GeoPlaceMatcher.selectBest(parises, "paris, france")?.shortName)
        assertNull(GeoPlaceMatcher.selectBest(parises, "paris, mars"))
    }

    @Test
    fun cityNicknamesAndUnrelatedSubstringPrefixesDoNotHijackMajorCities() {
        assertEquals(GeoPlaceMatcher.ParsedQuery("New York", emptyList()), GeoPlaceMatcher.parseQuery("nyc"))
        assertEquals(GeoPlaceMatcher.ParsedQuery("San Francisco", emptyList()), GeoPlaceMatcher.parseQuery("sf"))
        assertEquals(
            GeoPlaceMatcher.ParsedQuery("Washington", listOf("District of Columbia")),
            GeoPlaceMatcher.parseQuery("dc")
        )
        assertEquals(
            GeoPlaceMatcher.ParsedQuery("Washington", listOf("District of Columbia")),
            GeoPlaceMatcher.parseQuery("Washington D.C.")
        )

        // Even for an unaliased alternate-name or airport query ("sfo"), an unrelated town starting with those
        // characters ("Sfo...") must never outrank the higher-population match returned by Open-Meteo.
        val sfoCandidates = listOf(
            GeoPlace("San Francisco", "California", "United States", 37.77, -122.42, population = 873_965L, countryCode = "US"),
            GeoPlace("Sfondrata", "Lombardy", "Italy", 45.10, 10.10, population = 200L, countryCode = "IT")
        )
        assertEquals("San Francisco, California", GeoPlaceMatcher.selectBest(sfoCandidates, "sfo")?.shortName)

        val nycCandidates = listOf(
            GeoPlace("New York", "New York", "United States", 40.71, -74.01, population = 8_804_190L, countryCode = "US"),
            GeoPlace("Nyckleby", "Västra Götaland County", "Sweden", 58.31, 13.08, population = 120L, countryCode = "SE")
        )
        assertEquals("New York", GeoPlaceMatcher.selectBest(nycCandidates, "nyc")?.shortName)
    }

    // ---------------------------------------------------------------------------------------------
    // Weather DST transitions
    // ---------------------------------------------------------------------------------------------

    @Test
    fun fallBackDstPreservesRepeatedHourAndUsesOffsetAwareNow() {
        // America/New_York falls back on 2026-11-01 at 02:00 EDT -> 01:00 EST (repeated 01:00 hour).
        val times = listOf(
            "2026-11-01T00:00", "2026-11-01T01:00", "2026-11-01T01:00",
            "2026-11-01T02:00", "2026-11-01T03:00", "2026-11-01T04:00",
            "2026-11-01T05:00", "2026-11-01T06:00", "2026-11-01T07:00"
        )
        val temps = listOf(52.0, 51.0, 50.0, 49.0, 48.0, 47.0, 46.0, 45.0, 44.0)
        fun jsonFor(currentTime: String, offsetSeconds: Int): String = """
            {
              "timezone": "America/New_York",
              "utc_offset_seconds": $offsetSeconds,
              "current": {"time": "$currentTime", "temperature_2m": 51.0, "apparent_temperature": 50.0, "weather_code": 0, "is_day": 0},
              "hourly": {
                "time": [${times.joinToString(",") { "\"$it\"" }}],
                "temperature_2m": [${temps.joinToString(",")}],
                "weather_code": [${times.joinToString(",") { "0" }}],
                "is_day": [${times.joinToString(",") { "0" }}]
              },
              "daily": {
                "time": ["2026-11-01", "2026-11-02"],
                "weather_code": [0, 0],
                "temperature_2m_max": [60.0, 58.0],
                "temperature_2m_min": [42.0, 40.0]
              }
            }
        """.trimIndent()

        // During the FIRST 1 AM (EDT, UTC-4), the next hour must be the SECOND 1 AM (EST, UTC-5).
        val firstOneAm = requireNotNull(OpenMeteoParser.parseForecast(jsonFor("2026-11-01T01:15", -14400)))
        assertEquals(ZoneOffset.ofHours(-4), firstOneAm.hourly[1].time.offset)
        assertEquals(ZoneOffset.ofHours(-5), firstOneAm.hourly[2].time.offset)
        val reportFirst = requireNotNull(WeatherReport.from(firstOneAm, "New York", TemperatureUnit.FAHRENHEIT, ForecastDay.TODAY))
        assertEquals(listOf(1, 2, 3, 4, 5, 6), reportFirst.hours.map { it.time.hour })
        assertEquals(ZoneOffset.ofHours(-5), reportFirst.hours.first().time.offset)
        assertEquals(50.0, reportFirst.hours.first().temperature, 0.0)

        // During the SECOND 1 AM (EST, UTC-5), the next hour must be 2 AM (no repeated 1 AM).
        val secondOneAm = requireNotNull(OpenMeteoParser.parseForecast(jsonFor("2026-11-01T01:30", -18000)))
        val reportSecond = requireNotNull(WeatherReport.from(secondOneAm, "New York", TemperatureUnit.FAHRENHEIT, ForecastDay.TODAY))
        assertEquals(listOf(2, 3, 4, 5, 6, 7), reportSecond.hours.map { it.time.hour })
        assertEquals(49.0, reportSecond.hours.first().temperature, 0.0)
    }

    @Test
    fun springForwardDstSkipsSyntheticGapAndPreservesTomorrowDayBoundaries() {
        // America/New_York springs forward on 2026-03-08: 02:00 does not exist (jumps 01:59 EST -> 03:00 EDT).
        val times = listOf(
            "2026-03-08T00:00", "2026-03-08T01:00", "2026-03-08T02:00", "2026-03-08T03:00",
            "2026-03-08T04:00", "2026-03-08T05:00", "2026-03-08T06:00", "2026-03-08T07:00",
            "2026-03-08T08:00",
            "2026-03-09T06:00", "2026-03-09T09:00", "2026-03-09T12:00",
            "2026-03-09T15:00", "2026-03-09T18:00", "2026-03-09T21:00"
        )
        val temps = listOf(40.0, 39.0, 99.0, 38.0, 37.0, 36.0, 35.0, 36.0, 38.0, 41.0, 45.0, 52.0, 56.0, 51.0, 46.0)
        val body = """
            {
              "timezone": "America/New_York",
              "utc_offset_seconds": -18000,
              "current": {"time": "2026-03-08T01:15", "temperature_2m": 39.0, "apparent_temperature": 37.0, "weather_code": 0, "is_day": 0},
              "hourly": {
                "time": [${times.joinToString(",") { "\"$it\"" }}],
                "temperature_2m": [${temps.joinToString(",")}],
                "weather_code": [${times.joinToString(",") { "0" }}],
                "is_day": [${times.joinToString(",") { "1" }}]
              },
              "daily": {
                "time": ["2026-03-08", "2026-03-09"],
                "weather_code": [0, 1],
                "temperature_2m_max": [50.0, 56.0],
                "temperature_2m_min": [35.0, 41.0]
              }
            }
        """.trimIndent()

        val data = requireNotNull(OpenMeteoParser.parseForecast(body))
        val today = requireNotNull(WeatherReport.from(data, "New York", TemperatureUnit.FAHRENHEIT, ForecastDay.TODAY))
        assertEquals(listOf(3, 4, 5, 6, 7, 8), today.hours.map { it.time.hour })
        // Synthetic gap entry (99.0) was skipped in favor of real 03:00 (38.0).
        assertEquals(38.0, today.hours.first().temperature, 0.0)
        assertEquals(ZoneOffset.ofHours(-4), today.hours.first().time.offset)

        val tomorrow = requireNotNull(WeatherReport.from(data, "New York", TemperatureUnit.FAHRENHEIT, ForecastDay.TOMORROW))
        assertEquals(listOf(6, 9, 12, 15, 18, 21), tomorrow.hours.map { it.time.hour })
        assertTrue(tomorrow.hours.all { it.time.toLocalDate() == LocalDate.of(2026, 3, 9) })
    }
}
