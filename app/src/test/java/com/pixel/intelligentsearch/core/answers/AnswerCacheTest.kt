package com.pixel.intelligentsearch.core.answers

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Answers are kept for their time to live, in memory and on disk, and the oldest give way first. */
class AnswerCacheTest {

    @get:Rule val folder = TemporaryFolder()

    private var now = 1_000_000L

    @Test
    fun aFreshAnswerComesBackAndAStaleOneDoesNot() {
        val cache = AnswerCache<String>(ttlMs = 60_000, memoryEntries = 4, now = { now })
        cache.put("k", "value")
        assertEquals("value", cache.peek("k"))
        now += 59_999
        assertEquals("value", cache.peek("k"))
        now += 1
        assertNull(cache.peek("k"))
    }

    @Test
    fun theLeastRecentlyUsedAnswerGoesFirst() {
        val cache = AnswerCache<String>(ttlMs = 60_000, memoryEntries = 2, now = { now })
        cache.put("a", "1")
        cache.put("b", "2")
        cache.peek("a")
        cache.put("c", "3")
        assertEquals("1", cache.peek("a"))
        assertNull(cache.peek("b"))
        assertEquals("3", cache.peek("c"))
    }

    @Test
    fun answersOnDiskOutliveTheProcessUntilTheyGoStale() {
        val dir = folder.newFolder("answers")
        AnswerCache<String>(60_000, 4, DiskAnswerCache(dir, 10), now = { now }).put("word", "parsed", body = "raw body")

        // A new process: nothing in memory, the body read back from disk and decoded.
        val reopened = AnswerCache<String>(60_000, 4, DiskAnswerCache(dir, 10), now = { now })
        assertNull(reopened.peek("word"))
        assertEquals("decoded raw body", reopened.get("word") { "decoded $it" })
        // Now it is in memory as well.
        assertEquals("decoded raw body", reopened.peek("word"))

        now += 60_000
        val later = AnswerCache<String>(60_000, 4, DiskAnswerCache(dir, 10), now = { now })
        assertNull(later.get("word") { it })
        assertEquals(0, dir.listFiles()!!.size)
    }

    @Test
    fun expiredCopiesAreDeletedWithoutBeingAskedFor() {
        val dir = folder.newFolder("answers")
        val disk = DiskAnswerCache(dir, 10)
        disk.write("old", "old body", now)
        disk.write("new", "new body", now + 30_000)
        java.io.File(dir, "answer123.tmp").writeText("left behind by a failed write")
        java.io.File(dir, "broken.answer").writeText("no time line")

        now += 60_000
        AnswerCache<String>(60_000, 4, disk, now = { now }).pruneExpired()
        assertNull(disk.read("old", Long.MAX_VALUE, now))
        assertEquals("new body", disk.read("new", 60_000, now)?.body)
        assertEquals(1, dir.listFiles()!!.size)
    }

    @Test
    fun aDiskCopyThatNoLongerDecodesIsDropped() {
        val dir = folder.newFolder("answers")
        AnswerCache<String>(60_000, 4, DiskAnswerCache(dir, 10), now = { now }).put("word", "parsed", body = "raw")
        assertNull(AnswerCache<String>(60_000, 4, DiskAnswerCache(dir, 10), now = { now }).get("word") { null })
        assertEquals(0, dir.listFiles()!!.size)
    }

