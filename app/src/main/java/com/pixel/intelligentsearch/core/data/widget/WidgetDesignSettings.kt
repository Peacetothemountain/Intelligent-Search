package com.pixel.intelligentsearch.core.data.widget

import androidx.compose.runtime.Immutable
import androidx.core.content.edit
import android.content.SharedPreferences
import android.graphics.Color
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.IntSetting
import com.pixel.intelligentsearch.core.data.settings.get
import com.pixel.intelligentsearch.core.data.settings.put
import com.pixel.intelligentsearch.core.theme.MaterialYouPaletteHelper
import kotlin.reflect.KClass

/** Precomputed SharedPreferences key names for one [WidgetDesign], avoiding per-load string interpolations. */
internal class DesignKeys(prefix: String, isSystem: Boolean) {
    val savedFlag = "${prefix}_design_saved"
    val subtheme = "${prefix}_subtheme"
    val customColorInt = "${prefix}_custom_color_int"
    val legacySavedCheck = if (isSystem) "widget_custom_hue" else "${prefix}_lock_black"
    val materialGIcon = "${prefix}_material_g_icon"
    val customGIconColor = "${prefix}_custom_g_icon_color"
    val customMicColor = "${prefix}_custom_mic_color"
    val customShortcut1Color = "${prefix}_custom_shortcut1_color"
    val customShortcut2Color = "${prefix}_custom_shortcut2_color"
    val customShortcut3Color = "${prefix}_custom_shortcut3_color"
    val customActionIconColor = "${prefix}_custom_action_icon_color"
    val customShortcutsColor = "${prefix}_custom_shortcuts_color"
    val customSyncColors = "${prefix}_custom_sync_colors"
    val customKeepSystemG = "${prefix}_custom_keep_system_g"
    val customColorHct = "${prefix}_custom_color_hct"
    val customHue = "${prefix}_custom_hue"
    val customSaturation = "${prefix}_custom_saturation"
    val customLightness = "${prefix}_custom_lightness"
    val customColorOpacity = "${prefix}_custom_color_opacity"
    val backgroundTransparency = "${prefix}_background_transparency"
    val showGIcon = "${prefix}_show_g_icon"
    val showDoodles = "${prefix}_show_doodles"
    val showVoice = "${prefix}_show_voice"
    val shortcut1 = "${prefix}_shortcut_1"
    val shortcut2 = "${prefix}_shortcut_2"
    val shortcut3 = "${prefix}_shortcut_3"
    val shortcutOrder = "${prefix}_shortcut_order"
    val lockBlack = "${prefix}_lock_black"
    val lockPillColor = "${prefix}_lock_pill_color"
    val actionIcon = "${prefix}_action_icon"
}

/** The two widget designs, each with its own saved customization under its own key prefix. */
enum class WidgetDesign(val prefix: String, val themeStyle: String) {
    SYSTEM("widget_system", "System Default"),
    MATERIAL("widget_material", "Material You (Minimal)");

    internal val keys: DesignKeys = DesignKeys(prefix, isSystem = prefix == "widget_system")

    val savedFlagKey: String get() = keys.savedFlag

    /** The design's outline and corner settings. */
    val outlineThicknessKey: IntSetting
        get() = if (this == SYSTEM) SettingsManager.WIDGET_SYSTEM_OUTLINE_THICKNESS else SettingsManager.WIDGET_MATERIAL_OUTLINE_THICKNESS
    val cornerRadiusKey: IntSetting
        get() = if (this == SYSTEM) SettingsManager.WIDGET_SYSTEM_CORNER_RADIUS else SettingsManager.WIDGET_MATERIAL_CORNER_RADIUS
}

/** Custom colors for each widget element (used by the "Custom" G icon style). */
@Immutable
data class WidgetElementColors(
    val gIcon: Int,
    val mic: Int,
    val shortcut1: Int,
    val shortcut2: Int,
    val shortcut3: Int,
    val action: Int
)

/** The Inner Pill & Circle's color until one is picked: the near-black #121212 it has always been forced to. */
const val DEFAULT_LOCKED_PILL_COLOR: Int = 0xFF121212.toInt()

/**
 * Everything the user customizes for one widget design. Hue is 0..360, saturation, lightness, color opacity
 * and background transparency are 0..100 (what the sliders show). [lockBlack] and [actionIcon] only apply to
 * the Material design.
 */
