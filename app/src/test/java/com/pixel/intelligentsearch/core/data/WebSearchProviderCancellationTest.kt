package com.pixel.intelligentsearch.core.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Each keystroke replaces the last query's web suggestion request. The replaced request must stop when cancelled, or
 * the next query's suggestions wait behind it until it times out.
 */
@RunWith(RobolectricTestRunner::class)
class WebSearchProviderCancellationTest {

    /** In-memory connection whose read blocks until [disconnect] closes it, avoiding loopback socket races. */
    private class StalledConnection(
        url: URL,
        private val reading: CountDownLatch,
        private val disconnected: CountDownLatch
    ) : HttpURLConnection(url) {
        override fun connect() {}
        override fun disconnect() = disconnected.countDown()
        override fun usingProxy() = false
        override fun getResponseCode() = HTTP_OK
        override fun getContentLengthLong() = -1L
        override fun getInputStream(): InputStream = object : InputStream() {
            override fun read(): Int = read(ByteArray(1), 0, 1)
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                reading.countDown()
                disconnected.await()
                throw IOException("Socket closed")
            }
        }
    }

    @Before
    fun clearCache() {
        WebSearchProvider.clearCacheForTests()
        WebSearchProvider.openForTests = null
    }

    @After
    fun useTheEngineAgain() {
        WebSearchProvider.openForTests = null
        WebSearchProvider.clearCacheForTests()
    }

    @Test(timeout = 10_000)
    fun aCancelledRequestStopsAtOnce() = runBlocking {
        val reading = CountDownLatch(1)
        val disconnected = CountDownLatch(1)
        WebSearchProvider.openForTests = { url -> StalledConnection(url, reading, disconnected) }

        val request = launch(Dispatchers.IO) {
            WebSearchProvider.getWebSuggestions("stalled query", timeoutMs = 30_000)
        }
        assertTrue("request never reached blocked read", reading.await(5, TimeUnit.SECONDS))
        request.cancelAndJoin()
        assertTrue("cancelling did not disconnect the in-flight connection", disconnected.await(5, TimeUnit.SECONDS))
    }
}
