package com.pixel.intelligentsearch.core.answers

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Immutable
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.get
import com.pixel.intelligentsearch.core.net.HttpsClient
import com.pixel.intelligentsearch.core.net.HttpsGet
import com.pixel.intelligentsearch.core.security.NetworkPolicy
import com.pixel.intelligentsearch.core.util.KeyedSingleFlight
import com.pixel.intelligentsearch.di.IoDispatcher
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/** An instant answer shown inline in the overlay, for the query it answers ([query], as typed). */
@Immutable
sealed interface LiveAnswer {
    val query: String

    data class Definition(override val query: String, val entry: DictionaryEntry) : LiveAnswer

    /** A forecast; [here] when it is for the set location or the phone's, not a place the query named. */
    data class Weather(override val query: String, val report: WeatherReport, val here: Boolean = false) : LiveAnswer

    /** Weather for "here" with no location set and no approximate location to use. */
    data class WeatherNeedsLocation(override val query: String) : LiveAnswer

    /** [text] to translate from [source] (null: let Google Translate tell) to [target], in Google Translate. */
    data class Translation(override val query: String, val text: String, val source: String?, val target: String) : LiveAnswer

    /** Today's screen time, or null [report] when Usage Access isn't granted. */
    data class ScreenTime(override val query: String, val report: ScreenTimeReport?) : LiveAnswer

    /** A concise Wikipedia article summary, with its canonical URL for tap-to-open. */
    data class Wikipedia(override val query: String, val summary: WikipediaSummary) : LiveAnswer
}

/**
 * Works out the overlay's instant answers: definitions, forecasts, translations (handed to Google Translate) and
 * screen time. Each answer is a flow, collected per keystroke and cancelled by the next, that emits nothing (the
 * overlay keeps its tap-through card) or the answer as it becomes known. Definitions and forecasts have no switch of
 * their own: they follow Web Suggestions ([NetworkPolicy.webAnswersAllowed]). They wait [debounceMs] after the last
 * keystroke before going out, and come from the cache at once when they can.
 */
