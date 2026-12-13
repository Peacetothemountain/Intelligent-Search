package com.pixel.intelligentsearch.core.bangs

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.core.data.SettingsManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Locale

/** Which bang a query with more than one, or with a tab after it, calls, and what that bang searches for. */
@RunWith(RobolectricTestRunner::class)
class BangWordsTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val bangs = SearchBangManager(context, SettingsManager(context))

    @Test
    fun theBangTypedFirstWinsAndASecondIsDropped() {
        // Google is listed before YouTube, which used to make the trailing "!g" win with "!yt cats" as its query.
        val parsed = bangs.parseBangQuery("!yt cats !g")!!
        assertEquals("!yt", parsed.bang.prefix)
        assertEquals("cats", parsed.extractedQuery)

        val trailing = bangs.parseBangQuery("cats !yt !g")!!
        assertEquals("!g", trailing.bang.prefix)
        assertEquals("cats", trailing.extractedQuery)
    }

    @Test
    fun aTabOrSeveralSpacesEndTheBangAsASpaceDoes() {
        val tabbed = bangs.parseBangQuery("!g\tcats")!!
        assertEquals("!g", tabbed.bang.prefix)
        assertEquals("cats", tabbed.extractedQuery)
        assertEquals("cats", bangs.parseBangQuery("!g   cats")!!.extractedQuery)
        assertEquals("!yt", bangs.parseBangQuery("cats\t!yt")!!.bang.prefix)
    }

    @Test
    fun theQueryKeepsItsOwnWordsAndPunctuation() {
        assertEquals("a  b!", bangs.parseBangQuery("!g a  b!")!!.extractedQuery)
        assertEquals("", bangs.parseBangQuery("!g")!!.extractedQuery)
        // An exclamation mark inside a word, or a bang that isn't one, calls nothing.
        assertNull(bangs.parseBangQuery("wow!g cats"))
        assertNull(bangs.parseBangQuery("!notabang cats"))
    }

    @Test
    fun turkishLocalePreservesAsciiBangParsingAndSuggestions() {
        val previous = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag("tr-TR"))
        try {
            val gemini = bangs.parseBangQuery("!GEMINI explain relativity")
            assertNotNull("Expected !GEMINI to match under tr-TR locale", gemini)
            assertEquals("Gemini", gemini!!.bang.name)
            assertEquals("explain relativity", gemini.extractedQuery)

            val copilot = bangs.parseBangQuery("kotlin tips !COPILOT")
            assertNotNull("Expected trailing !COPILOT to match under tr-TR locale", copilot)
            assertEquals("Copilot", copilot!!.bang.name)
            assertEquals("kotlin tips", copilot.extractedQuery)

            assertTrue(
                "Expected Wikipedia suggestion for !WI under tr-TR locale",
                bangs.getBangSuggestions("!WI").any { it.name == "Wikipedia" }
            )
            assertTrue(
                "Expected Gemini suggestion for !GEMI under tr-TR locale",
                bangs.getBangSuggestions("!GEMI").any { it.name == "Gemini" }
            )

            val imdb = SearchBang(
                prefix = "!IMDb",
                name = "IMDb",
                urlTemplate = "https://www.imdb.com/find?q=%s"
            )
            assertEquals("!imdb", imdb.displayPrefix)
            runBlocking { bangs.saveBang(imdb) }

            val parsedCustom = bangs.parseBangQuery("!IMDB inception")
            assertNotNull("Expected custom !IMDb bang to parse under tr-TR locale", parsedCustom)
            assertEquals("IMDb", parsedCustom!!.bang.name)
            assertEquals("inception", parsedCustom.extractedQuery)
            assertTrue(
                "Expected IMDb suggestion for !IM under tr-TR locale",
                bangs.getBangSuggestions("!IM").any { it.name == "IMDb" }
            )
        } finally {
            Locale.setDefault(previous)
        }
    }
}