@Immutable
data class WidgetDesignSettings(
    val subtheme: String,
    val gIconTheme: String,
    val elementColors: WidgetElementColors,
    val syncColors: Boolean,
    val keepSystemG: Boolean,
    val hue: Float,
    val saturation: Float,
    val lightness: Float,
    val colorOpacity: Float,
    val transparency: Float,
    val showGIcon: Boolean,
    val showVoice: Boolean,
    val shortcut1: String,
    val shortcut2: String,
    val shortcut3: String,
    val slotOrder: String,
    val lockBlack: Boolean,
    val actionIcon: String,
    /** Whether the G gets the day's animated doodle on holidays and the first day of each season (only while it's shown). */
    val showDoodles: Boolean = true,
    /** The bar's outline in dp (the Material design's rim), 0 to [MAX_OUTLINE_THICKNESS]. */
    val outlineThickness: Int = 0,
    /** The bar's outer corner radius in dp, 0 to [MAX_CORNER_RADIUS]; drawn at most half the bar's height. */
    val cornerRadius: Int = 28,
    /** The color the Material design's Inner Pill & Circle are forced to while [lockBlack] is on (opaque). */
    val lockedPillColor: Int = DEFAULT_LOCKED_PILL_COLOR
) {
    /**
     * The custom pill color these settings produce (what the widget draws for the "Custom" subtheme): the HCT seed
     * Hue, Saturation and Lightness pick ([MaterialYouPaletteHelper.seedColor]), as opaque as Color Opacity says.
     */
    val customColorInt: Int by lazy(LazyThreadSafetyMode.NONE) {
        (MaterialYouPaletteHelper.seedColor(hue, saturation, lightness) and 0xFFFFFF) or
            ((colorOpacity / 100f * 255).toInt().coerceIn(0, 255) shl 24)
    }
}

/**
 * Values that depend on the device rather than on stored settings: the theme's primary color (default for
 * custom element colors, hue and saturation), and whether dynamic color is active (default G icon style).
 */
data class WidgetDefaults(val primaryColor: Int, val isDynamicColorActive: Boolean) {
    private val hsv = FloatArray(3).also { Color.colorToHSV(primaryColor, it) }
    val hue: Int get() = hsv[0].toInt()
    val saturation: Int get() = (hsv[1] * 100f).toInt()
}

/**
 * Reads and writes widget design settings. The single place that knows the per-design key names and the
 * fallbacks to the keys older versions shared between designs ("widget_custom_hue", "widget_shortcut_1", ...),
 * so the settings screen and the widget renderer can't disagree.
 */
class WidgetSettingsStore(private val prefs: SharedPreferences) {

    /**
     * Whether the stored values for [design] are the user's choices: saved by this version's editor, or left
     * behind by an older build, which wrote the design's own keys without the saved flag (and, for the System
     * design, the shared custom hue). Until then the design shows its defaults.
     */
    fun isSaved(design: WidgetDesign): Boolean {
        val k = design.keys
        return prefs.getBoolean(k.savedFlag, false) ||
            prefs.contains(k.subtheme) ||
            prefs.contains(k.customColorInt) ||
            prefs.contains(k.legacySavedCheck)
    }

