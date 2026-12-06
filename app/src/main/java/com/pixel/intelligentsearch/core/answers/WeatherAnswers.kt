package com.pixel.intelligentsearch.core.answers

import androidx.compose.runtime.Immutable
import com.pixel.intelligentsearch.core.net.HttpsGet
import com.pixel.intelligentsearch.core.net.fetch
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.roundToInt
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.util.Locale

/** The temperature scale answers use: Fahrenheit where people read it (the US and a few others), else Celsius. */
enum class TemperatureUnit(val symbol: String, internal val apiValue: String?) {
    CELSIUS("°C", null),
    FAHRENHEIT("°F", "fahrenheit");

    companion object {
        private val FAHRENHEIT_COUNTRIES = setOf("US", "LR", "MM", "BS", "BZ", "KY", "PW", "FM", "MH")

        fun forLocale(locale: Locale): TemperatureUnit {
            // The phone's own Temperature choice (Regional preferences, Android 14 on) comes before the region's.
            val ownChoice: String? = locale.getUnicodeLocaleType("mu")
            return when {
                ownChoice == "celsius" -> CELSIUS
                ownChoice == "fahrenhe" -> FAHRENHEIT
                locale.country.uppercase(Locale.ROOT) in FAHRENHEIT_COUNTRIES -> FAHRENHEIT
                else -> CELSIUS
            }
        }

        /** The scale the user chose in Settings ([TemperatureChoice]), or the region's on Automatic. */
        fun chosen(stored: String, locale: Locale): TemperatureUnit = TemperatureChoice.from(stored).unit ?: forLocale(locale)
    }
}

/** Settings' Temperature choice: the region's scale, or always °F or °C, everywhere a temperature shows. */
enum class TemperatureChoice(val storedValue: String, val label: String, val unit: TemperatureUnit?) {
    AUTOMATIC("auto", "Automatic", null),
    FAHRENHEIT("fahrenheit", "Fahrenheit (°F)", TemperatureUnit.FAHRENHEIT),
    CELSIUS("celsius", "Celsius (°C)", TemperatureUnit.CELSIUS);

    companion object {
        fun from(stored: String): TemperatureChoice = entries.firstOrNull { it.storedValue == stored } ?: AUTOMATIC
    }
}

/** A place on the map, named as a person would: "Johnson City, Tennessee". */
@Immutable
data class GeoPlace(
    val name: String,
    val region: String?,
    val country: String?,
    val latitude: Double,
    val longitude: Double,
    /** How many people live there, as the geocoder says; 0 when it doesn't. */
    val population: Long = 0
) {
    /** "Johnson City, Tennessee, United States", leaving out parts that repeat the name or are missing. */
    val fullName: String
        get() = listOfNotNull(name, region?.takeIf { it != name }, country?.takeIf { it != name && it != region })
            .joinToString(", ")

    /** "Johnson City, Tennessee": short enough for a card title. */
    val shortName: String
        get() = listOfNotNull(name, (region ?: country)?.takeIf { it != name }).joinToString(", ")
}

/**
 * The home location used for weather answers, stored as one setting: "latitude,longitude;name". Coordinates are kept
 * to two decimals (about a kilometre), all a forecast needs.
 */
object HomeLocationCodec {
    fun encode(place: GeoPlace): String =
        "${coordinate(place.latitude)},${coordinate(place.longitude)};${place.shortName.replace('\n', ' ')}"

    fun decode(stored: String): GeoPlace? {
        val coordinates = stored.substringBefore(';', "")
        val name = stored.substringAfter(';', "").trim()
        val latitude = coordinates.substringBefore(',', "").toDoubleOrNull() ?: return null
        val longitude = coordinates.substringAfter(',', "").toDoubleOrNull() ?: return null
        if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0 || name.isEmpty()) return null
        return GeoPlace(name, null, null, latitude, longitude)
    }

    /** [value] rounded to two decimals, written the same in every locale. */
    fun coordinate(value: Double): String = String.format(Locale.ROOT, "%.2f", value)
}

/** One hour of a forecast. */
@Immutable
data class WeatherHour(
    /** The hour in the place's own time; move it to the phone's zone where the page is about the phone's day. */
    val time: ZonedDateTime,
    val temperature: Double,
    val code: Int,
    val isDay: Boolean,
    /** The chance of rain or snow that hour, 0 to 100; null when the forecast didn't say. */
    val precipitation: Int? = null
)

