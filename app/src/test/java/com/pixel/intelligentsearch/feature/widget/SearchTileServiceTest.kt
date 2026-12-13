package com.pixel.intelligentsearch.feature.widget

import android.app.ActivityOptions
import android.app.Application
import android.content.ComponentName
import android.os.Build
import android.service.quicksettings.Tile
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

/**
 * Verifies [SearchTileService] M3 resting state, wallpaper-hold opt-out on launch intents,
 * 600ms launch cooldown, keyguard unlock-and-run flow, and API 36+ BAL options in [BackgroundLaunchOptions].
 */
@RunWith(RobolectricTestRunner::class)
class SearchTileServiceTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        SearchTileService.resetCooldownForTest()
    }

    @After
    fun tearDown() {
        SearchTileService.resetCooldownForTest()
    }

    @Test
    fun onStartListeningSetsInactiveTileStateAndMetadata() {
        val service = Robolectric.setupService(SearchTileService::class.java)
        service.onStartListening()

        val tile = service.qsTile
        assertNotNull(tile)
        assertEquals(Tile.STATE_INACTIVE, tile.state)
        assertNotNull(tile.label)
        assertNotNull(tile.subtitle)
        assertNotNull(tile.contentDescription)
        assertNotNull(tile.icon)
    }

    @Test
    @Config(sdk = [35])
    fun onStartListeningOnApi35BindsActivityLaunchForClickWithInactiveState() {
        val service = Robolectric.setupService(SearchTileService::class.java)
        service.onStartListening()

        val tile = service.qsTile
        assertNotNull(tile)
        assertEquals(Tile.STATE_INACTIVE, tile.state)

        val clickLaunch = requireNotNull(tile.activityLaunchForClick)
        assertTrue(clickLaunch.isImmutable)
        val savedIntent = shadowOf(clickLaunch).savedIntent
        assertEquals(ComponentName(service, WidgetActivity::class.java), savedIntent.component)
        assertEquals(SearchTileService.ACTION_QUICK_TILE_LAUNCH, savedIntent.action)
        assertTrue(savedIntent.getBooleanExtra(WidgetActivity.EXTRA_DISABLE_WALLPAPER_HOLD, false))
    }

    @Test
    fun launchIntentAndPendingIntentCarryDisableWallpaperHoldExtra() {
        val service = Robolectric.setupService(SearchTileService::class.java)

        val intent = service.launchIntent()
        assertEquals(ComponentName(service, WidgetActivity::class.java), intent.component)
        assertEquals(SearchTileService.ACTION_QUICK_TILE_LAUNCH, intent.action)
        assertTrue(intent.getBooleanExtra(WidgetActivity.EXTRA_DISABLE_WALLPAPER_HOLD, false))

        val pending = service.launchPendingIntent()
        assertTrue(pending.isImmutable)
        assertTrue(shadowOf(pending).isActivity)
        val savedIntent = shadowOf(pending).savedIntent
        assertEquals(ComponentName(service, WidgetActivity::class.java), savedIntent.component)
        assertTrue(savedIntent.getBooleanExtra(WidgetActivity.EXTRA_DISABLE_WALLPAPER_HOLD, false))
    }

    @Test
    fun onClickEnforcesSixHundredMillisecondCooldown() {
        val service = Robolectric.setupService(SearchTileService::class.java)

        service.onClick()
        val firstLaunch = shadowOf(app).nextStartedActivity
        assertNotNull("First tile click should launch WidgetActivity", firstLaunch)
        assertEquals(ComponentName(service, WidgetActivity::class.java), firstLaunch.component)
        assertTrue(firstLaunch.getBooleanExtra(WidgetActivity.EXTRA_DISABLE_WALLPAPER_HOLD, false))

        // Immediate repeat click within cooldown is ignored.
        service.onClick()
        assertNull("Repeat click within 600ms must be throttled", shadowOf(app).nextStartedActivity)

        // Still inside the 600ms cooldown window.
        ShadowSystemClock.advanceBy(Duration.ofMillis(SearchTileService.LAUNCH_COOLDOWN_MS - 1L))
        service.onClick()
        assertNull("Click at 599ms must still be throttled", shadowOf(app).nextStartedActivity)

        // Once 600ms has elapsed, the next click launches again.
        ShadowSystemClock.advanceBy(Duration.ofMillis(1L))
        service.onClick()
        val secondLaunch = shadowOf(app).nextStartedActivity
        assertNotNull("Click after 600ms cooldown should launch WidgetActivity", secondLaunch)
        assertEquals(ComponentName(service, WidgetActivity::class.java), secondLaunch.component)
        assertTrue(secondLaunch.getBooleanExtra(WidgetActivity.EXTRA_DISABLE_WALLPAPER_HOLD, false))
    }

    @Test
    fun onClickBehindKeyguardUsesUnlockAndRunBeforeLaunching() {
        val service = Robolectric.setupService(SearchTileService::class.java)
        shadowOf(service).setLocked(true)
        assertTrue(service.isLocked)

        service.onClick()

        // ShadowTileService.unlockAndRun clears locked state before running the launch Runnable.
        assertFalse("Locked tile click must invoke unlockAndRun", service.isLocked)
        val started = shadowOf(app).nextStartedActivity
        assertNotNull("Unlocked tile launch should start WidgetActivity", started)
        assertEquals(ComponentName(service, WidgetActivity::class.java), started.component)
        assertTrue(started.getBooleanExtra(WidgetActivity.EXTRA_DISABLE_WALLPAPER_HOLD, false))
    }

    @Test
    @Suppress("DEPRECATION")
    fun backgroundLaunchOptionsUsesAllowAlwaysForBackgroundServiceSenderOnApi36Plus() {
        // API 34 & 35 use MODE_BACKGROUND_ACTIVITY_START_ALLOWED for both creator and senders.
        assertEquals(
            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED,
            BackgroundLaunchOptions.allowModeForSdk(Build.VERSION_CODES.UPSIDE_DOWN_CAKE),
        )
        assertEquals(
            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED,
            BackgroundLaunchOptions.allowModeForSdk(Build.VERSION_CODES.VANILLA_ICE_CREAM),
        )
        assertEquals(
            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED,
            BackgroundLaunchOptions.backgroundServiceAllowModeForSdk(Build.VERSION_CODES.UPSIDE_DOWN_CAKE),
        )
        assertEquals(
            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED,
            BackgroundLaunchOptions.backgroundServiceAllowModeForSdk(Build.VERSION_CODES.VANILLA_ICE_CREAM),
        )

        // API 36 (Baklava) and above: creators/visible senders use ALLOW_IF_VISIBLE, whereas non-visible
        // background service senders (such as SearchTileService fallback) must use ALLOW_ALWAYS.
        assertEquals(
            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_IF_VISIBLE,
            BackgroundLaunchOptions.allowModeForSdk(Build.VERSION_CODES.BAKLAVA),
        )
        assertEquals(
            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS,
            BackgroundLaunchOptions.backgroundServiceAllowModeForSdk(Build.VERSION_CODES.BAKLAVA),
        )
        assertEquals(
            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS,
            BackgroundLaunchOptions.backgroundServiceAllowModeForSdk(37),
        )
    }

    @Test
    @Config(sdk = [35])
    @Suppress("DEPRECATION")
    fun backgroundLaunchOptionsAppliesExpectedModesOnActivityOptions() {
        val creator = BackgroundLaunchOptions.forCreator(app)
        val sender = BackgroundLaunchOptions.forSender(app)
        val backgroundSender = BackgroundLaunchOptions.forBackgroundServiceSender(app)

        assertEquals(
            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED,
            creator.pendingIntentCreatorBackgroundActivityStartMode,
        )
        assertEquals(
            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED,
            sender.pendingIntentBackgroundActivityStartMode,
        )
        assertEquals(
            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED,
            backgroundSender.pendingIntentBackgroundActivityStartMode,
        )
    }
}
