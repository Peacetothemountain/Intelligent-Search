package com.pixel.intelligentsearch.core.ai

import androidx.compose.runtime.Immutable
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.net.HttpsResponse
import com.pixel.intelligentsearch.core.net.HttpsTimeoutException
import com.pixel.intelligentsearch.core.net.withHttpsCall
import com.pixel.intelligentsearch.core.security.AiKeyVault
import com.pixel.intelligentsearch.core.security.NetworkPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import java.io.EOFException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketException
import java.net.UnknownHostException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Why a question got no answer, each with what the card says, the settings page that fixes it ([settingsPage], a
 * [com.pixel.intelligentsearch.core.navigation.Route] key) and whether asking again could work ([retryable]).
 */
enum class AiProblem(val message: String, val settingsPage: String? = null, val retryable: Boolean = false) {
    OFF("AI Answers is off.", settingsPage = "ai_answers"),
    TOR("AI Answers is off while Tor is your search engine.", settingsPage = "web_search"),
    WEB_OFF("AI Answers needs Web on in Search Sources.", settingsPage = "search_sources"),
    NO_KEY("Add your API key in AI Answers to ask.", settingsPage = "ai_answers"),
    BAD_KEY("The API key was refused. Check it in AI Answers.", settingsPage = "ai_answers"),
    QUOTA("Your key's rate limit or quota is used up. Try again later."),
    OFFLINE("No connection. Check your internet and try again.", retryable = true),
    TIMEOUT("The answer took too long. Try again.", retryable = true),
    MODEL("This model isn't available to your key. Pick another in AI Answers.",settingsPage = "ai_answers"),
    REFUSED("The provider declined to answer this."),
    /** The output limit, which counts thinking too, ran out before a word of the answer: asking again won't help. */
    NO_ROOM("It ran out of room while thinking, before it could answer. Choose a higher Reasoning level in AI Answers.", settingsPage = "ai_answers"),
    /** [NO_ROOM] at the model's highest level, where no setting gives it more room. */
    NO_ROOM_AT_TOP("It ran out of room while thinking, before it could answer. Try a shorter or simpler question."),
    PROVIDER("The provider couldn't answer right now. Try again later.", retryable = true),
    /** The phone's own AI is busy, over its battery allowance, or not downloaded yet. */
    PHONE("Your phone's AI couldn't answer right now. Try again in a moment.", retryable = true)
}

/** One question's answer as it arrives. */
@Immutable
sealed interface AiAnswerState {
    val provider: AiProvider
    val question: String
    /** The conversation before [question], oldest first; empty for a first question. */
    val earlier: List<AiTurn>
    /** Whether the phone's own AI answers ([PhoneAi]) rather than [provider], and so nothing is sent anywhere. */
    val onPhone: Boolean

    data class Asking(
        override val provider: AiProvider,
        override val question: String,
        override val earlier: List<AiTurn> = emptyList(),
        override val onPhone: Boolean = false
    ) : AiAnswerState
    /**
     * [text] so far; [done] once the stream ended, [truncated] when the answer was cut short: it hit the output limit,
     * or the stream stopped before the provider said it was finished.
     */
    data class Answer(
        override val provider: AiProvider,
        override val question: String,
        val text: String,
        val done: Boolean = false,
        val truncated: Boolean = false,
        override val earlier: List<AiTurn> = emptyList(),
        override val onPhone: Boolean = false
    ) : AiAnswerState
    data class Failed(
        override val provider: AiProvider,
        override val question: String,
        val problem: AiProblem,
        override val earlier: List<AiTurn> = emptyList(),
        override val onPhone: Boolean = false
    ) : AiAnswerState
}

/**
 * Optional AI Answers from the phone's own AI ([PhoneAi], nothing sent) or a provider with the user's own key. A query that reads as a question ([questionIn]) gets an "Ask" row while
 * the setting is on, a key is saved and Tor isn't the engine; nothing is sent until the user taps it, and then only that
 * question (and, for a follow-up, its conversation) goes, over HTTPS, to the chosen provider. Nothing about the user, the phone or other searches goes with it,
 * and neither the question nor the key is ever logged.
 */
