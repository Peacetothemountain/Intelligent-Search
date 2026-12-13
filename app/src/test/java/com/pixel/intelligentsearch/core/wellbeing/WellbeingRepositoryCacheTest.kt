package com.pixel.intelligentsearch.core.wellbeing

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Process
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowUsageStatsManager.EventBuilder
import org.robolectric.shadows.ShadowUsageStatsManager.UsageStatsBuilder
import java.time.LocalDate
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
class WellbeingRepositoryCacheTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val usage get() = context.getSystemService(UsageStatsManager::class.java)
    private val zone: ZoneId get() = ZoneId.systemDefault()
    private val today = LocalDate.of(2026, 10, 29)
    private val pkg = "com.example.notes"

    @Before
    fun setUp() {
        runBlocking {
            shadowOf(context.getSystemService(AppOpsManager::class.java))
                .setMode(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName, AppOpsManager.MODE_ALLOWED)
            val main = ComponentName(pkg, "$pkg.Main")
            shadowOf(context.packageManager).apply {
                addActivityIfNotPresent(main)
                addIntentFilterForActivity(main, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) })
            }
            WellbeingRepository(context).clearHistory()
        }
    }

    @After
    fun tearDown() {
        runBlocking {
            WellbeingRepository(context).clearHistory()
        }
    }

    private fun at(hour: Int, minute: Int, second: Int = 0): Long =
        today.atTime(hour, minute, second).atZone(zone).toInstant().toEpochMilli()

    private fun addDailyFile(beginMs: Long, endMs: Long) {
        shadowOf(usage).addUsageStats(
            UsageStatsManager.INTERVAL_DAILY,
            UsageStatsBuilder.newBuilder()
                .setPackageName(pkg)
                .setFirstTimeStamp(beginMs)
                .setLastTimeStamp(endMs)
                .setLastTimeUsed(endMs)
                .setTotalTimeInForeground(60_000L)
                .build()
        )
    }

    private fun addAppEvent(type: Int, timeMs: Long) {
        shadowOf(usage).addEvent(
            EventBuilder.buildEvent()
                .setPackage(pkg)
                .setClass("$pkg.Main")
                .setEventType(type)
                .setTimeStamp(timeMs)
                .build()
        )
    }

    @Test
    fun phoneFilesCacheReusesWithinTtlAndRefreshesAfterTtl() = runBlocking {
        val repo = WellbeingRepository(context)
        val t0 = at(10, 0)
        addDailyFile(at(0, 0), t0)
        addAppEvent(UsageEvents.Event.ACTIVITY_RESUMED, at(9, 50))
        addAppEvent(UsageEvents.Event.ACTIVITY_STOPPED, at(9, 55))

        assertNotNull(repo.load(nowMs = t0))
        assertEquals(t0, repo.phoneFilesFetchedAtMs())

        // Within TTL with fresh activity events: cached daily file metadata is reused.
        val t1 = t0 + 2 * 60_000L
        addAppEvent(UsageEvents.Event.ACTIVITY_RESUMED, t0 + 30_000L)
        addAppEvent(UsageEvents.Event.ACTIVITY_STOPPED, t0 + 90_000L)
        assertNotNull(repo.load(nowMs = t1))
        assertEquals(t0, repo.phoneFilesFetchedAtMs())

        // Past PHONE_FILES_TTL_MS: mid-day rollover files are picked up on refresh.
        val t2 = t0 + WellbeingRepository.PHONE_FILES_TTL_MS + 1_000L
        addDailyFile(at(10, 5), t2)
        assertNotNull(repo.load(nowMs = t2))
        assertEquals(t2, repo.phoneFilesFetchedAtMs())
    }

    @Test
    fun phoneFilesCacheInvalidatesOnForceRefreshBackwardClockAndExplicitInvalidation() = runBlocking {
        val repo = WellbeingRepository(context)
        val t0 = at(11, 0)
        addDailyFile(at(0, 0), t0)
        addAppEvent(UsageEvents.Event.ACTIVITY_RESUMED, at(10, 50))
        addAppEvent(UsageEvents.Event.ACTIVITY_STOPPED, at(10, 55))

        assertNotNull(repo.load(nowMs = t0))
        assertEquals(t0, repo.phoneFilesFetchedAtMs())

        // Manual reload via forceRefresh bypasses the TTL.
        val t1 = t0 + 30_000L
        assertNotNull(repo.load(nowMs = t1, forceRefresh = true))
        assertEquals(t1, repo.phoneFilesFetchedAtMs())

        // Backward clock jump invalidates the cache immediately.
        val tBack = t0 + 10_000L
        assertNotNull(repo.load(nowMs = tBack))
        assertEquals(tBack, repo.phoneFilesFetchedAtMs())

        // Explicit invalidation forces a fresh query on the next load.
        repo.invalidatePhoneFilesCache()
        val tNext = tBack + 15_000L
        assertNotNull(repo.load(nowMs = tNext))
        assertEquals(tNext, repo.phoneFilesFetchedAtMs())
    }

    @Test
    fun emptyIncrementalDeltaAfterGapTriggersImmediateRolloverRefreshWithinTtl() = runBlocking {
        val repo = WellbeingRepository(context)
        val t0 = at(10, 30)
        addDailyFile(at(0, 0), t0)
        addAppEvent(UsageEvents.Event.ACTIVITY_RESUMED, at(10, 10))
        addAppEvent(UsageEvents.Event.ACTIVITY_STOPPED, at(10, 20))

        assertNotNull(repo.load(nowMs = t0))
        assertEquals(t0, repo.phoneFilesFetchedAtMs())

        // Simulate a mid-day file rollover 2 minutes later (still under the 5-minute TTL) with no events returned from the stale range.
        val t1 = t0 + 2 * 60_000L
        addDailyFile(at(10, 31), t1)
        assertNotNull(repo.load(nowMs = t1))
        assertEquals(t1, repo.phoneFilesFetchedAtMs())
    }
}
