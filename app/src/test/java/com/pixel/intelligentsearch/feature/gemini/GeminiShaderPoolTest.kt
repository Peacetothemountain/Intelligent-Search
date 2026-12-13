package com.pixel.intelligentsearch.feature.gemini

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiShaderPoolTest {

    @Test
    fun poolReusesWarmInstancesAndIgnoresDuplicateReleases() {
        var created = 0
        val pool = BoundedShaderPool(maxPoolSize = 4, idleRetention = 2) {
            "shader-${++created}"
        }

        val acquired = List(4) { requireNotNull(pool.acquire()) }
        assertEquals(4, created)
        assertEquals(4, acquired.map { it.value }.toSet().size)

        acquired.forEach { pool.release(it) }
        assertEquals(4, pool.availableCountForTest())

        // Duplicate release of an already returned checkout must not duplicate entries in the pool.
        pool.release(acquired[0])
        assertEquals(4, pool.availableCountForTest())

        val reacquired = List(4) { requireNotNull(pool.acquire()) }
        assertEquals("reacquire must reuse pooled instances without recompiling", 4, created)
        assertEquals(4, reacquired.map { it.value }.toSet().size)

        // Release and reacquire once, ensuring an old checkout handle cannot release twice.
        val first = reacquired[0]
        pool.release(first)
        val reused = requireNotNull(pool.acquire())
        assertSame(first.value, reused.value)
        assertEquals(0, pool.availableCountForTest())
    }

    @Test
    fun trimIdleRetainsWarmShadersWhileClearEvictsAllAndDropsStaleCheckouts() {
        var created = 0
        val pool = BoundedShaderPool(maxPoolSize = 4, idleRetention = 2) {
            "shader-${++created}"
        }

        val batch = List(4) { requireNotNull(pool.acquire()) }
        batch.forEach { pool.release(it) }
        assertEquals(4, pool.availableCountForTest())

        // Idle trim keeps the configured warm pair so overlay reopen does not recompile.
        pool.trimIdle()
        assertEquals(2, pool.availableCountForTest())

        val warmA = requireNotNull(pool.acquire())
        val warmB = requireNotNull(pool.acquire())
        assertEquals(4, created)

        // Memory-pressure clear drops everything and rejects stale pre-clear returns.
        pool.release(warmA)
        assertEquals(1, pool.availableCountForTest())
        pool.clear()
        assertEquals(0, pool.availableCountForTest())

        pool.release(warmB)
        assertEquals(0, pool.availableCountForTest())

        val fresh = pool.acquire()
        assertNotNull(fresh)
        assertTrue(created == 5)
    }
}