/** One day of a forecast: its overall conditions and its high and low. */
@Immutable
data class WeatherDay(
    val date: LocalDate,
    val code: Int,
    val high: Double,
    val low: Double,
    /** When the sun rises and sets that day; null when the forecast didn't say. */
    val sunrise: Instant? = null,
    val sunset: Instant? = null
)

/** What Open-Meteo said for a place: conditions now (in the place's own time), hour by hour, and day by day. */
@Immutable
data class ForecastData(
    val now: LocalDateTime,
    val temperature: Double,
    val feelsLike: Double?,
    val code: Int,
    val isDay: Boolean,
    val hourly: List<WeatherHour>,
    val daily: List<WeatherDay>
)

/** The weather card: a place's conditions for [day], with the next hours (or the day's hours, for tomorrow). */
@Immutable
data class WeatherReport(
    val placeName: String,
    val unit: TemperatureUnit,
    val day: ForecastDay,
    /** Now, for today; the day's main temperature (its high) for tomorrow. */
    val temperature: Double,
    val feelsLike: Double?,
    val code: Int,
    val isDay: Boolean,
    val high: Double,
    val low: Double,
    val hours: List<WeatherHour>,
    /** The day's sunrise and sunset, when the forecast gave them. */
    val sunrise: Instant? = null,
    val sunset: Instant? = null
) {
    companion object {
        /** Hours shown on the card. */
        const val HOURS_SHOWN = 6
        /** Tomorrow's hours shown, every three hours across the day. */
        private val TOMORROW_HOURS = listOf(6, 9, 12, 15, 18, 21)

        /** The report for [day] out of [data], or null when the forecast doesn't reach that day. */
        fun from(data: ForecastData, placeName: String, unit: TemperatureUnit, day: ForecastDay): WeatherReport? {
            val date = if (day == ForecastDay.TODAY) data.now.toLocalDate() else data.now.toLocalDate().plusDays(1)
            val daily = data.daily.firstOrNull { it.date == date } ?: return null
            return if (day == ForecastDay.TODAY) {
                val thisHour = data.now.withMinute(0).withSecond(0).withNano(0)
                WeatherReport(
                    placeName, unit, day, data.temperature, data.feelsLike, data.code, data.isDay, daily.high, daily.low,
                    data.hourly.asSequence().filter { it.time.toLocalDateTime().isAfter(thisHour) }.take(HOURS_SHOWN).toList(),
                    daily.sunrise, daily.sunset
                )
            } else {
                WeatherReport(
                    placeName, unit, day, daily.high, null, daily.code, true, daily.high, daily.low,
                    data.hourly.filter { it.time.toLocalDate() == date && it.time.hour in TOMORROW_HOURS }, daily.sunrise, daily.sunset
                )
            }
        }
    }
}

/** Rain or snow on the way: the first hour it is likely, and how Weather Ahead words it. */
object RainAhead {
    /** The first of [hours] with an even chance or more of rain or snow; null when none has. */
    fun hour(hours: List<WeatherHour>): WeatherHour? = hours.firstOrNull { (it.precipitation ?: 0) >= 50 }

    /** The chance is of rain or snow alike, so the hour's own weather says which to name. */
    fun isSnow(hour: WeatherHour): Boolean = WeatherCodes.kind(hour.code) == WeatherCodes.Kind.SNOW

    @Volatile
    private var cached24: Pair<Locale, java.time.format.DateTimeFormatter>? = null
    @Volatile
    private var cached12: Pair<Locale, java.time.format.DateTimeFormatter>? = null

    private fun formatter(is24Hour: Boolean, locale: Locale): java.time.format.DateTimeFormatter {
        if (is24Hour) {
            cached24?.takeIf { it.first == locale }?.let { return it.second }
            return java.time.format.DateTimeFormatter.ofPattern("HH:mm", locale).also { cached24 = locale to it }
        }
        cached12?.takeIf { it.first == locale }?.let { return it.second }
        return java.time.format.DateTimeFormatter.ofPattern("h a", locale).also { cached12 = locale to it }
    }

    /** "Rain around 8 PM", or "Snow around 20:00" on a 24 hour clock, for rain or snow at [time]. */
    fun words(snow: Boolean, time: ZonedDateTime, is24Hour: Boolean, locale: Locale): String =
        "${if (snow) "Snow" else "Rain"} around ${time.format(formatter(is24Hour, locale))}"
}

/** What WMO weather codes (the ones Open-Meteo reports) mean, in words. */
object WeatherCodes {
    enum class Kind { CLEAR, PARTLY_CLOUDY, CLOUDY, FOG, DRIZZLE, RAIN, FREEZING_RAIN, SNOW, SHOWERS, THUNDERSTORM }

