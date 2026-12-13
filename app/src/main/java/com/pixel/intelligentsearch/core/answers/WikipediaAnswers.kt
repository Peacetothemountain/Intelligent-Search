package com.pixel.intelligentsearch.core.answers

import androidx.compose.runtime.Immutable
import com.pixel.intelligentsearch.core.net.HttpsGet
import com.pixel.intelligentsearch.core.net.HttpsGetResult
import com.pixel.intelligentsearch.core.net.fetchWithStatus
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.URI
import java.net.URLEncoder
import java.util.Locale

/** A concise Wikipedia article summary for instant knowledge answers. */
@Immutable
data class WikipediaSummary(
    val title: String,
    val extract: String,
    val url: String,
    val description: String? = null
)

@Serializable
private data class WikipediaSummaryDto(
    val type: String? = null,
    val title: String? = null,
    val description: String? = null,
    val extract: String? = null,
    @SerialName("content_urls") val contentUrls: WikipediaContentUrlsDto? = null
)

@Serializable
private data class WikipediaContentUrlsDto(
    val desktop: WikipediaUrlVariantDto? = null,
    val mobile: WikipediaUrlVariantDto? = null
)

@Serializable
private data class WikipediaUrlVariantDto(
    val page: String? = null
)

/**
 * Parses Wikipedia REST v1 page summary responses (`https://en.wikipedia.org/api/rest_v1/page/summary/<title>`).
 * Rejects disambiguation stubs, error payloads, and non-Wikipedia URLs.
 */
object WikipediaResponseParser {
    const val MAX_BYTES = 128 * 1024
    private const val MAX_EXTRACT_SENTENCES = 3
    private const val MAX_EXTRACT_CHARS = 360
    private val WHITESPACE = Regex("\\s+")

    private val ABBREVIATIONS = setOf(
        "dr", "mr", "mrs", "ms", "prof", "st", "jr", "sr", "inc", "ltd", "corp", "no", "vs", "etc",
        "ca", "approx", "fig", "vol", "ed", "rev", "gen", "col", "lt", "sgt", "gov", "sen", "rep", "pres"
    )

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    fun parse(body: String): WikipediaSummary? = try {
        val dto = json.decodeFromString(WikipediaSummaryDto.serializer(), body)
        val type = dto.type?.trim()?.lowercase(Locale.ROOT)
        if (type != null && type != "standard") return null
        val title = dto.title?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val rawExtract = dto.extract?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val extract = conciseExtract(rawExtract).takeIf { it.isNotEmpty() } ?: return null
        val description = dto.description?.trim()?.takeIf { it.isNotEmpty() }
        val url = canonicalUrl(dto.contentUrls?.desktop?.page)
            ?: canonicalUrl(dto.contentUrls?.mobile?.page)
            ?: pageUrlFor(title)
        WikipediaSummary(title = title, extract = extract, url = url, description = description)
    } catch (_: Exception) {
        null
    }

    /** REST v1 summary endpoint for [topic]. */
    fun urlFor(topic: String): String =
        "https://en.wikipedia.org/api/rest_v1/page/summary/${encodeTitle(topic)}"

    /** Canonical Wikipedia web page URL for [title]. */
    fun pageUrlFor(title: String): String =
        "https://en.wikipedia.org/wiki/${encodeTitle(title)}"

    private fun encodeTitle(raw: String): String {
        val normalized = raw.trim()
            .replace(WHITESPACE, "_")
            .replaceFirstChar { it.titlecase(Locale.ROOT) }
        return URLEncoder.encode(normalized, "UTF-8")
            .replace("+", "%20")
            .replace("%5F", "_")
    }

    private fun canonicalUrl(candidate: String?): String? {
        val trimmed = candidate?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return null
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        if (scheme != "https") return null
        if (host != "wikipedia.org" && !host.endsWith(".wikipedia.org")) return null
        return trimmed
    }

    /** Trims [raw] to at most [maxSentences] concise sentences within [maxChars] characters. */
    internal fun conciseExtract(
        raw: String,
        maxSentences: Int = MAX_EXTRACT_SENTENCES,
        maxChars: Int = MAX_EXTRACT_CHARS
    ): String {
        val cleaned = raw.replace(WHITESPACE, " ").trim()
        if (cleaned.isEmpty()) return ""
        val sentences = splitSentences(cleaned)
        if (sentences.isEmpty()) return truncateWords(cleaned, maxChars)

        val out = StringBuilder()
        var count = 0
        for (sentence in sentences) {
            if (count >= maxSentences) break
            if (count == 0) {
                if (sentence.length > maxChars) return truncateWords(sentence, maxChars)
                out.append(sentence)
                count++
            } else {
                val projected = out.length + 1 + sentence.length
                if (projected <= maxChars) {
                    out.append(' ').append(sentence)
                    count++
                } else {
                    break
                }
            }
        }
        return out.toString()
    }

