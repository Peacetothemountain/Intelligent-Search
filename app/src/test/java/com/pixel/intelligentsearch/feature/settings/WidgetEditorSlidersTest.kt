package com.pixel.intelligentsearch.feature.settings

import android.content.Context
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.widget.WidgetDefaults
import com.pixel.intelligentsearch.core.data.widget.WidgetDesign
import com.pixel.intelligentsearch.core.data.widget.WidgetElementColors
import com.pixel.intelligentsearch.core.data.widget.WidgetProfileDesign
import com.pixel.intelligentsearch.core.data.widget.WidgetProfiles
import com.pixel.intelligentsearch.core.data.widget.WidgetSettingsStore
import com.pixel.intelligentsearch.core.theme.IntelligentSearchTheme
import com.pixel.intelligentsearch.screenshots.disableHandRolledAnimations
import com.pixel.intelligentsearch.screenshots.settle
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration

/** The widget editor's sliders are where they apply and show the design being edited. */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = HiltTestApplication::class, qualifiers = "w412dp-h2600dp-xhdpi")
class WidgetEditorSlidersTest {

    @get:Rule(order = 0) val hilt = HiltAndroidRule(this)
    @get:Rule(order = 1) val compose = createComposeRule()

    @Before fun inject() = hilt.inject()

    private val prefs
        get() = ApplicationProvider.getApplicationContext<Context>()
            .getSharedPreferences(SettingsManager.PREFS_NAME, Context.MODE_PRIVATE)

    private fun openEditor() {
        disableHandRolledAnimations()
        compose.mainClock.autoAdvance = false
        compose.setContent { IntelligentSearchTheme(darkTheme = false) { WidgetSettingsScreen(prefs) {} } }
        compose.settle()
    }

    private fun advance(steps: Int = 5) = repeat(steps) {
        Snapshot.sendApplyNotifications()
        compose.mainClock.advanceTimeBy(100)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
        val windows = Class.forName("android.view.WindowManagerGlobal").getMethod("getInstance").invoke(null)
        val views = windows.javaClass.getDeclaredField("mViews").apply { isAccessible = true }.get(windows) as List<*>
        fun visit(view: View) {
            if (view is RootForTest) view.measureAndLayoutForTest()
            if (view is ViewGroup) for (i in 0 until view.childCount) visit(view.getChildAt(i))
        }
        views.filterIsInstance<View>().forEach(::visit)
    }

    private fun tap(label: String) {
        compose.onAllNodesWithText(label, useUnmergedTree = true)[0].performClick()
        advance()
    }

    private val isAdjustable = SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)

    private fun slider(name: String) = compose.onNode(hasContentDescription(name) and isAdjustable)

    private fun assertReads(name: String, value: String) =
        slider(name).assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, value))

    /** Transparency sits with the other colour sliders in Colors, under Color Opacity. */
    @Test
    fun transparencyIsWithTheColorSlidersInColorStudio() {
        prefs.edit()
            .putBoolean("widget_system_design_saved", true)
            .putInt("widget_system_background_transparency", 40)
            .commit()
        openEditor()
        tap("Custom")
        slider("Transparency").assertDoesNotExist()
        tap("Colors")
        slider("Transparency").assertExists()
        assertReads("Transparency", "40%")
        val opacity = slider("Color Opacity").fetchSemanticsNode().boundsInRoot
        val transparency = slider("Transparency").fetchSemanticsNode().boundsInRoot
        assertTrue("Transparency is under Color Opacity", transparency.top > opacity.bottom)
    }

    /**
     * The Custom G style's Hue, Saturation and Brightness show the colour of the profile being edited. Their positions
     * were only worked out again when the element or style changed, so after switching profile they showed the last
     * profile's colour, and the first touch picked from it.
     */
    @Test
    fun customIconSlidersFollowAProfileSwitch() {
        prefs.edit()
            .putBoolean("widget_system_design_saved", true)
            .putString("widget_system_material_g_icon", "Custom G Icon")
            .putBoolean("widget_system_custom_sync_colors", true)
            .putInt("widget_system_custom_g_icon_color", 0xFF00FFFF.toInt())
            .commit()
        // Profile 2 is the same design with every icon a dark red.
        val defaults = WidgetDefaults(0xFF1973E8.toInt(), isDynamicColorActive = false)
        val store = WidgetSettingsStore(prefs)
        val red = 0xFF800000.toInt()
        val system = store.load(WidgetDesign.SYSTEM, defaults).copy(elementColors = WidgetElementColors(red, red, red, red, red, red))
        WidgetProfiles(prefs, defaults).saveState(2, WidgetProfileDesign(WidgetDesign.SYSTEM, system, store.load(WidgetDesign.MATERIAL, defaults)))
        openEditor()
        tap("Colors")
        assertReads("Hue", "180°")

        tap("Profile 1")
        tap("Profile 2")

        assertReads("Hue", "0°")
        assertReads("Saturation", "100%")
        assertReads("Brightness", "50%")
    }
}