    @Test
    fun theDiskKeepsOnlyTheNewestEntriesAndNamesNoQuery() {
        val dir = folder.newFolder("answers")
        val disk = DiskAnswerCache(dir, maxEntries = 3)
        // Pin modification times in the past (2s apart) so pruning order never depends on sleep or coarse mtime resolution.
        val baseTime = System.currentTimeMillis() - 60_000L
        val stamped = mutableSetOf<String>()
        for (i in 1..5) {
            disk.write("secret word $i", "body $i", now)
            val created = dir.listFiles()!!.single { it.name !in stamped }
            assertTrue(created.setLastModified(baseTime + i * 2_000L))
            stamped += created.name
        }
        val files = dir.listFiles()!!
        assertEquals(3, files.size)
        assertEquals(0, files.count { "secret" in it.name })
        assertNull(disk.read("secret word 1", 60_000, now))
        assertNull(disk.read("secret word 2", 60_000, now))
        assertEquals("body 3", disk.read("secret word 3", 60_000, now)?.body)
        assertEquals("body 5", disk.read("secret word 5", 60_000, now)?.body)

        disk.clear()
        assertEquals(0, dir.listFiles()!!.size)
    }

    @Test
    fun aMissIsRememberedInMemoryOnly() {
        val dir = folder.newFolder("answers")
        val cache = AnswerCache<Boolean>(60_000, 4, DiskAnswerCache(dir, 10), now = { now })
        cache.putInMemory("nothing", true)
        assertEquals(true, cache.peek("nothing"))
        assertEquals(0, dir.listFiles()!!.size)
    }

    @Test(timeout = 10_000)
    fun singleFlightClearCancelsActiveInFlightRequests() = runBlocking {
        val flights = SingleFlight<String>()
        val started = CountDownLatch(1)
        val blockCancelled = CountDownLatch(1)
        val waiterCancelled = CountDownLatch(1)

        val waiter = launch(Dispatchers.Default) {
            try {
                flights.run("key") {
                    started.countDown()
                    try {
                        awaitCancellation()
                    } finally {
                        blockCancelled.countDown()
                    }
                }
            } catch (_: CancellationException) {
                waiterCancelled.countDown()
            }
        }

        assertTrue("in-flight block never started", started.await(5, TimeUnit.SECONDS))
        flights.clear()
        assertTrue("clear() did not cancel active block", blockCancelled.await(5, TimeUnit.SECONDS))
        assertTrue("clear() did not cancel awaiting deferred", waiterCancelled.await(5, TimeUnit.SECONDS))
        waiter.join()

        assertEquals("fresh", flights.run("key") { "fresh" })
    }

    @Test
    fun diskCacheSurvivesCorruptUtf8AndDeletesCorruptEntry() {
        val dir = folder.newFolder("corrupt_utf8")
        val writer = DiskAnswerCache(dir, 10)
        writer.write("bad-key", "valid initial body", now)
        val cacheFile = dir.listFiles()!!.single()

        cacheFile.writeBytes(
            "$now\n".toByteArray(Charsets.UTF_8) +
                byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0xE2.toByte(), 0x82.toByte())
        )

        val reader = DiskAnswerCache(dir, 10)
        assertNull(reader.read("bad-key", 60_000, now))
        assertEquals("corrupt cache file must be deleted", 0, dir.listFiles()!!.size)
    }

    @Test
    fun diskCachePruneExpiredDeletesCorruptUtf8Files() {
        val dir = folder.newFolder("prune_corrupt")
        val disk = DiskAnswerCache(dir, 10)
        disk.write("good", "good body", now)
        java.io.File(dir, "0123456789abcdef0123456789abcdef01234567.answer")
            .writeBytes("$now\n".toByteArray(Charsets.UTF_8) + byteArrayOf(0xC3.toByte(), 0x28.toByte()))

        disk.pruneExpired(60_000, now)
        assertEquals("good body", disk.read("good", 60_000, now)?.body)
        assertEquals(1, dir.listFiles()!!.size)
    }

    @Test
    fun diskCacheEnforcesUtf8ByteLimitOnWrite() {
        val dir = folder.newFolder("byte_limit")
        val disk = DiskAnswerCache(dir, maxEntries = 4, maxBytes = 32)
        disk.write("euro", "€".repeat(15), now)
        assertNull(disk.read("euro", 60_000, now))
        assertEquals(0, dir.listFiles()!!.size)
    }
}
