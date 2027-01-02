package com.pixel.intelligentsearch.core.net

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URL
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection

/**
 * Shared daemon deadline scheduler for network transports ([HttpsClient] and [SiteFetcher]), closing blocked
 * handshakes or slow-drip reads once their wall-clock deadline elapses. Callers must cancel the returned future in
 * `finally`.
 */
internal object NetworkWatchdog {
    private val executor = ScheduledThreadPoolExecutor(1) { task ->
        Thread(task, "NetworkDeadline").apply { isDaemon = true }
    }.apply {
        removeOnCancelPolicy = true
        setKeepAliveTime(10, TimeUnit.SECONDS)
        allowCoreThreadTimeOut(true)
    }

    fun schedule(delayMs: Long, action: Runnable): ScheduledFuture<*>? = runCatching {
        executor.schedule(action, delayMs.coerceAtLeast(1L), TimeUnit.MILLISECONDS)
    }.getOrNull()
}

/**
 * One HTTPS exchange that another thread may end. [cancel] closes its connection, which ends a blocked connect or
 * read at once rather than at its timeout; a call cancelled before it connects never opens one.
 */
class HttpsCall {
    private var connection: HttpURLConnection? = null
    private var onCancel: (() -> Unit)? = null

    @Volatile
    var isCancelled: Boolean = false
        private set

    /** Ties [connection] to this call; false (and the connection closed) when the call was already cancelled. */
    internal fun attach(connection: HttpURLConnection): Boolean {
        synchronized(this) {
            if (!isCancelled) {
                this.connection = connection
                return true
            }
        }
        connection.disconnect()
        return false
    }

    /**
     * Whether the call still wants its answer, asked once the attached connection has connected. Closing a connection
     * that hasn't connected yet does nothing, so a [cancel] between [attach] and the connect would otherwise leave the
     * request to block on its read until the timeout. Under the lock, either [cancel] comes after this and closes the
     * connected socket, or this sees it.
     */
    internal fun stillWanted(): Boolean = synchronized(this) { !isCancelled }

    /** Releases the connection reference after a clean EOF so subsequent [cancel] won't tear down a pooled socket. */
    internal fun detach() {
        synchronized(this) {
            connection = null
        }
    }

    /** Runs [action] once the call is cancelled (at once when it already is), for a stand-in transport in a test. */
    fun onCancel(action: () -> Unit) {
        synchronized(this) {
            if (!isCancelled) {
                onCancel = action
                return
            }
        }
        action()
    }

    fun cancel() {
        val (open, action) = synchronized(this) {
            if (isCancelled) return
            isCancelled = true
            connection to onCancel
        }
        open?.disconnect()
        action?.invoke()
    }
}

/**
 * Runs [block], blocking HTTPS work over an [HttpsCall], on the IO dispatcher. Cancelling the caller (the next
 * keystroke, a closed overlay) cancels the call, so the request stops at once instead of running on to its timeout.
 */
suspend fun <T> withHttpsCall(block: (HttpsCall) -> T): T = withContext(Dispatchers.IO) {
    val call = HttpsCall()
    val canceller = launch(start = CoroutineStart.UNDISPATCHED) {
        try {
            awaitCancellation()
        } finally {
            call.cancel()
        }
    }
    try {
        block(call)
    } finally {
        canceller.cancel()
    }
}

/** Outcome of an HTTPS GET: [Ok] with a 200 body, [NotFound] on HTTP 404, or [Error] on any other failure. */
sealed interface HttpsGetResult {
    class Ok(val body: ByteArray) : HttpsGetResult
    data object NotFound : HttpsGetResult
    data object Error : HttpsGetResult
}