    fun kind(code: Int): Kind = when (code) {
        0, 1 -> Kind.CLEAR
        2 -> Kind.PARTLY_CLOUDY
        3 -> Kind.CLOUDY
        45, 48 -> Kind.FOG
        51, 53, 55 -> Kind.DRIZZLE
        56, 57, 66, 67 -> Kind.FREEZING_RAIN
        61, 63, 65 -> Kind.RAIN
        71, 73, 75, 77, 85, 86 -> Kind.SNOW
        80, 81, 82 -> Kind.SHOWERS
        95, 96, 99 -> Kind.THUNDERSTORM
        else -> Kind.CLOUDY
    }

    fun describe(code: Int): String = when (code) {
        0 -> "Clear"
        1 -> "Mostly Clear"
        2 -> "Partly Cloudy"
        3 -> "Cloudy"
        45 -> "Fog"
        48 -> "Freezing Fog"
        51 -> "Light Drizzle"
        53 -> "Drizzle"
        55 -> "Heavy Drizzle"
        56, 57 -> "Freezing Drizzle"
        61 -> "Light Rain"
        63 -> "Rain"
        65 -> "Heavy Rain"
        66, 67 -> "Freezing Rain"
        71 -> "Light Snow"
        73 -> "Snow"
        75 -> "Heavy Snow"
        77 -> "Snow Grains"
        80 -> "Light Showers"
        81 -> "Showers"
        82 -> "Heavy Showers"
        85, 86 -> "Snow Showers"
        95 -> "Thunderstorms"
        96, 99 -> "Thunderstorms with Hail"
        else -> "Cloudy"
    }
}

/**
 * A day's high, and its low when given: [drawn] short, as the cards show it ("H 62°  L 52°"), and [spoken] in words for
 * TalkBack ("High 62°, low 52°"), which would otherwise read the H and L as letters.
 */
object HighLow {
    fun drawn(high: Double, low: Double? = null): String =
        "H ${high.roundToInt()}°" + low?.let { "  L ${it.roundToInt()}°" }.orEmpty()

    fun spoken(high: Double, low: Double? = null): String =
        "High ${high.roundToInt()}°" + low?.let { ", low ${it.roundToInt()}°" }.orEmpty()
}

@Serializable
private data class OpenMeteoForecastDto(
    val timezone: String? = null,
    @SerialName("utc_offset_seconds") val utcOffsetSeconds: Int? = null,
    val current: OpenMeteoCurrentDto? = null,
    val hourly: OpenMeteoHourlyDto? = null,
    val daily: OpenMeteoDailyDto? = null
)

@Serializable
private data class OpenMeteoCurrentDto(
    val time: String? = null,
    @SerialName("temperature_2m") val temperature2m: Double? = null,
    @SerialName("apparent_temperature") val apparentTemperature: Double? = null,
    @SerialName("weather_code") val weatherCode: Double? = null,
    @SerialName("is_day") val isDay: String? = null
)

@Serializable
private data class OpenMeteoHourlyDto(
    val time: List<String?> = emptyList(),
    @SerialName("temperature_2m") val temperature2m: List<Double?> = emptyList(),
    @SerialName("weather_code") val weatherCode: List<Double?> = emptyList(),
    @SerialName("is_day") val isDay: List<String?> = emptyList(),
    @SerialName("precipitation_probability") val precipitationProbability: List<Double?> = emptyList()
)

@Serializable
private data class OpenMeteoDailyDto(
    val time: List<String?> = emptyList(),
    @SerialName("weather_code") val weatherCode: List<Double?> = emptyList(),
    @SerialName("temperature_2m_max") val temperature2mMax: List<Double?> = emptyList(),
    @SerialName("temperature_2m_min") val temperature2mMin: List<Double?> = emptyList(),
    val sunrise: List<String?> = emptyList(),
    val sunset: List<String?> = emptyList()
)

@Serializable
private data class OpenMeteoGeocodeResponseDto(
    val results: List<OpenMeteoPlaceDto?> = emptyList()
)

@Serializable
private data class OpenMeteoPlaceDto(
    val name: String? = null,
    val admin1: String? = null,
    val country: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val population: Long? = null
)

