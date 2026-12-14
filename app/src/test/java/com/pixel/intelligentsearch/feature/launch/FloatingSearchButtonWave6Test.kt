package com.pixel.intelligentsearch.feature.launch

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.graphics.Insets
import android.os.Looper
import android.provider.Settings
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.content.ContextCompat
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.get
import com.pixel.intelligentsearch.core.data.settings.put
import com.pixel.intelligentsearch.core.system.GoogleApps
import com.pixel.intelligentsearch.feature.voice.IntelligentVoiceInteractionSession
import com.pixel.intelligentsearch.feature.widget.WidgetActivity
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSettings
import java.time.Duration
import kotlin.math.roundToInt

/**
 * Verifies Floating Search Button UX polish (idle auto-dim & half-tuck, drag-to-hide target, IME vertical dodge,
 * inward-flick quick menu), Launch Portal wallpaper-hold opt-out extras, and NotificationShortcut Lens resync.
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, qualifiers = "w412dp-h915dp-xxhdpi")
class FloatingSearchButtonWave6Test {

    @get:Rule
    val hilt = HiltAndroidRule(this)

    private val context: Application get() = ApplicationProvider.getApplicationContext()
    private val prefs get() = context.getSharedPreferences(SettingsManager.PREFS_NAME, Context.MODE_PRIVATE)
    private val notificationManager get() = context.getSystemService(NotificationManager::class.java)

    @Before
    fun setUp() {
        hilt.inject()
        prefs.edit().clear().commit()
        GoogleApps.invalidateCache()
        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    }

    @After
    fun tearDown() {
        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        prefs.edit().clear().commit()
        FloatingSearchOverlays.sync(context)
        NotificationShortcut.sync(context, on = false)
        GoogleApps.invalidateCache()
    }

    @Test
    fun idleTimerDimsAndHalfTucksAfterDelayAndTouchWakesInstantly() {
        enableFloatingButton(edge = "right", position = 400)
        val view = FloatingSearchOverlays.buttonView!!
        val params = FloatingSearchOverlays.buttonLayoutParams!!
        val restingX = params.x

        assertFalse(FloatingSearchOverlays.isButtonIdleTucked)
        assertEquals(1f, params.alpha, 0.001f)

        // Just before IDLE_TUCK_DELAY_MS the button is still fully awake.
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(FloatingSearchOverlays.IDLE_TUCK_DELAY_MS - 100L))
        assertFalse(FloatingSearchOverlays.isButtonIdleTucked)
        assertEquals(1f, params.alpha, 0.001f)
        assertEquals(restingX, params.x)

        // Past IDLE_TUCK_DELAY_MS + transition, the button dims to 0.55f and half-tucks toward the right edge.
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(600L))
        assertTrue("Button should be idle-tucked after 3.5s", FloatingSearchOverlays.isButtonIdleTucked)
        assertEquals(FloatingSearchOverlays.IDLE_ALPHA, params.alpha, 0.01f)
        assertTrue("Right-docked idle button should tuck rightward: ${params.x} > $restingX", params.x > restingX)

        // Touch wakes smoothly back to full opacity and resting edge position.
        val down = MotionEvent.obtain(100L, 100L, MotionEvent.ACTION_DOWN, 10f, 10f, 0)
        val cancel = MotionEvent.obtain(100L, 120L, MotionEvent.ACTION_CANCEL, 10f, 10f, 0)
        try {
            view.onTouchEvent(down)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(250L))
            assertFalse(FloatingSearchOverlays.isButtonIdleTucked)
            assertEquals(1f, params.alpha, 0.001f)
            assertEquals(restingX, params.x)
            view.onTouchEvent(cancel)
        } finally {
            down.recycle()
            cancel.recycle()
        }

        // Accessibility focus keeps the button awake past the idle delay; clearing focus resumes tucking.
        view.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(FloatingSearchOverlays.IDLE_TUCK_DELAY_MS + 600L))
        assertFalse("Accessibility focus must prevent idle tucking", FloatingSearchOverlays.isButtonIdleTucked)
        assertEquals(1f, params.alpha, 0.001f)

        view.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS, null)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(FloatingSearchOverlays.IDLE_TUCK_DELAY_MS + 600L))
        assertTrue("Clearing accessibility focus should resume idle tucking", FloatingSearchOverlays.isButtonIdleTucked)
    }

    @Test
    fun reducedMotionAppliesIdleTuckImmediatelyWithoutRunningTransition() {
        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        enableFloatingButton(edge = "left", position = 400)
        val params = FloatingSearchOverlays.buttonLayoutParams!!
        val restingX = params.x

        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(FloatingSearchOverlays.IDLE_TUCK_DELAY_MS))
        assertTrue(FloatingSearchOverlays.isButtonIdleTucked)
        assertEquals(FloatingSearchOverlays.IDLE_ALPHA, params.alpha, 0.001f)
        assertTrue("Left-docked idle button should tuck leftward: ${params.x} < $restingX", params.x < restingX)
    }

    @Test
    fun dragRevealsDismissTargetEngagesInHitZoneAndHidesUntilUnlockPreservingPosition() {
        enableFloatingButton(edge = "right", position = 250)
        val view = FloatingSearchOverlays.buttonView as FloatingSearchButtonView
        val params = FloatingSearchOverlays.buttonLayoutParams!!
        val density = context.resources.displayMetrics.density
        val wm = context.getSystemService(WindowManager::class.java)
        val bounds = wm.currentWindowMetrics.bounds
        val area = SafeArea(bounds.left, bounds.top + 100, bounds.right, bounds.bottom - 80)

        val baseInsets = WindowInsets.Builder()
            .setVisible(WindowInsets.Type.statusBars(), true)
            .setInsetsIgnoringVisibility(WindowInsets.Type.statusBars(), Insets.of(0, 100, 0, 0))
            .setInsetsIgnoringVisibility(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 0, 80))
            .setVisible(WindowInsets.Type.ime(), false)
            .build()
        view.dispatchApplyWindowInsets(baseInsets)

        val buttonSize = params.width
        val startX = params.x
        val startY = params.y
        val (targetCenterX, targetCenterY) = FloatingSearchOverlays.dismissTargetCenter(area, density)
        val dropBtnX = targetCenterX - buttonSize / 2
        val dropBtnY = targetCenterY - buttonSize / 2

        assertTrue(FloatingSearchOverlays.isInDismissTargetZone(dropBtnX, dropBtnY, buttonSize, area, density))
        assertFalse(FloatingSearchOverlays.isInDismissTargetZone(startX, startY, buttonSize, area, density))

        val downX = 500f
        val downY = 500f
        val down = MotionEvent.obtain(1_000L, 1_000L, MotionEvent.ACTION_DOWN, downX, downY, 0)
        val dragStart = MotionEvent.obtain(1_000L, 1_100L, MotionEvent.ACTION_MOVE, downX - 60f, downY + 60f, 0)
        val dragToTarget = MotionEvent.obtain(
            1_000L,
            1_450L,
            MotionEvent.ACTION_MOVE,
            downX + (dropBtnX - startX),
            downY + (dropBtnY - startY),
            0,
        )
        val upInTarget = MotionEvent.obtain(
            1_000L,
            1_500L,
            MotionEvent.ACTION_UP,
            downX + (dropBtnX - startX),
            downY + (dropBtnY - startY),
            0,
        )
        try {
            view.onTouchEvent(down)
            assertFalse(FloatingSearchOverlays.isDismissTargetShowing)

            view.onTouchEvent(dragStart)
            assertTrue("Dragging should show the bottom dismiss target", FloatingSearchOverlays.isDismissTargetShowing)
            assertFalse("Far from bottom-center should not engage dismiss target", FloatingSearchOverlays.isDismissTargetEngaged)

            view.onTouchEvent(dragToTarget)
            assertTrue("Dragging into bottom-center should engage dismiss target", FloatingSearchOverlays.isDismissTargetEngaged)

            view.onTouchEvent(upInTarget)
        } finally {
            down.recycle()
            dragStart.recycle()
            dragToTarget.recycle()
            upInTarget.recycle()
        }

        assertFalse(FloatingSearchOverlays.isDismissTargetShowing)
        assertFalse(FloatingSearchOverlays.isDismissTargetEngaged)
        assertTrue("Releasing inside dismiss target must hide until unlock", FloatingSearchOverlays.isButtonHiddenUntilUnlock)
        assertEquals("Root overlay must stay View.VISIBLE (Wave 2D invariant)", View.VISIBLE, view.visibility)
        assertEquals(1, params.width)
        assertEquals(1, params.height)
        assertEquals(0f, params.alpha, 0f)
        assertTrue((params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0)

        // Persisted edge and Y position must remain untouched so unlock restores the button cleanly.
        val stored = SettingsManager.storedPrefs(context)
        assertEquals("right", stored[SettingsManager.FLOATING_BUTTON_EDGE])
        assertEquals(250, stored[SettingsManager.FLOATING_BUTTON_POSITION])

        // Exported USER_PRESENT receiver brings the button back on unlock.
        val unlock = shadowOf(context).registeredReceivers.single { it.intentFilter.hasAction(Intent.ACTION_USER_PRESENT) }
        assertEquals(ContextCompat.RECEIVER_EXPORTED, unlock.flags and ContextCompat.RECEIVER_EXPORTED)

        context.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT))
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(FloatingSearchOverlays.isButtonHiddenUntilUnlock)
        assertEquals(buttonSize, params.width)
        assertEquals(1f, params.alpha, 0.001f)
    }

    @Test
    fun imeVerticalDodgeShiftsButtonAboveKeyboardAndRestoresWithoutMutatingPersistedPosition() {
        // Use instant transitions here so Robolectric's ViewRootImpl relayout pass after updateViewLayout()
        // does not overwrite our synthetic dispatchApplyWindowInsets() payload with an empty default InsetsState.
        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        enableFloatingButton(edge = "right", position = 850)
        shadowOf(Looper.getMainLooper()).idle()
        val view = FloatingSearchOverlays.buttonView!!
        val params = FloatingSearchOverlays.buttonLayoutParams!!
        val stored = SettingsManager.storedPrefs(context)

        val baseInsets = WindowInsets.Builder()
            .setVisible(WindowInsets.Type.statusBars(), true)
            .setInsetsIgnoringVisibility(WindowInsets.Type.statusBars(), Insets.of(0, 100, 0, 0))
            .setInsetsIgnoringVisibility(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 0, 80))
            .setVisible(WindowInsets.Type.ime(), false)
            .setInsets(WindowInsets.Type.ime(), Insets.NONE)
            .build()
        view.dispatchApplyWindowInsets(baseInsets)
        val dockedY = params.y
        assertFalse(FloatingSearchOverlays.isButtonImeDodged)
        assertEquals(850, stored[SettingsManager.FLOATING_BUTTON_POSITION])

        // Soft keyboard opens overlapping the lower-edge button.
        val imeOpenInsets = WindowInsets.Builder()
            .setVisible(WindowInsets.Type.statusBars(), true)
            .setInsetsIgnoringVisibility(WindowInsets.Type.statusBars(), Insets.of(0, 100, 0, 0))
            .setInsetsIgnoringVisibility(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 0, 80))
            .setVisible(WindowInsets.Type.ime(), true)
            .setInsets(WindowInsets.Type.ime(), Insets.of(0, 0, 0, 900))
            .build()
        view.dispatchApplyWindowInsets(imeOpenInsets)

        assertTrue(
            "Button overlapping IME should dodge upward (dockedY=$dockedY, y=${params.y})",
            FloatingSearchOverlays.isButtonImeDodged
        )
        assertTrue("Dodged y (${params.y}) must be above docked y ($dockedY)", params.y < dockedY)
        assertEquals(
            "IME dodge must never overwrite persisted dock Y position",
            850,
            stored[SettingsManager.FLOATING_BUTTON_POSITION],
        )

        // Soft keyboard closes: button restores cleanly to its original docked Y.
        view.dispatchApplyWindowInsets(baseInsets)

        assertFalse(FloatingSearchOverlays.isButtonImeDodged)
        assertEquals(dockedY, params.y)
        assertEquals(850, stored[SettingsManager.FLOATING_BUTTON_POSITION])

        // Animated path also enters IME-dodged state without mutating persisted dock position.
        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        view.dispatchApplyWindowInsets(imeOpenInsets)
        assertTrue(FloatingSearchOverlays.isButtonImeDodged)
        assertEquals(850, stored[SettingsManager.FLOATING_BUTTON_POSITION])
    }

    @Test
    fun inwardFlickOpensQuickActionMenuRespectingLensAndTor() {
        installLens()
        prefs.edit().put(SettingsManager.SEARCH_ENGINE, "Google").commit()
        enableFloatingButton(edge = "right", position = 400)
        val view = FloatingSearchOverlays.buttonView!!
        val density = context.resources.displayMetrics.density
        val flickPx = (60f * density).roundToInt().toFloat()

        val down = MotionEvent.obtain(2_000L, 2_000L, MotionEvent.ACTION_DOWN, 900f, 600f, 0)
        val move1 = MotionEvent.obtain(2_000L, 2_025L, MotionEvent.ACTION_MOVE, 900f - flickPx * 0.4f, 600f, 0)
        val move2 = MotionEvent.obtain(2_000L, 2_050L, MotionEvent.ACTION_MOVE, 900f - flickPx * 0.8f, 600f, 0)
        val move3 = MotionEvent.obtain(2_000L, 2_075L, MotionEvent.ACTION_MOVE, 900f - flickPx, 600f, 0)
        val up = MotionEvent.obtain(2_000L, 2_080L, MotionEvent.ACTION_UP, 900f - flickPx, 600f, 0)
        try {
            view.onTouchEvent(down)
            view.onTouchEvent(move1)
            view.onTouchEvent(move2)
            view.onTouchEvent(move3)
            view.onTouchEvent(up)
        } finally {
            down.recycle()
            move1.recycle()
            move2.recycle()
            move3.recycle()
            up.recycle()
        }

        assertTrue("Brisk inward flick should open quick-action menu", FloatingSearchOverlays.isQuickMenuShowing)
        assertEquals(
            listOf(
                FloatingSearchOverlays.QuickAction.VOICE,
                FloatingSearchOverlays.QuickAction.LENS,
                FloatingSearchOverlays.QuickAction.GEMINI,
            ),
            FloatingSearchOverlays.quickMenuActionsForTest,
        )

        // Tapping Voice in the quick menu dismisses the menu and launches WidgetActivity with voice & wallpaper-hold opt-out.
        val menuView = FloatingSearchOverlays.quickMenuView as FloatingQuickActionMenuView
        val voiceButton = requireNotNull(menuView.actionViewForTest(FloatingSearchOverlays.QuickAction.VOICE))
        voiceButton.performClick()

        assertFalse(FloatingSearchOverlays.isQuickMenuShowing)
        val started = shadowOf(context).nextStartedActivity
        assertNotNull(started)
        assertEquals(ComponentName(context, WidgetActivity::class.java), started.component)
        assertTrue(started.getBooleanExtra(IntelligentVoiceInteractionSession.EXTRA_START_VOICE, false))
        assertTrue(started.getBooleanExtra(WidgetActivity.EXTRA_DISABLE_WALLPAPER_HOLD, false))

        // Slow stop-and-lift nudge (zero release velocity) must NOT false-trigger the quick-action menu.
        val nudgeDown = MotionEvent.obtain(3_000L, 3_000L, MotionEvent.ACTION_DOWN, 900f, 600f, 0)
        val nudgeMove = MotionEvent.obtain(3_000L, 3_120L, MotionEvent.ACTION_MOVE, 900f - flickPx, 600f, 0)
        val nudgePause = MotionEvent.obtain(3_000L, 3_240L, MotionEvent.ACTION_MOVE, 900f - flickPx, 600f, 0)
        val nudgeUp = MotionEvent.obtain(3_000L, 3_260L, MotionEvent.ACTION_UP, 900f - flickPx, 600f, 0)
        try {
            view.onTouchEvent(nudgeDown)
            view.onTouchEvent(nudgeMove)
            view.onTouchEvent(nudgePause)
            view.onTouchEvent(nudgeUp)
        } finally {
            nudgeDown.recycle()
            nudgeMove.recycle()
            nudgePause.recycle()
            nudgeUp.recycle()
        }
        assertFalse("Stopped nudge must not open quick-action menu", FloatingSearchOverlays.isQuickMenuShowing)

        // Under Tor mode, Lens and Gemini are omitted.
        prefs.edit().put(SettingsManager.SEARCH_ENGINE, "Tor Project").commit()
        assertEquals(
            listOf(FloatingSearchOverlays.QuickAction.VOICE),
            FloatingSearchOverlays.resolveQuickActions(context),
        )

        // Outside Tor without Lens installed, Lens is omitted while Gemini remains available.
        uninstallLens()
        prefs.edit().put(SettingsManager.SEARCH_ENGINE, "Google").commit()
        assertEquals(
            listOf(
                FloatingSearchOverlays.QuickAction.VOICE,
                FloatingSearchOverlays.QuickAction.GEMINI,
            ),
            FloatingSearchOverlays.resolveQuickActions(context),
        )
    }

    @Test
    fun launchPortalIntentsCarryDisableWallpaperHoldExtra() {
        assertTrue(NotificationShortcut.searchIntent(context).getBooleanExtra(WidgetActivity.EXTRA_DISABLE_WALLPAPER_HOLD, false))
        assertTrue(NotificationShortcut.voiceIntent(context).getBooleanExtra(WidgetActivity.EXTRA_DISABLE_WALLPAPER_HOLD, false))
        assertTrue(NotificationShortcut.lensIntent(context).getBooleanExtra(WidgetActivity.EXTRA_DISABLE_WALLPAPER_HOLD, false))
        assertTrue(FloatingSearchOverlays.searchLaunchIntent(context).getBooleanExtra(WidgetActivity.EXTRA_DISABLE_WALLPAPER_HOLD, false))

        enableFloatingButton(edge = "right", position = 400)
        val view = FloatingSearchOverlays.buttonView!!
        view.performClick()

        val started = shadowOf(context).nextStartedActivity
        assertNotNull(started)
        assertEquals(ComponentName(context, WidgetActivity::class.java), started.component)
        assertTrue(started.getBooleanExtra(WidgetActivity.EXTRA_DISABLE_WALLPAPER_HOLD, false))
    }

    @Test
    fun notificationShortcutSyncRefreshesLensActionWhenLensPackageChanges() {
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        prefs.edit().put(SettingsManager.NOTIFICATION_SHORTCUT, true).commit()

        assertFalse(GoogleApps.isLensAvailable(context))
        NotificationShortcut.sync(context)
        val beforeInstall = shadowOf(notificationManager).getNotification(NotificationShortcut.NOTIFICATION_ID)
        assertNotNull(beforeInstall)
        assertEquals(listOf("Voice"), beforeInstall.actions.map { it.title.toString() })

        // Installing Google Lens and resyncing adds the Lens action immediately.
        installLens()
        assertTrue(GoogleApps.isLensAvailable(context))
        NotificationShortcut.sync(context)
        val afterInstall = shadowOf(notificationManager).getNotification(NotificationShortcut.NOTIFICATION_ID)
        assertNotNull(afterInstall)
        assertEquals(listOf("Voice", "Lens"), afterInstall.actions.map { it.title.toString() })
        val lensIntent = shadowOf(afterInstall.actions[1].actionIntent).savedIntent
        assertTrue(lensIntent.getBooleanExtra(WidgetActivity.EXTRA_DISABLE_WALLPAPER_HOLD, false))

        // Uninstalling Google Lens and resyncing removes the Lens action immediately.
        uninstallLens()
        assertFalse(GoogleApps.isLensAvailable(context))
        NotificationShortcut.sync(context)
        val afterUninstall = shadowOf(notificationManager).getNotification(NotificationShortcut.NOTIFICATION_ID)
        assertNotNull(afterUninstall)
        assertEquals(listOf("Voice"), afterUninstall.actions.map { it.title.toString() })
    }

    private fun enableFloatingButton(edge: String, position: Int) {
        ShadowSettings.setCanDrawOverlays(true)
        prefs.edit()
            .put(SettingsManager.FLOATING_SEARCH_BUTTON, true)
            .put(SettingsManager.FLOATING_BUTTON_EDGE, edge)
            .put(SettingsManager.FLOATING_BUTTON_POSITION, position)
            .commit()
        FloatingSearchOverlays.sync(context)
    }

    private fun installLens() {
        val pm = shadowOf(context.packageManager)
        val lensPackage = GoogleApps.LENS_APP
        pm.installPackage(PackageInfo().apply {
            packageName = lensPackage
            applicationInfo = ApplicationInfo().apply { packageName = lensPackage }
        })
        val component = ComponentName(lensPackage, "$lensPackage.MainActivity")
        pm.addActivityIfNotPresent(component)
        pm.addIntentFilterForActivity(component, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) })
        GoogleApps.invalidateCache()
    }

    private fun uninstallLens() {
        val pm = shadowOf(context.packageManager)
        val lensPackage = GoogleApps.LENS_APP
        pm.removeActivity(ComponentName(lensPackage, "$lensPackage.MainActivity"))
        pm.removePackage(lensPackage)
        GoogleApps.invalidateCache()
    }
}
