package com.pixel.intelligentsearch.feature.search

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.HiltTestActivity
import com.pixel.intelligentsearch.core.answers.GoogleTranslate
import com.pixel.intelligentsearch.core.answers.LiveAnswer
import com.pixel.intelligentsearch.core.data.DeviceSearchSources
import com.pixel.intelligentsearch.core.data.DeviceSearchSourcesModule
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.put
import com.pixel.intelligentsearch.core.security.SafeWebLaunch
import com.pixel.intelligentsearch.core.system.launchSafeIntent
import com.pixel.intelligentsearch.core.theme.IntelligentSearchTheme
import com.pixel.intelligentsearch.feature.settings.TutorialManager
import com.pixel.intelligentsearch.screenshots.disableHandRolledAnimations
import com.pixel.intelligentsearch.screenshots.settle
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import dagger.hilt.android.testing.UninstallModules
import dagger.hilt.components.SingletonComponent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import javax.inject.Singleton

/**
 * Verifies [openInGoogleTranslate] and [OverlayLiveAnswer] respect Tor Browser routing even when the native
 * Google Translate app is installed.
 */
@HiltAndroidTest
@UninstallModules(DeviceSearchSourcesModule::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, qualifiers = "w412dp-h915dp-xhdpi")
class OverlayLiveAnswerTest {

    @Module
    @InstallIn(SingletonComponent::class)
    object FakeSourcesModule {
        @Provides
        @Singleton
        fun provideSources(): DeviceSearchSources = FakeDeviceSearchSources()
    }

    @get:Rule(order = 0) val hilt = HiltAndroidRule(this)
    @get:Rule(order = 1) val compose = createAndroidComposeRule<HiltTestActivity>()

    private val appContext get() = ApplicationProvider.getApplicationContext<Application>()
    private val prefs get() = appContext.getSharedPreferences(SettingsManager.PREFS_NAME, Context.MODE_PRIVATE)

    @Before
    fun setUp() {
        hilt.inject()
        disableHandRolledAnimations()
        prefs.edit().clear().commit()
        TutorialManager.completeTutorial(prefs)
        prefs.edit().put(SettingsManager.SEARCH_WEB_SUGGESTIONS, false).commit()
    }

    private fun installGoogleTranslate() {
        val component = ComponentName(GoogleTranslate.PACKAGE, "${GoogleTranslate.PACKAGE}.TranslateActivity")
        shadowOf(appContext.packageManager).apply {
            addActivityIfNotPresent(component)
            addIntentFilterForActivity(
                component,
                IntentFilter(Intent.ACTION_VIEW).apply {
                    addCategory(Intent.CATEGORY_DEFAULT)
                    addDataScheme("https")
                    addDataAuthority("translate.google.com", null)
                }
            )
            addIntentFilterForActivity(
                component,
                IntentFilter(Intent.ACTION_SEND).apply {
                    addCategory(Intent.CATEGORY_DEFAULT)
                    addDataType("text/plain")
                }
            )
            getInternalMutablePackageInfo(GoogleTranslate.PACKAGE)?.activities?.forEach { it.exported = true }
        }
    }