/** Fetches a small document over HTTPS. Tests replace it, so they never touch the network. */
fun interface HttpsGet {
    /**
     * The body of [url] when it answers 200 OK with at most [maxBytes] bytes; null on anything else, including a
     * cancelled [call]. Blocking: call off the main thread.
     */
    fun get(url: String, maxBytes: Int, call: HttpsCall): ByteArray?

    /**
     * Fetches [url] distinguishing HTTP 200 ([HttpsGetResult.Ok]), HTTP 404 ([HttpsGetResult.NotFound]),
     * and transient, network, or other non-200 failures ([HttpsGetResult.Error]).
     */
    fun getWithStatus(url: String, maxBytes: Int, call: HttpsCall): HttpsGetResult =
        get(url, maxBytes, call)?.let(HttpsGetResult::Ok) ?: HttpsGetResult.Error
}

/** [HttpsGet.get] from a coroutine: cancelling it ends the download (and throws, so nothing is made of the null). */
suspend fun HttpsGet.fetch(url: String, maxBytes: Int): ByteArray? = withHttpsCall { get(url, maxBytes, it) }

/** Status-aware [HttpsGet.getWithStatus] from a coroutine, distinguishing HTTP 404 from transient failures. */
suspend fun HttpsGet.fetchWithStatus(url: String, maxBytes: Int): HttpsGetResult =
    withHttpsCall { getWithStatus(url, maxBytes, it) }

/** How a server answered a POST: its HTTP status, and for anything but 200 the start of its error body. */
data class HttpsResponse(val code: Int, val errorBody: String = "")

/** Raised when a whole exchange takes longer than its client's total timeout. */
class HttpsTimeoutException : IOException("The request took too long")

/**
 * The app's one HTTPS client, over HttpsURLConnection: https addresses only, redirects never followed (a 3xx is a
 * failure), nothing cached, and bodies read only up to their limit. Each read may take [timeoutMs], and the whole
 * exchange [totalTimeoutMs], so a server sending a byte at a time can't hold it open. The request is the same from
 * every phone: a fixed [USER_AGENT] in place of Android's default (which names the phone model and build), and no
 * cookies, account or identifier. [accept] names the kind of document a GET wants (the rates are XML; instant
 * answers and web suggestions ask for JSON, result pictures for images).
 */
