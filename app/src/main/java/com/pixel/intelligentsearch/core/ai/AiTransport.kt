package com.pixel.intelligentsearch.core.ai

import com.pixel.intelligentsearch.core.net.HttpsCall
import com.pixel.intelligentsearch.core.net.HttpsClient
import com.pixel.intelligentsearch.core.net.HttpsResponse
import java.io.IOException

/** Posts an [AiRequest] and hands each line of the streamed answer to a callback. Tests replace it. */
fun interface AiTransport {
    /**
     * Throws [IOException] when the provider can't be reached, [call] is cancelled, or the answer takes longer than
     * [AiRequest.timeoutMs] allows ([com.pixel.intelligentsearch.core.net.HttpsTimeoutException]).
     */
    @Throws(IOException::class)
    fun post(request: AiRequest, call: HttpsCall, onLine: (String) -> Unit): HttpsResponse
}

/**
 * [AiTransport] over the app's [HttpsClient]: https only, redirects never followed, nothing cached, connecting within
 * [CONNECT_TIMEOUT_MS] (30 seconds), and the whole exchange, like any silence in it, limited to the request's own
 * [AiRequest.timeoutMs], which grows with how long the model is asked to think, however slowly the answer streams.
 * No cookies, no identifiers; the User-Agent is the app's fixed one instead of Android's (which names the phone model).
 */
class HttpsAiTransport internal constructor(private val client: HttpsClient) : AiTransport {

    constructor(allowNetwork: () -> Boolean = { true }) : this(
        HttpsClient(
            timeoutMs = CONNECT_TIMEOUT_MS.toInt(),
            totalTimeoutMs = CONNECT_TIMEOUT_MS,
            reuseConnections = true,
            allowNetwork = allowNetwork
        )
    )

    override fun post(request: AiRequest, call: HttpsCall, onLine: (String) -> Unit): HttpsResponse =
        client.postStreaming(
            request.url, request.headers, request.body, maxStreamChars(request.reasoning), call,
            readTimeoutMs = request.timeoutMs.toInt(), totalTimeoutMs = request.timeoutMs, onLine = onLine
        )

    companion object {
        const val CONNECT_TIMEOUT_MS = 30_000L

        /** Base stream budget; higher reasoning levels scale up with [AiRequests.outputLimit] up to [MAX_STREAM_CHARS]. */
        private const val MIN_STREAM_CHARS = 512 * 1024
        private const val MAX_STREAM_CHARS = 8 * 1024 * 1024

        internal fun maxStreamChars(reasoning: AiReasoning): Int =
            (AiRequests.outputLimit(reasoning).toLong() * 1024L)
                .coerceIn(MIN_STREAM_CHARS.toLong(), MAX_STREAM_CHARS.toLong())
                .toInt()
    }
}