    private fun installTorBrowser() {
        val tor = ComponentName(SafeWebLaunch.TOR_BROWSER_PACKAGES.first(), "org.torproject.torbrowser.App")
        shadowOf(appContext.packageManager).apply {
            addActivityIfNotPresent(tor)
            addIntentFilterForActivity(tor, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) })
            addIntentFilterForActivity(
                tor,
                IntentFilter(Intent.ACTION_VIEW).apply {
                    addCategory(Intent.CATEGORY_DEFAULT)
                    addCategory(Intent.CATEGORY_BROWSABLE)
                    addDataScheme("https")
                }
            )
        }
    }

    private fun drainStartedActivities() {
        while (shadowOf(compose.activity).nextStartedActivity != null) {}
        while (shadowOf(appContext).nextStartedActivity != null) {}
    }

    @Test
    fun openInGoogleTranslateUnderTorSkipsInstalledTranslateAppAndRoutesToTorBrowser() {
        installGoogleTranslate()
        installTorBrowser()
        drainStartedActivities()

        val expectedUrl = GoogleTranslate.webAddress("good morning", null, "es")
        for (torEngine in listOf("Tor Project", "Tor Browser")) {
            val openedAddresses = mutableListOf<String>()
            openInGoogleTranslate(appContext, torEngine, "good morning", null, "es") { address ->
                openedAddresses += address
                val launch = SafeWebLaunch.forAddress(appContext, address, torEngine)
                assertTrue("Expected SafeWebLaunch.Launch.Open for $torEngine", launch is SafeWebLaunch.Launch.Open)
                launchSafeIntent(appContext, (launch as SafeWebLaunch.Launch.Open).intent)
            }

            assertEquals(listOf(expectedUrl), openedAddresses)
            val started = shadowOf(appContext).nextStartedActivity
            assertNotNull("Expected Tor Browser intent for $torEngine", started)
            assertEquals(Intent.ACTION_VIEW, started.action)
            assertEquals(SafeWebLaunch.TOR_BROWSER_PACKAGES.first(), started.`package`)
            assertNotEquals(GoogleTranslate.PACKAGE, started.`package`)
            assertEquals(expectedUrl, started.dataString)
            assertNull(shadowOf(appContext).nextStartedActivity)
        }
    }

    @Test
    fun openInGoogleTranslateUnderTorWithoutTorBrowserNeverFallsBackToTranslateApp() {
        installGoogleTranslate()
        drainStartedActivities()

        val expectedUrl = GoogleTranslate.webAddress("hello", "en", "es")
        val openedAddresses = mutableListOf<String>()
        var launchResult: SafeWebLaunch.Launch? = null

        openInGoogleTranslate(appContext, "Tor Project", "hello", "en", "es") { address ->
            openedAddresses += address
            launchResult = SafeWebLaunch.forAddress(appContext, address, "Tor Project")
        }

        assertEquals(listOf(expectedUrl), openedAddresses)
        assertEquals(SafeWebLaunch.Launch.NeedsTorBrowser, launchResult)
        assertNull("Native Google Translate app must never open under Tor", shadowOf(appContext).nextStartedActivity)
    }

    @Test
    fun openInGoogleTranslateWithoutTorStillUsesInstalledTranslateApp() {
        installGoogleTranslate()
        drainStartedActivities()

        val openedAddresses = mutableListOf<String>()
        openInGoogleTranslate(appContext, "Google", "hello", null, "es") { address ->
            openedAddresses += address
        }

        assertTrue("Web fallback must not be used when native Translate app handles non-Tor launch", openedAddresses.isEmpty())
        val started = shadowOf(appContext).nextStartedActivity
        assertNotNull(started)
        assertEquals(GoogleTranslate.PACKAGE, started.`package`)
        assertEquals(Intent.ACTION_VIEW, started.action)
        assertEquals(GoogleTranslate.webAddress("hello", null, "es"), started.dataString)
    }

    @Test
    fun translationCardInOverlayUnderTorRoutesToTorBrowserEvenWhenTranslateAppIsInstalled() {
        installGoogleTranslate()
        installTorBrowser()
        prefs.edit().put(SettingsManager.SEARCH_ENGINE, "Tor Project").commit()
        drainStartedActivities()

        compose.mainClock.autoAdvance = false
        var vm: SearchViewModel? = null
        compose.setContent {
            IntelligentSearchTheme(darkTheme = false) {
                val viewModel: SearchViewModel = hiltViewModel()
                vm = viewModel
                LaunchedEffect(Unit) { viewModel.onQueryChanged("translate hello to spanish") }
                SearchOverlayScreen(
                    onOpenSettings = {},
                    onLaunchApp = { _, _, _, _ -> true },
                    viewModel = viewModel,
                    isKeyboardDisabled = true
                )
            }
        }
        compose.settle()
        vm!!.awaitState("translation live answer") { it.liveAnswer is LiveAnswer.Translation }
        compose.settle()

        compose.onNodeWithText("Open in Google Translate").performClick()
        compose.settle()

        val started = shadowOf(compose.activity).nextStartedActivity ?: shadowOf(appContext).nextStartedActivity
        assertNotNull("Expected Tor Browser launch from TranslationOneBox under Tor", started)
        assertEquals(Intent.ACTION_VIEW, started.action)
        assertEquals(SafeWebLaunch.TOR_BROWSER_PACKAGES.first(), started.`package`)
        assertNotEquals(GoogleTranslate.PACKAGE, started.`package`)
        assertEquals(GoogleTranslate.webAddress("hello", null, "es"), started.dataString)
    }
}
