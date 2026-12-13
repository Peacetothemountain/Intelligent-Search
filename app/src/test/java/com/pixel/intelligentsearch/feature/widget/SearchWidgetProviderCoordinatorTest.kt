package com.pixel.intelligentsearch.feature.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.theme.DynamicThemeDetector
import com.pixel.intelligentsearch.core.theme.ThemeMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class SearchWidgetProviderCoordinatorTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val prefs by lazy { SettingsManager.storedPrefs(context) }

    @Before
    fun setUp() {
        SearchWidgetProvider.publishedPreviews.clear()
        prefs.edit().clear().commit()
    }

    @After
    fun tearDown() {
        SearchWidgetProvider.publishedPreviews.clear()
        prefs.edit().clear().commit()
    }

    @Test
    fun onUpdateFinishesPendingResultEvenWhenEntryPointDispatchFails() {
        val finishCount = AtomicInteger(0)
        val provider = object : SearchWidgetProvider() {
            override fun acquireAsyncHandle(): PendingBroadcastHandle =
                PendingBroadcastHandle { finishCount.incrementAndGet() }
        }

        // Plain Robolectric Application has no Hilt AppEntryPoint, so dispatch fails synchronously;
        // the pending broadcast handle must still finish to avoid Broadcast ANRs.
        provider.onUpdate(context, AppWidgetManager.getInstance(context), intArrayOf(1))

        assertEquals(1, finishCount.get())
    }

    @Test
    fun launchAsyncBroadcastAlwaysFinishesPendingHandleOnExceptionAndCancelledScope() {
        val failureFinishCount = AtomicInteger(0)
        val failureLatch = CountDownLatch(1)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            SearchWidgetProvider.launchAsyncBroadcast(
                context = context,
                handle = SearchWidgetProvider.PendingBroadcastHandle {
                    failureFinishCount.incrementAndGet()
                    failureLatch.countDown()
                },
                errorMessage = "expected test failure",
                scopeProvider = { scope }
            ) {
                throw IllegalStateException("simulated widget render failure")
            }
            assertEquals(true, failureLatch.await(5, TimeUnit.SECONDS))
            assertEquals(1, failureFinishCount.get())
        } finally {
            scope.cancel()
        }

        val cancelledFinishCount = AtomicInteger(0)
        val cancelledScope = CoroutineScope(Job().apply { cancel() })
        SearchWidgetProvider.launchAsyncBroadcast(
            context = context,
            handle = SearchWidgetProvider.PendingBroadcastHandle {
                cancelledFinishCount.incrementAndGet()
            },
            errorMessage = "expected cancelled scope",
            scopeProvider = { cancelledScope }
        ) {
            error("body must not run on a cancelled scope")
        }
        assertEquals(1, cancelledFinishCount.get())
    }

    @Test
    fun runSerializedUpdatePreventsConcurrentOverlappingWidgetRenders() = runBlocking {
        val inFlight = AtomicInteger(0)
        val maxConcurrent = AtomicInteger(0)
        val completed = AtomicInteger(0)

        val jobs = List(6) {
            async(Dispatchers.Default) {
                SearchWidgetProvider.runSerializedUpdate {
                    val active = inFlight.incrementAndGet()
                    maxConcurrent.accumulateAndGet(active) { prev, next -> maxOf(prev, next) }
                    delay(15)
                    completed.incrementAndGet()
                    inFlight.decrementAndGet()
                }
            }
        }
        jobs.awaitAll()

        assertEquals(6, completed.get())
        assertEquals(1, maxConcurrent.get())
    }

    @Test
    fun previewInputsDoesNotChurnOnDarkModeToggleUnderSystemTheme() {
        prefs.edit().putString(SettingsManager.THEME.name, ThemeMode.SYSTEM.storedValue).commit()
        val lightColors = DynamicThemeDetector.resolveWidgetColors(context, isDark = false)
        val darkColors = DynamicThemeDetector.resolveWidgetColors(context, isDark = true)
        val published = mutableListOf<String>()

        SearchWidgetProvider.updateWidgetPickerPreviews(context, prefs, isDark = false, widgetColors = lightColors) { provider, _ ->
            published.add(provider.className)
            true
        }
        assertEquals(2, published.size)

        // Flipping system dark mode while ThemeMode.SYSTEM is active produces the exact same day/night
        // RemoteViews preview and must not burn Android 15+'s setWidgetPreview quota.
        SearchWidgetProvider.updateWidgetPickerPreviews(context, prefs, isDark = true, widgetColors = darkColors) { provider, _ ->
            published.add(provider.className)
            true
        }
        assertEquals(2, published.size)

        SearchWidgetProvider.updateWidgetPickerPreviews(context, prefs, isDark = false, widgetColors = lightColors) { provider, _ ->
            published.add(provider.className)
            true
        }
        assertEquals(2, published.size)

        // An actual design change still republishes only the affected provider.
        prefs.edit()
            .putBoolean("widget_material_design_saved", true)
            .putInt("widget_material_corner_radius", 8)
            .commit()
        SearchWidgetProvider.updateWidgetPickerPreviews(context, prefs, isDark = true, widgetColors = darkColors) { provider, _ ->
            published.add(provider.className)
            true
        }
        assertEquals(3, published.size)
        assertEquals(SearchWidgetMaterialProvider::class.java.name, published.last())
    }
}