    fun load(design: WidgetDesign, defaults: WidgetDefaults): WidgetDesignSettings {
        val k = design.keys
        val saved = isSaved(design)
        val isSystem = design == WidgetDesign.SYSTEM

        fun string(perDesign: String, legacy: String, default: String): String =
            prefs.getString(perDesign, if (saved) prefs.getString(legacy, default) else default) ?: default
        fun int(perDesign: String, legacy: String, default: Int): Int =
            prefs.getInt(perDesign, if (saved) prefs.getInt(legacy, default) else default)
        // Element colors: per-design key, else the old shared key, else the fallback. The old builds wrote
        // Google blue as a placeholder; an unsaved placeholder means "use the fallback". For the slots the
        // fallback is the old single "all shortcuts" color when one was stored, else the theme color.
        fun color(perDesign: String, legacy: String, fallback: Int = defaults.primaryColor): Int {
            val value = prefs.getInt(perDesign, prefs.getInt(legacy, fallback))
            return if (value == GOOGLE_BLUE_PLACEHOLDER && !prefs.contains(perDesign)) fallback else value
        }
        val slotFallback = when {
            prefs.contains(k.customShortcutsColor) -> prefs.getInt(k.customShortcutsColor, defaults.primaryColor)
            prefs.contains("widget_custom_shortcuts_color") -> prefs.getInt("widget_custom_shortcuts_color", defaults.primaryColor)
            else -> defaults.primaryColor
        }
        // Hue 277 / saturation 51 were the old hard-coded defaults; when not saved for this design, use the theme's.
        fun themed(perDesign: String, legacy: String, oldDefault: Int, themeDefault: Int): Int {
            val value = int(perDesign, legacy, themeDefault)
            return if (value == oldDefault && !prefs.contains(perDesign)) themeDefault else value
        }
        fun shortcut(perDesign: String, legacy: String, default: String): String =
            string(perDesign, legacy, default).let { if (it == "Voice Search") "None" else it }

        // Hue, Saturation and Lightness pick an HCT seed. Versions before the seed's flag read them as HSV, so values
        // they left (or none, for the defaults they showed) are read as the color they showed, in the whole numbers
        // the sliders hold.
        val hue = themed(k.customHue, "widget_custom_hue", 277, defaults.hue)
        val saturation = themed(k.customSaturation, "widget_custom_saturation", 51, defaults.saturation)
        val lightness = int(k.customLightness, "widget_custom_lightness", 100)
        val seed = if (prefs.getBoolean(k.customColorHct, false)) {
            MaterialYouPaletteHelper.SeedSliders(hue.toFloat(), saturation.toFloat(), lightness.toFloat())
        } else {
            val shown = Color.HSVToColor(floatArrayOf(hue.toFloat(), (saturation / 100f).coerceIn(0f, 1f), (lightness / 100f).coerceIn(0f, 1f)))
            MaterialYouPaletteHelper.wholeSeedSliders(shown, greyHue = hue.toFloat())
        }

        val defaultGIcon = if (isSystem) {
            if (defaults.isDynamicColorActive) "Material G Icon" else "System G Icon"
        } else "Material G Icon"

        return WidgetDesignSettings(
            subtheme = string(k.subtheme, "widget_subtheme", if (isSystem) "System" else "Material"),
            gIconTheme = string(k.materialGIcon, "widget_material_g_icon", defaultGIcon),
            elementColors = WidgetElementColors(
                gIcon = color(k.customGIconColor, "widget_custom_g_icon_color"),
                mic = color(k.customMicColor, "widget_custom_mic_color", slotFallback),
                shortcut1 = color(k.customShortcut1Color, "widget_custom_shortcut1_color", slotFallback),
                shortcut2 = color(k.customShortcut2Color, "widget_custom_shortcut2_color", slotFallback),
                shortcut3 = color(k.customShortcut3Color, "widget_custom_shortcut3_color", slotFallback),
                action = color(k.customActionIconColor, "widget_custom_action_icon_color")
            ),
            syncColors = prefs.getBoolean(k.customSyncColors, prefs.getBoolean("widget_custom_sync_colors", false)),
            keepSystemG = prefs.getBoolean(k.customKeepSystemG, prefs.getBoolean("widget_custom_keep_system_g", false)),
            hue = seed.hue,
            saturation = seed.saturation,
            lightness = seed.lightness,
            colorOpacity = int(k.customColorOpacity, "widget_custom_color_opacity", 100).toFloat(),
            transparency = int(k.backgroundTransparency, "widget.background.transparency", if (isSystem) 0 else 28).toFloat(),
            showGIcon = showsGIcon(design, saved),
            showVoice = if (saved) prefs.getBoolean(k.showVoice, prefs[SettingsManager.WIDGET_SHOW_VOICE]) else true,
            shortcut1 = shortcut(k.shortcut1, "widget_shortcut_1", "Google Lens"),
            shortcut2 = shortcut(k.shortcut2, "widget_shortcut_2", "None"),
            shortcut3 = shortcut(k.shortcut3, "widget_shortcut_3", "None"),
            slotOrder = string(k.shortcutOrder, "widget_shortcut_order", DEFAULT_SLOT_ORDER),
            lockBlack = prefs.getBoolean(k.lockBlack, true),
            lockedPillColor = prefs.getInt(k.lockPillColor, DEFAULT_LOCKED_PILL_COLOR) or 0xFF000000.toInt(),
            actionIcon = string(k.actionIcon, "widget_action_icon", "Search"),
            showDoodles = prefs.getBoolean(k.showDoodles, true),
            outlineThickness = prefs[design.outlineThicknessKey],
            cornerRadius = prefs[design.cornerRadiusKey]
        )
    }

    private fun showsGIcon(design: WidgetDesign, saved: Boolean = isSaved(design)): Boolean =
        if (saved) prefs.getBoolean(design.keys.showGIcon, prefs.getBoolean("widget_show_g_icon", true)) else true

    /** Whether [design] draws the day's doodle with its G: the G is shown and doodles are on. */
    fun showsDoodle(design: WidgetDesign): Boolean =
        showsGIcon(design) && prefs.getBoolean(design.keys.showDoodles, true)

