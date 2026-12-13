package com.pixel.intelligentsearch.feature.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchWidgetProviderTest {

    @Test
    fun testForcedIsMaterial_defaultsToNullForSystemWidget() {
        val systemProvider = SearchWidgetProvider()
        assertEquals(null, systemProvider.forcedIsMaterial)
    }

    @Test
    fun testForcedIsMaterial_defaultsToTrueForMaterialWidget() {
        val materialProvider = SearchWidgetMaterialProvider()
        assertEquals(true, materialProvider.forcedIsMaterial)
    }

    @Test
    fun testResolveIsMaterialYou_defaultSearchEngineAdaptsToCustomizedThemeStyle() {
        // When SearchWidgetProvider (default search engine app bar) runs with forcedIsMaterial = null,
        // it dynamically respects the customized widget theme style!
        val resultMaterial = SearchWidgetProvider.resolveIsMaterialYou(
            appWidgetManager = null,
            appWidgetId = 101,
            forcedIsMaterial = null,
            widgetThemeStyle = "Material You (Minimal)"
        )
        assertTrue("Default search engine bar must switch to Material You when chosen in widget customization", resultMaterial)

        val resultSystem = SearchWidgetProvider.resolveIsMaterialYou(
            appWidgetManager = null,
            appWidgetId = 102,
            forcedIsMaterial = null,
            widgetThemeStyle = "System Default"
        )
        assertFalse("Default search engine bar must switch to System Default when chosen in widget customization", resultSystem)
    }

    @Test
    fun testResolveIsMaterialYou_forcedTrueOverridesSavedSystemThemeStyle() {
        // Placing the dedicated Material Search Bar (forcedIsMaterial = true) must return true
        val result = SearchWidgetProvider.resolveIsMaterialYou(
            appWidgetManager = null,
            appWidgetId = 103,
            forcedIsMaterial = true,
            widgetThemeStyle = "System Default"
        )
        assertTrue("Material search bar must remain Material You", result)
    }

    @Test
    fun testResolveIsMaterialYou_fallbackWhenForcedIsNull() {
        val resultMaterial = SearchWidgetProvider.resolveIsMaterialYou(
            appWidgetManager = null,
            appWidgetId = 104,
            forcedIsMaterial = null,
            widgetThemeStyle = "Material You (Minimal)"
        )
        assertTrue(resultMaterial)

        val resultSystem = SearchWidgetProvider.resolveIsMaterialYou(
            appWidgetManager = null,
            appWidgetId = 105,
            forcedIsMaterial = null,
            widgetThemeStyle = "System Default"
        )
        assertFalse(resultSystem)
    }

    private fun createMockPrefs(map: Map<String, Any>): android.content.SharedPreferences {
        val handler = java.lang.reflect.InvocationHandler { _, method, args ->
            when (method.name) {
                "getBoolean" -> map[args[0] as String] as? Boolean ?: (args[1] as Boolean)
                "getString" -> map[args[0] as String] as? String ?: (args[1] as? String)
                "getInt" -> map[args[0] as String] as? Int ?: (args[1] as Int)
                "contains" -> map.containsKey(args[0] as String)
                else -> null
            }
        }
        return java.lang.reflect.Proxy.newProxyInstance(
            android.content.SharedPreferences::class.java.classLoader,
            arrayOf(android.content.SharedPreferences::class.java),
            handler
        ) as android.content.SharedPreferences
    }

    @Test
    fun testHasSavedSystemDesign_detectsCustomColorIntAndSubtheme() {
        val design = com.pixel.intelligentsearch.core.data.widget.WidgetDesign.SYSTEM
        val emptyPrefs = createMockPrefs(emptyMap())
        assertFalse(com.pixel.intelligentsearch.core.data.widget.WidgetSettingsStore(emptyPrefs).isSaved(design))

        val customColorPrefs = createMockPrefs(mapOf("widget_system_custom_color_int" to 0xFF123456.toInt()))
        assertTrue(com.pixel.intelligentsearch.core.data.widget.WidgetSettingsStore(customColorPrefs).isSaved(design))

        val subthemePrefs = createMockPrefs(mapOf("widget_system_subtheme" to "Custom"))
        assertTrue(com.pixel.intelligentsearch.core.data.widget.WidgetSettingsStore(subthemePrefs).isSaved(design))
    }

    @Test
    fun testHasSavedMaterialDesign_detectsCustomColorIntAndSubtheme() {
        val design = com.pixel.intelligentsearch.core.data.widget.WidgetDesign.MATERIAL
        val emptyPrefs = createMockPrefs(emptyMap())
        assertFalse(com.pixel.intelligentsearch.core.data.widget.WidgetSettingsStore(emptyPrefs).isSaved(design))

        val customColorPrefs = createMockPrefs(mapOf("widget_material_custom_color_int" to 0xFF654321.toInt()))
        assertTrue(com.pixel.intelligentsearch.core.data.widget.WidgetSettingsStore(customColorPrefs).isSaved(design))

        val subthemePrefs = createMockPrefs(mapOf("widget_material_subtheme" to "Custom"))
        assertTrue(com.pixel.intelligentsearch.core.data.widget.WidgetSettingsStore(subthemePrefs).isSaved(design))

        val lockBlackPrefs = createMockPrefs(mapOf("widget_material_lock_black" to true))
        assertTrue(com.pixel.intelligentsearch.core.data.widget.WidgetSettingsStore(lockBlackPrefs).isSaved(design))
    }

    @Test
    fun testDynamicThemeDetector_themeStateEnumIntegrity() {
        val states = com.pixel.intelligentsearch.core.theme.DynamicThemeDetector.ThemeState.values()
        assertTrue(states.contains(com.pixel.intelligentsearch.core.theme.DynamicThemeDetector.ThemeState.DYNAMIC_ACTIVE))
        assertTrue(states.contains(com.pixel.intelligentsearch.core.theme.DynamicThemeDetector.ThemeState.DYNAMIC_DISABLED))
        assertTrue(states.contains(com.pixel.intelligentsearch.core.theme.DynamicThemeDetector.ThemeState.UNSUPPORTED))
    }

    @Test
    fun testResolvedWidgetColors_dataClassIntegrity() {
        val colors = com.pixel.intelligentsearch.core.theme.DynamicThemeDetector.ResolvedWidgetColors(
            primary = 0xFF1973E8.toInt(),
            secondary = 0xFF5F6368.toInt(),
            tertiary = 0xFF188038.toInt(),
            primaryContainer = 0xFFD3E3FD.toInt(),
            surfaceContainer = 0xFFF1F3F4.toInt(),
            isDynamicActive = true
        )
        assertEquals(0xFF1973E8.toInt(), colors.primary)
        assertEquals(0xFF5F6368.toInt(), colors.secondary)
        assertEquals(0xFF188038.toInt(), colors.tertiary)
        assertEquals(0xFFD3E3FD.toInt(), colors.primaryContainer)
        assertEquals(0xFFF1F3F4.toInt(), colors.surfaceContainer)
        assertTrue(colors.isDynamicActive)
    }

    @Test
    fun testDynamicThemeDetector_jvmDefaultReturnsUnsupported() {
        val dummyContext = android.content.ContextWrapper(null)

        val state = com.pixel.intelligentsearch.core.theme.DynamicThemeDetector.getThemeState(dummyContext)
        assertEquals(com.pixel.intelligentsearch.core.theme.DynamicThemeDetector.ThemeState.UNSUPPORTED, state)

        val isActive = com.pixel.intelligentsearch.core.theme.DynamicThemeDetector.isDynamicColorActive(dummyContext)
        assertFalse(isActive)
    }

    @Test
    fun testDynamicThemeDetector_resolveWidgetColorsFallback() {
        val dummyContext = android.content.ContextWrapper(null)

        val darkColors = com.pixel.intelligentsearch.core.theme.DynamicThemeDetector.resolveWidgetColors(dummyContext, isDark = true)
        assertFalse(darkColors.isDynamicActive)
        assertEquals(0xFF303134.toInt(), darkColors.surfaceContainer)
        assertEquals(0xFF8AB4F8.toInt(), darkColors.primary)
        assertEquals(0xFFBDC1C6.toInt(), darkColors.secondary)
        assertEquals(0xFF81C995.toInt(), darkColors.tertiary)
        assertEquals(0xFF1E3A8A.toInt(), darkColors.primaryContainer)

        val lightColors = com.pixel.intelligentsearch.core.theme.DynamicThemeDetector.resolveWidgetColors(dummyContext, isDark = false)
        assertFalse(lightColors.isDynamicActive)
        assertEquals(0xFFF1F3F4.toInt(), lightColors.surfaceContainer)
        assertEquals(0xFF1973E8.toInt(), lightColors.primary)
        assertEquals(0xFF5F6368.toInt(), lightColors.secondary)
        assertEquals(0xFF188038.toInt(), lightColors.tertiary)
        assertEquals(0xFFD3E3FD.toInt(), lightColors.primaryContainer)
    }

    @Test
    fun testGetShortcutIconRes_mapsSearchAssistantAndNowPlaying() {
        assertEquals(
            com.pixel.intelligentsearch.R.drawable.ic_search_lens_expressive,
            getShortcutIconRes("Search")
        )
        assertEquals(
            com.pixel.intelligentsearch.R.drawable.ic_lens_action,
            getShortcutIconRes("Assistant")
        )
        assertEquals(
            com.pixel.intelligentsearch.R.drawable.ic_lens_action,
            getShortcutIconRes("Gemini")
        )
        // The Live shortcut uses the search widget's magnifier, not the assistant's sparkles.
        assertEquals(
            com.pixel.intelligentsearch.R.drawable.ic_search_lens_expressive,
            getShortcutIconRes("Live")
        )
        assertEquals(
            com.pixel.intelligentsearch.R.drawable.ic_music,
            getShortcutIconRes("Now Playing")
        )
        assertEquals(
            com.pixel.intelligentsearch.R.drawable.ic_music,
            getShortcutIconRes("Song Search")
        )
        assertEquals(
            com.pixel.intelligentsearch.R.drawable.ic_discover,
            getShortcutIconRes("Discover")
        )
        assertEquals(
            com.pixel.intelligentsearch.R.drawable.ic_discover_page,
            getShortcutIconRes("Discover Page")
        )
    }
}

