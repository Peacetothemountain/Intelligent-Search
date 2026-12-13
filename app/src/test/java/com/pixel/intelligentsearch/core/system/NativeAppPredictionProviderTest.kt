package com.pixel.intelligentsearch.core.system

import android.content.Context
import android.graphics.drawable.ColorDrawable
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.core.data.AppItem
import com.pixel.intelligentsearch.core.data.NexusLauncherBridge
import com.pixel.intelligentsearch.core.search.CorpusIndexManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class NativeAppPredictionProviderTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val prefs get() = context.getSharedPreferences(NativeAppPredictionProvider.PREFS_NAME, Context.MODE_PRIVATE)
    private var nowMs = 1_750_000_000_000L

    private val oldApp = app("Old Game", "com.example.oldgame")
    private val newApp = app("Daily Notes", "com.example.dailynotes")
    private val otherApp = app("Weather", "com.example.weather")
    private val allApps = listOf(oldApp, newApp, otherApp)

    private fun app(name: String, pkg: String) =
        AppItem(name = name, packageName = pkg, icon = ColorDrawable(), activityName = "$pkg.Main")

    private fun provider(): NativeAppPredictionProvider = NativeAppPredictionProvider(
        context = context,
        nexusLauncherBridge = NexusLauncherBridge(context),
        corpusIndexManager = dagger.Lazy<CorpusIndexManager> {
            throw UnsupportedOperationException("Usage access unavailable in unit test")
        },
        appScope = CoroutineScope(Dispatchers.Unconfined)
    ).apply {
        clock = { nowMs }
    }

    @Before
    fun clearPrefs() {
        prefs.edit().clear().commit()
    }

    @Test
    fun appsTappedMonthsAgoDecayBelowRecentlyUsedApps() = runBlocking {
        val provider = provider()
        repeat(50) { provider.notifyAppLaunch(oldApp.packageName) }

        nowMs += 90L * 24 * 60 * 60 * 1000
        repeat(2) { provider.notifyAppLaunch(newApp.packageName) }

        val predicted = provider.getPredictedApps(allApps = allApps, limit = 3)
        assertEquals(newApp.packageName, predicted.first().packageName)
        assertTrue(
            "Expected newer app before 90-day-old app: ${predicted.map { it.packageName }}",
            predicted.indexOfFirst { it.packageName == newApp.packageName } <
                predicted.indexOfFirst { it.packageName == oldApp.packageName }
        )
    }

    @Test
    fun retappingAnAncientAppDoesNotResurrectMonthsOldCount() = runBlocking {
        val provider = provider()
        repeat(50) { provider.notifyAppLaunch(oldApp.packageName) }

        nowMs += 180L * 24 * 60 * 60 * 1000
        repeat(5) { provider.notifyAppLaunch(newApp.packageName) }

        // A single launch after 180 days must decay the stale 50-tap weight before adding 1.
        nowMs += 60L * 60 * 1000
        provider.notifyAppLaunch(oldApp.packageName)

        nowMs += 60L * 60 * 1000
        val predicted = provider.getPredictedApps(allApps = allApps, limit = 3)
        assertEquals(newApp.packageName, predicted.first().packageName)
    }

    @Test
    fun legacyCountAndTimePrefsAlsoDecaySmoothly() = runBlocking {
        prefs.edit()
            .putInt("count_${oldApp.packageName}", 40)
            .putLong("time_${oldApp.packageName}", nowMs - 90L * 24 * 60 * 60 * 1000)
            .putInt("count_${newApp.packageName}", 2)
            .putLong("time_${newApp.packageName}", nowMs - 60L * 60 * 1000)
            .commit()

        val predicted = provider().getPredictedApps(allApps = allApps, limit = 3)
        assertEquals(newApp.packageName, predicted.first().packageName)
    }

    @Test
    fun recentFrequencyAndRecencyOrderingHold() = runBlocking {
        val provider = provider()
        repeat(3) { provider.notifyAppLaunch(oldApp.packageName) }

        nowMs += 7L * 24 * 60 * 60 * 1000
        repeat(3) { provider.notifyAppLaunch(newApp.packageName) }
        repeat(6) { provider.notifyAppLaunch(otherApp.packageName) }

        val predicted = provider.getPredictedApps(allApps = allApps, limit = 3)
        assertEquals(
            listOf(otherApp.packageName, newApp.packageName, oldApp.packageName),
            predicted.map { it.packageName }
        )
    }
}
