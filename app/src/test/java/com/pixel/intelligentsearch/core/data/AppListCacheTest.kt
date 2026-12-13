package com.pixel.intelligentsearch.core.data

import android.content.Context
import android.graphics.drawable.ColorDrawable
import androidx.test.core.app.ApplicationProvider
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The cached list of installed apps that search, the widget and the quick apps all read. */
@RunWith(RobolectricTestRunner::class)
class AppListCacheTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val deviceScanner = SystemDataProvider.appScanner
    private val scans = AtomicInteger()
    private val camera = AppItem("Camera", "com.example.camera", ColorDrawable())

    @Before fun countScans() {
        SystemDataProvider.invalidateAppsCache()
        SystemDataProvider.appScanner = { _, _ ->
            scans.incrementAndGet()
            listOf(camera)
        }
    }

    @After fun restore() {
        SystemDataProvider.onAppsLockContended = null
        SystemDataProvider.appScanner = deviceScanner
        SystemDataProvider.invalidateAppsCache()
    }

    @Test(timeout = 10_000)
    fun callersThatArriveTogetherShareOneScan() = runBlocking {
        val firstEnteredScan = CompletableDeferred<Unit>()
        val secondContended = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        SystemDataProvider.onAppsLockContended = { secondContended.complete(Unit) }
        SystemDataProvider.appScanner = { _, _ ->
            scans.incrementAndGet()
            firstEnteredScan.complete(Unit)
            release.await()
            listOf(camera)
        }
        // The overlay, the index and the widget all ask at start-up, before any scan has finished.
        val first = async(Dispatchers.Default) { SystemDataProvider.getAllApps(context) }
        firstEnteredScan.await()

        val second = async(Dispatchers.Default) { SystemDataProvider.getAllApps(context) }
        secondContended.await()
        assertEquals(1, scans.get())

        release.complete(Unit)

        val firstApps = first.await()
        val secondApps = second.await()
        assertEquals(listOf(camera), firstApps)
        assertEquals(listOf(camera), secondApps)
        assertSame(firstApps, secondApps)
        assertEquals(1, scans.get())
    }

    @Test
    fun aForcedRefreshScansAgainWhileOthersReadTheCache() = runBlocking {
        SystemDataProvider.getAllApps(context)
        SystemDataProvider.getAllApps(context)
        assertEquals(1, scans.get())

        SystemDataProvider.getAllApps(context, forceRefresh = true)
        assertEquals(2, scans.get())
    }
}
