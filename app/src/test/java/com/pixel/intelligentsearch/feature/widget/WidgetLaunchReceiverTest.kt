package com.pixel.intelligentsearch.feature.widget

import android.app.ActivityManager
import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Bundle
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.feature.search.SearchActivity
import com.pixel.intelligentsearch.feature.settings.SettingsActivity
import com.pixel.intelligentsearch.installActivityFor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowAppTask

/**
 * A tap on the home screen's search bar opens the overlay without Pixel Launcher's widget launch animation (a copy of
 * the bar as a lavender bar at the top, a black fill, a dark scrim, a square box over the rounded bar). Tapped as an
 * activity the launcher animates it; tapped as a broadcast the launcher only hands its animation to this app's next
 * activity start (decompiled QuickstepInteractionHandler); a never-shown activity started right after takes it (Android
 * moves the launch cookie to the newest start of the same transition).
 */
@RunWith(RobolectricTestRunner::class)
class WidgetLaunchReceiverTest {

    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @After
    fun tearDown() {
        WidgetLaunchReceiver.onRefreshWidgetsForTest = null
        WidgetLaunchReceiver.clearHomeCache()
    }

    private fun overlay() = Intent(context, WidgetActivity::class.java).apply { identifier = "widget_1_slot_pill" }

    /** Makes [launcherPackage] the home screen. */
    private fun home(launcherPackage: String) {
        val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        installActivityFor(homeIntent, ComponentName(launcherPackage, "$launcherPackage.Home"))
    }

    @Test
    fun withPixelLauncherEveryBarTapIsABroadcast() {
        home("com.google.android.apps.nexuslauncher")
        assertTrue("the launcher animates activity taps", shadowOf(SearchWidgetProvider.overlayPendingIntent(context, 7, overlay())).isBroadcast)
        // Lens, voice and shortcuts too: the launcher would otherwise grow them out of the bar and back into it.
        val web = Intent(Intent.ACTION_WEB_SEARCH).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        assertTrue(shadowOf(SearchWidgetProvider.overlayPendingIntent(context, 8, web)).isBroadcast)
    }

    @Test
    fun withAnotherLauncherTapsStayActivitiesThatAlwaysOpen() {
        home("com.example.launcher")
        assertTrue(shadowOf(SearchWidgetProvider.overlayPendingIntent(context, 7, overlay())).isActivity)
    }

    @Test
    fun theReceiverOpensTheOverlayThenLetsTheSinkTakeTheLaunchAnimation() {
        home("com.google.android.apps.nexuslauncher")
        val pending = SearchWidgetProvider.overlayPendingIntent(context, 9, overlay())
        val broadcast = shadowOf(pending).savedIntent
        WidgetLaunchReceiver().onReceive(context, broadcast)

        // Robolectric hands back the started activities newest first.
        val app = shadowOf(context as Application)
        val second = app.nextStartedActivity
        val first = app.nextStartedActivity
        assertEquals("the overlay first", WidgetActivity::class.java.name, first.component?.className)
        assertTrue("without Android's own motion", first.flags and Intent.FLAG_ACTIVITY_NO_ANIMATION != 0)
        assertEquals("the tap's own identity", "widget_1_slot_pill", first.identifier)
        assertEquals("then the never-shown activity, which takes the launcher's animation", LaunchAnimationSink::class.java.name, second.component?.className)
    }