@Singleton
class LiveAnswerEngine internal constructor(
    private val prefs: () -> SharedPreferences,
    private val dictionary: DictionaryRepository,
    private val weather: WeatherRepository,
    private val screenTime: () -> ScreenTimeReport?,
    private val location: DeviceLocation,
    private val locale: () -> Locale = Locale::getDefault,
    private val debounceMs: Long = DEBOUNCE_MS,
    /** Where a switched-off feature's saved answers are deleted, off the main thread the change arrives on. */
    private val cacheCleaner: Executor = Dispatchers.IO.asExecutor(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val wikipedia: WikipediaRepository? = null
) : SharedPreferences.OnSharedPreferenceChangeListener {
    /** The answers that keep what they fetched on the phone. */
    enum class Feature { DICTIONARY, WEATHER, WIKIPEDIA }

    private val clearGeneration = AtomicLong(0L)
    @Volatile
    private var registeredPrefs: SharedPreferences? = null

    /** Returns the active SharedPreferences (DE before unlock, CE after unlock) and re-binds the listener on switch. */
    private fun activePrefs(): SharedPreferences {
        val current = prefs()
        if (registeredPrefs !== current) {
            synchronized(this) {
                val prev = registeredPrefs
                if (prev !== current) {
                    runCatching { prev?.unregisterOnSharedPreferenceChangeListener(this) }
                    runCatching { current.registerOnSharedPreferenceChangeListener(this) }
                    registeredPrefs = current
                }
            }
        }
        return current
    }

    private fun canPersistSince(generation: Long): Boolean =
        clearGeneration.get() == generation && NetworkPolicy.webAnswersKept(activePrefs())

    @Inject
    constructor(
        @ApplicationContext context: Context,
        settingsManager: SettingsManager,
        @IoDispatcher ioDispatcher: CoroutineDispatcher
    ) : this(
        context = context.applicationContext,
        settingsManager = settingsManager,
        http = HttpsClient(
            timeoutMs = 8_000,
            totalTimeoutMs = 12_000L,
            accept = HttpsClient.ACCEPT_JSON,
            reuseConnections = true,
            allowNetwork = { NetworkPolicy.networkTrafficAllowed(settingsManager.prefs) }
        ),
        ioDispatcher = ioDispatcher
    )

    private constructor(context: Context, settingsManager: SettingsManager, http: HttpsGet, ioDispatcher: CoroutineDispatcher) : this(
        prefs = { settingsManager.prefs },
        dictionary = DictionaryRepository(
            http,
            AnswerCache(DICTIONARY_TTL_MS, 64, DiskAnswerCache(cacheDir(context, "dictionary"), 100)),
            AnswerCache(MISS_TTL_MS, 64)
        ),
        weather = WeatherRepository(
            http,
            AnswerCache(FORECAST_TTL_MS, 16, DiskAnswerCache(cacheDir(context, "forecast"), 8)),
            AnswerCache(PLACE_TTL_MS, 32, DiskAnswerCache(cacheDir(context, "places"), 32))
        ),
        screenTime = ScreenTimeRepository(context)::today,
        location = AndroidDeviceLocation(context),
        ioDispatcher = ioDispatcher,
        wikipedia = WikipediaRepository(
            http,
            AnswerCache(WIKIPEDIA_TTL_MS, 32, DiskAnswerCache(cacheDir(context, "wikipedia"), 64)),
            AnswerCache(MISS_TTL_MS, 64)
        )
    )

    /** The answer to [question], which was read from [query]. */
    fun answer(question: LiveAnswerQuery, query: String): Flow<LiveAnswer> = flow {
        when (question) {
            is LiveAnswerQuery.Define -> define(question, query)
            is LiveAnswerQuery.Weather -> weather(question, query)
            is LiveAnswerQuery.Translate -> emit(translation(question, query))
            LiveAnswerQuery.ScreenTime -> emit(LiveAnswer.ScreenTime(query, screenTime()))
            is LiveAnswerQuery.Wikipedia -> wikipedia(question, query)
        }
    }.flowOn(ioDispatcher)

    private suspend fun FlowCollector<LiveAnswer>.wikipedia(question: LiveAnswerQuery.Wikipedia, query: String) {
        val repo = wikipedia ?: return
        if (!NetworkPolicy.webAnswersAllowed(activePrefs())) return
        val generation = clearGeneration.get()
        val cached = repo.cached(question.topic)
        if (cached != null) {
            if (NetworkPolicy.webAnswersAllowed(activePrefs()) && clearGeneration.get() == generation) {
                emit(LiveAnswer.Wikipedia(query, cached))
            }
            return
        }
        if (repo.recentlyMissed(question.topic)) return
        delay(debounceMs)
        if (!NetworkPolicy.webAnswersAllowed(activePrefs()) || clearGeneration.get() != generation) return
        val summary = repo.fetch(question.topic) { canPersistSince(generation) } ?: return
        if (NetworkPolicy.webAnswersAllowed(activePrefs()) && clearGeneration.get() == generation) {
            emit(LiveAnswer.Wikipedia(query, summary))
        }
    }

    private suspend fun FlowCollector<LiveAnswer>.define(question: LiveAnswerQuery.Define, query: String) {
        if (!NetworkPolicy.webAnswersAllowed(activePrefs())) return
        val generation = clearGeneration.get()
        val cached = dictionary.cached(question.word)
        if (cached != null) {
            if (NetworkPolicy.webAnswersAllowed(activePrefs()) && clearGeneration.get() == generation) {
                emit(LiveAnswer.Definition(query, cached))
            }
            return
        }
        if (dictionary.recentlyMissed(question.word)) return
        delay(debounceMs)
        if (!NetworkPolicy.webAnswersAllowed(activePrefs()) || clearGeneration.get() != generation) return
        val entry = dictionary.fetch(question.word) { canPersistSince(generation) } ?: return
        if (NetworkPolicy.webAnswersAllowed(activePrefs()) && clearGeneration.get() == generation) {
            emit(LiveAnswer.Definition(query, entry))
        }
    }

    private suspend fun FlowCollector<LiveAnswer>.weather(question: LiveAnswerQuery.Weather, query: String) {
        val settings = activePrefs()
        if (!NetworkPolicy.webAnswersAllowed(settings)) return
        val generation = clearGeneration.get()
        val unit = question.unit ?: TemperatureUnit.chosen(settings[SettingsManager.TEMPERATURE_UNIT], locale())
        var debounced = false
        suspend fun once(): Boolean {
            if (!debounced) delay(debounceMs)
            debounced = true
            return NetworkPolicy.webAnswersAllowed(activePrefs()) && clearGeneration.get() == generation
        }

        // The phone's own location is never written to disk: its forecast is kept in memory only.
        var onDisk = true
        val place: GeoPlace = if (question.place != null) {
            val language = locale().language
            val parsedPlace = GeoPlaceMatcher.parseQuery(question.place)
            if (parsedPlace.city.isEmpty()) return
            val count = if (parsedPlace.qualifiers.isEmpty()) {
                OpenMeteoParser.DEFAULT_GEOCODE_COUNT
            } else {
                OpenMeteoParser.QUALIFIED_GEOCODE_COUNT
            }
            val found = weather.cachedPlaces(parsedPlace.city, language, count)
                ?: run {
                    if (!once()) return
                    weather.fetchPlaces(parsedPlace.city, language, count) { canPersistSince(generation) }
                }
            var selected = found?.let { GeoPlaceMatcher.rank(it, parsedPlace).firstOrNull() }
            if (selected == null && parsedPlace.qualifiers.isNotEmpty() && found.isNullOrEmpty()) {
                val fallbackPlaces = weather.cachedPlaces(question.place, language)
                    ?: run {
                        if (!once()) return
                        weather.fetchPlaces(question.place, language) { canPersistSince(generation) }
                    }
                selected = fallbackPlaces?.let { GeoPlaceMatcher.rank(it, parsedPlace).firstOrNull() }
            }
            // "austin tx", "paris france": the lookup knows no such place, so the state or country is taken off the name.
            val split = if (parsedPlace.qualifiers.isEmpty() && found != null && found.isEmpty()) {
                GeoPlaceMatcher.splitTrailingQualifier(question.place)
            } else null
            if (split != null) {
                val splitPlaces = weather.cachedPlaces(split.city, language, OpenMeteoParser.QUALIFIED_GEOCODE_COUNT)
                    ?: run {
                        if (!once()) return
                        weather.fetchPlaces(split.city, language, OpenMeteoParser.QUALIFIED_GEOCODE_COUNT) { canPersistSince(generation) }
                    }
                selected = splitPlaces?.let { GeoPlaceMatcher.rank(it, split).firstOrNull() }
            }
            selected ?: return
        } else {
            // The location set from the weather card wins; without one, debounce before asking the phone's
            // approximate location so typing "weather tokyo" doesn't wake location providers prematurely.
            HomeLocationCodec.decode(settings[SettingsManager.WEATHER_HOME_LOCATION])
                ?: run {
                    if (!once()) return
                    deviceLocation()?.also { onDisk = false }
                }
                ?: return emit(LiveAnswer.WeatherNeedsLocation(query))
        }
        val forecast = (if (onDisk) weather.cachedForecast(place.latitude, place.longitude, unit) else weather.peekForecast(place.latitude, place.longitude, unit))
            ?: run {
                if (!once()) return
                weather.fetchForecast(place.latitude, place.longitude, unit, onDisk) { canPersistSince(generation) }
            }
            ?: return
        if (!NetworkPolicy.webAnswersAllowed(activePrefs()) || clearGeneration.get() != generation) return
        WeatherReport.from(forecast, place.shortName, unit, question.day)
            ?.let { emit(LiveAnswer.Weather(query, it, here = question.place == null)) }
    }

    /**
     * Today's and tomorrow's weather where the user set it, else roughly where the phone is, for the Discover
     * Overlay: no wait for typing to stop, the phone's last known location first, and one forecast for both days. Null
     * with Web Suggestions off or no place to ask for.
     */
    suspend fun weatherHere(): Pair<WeatherReport, WeatherReport?>? = withContext(ioDispatcher) {
        val settings = activePrefs()
        if (!NetworkPolicy.webAnswersAllowed(settings)) return@withContext null
        val generation = clearGeneration.get()
        val unit = TemperatureUnit.chosen(settings[SettingsManager.TEMPERATURE_UNIT], locale())
        var onDisk = true
        val place = HomeLocationCodec.decode(settings[SettingsManager.WEATHER_HOME_LOCATION])
            ?: (if (location.permitted()) location.quick() else null)
                ?.let { (latitude, longitude) -> GeoPlace(YOUR_LOCATION, null, null, latitude, longitude) }
                ?.also { onDisk = false }
            ?: return@withContext null
        // Re-check policy and clear generation after location.quick() suspends so switching to Tor or
        // turning Web/Suggestions off mid-fix never sends device coordinates to Open-Meteo.
        if (!NetworkPolicy.webAnswersAllowed(activePrefs()) || clearGeneration.get() != generation) return@withContext null
        val forecast = (if (onDisk) weather.cachedForecast(place.latitude, place.longitude, unit) else weather.peekForecast(place.latitude, place.longitude, unit))
            ?: weather.fetchForecast(place.latitude, place.longitude, unit, onDisk) { canPersistSince(generation) }
            ?: return@withContext null
        if (!NetworkPolicy.webAnswersAllowed(activePrefs()) || clearGeneration.get() != generation) return@withContext null
        val today = WeatherReport.from(forecast, place.shortName, unit, ForecastDay.TODAY) ?: return@withContext null
        today to WeatherReport.from(forecast, place.shortName, unit, ForecastDay.TOMORROW)
    }

    /** The phone's approximate location for "the weather", when the user allowed it. */
    private suspend fun deviceLocation(): GeoPlace? {
        if (!location.permitted()) return null
        return location.approximate()?.let { (latitude, longitude) -> GeoPlace(YOUR_LOCATION, null, null, latitude, longitude) }
    }

    /** The Google Translate card for [question]: into the language named, else the phone's, else English. */
    private fun translation(question: LiveAnswerQuery.Translate, query: String) = LiveAnswer.Translation(
        query = query,
        text = question.text,
        source = question.sourceLanguage,
        target = question.targetLanguage ?: TranslationLanguages.codeFor(locale()) ?: ENGLISH
    )

    /** Forgets saved answers for [feature], for when it is turned off. */
    suspend fun clearCache(feature: Feature) = withContext(ioDispatcher) { clearNow(feature) }

    private fun clearNow(feature: Feature) {
        clearGeneration.incrementAndGet()
        when (feature) {
            Feature.DICTIONARY -> dictionary.clear()
            Feature.WEATHER -> weather.clear()
            Feature.WIKIPEDIA -> wikipedia?.clear()
        }
    }

    /**
     * Brings the saved answers in line with the settings, at every start: with Web or Web Suggestions off nothing is
     * kept, and answers past their lifetime are deleted rather than left on disk.
     */
    suspend fun syncCaches() = withContext(ioDispatcher) {
        val kept = NetworkPolicy.webAnswersKept(activePrefs())
        for (feature in Feature.entries) {
            if (!kept) clearNow(feature) else when (feature) {
                Feature.DICTIONARY -> dictionary.pruneExpired()
                Feature.WEATHER -> weather.pruneExpired()
                Feature.WIKIPEDIA -> wikipedia?.pruneExpired()
            }
        }
    }

    /**
     * Off means off, wherever it was switched (the settings page, a restore, the debug menu): when Web or Web
     * Suggestions turns off, the definitions and forecasts kept go too. The engine is the listener itself:
     * SharedPreferences keeps its listeners weakly, and the release build's shrinker dropped the field that held a
     * separate one, so after a garbage collection nothing was cleared. The engine lives as long as the app.
     */
    override fun onSharedPreferenceChanged(changed: SharedPreferences, key: String?) {
        // A null key means every setting was cleared.
        val relevant = key == null || key in SettingsManager.SEARCH_WEB.allNames || key in SettingsManager.SEARCH_WEB_SUGGESTIONS.allNames
        if (relevant && !NetworkPolicy.webAnswersKept(changed)) {
            clearGeneration.incrementAndGet()
            runCatching { cacheCleaner.execute { Feature.entries.forEach(::clearNow) } }
            return
        }
        val engineChanged = key == null || key in SettingsManager.SEARCH_ENGINE.allNames
        if (engineChanged && NetworkPolicy.torSelected(changed)) {
            clearGeneration.incrementAndGet()
            dictionary.cancelInFlight()
            weather.cancelInFlight()
            wikipedia?.cancelInFlight()
        }
    }

    init {
        runCatching { activePrefs() }
    }

    /** Places called [name], for setting the weather's location; null when the lookup failed or isn't allowed. */
    suspend fun findPlaces(name: String): List<GeoPlace>? = withContext(ioDispatcher) {
        if (!NetworkPolicy.webAnswersAllowed(activePrefs()) || name.isBlank()) return@withContext null
        val generation = clearGeneration.get()
        val language = locale().language
        val parsed = GeoPlaceMatcher.parseQuery(name)
        if (parsed.city.isEmpty()) return@withContext emptyList()
        val count = if (parsed.qualifiers.isEmpty()) {
            OpenMeteoParser.DEFAULT_GEOCODE_COUNT
        } else {
            OpenMeteoParser.QUALIFIED_GEOCODE_COUNT
        }
        val found = weather.cachedPlaces(parsed.city, language, count)
            ?: weather.fetchPlaces(parsed.city, language, count) { canPersistSince(generation) }
            ?: return@withContext null
        GeoPlaceMatcher.rank(found, parsed)
    }

    companion object {
        const val DEBOUNCE_MS = 300L
        const val DICTIONARY_TTL_MS = 30L * 24 * 60 * 60 * 1000
        const val WIKIPEDIA_TTL_MS = 24L * 60 * 60 * 1000
        const val MISS_TTL_MS = 2L * 60 * 1000
        const val FORECAST_TTL_MS = 15L * 60 * 1000
        const val PLACE_TTL_MS = 30L * 24 * 60 * 60 * 1000
        const val YOUR_LOCATION = "Your Location"
        private const val ENGLISH = "en"

        private val diskPurgeExecutor: Executor = Dispatchers.IO.asExecutor()

        private fun cacheDir(context: Context, name: String) = File(File(context.cacheDir, "answers"), name)

        /** Deletes every persisted answer cache file directly on disk (safe even before [LiveAnswerEngine] is constructed). */
        internal fun purgeDiskCaches(context: Context) {
            val root = File(context.applicationContext.cacheDir, "answers")
            val dirs = root.listFiles() ?: return
            for (dir in dirs) {
                if (dir.isDirectory) {
                    dir.listFiles()?.forEach { runCatching { it.delete() } }
                } else {
                    runCatching { dir.delete() }
                }
            }
        }

        /** Off-main wrapper around [purgeDiskCaches] for Main-thread preference observers. */
        internal fun purgeDiskCachesAsync(context: Context) {
            val appCtx = context.applicationContext
            if (com.pixel.intelligentsearch.core.util.isRobolectricTest) {
                purgeDiskCaches(appCtx)
            } else {
                runCatching { diskPurgeExecutor.execute { purgeDiskCaches(appCtx) } }
            }
        }
    }
}

internal typealias SingleFlight<V> = KeyedSingleFlight<String, V>
