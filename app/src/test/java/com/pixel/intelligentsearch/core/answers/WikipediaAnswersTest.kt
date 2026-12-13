package com.pixel.intelligentsearch.core.answers

import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.put
import com.pixel.intelligentsearch.core.net.HttpsCall
import com.pixel.intelligentsearch.core.net.HttpsGet
import com.pixel.intelligentsearch.core.net.HttpsGetResult
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.Collections
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
class WikipediaAnswersTest {

    @get:Rule val folder = TemporaryFolder()

    private lateinit var prefs: SharedPreferences

    private val einsteinJson = """
        {
          "type": "standard",
          "title": "Albert Einstein",
          "description": "German-born theoretical physicist (1879–1955)",
          "extract": "Dr. Albert Einstein was a German-born theoretical physicist who developed the theory of relativity. He also made key contributions to quantum mechanics in the U.S. and Europe. His formula E = mc2 is among the most famous equations in physics. He received the 1921 Nobel Prize in Physics.",
          "content_urls": {
            "desktop": {
              "page": "https://en.wikipedia.org/wiki/Albert_Einstein"
            },
            "mobile": {
              "page": "https://en.m.wikipedia.org/wiki/Albert_Einstein"
            }
          }
        }
    """.trimIndent()

    private val disambiguationJson = """
        {
          "type": "disambiguation",
          "title": "Mercury",
          "extract": "Mercury may refer to:"
        }
    """.trimIndent()

    private val untrustedUrlJson = """
        {
          "type": "standard",
          "title": "Kotlin",
          "extract": "Kotlin is a cross-platform, statically typed general-purpose programming language.",
          "content_urls": {
            "desktop": {
              "page": "https://evil.example/wiki/Kotlin"
            }
          }
        }
    """.trimIndent()

