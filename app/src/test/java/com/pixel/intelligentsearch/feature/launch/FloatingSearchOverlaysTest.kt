package com.pixel.intelligentsearch.feature.launch

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Insets
import android.os.Looper
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import androidx.core.content.ContextCompat
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.R
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.get
import com.pixel.intelligentsearch.core.data.settings.put
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSettings

/**
 * The floating button draws nothing without "Display over other apps", whatever its switch says, and TalkBack can
 * move it as a drag does.
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class)
class FloatingSearchOverlaysTest {

    @get:Rule val hilt = HiltAndroidRule(this)

    private val context: Application get() = ApplicationProvider.getApplicationContext()
    private val prefs get() = context.getSharedPreferences(SettingsManager.PREFS_NAME, Context.MODE_PRIVATE)

    @Before fun setUp() {
        hilt.inject()
        prefs.edit().clear().commit()
    }

    @After fun tearDown() {
        prefs.edit().clear().commit()
        FloatingSearchOverlays.sync(context)
    }

    @Test
    fun withoutThePermissionTheButtonDoesntShow() {
        ShadowSettings.setCanDrawOverlays(false)
        prefs.edit().put(SettingsManager.FLOATING_SEARCH_BUTTON, true).commit()
        FloatingSearchOverlays.sync(context)
        assertFalse(FloatingSearchOverlays.isButtonShowing)
    }

    @Test
    fun withThePermissionTheButtonFollowsItsSwitch() {
        ShadowSettings.setCanDrawOverlays(true)
        prefs.edit().put(SettingsManager.FLOATING_SEARCH_BUTTON, true).commit()
        FloatingSearchOverlays.sync(context)
        assertTrue(FloatingSearchOverlays.isButtonShowing)

        prefs.edit().put(SettingsManager.FLOATING_SEARCH_BUTTON, false).commit()
        FloatingSearchOverlays.sync(context)
        assertFalse(FloatingSearchOverlays.isButtonShowing)
    }

    @Test
    fun talkBackMovesTheButtonWithoutADragAndItIsRemembered() {
        ShadowSettings.setCanDrawOverlays(true)
        prefs.edit().put(SettingsManager.FLOATING_SEARCH_BUTTON, true).commit()
        FloatingSearchOverlays.sync(context)
        val view = FloatingSearchOverlays.buttonView!!
        val labels = view.createAccessibilityNodeInfo().actionList.mapNotNull { it.label?.toString() }
        assertTrue("actions $labels", labels.containsAll(listOf("Move to left edge", "Move to right edge", "Move up", "Move down")))
        val stored = SettingsManager.storedPrefs(context)

        assertTrue(view.performAccessibilityAction(R.id.floating_button_move_left, null))
        assertEquals("left", stored[SettingsManager.FLOATING_BUTTON_EDGE])

        val start = stored[SettingsManager.FLOATING_BUTTON_POSITION]
        view.performAccessibilityAction(R.id.floating_button_move_up, null)
        val raised = stored[SettingsManager.FLOATING_BUTTON_POSITION]
        assertTrue("$raised < $start", raised < start)
        assertEquals("left", stored[SettingsManager.FLOATING_BUTTON_EDGE])

        view.performAccessibilityAction(R.id.floating_button_move_down, null)
        assertTrue(stored[SettingsManager.FLOATING_BUTTON_POSITION] > raised)

        view.performAccessibilityAction(R.id.floating_button_move_right, null)
        assertEquals("right", stored[SettingsManager.FLOATING_BUTTON_EDGE])
    }

    /**
     * Out of touch mode (a key press anywhere) Android gives focus to the first view that takes it and draws its focus
     * highlight, a gray square over the whole window around the round button. Nothing in the window takes focus.
     */
    @Test
    fun nothingInTheButtonsWindowTakesFocusSoNoSquareIsDrawnAroundIt() {
        ShadowSettings.setCanDrawOverlays(true)
        prefs.edit().put(SettingsManager.FLOATING_SEARCH_BUTTON, true).commit()
        FloatingSearchOverlays.sync(context)
        val view = FloatingSearchOverlays.buttonView!!
        // A key press, and what Android then does to the window: focus its first view that takes it.
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(view.isInTouchMode)
        assertFalse(view.restoreDefaultFocus())
        assertFalse(view.hasFocus())
        assertFalse(view.isFocused)
    }

    @Test
    fun hiddenUntilUnlockItHearsAnUnlockSentBySystemUi() {
        ShadowSettings.setCanDrawOverlays(true)
        prefs.edit().put(SettingsManager.FLOATING_SEARCH_BUTTON, true).commit()
        FloatingSearchOverlays.sync(context)
        assertTrue(FloatingSearchOverlays.buttonView!!.performLongClick())

        // Android 17 sends the unlock from System UI, an app: a receiver that isn't exported never heard it, so the
        // button stayed hidden.
        val unlock = shadowOf(context).registeredReceivers.single { it.intentFilter.hasAction(Intent.ACTION_USER_PRESENT) }
        assertEquals(ContextCompat.RECEIVER_EXPORTED, unlock.flags and ContextCompat.RECEIVER_EXPORTED)
        assertEquals(0, unlock.flags and ContextCompat.RECEIVER_NOT_EXPORTED)

        context.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT))
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(shadowOf(context).registeredReceivers.none { it.intentFilter.hasAction(Intent.ACTION_USER_PRESENT) })
        assertTrue(FloatingSearchOverlays.isButtonShowing)
    }

    @Test
    fun revokingThePermissionTakesItDown() {
        ShadowSettings.setCanDrawOverlays(true)
        prefs.edit().put(SettingsManager.FLOATING_SEARCH_BUTTON, true).commit()
        FloatingSearchOverlays.sync(context)
        assertTrue(FloatingSearchOverlays.isButtonShowing)

        ShadowSettings.setCanDrawOverlays(false)
        FloatingSearchOverlays.sync(context)
        assertFalse(FloatingSearchOverlays.isButtonShowing)
    }

    @Test
    fun hidingKeepsRootViewVisibleCollapsedTo1x1TransparentAndUntouchable() {
        ShadowSettings.setCanDrawOverlays(true)
        prefs.edit().put(SettingsManager.FLOATING_SEARCH_BUTTON, true).commit()
        FloatingSearchOverlays.sync(context)

        val view = FloatingSearchOverlays.buttonView as FloatingSearchButtonView
        val params = FloatingSearchOverlays.buttonLayoutParams!!
        val fullWidth = params.width
        val fullHeight = params.height
        assertTrue(fullWidth > 1 && fullHeight > 1)
        assertEquals(View.VISIBLE, view.visibility)
        assertEquals(View.VISIBLE, view.glyphVisibility)

        assertTrue(view.performLongClick())
        assertEquals("Root overlay must stay View.VISIBLE so WindowManager preserves hasOverlayUi", View.VISIBLE, view.visibility)
        assertNotEquals(View.GONE, view.visibility)
        assertEquals(1, params.width)
        assertEquals(1, params.height)
        assertEquals(0f, params.alpha, 0f)
        assertTrue((params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0)
        assertTrue((params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) != 0)
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS, view.importantForAccessibility)
        assertEquals(View.INVISIBLE, view.glyphVisibility)

        context.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(View.VISIBLE, view.visibility)
        assertEquals(fullWidth, params.width)
        assertEquals(fullHeight, params.height)
        assertEquals(1f, params.alpha, 0f)
        assertEquals(0, params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO, view.importantForAccessibility)
        assertEquals(View.VISIBLE, view.glyphVisibility)
    }

    @Test
    fun safeAreaInsetChangeRepositionsButtonAndFullscreenHidesWithoutViewGone() {
        ShadowSettings.setCanDrawOverlays(true)
        prefs.edit()
            .put(SettingsManager.FLOATING_SEARCH_BUTTON, true)
            .put(SettingsManager.FLOATING_BUTTON_EDGE, "right")
            .put(SettingsManager.FLOATING_BUTTON_POSITION, 0)
            .commit()
        FloatingSearchOverlays.sync(context)

        val view = FloatingSearchOverlays.buttonView!!
        val params = FloatingSearchOverlays.buttonLayoutParams!!
        val initialX = params.x
        val initialWidth = params.width

        val insetChange = WindowInsets.Builder()
            .setVisible(WindowInsets.Type.statusBars(), true)
            .setInsetsIgnoringVisibility(WindowInsets.Type.statusBars(), Insets.of(0, 100, 0, 0))
            .setInsetsIgnoringVisibility(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 60, 80))
            .build()
        view.dispatchApplyWindowInsets(insetChange)

        assertTrue("Safe-area right inset should move button inward: ${params.x} < $initialX", params.x < initialX)
        assertTrue("Safe-area top inset should move button below status bar: ${params.y} >= 100", params.y >= 100)

        val fullscreenInsets = WindowInsets.Builder()
            .setVisible(WindowInsets.Type.statusBars(), false)
            .setInsetsIgnoringVisibility(WindowInsets.Type.statusBars(), Insets.of(0, 100, 0, 0))
            .setInsetsIgnoringVisibility(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 60, 80))
            .build()
        view.dispatchApplyWindowInsets(fullscreenInsets)

        assertEquals(View.VISIBLE, view.visibility)
        assertEquals(1, params.width)
        assertEquals(1, params.height)
        assertEquals(0f, params.alpha, 0f)
        assertTrue((params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0)

        view.dispatchApplyWindowInsets(insetChange)
        assertEquals(View.VISIBLE, view.visibility)
        assertEquals(initialWidth, params.width)
        assertEquals(1f, params.alpha, 0f)
        assertEquals(0, params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
    }

    @Test
    fun windowConfigurationChangeKeepsCollapsedSizeWhileHiddenAndRestoresOnUnlock() {
        ShadowSettings.setCanDrawOverlays(true)
        prefs.edit().put(SettingsManager.FLOATING_SEARCH_BUTTON, true).commit()
        FloatingSearchOverlays.sync(context)

        val view = FloatingSearchOverlays.buttonView!!
        val params = FloatingSearchOverlays.buttonLayoutParams!!
        val fullWidth = params.width
        assertTrue(view.performLongClick())
        assertEquals(1, params.width)
        assertEquals(1, params.height)

        val newConfig = Configuration(context.resources.configuration).apply {
            orientation = if (orientation == Configuration.ORIENTATION_LANDSCAPE) {
                Configuration.ORIENTATION_PORTRAIT
            } else {
                Configuration.ORIENTATION_LANDSCAPE
            }
            screenWidthDp += 120
            screenHeightDp = (screenHeightDp - 120).coerceAtLeast(240)
            fontScale = 1.3f
        }
        FloatingSearchOverlays.onWindowConfigurationChangedForTest(newConfig)

        assertEquals("Config update while hidden must keep root View.VISIBLE", View.VISIBLE, view.visibility)
        assertEquals("Config update while hidden must keep 1x1 width", 1, params.width)
        assertEquals("Config update while hidden must keep 1x1 height", 1, params.height)
        assertEquals(0f, params.alpha, 0f)

        context.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(fullWidth, params.width)
        assertEquals(1f, params.alpha, 0f)
    }
}
