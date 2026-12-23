package com.pixel.intelligentsearch.core.data

import android.util.LruCache
import com.pixel.intelligentsearch.core.net.HttpsCall
import com.pixel.intelligentsearch.core.net.HttpsClient
import com.pixel.intelligentsearch.core.net.HttpsGet
import com.pixel.intelligentsearch.core.net.withHttpsCall
import com.pixel.intelligentsearch.core.util.KeyedSingleFlight
import kotlinx.coroutines.CancellationException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

object WebSearchProvider {
    private data class FlightKey(
        val engine: String,
        val normalizedQuery: String,
        val customUrl: String,
        val localeTag: String
    )

    private val suggestionCache = LruCache<String, List<WebSuggestion>>(128)
    private val clientsByTimeout = ConcurrentHashMap<Int, HttpsClient>()
    private val inFlight = KeyedSingleFlight<FlightKey, List<WebSuggestion>>()

    /** The longest suggestion answer read; real ones are a few KB. */
    private const val MAX_RESPONSE_BYTES = 64 * 1024

    /**
     * Opens the connection for each request in tests (a local server), in place of the engine's address; null in the
     * app. The request still goes through the app's [HttpsClient].
     */
    @androidx.annotation.VisibleForTesting
    internal var openForTests: ((URL) -> HttpURLConnection?)? = null

    /** Drops every cached suggestion and cancels shared in-flight requests (e.g. on locale change). */
    fun clearCache() {
        suggestionCache.evictAll()
        inFlight.clear()
    }

    /** Drops every cached suggestion, so a test starts from an empty cache. */
    @androidx.annotation.VisibleForTesting
    internal fun clearCacheForTests() {
        clearCache()
    }

    private fun localeTag(): String = Locale.getDefault().toLanguageTag().ifBlank { "en" }

    private fun cacheKey(engine: String, normalized: String, localeTag: String = localeTag()): String =
        "$localeTag:$engine:$normalized"

    private fun suggestsFor(engine: String) = com.pixel.intelligentsearch.core.security.NetworkPolicy.engineSuggests(engine)

    fun getCachedSuggestions(query: String, engine: String = "Google"): List<WebSuggestion>? {
        val trimmed = query.trim().lowercase(Locale.ROOT)
        if (trimmed.isBlank() || !suggestsFor(engine)) return null
        return suggestionCache.get(cacheKey(engine, trimmed))
    }

    /**
     * The address suggestions for [encodedQuery] come from. Google is asked the way its own mobile search page asks
     * (`client=mobile-gws-wiz-hp`), which is the answer that carries entity names, descriptions and thumbnails and
     * marks the completion bold; `client=chrome` sends bare strings only. `hl` is the phone's language, as Google's
     * page sends it.
     */
    internal fun suggestUrl(engine: String, encodedQuery: String, locale: Locale = Locale.getDefault()): String = when (engine) {
        "DuckDuckGo" -> "https://duckduckgo.com/ac/?q=$encodedQuery&type=list"
        "Bing" -> "https://api.bing.com/osjson.aspx?query=$encodedQuery"
        else -> {
            val hl = URLEncoder.encode(locale.toLanguageTag().ifBlank { "en" }, "UTF-8")
            "https://suggestqueries.google.com/complete/search?client=mobile-gws-wiz-hp&xssi=t&hl=$hl&q=$encodedQuery"
        }
    }

    /**
     * Fetches suggestions for [query], blocking, over the app's [HttpsClient]: https only, redirects refused, nothing
     * cached, the answer capped at [MAX_RESPONSE_BYTES], and the same User-Agent from every phone. Each connect or
     * read may take [timeoutMs], the whole request three times that. Cancelling [call] from another thread ends it at
     * once.
     */
    fun getWebSuggestionsSync(
        query: String,
        engine: String = "Google",
        timeoutMs: Int = 600,
        call: HttpsCall = HttpsCall()
    ): List<WebSuggestion> {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return emptyList()
        if (!suggestsFor(engine)) return emptyList()

        val tag = localeTag()
        val cacheKey = cacheKey(engine, trimmed.lowercase(Locale.ROOT), tag)
        suggestionCache.get(cacheKey)?.let { return it }

        val encodedQuery = URLEncoder.encode(trimmed, "UTF-8")
        val body = http(timeoutMs).get(suggestUrl(engine, encodedQuery), MAX_RESPONSE_BYTES, call)
        val suggestions = body?.let { runCatching { WebSuggestionParser.parse(it.toString(Charsets.UTF_8)) }.getOrNull() }.orEmpty()

        if (suggestions.isNotEmpty()) {
            suggestionCache.put(cacheKey, suggestions)
        }
        return suggestions
    }

    private fun http(timeoutMs: Int): HttpsGet {
        val open = openForTests
        if (open == null) {
            return clientsByTimeout.computeIfAbsent(timeoutMs) { t ->
                HttpsClient(t, t * 3L, HttpsClient.ACCEPT_JSON, reuseConnections = true)
            }
        }
        return HttpsClient(timeoutMs, timeoutMs * 3L, open, System::nanoTime, HttpsClient.ACCEPT_JSON, reuseConnections = true)
    }

    suspend fun getWebSuggestions(
        query: String,
        engine: String = "Google",
        timeoutMs: Int = 800,
        customUrl: String = ""
    ): List<WebSuggestion> {
        val trimmed = query.trim()
        if (trimmed.isBlank() || !suggestsFor(engine)) return emptyList()
        val normalized = trimmed.lowercase(Locale.ROOT)
        val tag = localeTag()
        suggestionCache.get(cacheKey(engine, normalized, tag))?.let { return it }
        val key = FlightKey(engine = engine, normalizedQuery = normalized, customUrl = customUrl, localeTag = tag)
        // A blocking socket read ignores thread interrupts, so cancelling the last waiting caller closes the
        // connection immediately ([withHttpsCall]) while concurrent callers for the same query share one socket.
        return inFlight.run(key) {
            withHttpsCall { call -> getWebSuggestionsSync(trimmed, engine, timeoutMs, call) }
        }
    }
}