    @Test
    fun lensVoiceAndShortcutsKeepAndroidsUsualMotion() {
        home("com.google.android.apps.nexuslauncher")
        val lens = Intent(Intent.ACTION_VIEW).setClassName("com.google.ar.lens", "com.google.vr.apps.ornament.app.lens.LensLauncherActivity")
        WidgetLaunchReceiver().onReceive(context, shadowOf(SearchWidgetProvider.overlayPendingIntent(context, 10, lens)).savedIntent)

        val app = shadowOf(context as Application)
        app.nextStartedActivity
        val opened = app.nextStartedActivity
        assertEquals("com.google.ar.lens", opened.component?.packageName)
        assertTrue("its own task", opened.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        assertEquals("only the overlay, which brings its own entrance, opens without motion", 0, opened.flags and Intent.FLAG_ACTIVITY_NO_ANIMATION)
    }

    @Test
    fun discoverPageShortcutOpensDiscoverActivityWithoutWidgetLaunchAnimation() {
        home("com.google.android.apps.nexuslauncher")
        val prefs = context.getSharedPreferences(com.pixel.intelligentsearch.core.data.SettingsManager.PREFS_NAME, Context.MODE_PRIVATE)
        assertEquals("Discover", SearchWidgetProvider.getShortcutDescription(context, "Discover Page", prefs))
        assertEquals("Google Discover", SearchWidgetProvider.getShortcutDescription(context, "Discover", prefs))

        val target = getShortcutIntent(context, "Discover Page")
        assertEquals(com.pixel.intelligentsearch.feature.search.DiscoverActivity::class.java.name, target.component?.className)
        assertEquals(com.pixel.intelligentsearch.feature.search.DiscoverActivity.ACTION_OPEN_DISCOVER, target.action)

        WidgetLaunchReceiver().onReceive(context, shadowOf(SearchWidgetProvider.overlayPendingIntent(context, 11, target)).savedIntent)

        val app = shadowOf(context as Application)
        val second = app.nextStartedActivity
        val first = app.nextStartedActivity
        assertEquals(com.pixel.intelligentsearch.feature.search.DiscoverActivity::class.java.name, first.component?.className)
        assertTrue("Discover brings its own screen without Android's widget zoom", first.flags and Intent.FLAG_ACTIVITY_NO_ANIMATION != 0)
        assertEquals(LaunchAnimationSink::class.java.name, second.component?.className)
    }

    @Test
    fun closeLeftoverOverlayTasksPreservesSettingsAtopOverlayAndClosesPureOverlays() {
        fun makeTask(base: ComponentName, top: ComponentName?): Pair<ActivityManager.AppTask, ShadowAppTask> {
            val info = ActivityManager.RecentTaskInfo().apply {
                baseActivity = base
                topActivity = top
            }
            val task = ShadowAppTask.newInstance()
            val shadow = Shadow.extract<ShadowAppTask>(task)
            shadow.setTaskInfo(info)
            return task to shadow
        }

        val (settingsOnOverlay, settingsShadow) = makeTask(
            base = ComponentName(context, WidgetActivity::class.java),
            top = ComponentName(context, SettingsActivity::class.java)
        )
        val (pureWidgetOverlay, pureWidgetShadow) = makeTask(
            base = ComponentName(context, WidgetActivity::class.java),
            top = ComponentName(context, WidgetActivity::class.java)
        )
        val (nullTopOverlay, nullTopShadow) = makeTask(
            base = ComponentName(context, SearchActivity::class.java),
            top = null
        )

        val am = context.getSystemService(ActivityManager::class.java)
        shadowOf(am).setAppTasks(listOf(settingsOnOverlay, pureWidgetOverlay, nullTopOverlay))

        WidgetLaunchReceiver.closeLeftoverOverlayTasks(context)

        assertFalse("Settings stacked on WidgetActivity must not be killed", settingsShadow.isFinishedAndRemoved)
        assertTrue("Pure leftover WidgetActivity task must be closed", pureWidgetShadow.isFinishedAndRemoved)
        assertTrue("Overlay task with null topActivity must be closed", nullTopShadow.isFinishedAndRemoved)
    }

    @Test
    fun staleBroadcastOnNonPixelLauncherSkipsSinkAndRefreshesWidgets() {
        home("com.google.android.apps.nexuslauncher")
        val broadcast = shadowOf(SearchWidgetProvider.overlayPendingIntent(context, 12, overlay())).savedIntent

        home("com.example.launcher")
        var refreshCount = 0
        WidgetLaunchReceiver.onRefreshWidgetsForTest = { refreshCount++ }

        WidgetLaunchReceiver().onReceive(context, broadcast)

        val app = shadowOf(context as Application)
        val launched = app.nextStartedActivity
        assertEquals(WidgetActivity::class.java.name, launched.component?.className)
        assertNull("Non-Pixel launcher must skip redundant LaunchAnimationSink", app.nextStartedActivity)
        assertEquals("Widgets should refresh back to direct activity PendingIntents", 1, refreshCount)
    }

    @Test
    fun securityExceptionOnStartActivityRefreshesWidgetsWithoutLaunchingSink() {
        home("com.google.android.apps.nexuslauncher")
        val broadcast = shadowOf(SearchWidgetProvider.overlayPendingIntent(context, 13, overlay())).savedIntent
        var refreshCount = 0
        WidgetLaunchReceiver.onRefreshWidgetsForTest = { refreshCount++ }

        val blockingContext = object : ContextWrapper(context) {
            override fun startActivity(intent: Intent?) {
                throw SecurityException("BAL denied")
            }

            override fun startActivity(intent: Intent?, options: Bundle?) {
                throw SecurityException("BAL denied")
            }
        }

        WidgetLaunchReceiver().onReceive(blockingContext, broadcast)

        assertEquals(1, refreshCount)
        assertNull(shadowOf(context as Application).nextStartedActivity)
    }
}
