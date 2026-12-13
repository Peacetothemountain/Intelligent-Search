package com.pixel.intelligentsearch.core.answers

import androidx.compose.runtime.Immutable
import com.pixel.intelligentsearch.core.net.HttpsGet
import com.pixel.intelligentsearch.core.net.HttpsGetResult
import com.pixel.intelligentsearch.core.net.fetchWithStatus
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.json.Json
import java.net.URLEncoder
import java.util.Locale

/** One meaning of a word: its part of speech ("noun"), the definition, and an example sentence if there is one. */
@Immutable
data class DictionarySense(val partOfSpeech: String, val definition: String, val example: String?)

/** A word's dictionary entry: how it's written, how it's said, and its senses, the most common first. */
@Immutable
data class DictionaryEntry(
    val word: String,
    val phonetic: String?,
    val senses: List<DictionarySense>,
    /** Where the definitions come from, for the attribution their licence asks for. */
    val sourceUrl: String?
)

@Serializable
private data class DictionaryEntryDto(
    val word: String? = null,
    val phonetic: String? = null,
    val phonetics: List<DictionaryPhoneticDto?> = emptyList(),
    val meanings: List<DictionaryMeaningDto?> = emptyList(),
    val sourceUrls: List<String?> = emptyList()
)

@Serializable
private data class DictionaryPhoneticDto(
    val text: String? = null
)

@Serializable
private data class DictionaryMeaningDto(
    val partOfSpeech: String? = null,
    val definitions: List<DictionaryDefinitionDto?> = emptyList()
)

@Serializable
private data class DictionaryDefinitionDto(
    val definition: String? = null,
    val example: String? = null
)

/**
 * Reads the Free Dictionary API's answer (https://dictionaryapi.dev, built from Wiktionary): a list of entries, each
 * with meanings by part of speech. Senses are taken a part of speech at a time, its first definition before any
 * part's second, so the top few cover the word's main uses ("hello": interjection, noun, verb) rather than five
 * shades of one.
 */
object DictionaryResponseParser {
    /** The most senses kept: enough for the expanded card. */
    const val MAX_SENSES = 8
    const val MAX_BYTES = 256 * 1024

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    private val entriesSerializer = ListSerializer(DictionaryEntryDto.serializer().nullable)

    fun parse(body: String): DictionaryEntry? = try {
        val entries = json.decodeFromString(entriesSerializer, body)
        entries.takeIf { it.isNotEmpty() }?.let(::entryFrom)
    } catch (_: Exception) {
        null
    }

    private fun entryFrom(entries: List<DictionaryEntryDto?>): DictionaryEntry? {
        val objects = entries.filterNotNull()
        val first = objects.firstOrNull() ?: return null
        val word = first.word?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val phonetic = objects.firstNotNullOfOrNull { entry ->
            entry.phonetic?.takeIf { it.isNotBlank() }
                ?: entry.phonetics.firstNotNullOfOrNull { it?.text?.takeIf(String::isNotBlank) }
        }?.trim()

        // Each part of speech's definitions, in the order the entries give them.
        val byPart = LinkedHashMap<String, MutableList<DictionarySense>>()
        for (entry in objects) {
            for (meaning in entry.meanings) {
                if (meaning == null) continue
                val part = meaning.partOfSpeech?.trim().orEmpty()
                for (definition in meaning.definitions) {
                    val text = definition?.definition?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                    val example = definition.example?.trim()?.takeIf { it.isNotEmpty() }
                    byPart.getOrPut(part) { mutableListOf() } += DictionarySense(part, text, example)
                }
            }
        }
        if (byPart.isEmpty()) return null

        // Round-robin across parts of speech.
        val senses = mutableListOf<DictionarySense>()
        var round = 0
        while (senses.size < MAX_SENSES) {
            var added = false
            for (list in byPart.values) {
                if (round < list.size && senses.size < MAX_SENSES) {
                    senses += list[round]
                    added = true
                }
            }
            if (!added) break
            round++
        }
        val source = first.sourceUrls.firstNotNullOfOrNull { it }
        return DictionaryEntry(word, phonetic, senses, source)
    }

    /** The lookup address for [word]; English only, which is what the service's Wiktionary data covers well. */
    fun urlFor(word: String): String =
        "https://api.dictionaryapi.dev/api/v2/entries/en/" + URLEncoder.encode(word.lowercase(Locale.ROOT), "UTF-8").replace("+", "%20")
}

/**
 * Definitions for the overlay's dictionary answers, cached for a month in memory and on disk (a word's meaning
 * doesn't change). [http] only ever sees the word being defined. Callers check the privacy settings first; this
 * class only fetches.
 */
class DictionaryRepository(
    private val http: HttpsGet,
    private val cache: AnswerCache<DictionaryEntry>,
    private val misses: AnswerCache<Boolean>
) {
    private sealed interface FetchOutcome {
        data class Found(val body: String, val entry: DictionaryEntry) : FetchOutcome
        data object NotFound : FetchOutcome
        data object Failed : FetchOutcome
    }

    private val flights = SingleFlight<FetchOutcome>()

    /** A cached entry for [word], from memory only, so it is safe to call on the main thread. */
    fun peek(word: String): DictionaryEntry? = cache.peek(key(word))

    /** Whether [word] was looked up a moment ago and nothing came back. */
    fun recentlyMissed(word: String): Boolean = misses.peek(key(word)) == true

    /** The cached entry for [word], reading the disk cache if needed. Blocking: call off the main thread. */
    fun cached(word: String): DictionaryEntry? = cache.get(key(word), DictionaryResponseParser::parse)

    /**
     * Fetches [word]'s entry; null when it isn't found or can't be fetched. Only HTTP 404 responses are cached as
     * negative misses so transient network or 5xx errors do not poison subsequent lookups. Cancelling the caller
     * (the next keystroke) ends the request and records nothing.
     */
    suspend fun fetch(word: String, shouldPersist: () -> Boolean = { true }): DictionaryEntry? {
        val cacheGeneration = cache.generation()
        val missesGeneration = misses.generation()
        val cacheKey = key(word)
        val outcome = flights.run(cacheKey) {
            when (val result = http.fetchWithStatus(DictionaryResponseParser.urlFor(word), DictionaryResponseParser.MAX_BYTES)) {
                is HttpsGetResult.Ok -> {
                    val body = result.body.toString(Charsets.UTF_8)
                    val entry = DictionaryResponseParser.parse(body)
                    if (entry != null) FetchOutcome.Found(body, entry) else FetchOutcome.Failed
                }
                HttpsGetResult.NotFound -> FetchOutcome.NotFound
                HttpsGetResult.Error -> FetchOutcome.Failed
            }
        }
        return when (outcome) {
            is FetchOutcome.Found -> {
                if (shouldPersist()) {
                    cache.put(cacheKey, outcome.entry, outcome.body, expectedGeneration = cacheGeneration)
                }
                outcome.entry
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

    /** Deletes the definitions kept on disk past their lifetime. Touches the disk. */
    fun pruneExpired() = cache.pruneExpired()

    /** Aborts any active in-flight dictionary fetches without clearing cached entries. */
    fun cancelInFlight() = flights.clear()

    /** Forgets every definition kept, for when the user turns Web Suggestions or Web off. */
    fun clear() {
        flights.clear()
        cache.clear()
        misses.clear()
    }

    private fun key(word: String) = "en:" + word.trim().lowercase(Locale.ROOT)
}