/** Reads Open-Meteo's forecast and geocoding answers. Anything malformed reads as null (no answer). */
object OpenMeteoParser {
    const val MAX_BYTES = 128 * 1024

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    fun parseForecast(body: String): ForecastData? = try {
        val dto = json.decodeFromString(OpenMeteoForecastDto.serializer(), body)
        val current = dto.current ?: return null
        val now = LocalDateTime.parse(current.time ?: return null)
        // Times come in the place's own time (timezone=auto), which the answer names
        val zone = dto.timezone?.let { runCatching { ZoneId.of(it) }.getOrNull() }
            ?: dto.utcOffsetSeconds?.let { runCatching { ZoneOffset.ofTotalSeconds(it) }.getOrNull() }
        val hourlyDto = dto.hourly
        val hourly = if (hourlyDto == null) emptyList() else {
            val times = hourlyDto.time
            val temps = hourlyDto.temperature2m
            val codes = hourlyDto.weatherCode
            val days = hourlyDto.isDay
            val rain = hourlyDto.precipitationProbability
            val hourZone = zone ?: ZoneId.systemDefault()
            times.indices.mapNotNull { i ->
                // An answer that names no zone keeps its hours on the phone's clock, as written
                val time = times[i]?.let { runCatching { LocalDateTime.parse(it).atZone(hourZone) }.getOrNull() }
                    ?: return@mapNotNull null
                val temp = temps.getOrNull(i) ?: return@mapNotNull null
                WeatherHour(
                    time = time,
                    temperature = temp,
                    code = codes.getOrNull(i)?.toInt() ?: 3,
                    isDay = days.getOrNull(i).toFlag() ?: true,
                    precipitation = rain.getOrNull(i)?.toInt()?.coerceIn(0, 100)
                )
            }
        }
        val dailyDto = dto.daily ?: return null
        val dates = dailyDto.time
        val dayCodes = dailyDto.weatherCode
        val highs = dailyDto.temperature2mMax
        val lows = dailyDto.temperature2mMin
        val sunrises = dailyDto.sunrise
        val sunsets = dailyDto.sunset
        fun timeAt(list: List<String?>, i: Int) = zone?.let { place ->
            list.getOrNull(i)?.let { runCatching { LocalDateTime.parse(it).atZone(place).toInstant() }.getOrNull() }
        }
        val daily = dates.indices.mapNotNull { i ->
            val date = dates[i]?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return@mapNotNull null
            WeatherDay(
                date = date,
                code = dayCodes.getOrNull(i)?.toInt() ?: 3,
                high = highs.getOrNull(i) ?: return@mapNotNull null,
                low = lows.getOrNull(i) ?: return@mapNotNull null,
                sunrise = timeAt(sunrises, i),
                sunset = timeAt(sunsets, i)
            )
        }
        val temperature = current.temperature2m
        if (temperature == null || daily.isEmpty()) null else ForecastData(
            now = now,
            temperature = temperature,
            feelsLike = current.apparentTemperature,
            code = current.weatherCode?.toInt() ?: 3,
            isDay = current.isDay.toFlag() ?: true,
            hourly = hourly,
            daily = daily
        )
    } catch (_: Exception) {
        null
    }

    /** The places the geocoder found, best match first; empty when it found none or answered with something else. */
    fun parsePlaces(body: String): List<GeoPlace>? = try {
        val dto = json.decodeFromString(OpenMeteoGeocodeResponseDto.serializer(), body)
        dto.results.mapNotNull { place ->
            if (place == null) return@mapNotNull null
            val name = place.name?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val latitude = place.latitude ?: return@mapNotNull null
            val longitude = place.longitude ?: return@mapNotNull null
            GeoPlace(
                name = name,
                region = place.admin1?.takeIf { it.isNotBlank() },
                country = place.country?.takeIf { it.isNotBlank() },
                latitude = latitude,
                longitude = longitude,
                population = place.population ?: 0L
            )
        }
    } catch (_: Exception) {
        null
    }

    fun forecastUrl(latitude: Double, longitude: Double, unit: TemperatureUnit): String = buildString {
        append("https://api.open-meteo.com/v1/forecast?latitude=").append(HomeLocationCodec.coordinate(latitude))
        append("&longitude=").append(HomeLocationCodec.coordinate(longitude))
        append("&current=temperature_2m,apparent_temperature,weather_code,is_day")
        append("&hourly=temperature_2m,weather_code,is_day,precipitation_probability")
        append("&daily=weather_code,temperature_2m_max,temperature_2m_min,sunrise,sunset")
        unit.apiValue?.let { append("&temperature_unit=").append(it) }
        append("&timezone=auto&forecast_days=2")
    }