    @Before
    fun setUp() {
        prefs = ApplicationProvider.getApplicationContext<Context>()
            .getSharedPreferences(SettingsManager.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
    }

    private fun allowWebAnswers() {
        prefs.edit()
            .put(SettingsManager.SEARCH_WEB, true)
            .put(SettingsManager.SEARCH_WEB_SUGGESTIONS, true)
            .commit()
    }

    private fun answers(engine: LiveAnswerEngine, query: String): List<LiveAnswer> = runBlocking {
        engine.answer(requireNotNull(LiveAnswerParser.parse(query)), query).toList()
    }

    @Test
    fun parsesStandardSummaryWithConciseExtractAndCanonicalUrl() {
        val summary = requireNotNull(WikipediaResponseParser.parse(einsteinJson))
        assertEquals("Albert Einstein", summary.title)
        assertEquals("German-born theoretical physicist (1879–1955)", summary.description)
        assertEquals("https://en.wikipedia.org/wiki/Albert_Einstein", summary.url)
        // Keeps abbreviations intact and trims the 4th sentence to stay concise (<= 3 sentences).
        assertTrue(summary.extract.startsWith("Dr. Albert Einstein"))
        assertTrue(summary.extract.contains("in the U.S. and Europe."))
        assertFalse(summary.extract.contains("1921 Nobel Prize"))
    }

    @Test
    fun rejectsDisambiguationMalformedAndUntrustedUrls() {
        assertNull(WikipediaResponseParser.parse(disambiguationJson))
        assertNull(WikipediaResponseParser.parse("{}"))
        assertNull(WikipediaResponseParser.parse("<html>error</html>"))

        val kotlin = requireNotNull(WikipediaResponseParser.parse(untrustedUrlJson))
        assertEquals("https://en.wikipedia.org/wiki/Kotlin", kotlin.url)
    }

    @Test
    fun urlForEncodesWikipediaTitlesCleanly() {
        assertEquals(
            "https://en.wikipedia.org/api/rest_v1/page/summary/Albert_Einstein",
            WikipediaResponseParser.urlFor("Albert Einstein")
        )
        assertEquals(
            "https://en.wikipedia.org/api/rest_v1/page/summary/Photosynthesis",
            WikipediaResponseParser.urlFor("photosynthesis")
        )
        assertEquals(
            "https://en.wikipedia.org/api/rest_v1/page/summary/C%2B%2B",
            WikipediaResponseParser.urlFor("C++")
        )
    }

    @Test
    fun wikipediaCachesResultsAnd404MissesOnlyNotTransientErrors() {
        allowWebAnswers()
        val requests = Collections.synchronizedList(mutableListOf<String>())
        var einsteinAttempts = 0
        val http = object : HttpsGet {
            override fun get(url: String, maxBytes: Int, call: HttpsCall): ByteArray? =
                (getWithStatus(url, maxBytes, call) as? HttpsGetResult.Ok)?.body

            override fun getWithStatus(url: String, maxBytes: Int, call: HttpsCall): HttpsGetResult {
                requests += url
                return when {
                    url.endsWith("/Albert_Einstein") -> {
                        einsteinAttempts++
                        if (einsteinAttempts == 1) HttpsGetResult.Error
                        else HttpsGetResult.Ok(einsteinJson.toByteArray())
                    }
                    url.endsWith("/Nonexistent_xyz_topic") -> HttpsGetResult.NotFound
                    else -> HttpsGetResult.Error
                }
            }
        }
        val wikiRepo = WikipediaRepository(http, AnswerCache(60_000, 16), AnswerCache(60_000, 16))
        val engine = LiveAnswerEngine(
            prefs = { prefs },
            dictionary = DictionaryRepository(http, AnswerCache(60_000, 16), AnswerCache(60_000, 16)),
            weather = WeatherRepository(http, AnswerCache(60_000, 16), AnswerCache(60_000, 16)),
            screenTime = { null },
            location = object : DeviceLocation {
                override fun permitted() = false
                override suspend fun approximate() = null
            },
            locale = { Locale.US },
            debounceMs = 0L,
            wikipedia = wikiRepo
        )

        // Transient 503/Error must NOT cache a miss.
        assertEquals(emptyList<LiveAnswer>(), answers(engine, "who is Albert Einstein"))
        assertFalse(wikiRepo.recentlyMissed("Albert Einstein"))

        // Second attempt succeeds and caches the summary.
        val answer = answers(engine, "who is Albert Einstein").single() as LiveAnswer.Wikipedia
        assertEquals("Albert Einstein", answer.summary.title)
        assertEquals("https://en.wikipedia.org/wiki/Albert_Einstein", answer.summary.url)
        assertEquals(2, einsteinAttempts)

        // Third query hits cache with zero extra requests.
        val cached = answers(engine, "wiki Albert Einstein").single() as LiveAnswer.Wikipedia
        assertEquals("Albert Einstein", cached.summary.title)
        assertEquals(2, einsteinAttempts)

        // Genuine HTTP 404 IS cached as a negative miss.
        assertEquals(emptyList<LiveAnswer>(), answers(engine, "wiki nonexistent xyz topic"))
        assertTrue(wikiRepo.recentlyMissed("nonexistent xyz topic"))
        assertEquals(emptyList<LiveAnswer>(), answers(engine, "wiki nonexistent xyz topic"))
        assertEquals(1, requests.count { it.endsWith("/Nonexistent_xyz_topic") })
    }

    @Test
    fun wikipediaIsStrictlyBlockedUnderTorWebOffAndWebSuggestionsOff() {
        val requests = Collections.synchronizedList(mutableListOf<String>())
        val http = object : HttpsGet {
            override fun get(url: String, maxBytes: Int, call: HttpsCall): ByteArray? =
                (getWithStatus(url, maxBytes, call) as? HttpsGetResult.Ok)?.body

            override fun getWithStatus(url: String, maxBytes: Int, call: HttpsCall): HttpsGetResult {
                requests += url
                return HttpsGetResult.Ok(einsteinJson.toByteArray())
            }
        }
        val blockers = listOf<(SharedPreferences.Editor) -> Unit>(
            { it.put(SettingsManager.SEARCH_WEB_SUGGESTIONS, false) },
            { it.put(SettingsManager.SEARCH_WEB, false) },
            { it.put(SettingsManager.SEARCH_ENGINE, "Tor Project") },
            { it.put(SettingsManager.SEARCH_ENGINE, "Tor Browser") }
        )
        for (block in blockers) {
            prefs.edit()
                .put(SettingsManager.SEARCH_WEB, true)
                .put(SettingsManager.SEARCH_WEB_SUGGESTIONS, true)
                .put(SettingsManager.SEARCH_ENGINE, "Google")
                .also(block)
                .commit()
            val engine = LiveAnswerEngine(
                prefs = { prefs },
                dictionary = DictionaryRepository(http, AnswerCache(60_000, 16), AnswerCache(60_000, 16)),
                weather = WeatherRepository(http, AnswerCache(60_000, 16), AnswerCache(60_000, 16)),
                screenTime = { null },
                location = object : DeviceLocation {
                    override fun permitted() = false
                    override suspend fun approximate() = null
                },
                locale = { Locale.US },
                debounceMs = 0L,
                wikipedia = WikipediaRepository(http, AnswerCache(60_000, 16), AnswerCache(60_000, 16))
            )
            assertEquals(emptyList<LiveAnswer>(), answers(engine, "who is Albert Einstein"))
            assertEquals(emptyList<LiveAnswer>(), answers(engine, "what is photosynthesis"))
            assertEquals(emptyList<LiveAnswer>(), answers(engine, "wiki kotlin"))
        }
        assertEquals(emptyList<String>(), requests)
    }

    @Test
    fun switchingWebSuggestionsOffClearsWikipediaDiskCache() {
        allowWebAnswers()
        val dir = folder.newFolder("wiki_cache")
        val http = object : HttpsGet {
            override fun get(url: String, maxBytes: Int, call: HttpsCall): ByteArray? =
                (getWithStatus(url, maxBytes, call) as? HttpsGetResult.Ok)?.body

            override fun getWithStatus(url: String, maxBytes: Int, call: HttpsCall): HttpsGetResult =
                HttpsGetResult.Ok(einsteinJson.toByteArray())
        }
        val engine = LiveAnswerEngine(
            prefs = { prefs },
            dictionary = DictionaryRepository(http, AnswerCache(60_000, 16), AnswerCache(60_000, 16)),
            weather = WeatherRepository(http, AnswerCache(60_000, 16), AnswerCache(60_000, 16)),
            screenTime = { null },
            location = object : DeviceLocation {
                override fun permitted() = false
                override suspend fun approximate() = null
            },
            locale = { Locale.US },
            debounceMs = 0L,
            cacheCleaner = { it.run() },
            wikipedia = WikipediaRepository(http, AnswerCache(60_000, 16, DiskAnswerCache(dir, 10)), AnswerCache(60_000, 16))
        )

        assertTrue(answers(engine, "who is Albert Einstein").single() is LiveAnswer.Wikipedia)
        assertEquals(1, File(dir.absolutePath).listFiles()?.size ?: 0)

        prefs.edit().put(SettingsManager.SEARCH_WEB_SUGGESTIONS, false).commit()
        assertEquals(0, File(dir.absolutePath).listFiles()?.size ?: 0)
    }
}
