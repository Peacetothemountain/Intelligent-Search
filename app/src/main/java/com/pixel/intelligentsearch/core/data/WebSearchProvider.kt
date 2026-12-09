package com.pixel.intelligentsearch.core.data

import android.util.LruCache
import com.pixel.intelligentsearch.core.net.HttpsCall
import com.pixel.intelligentsearch.core.net.HttpsClient
import com.pixel.intelligentsearch.core.net.HttpsGet
import com.pixel.intelligentsearch.core.net.withHttpsCall
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

object WebSearchProvider {
    private data class FlightKey(
        val engine: String,
        val normalizedQuery: String,
        val customUrl: String
    )

    private class SingleFlight<K, V> {
        private class Flight<V>(
            val result: CompletableDeferred<V>,
            val job: Job,
            var waiters: Int = 0,
            var finished: Boolean = false
        )

        private val lock = Any()
        private val active = HashMap<K, Flight<V>>()
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        suspend fun run(key: K, block: suspend () -> V): V {
            currentCoroutineContext().ensureActive()
            val flight: Flight<V>
            var startJob: Job? = null
            synchronized(lock) {
                val existing = active[key]
                if (existing != null && !existing.finished && !existing.job.isCancelled && !existing.job.isCompleted) {
                    existing.waiters++
                    flight = existing
                } else {
                    val deferred = CompletableDeferred<V>()
                    lateinit var created: Flight<V>
                    val job = scope.launch(start = CoroutineStart.LAZY) {
                        try {
                            val value = block()
                            synchronized(lock) {
                                created.finished = true
                                if (active[key] === created) active.remove(key)
                            }
                            deferred.complete(value)
                        } catch (e: CancellationException) {
                            synchronized(lock) {
                                created.finished = true
                                if (active[key] === created) active.remove(key)
                            }
                            deferred.cancel(e)
                            throw e
                        } catch (t: Throwable) {
                            synchronized(lock) {
                                created.finished = true
                                if (active[key] === created) active.remove(key)
                            }
                            deferred.completeExceptionally(t)
                        }
                    }
                    created = Flight(deferred, job, waiters = 1)
                    active[key] = created
                    flight = created
                    startJob = job
                }
            }
            startJob?.start()
            return try {
                flight.result.await()
            } catch (e: CancellationException) {
                var cancelFlight: Job? = null
                synchronized(lock) {
                    flight.waiters--
                    if (!flight.finished && flight.waiters <= 0) {
                        if (active[key] === flight) active.remove(key)
                        cancelFlight = flight.job
                    }
                }
                cancelFlight?.cancel()
                throw e
            }
        }

        fun clear() {
            synchronized(lock) {
                active.clear()
            }
        }
    }

    private val suggestionCache = LruCache<String, List<WebSuggestion>>(128)
    private val clientsByTimeout = ConcurrentHashMap<Int, HttpsClient>()
    private val inFlight = SingleFlight<FlightKey, List<WebSuggestion>>()

    /** The longest suggestion answer read; real ones are a few KB. */
    private const val MAX_RESPONSE_BYTES = 64 * 1024

    /**
     * Opens the connection for each request in tests (a local server), in place of the engine's address; null in the
     * app. The request still goes through the app's [HttpsClient].
     */
    @androidx.annotation.VisibleForTesting
    internal var openForTests: ((URL) -> HttpURLConnection?)? = null

    /** Drops every cached suggestion, so a test starts from an empty cache. */
    @androidx.annotation.VisibleForTesting
    internal fun clearCacheForTests() {
        suggestionCache.evictAll()
        inFlight.clear()
    }

    private fun suggestsFor(engine: String) = com.pixel.intelligentsearch.core.security.NetworkPolicy.engineSuggests(engine)

    fun getCachedSuggestions(query: String, engine: String = "Google"): List<WebSuggestion>? {
        val trimmed = query.trim().lowercase(Locale.ROOT)
        if (trimmed.isBlank() || !suggestsFor(engine)) return null
        return suggestionCache.get("$engine:$trimmed")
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

        val cacheKey = "$engine:${trimmed.lowercase(Locale.ROOT)}"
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
        suggestionCache.get("$engine:$normalized")?.let { return it }
        val key = FlightKey(engine = engine, normalizedQuery = normalized, customUrl = customUrl)
        // A blocking socket read ignores thread interrupts, so cancelling the last waiting caller closes the
        // connection immediately ([withHttpsCall]) while concurrent callers for the same query share one socket.
        return inFlight.run(key) {
            withHttpsCall { call -> getWebSuggestionsSync(trimmed, engine, timeoutMs, call) }
        }
    }
}