    fun geocodeUrl(name: String, language: String): String =
        "https://geocoding-api.open-meteo.com/v1/search?name=" + URLEncoder.encode(name.trim(), "UTF-8").replace("+", "%20") +
            "&count=5&language=" + URLEncoder.encode(language.ifBlank { "en" }, "UTF-8") + "&format=json"

    private fun String?.toFlag(): Boolean? = this?.let { raw ->
        raw.toIntOrNull()?.let { n -> n != 0 } ?: raw.toBooleanStrictOrNull()
    }
}

/**
 * Forecasts (kept 15 minutes) and place lookups (kept a month) for the overlay's weather answers. The forecast
 * request carries only coordinates rounded to about a kilometre; a lookup carries the place name typed. Callers
 * check the privacy settings first; this class only fetches. The cache reads block: call off the main thread; a fetch
 * stops when its caller is cancelled.
 */
class WeatherRepository(
    private val http: HttpsGet,
    private val forecasts: AnswerCache<ForecastData>,
    private val places: AnswerCache<List<GeoPlace>>
) {
    private val forecastFlights = SingleFlight<Pair<String, ForecastData>?>()
    private val placeFlights = SingleFlight<Pair<String, List<GeoPlace>>?>()

    fun cachedForecast(latitude: Double, longitude: Double, unit: TemperatureUnit): ForecastData? =
        forecasts.get(forecastKey(latitude, longitude, unit), OpenMeteoParser::parseForecast)

    fun peekForecast(latitude: Double, longitude: Double, unit: TemperatureUnit): ForecastData? =
        forecasts.peek(forecastKey(latitude, longitude, unit))

    /**
     * Fetches the forecast for the coordinates. [onDisk] false keeps it in memory only: a forecast for the phone's own
     * location would otherwise leave where the phone was in the app's files.
     */
    suspend fun fetchForecast(
        latitude: Double,
        longitude: Double,
        unit: TemperatureUnit,
        onDisk: Boolean = true,
        shouldPersist: () -> Boolean = { true }
    ): ForecastData? {
        val generation = forecasts.generation()
        val key = forecastKey(latitude, longitude, unit)
        val fetched = forecastFlights.run(key) {
            val body = http.fetch(OpenMeteoParser.forecastUrl(latitude, longitude, unit), OpenMeteoParser.MAX_BYTES)
                ?.toString(Charsets.UTF_8) ?: return@run null
            val data = OpenMeteoParser.parseForecast(body) ?: return@run null
            body to data
        } ?: return null
        val (body, data) = fetched
        if (shouldPersist()) {
            forecasts.put(key, data, body.takeIf { onDisk }, expectedGeneration = generation)
        }
        return data
    }

    fun cachedPlaces(name: String, language: String): List<GeoPlace>? =
        places.get(placeKey(name, language)) { OpenMeteoParser.parsePlaces(it) }

    fun peekPlaces(name: String, language: String): List<GeoPlace>? = places.peek(placeKey(name, language))

    /** Places called [name]; empty when there are none, null when the lookup failed. */
    suspend fun fetchPlaces(name: String, language: String, shouldPersist: () -> Boolean = { true }): List<GeoPlace>? {
        val generation = places.generation()
        val key = placeKey(name, language)
        val fetched = placeFlights.run(key) {
            val body = http.fetch(OpenMeteoParser.geocodeUrl(name, language), OpenMeteoParser.MAX_BYTES)
                ?.toString(Charsets.UTF_8) ?: return@run null
            val found = OpenMeteoParser.parsePlaces(body) ?: return@run null
            body to found
        } ?: return null
        val (body, found) = fetched
        if (shouldPersist()) {
            places.put(key, found, body, expectedGeneration = generation)
        }
        return found
    }

    /** Deletes the forecasts and places kept on disk past their lifetime. Touches the disk. */
    fun pruneExpired() {
        forecasts.pruneExpired()
        places.pruneExpired()
    }

    /** Forgets every forecast and place kept, for when the user turns Web Suggestions or Web off. */
    fun clear() {
        forecastFlights.clear()
        placeFlights.clear()
        forecasts.clear()
        places.clear()
    }

    private fun forecastKey(latitude: Double, longitude: Double, unit: TemperatureUnit) =
        "${HomeLocationCodec.coordinate(latitude)},${HomeLocationCodec.coordinate(longitude)},${unit.name}"

    private fun placeKey(name: String, language: String) = "$language:" + name.trim().lowercase(Locale.ROOT)
}
