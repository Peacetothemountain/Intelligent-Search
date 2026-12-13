package com.pixel.intelligentsearch.core.answers

import com.pixel.intelligentsearch.core.net.HttpsGet
import com.pixel.intelligentsearch.core.net.HttpsGetResult
import com.pixel.intelligentsearch.core.net.HttpsCall
import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.forgetHeldListeners
import com.pixel.intelligentsearch.core.data.settings.put
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Collections
import java.util.Locale

/**
 * The instant-answer engine against stand-in services: what it fetches, when it may not fetch at all, what it keeps,
 * and how a keystroke cancels the last one's request.
 */
@RunWith(RobolectricTestRunner::class)
class LiveAnswerEngineTest {

    @get:org.junit.Rule val folder = org.junit.rules.TemporaryFolder()

    private lateinit var prefs: SharedPreferences

    private fun fixture(name: String): String =
        requireNotNull(javaClass.classLoader?.getResource("answers/$name")) { "missing fixture $name" }.readText()

    /** Answers by address prefix and records every request, so a test can tell whether anything was sent. */
    private inner class FakeHttp : HttpsGet {
        val requests: MutableList<String> = Collections.synchronizedList(mutableListOf())
        override fun get(url: String, maxBytes: Int, call: HttpsCall): ByteArray? =
            (getWithStatus(url, maxBytes, call) as? HttpsGetResult.Ok)?.body

        override fun getWithStatus(url: String, maxBytes: Int, call: HttpsCall): HttpsGetResult {
            requests += url
            return when {
                url.endsWith("/en/serendipity") -> HttpsGetResult.Ok(fixture("dictionary_serendipity.json").toByteArray())
                url.startsWith("https://api.dictionaryapi.dev/") -> HttpsGetResult.NotFound
                url.startsWith("https://geocoding-api.open-meteo.com/") && "johnson" in url.lowercase() ->
                    HttpsGetResult.Ok(fixture("openmeteo_geocoding_johnson_city.json").toByteArray())
                url.startsWith("https://geocoding-api.open-meteo.com/") ->
                    HttpsGetResult.Ok(fixture("openmeteo_geocoding_none.json").toByteArray())
                url.startsWith("https://api.open-meteo.com/") ->
                    HttpsGetResult.Ok(fixture("openmeteo_forecast_johnson_city.json").toByteArray())
                else -> HttpsGetResult.Error
            }
        }
    }

    private class FakeLocation(var allowed: Boolean = false) : DeviceLocation {
        override fun permitted() = allowed
        override suspend fun approximate() = 48.8566 to 2.3522
    }

    private val http = FakeHttp()
    private val location = FakeLocation()
    private var screenTime: ScreenTimeReport? = null

    private fun engine(debounceMs: Long = 0L, ioDispatcher: CoroutineDispatcher = Dispatchers.IO) = LiveAnswerEngine(
        prefs = { prefs },
        dictionary = DictionaryRepository(http, AnswerCache(60_000, 16), AnswerCache(60_000, 16)),
        weather = WeatherRepository(http, AnswerCache(60_000, 16), AnswerCache(60_000, 16)),
        screenTime = { screenTime },
        location = location,
        locale = { Locale.US },
        debounceMs = debounceMs,
        ioDispatcher = ioDispatcher
    )