@Singleton
class AiAnswers internal constructor(
    private val settings: SettingsManager,
    private val vault: AiKeyVault,
    private val transport: AiTransport,
    private val phoneAi: PhoneAi? = null
) {
    @Inject constructor(settings: SettingsManager, vault: AiKeyVault, phoneAi: PhoneAi) :
        this(
            settings,
            vault,
            HttpsAiTransport(allowNetwork = { NetworkPolicy.networkTrafficAllowed(settings.prefs) }),
            phoneAi
        )

    /** Whether the phone's own AI answers and reads requests; off under Tor/Web-Off or on devices without Gemini Nano. */
    val usesPhone: Boolean
        get() {
            val phone = phoneAi ?: return false
            if (!settings[SettingsManager.AI_ANSWERS_ENABLED] || !settings[SettingsManager.AI_ON_PHONE]) return false
            if (NetworkPolicy.aiBlock(settings.prefs) != null) return false
            val st = phone.status.value
            return !st.checked || st.readiness == PhoneAi.Readiness.READY
        }

    val provider: AiProvider get() = AiProvider.fromId(settings[SettingsManager.AI_PROVIDER])

    /** Why asking isn't possible right now, on the phone or of the chosen provider, or null when it is. */
    fun unavailableReason(): AiProblem? = if (usesPhone) null else unavailableReason(provider)

    /** Why asking [targetProvider] isn't possible right now, or null when it is. */
    fun unavailableReason(targetProvider: AiProvider): AiProblem? {
        if (!settings[SettingsManager.AI_ANSWERS_ENABLED]) return AiProblem.OFF
        return when (NetworkPolicy.aiBlock(settings.prefs)) {
            NetworkPolicy.Block.TOR -> AiProblem.TOR
            NetworkPolicy.Block.WEB_OFF, NetworkPolicy.Block.WEB_SUGGESTIONS_OFF -> AiProblem.WEB_OFF
            null -> AiProblem.NO_KEY.takeUnless { vault.has(targetProvider) }
        }
    }

    /**
     * The provider an Ask row offers for [query], or null when there is no row: not a question, or asking is off.
     * With [implied], also accepts question-shaped phrases without a trailing "?" or "ask " prefix (e.g.
     * "how do i reset airpods").
     */
    fun offerFor(query: String, implied: Boolean = false): AiProvider? =
        if (questionIn(query, implied = implied) != null && unavailableReason() == null) shownProvider else null

    /** The phone's AI is Google's Gemini, so its answers carry that name and continue there. */
    private val shownProvider: AiProvider get() = if (usesPhone) AiProvider.GEMINI else provider

    /** [request] in words the app's reader knows, from the phone's AI, or null when it has none ([PhrasedRequest]). */
    suspend fun rephrase(request: String): String? =
        if (usesPhone && PhrasedRequest.mayBeOne(request)) phoneAi?.rephrase(request) else null

    /**
     * Asks [query]'s question (see [questionIn]): only ever called from the user's tap. Emits [AiAnswerState.Asking],
     * then the answer as it streams in, ending done or failed. Runs on the IO dispatcher; cancelling stops the request.
     * Passing [providerOverride] asks that provider, not the phone's AI, without changing the user's settings. With
     * [earlier], the conversation so far, [query] is a follow-up: asked as it is, whether or not it reads as a question.
     */
    fun ask(
        query: String,
        providerOverride: AiProvider? = null,
        earlier: List<AiTurn> = emptyList(),
        forceOnPhone: Boolean = false,
        implied: Boolean = false
    ): Flow<AiAnswerState> =
        if (forceOnPhone || (providerOverride == null && usesPhone)) askPhone(query, earlier, implied)
        else askProvider(query, providerOverride ?: provider, earlier, implied)

    private fun questionFor(query: String, earlier: List<AiTurn>, implied: Boolean = false): String? =
        if (earlier.isEmpty()) questionIn(query, implied = implied) else query.trim().take(MAX_QUESTION_LENGTH).ifEmpty { null }

    private fun askPhone(query: String, earlier: List<AiTurn>, implied: Boolean = false): Flow<AiAnswerState> = channelFlow {
        val question = questionFor(query, earlier, implied)
        val phone = phoneAi
        fun failed(asked: String) = AiAnswerState.Failed(AiProvider.GEMINI, asked, AiProblem.PHONE, earlier, onPhone = true)
        if (question == null || phone == null) {
            send(failed(query.trim()))
            return@channelFlow
        }
        send(AiAnswerState.Asking(AiProvider.GEMINI, question, earlier, onPhone = true))
        val text = StringBuilder()
        var finished = false
        var lastEmitNs = 0L
        fun answer(done: Boolean) = AiAnswerState.Answer(
            AiProvider.GEMINI, question, text.toString(), done, truncated = done && !finished, earlier = earlier, onPhone = true
        )
        try {
            phone.answer(question, earlier).collect { event ->
                if (event is AiEvent.Text) {
                    text.append(event.text)
                    val now = System.nanoTime()
                    if (now - lastEmitNs >= STREAM_COALESCE_NS) {
                        lastEmitNs = now
                        send(answer(done = false))
                    }
                } else if (event == AiEvent.Finished) finished = true
            }
        } catch (_: PhoneAi.Unavailable) {
            // Whatever it wrote before stopping stays, marked as cut short.
        }
        send(if (text.isBlank()) failed(question) else answer(done = true))
    }.flowOn(Dispatchers.IO)

    private fun askProvider(query: String, provider: AiProvider, earlier: List<AiTurn>, implied: Boolean = false): Flow<AiAnswerState> = channelFlow {
        val question = questionFor(query, earlier, implied)
        val blocked = unavailableReason(provider)
        if (question == null || blocked != null) {
            send(AiAnswerState.Failed(provider, query.trim(), blocked ?: AiProblem.OFF, earlier))
            return@channelFlow
        }
        val key = vault.get(provider)
        if (key == null) {
            send(AiAnswerState.Failed(provider, question, AiProblem.NO_KEY, earlier))
            return@channelFlow
        }
        // Defense in depth: never transmit a consumer subscription/OAuth or org-admin token even if saved earlier.
        if (AiKeyVault.disallowedKeyReason(key, provider) != null) {
            send(AiAnswerState.Failed(provider, question, AiProblem.BAD_KEY, earlier))
            return@channelFlow
        }
        send(AiAnswerState.Asking(provider, question, earlier))
        val choice = AiChoices.choiceFor(settings, provider)
        val emitLock = Any()
        val text = StringBuilder()
        var truncated = false
        var finished = false
        var refused = false
        var problem: AiProblem? = null
        var emittedFirstChunk = false
        var lastEmitNs = 0L
        var emittedLength = 0
        var streamActive = false
        var pendingFlush: Job? = null
        var retryableSocketFailure = false

        fun flushPending() {
            synchronized(emitLock) {
                pendingFlush = null
                if (!streamActive || text.length <= emittedLength) return
                emittedLength = text.length
                lastEmitNs = System.nanoTime()
                trySend(AiAnswerState.Answer(provider, question, text.toString(), earlier = earlier))
            }
        }

        suspend fun stopTrailingFlush() {
            val toCancel = synchronized(emitLock) {
                streamActive = false
                pendingFlush.also { pendingFlush = null }
            }
            toCancel?.cancelAndJoin()
        }

        suspend fun post(fast: Boolean): HttpsResponse? {
            retryableSocketFailure = false
            synchronized(emitLock) { streamActive = true }
            return try {
                val request = AiRequests.build(provider, choice.model, key, question, choice.reasoning, fast, earlier)
                // Typing on cancels this flow; that cancels the call, which closes the connection mid-stream.
                withHttpsCall { call ->
                    transport.post(request, call) { line ->
                        for (event in AiRequests.parseLine(provider, line)) {
                            when (event) {
                                is AiEvent.Text -> {
                                    var shouldScheduleFlush = false
                                    var toCancel: Job? = null
                                    synchronized(emitLock) {
                                        if (refused) return@synchronized
                                        text.append(event.text)
                                        val nowNs = System.nanoTime()
                                        if (!emittedFirstChunk || nowNs - lastEmitNs >= STREAM_COALESCE_NS) {
                                            emittedFirstChunk = true
                                            lastEmitNs = nowNs
                                            emittedLength = text.length
                                            toCancel = pendingFlush
                                            pendingFlush = null
                                            trySend(AiAnswerState.Answer(provider, question, text.toString(), earlier = earlier))
                                        } else if (pendingFlush == null) {
                                            shouldScheduleFlush = true
                                        }
                                    }
                                    toCancel?.cancel()
                                    if (shouldScheduleFlush) {
                                        val scheduled = launch {
                                            delay(STREAM_COALESCE_MS)
                                            flushPending()
                                        }
                                        val keep = synchronized(emitLock) {
                                            if (streamActive && !refused && pendingFlush == null && text.length > emittedLength) {
                                                pendingFlush = scheduled
                                                true
                                            } else {
                                                false
                                            }
                                        }
                                        if (!keep) scheduled.cancel()
                                    }
                                }
                                AiEvent.Finished -> finished = true
                                AiEvent.Truncated -> {
                                    truncated = true
                                    if (text.isEmpty() && problem == null) {
                                        // A higher level gives more room; at the model's highest there is none to give.
                                        val top = choice.reasoning == provider.spec(choice.model).reasoning.last()
                                        problem = if (top) AiProblem.NO_ROOM_AT_TOP else AiProblem.NO_ROOM
                                    }
                                }
                                AiEvent.Refused -> {
                                    // A safety or policy refusal (even mid-stream) discards partial flagged text.
                                    var toCancel: Job? = null
                                    synchronized(emitLock) {
                                        refused = true
                                        text.setLength(0)
                                        emittedLength = 0
                                        toCancel = pendingFlush
                                        pendingFlush = null
                                    }
                                    toCancel?.cancel()
                                    problem = AiProblem.REFUSED
                                }
                                is AiEvent.Error -> if (problem == null) problem = AiProblem.PROVIDER
                            }
                        }
                    }
                }
            } catch (e: HttpsTimeoutException) {
                if (text.isEmpty()) problem = AiProblem.TIMEOUT
                null
            } catch (e: UnknownHostException) {
                problem = AiProblem.OFFLINE
                null
            } catch (e: ConnectException) {
                problem = AiProblem.OFFLINE
                null
            } catch (e: IOException) {
                if (text.isEmpty()) {
                    problem = AiProblem.OFFLINE
                    if (e is EOFException || e is SocketException) {
                        retryableSocketFailure = true
                    }
                }
                null
            } catch (e: SecurityException) {
                if (text.isEmpty()) problem = AiProblem.OFFLINE
                null
            } catch (e: IllegalArgumentException) {
                // A key saved with a line break or other control character can't go in a header. Not logged: the message
                // can quote the key.
                problem = AiProblem.BAD_KEY
                null
            } finally {
                stopTrailingFlush()
            }
        }
        var currentFast = choice.fast
        var response = post(currentFast)
        // Retry once before any output on a stale keep-alive socket drop (EOF / reset on pooled connection).
        if (!refused && response == null && retryableSocketFailure && text.isEmpty()) {
            currentCoroutineContext().ensureActive()
            problem = null
            response = post(currentFast)
        }
        // Fast mode refused before a word came (no room for it right now, or a key it isn't open to): ask once more
        // at standard speed, so choosing Fast never costs the answer. A refused key, empty balance, or unknown model
        // isn't about speed (Gemini names bad keys with a 400), so it isn't asked twice; a 403 is still asked again,
        // since that is how a key without Gemini's Priority tier is refused.
        if (currentFast && !refused && response != null && response.code != 200 && text.isEmpty() && !refusesKeyOrModel(response)) {
            currentCoroutineContext().ensureActive()
            problem = null
            currentFast = false
            response = post(fast = false)
        }
        // Retry once on transient provider overload (502 / 503 / 529) before any text was streamed.
        if (!refused && response != null && isTransientOverload(response.code) && text.isEmpty()) {
            currentCoroutineContext().ensureActive()
            delay(TRANSIENT_RETRY_DELAY_MS)
            currentCoroutineContext().ensureActive()
            problem = null
            response = post(currentFast)
        }
        currentCoroutineContext().ensureActive()
        if (!refused && response != null && response.code != 200) problem = problemFor(response)
        // Words came but the stream never said it ended (dropped, timed out, an error mid-answer): the card says the
        // answer was cut short rather than passing part of one off as whole.
        if (text.isNotEmpty() && !finished) truncated = true
        val failed = problem
        send(
            if (refused) AiAnswerState.Failed(provider, question, AiProblem.REFUSED, earlier)
            else if (failed != null && text.isEmpty()) AiAnswerState.Failed(provider, question, failed, earlier)
            else if (text.isEmpty()) AiAnswerState.Failed(provider, question, AiProblem.PROVIDER, earlier)
            else AiAnswerState.Answer(provider, question, text.toString(), done = true, truncated = truncated, earlier = earlier)
        )
    }.flowOn(Dispatchers.IO)

    companion object {
        /**
         * The question in [query], or null when it isn't one: it ends with a question mark ("how tall is everest?",
         * "你好吗？") or starts with "ask " ("ask why the sky is blue", sent without the "ask"). When [implied] is
         * true, also accepts natural question-shaped queries of at least 3 words starting with a common question word
         * ("how do i reset airpods"). A bare "?" or "ask" asks nothing.
         */
        fun questionIn(query: String, implied: Boolean = false): String? {
            val trimmed = query.trim()
            val len = trimmed.length
            if (len < 3) return null
            val question = when {
                len > 4 && startsWithAskSpace(trimmed) -> trimmed.substring(4).trim()
                isQuestionMark(trimmed[len - 1]) -> trimmed
                implied && isImpliedQuestion(trimmed) -> trimmed
                else -> return null
            }
            if (question.length > MAX_QUESTION_LENGTH) return null
            return question.takeIf { hasAtLeastTwoAlnum(it) }
        }

        private val IMPLIED_QUESTION_LEADERS = setOf(
            "who", "what", "why", "how", "when", "where",
            "can", "could", "does", "do", "is", "are", "should", "would"
        )

        private fun isImpliedQuestion(trimmed: String): Boolean {
            val firstSpace = trimmed.indexOf(' ')
            if (firstSpace <= 0) return false
            val firstWord = trimmed.substring(0, firstSpace).lowercase(java.util.Locale.ROOT)
            if (firstWord !in IMPLIED_QUESTION_LEADERS) return false
            var words = 0
            var inWord = false
            for (i in trimmed.indices) {
                val ws = trimmed[i].isWhitespace()
                if (!ws && !inWord) {
                    words++
                    inWord = true
                    if (words >= 3) return true
                } else if (ws) {
                    inWord = false
                }
            }
            return false
        }

        private fun startsWithAskSpace(text: String): Boolean =
            (text[0] == 'a' || text[0] == 'A') &&
                (text[1] == 's' || text[1] == 'S') &&
                (text[2] == 'k' || text[2] == 'K') &&
                text[3] == ' '

        /**
         * The marks languages end a question with: ASCII's, the full-width one Chinese and Japanese keyboards type,
         * Arabic's, Armenian's, Ethiopic's, the small form and the interrobang.
         */
        private fun isQuestionMark(ch: Char): Boolean = ch == '?' || (ch.code >= 0x055E && when (ch) {
            '？', '؟', '՞', '፧', '﹖', '‽' -> true
            else -> false
        })

        private fun hasAtLeastTwoAlnum(question: String): Boolean {
            var end = question.length
            while (end > 0 && isQuestionMark(question[end - 1])) end--
            var count = 0
            for (i in 0 until end) {
                if (question[i].isLetterOrDigit() && ++count >= 2) return true
            }
            return false
        }

        /** Coalesce intermediate streaming chunks to ~30fps while always emitting the first chunk, trailing pauses, and final state promptly. */
        private const val STREAM_COALESCE_NS = 33_000_000L
        private const val STREAM_COALESCE_MS = 33L
        private const val TRANSIENT_RETRY_DELAY_MS = 250L

        private fun isTransientOverload(code: Int): Boolean = code == 502 || code == 503 || code == 529

        const val MAX_QUESTION_LENGTH = 500

        /** Whether [response] refused the key, billing balance, or model, which asking again at another speed can't change. */
        private fun refusesKeyOrModel(response: HttpsResponse): Boolean = when (response.code) {
            // A key that isn't valid, an empty billing balance, and a model the provider doesn't have: asking slower changes none.
            401, 402, 404 -> true
            // Gemini's 400 for a bad key. A 400 naming the model may be fast mode refused for it, so that one is asked
            // again; so is a 403, how Gemini refuses Priority to a key below its tier.
            400 -> problemFor(response) == AiProblem.BAD_KEY
            else -> false
        }

        /** What a refused request's [response] means. */
        internal fun problemFor(response: HttpsResponse): AiProblem = when (response.code) {
            401, 403 -> AiProblem.BAD_KEY
            429 -> AiProblem.QUOTA
            404 -> AiProblem.MODEL
            400 -> when {
                // Gemini says a bad key with 400 and API_KEY_INVALID.
                response.errorBody.contains("API_KEY", ignoreCase = true) || response.errorBody.contains("api key", ignoreCase = true) -> AiProblem.BAD_KEY
                response.errorBody.contains("credit", ignoreCase = true) ||
                    response.errorBody.contains("billing", ignoreCase = true) ||
                    response.errorBody.contains("quota", ignoreCase = true) -> AiProblem.QUOTA
                response.errorBody.contains("model", ignoreCase = true) -> AiProblem.MODEL
                else -> AiProblem.PROVIDER
            }
            402 -> AiProblem.QUOTA
            else -> AiProblem.PROVIDER
        }
    }
}
