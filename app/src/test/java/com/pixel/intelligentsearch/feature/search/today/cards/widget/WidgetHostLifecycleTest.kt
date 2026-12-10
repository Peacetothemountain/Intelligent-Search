package com.pixel.intelligentsearch.feature.search.today.cards.widget

import android.app.Activity
import android.app.Application
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.ServiceConnection
import android.os.Handler
import android.os.HandlerThread
import android.os.Messenger
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.core.system.ComesBackContext
import com.pixel.intelligentsearch.core.system.WaitsForPermissionGrant
import com.pixel.intelligentsearch.core.util.findActivity
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLooper

/**
 * Verifies [LiveWidgetContext] does not retain an [Activity] while preserving [ComesBackContext] launch behavior,
 * [AndroidWidgetCards.stopLive] clears host views when live users drop to zero, and [AndroidWidgetCards.startLive]
 * interrupting a shaped-widget read defers unfinished widget ids until live widgets stop.
 */
@RunWith(RobolectricTestRunner::class)
class WidgetHostLifecycleTest {

    private class WaitingActivity : Activity(), WaitsForPermissionGrant {
        var waiting: Boolean = false
        override fun waitWhileGranting(waiting: Boolean) {
            this.waiting = waiting
        }
    }

    private class RecordingWidgetHost(context: Context, hostId: Int) : DiscoverWidgetHost(context, hostId) {
        var startCalls = 0
        var stopCalls = 0
        var releaseViewsCalls = 0

        override fun startListening() {
            startCalls++
        }

        override fun stopListening() {
            stopCalls++
        }

        override fun releaseViews() {
            releaseViewsCalls++
        }
    }

    @Test
    fun liveWidgetContextDoesNotCaptureActivityAndPreservesComesBack() {
        val controller = Robolectric.buildActivity(WaitingActivity::class.java).setup()
        try {
            val activity = controller.get()
            val comesBack = ComesBackContext(activity, activity)
            val widgetContext = liveWidgetContext(comesBack)

            assertNull("application-scoped widget context must not wrap an Activity", widgetContext.findActivity())

            widgetContext.startActivity(Intent(Intent.ACTION_VIEW))
            assertTrue("ComesBack screen should wait behind launched activity", activity.waiting)
            assertEquals(Intent.ACTION_VIEW, shadowOf(activity).nextStartedActivity?.action)

            widgetContext.clearHost()
            activity.waiting = false
            widgetContext.startActivity(Intent(Intent.ACTION_MAIN))
            assertFalse("cleared host context must not reach detached Activity", activity.waiting)

            val fallback = shadowOf(ApplicationProvider.getApplicationContext<Application>()).nextStartedActivity
            assertEquals(Intent.ACTION_MAIN, fallback?.action)
            assertTrue(
                "application fallback launch must include FLAG_ACTIVITY_NEW_TASK",
                ((fallback?.flags ?: 0) and Intent.FLAG_ACTIVITY_NEW_TASK) != 0
            )
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun stopLiveClearsViewsAndIncrementsClearGenerationOnlyWhenLastUserStops() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val hostRef = AtomicReference<RecordingWidgetHost?>()
        val cards = AndroidWidgetCards(app) { ctx, id ->
            RecordingWidgetHost(ctx, id).also { hostRef.set(it) }
        }
        try {
            cards.startLive()
            waitUntil {
                ShadowLooper.idleMainLooper()
                hostRef.get()?.startCalls == 1
            }
            val host = requireNotNull(hostRef.get())
            assertEquals(1, host.startCalls)
            assertEquals(0, host.stopCalls)
            assertEquals(0, host.releaseViewsCalls)
            assertEquals(0, cards.clearGeneration)

            cards.startLive()
            cards.stopLive()
            assertEquals(0, host.stopCalls)
            assertEquals(0, host.releaseViewsCalls)
            assertEquals(0, cards.clearGeneration)

            cards.stopLive()
            assertEquals(1, host.stopCalls)
            assertEquals(1, host.releaseViewsCalls)
            assertEquals(1, cards.clearGeneration)
        } finally {
            cards.shutdownForTest()
        }
    }

    @Test
    fun startLiveInterruptionDefersAwaitingShapedWidgetRefreshUntilStopLive() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val widgetId = 42
        val providerInfo = AppWidgetProviderInfo().apply {
            provider = ComponentName(app.packageName, "com.example.TestWidgetProvider")
        }
        shadowOf(AppWidgetManager.getInstance(app)).addBoundWidget(widgetId, providerInfo)

        val bindCalls = AtomicInteger(0)
        val unbindCalls = AtomicInteger(0)
        val receivedReads = CopyOnWriteArrayList<List<Int>>()
        val readerThread = HandlerThread("test-widget-reader").apply { start() }
        val readerMessenger = Messenger(
            Handler(readerThread.looper) { msg ->
                if (msg.what == MSG_READ) {
                    msg.data.getIntArray(KEY_IDS)?.let { receivedReads.add(it.toList()) }
                }
                true
            }
        )
        val bindingContext = object : ContextWrapper(app) {
            override fun bindService(
                service: Intent,
                flags: Int,
                executor: Executor,
                conn: ServiceConnection
            ): Boolean {
                val call = bindCalls.incrementAndGet()
                // Hold the first bind unfinished so widgetId stays in awaiting when startLive() interrupts it.
                if (call >= 2) {
                    executor.execute {
                        conn.onServiceConnected(
                            ComponentName(app, WidgetReaderService::class.java),
                            readerMessenger.binder
                        )
                    }
                }
                return true
            }

            override fun unbindService(conn: ServiceConnection) {
                unbindCalls.incrementAndGet()
            }
        }

        val cards = AndroidWidgetCards(bindingContext) { ctx, id -> RecordingWidgetHost(ctx, id) }
        try {
            cards.refresh(listOf(widgetId))
            waitUntil { bindCalls.get() == 1 }

            // Interrupt the in-flight shaped-widget read with a live widget.
            cards.startLive()
            waitUntil { unbindCalls.get() == 1 }

            // Stopping the live widget must re-bind the reader and replay widgetId from deferred.
            cards.stopLive()
            waitUntil { bindCalls.get() >= 2 && receivedReads.any { widgetId in it } }

            assertTrue(
                "interrupted shaped widget id should be re-read after stopLive(); got $receivedReads",
                receivedReads.any { widgetId in it }
            )
        } finally {
            cards.shutdownForTest()
            readerThread.quitSafely()
        }
    }

    private fun waitUntil(timeoutMs: Long = 3_000L, predicate: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        while (!predicate()) {
            assertTrue("Timed out waiting for widget host condition", System.nanoTime() < deadline)
            Thread.sleep(10)
        }
    }
}