    private fun splitSentences(text: String): List<String> {
        val sentences = mutableListOf<String>()
        var start = 0
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (ch == '.' || ch == '!' || ch == '?') {
                var end = i + 1
                while (end < text.length && text[end] in CLOSING_PUNCT) {
                    end++
                }
                val atBoundary = end >= text.length || text[end] == ' '
                val isAbbrev = ch == '.' && isAbbreviationEndingAt(text, i)
                if (atBoundary && !isAbbrev) {
                    val segment = text.substring(start, end).trim()
                    if (segment.isNotEmpty()) sentences += segment
                    start = end
                    while (start < text.length && text[start] == ' ') start++
                    i = start
                    continue
                }
            }
            i++
        }
        if (start < text.length) {
            val tail = text.substring(start).trim()
            if (tail.isNotEmpty()) sentences += tail
        }
        return sentences
    }

    private fun isAbbreviationEndingAt(text: String, dotIndex: Int): Boolean {
        var tokenStart = dotIndex - 1
        while (tokenStart >= 0 && text[tokenStart] != ' ') {
            tokenStart--
        }
        val token = text.substring(tokenStart + 1, dotIndex)
            .trimStart('(', '[', '"', '\'', '“', '‘')
            .lowercase(Locale.ROOT)
        if (token.isEmpty()) return false
        if (token.length == 1 && token[0].isLetter()) return true
        if ('.' in token) return true
        return token in ABBREVIATIONS
    }

    private fun truncateWords(text: String, maxChars: Int): String {
        if (text.length <= maxChars) return text
        val limit = (maxChars - 1).coerceAtLeast(1)
        val cut = text.lastIndexOf(' ', limit)
        val prefix = if (cut > limit / 2) text.substring(0, cut) else text.substring(0, limit)
        return prefix.trimEnd(',', ';', ':', '-', ' ') + "…"
    }

    private const val CLOSING_PUNCT = "\"'”’)]"
}

/**
 * Fetches and caches Wikipedia article summaries. Only HTTP 404 responses are cached as negative misses so transient
 * network or 5xx failures do not suppress subsequent lookups. Callers enforce [com.pixel.intelligentsearch.core.security.NetworkPolicy]
 * before calling [fetch].
 */
class WikipediaRepository(
    private val http: HttpsGet,
    private val cache: AnswerCache<WikipediaSummary>,
    private val misses: AnswerCache<Boolean>
) {
    private sealed interface FetchOutcome {
        data class Found(val body: String, val summary: WikipediaSummary) : FetchOutcome
        data object NotFound : FetchOutcome
        data object Failed : FetchOutcome
    }

    private val flights = SingleFlight<FetchOutcome>()

    fun peek(topic: String): WikipediaSummary? = cache.peek(key(topic))

    fun recentlyMissed(topic: String): Boolean = misses.peek(key(topic)) == true

    fun cached(topic: String): WikipediaSummary? = cache.get(key(topic), WikipediaResponseParser::parse)

    suspend fun fetch(topic: String, shouldPersist: () -> Boolean = { true }): WikipediaSummary? {
        val cacheGeneration = cache.generation()
        val missesGeneration = misses.generation()
        val cacheKey = key(topic)
        val outcome = flights.run(cacheKey) {
            when (val result = http.fetchWithStatus(WikipediaResponseParser.urlFor(topic), WikipediaResponseParser.MAX_BYTES)) {
                is HttpsGetResult.Ok -> {
                    val body = result.body.toString(Charsets.UTF_8)
                    val summary = WikipediaResponseParser.parse(body)
                    if (summary != null) FetchOutcome.Found(body, summary) else FetchOutcome.Failed
                }
                HttpsGetResult.NotFound -> FetchOutcome.NotFound
                HttpsGetResult.Error -> FetchOutcome.Failed
            }
        }
        return when (outcome) {
            is FetchOutcome.Found -> {
                if (shouldPersist()) {
                    cache.put(cacheKey, outcome.summary, outcome.body, expectedGeneration = cacheGeneration)
                }
                outcome.summary
            }
            FetchOutcome.NotFound -> {
                if (shouldPersist()) {
                    misses.putInMemory(cacheKey, true, expectedGeneration = missesGeneration)
                }
                null
            }
            FetchOutcome.Failed -> null
        }
    }

    fun pruneExpired() = cache.pruneExpired()

    fun cancelInFlight() = flights.clear()

    fun clear() {
        flights.clear()
        cache.clear()
        misses.clear()
    }

    private fun key(topic: String) = "en:" + topic.trim().lowercase(Locale.ROOT)
}
