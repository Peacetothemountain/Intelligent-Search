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
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import android.view.View
import android.view.ViewGroup
import android.widget.RemoteViews
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.core.system.ComesBackContext
import com.pixel.intelligentsearch.core.system.WaitsForPermissionGrant
import com.pixel.intelligentsearch.core.util.findActivity
import com.pixel.intelligentsearch.feature.search.today.cards.AppCardState
import com.pixel.intelligentsearch.feature.search.today.cards.SnapLayout
import com.pixel.intelligentsearch.feature.search.today.cards.SnapModel
import com.pixel.intelligentsearch.installActivityFor
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.AppWidgetProviderInfoBuilder
import org.robolectric.shadows.ShadowLooper

/**
 * Verifies [LiveWidgetContext] does not retain an [Activity] while preserving [ComesBackContext] launch behavior,
 * [AndroidWidgetCards.stopLive] clears host views when live users drop to zero, shaped-card refreshes are not starved
 * while [AndroidWidgetCards.startLive] is active, persisted verdicts filter [AndroidWidgetCards.choices], and
 * [WidgetReaderCore] inflates [RemoteViews] on the main looper.
 */
@RunWith(RobolectricTestRunner::class)
class WidgetHostLifecycleTest {

    @Before
    @After
    fun clearWidgetCardCache() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        File(app.noBackupFilesDir, "discover_app_cards.json").delete()
    }

    private class WaitingActivity : Activity(), WaitsForPermissionGrant {
        var waiting: Boolean = false
        override fun waitWhileGranting(waiting: Boolean) {
            this.waiting = waiting
        }
    }

    private open class RecordingWidgetHost(context: Context, hostId: Int) : DiscoverWidgetHost(context, hostId) {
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
            waitUntil { (hostRef.get()?.startCalls ?: 0) >= 1 }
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
            waitUntil { bindCalls.get() >= 1 }

            // Interrupt the in-flight shaped-widget read with a live widget.
            cards.startLive()
            waitUntil { unbindCalls.get() >= 1 }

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

    @Test
    fun shapedWidgetRefreshSucceedsWhileStartLiveIsActiveWithoutStarvation() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val liveWidgetId = 10
        val shapedWidgetId = 77
        val providerInfo = AppWidgetProviderInfo().apply {
            provider = ComponentName(app.packageName, "com.example.ShapedWidgetProvider")
        }
        shadowOf(AppWidgetManager.getInstance(app)).addBoundWidget(shapedWidgetId, providerInfo)

        val receivedHostReads = CopyOnWriteArrayList<List<Int>>()
        val receivedViewReads = CopyOnWriteArrayList<Int>()
        val capturedIds = CopyOnWriteArrayList<Int>()
        val readerThread = HandlerThread("test-live-shaped-reader").apply { start() }
        val readerMessenger = Messenger(
            Handler(readerThread.looper) { msg ->
                when (msg.what) {
                    MSG_READ -> msg.data.getIntArray(KEY_IDS)?.let { receivedHostReads.add(it.toList()) }
                    MSG_READ_VIEWS -> {
                        val id = msg.data.getInt(KEY_ID)
                        receivedViewReads.add(id)
                        val reply = Message.obtain(null, MSG_CARD).apply {
                            data = Bundle().apply {
                                putInt(KEY_ID, id)
                                putString(KEY_VERDICT, ReadVerdict.GOOD.name)
                                putString(KEY_MODEL, SnapCodec.encode(SnapModel(SnapLayout.HERO, hero = "72°"), withFrom = false).toString())
                                putString(KEY_FP, "abc123")
                            }
                        }
                        msg.replyTo?.send(reply)
                    }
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
                executor.execute {
                    conn.onServiceConnected(
                        ComponentName(app, WidgetReaderService::class.java),
                        readerMessenger.binder
                    )
                }
                return true
            }

            override fun unbindService(conn: ServiceConnection) = Unit
        }

        val hostRef = AtomicReference<RecordingWidgetHost?>()
        val cards = AndroidWidgetCards(bindingContext) { ctx, id ->
            object : RecordingWidgetHost(ctx, id) {
                override fun captureWidget(
                    context: Context,
                    appWidgetId: Int,
                    info: AppWidgetProviderInfo,
                    onRemoteViews: (RemoteViews?) -> Unit
                ): CaptureHandle {
                    capturedIds.add(appWidgetId)
                    onRemoteViews(RemoteViews(app.packageName, 0))
                    return CaptureHandle {}
                }
            }.also { hostRef.set(it) }
        }
        try {
            cards.startLive(liveWidgetId)
            waitUntil { (hostRef.get()?.startCalls ?: 0) >= 1 }

            // Refresh a shaped card while a live widget stays visible (without ever calling stopLive).
            cards.refresh(listOf(shapedWidgetId))
            waitUntil { cards.cards.value[shapedWidgetId]?.state == AppCardState.READY }

            val refreshed = cards.cards.value[shapedWidgetId]
            assertNotNull("shaped card must refresh while live widget is active", refreshed)
            assertEquals(AppCardState.READY, refreshed?.state)
            assertEquals("72°", refreshed?.model?.hero)
            assertTrue("shaped widget should be captured through the listening live host", shapedWidgetId in capturedIds)
            assertTrue("captured RemoteViews should be forwarded via MSG_READ_VIEWS", shapedWidgetId in receivedViewReads)
            assertTrue("reader must not start host listening via MSG_READ while live host is active", receivedHostReads.isEmpty())
            assertEquals("live host must remain listening", 0, hostRef.get()?.stopCalls)
        } finally {
            cards.shutdownForTest()
            readerThread.quitSafely()
        }
    }

    @Test
    fun choicesExcludesVerdictedProvidersAndRestoresAfterGoodRead() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val goodProvider = installWidgetProvider(app, "com.example.good", "Good App", "Good Widget")
        val staticProvider = installWidgetProvider(app, "com.example.staticapp", "Static App", "Static Widget")
        val pictureProvider = installWidgetProvider(app, "com.example.pictureapp", "Picture App", "Picture Widget")

        val cacheFile = File(app.noBackupFilesDir, "discover_app_cards.json")
        cacheFile.parentFile?.mkdirs()
        cacheFile.writeText(
            JSONObject()
                .put("v", 1)
                .put(
                    "verdicts",
                    JSONObject()
                        .put(staticProvider.provider.flattenToString(), "static")
                        .put(pictureProvider.provider.flattenToString(), "picture")
                )
                .toString()
        )

        val staticWidgetId = 91
        shadowOf(AppWidgetManager.getInstance(app)).addBoundWidget(staticWidgetId, staticProvider)

        val readerThread = HandlerThread("test-verdict-reader").apply { start() }
        val readerMessenger = Messenger(
            Handler(readerThread.looper) { msg ->
                if (msg.what == MSG_READ) {
                    val reply = Message.obtain(null, MSG_CARD).apply {
                        data = Bundle().apply {
                            putInt(KEY_ID, staticWidgetId)
                            putString(KEY_VERDICT, ReadVerdict.GOOD.name)
                            putString(KEY_MODEL, SnapCodec.encode(SnapModel(SnapLayout.HERO, hero = "12"), withFrom = false).toString())
                            putString(KEY_FP, "goodfp")
                        }
                    }
                    msg.replyTo?.send(reply)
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
                executor.execute {
                    conn.onServiceConnected(
                        ComponentName(app, WidgetReaderService::class.java),
                        readerMessenger.binder
                    )
                }
                return true
            }

            override fun unbindService(conn: ServiceConnection) = Unit
        }

        val cards = AndroidWidgetCards(bindingContext) { ctx, id -> RecordingWidgetHost(ctx, id) }
        try {
            val initialChoices = runBlocking { cards.choices() }.map { it.provider }
            assertTrue("good provider should appear in choices", goodProvider.provider in initialChoices)
            assertFalse("static-verdict provider must be excluded from choices", staticProvider.provider in initialChoices)
            assertFalse("picture-verdict provider must be excluded from choices", pictureProvider.provider in initialChoices)

            // A subsequent GOOD read clears the persisted verdict and restores the provider to choices().
            cards.refresh(listOf(staticWidgetId))
            waitUntil { cards.cards.value[staticWidgetId]?.state == AppCardState.READY }

            val updatedChoices = runBlocking { cards.choices() }.map { it.provider }
            assertTrue("provider with a GOOD read should be restored to choices", staticProvider.provider in updatedChoices)
            assertFalse("picture-verdict provider should remain excluded", pictureProvider.provider in updatedChoices)
        } finally {
            cards.shutdownForTest()
            readerThread.quitSafely()
        }
    }

    @Test
    fun widgetReaderCoreInflatesRemoteViewsOnMainLooper() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val widgetId = 88
        val providerInfo = AppWidgetProviderInfo().apply {
            provider = ComponentName(app.packageName, "com.example.MainLooperWidget")
        }
        shadowOf(AppWidgetManager.getInstance(app)).addBoundWidget(widgetId, providerInfo)

        val inflateLooper = AtomicReference<Looper?>()
        val emitted = AtomicReference<SnapCandidate?>()
        val core = WidgetReaderCore(app) { id, read ->
            if (id == widgetId) emitted.set(read)
        }
        try {
            val fakeRemoteViews = object : RemoteViews(app.packageName, 0) {
                override fun apply(context: Context, parent: ViewGroup?): View {
                    inflateLooper.set(Looper.myLooper())
                    return TextView(context).apply {
                        text = "42%"
                        textSize = 24f
                    }
                }
            }

            // Trigger from a background thread to prove inflation still hops onto Looper.getMainLooper().
            val caller = Thread { core.readRemoteViews(widgetId, fakeRemoteViews) }
            caller.start()
            caller.join(2_000L)

            waitUntil { emitted.get() != null }

            assertSame(
                "RemoteViews.apply must run on the main looper",
                Looper.getMainLooper(),
                inflateLooper.get()
            )
            assertEquals(ReadVerdict.GOOD, emitted.get()?.verdict)
            assertEquals("42%", emitted.get()?.model?.hero)
        } finally {
            core.stop()
        }
    }

    private fun installWidgetProvider(
        app: Application,
        pkg: String,
        appLabel: String,
        widgetLabel: String
    ): AppWidgetProviderInfo {
        installActivityFor(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
            ComponentName(pkg, "$pkg.MainActivity"),
            label = appLabel
        )
        val providerComponent = ComponentName(pkg, "$pkg.WidgetProvider")
        val info = AppWidgetProviderInfoBuilder.newBuilder()
            .setProviderInfo(
                ActivityInfo().apply {
                    packageName = pkg
                    name = providerComponent.className
                    nonLocalizedLabel = widgetLabel
                    applicationInfo = ApplicationInfo().apply {
                        packageName = pkg
                        nonLocalizedLabel = appLabel
                    }
                }
            )
            .build()
            .apply {
                provider = providerComponent
                widgetCategory = AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN
            }
        shadowOf(AppWidgetManager.getInstance(app))
            .addInstalledProvidersForProfile(Process.myUserHandle(), info)
        return info
    }

    private fun waitUntil(timeoutMs: Long = 5_000L, predicate: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        while (true) {
            ShadowLooper.idleMainLooper()
            if (predicate()) return
            assertTrue("Timed out waiting for widget host condition", System.nanoTime() < deadline)
            Thread.sleep(10)
        }
    }
}
