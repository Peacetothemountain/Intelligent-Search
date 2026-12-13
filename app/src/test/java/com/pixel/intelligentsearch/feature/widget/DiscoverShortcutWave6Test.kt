package com.pixel.intelligentsearch.feature.widget

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.MainActivity
import com.pixel.intelligentsearch.R
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.theme.SearchIconColors
import com.pixel.intelligentsearch.feature.gemini.GeminiOverlayActivity
import com.pixel.intelligentsearch.feature.search.DiscoverActivity
import com.pixel.intelligentsearch.feature.settings.ActionIconMotion
import com.pixel.intelligentsearch.feature.settings.ActionIconPose
import com.pixel.intelligentsearch.feature.settings.MATERIAL_CIRCLE_ACTION_OPTIONS
import com.pixel.intelligentsearch.feature.settings.applyDiscoverIconPose
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.xmlpull.v1.XmlPullParser
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class DiscoverShortcutWave6Test {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        clearBitmapCache()
    }

    @Test
    fun discoverActivityUsesOpaqueThemeWithoutWallpaperAndDedicatedTaskAffinity() {
        val discoverInfo = context.packageManager.getActivityInfo(
            ComponentName(context, DiscoverActivity::class.java),
            PackageManager.GET_META_DATA
        )
        val mainInfo = context.packageManager.getActivityInfo(
            ComponentName(context, MainActivity::class.java),
            PackageManager.GET_META_DATA
        )
        assertEquals("com.pixel.intelligentsearch.discover", discoverInfo.taskAffinity)
        assertTrue(
            "DiscoverActivity must run in a distinct taskAffinity from MainActivity",
            discoverInfo.taskAffinity != mainInfo.taskAffinity
        )

        val theme = context.resources.newTheme().apply { applyStyle(discoverInfo.themeResource, true) }
        val attrs = theme.obtainStyledAttributes(
            intArrayOf(android.R.attr.windowIsTranslucent, android.R.attr.windowShowWallpaper)
        )
        try {
            assertFalse("DiscoverActivity theme must be opaque", attrs.getBoolean(0, true))
            assertFalse("DiscoverActivity theme must not show wallpaper", attrs.getBoolean(1, true))
        } finally {
            attrs.recycle()
        }
    }

    @Test
    fun discoverPageAndVoiceNebulaBitmapsRenderMultiToneThreeTierPalette() {
        val accents = SearchIconColors.Accents(BLUE, GREY, 0)

        val discoverTiers = SearchIconColors.of(accents, isLight = false).tiers
        assertEquals(
            "Three-tier palette should yield 3 distinct tones",
            3,
            setOf(discoverTiers.primaryDarker, discoverTiers.secondLighter, discoverTiers.thirdLighter).size
        )
        val discoverShortcut = requireNotNull(
            createThemedShortcutBitmap(context, R.drawable.ic_discover_page, BLUE, GREY, isPillLight = false)
        )
        val discoverCircle = requireNotNull(
            createThemedActionIconBitmap(context, R.drawable.ic_discover_page, BLUE, GREY, isPillLight = false)
        )
        assertSame("Discover shortcut and circle bitmaps should share cache", discoverShortcut, discoverCircle)
        assertBitmapContainsColor(discoverShortcut, discoverTiers.primaryDarker, "discover primaryDarker")
        assertBitmapContainsColor(discoverShortcut, discoverTiers.secondLighter, "discover secondLighter")
        assertBitmapContainsColor(discoverShortcut, discoverTiers.thirdLighter, "discover thirdLighter")

        val nebulaTiers = SearchIconColors.of(accents, isLight = true).tiers
        val nebulaFirst = requireNotNull(
            createThemedShortcutBitmap(context, R.drawable.ic_voice_nebula, BLUE, GREY, isPillLight = true)
        )
        val nebulaAgain = requireNotNull(
            createThemedShortcutBitmap(context, R.drawable.ic_voice_nebula, BLUE, GREY, isPillLight = true)
        )
        assertSame("Voice Nebula bitmap should be cached", nebulaFirst, nebulaAgain)
        assertBitmapContainsColor(nebulaFirst, nebulaTiers.primaryDarker, "voice nebula primaryDarker")
        assertBitmapContainsColor(nebulaFirst, nebulaTiers.secondLighter, "voice nebula secondLighter")
        assertBitmapContainsColor(nebulaFirst, nebulaTiers.thirdLighter, "voice nebula thirdLighter")
    }

    @Test
    fun discoverIconPickerPoseAnimatesSmoothlyAndResetsAtRest() {
        val pose = ActionIconPose()
        applyDiscoverIconPose(0f, pose)
        assertTrue("Pose at 0f should be identity", pose.isIdentity)

        applyDiscoverIconPose(0.5f, pose)
        assertEquals("Discover horizon must never spin like None's X", 0f, pose.body.rotation, 0.001f)
        assertTrue("Discover sun should lift upward mid-motion", pose.accentA.dy < 0f)
        assertTrue(
            "Discover sun scale must stay within MAX_SCALE",
            pose.accentA.scaleX in 1.01f..ActionIconMotion.MAX_SCALE
        )

        applyDiscoverIconPose(1f, pose)
        assertTrue("Pose at 1f should return to identity", pose.isIdentity)
    }

    @Test
    fun materialCircleActionSupportsDiscoverPageOptionIconIntentAndRemoteViews() {
        assertTrue(
            "Material circle action selector should expose Discover Page",
            MATERIAL_CIRCLE_ACTION_OPTIONS.any { it.first == "Discover Page" && it.third == R.drawable.ic_discover_page }
        )
        assertEquals(R.drawable.ic_discover_page, SearchWidgetProvider.circleActionIconResFor("Discover Page"))

        val target = SearchWidgetProvider.circleActionTargetIntent(context, "Discover Page")
        assertEquals(DiscoverActivity::class.java.name, target.component?.className)
        assertEquals(DiscoverActivity.ACTION_OPEN_DISCOVER, target.action)

        val prefs = context.getSharedPreferences("discover_circle_widget_test", Context.MODE_PRIVATE)
        prefs.edit(commit = true) {
            clear()
            putString(SettingsManager.THEME.name, "Material Dark")
            putBoolean("widget_material_design_saved", true)
            putString("widget_material_subtheme", "Dark")
            putString("widget_material_material_g_icon", "Material G Icon")
            putString("widget_material_action_icon", "Discover Page")
            putBoolean("widget_material_show_doodles", false)
            putBoolean("widget_material_show_g_icon", true)
            putBoolean("widget_material_show_voice", true)
        }
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val rendered = SearchWidgetProvider.buildResponsiveViews(
            context = context,
            appWidgetId = 42,
            isMaterialYou = true,
            prefs = prefs
        ).getValue(SearchWidgetProvider.EXPANDED_WIDTH).apply(activity, FrameLayout(activity))

        val circleButton = requireNotNull(rendered.findViewById<android.view.View>(R.id.widget_sound_search))
        val circleIcon = requireNotNull(rendered.findViewById<ImageView>(R.id.widget_sound_icon))
        assertTrue("Material circle Discover icon should render as themed BitmapDrawable", circleIcon.drawable is BitmapDrawable)
        assertEquals(
            context.getString(R.string.widget_talkback_discover_page),
            circleButton.contentDescription?.toString()
        )
    }

    @Test
    fun shortcutsXmlDeclaresGeminiOverlayCalculatorAndHardenedBooleanExtras() {
        val shortcuts = parseStaticShortcuts()
        val gemini = requireNotNull(shortcuts["gemini_overlay"]) { "shortcuts.xml must declare gemini_overlay shortcut" }
        assertEquals("com.pixel.intelligentsearch.OPEN_GEMINI_PILL_OVERLAY", gemini.action)
        assertEquals(GeminiOverlayActivity::class.java.name, gemini.targetClass)

        val calculator = requireNotNull(shortcuts["calculator"]) { "shortcuts.xml must declare calculator shortcut" }
        assertEquals("com.pixel.intelligentsearch.LAUNCH_CALCULATOR", calculator.action)
        assertEquals(WidgetActivity::class.java.name, calculator.targetClass)
        assertEquals("true", calculator.extras[EXTRA_CALCULATOR])

        val voice = requireNotNull(shortcuts["voice_search"]) { "shortcuts.xml must declare voice_search shortcut" }
        assertEquals(MainActivity::class.java.name, voice.targetClass)
        assertEquals("true", voice.extras["auto_voice"])

        assertTrue(MainActivity.hasBooleanOrStringTrueExtra(Intent().putExtra("auto_voice", true), "auto_voice"))
        assertTrue(MainActivity.hasBooleanOrStringTrueExtra(Intent().putExtra("auto_voice", "true"), "auto_voice"))
        assertTrue(MainActivity.hasBooleanOrStringTrueExtra(Intent().putExtra("auto_voice", "TRUE"), "auto_voice"))
        assertFalse(MainActivity.hasBooleanOrStringTrueExtra(Intent().putExtra("auto_voice", false), "auto_voice"))
        assertFalse(MainActivity.hasBooleanOrStringTrueExtra(Intent().putExtra("auto_voice", "false"), "auto_voice"))
        assertFalse(MainActivity.hasBooleanOrStringTrueExtra(Intent(), "auto_voice"))
        assertFalse(MainActivity.hasBooleanOrStringTrueExtra(null, "auto_voice"))
    }

    @Test
    fun disableWallpaperHoldExtraAppliesOnlyToPrivateLaunchPortals() {
        val boolExtra = Intent().putExtra(WidgetActivity.EXTRA_DISABLE_WALLPAPER_HOLD, true)
        val stringExtra = Intent().putExtra(WidgetActivity.EXTRA_DISABLE_WALLPAPER_HOLD, "true")
        val plain = Intent()

        assertTrue(MainActivity.shouldDisableWallpaperHold(isExportedEntry = false, intent = boolExtra))
        assertTrue(MainActivity.shouldDisableWallpaperHold(isExportedEntry = false, intent = stringExtra))
        assertFalse(MainActivity.shouldDisableWallpaperHold(isExportedEntry = false, intent = plain))
        assertFalse(MainActivity.shouldDisableWallpaperHold(isExportedEntry = true, intent = boolExtra))
        assertFalse(MainActivity.shouldDisableWallpaperHold(isExportedEntry = true, intent = stringExtra))
    }

    private data class ParsedShortcut(
        val id: String,
        val action: String?,
        val targetClass: String?,
        val extras: Map<String, String>
    )

    private fun parseStaticShortcuts(): Map<String, ParsedShortcut> {
        val parser = context.resources.getXml(R.xml.shortcuts)
        val result = LinkedHashMap<String, ParsedShortcut>()
        var currentId: String? = null
        var currentAction: String? = null
        var currentClass: String? = null
        var currentExtras = LinkedHashMap<String, String>()

        while (parser.eventType != XmlPullParser.END_DOCUMENT) {
            when (parser.eventType) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "shortcut" -> {
                        currentId = parser.getAttributeValue(ANDROID_NS, "shortcutId")
                        currentAction = null
                        currentClass = null
                        currentExtras = LinkedHashMap()
                    }
                    "intent" -> {
                        currentAction = parser.getAttributeValue(ANDROID_NS, "action")
                        currentClass = parser.getAttributeValue(ANDROID_NS, "targetClass")
                    }
                    "extra" -> {
                        val name = parser.getAttributeValue(ANDROID_NS, "name")
                        val value = parser.getAttributeValue(ANDROID_NS, "value")
                        if (name != null && value != null) currentExtras[name] = value
                    }
                }
                XmlPullParser.END_TAG -> if (parser.name == "shortcut" && currentId != null) {
                    result[currentId] = ParsedShortcut(currentId, currentAction, currentClass, currentExtras)
                    currentId = null
                }
            }
            parser.next()
        }
        return result
    }

    private fun assertBitmapContainsColor(bitmap: Bitmap, expectedArgb: Int, label: String) {
        val targetR = Color.red(expectedArgb)
        val targetG = Color.green(expectedArgb)
        val targetB = Color.blue(expectedArgb)
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        val found = pixels.any { px ->
            Color.alpha(px) >= 240 &&
                abs(Color.red(px) - targetR) <= 4 &&
                abs(Color.green(px) - targetG) <= 4 &&
                abs(Color.blue(px) - targetB) <= 4
        }
        assertTrue(
            "$label (#${Integer.toHexString(expectedArgb)}) not found in ${bitmap.width}x${bitmap.height} bitmap",
            found
        )
    }

    private companion object {
        const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
        const val BLUE = 0xFF1973E8.toInt()
        const val GREY = 0xFF5F6368.toInt()
    }
}