    @Before
    fun setUp() {
        prefs = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences(SettingsManager.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
    }

    private fun answers(engine: LiveAnswerEngine, query: String): List<LiveAnswer> = runBlocking {
        engine.answer(requireNotNull(LiveAnswerParser.parse(query)), query).toList()
    }

    /** Web and Web Suggestions on, the only switches definitions and forecasts follow. */
    private fun allowWebAnswers() {
        prefs.edit().put(SettingsManager.SEARCH_WEB, true).put(SettingsManager.SEARCH_WEB_SUGGESTIONS, true).commit()
    }

    // ---------------------------------------------------------------------------------------------
    // Privacy: nothing is sent unless Web and Web Suggestions allow it, and never under Tor
    // ---------------------------------------------------------------------------------------------

    @Test
    fun withWebSuggestionsOnTheAnswersNeedNoSwitchOfTheirOwn() {
        allowWebAnswers()
        val engine = engine()
        assertTrue(answers(engine, "define serendipity").single() is LiveAnswer.Definition)
        assertTrue(answers(engine, "weather in johnson city").single() is LiveAnswer.Weather)
    }

    @Test
    fun theOldSwitchesLeftOffNoLongerStopThem() {
        allowWebAnswers()
        prefs.edit().putBoolean("dictionary_answers", false).putBoolean("weather_answers", false).commit()
        assertTrue(answers(engine(), "define serendipity").single() is LiveAnswer.Definition)
    }

    @Test
    fun withWebSuggestionsOrWebOffOrUnderTorNothingIsSent() {
        allowWebAnswers()
        prefs.edit().put(SettingsManager.WEATHER_HOME_LOCATION, "36.31,-82.35;Johnson City, Tennessee").commit()
        val blockers = listOf<(SharedPreferences.Editor) -> Unit>(
            { it.put(SettingsManager.SEARCH_WEB_SUGGESTIONS, false) },
            { it.put(SettingsManager.SEARCH_WEB, false) },
            { it.put(SettingsManager.SEARCH_ENGINE, "Tor Project") },
            { it.put(SettingsManager.SEARCH_ENGINE, "Tor Browser") }
        )
        for (block in blockers) {
            prefs.edit().put(SettingsManager.SEARCH_WEB_SUGGESTIONS, true).put(SettingsManager.SEARCH_WEB, true)
                .put(SettingsManager.SEARCH_ENGINE, "Google").also(block).commit()
            val engine = engine()
            assertEquals(emptyList<LiveAnswer>(), answers(engine, "define serendipity"))
            assertEquals(emptyList<LiveAnswer>(), answers(engine, "weather"))
            assertEquals(emptyList<LiveAnswer>(), answers(engine, "weather in johnson city"))
            runBlocking { assertEquals(null, engine.findPlaces("Johnson City")) }
        }
        assertEquals(emptyList<String>(), http.requests)
    }

    // ---------------------------------------------------------------------------------------------
    // Definitions
    // ---------------------------------------------------------------------------------------------

    @Test
    fun aDefinitionIsFetchedOnceAndThenComesFromTheCache() {
        allowWebAnswers()
        val engine = engine()
        val first = answers(engine, "define serendipity").single() as LiveAnswer.Definition
        assertEquals("serendipity", first.entry.word)
        assertEquals("define serendipity", first.query)
        assertEquals(listOf("https://api.dictionaryapi.dev/api/v2/entries/en/serendipity"), http.requests)

        val again = answers(engine, "serendipity meaning").single() as LiveAnswer.Definition
        assertEquals("serendipity meaning", again.query)
        assertEquals(1, http.requests.size)
    }

    @Test
    fun clearingTheCachesForgetsWhatWasKept() = runBlocking {
        allowWebAnswers()
        prefs.edit().put(SettingsManager.WEATHER_HOME_LOCATION, "36.31,-82.35;Johnson City, Tennessee").commit()
        val engine = engine()
        answers(engine, "define serendipity")
        answers(engine, "weather")
        assertEquals(2, http.requests.size)

        engine.clearCache(LiveAnswerEngine.Feature.DICTIONARY)
        engine.clearCache(LiveAnswerEngine.Feature.WEATHER)
        answers(engine, "define serendipity")
        answers(engine, "weather")
        assertEquals(4, http.requests.size)
    }

    @Test
    fun aWordWithNoDefinitionIsNotAskedForAgainWhileTyping() {
        allowWebAnswers()
        val engine = engine()
        assertEquals(emptyList<LiveAnswer>(), answers(engine, "define qwzxv"))
        assertEquals(emptyList<LiveAnswer>(), answers(engine, "define qwzxv"))
        assertEquals(1, http.requests.size)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun eachKeystrokeCancelsTheLastOnesRequest() = runTest {
        allowWebAnswers()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = engine(debounceMs = 400L, ioDispatcher = dispatcher)
        val shown = Collections.synchronizedList(mutableListOf<LiveAnswer>())
        val delivered = CompletableDeferred<Unit>()
        val queries = MutableSharedFlow<String>(extraBufferCapacity = 8)
        val collector = launch(dispatcher) {
            queries.collectLatest { query ->
                engine.answer(requireNotNull(LiveAnswerParser.parse(query)), query).collect {
                    shown += it
                    delivered.complete(Unit)
                }
            }
        }
        runCurrent()

        for (query in listOf("define s", "define se", "define ser")) {
            assertTrue(queries.tryEmit(query))
            runCurrent()
            advanceTimeBy(40L)
            runCurrent()
        }
        assertEquals(emptyList<String>(), http.requests)

        assertTrue(queries.tryEmit("define serendipity"))
        runCurrent()
        advanceTimeBy(399L)
        runCurrent()
        assertEquals(emptyList<String>(), http.requests)

        advanceTimeBy(1L)
        runCurrent()
        delivered.await()
        collector.cancelAndJoin()

        assertEquals(listOf("https://api.dictionaryapi.dev/api/v2/entries/en/serendipity"), http.requests)
        assertEquals(listOf("define serendipity"), shown.map { it.query })
    }

    // ---------------------------------------------------------------------------------------------
    // Weather
    // ---------------------------------------------------------------------------------------------

    @Test
    fun weatherAtHomeInTheLocalesUnitAndCachedForAWhile() {
        allowWebAnswers()
        prefs.edit().put(SettingsManager.WEATHER_HOME_LOCATION, "36.31,-82.35;Johnson City, Tennessee").commit()
        val engine = engine()
        val answer = answers(engine, "weather").single() as LiveAnswer.Weather
        assertEquals("Johnson City, Tennessee", answer.report.placeName)
        assertTrue("a forecast for here, whose location the card can change", answer.here)
        assertEquals(TemperatureUnit.FAHRENHEIT, answer.report.unit)
        assertEquals(ForecastDay.TODAY, answer.report.day)
        assertEquals(1, http.requests.size)
        assertTrue(http.requests.single(), http.requests.single().contains("latitude=36.31&longitude=-82.35") && "temperature_unit=fahrenheit" in http.requests.single())

        val tomorrow = answers(engine, "weather tomorrow").single() as LiveAnswer.Weather
        assertEquals(ForecastDay.TOMORROW, tomorrow.report.day)
        assertEquals(1, http.requests.size)
    }

    @Test
    fun aScaleTheQueryNamesWinsOverTheLocales() {
        allowWebAnswers()
        prefs.edit().put(SettingsManager.WEATHER_HOME_LOCATION, "36.31,-82.35;Johnson City, Tennessee").commit()
        val answer = answers(engine(), "weather in celsius").single() as LiveAnswer.Weather
        assertEquals(TemperatureUnit.CELSIUS, answer.report.unit)
        assertTrue("still the forecast for here", answer.here)
        assertFalse(http.requests.single(), "temperature_unit=fahrenheit" in http.requests.single())
    }

    @Test
    fun weatherNearMeIsTheForecastForHereAndLooksNoPlaceUp() {
        allowWebAnswers()
        prefs.edit().put(SettingsManager.WEATHER_HOME_LOCATION, "36.31,-82.35;Johnson City, Tennessee").commit()
        val answer = answers(engine(), "weather near me").single() as LiveAnswer.Weather
        assertEquals("Johnson City, Tennessee", answer.report.placeName)
        assertTrue(answer.here)
        assertTrue(http.requests.toString(), http.requests.none { it.startsWith("https://geocoding-api.open-meteo.com/") })
    }

    @Test
    fun weatherForANamedPlaceLooksThePlaceUpFirst() {
        allowWebAnswers()
        val engine = engine()
        val answer = answers(engine, "weather in Johnson City").single() as LiveAnswer.Weather
        // The most populous Johnson City, not the first listed.
        assertEquals("Johnson City, Tennessee", answer.report.placeName)
        assertFalse("a place the query named", answer.here)
        assertEquals(2, http.requests.size)
        assertTrue(http.requests[0].startsWith("https://geocoding-api.open-meteo.com/v1/search?name=johnson%20city"))

        answers(engine, "johnson city weather")
        assertEquals(2, http.requests.size)
        // A place that isn't found gets no card, and no forecast is asked for.
        assertEquals(emptyList<LiveAnswer>(), answers(engine, "weather in nowhereville"))
        assertEquals(3, http.requests.size)
    }

    @Test
    fun withNoHomeTheCardAsksWhereAndSendsNothing() {
        allowWebAnswers()
        assertEquals(listOf(LiveAnswer.WeatherNeedsLocation("weather")), answers(engine(), "weather"))
        assertEquals(emptyList<String>(), http.requests)
    }

    @Test
    fun theSetLocationWinsAndTheApproximateOneIsUsedWithoutIt() {
        allowWebAnswers()
        location.allowed = true
        prefs.edit().put(SettingsManager.WEATHER_HOME_LOCATION, "36.31,-82.35;Johnson City, Tennessee").commit()
        // Set from the weather card: it wins, even with location allowed.
        assertEquals("Johnson City, Tennessee", (answers(engine(), "weather").single() as LiveAnswer.Weather).report.placeName)
        // Cleared (or Use Approximate Location chosen): the phone's approximate location.
        prefs.edit().put(SettingsManager.WEATHER_HOME_LOCATION, "").commit()
        val here = answers(engine(), "weather").single() as LiveAnswer.Weather
        assertEquals(LiveAnswerEngine.YOUR_LOCATION, here.report.placeName)
        assertTrue(here.here)
        assertTrue(http.requests.last(), http.requests.last().contains("latitude=48.86&longitude=2.35"))
        // Neither: the card asks where.
        location.allowed = false
        assertEquals(listOf(LiveAnswer.WeatherNeedsLocation("weather")), answers(engine(), "weather"))
    }

    /** An engine whose definitions and forecasts are also kept on disk, in [dir]. */
    private fun diskEngine(dir: java.io.File) = LiveAnswerEngine(
        prefs = { prefs },
        dictionary = DictionaryRepository(http, AnswerCache(60_000, 16, DiskAnswerCache(java.io.File(dir, "dictionary"), 10)), AnswerCache(60_000, 16)),
        weather = WeatherRepository(
            http,
            AnswerCache(60_000, 16, DiskAnswerCache(java.io.File(dir, "forecast"), 10)),
            AnswerCache(60_000, 16, DiskAnswerCache(java.io.File(dir, "places"), 10))
        ),
        screenTime = { null },
        location = location,
        locale = { Locale.US },
        debounceMs = 0,
        cacheCleaner = { it.run() }
    )

    private fun filesIn(dir: java.io.File, name: String) = java.io.File(dir, name).listFiles()?.size ?: 0

    @Test
    fun theForecastForThePhonesOwnLocationIsNeverWrittenToDisk() {
        val dir = folder.newFolder("answers")
        allowWebAnswers()
        location.allowed = true
        val here = answers(diskEngine(dir), "weather").single() as LiveAnswer.Weather
        assertEquals(LiveAnswerEngine.YOUR_LOCATION, here.report.placeName)
        assertEquals("nothing about where the phone is was saved", 0, filesIn(dir, "forecast"))

        // The set location's forecast is the user's own choice of place, and is kept.
        prefs.edit().put(SettingsManager.WEATHER_HOME_LOCATION, "36.31,-82.35;Johnson City, Tennessee").commit()
        answers(diskEngine(dir), "weather")
        assertEquals(1, filesIn(dir, "forecast"))
    }

    @Test
    fun switchingWebSuggestionsOrWebOffFromAnywhereForgetsWhatWasKept() {
        val dir = folder.newFolder("answers")
        allowWebAnswers()
        prefs.edit().put(SettingsManager.WEATHER_HOME_LOCATION, "36.31,-82.35;Johnson City, Tennessee").commit()
        val engine = diskEngine(dir)
        answers(engine, "define serendipity")
        answers(engine, "weather")
        assertEquals(1, filesIn(dir, "dictionary"))
        assertEquals(1, filesIn(dir, "forecast"))

        // Not the settings page: a restore or the debug menu writes the setting directly.
        prefs.edit().put(SettingsManager.SEARCH_WEB_SUGGESTIONS, false).commit()
        assertEquals(0, filesIn(dir, "dictionary"))
        assertEquals(0, filesIn(dir, "forecast"))

        allowWebAnswers()
        answers(engine, "define serendipity")
        assertEquals("asked again, nothing was kept", 3, http.requests.size)
        assertEquals(1, filesIn(dir, "dictionary"))

        prefs.edit().put(SettingsManager.SEARCH_WEB, false).commit()
        assertEquals(0, filesIn(dir, "dictionary"))
    }

    @Test
    fun switchingWebSuggestionsOffForgetsWhatWasKeptWithoutAListenerToKeep() {
        // In the release build the separate listener that cleared the kept answers could be garbage collected, so
        // turning Web Suggestions off left definitions and forecasts on the phone until the next start.
        val dir = folder.newFolder("answers")
        allowWebAnswers()
        val engine = diskEngine(dir)
        forgetHeldListeners(engine)
        answers(engine, "define serendipity")
        assertEquals(1, filesIn(dir, "dictionary"))

        prefs.edit().put(SettingsManager.SEARCH_WEB_SUGGESTIONS, false).commit()
        assertEquals(0, filesIn(dir, "dictionary"))
    }

    @Test
    fun eachStartDropsWhatWasKeptWhileWebSuggestionsIsOff() = runBlocking {
        val dir = folder.newFolder("answers")
        allowWebAnswers()
        answers(diskEngine(dir), "define serendipity")
        assertEquals(1, filesIn(dir, "dictionary"))
        // Turned off while this engine wasn't listening (an older version, a cleared process).
        prefs.edit().putBoolean(SettingsManager.SEARCH_WEB_SUGGESTIONS.name, false).commit()
        java.io.File(dir, "dictionary").mkdirs()
        DiskAnswerCache(java.io.File(dir, "dictionary"), 10).write("en:serendipity", "{}", System.currentTimeMillis())
        diskEngine(dir).syncCaches()
        assertEquals(0, filesIn(dir, "dictionary"))
    }

    // ---------------------------------------------------------------------------------------------
    // Translation
    // ---------------------------------------------------------------------------------------------

    @Test
    fun aTranslationIsHandedToGoogleTranslateAtOnceAndSendsNothing() {
        // Debounce left on: the card needs nothing fetched, so it doesn't wait for typing to pause.
        val answer = answers(engine(debounceMs = 60_000), "translate hello to spanish").single()
        assertEquals(LiveAnswer.Translation("translate hello to spanish", "hello", null, "es"), answer)
        assertEquals(emptyList<String>(), http.requests)
    }

    @Test
    fun aTranslationWithoutATargetIsIntoThePhonesLanguage() {
        val answer = answers(engine(), "translate bonjour tout le monde").single() as LiveAnswer.Translation
        assertEquals("en", answer.target)
        assertEquals(null, answer.source)
    }

    @Test
    fun aNamedSourceIsKept() {
        val answer = answers(engine(), "translate gato from spanish to english").single() as LiveAnswer.Translation
        assertEquals("es", answer.source)
        assertEquals("en", answer.target)
    }

    // ---------------------------------------------------------------------------------------------
    // Screen time
    // ---------------------------------------------------------------------------------------------

    @Test
    fun screenTimeIsReadOnThePhone() {
        assertEquals(listOf(LiveAnswer.ScreenTime("screen time", null)), answers(engine(), "screen time"))
        screenTime = ScreenTimeReport(60_000, listOf(ScreenTimeApp("maps", "Maps", 60_000)))
        assertEquals(listOf(LiveAnswer.ScreenTime("screen time", screenTime)), answers(engine(), "screen time"))
        assertEquals(emptyList<String>(), http.requests)
    }

    /**
     * The next keystroke cancels a definition being fetched, and that ends the request at once rather than at its
     * timeout. The stand-in blocks the way a socket read does, ignoring interrupts, until its call is cancelled; the
     * cancelled lookup isn't remembered as "not found".
     */
    @Test(timeout = 15_000)
    fun aKeystrokeEndsTheRequestInFlight() {
        allowWebAnswers()
        val reached = java.util.concurrent.CountDownLatch(1)
        val released = java.util.concurrent.CountDownLatch(1)
        val blocking = HttpsGet { _, _, call ->
            call.onCancel { released.countDown() }
            reached.countDown()
            while (!call.isCancelled) java.util.concurrent.locks.LockSupport.parkNanos(1_000_000)
            null
        }
        val dictionary = DictionaryRepository(blocking, AnswerCache(60_000, 16), AnswerCache(60_000, 16))
        val engine = LiveAnswerEngine(
            prefs = { prefs },
            dictionary = dictionary,
            weather = WeatherRepository(blocking, AnswerCache(60_000, 16), AnswerCache(60_000, 16)),
            screenTime = { null },
            location = location,
            locale = { Locale.US },
            debounceMs = 0
        )
        runBlocking {
            val job = launch(kotlinx.coroutines.Dispatchers.Default) {
                engine.answer(requireNotNull(LiveAnswerParser.parse("define serendipity")), "define serendipity").toList()
            }
            assertTrue("the request never went out", reached.await(5, java.util.concurrent.TimeUnit.SECONDS))
            job.cancel()
            assertTrue("cancelling didn't end the request", released.await(5, java.util.concurrent.TimeUnit.SECONDS))
            job.join()
        }
        assertFalse("a cancelled lookup isn't a miss", dictionary.recentlyMissed("serendipity"))
    }

    @Test
    fun dictionaryCaches404MissesOnlyAndNeverCachesTransientErrors() {
        allowWebAnswers()
        val seen = Collections.synchronizedList(mutableListOf<String>())
        var serendipityAttempts = 0
        val flakyHttp = object : HttpsGet {
            override fun get(url: String, maxBytes: Int, call: HttpsCall): ByteArray? =
                (getWithStatus(url, maxBytes, call) as? HttpsGetResult.Ok)?.body

            override fun getWithStatus(url: String, maxBytes: Int, call: HttpsCall): HttpsGetResult {
                seen += url
                return when {
                    url.endsWith("/en/serendipity") -> {
                        serendipityAttempts++
                        if (serendipityAttempts == 1) HttpsGetResult.Error
                        else HttpsGetResult.Ok(fixture("dictionary_serendipity.json").toByteArray())
                    }
                    url.endsWith("/en/qwzxv") -> HttpsGetResult.NotFound
                    else -> HttpsGetResult.Error
                }
            }
        }
        val dictionary = DictionaryRepository(flakyHttp, AnswerCache(60_000, 16), AnswerCache(60_000, 16))
        val engine = LiveAnswerEngine(
            prefs = { prefs },
            dictionary = dictionary,
            weather = WeatherRepository(flakyHttp, AnswerCache(60_000, 16), AnswerCache(60_000, 16)),
            screenTime = { null },
            location = location,
            locale = { Locale.US },
            debounceMs = 0
        )

        // First attempt hits transient 503/network Error: must NOT poison miss cache.
        assertEquals(emptyList<LiveAnswer>(), answers(engine, "define serendipity"))
        assertFalse(dictionary.recentlyMissed("serendipity"))
        // Retry immediately succeeds.
        val recovered = answers(engine, "define serendipity").single() as LiveAnswer.Definition
        assertEquals("serendipity", recovered.entry.word)
        assertEquals(2, serendipityAttempts)

        // Genuine 404 IS cached as a negative miss so typing doesn't hammer the endpoint.
        assertEquals(emptyList<LiveAnswer>(), answers(engine, "define qwzxv"))
        assertTrue(dictionary.recentlyMissed("qwzxv"))
        assertEquals(emptyList<LiveAnswer>(), answers(engine, "define qwzxv"))
        assertEquals(1, seen.count { it.endsWith("/en/qwzxv") })
    }

    @Test
    fun weatherGeocodingSelectsExactCityCommaQualifierAndStripsUnitSuffix() {
        allowWebAnswers()
        val seen = Collections.synchronizedList(mutableListOf<String>())
        val geoHttp = HttpsGet { url, _, _ ->
            seen += url
            when {
                url.startsWith("https://geocoding-api.open-meteo.com/v1/search?name=york&") -> """
                    {"results":[
                      {"name":"New York","admin1":"New York","country":"United States","country_code":"US","latitude":40.71,"longitude":-74.01,"population":8804190},
                      {"name":"York","admin1":"England","country":"United Kingdom","country_code":"GB","latitude":53.96,"longitude":-1.08,"population":153717}
                    ]}
                """.trimIndent().toByteArray()
                url.startsWith("https://geocoding-api.open-meteo.com/v1/search?name=portland&") -> """
                    {"results":[
                      {"name":"Portland","admin1":"Oregon","country":"United States","country_code":"US","latitude":45.52,"longitude":-122.68,"population":652503},
                      {"name":"Portland","admin1":"Maine","country":"United States","country_code":"US","latitude":43.66,"longitude":-70.26,"population":68408}
                    ]}
                """.trimIndent().toByteArray()
                url.startsWith("https://geocoding-api.open-meteo.com/v1/search?name=tokyo&") -> """
                    {"results":[
                      {"name":"Tokyo","admin1":"Tokyo","country":"Japan","country_code":"JP","latitude":35.68,"longitude":139.69,"population":13960000}
                    ]}
                """.trimIndent().toByteArray()
                url.startsWith("https://api.open-meteo.com/") -> fixture("openmeteo_forecast_johnson_city.json").toByteArray()
                else -> null
            }
        }
        val engine = LiveAnswerEngine(
            prefs = { prefs },
            dictionary = DictionaryRepository(geoHttp, AnswerCache(60_000, 16), AnswerCache(60_000, 16)),
            weather = WeatherRepository(geoHttp, AnswerCache(60_000, 16), AnswerCache(60_000, 16)),
            screenTime = { null },
            location = location,
            locale = { Locale.US },
            debounceMs = 0
        )

        val york = answers(engine, "weather in york").single() as LiveAnswer.Weather
        assertEquals("York, England", york.report.placeName)

        val portland = answers(engine, "weather in portland, maine").single() as LiveAnswer.Weather
        assertEquals("Portland, Maine", portland.report.placeName)

        val tokyo = answers(engine, "weather tokyo in c").single() as LiveAnswer.Weather
        assertEquals("Tokyo", tokyo.report.placeName)
        assertEquals(TemperatureUnit.CELSIUS, tokyo.report.unit)
        assertTrue(seen.any { it.startsWith("https://geocoding-api.open-meteo.com/v1/search?name=tokyo&") })
        assertTrue(seen.none { "in%20c" in it.lowercase(Locale.ROOT) })
    }

    @Test(timeout = 15_000)
    fun turningWebSuggestionsOffCancelsInFlightRequestImmediately() {
        allowWebAnswers()
        val reached = java.util.concurrent.CountDownLatch(1)
        val released = java.util.concurrent.CountDownLatch(1)
        val blocking = object : HttpsGet {
            override fun get(url: String, maxBytes: Int, call: HttpsCall): ByteArray? = null
            override fun getWithStatus(url: String, maxBytes: Int, call: HttpsCall): HttpsGetResult {
                call.onCancel { released.countDown() }
                reached.countDown()
                while (!call.isCancelled) java.util.concurrent.locks.LockSupport.parkNanos(1_000_000)
                return HttpsGetResult.Error
            }
        }
        val engine = LiveAnswerEngine(
            prefs = { prefs },
            dictionary = DictionaryRepository(blocking, AnswerCache(60_000, 16), AnswerCache(60_000, 16)),
            weather = WeatherRepository(blocking, AnswerCache(60_000, 16), AnswerCache(60_000, 16)),
            screenTime = { null },
            location = location,
            locale = { Locale.US },
            debounceMs = 0,
            cacheCleaner = { it.run() }
        )
        runBlocking {
            val job = launch(kotlinx.coroutines.Dispatchers.Default) {
                runCatching {
                    engine.answer(requireNotNull(LiveAnswerParser.parse("define serendipity")), "define serendipity").toList()
                }
            }
            assertTrue("the request never went out", reached.await(5, java.util.concurrent.TimeUnit.SECONDS))
            prefs.edit().put(SettingsManager.SEARCH_WEB_SUGGESTIONS, false).commit()
            assertTrue("clear() didn't abort the in-flight request", released.await(5, java.util.concurrent.TimeUnit.SECONDS))
            job.join()
        }
    }
}