    /**
     * Turns [design]'s doodles on or off straight away, leaving the rest of the design as last saved: the editor's
     * Doodles switch applies at once rather than waiting for Save.
     */
    fun saveShowDoodles(design: WidgetDesign, show: Boolean) {
        prefs.edit { putBoolean(design.keys.showDoodles, show) }
    }

    /** Writes [settings] for [design] into [editor] and marks the design saved; the caller applies the edit. */
    fun save(design: WidgetDesign, settings: WidgetDesignSettings, editor: SharedPreferences.Editor) {
        val k = design.keys
        val c = settings.elementColors
        editor
            .putBoolean(k.savedFlag, true)
            .putString(k.subtheme, settings.subtheme)
            .putString(k.materialGIcon, settings.gIconTheme)
            .putInt(k.customGIconColor, c.gIcon)
            .putInt(k.customMicColor, c.mic)
            .putInt(k.customShortcut1Color, c.shortcut1)
            .putInt(k.customShortcut2Color, c.shortcut2)
            .putInt(k.customShortcut3Color, c.shortcut3)
            .putInt(k.customActionIconColor, c.action)
            .putBoolean(k.customSyncColors, settings.syncColors)
            .putBoolean(k.customKeepSystemG, settings.keepSystemG)
            .putBoolean(k.customColorHct, true)
            .putInt(k.customHue, settings.hue.toInt())
            .putInt(k.customSaturation, settings.saturation.toInt())
            .putInt(k.customLightness, settings.lightness.toInt())
            .putInt(k.customColorOpacity, settings.colorOpacity.toInt())
            .putInt(k.customColorInt, settings.customColorInt)
            .put(design.outlineThicknessKey, settings.outlineThickness)
            .put(design.cornerRadiusKey, settings.cornerRadius)
            .putInt(k.backgroundTransparency, settings.transparency.toInt())
            .putBoolean(k.showGIcon, settings.showGIcon)
            .putBoolean(k.showDoodles, settings.showDoodles)
            .putBoolean(k.showVoice, settings.showVoice)
            .putString(k.shortcut1, settings.shortcut1)
            .putString(k.shortcut2, settings.shortcut2)
            .putString(k.shortcut3, settings.shortcut3)
            .putString(k.shortcutOrder, settings.slotOrder)
        if (design == WidgetDesign.MATERIAL) {
            editor
                .putBoolean(k.lockBlack, settings.lockBlack)
                .putInt(k.lockPillColor, settings.lockedPillColor)
                .putString(k.actionIcon, settings.actionIcon)
        }
    }

    companion object {
        const val DEFAULT_SLOT_ORDER = "shortcut1,mic,shortcut2,shortcut3"

        /** Set once [design]'s Hue, Saturation and Lightness are stored as an HCT seed rather than as HSV. */
        fun hctFlagKey(design: WidgetDesign): String = design.keys.customColorHct
        private const val GOOGLE_BLUE_PLACEHOLDER = 0xFF4285F4.toInt()

        /**
         * Every key this store and the search overlay's Lens icon read for a design, named after the design's prefix,
         * with the type each is read as (whichever design writes it). A restored backup is held to these types
         * (BackupPreferenceSchema), so a value of another type can't reach the getInt or getString that reads it. A key
         * added to [load] or [save] belongs here too.
         */
        val DESIGN_KEY_TYPES: Map<String, KClass<*>> = buildMap {
            for (suffix in listOf(
                "design_saved", "custom_sync_colors", "custom_keep_system_g", "custom_color_hct", "show_g_icon",
                "show_doodles", "show_voice", "lock_black"
            )) put(suffix, Boolean::class)
            for (suffix in listOf(
                "custom_g_icon_color", "custom_mic_color", "custom_shortcut1_color", "custom_shortcut2_color",
                "custom_shortcut3_color", "custom_action_icon_color", "custom_shortcuts_color", "custom_hue",
                "custom_saturation", "custom_lightness", "custom_color_opacity", "custom_color_int",
                "background_transparency", "lock_pill_color"
            )) put(suffix, Int::class)
            for (suffix in listOf(
                "subtheme", "material_g_icon", "shortcut_1", "shortcut_2", "shortcut_3", "shortcut_order", "action_icon"
            )) put(suffix, String::class)
        }
    }
}

/** The thickest outline the bar can have, in dp. */
const val MAX_OUTLINE_THICKNESS = 12

/** The largest corner radius that can be stored, in dp (the bar draws at most half its height). */
const val MAX_CORNER_RADIUS = 40