class HttpsClient internal constructor(
    private val timeoutMs: Int,
    private val totalTimeoutMs: Long,
    private val open: (URL) -> HttpURLConnection?,
    private val nanoTime: () -> Long,
    private val accept: String = ACCEPT_XML,
    private val reuseConnections: Boolean = false,
    private val allowNetwork: () -> Boolean = { true }
) : HttpsGet {

    constructor(
        timeoutMs: Int = 15_000,
        totalTimeoutMs: Long = 30_000L,
        accept: String = ACCEPT_XML,
        reuseConnections: Boolean = false,
        allowNetwork: () -> Boolean = { true }
    ) : this(
        timeoutMs,
        totalTimeoutMs,
        { it.openConnection() as? HttpsURLConnection },
        System::nanoTime,
        accept,
        reuseConnections,
        allowNetwork
    )

    private fun isNetworkAllowed(): Boolean = allowNetwork() && processNetworkGate()

    override fun get(url: String, maxBytes: Int, call: HttpsCall): ByteArray? =
        (getWithStatus(url, maxBytes, call) as? HttpsGetResult.Ok)?.body

    override fun getWithStatus(url: String, maxBytes: Int, call: HttpsCall): HttpsGetResult {
        if (!isNetworkAllowed()) return HttpsGetResult.Error
        val deadline = nanoTime() + TimeUnit.MILLISECONDS.toNanos(totalTimeoutMs)
        val address = httpsAddress(url) ?: return HttpsGetResult.Error
        val connection = runCatching { open(address) }.getOrNull() ?: return HttpsGetResult.Error
        if (!call.attach(connection)) return HttpsGetResult.Error
        val remainingMs = TimeUnit.NANOSECONDS.toMillis(deadline - nanoTime())
        if (remainingMs <= 0) return HttpsGetResult.Error.also { connection.disconnect() }
        // A read blocked past the deadline ends when the connection is closed under it.
        val watchdog = NetworkWatchdog.schedule(remainingMs) { connection.disconnect() }
        var cleanEof = false
        return try {
            connection.prepare(timeoutMs)
            connection.setRequestProperty("Accept", accept)
            connection.connect()
            if (!call.stillWanted()) return HttpsGetResult.Error
            val code = connection.responseCode
            when {
                code != HttpURLConnection.HTTP_OK -> {
                    // Anything but 200 (a redirect included, never followed) is not a body. When reusing
                    // connections, drain small error bodies (declared or chunked) so keep-alive sockets stay pooled
                    // across frequent 404s instead of disconnecting and forcing a fresh TLS handshake.
                    if (reuseConnections && !call.isCancelled) {
                        val errorLength = connection.contentLengthLong
                        if (errorLength <= MAX_ERROR_DRAIN_BYTES.toLong()) {
                            val err = connection.errorStream
                            if (err != null) {
                                val drained = err.use {
                                    drainCapped(it, MAX_ERROR_DRAIN_BYTES) { call.isCancelled || nanoTime() - deadline > 0 }
                                }
                                if (drained && !call.isCancelled) cleanEof = true
                            } else if (errorLength == 0L && code >= HttpURLConnection.HTTP_BAD_REQUEST) {
                                cleanEof = true
                            }
                        }
                    }
                    if (code == HttpURLConnection.HTTP_NOT_FOUND && !call.isCancelled) {
                        HttpsGetResult.NotFound
                    } else {
                        HttpsGetResult.Error
                    }
                }
                connection.contentLengthLong > maxBytes -> HttpsGetResult.Error
                else -> {
                    val expectedLength = connection.contentLengthLong
                    val bytes = connection.inputStream.use {
                        readCapped(it, maxBytes, expectedLength) { call.isCancelled || nanoTime() - deadline > 0 }
                    }
                    if (bytes != null && !call.isCancelled) {
                        cleanEof = true
                        HttpsGetResult.Ok(bytes)
                    } else {
                        HttpsGetResult.Error
                    }
                }
            }
        } catch (_: Exception) {
            HttpsGetResult.Error
        } finally {
            watchdog?.cancel(false)
            if (reuseConnections && cleanEof && !call.isCancelled) {
                call.detach()
            } else {
                connection.disconnect()
            }
        }
    }

    /**
     * POSTs [body] (UTF-8) with [headers] to [url] and hands each line of the streamed answer to [onLine], stopping
     * after [maxStreamChars] characters. Connecting may take this client's timeout; each read [readTimeoutMs] and the
     * whole exchange [totalTimeoutMs], which a request may set longer than the client's (an answer that thinks first).
     * Throws [IOException] when the server can't be reached or [call] is cancelled, and [HttpsTimeoutException] once
     * a read or the whole exchange outlives its timeout. Blocking.
     */
    @Throws(IOException::class)
    fun postStreaming(
        url: String,
        headers: Map<String, String>,
        body: String,
        maxStreamChars: Int,
        call: HttpsCall,
        readTimeoutMs: Int = timeoutMs,
        totalTimeoutMs: Long = this.totalTimeoutMs,
        onLine: (String) -> Unit
    ): HttpsResponse {
        if (!isNetworkAllowed()) throw IOException("Network access is blocked by settings")
        val address = httpsAddress(url) ?: throw IOException("Only https addresses are allowed")
        val connection = open(address) ?: throw IOException("Couldn't connect")
        if (!call.attach(connection)) throw IOException("Cancelled")
        val deadline = nanoTime() + TimeUnit.MILLISECONDS.toNanos(totalTimeoutMs)
        val watchdog = NetworkWatchdog.schedule(totalTimeoutMs) { connection.disconnect() }
        var cleanEof = false
        try {
            val bodyBytes = body.toByteArray(Charsets.UTF_8)
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setFixedLengthStreamingMode(bodyBytes.size)
            connection.prepare(timeoutMs, readTimeoutMs)
            for ((name, value) in headers) connection.setRequestProperty(name, value)
            connection.connect()
            if (!call.stillWanted()) throw IOException("Cancelled")
            connection.outputStream.use { it.write(bodyBytes) }
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                val error = runCatching {
                    val err = connection.errorStream
                    if (err != null) {
                        err.use { stream ->
                            val prefix = readPrefixAndDrain(
                                input = stream,
                                maxCaptureBytes = MAX_ERROR_BYTES,
                                maxDrainBytes = if (reuseConnections && !call.isCancelled) MAX_ERROR_DRAIN_BYTES else MAX_ERROR_BYTES
                            ) { call.isCancelled || nanoTime() - deadline > 0 }
                            if (reuseConnections && prefix.reachedEof && !call.isCancelled) {
                                cleanEof = true
                            }
                            prefix.bytes
                        }
                    } else {
                        if (reuseConnections && !call.isCancelled &&
                            connection.contentLengthLong == 0L && code >= HttpURLConnection.HTTP_BAD_REQUEST
                        ) {
                            cleanEof = true
                        }
                        null
                    }
                }.getOrNull()
                return HttpsResponse(code, error?.toString(Charsets.UTF_8).orEmpty())
            }
            InputStreamReader(connection.inputStream, Charsets.UTF_8).use { reader ->
                val buffer = CharArray(8 * 1024)
                val line = StringBuilder()
                var totalChars = 0
                var pendingCr = false
                var limitExceeded = false
                while (!limitExceeded) {
                    if (nanoTime() - deadline > 0) throw HttpsTimeoutException()
                    if (call.isCancelled) throw IOException("Cancelled")
                    val read = reader.read(buffer)
                    if (read < 0) {
                        if (line.isNotEmpty()) {
                            onLine(line.toString())
                        }
                        cleanEof = true
                        break
                    }
                    for (i in 0 until read) {
                        val ch = buffer[i]
                        if (pendingCr) {
                            pendingCr = false
                            if (ch == '\n') {
                                totalChars++
                                if (totalChars > maxStreamChars) {
                                    limitExceeded = true
                                    break
                                }
                                continue
                            }
                        }
                        if (ch == '\n' || ch == '\r') {
                            if (ch == '\r') pendingCr = true
                            if (nanoTime() - deadline > 0) throw HttpsTimeoutException()
                            if (call.isCancelled) throw IOException("Cancelled")
                            onLine(line.toString())
                            line.setLength(0)
                            totalChars++
                            if (totalChars > maxStreamChars) {
                                limitExceeded = true
                                break
                            }
                            continue
                        }
                        totalChars++
                        if (totalChars > maxStreamChars || line.length >= MAX_LINE_CHARS) {
                            limitExceeded = true
                            break
                        }
                        line.append(ch)
                    }
                }
            }
            return HttpsResponse(code)
        } catch (e: SocketTimeoutException) {
            throw HttpsTimeoutException()
        } catch (e: IOException) {
            if (!call.isCancelled && nanoTime() - deadline > 0) throw HttpsTimeoutException()
            throw e
        } finally {
            watchdog?.cancel(false)
            if (reuseConnections && cleanEof && !call.isCancelled) {
                call.detach()
            } else {
                connection.disconnect()
            }
        }
    }

    private fun httpsAddress(url: String): URL? =
        runCatching { URI(url).toURL() }.getOrNull()?.takeIf { it.protocol.equals("https", ignoreCase = true) }

    private fun HttpURLConnection.prepare(timeoutMs: Int, readTimeoutMs: Int = timeoutMs) {
        instanceFollowRedirects = false
        useCaches = false
        connectTimeout = timeoutMs
        readTimeout = readTimeoutMs
        setRequestProperty("User-Agent", USER_AGENT)
    }

    companion object {
        /** Sent instead of Android's default User-Agent; the same for every user and version. */
        const val USER_AGENT = "IntelligentSearch/1.0"

        const val ACCEPT_XML = "application/xml, text/xml"
        const val ACCEPT_JSON = "application/json"
        const val ACCEPT_IMAGE = "image/*"

        private const val MAX_ERROR_BYTES = 8 * 1024
        private const val MAX_ERROR_DRAIN_BYTES = 16 * 1024
        private const val MAX_LINE_CHARS = 256 * 1024

        /**
         * Process-level fail-closed network floor installed at app startup (Tor / Web-Off). Defaults to permissive
         * only in pure-JVM unit tests where no Android process exists.
         */
        @Volatile
        private var processNetworkGate: () -> Boolean = { true }

        fun installProcessNetworkGate(gate: () -> Boolean) {
            processNetworkGate = gate
        }

        /** All of [input], or null as soon as it runs past [maxBytes] (the rest is never read). */
        fun readCapped(input: InputStream, maxBytes: Int): ByteArray? = readCapped(input, maxBytes) { false }

        /** As [readCapped], also giving up (null) once [stop] says the download has taken too long or was cancelled. */
        internal fun readCapped(
            input: InputStream,
            maxBytes: Int,
            expectedBytes: Long = -1L,
            stop: () -> Boolean
        ): ByteArray? {
            val initialSize = if (expectedBytes in 1L..maxBytes.toLong()) {
                expectedBytes.toInt()
            } else {
                minOf(8 * 1024, maxBytes.coerceAtLeast(32))
            }
            val out = ByteArrayOutputStream(initialSize)
            val buffer = ByteArray(8 * 1024)
            while (true) {
                if (stop()) return null
                val read = input.read(buffer)
                if (read < 0) return out.toByteArray()
                if (out.size() + read > maxBytes) return null
                out.write(buffer, 0, read)
            }
        }

        /** Drains [input] to EOF within [maxBytes], returning true only when clean EOF is reached before [stop]. */
        private fun drainCapped(input: InputStream, maxBytes: Int, stop: () -> Boolean): Boolean {
            val buffer = ByteArray(minOf(8 * 1024, maxBytes.coerceAtLeast(1)))
            var total = 0
            while (true) {
                if (stop()) return false
                val read = input.read(buffer)
                if (read < 0) return !stop()
                total += read
                if (total > maxBytes) return false
            }
        }

        private class ErrorPrefixResult(val bytes: ByteArray, val reachedEof: Boolean)

        /**
         * Captures up to [maxCaptureBytes] of [input] and, when [maxDrainBytes] > [maxCaptureBytes], drains
         * remaining bytes up to [maxDrainBytes] so small keep-alive error responses reach clean EOF.
         */
        private fun readPrefixAndDrain(
            input: InputStream,
            maxCaptureBytes: Int,
            maxDrainBytes: Int,
            stop: () -> Boolean
        ): ErrorPrefixResult {
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(minOf(8 * 1024, maxCaptureBytes.coerceAtLeast(1)))
            var total = 0
            var reachedEof = false
            while (total < maxDrainBytes) {
                if (stop()) break
                val remainingDrain = maxDrainBytes - total
                val toRead = minOf(buffer.size, remainingDrain)
                val read = input.read(buffer, 0, toRead)
                if (read < 0) {
                    reachedEof = !stop()
                    break
                }
                if (out.size() < maxCaptureBytes) {
                    val toWrite = minOf(read, maxCaptureBytes - out.size())
                    out.write(buffer, 0, toWrite)
                }
                total += read
            }
            if (!reachedEof && !stop() && maxDrainBytes > maxCaptureBytes && total <= maxDrainBytes) {
                // One extra probe when keep-alive draining landed exactly on the cap boundary.
                val extra = input.read()
                if (extra < 0) reachedEof = !stop()
            }
            return ErrorPrefixResult(out.toByteArray(), reachedEof)
        }
    }
}
