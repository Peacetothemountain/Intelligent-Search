package com.pixel.intelligentsearch.core.backup

import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.BooleanSetting
import com.pixel.intelligentsearch.core.data.settings.IntSetting
import com.pixel.intelligentsearch.core.data.settings.SearchPillProfiles
import com.pixel.intelligentsearch.core.data.settings.SettingKey
import com.pixel.intelligentsearch.core.data.settings.StringSetSetting
import com.pixel.intelligentsearch.core.data.settings.StringSetting
import com.pixel.intelligentsearch.core.data.widget.WidgetDesign
import com.pixel.intelligentsearch.core.data.widget.WidgetSettingsStore

/**
 * What a restored SharedPreferences entry is allowed to look like. Backup files are user-supplied, so a
 * value of the wrong type (ClassCastException on read) or out of range (e.g. a negative result count fed
 * to take()) would otherwise crash search on every launch until app data is cleared.
 */
internal object BackupPreferenceSchema {

    const val MAX_KEYS = 2_000

    /**
     * Settings that only mean something on this phone, so backups leave them out and a restore keeps this phone's
     * own: the folders and photos granted to it, per-type "Open Files With" app picks (installed packages are
     * device-local and an untrusted backup must not redirect private SAF file read grants to an attacker-picked
     * package), and Finish Setting Up's "I'm Done for Now" (a new phone still needs its own permissions and folders,
     * so its checklist shows again).
     */
    val DEVICE_LOCAL_KEYS: Set<String> =
        com.pixel.intelligentsearch.core.data.UserGrantedFiles.DEVICE_LOCAL_KEYS +
            SettingsManager.SETUP_CHECKLIST_DISMISSED.name +
            SettingsManager.FILES_OPEN_WITH.values.map { it.name }
    const val MAX_STRING_LENGTH = 64 * 1024
    const val MAX_STRING_SET_SIZE = 1_000

    /**
     * Expected preference types for all known keys: auto-derived from [SettingsManager.ALL] (excluding debug keys),
     * every per-design widget key in [WidgetSettingsStore.DESIGN_KEY_TYPES], and a small explicit supplement for
     * legacy shared widget keys and non-[SettingsManager] preferences.
     */
    private val READ_TYPES: Map<String, String> = buildMap {
        for (setting in SettingsManager.ALL) {
            if (isDebugKey(setting.name)) continue
            val type = typeOf(setting)
            for (name in setting.allNames) {
                if (!isDebugKey(name)) put(name, type)
            }
        }
        // Every key each widget design reads, for every design, whichever one writes it: a key only the Material
        // design saves (its Inner Pill color) is still read for the System design.
        for (design in WidgetDesign.entries) {
            for ((suffix, type) in WidgetSettingsStore.DESIGN_KEY_TYPES) {
                put("${design.prefix}_$suffix", when (type) {
                    Boolean::class -> "BOOLEAN"
                    Int::class -> "INT"
                    else -> "STRING"
                })
            }
        }
        // The element colors older versions shared between the designs, read with getInt (WidgetSettingsStore).
        for (element in listOf("g_icon", "mic", "shortcut1", "shortcut2", "shortcut3", "action_icon", "shortcuts")) {
            put("widget_custom_${element}_color", "INT")
        }
        // Explicit supplement for non-SettingsManager preferences and legacy shared widget keys.
        fun typed(type: String, vararg keys: String) { for (key in keys) put(key, type) }
        typed(
            "BOOLEAN",
            "widget_custom_keep_system_g", "widget_custom_sync_colors",
            "widget_show_g_icon", "widget_suppress_unsaved_warning"
        )
        typed(
            "INT",
            "active_app_search_profile", "widget.background.transparency",
            "widget_custom_color_opacity", "widget_custom_hue",
            "widget_custom_lightness", "widget_custom_saturation"
        )
        typed(
            "STRING",
            "search_sections_config_json", "widget_action_icon", "widget_material_g_icon",
            "widget_shortcut_1", "widget_shortcut_2", "widget_shortcut_3",
            "widget_shortcut_order", "widget_subtheme"
        )
    }

    // The pill profiles' working copies and saved states, named by profile number (SearchPillProfiles).
    private val PILL_PROFILE_KEY = Regex("app_search_profile_\\d+(_saved)?")

    /** The backup file's type label for a declared [setting]. */
    fun typeOf(setting: SettingKey<*>): String = when (setting) {
        is BooleanSetting -> "BOOLEAN"
        is IntSetting -> "INT"
        is StringSetting -> "STRING"
        is StringSetSetting -> "STRING_SET"
    }

    /** Widget shortcuts that expose a custom URL/app action (`<name>_custom_type` / `<name>_custom_value`). */
    val CUSTOMIZABLE_SHORTCUTS = setOf("Weather", "Sports", "Dictionary")

    /** The valid stored values for a widget shortcut's `<name>_custom_type` key. */
    val CUSTOM_SHORTCUT_TYPES = setOf("default", "url", "app")

    /**
     * The type the app reads [key] with: a declared setting's own type first, then the literal names above and keys
     * it names at runtime; null for keys nothing reads by type. A restore leaves a key with no type here out, unless
     * this phone already stores it, when it must match the type stored.
     */
    fun expectedType(key: String): String? = READ_TYPES[key] ?: SettingsManager.keyFor(key)?.let(::typeOf) ?: when {
        // A widget shortcut's custom action, named after the shortcut.
        key.endsWith("_custom_type") || key.endsWith("_custom_value") -> "STRING"
        PILL_PROFILE_KEY.matches(key) -> "STRING"
        else -> null
    }

    /** Ranges the settings UI can produce; restored ints outside them are rejected. */
    fun intRange(key: String): IntRange? = when {
        // 0 is legitimate: switching to an empty pill profile stores a shortcut count of 0.
        key.endsWith("_results_count") -> 0..20
        key.startsWith("search_weight_") -> 0..100
        key.endsWith("_hue") -> 0..360
        key.endsWith("_saturation") || key.endsWith("_lightness") -> 0..100
        key.contains("blur") || key.contains("transparency") || key.endsWith("opacity") -> 0..100
        key == "tutorial_step" -> 0..20
        key == "active_app_search_profile" -> 1..SearchPillProfiles.PROFILE_COUNT
        // Any other declared setting with a range (the Widget and shortcuts positions) is held to it.
        else -> (SettingsManager.keyFor(key) as? IntSetting)?.range
    }

    /** Debug-only switches are never imported: a backup must not turn on developer behaviour. */
    fun isDebugKey(key: String): Boolean = key.startsWith("debug.") || key.startsWith("debug_")
}
