package com.pixel.intelligentsearch.core.data

import com.pixel.intelligentsearch.core.data.widget.MAX_CORNER_RADIUS
import com.pixel.intelligentsearch.core.data.widget.MAX_OUTLINE_THICKNESS
import com.pixel.intelligentsearch.core.data.widget.WidgetProfiles
import com.pixel.intelligentsearch.core.util.storageContext
import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.edit
import com.pixel.intelligentsearch.core.answers.LiveAnswerEngine
import com.pixel.intelligentsearch.core.data.settings.BooleanSetting
import com.pixel.intelligentsearch.core.data.settings.IntSetting
import com.pixel.intelligentsearch.core.data.settings.SettingKey
import com.pixel.intelligentsearch.core.data.settings.StringSetSetting
import com.pixel.intelligentsearch.core.data.settings.StringSetting
import com.pixel.intelligentsearch.core.data.settings.get
import com.pixel.intelligentsearch.core.data.settings.put
import com.pixel.intelligentsearch.core.security.NetworkPolicy
import com.pixel.intelligentsearch.core.theme.ThemeMode
import com.pixel.intelligentsearch.core.util.isRobolectricTest
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/** Immutable snapshot of the app-wide settings, read by the overlay, settings screens and services. */
@androidx.compose.runtime.Immutable
data class IntelligentSearchSettings(
    val theme: String = SettingsManager.THEME.default,
    val searchApps: Boolean = SettingsManager.SEARCH_APPS.default,
    val searchContacts: Boolean = SettingsManager.SEARCH_CONTACTS.default,
    val searchFiles: Boolean = SettingsManager.SEARCH_FILES.default,
    val searchWeb: Boolean = SettingsManager.SEARCH_WEB.default,
    val searchCalculator: Boolean = SettingsManager.SEARCH_CALCULATOR.default,
    val backgroundBlur: Int = SettingsManager.BACKGROUND_BLUR.default,
    val showWallpaper: Boolean = SettingsManager.SHOW_WALLPAPER.default,
    val backgroundTransparency: Int = SettingsManager.BACKGROUND_TRANSPARENCY.default,
    val pillOpacity: Int = SettingsManager.PILL_OPACITY.default,
    val searchEngine: String = SettingsManager.SEARCH_ENGINE.default,
    val customSearchEngineUrl: String = SettingsManager.CUSTOM_SEARCH_ENGINE_URL.default,
    val filesHiddenFiles: Boolean = SettingsManager.FILES_HIDDEN_FILES.default,
    val filesThumbnails: Boolean = SettingsManager.FILES_THUMBNAILS.default,
    val bottomSearch: Boolean = SettingsManager.BOTTOM_SEARCH.default,
    val bottomSearchResult: Boolean = SettingsManager.BOTTOM_SEARCH_RESULT.default,
    val searchPills: String = SettingsManager.SEARCH_PILLS.default,
    val widgetThemeStyle: String = SettingsManager.WIDGET_THEME_STYLE.default,
    val hiddenApps: Set<String> = SettingsManager.HIDDEN_APPS.default,
    val appQuickLaunch: Boolean = SettingsManager.APP_QUICK_LAUNCH.default,
    val contactDirectCall: Boolean = SettingsManager.CONTACT_DIRECT_CALL.default,
    val appFuzzySearch: Boolean = SettingsManager.APP_FUZZY_SEARCH.default,
    val quickSearchHorizontal: Boolean = SettingsManager.QUICK_SEARCH_HORIZONTAL.default,
    val webResultsCount: Int = SettingsManager.WEB_RESULTS_COUNT.default,
    val contactResultsCount: Int = SettingsManager.CONTACT_RESULTS_COUNT.default,
    val fileResultsCount: Int = SettingsManager.FILE_RESULTS_COUNT.default,
    val shortcutResultsCount: Int = SettingsManager.SHORTCUT_RESULTS_COUNT.default,
    val contextAwareQuickApps: Boolean = SettingsManager.CONTEXT_AWARE_QUICK_APPS.default,
    val suggestedApps: Boolean = SettingsManager.SUGGESTED_APPS.default,
    val smartClipboardSuggestions: Boolean = SettingsManager.SMART_CLIPBOARD_SUGGESTIONS.default,
    val activeIconPack: String = SettingsManager.ACTIVE_ICON_PACK.default,
    val customIconPills: String = SettingsManager.CUSTOM_ICON_PILLS.default,
    val searchPreviousSearches: Boolean = SettingsManager.SEARCH_PREVIOUS_SEARCHES.default,
    val customBangsJson: String = SettingsManager.CUSTOM_BANGS_JSON.default,
    val webShortcutTriggerSymbol: String = SettingsManager.WEB_SHORTCUT_TRIGGER_SYMBOL.default,
    val matrixAnimationEnabled: Boolean = SettingsManager.MATRIX_ANIMATION_ENABLED.default,
    val disabledWebShortcuts: Set<String> = SettingsManager.DISABLED_WEB_SHORTCUTS.default,
    val recallDismissedNotifications: Boolean = SettingsManager.RECALL_DISMISSED_NOTIFICATIONS.default
)

/**
 * The single store for app-wide settings: one SharedPreferences file, read synchronously (widgets,
 * direct boot and the overlay's first frame need that) and observed as flows. Every setting is declared
 * once below with its type, default and any older spellings.
 */
@Singleton
class SettingsManager @Inject constructor(@param:ApplicationContext private val context: Context) {

    companion object {
        private const val TAG = "SettingsManager"
        const val PREFS_NAME = "PREFERENCES_CUSTOMISATIONS"
        internal const val LEGACY_DATASTORE_NAME = "intelligent_search_settings"

        /** Bumped when stored data needs a one-time migration. */
        internal const val STORAGE_VERSION_KEY = "settings_storage_version"
        private const val SINGLE_STORE_VERSION = 1
        private const val CURRENT_STORAGE_VERSION = 2
        private const val MIRRORED_STORAGE_VERSION_KEY = "direct_boot_mirror_version"

        private const val DEFAULT_SEARCH_PILLS = "com.android.chrome,com.google.android.apps.maps," +
            "com.google.android.youtube,com.android.vending,com.google.android.contacts,com.google.android.apps.nbu.files"

        val THEME = StringSetting("night.mode", ThemeMode.SYSTEM.storedValue, "theme")
        val SEARCH_APPS = BooleanSetting("search.apps", true, "search_apps")
        val SEARCH_CONTACTS = BooleanSetting("search.contacts", false, "search_contacts")
        val SEARCH_FILES = BooleanSetting("search.files", false, "search_files")
        val SEARCH_WEB = BooleanSetting("search.web", true, "search_web")
        val SEARCH_WEB_SUGGESTIONS = BooleanSetting("search.web.suggestions", true)
        val SEARCH_PREVIOUS_SEARCHES = BooleanSetting("search_previous_searches", true)
        val SEARCH_CALCULATOR = BooleanSetting("search.calculator", true, "search_calculator")
        /** Fetches the European Central Bank's rates for currency answers once a day while the Calculator is on; off, nothing is fetched. */
        val LIVE_CURRENCY_RATES = BooleanSetting("live_currency_rates", true)
        /**
         * Where weather answers are for when the query names no place: "latitude,longitude;name", empty for none. Set
         * from the weather card (Set Location); while it is empty the phone's approximate location is used, if allowed.
         */
        val WEATHER_HOME_LOCATION = StringSetting("weather_home_location", "")
        /**
         * The scale every temperature shows in (TemperatureChoice): "auto" follows the phone's region, "fahrenheit" or
         * "celsius" always. A query that names one ("weather in celsius") still gets that one.
         */
        val TEMPERATURE_UNIT = StringSetting("temperature_unit", "auto")
        /**
         * Switched app shortcut results on; nothing reads it any more. Android lets only the home screen app read
         * other apps' shortcuts, so they never showed, and the row became the Quick App Panel switch
         * ([QUICK_SEARCH_HORIZONTAL]). Stays declared so the migration and older backups recognise it.
         */
        val SEARCH_SHORTCUTS = BooleanSetting("search.shortcuts", true, "search_shortcuts")
        val BACKGROUND_BLUR = IntSetting("search.background.blur", 50, 0..100, "background.blur")
        val SHOW_WALLPAPER = BooleanSetting("search.background.show.wall", true, "show_wallpaper", "show.wallpaper")
        val BACKGROUND_TRANSPARENCY = IntSetting("search.background.transparency", 50, 0..100, "background.transparency")
        /** The search pill's opacity in percent; see [PILL_OPACITY_LINEAR_KEY] for what older versions stored. */
        val PILL_OPACITY = IntSetting("search.pill.opacity", 100, 0..100, "pill.opacity")
        val SEARCH_ENGINE = StringSetting("search.engine", "Google")
        val CUSTOM_SEARCH_ENGINE_URL = StringSetting("custom_search_engine_url", "")
        val CUSTOM_SEARCH_ENGINE_NAME = StringSetting("custom_search_engine_name", "Custom")
        val FILES_HIDDEN_FILES = BooleanSetting("search.files.hidden.files", false, "search_files_hidden_files")
        /** Reads the text inside chosen images with Google Play services; off until the user turns it on. */
        val FILES_IMAGE_TEXT = BooleanSetting("search.files.image_text", false)
        val FILES_THUMBNAILS = BooleanSetting("search.files.thumbnails", true, "search_files_thumbnails")
        /**
         * Subfolders of the chosen folders that file search skips, as tree URIs. Like the chosen folders themselves
         * they only mean something on this phone, so backups leave them out (BackupPreferenceSchema.DEVICE_LOCAL_KEYS).
         */
        val FILES_EXCLUDED_FOLDERS = StringSetSetting("search.files.excluded_folders", emptySet())
        /** The app each file type opens with ([OpenWithChoice]); the phone's default app unless chosen. */
        val FILES_OPEN_WITH: Map<FileTypeGroup, StringSetting> = FileTypeGroup.entries.associateWith { group ->
            StringSetting("search.files.open_with.${group.id}", OpenWithChoice.DEFAULT_STORED)
        }
        val MORPH_ANIMATION_ENABLED = BooleanSetting("morph_animation_enabled", true)
        val BOTTOM_SEARCH = BooleanSetting("settings.bottom.search", true, "bottom_search")
        val BOTTOM_SEARCH_RESULT = BooleanSetting("settings.bottom.search.result", true, "bottom_search_result")
        val TUTORIAL_COMPLETED = BooleanSetting("tutorial_completed", false)
        val FORCE_TUTORIAL = BooleanSetting("force_tutorial", false)
        val TUTORIAL_STEP = IntSetting("tutorial_step", 0, 0..20)
        // Nothing reads this, WIDGET_SHOW_GEMINI, QUICK_SEARCH_YOUTUBE/WIKIPEDIA/PLAY_STORE/MAPS or
        // DIAGNOSTICS_OVERLAY_ENABLED any more; they stay declared so the migration and older backups recognise them.
        val G_ICON_ENABLED = BooleanSetting("g_icon_enabled", true)
        val WIDGET_SHOW_VOICE = BooleanSetting("widget_show_voice", true)
        val WIDGET_SHOW_GEMINI = BooleanSetting("widget_show_gemini", true)
        val QUICK_SEARCH_YOUTUBE = BooleanSetting("quick_search_youtube", true)
        val QUICK_SEARCH_WIKIPEDIA = BooleanSetting("quick_search_wikipedia", true)
        val QUICK_SEARCH_PLAY_STORE = BooleanSetting("quick_search_play_store", true)
        val QUICK_SEARCH_MAPS = BooleanSetting("quick_search_maps", true)
        val SEARCH_PILLS = StringSetting("search_pills", DEFAULT_SEARCH_PILLS, "search.pills")
        val WIDGET_THEME_STYLE = StringSetting("widget.theme.style", "System Default", "widget_theme_style")
        val HIDDEN_APPS = StringSetSetting("hidden_apps", emptySet())
        val APP_QUICK_LAUNCH = BooleanSetting("app_quick_launch", false)
        val CONTACT_DIRECT_CALL = BooleanSetting("contact_direct_call", false, "contact.direct.call")
        val APP_FUZZY_SEARCH = BooleanSetting("app.fuzzy.search", true, "app_fuzzy_search")
        /** The overlay's quick-app panel; switched in Results. */
        val QUICK_SEARCH_HORIZONTAL = BooleanSetting("quick_search_horizontal", false, "quick.search.horizontal")
        val WEB_RESULTS_COUNT = IntSetting("web_results_count", 5, 0..20)
        val CONTACT_RESULTS_COUNT = IntSetting("contact_results_count", 5, 0..20)
        val FILE_RESULTS_COUNT = IntSetting("file_results_count", 5, 0..20)
        /**
         * Max Quick Panel Apps: how many apps the quick-app panel shows, chosen or recent. Named for the shortcut
         * results it once capped; the name stays so backups keep restoring it. See [QUICK_PANEL_CAPS_CHOSEN_APPS_KEY].
         */
        val SHORTCUT_RESULTS_COUNT = IntSetting("shortcut_results_count", 6, 1..20)
        val SEARCH_WEIGHT_APPS = IntSetting("search_weight_apps", 50, 0..100)
        val SEARCH_WEIGHT_CONTACTS = IntSetting("search_weight_contacts", 50, 0..100)
        val SEARCH_WEIGHT_FILES = IntSetting("search_weight_files", 50, 0..100)
        val SEARCH_WEIGHT_WEB = IntSetting("search_weight_web", 50, 0..100)
        val CONTEXT_AWARE_QUICK_APPS = BooleanSetting("context_aware_quick_apps", false)
        /** Shows the apps most likely to be opened next while the search is empty and the Quick App Panel is off. */
        val SUGGESTED_APPS = BooleanSetting("suggested_apps", true)
        val SMART_CLIPBOARD_SUGGESTIONS = BooleanSetting("smart_clipboard_suggestions", false)
        /** The assistant gesture starts listening; off, it opens search with the keyboard ready instead. */
        val ASSISTANT_STARTS_WITH_VOICE = BooleanSetting("assistant_starts_with_voice", false)

        /** The one-time rating line in At a Glance has been answered (rated, feedback sent or "Not Now"). */
        val RATING_ASK_DONE = BooleanSetting("rating_ask_done", false)
        /** Thanksgiving year of the last holiday season whose theme discovery card was picked or dismissed. */
        val HOLIDAY_THEME_PROMPT_DISMISSED_YEAR = IntSetting("holiday_theme_prompt_dismissed_year", 0, 0..9999)

        val ACTIVE_ICON_PACK = StringSetting("active_icon_pack", "system_default")
        val SEARCH_OVERLAY_ENABLED = BooleanSetting("search_overlay_enabled", true)
        val CUSTOM_ICON_PILLS = StringSetting("custom_icon_pills", "", "custom_icon_packs_order")
        val NEVER_SHOW_ICON_PACK_WARNING = BooleanSetting("never_show_icon_pack_warning", false)
        val CUSTOM_BANGS_JSON = StringSetting("custom_bangs_json", "[]")
        val WEB_SHORTCUT_TRIGGER_SYMBOL = StringSetting("web_shortcut_trigger_symbol", "!")
        val SEARCH_QUICK_SHORTCUTS = BooleanSetting("search_quick_shortcuts", true)
        val SHOW_AVAILABLE_DIRECT_SHORTCUTS = BooleanSetting("search_show_available_direct_shortcuts", true)
        val DIAGNOSTICS_OVERLAY_ENABLED = BooleanSetting("diagnostics_overlay_enabled", false)
        val MATRIX_ANIMATION_ENABLED = BooleanSetting("matrix_animation_enabled", true)
        /** "Don't show again" on the card warning that a lower Max Quick Panel Apps removes chosen apps. */
        val QUICK_PANEL_TRIM_WARNING_DISMISSED = BooleanSetting("quick_panel_trim_warning_dismissed", false)
        /** "Don't show again" on Manage Hidden Apps' unsaved-changes card. */
        val HIDDEN_APPS_UNSAVED_WARNING_DISMISSED = BooleanSetting("hidden_apps_unsaved_warning_dismissed", false)
        /** "I'm Done for Now" on Finish Setting Up: Settings stops offering the checklist (SetupChecklist). */
        val SETUP_CHECKLIST_DISMISSED = BooleanSetting("setup_checklist_dismissed", false)
        val BACK_TO_SEARCH_OVERLAY = BooleanSetting("settings_back_to_search_overlay", true)
        val DISABLED_WEB_SHORTCUTS = StringSetSetting("disabled_web_shortcuts", emptySet())
        val VIBRATION = BooleanSetting("vibration_enabled", true)
        /** The voice search (mic) button in the search overlay's search bar; off removes it from the bar. */
        val OVERLAY_SHOW_MIC = BooleanSetting("overlay_show_mic", true)
        /**
         * Show Keyboard When Search Opens: the overlay opens with the search field focused and the keyboard up. Off, it
         * opens with the field unfocused and the keyboard down until the field is tapped. Every way in (the widget,
         * the assistant gesture, a launcher shortcut) follows it.
         */
        val SHOW_KEYBOARD_ON_OPEN = BooleanSetting("show_keyboard_on_open", true)
        val DEBUG_UNLOCKED = BooleanSetting("debug_unlocked", false)
        val DEBUG_VERBOSE_LOGGING = BooleanSetting("debug.verbose_logging", false)
        val DEBUG_SHOW_PERF_STATS = BooleanSetting("debug.show_perf_stats", false)
        val DEBUG_FORCE_SEARCH_ERROR = BooleanSetting("debug.force_search_error", false)
        val DEBUG_SIMULATE_LATENCY = BooleanSetting("debug.simulate_latency", false)
        val DEBUG_MOCK_LARGE_DATASET = BooleanSetting("debug.mock_large_dataset", false)
        val DEBUG_MOCK_TRENDING = BooleanSetting("debug.mock_zero_state", false)
        /** Developer override keeping holiday App Theme options selectable outside the seasonal window. */
        val DEBUG_INCLUDE_HOLIDAY_THEMES = BooleanSetting("debug.include_holiday_themes", false)
        /** The user's consent to let on-device assistants search contacts (AppFunctions); off by default. */
        val APP_FUNCTIONS_SHARE_CONTACTS = BooleanSetting("appfunctions_share_contacts", false)
        /** The user's consent to let on-device assistants search indexed files (AppFunctions); off by default. */
        val APP_FUNCTIONS_SHARE_FILES = BooleanSetting("appfunctions_share_files", false)
        /** Pinned results, as JSON (ResultShortcuts); read through ResultShortcutStore. Older nickname and trigger word fields are ignored. */
        val RESULT_SHORTCUTS = StringSetting("result_shortcuts_json", "[]")
        /** At a Glance: timely cards above the empty search, on by default; each item has its own switch below, off by default. */
        val GLANCE_ENABLED = BooleanSetting("glance.enabled", true)
        val GLANCE_ALARM = BooleanSetting("glance.alarm", false)
        /** Timers and stopwatches, read from the clock's notifications (needs notification access). */
        val GLANCE_TIMERS = BooleanSetting("glance.timers", false)
        /** At a Glance's Media Controls, read from media sessions (needs notification access). */
        val GLANCE_MEDIA = BooleanSetting("glance.media", false)
        /**
         * Upcoming calendar events in the next day (needs the calendar permission). Off by default like the other
         * items, and more so here: the calendar is no longer asked for at setup, only when this switch is turned on,
         * so a default of on would show an item that can't show until the user goes looking for why.
         */
        val GLANCE_CALENDAR = BooleanSetting("glance.calendar", false)
        /** Contacts' birthdays this week (needs contact search and the contacts permission). */
        val GLANCE_BIRTHDAYS = BooleanSetting("glance.birthdays", false)
        /** The clock in the At a Glance card's corner. */
        val GLANCE_CLOCK = BooleanSetting("glance.clock", false)
        /** The clock's face, as a GlanceClockStyle's stored value. */
        val GLANCE_CLOCK_STYLE = StringSetting("glance.clock_style", "cookie")
        /**
         * Today: the small button in the search's top start corner that opens the Today page, your day on one page.
         * Off until the user turns it on; the search itself doesn't change.
         */
        val TODAY_BUTTON = BooleanSetting("today.button", false)
        /** Today's Up Next card and Rest of Your Day timeline, read from the calendar (shown only while it is allowed). */
        val TODAY_UP_NEXT = BooleanSetting("today.up_next", true)
        /** Today's weather chip, Weather Ahead and tomorrow's forecast; fetched as the weather answer is (Web Suggestions on). */
        val TODAY_WEATHER = BooleanSetting("today.weather", true)
        /** Today's Catch Up: missed calls, messages and emails from the notifications (needs notification access). */
        val TODAY_CATCH_UP = BooleanSetting("today.catch_up", true)
        /** Today's Quick Controls: the switches the user chose for the card. */
        val TODAY_CONTROLS = BooleanSetting("today.controls", true)
        /** Today's Your Phone Today: the battery and screen time (screen time needs Usage Access). */
        val TODAY_PHONE = BooleanSetting("today.phone", true)
        /** Today's Pick Up Where You Left Off: the last searches. */
        val TODAY_LEFT_OFF = BooleanSetting("today.left_off", true)
        /** Today's Word of the Day and holiday countdown. */
        val TODAY_EXTRAS = BooleanSetting("today.extras", true)
        /** Up Next's leave-by time, from the phone's approximate location (opt-in; off by default). */
        val TODAY_LEAVE_BY = BooleanSetting("today.leave_by", false)
        /** No longer read: On This Day was taken off the page. Kept so saved settings and backups that hold it still load. */
        val TODAY_MEMORIES = BooleanSetting("today.memories", true)
        /**
         * AI Answers: questions ("…?", "ask …") offer an Ask row that, only when tapped, sends that one question to
         * [AI_PROVIDER] with the user's own key (kept in AiKeyVault, never here). Off by default; a backup can't
         * switch it on.
         */
        val AI_ANSWERS_ENABLED = BooleanSetting("ai.answers.enabled", false)
        /** The [com.pixel.intelligentsearch.core.ai.AiProvider] id AI Answers asks. */
        val AI_PROVIDER = StringSetting("ai.answers.provider", "anthropic")
        /**
         * The one model kept before choices were kept per provider. No longer written: AiChoices still reads it for
         * its own provider until one is chosen in [AI_MODELS], and older backups restore it.
         */
        val AI_MODEL = StringSetting("ai.answers.model", "")
        /** The model each provider asks, as "provider=model" (AiChoices), so switching providers keeps each one. */
        val AI_MODELS = StringSetSetting("ai.answers.models", emptySet())
        /** How long each model reasons, as "model=level" (AiChoices); a model without one uses its default. */
        val AI_REASONING = StringSetSetting("ai.answers.reasoning", emptySet())
        /** The models asked in fast mode, by id; only models that have one use it. */
        val AI_FAST_MODELS = StringSetSetting("ai.answers.fast", emptySet())
        /** The models starred as favorites, by id, listed first in the Model menu. */
        val AI_FAVORITE_MODELS = StringSetSetting("ai.answers.favorites", emptySet())
        /**
         * AI Answers use the phone's own AI (PhoneAi) before any provider, with no key, and it also reads requests the
         * app has no phrase for. Only counts while [AI_ANSWERS_ENABLED] is on, and on phones that have one.
         */
        val AI_ON_PHONE = BooleanSetting("ai.answers.on_phone", false)
        /** The provider may search the web for an answer that needs it; providers charge the user's key for each search. */
        val AI_WEB_LOOKUP = BooleanSetting("ai.answers.web_lookup", false)

        // Each search bar widget design's outline and corners, kept per design like the rest of its customization
        // (WidgetSettingsStore reads and writes them).
        /** The bar's outline in dp: the System design has none by default, the Material design's rim is 8dp. */
        val WIDGET_SYSTEM_OUTLINE_THICKNESS = IntSetting("widget_system_outline_thickness", 0, 0..MAX_OUTLINE_THICKNESS)
        val WIDGET_MATERIAL_OUTLINE_THICKNESS = IntSetting("widget_material_outline_thickness", 8, 0..MAX_OUTLINE_THICKNESS)
        /** The bar's outer corner radius in dp; drawn at most half the bar's height (fully round). */
        val WIDGET_SYSTEM_CORNER_RADIUS = IntSetting("widget_system_corner_radius", 28, 0..MAX_CORNER_RADIUS)
        val WIDGET_MATERIAL_CORNER_RADIUS = IntSetting("widget_material_corner_radius", 32, 0..MAX_CORNER_RADIUS)
        /** The widget's design profile now on the widget (WidgetProfiles), 1 to WidgetProfiles.PROFILE_COUNT. */
        val WIDGET_ACTIVE_PROFILE = IntSetting("widget_active_profile", 1, 1..WidgetProfiles.PROFILE_COUNT)
        /** Each widget profile's design, kept while another profile is on the widget (WidgetProfiles), as JSON. */
        val WIDGET_PROFILE_DESIGNS: List<StringSetting> =
            (1..WidgetProfiles.PROFILE_COUNT).map { StringSetting("widget_profile_$it", "") }
        /** The design each widget profile's Reset returns to (WidgetProfiles), as JSON. */
        val WIDGET_PROFILE_SAVED_DESIGNS: List<StringSetting> =
            (1..WidgetProfiles.PROFILE_COUNT).map { StringSetting("widget_profile_${it}_saved", "") }
        /**
         * Widget and shortcuts' extra ways to open search. Each is off by default and works only with its permission
         * (notifications; display over other apps), so a restore never switches one on.
         */
        val NOTIFICATION_SHORTCUT = BooleanSetting("launch.search_notification", false)
        val FLOATING_SEARCH_BUTTON = BooleanSetting("launch.floating_button", false)
        /** The edge the floating button rests on, "left" or "right" (ScreenEdge). */
        val FLOATING_BUTTON_EDGE = StringSetting("launch.floating_button_edge", "right")
        /** Its height on that edge, per-mille of the height it can travel (0 top, 1000 bottom). */
        val FLOATING_BUTTON_POSITION = IntSetting("launch.floating_button_position", 600, 0..1000)

        /**
         * Settings' Gallery tab: the looks saved in Yours, the look that is on and the one before it (its lasting undo),
         * as JSON (GalleryDisk). Backed up with the rest, so saved looks come back with a restore.
         */
        val GALLERY_LOOKS = StringSetting("gallery_looks", "")
        /** The format of [GALLERY_LOOKS] this build writes; a restore leaves out a value from a newer format. */
        const val GALLERY_LOOKS_VERSION = 1
        /**
         * Gesture Hints (the switch in Gallery's How Looks Work): Gallery's fan shows a curved arrow that says how to turn
         * it. It goes away for good after [GALLERY_HINT_TURNS] reaches three turns that changed the look; turning the switch
         * back on starts the count again.
         */
        val GALLERY_HINTS = BooleanSetting("gallery_hints", true)
        val GALLERY_HINT_TURNS = IntSetting("gallery_hint_turns", 0, 0..3)
        /** Keeps dismissed notifications searchable in memory for up to 24 hours while Notification Access is granted. */
        val RECALL_DISMISSED_NOTIFICATIONS = BooleanSetting("notifications.recall_dismissed", true)

        /** Every declared setting, for migration, backup validation and change filtering. */
        val ALL: List<SettingKey<*>> = listOf(
            THEME, SEARCH_APPS, SEARCH_CONTACTS, SEARCH_FILES, SEARCH_WEB, SEARCH_WEB_SUGGESTIONS,
            SEARCH_PREVIOUS_SEARCHES, SEARCH_CALCULATOR, LIVE_CURRENCY_RATES, SEARCH_SHORTCUTS, BACKGROUND_BLUR,
            SHOW_WALLPAPER, BACKGROUND_TRANSPARENCY, PILL_OPACITY, SEARCH_ENGINE, CUSTOM_SEARCH_ENGINE_URL,
            CUSTOM_SEARCH_ENGINE_NAME, FILES_IMAGE_TEXT, FILES_HIDDEN_FILES, FILES_THUMBNAILS, MORPH_ANIMATION_ENABLED,
            BOTTOM_SEARCH, BOTTOM_SEARCH_RESULT, TUTORIAL_COMPLETED, FORCE_TUTORIAL, TUTORIAL_STEP, G_ICON_ENABLED,
            WIDGET_SHOW_VOICE, WIDGET_SHOW_GEMINI, QUICK_SEARCH_YOUTUBE, QUICK_SEARCH_WIKIPEDIA,
            QUICK_SEARCH_PLAY_STORE, QUICK_SEARCH_MAPS, SEARCH_PILLS, WIDGET_THEME_STYLE, HIDDEN_APPS,
            APP_QUICK_LAUNCH, CONTACT_DIRECT_CALL, APP_FUZZY_SEARCH,
            QUICK_SEARCH_HORIZONTAL, WEB_RESULTS_COUNT, CONTACT_RESULTS_COUNT, FILE_RESULTS_COUNT,
            SHORTCUT_RESULTS_COUNT, SEARCH_WEIGHT_APPS, SEARCH_WEIGHT_CONTACTS, SEARCH_WEIGHT_FILES,
            SEARCH_WEIGHT_WEB, CONTEXT_AWARE_QUICK_APPS, SUGGESTED_APPS, SMART_CLIPBOARD_SUGGESTIONS, ASSISTANT_STARTS_WITH_VOICE,
            RATING_ASK_DONE, HOLIDAY_THEME_PROMPT_DISMISSED_YEAR, ACTIVE_ICON_PACK,
            SEARCH_OVERLAY_ENABLED, CUSTOM_ICON_PILLS, NEVER_SHOW_ICON_PACK_WARNING, CUSTOM_BANGS_JSON,
            WEB_SHORTCUT_TRIGGER_SYMBOL, SEARCH_QUICK_SHORTCUTS, SHOW_AVAILABLE_DIRECT_SHORTCUTS,
            DIAGNOSTICS_OVERLAY_ENABLED, MATRIX_ANIMATION_ENABLED,
            QUICK_PANEL_TRIM_WARNING_DISMISSED, HIDDEN_APPS_UNSAVED_WARNING_DISMISSED, SETUP_CHECKLIST_DISMISSED,
            BACK_TO_SEARCH_OVERLAY, DISABLED_WEB_SHORTCUTS, VIBRATION, OVERLAY_SHOW_MIC, DEBUG_UNLOCKED, DEBUG_VERBOSE_LOGGING,
            SHOW_KEYBOARD_ON_OPEN,
            DEBUG_SHOW_PERF_STATS, DEBUG_FORCE_SEARCH_ERROR, DEBUG_SIMULATE_LATENCY, DEBUG_MOCK_LARGE_DATASET,
            DEBUG_MOCK_TRENDING, DEBUG_INCLUDE_HOLIDAY_THEMES, APP_FUNCTIONS_SHARE_CONTACTS, APP_FUNCTIONS_SHARE_FILES,
            GLANCE_ENABLED, GLANCE_ALARM,
            GLANCE_TIMERS, GLANCE_MEDIA, GLANCE_CALENDAR, GLANCE_BIRTHDAYS, GLANCE_CLOCK, GLANCE_CLOCK_STYLE,
            TODAY_BUTTON, TODAY_UP_NEXT, TODAY_WEATHER, TODAY_CATCH_UP, TODAY_CONTROLS, TODAY_PHONE, TODAY_LEFT_OFF,
            TODAY_EXTRAS, TODAY_LEAVE_BY, TODAY_MEMORIES,
            RESULT_SHORTCUTS, WEATHER_HOME_LOCATION, TEMPERATURE_UNIT, FILES_EXCLUDED_FOLDERS,
            WIDGET_SYSTEM_OUTLINE_THICKNESS, WIDGET_MATERIAL_OUTLINE_THICKNESS,
            WIDGET_SYSTEM_CORNER_RADIUS, WIDGET_MATERIAL_CORNER_RADIUS, WIDGET_ACTIVE_PROFILE,
            AI_ANSWERS_ENABLED, AI_PROVIDER, AI_MODEL, AI_MODELS, AI_REASONING, AI_FAST_MODELS, AI_FAVORITE_MODELS,
            AI_ON_PHONE, AI_WEB_LOOKUP,
            NOTIFICATION_SHORTCUT, FLOATING_SEARCH_BUTTON, FLOATING_BUTTON_EDGE, FLOATING_BUTTON_POSITION, GALLERY_LOOKS,
            GALLERY_HINTS, GALLERY_HINT_TURNS, RECALL_DISMISSED_NOTIFICATIONS
        ) + FILES_OPEN_WITH.values + WIDGET_PROFILE_DESIGNS + WIDGET_PROFILE_SAVED_DESIGNS

        private val BY_STORED_NAME: Map<String, SettingKey<*>> =
            ALL.flatMap { key -> key.allNames.map { it to key } }.toMap()

        /** The declared setting stored under [storedName] (canonical or legacy spelling), if any. */
        fun keyFor(storedName: String): SettingKey<*>? = BY_STORED_NAME[storedName]

        /** Stored names (canonical + legacy) of the keys read by [snapshotOf]. */
        private val SNAPSHOT_STORED_NAMES: Set<String> = listOf<SettingKey<*>>(
            THEME, SEARCH_APPS, SEARCH_CONTACTS, SEARCH_FILES, SEARCH_WEB, SEARCH_CALCULATOR,
            BACKGROUND_BLUR, SHOW_WALLPAPER, BACKGROUND_TRANSPARENCY, PILL_OPACITY, SEARCH_ENGINE,
            CUSTOM_SEARCH_ENGINE_URL, FILES_HIDDEN_FILES, FILES_THUMBNAILS, BOTTOM_SEARCH,
            BOTTOM_SEARCH_RESULT, SEARCH_PILLS, WIDGET_THEME_STYLE, HIDDEN_APPS, APP_QUICK_LAUNCH,
            CONTACT_DIRECT_CALL, APP_FUZZY_SEARCH, QUICK_SEARCH_HORIZONTAL, WEB_RESULTS_COUNT,
            CONTACT_RESULTS_COUNT, FILE_RESULTS_COUNT, SHORTCUT_RESULTS_COUNT,
            CONTEXT_AWARE_QUICK_APPS, SUGGESTED_APPS, SMART_CLIPBOARD_SUGGESTIONS, ACTIVE_ICON_PACK,
            CUSTOM_ICON_PILLS, SEARCH_PREVIOUS_SEARCHES, CUSTOM_BANGS_JSON,
            WEB_SHORTCUT_TRIGGER_SYMBOL, MATRIX_ANIMATION_ENABLED, DISABLED_WEB_SHORTCUTS,
            RECALL_DISMISSED_NOTIFICATIONS
        ).flatMapTo(HashSet(64)) { it.allNames }

        /**
         * The settings file as it can be read right now, for code without a [SettingsManager] (widgets, receivers,
         * services): normal storage once the user has unlocked since boot, device-protected storage before that.
         */
        fun storedPrefs(context: Context): SharedPreferences =
            context.storageContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        /** Settings keys retired with their features; removed by the migration. */
        private val RETIRED_NAMES = listOf("search_sections_config_json", "datastore_migration_v1_completed")

        /**
         * Settings an older build stored that no longer mean anything: Search from Selected Text (its entry is always
         * on now), At a Glance's one-time codes (Android 15 hides them from listeners), On-Device Translation
         * (translations go to Google Translate), Saved Links (removed; Web Shortcuts open sites), the widget's
         * Saved Themes (moved into the widget profiles first, WidgetProfiles.migrateSavedThemes), the widgets'
         * favourite apps and media rows (removed; the Quick App Panel opens favourite apps), At a Glance's battery and
         * Enter Key Action (removed), and the switches folded into others: Dictionary and Weather Answers and Use
         * Approximate Location (Web Suggestions and the weather card decide now), Contact Actions and File Types, and
         * the Calendar, Notifications and Android Settings sources (Android's permissions decide), App Animations, and
         * the switchless icon shape, icon masking and inline Lens, Voice and Assistant rows. A value an older build
         * stored is dropped at every start, and backups never restore one.
         */
        val REMOVED_NAMES: Set<String> = setOf(
            "search_from_selected_text", "glance.codes", "on_device_translation", "saved_links_json",
            WidgetProfiles.SAVED_THEMES_KEY,
            // Widget and shortcuts' Edge Swipe, removed.
            "launch.edge_swipe", "launch.edge_swipe_edge", "launch.edge_swipe_position", "launch.edge_swipe_height",
            // The widgets' favourite apps and media rows, removed.
            "widget_system_favourite_apps", "widget_material_favourite_apps",
            "widget_system_show_media", "widget_material_show_media",
            // At a Glance's battery, removed.
            "glance.battery",
            // Dictionary and weather answers follow Web Suggestions now; the weather card sets the location.
            "dictionary_answers", "weather_answers", REMOVED_WEATHER_USE_DEVICE_LOCATION,
            // Contact actions always show with contact search; file search covers every file type.
            "contact_actions", "search.files.excluded_types",
            // Enter Key Action, removed: Enter opens the top result.
            "enter_key_action",
            // The Calendar, Notifications and Android Settings switches: each source follows Android's own permission
            // now (the calendar, notification access) or is always on (Android Settings pages).
            "search.calendar", "search_calendar", "search.notifications", "search.android.settings",
            // App Animations, removed: apps opened from search always grow out of their icon.
            "app_animations", "app.animation",
            // An icon shape and icon masking no screen ever offered or read, and the switch for the Lens, Voice and
            // Assistant rows under results, which had no place in settings: the rows always show.
            "adaptive_icon_shape", "dynamic_icon_masking", "shortcut.inline", "shortcut_inline",
            // The countdown widget, removed, and the dates each placed one counted to.
            "countdown_widget_events",
            // Speak Answers After Voice Search, removed: answers stay on screen, unspoken.
            "speak_answers"
        )

        /**
         * The removed Use Approximate Location switch. Someone who had it on keeps getting the forecast for where
         * the phone is: the migration clears the home location, which would now win, before dropping the switch.
         */
        internal const val REMOVED_WEATHER_USE_DEVICE_LOCATION = "weather_use_device_location"

        /** The folder in the app's files where an older build kept Saved Links' site icons; deleted at start. */
        internal const val REMOVED_SAVED_LINK_ICONS_DIR = "saved_link_icons"

        /**
         * Set once [PILL_OPACITY] holds the pill's real opacity. Older versions drew their default, 50, fully
         * opaque, so a store (or backup) without this flag reads 50 as 100. Backups carry it, so a restore can
         * tell which kind of value a file holds; restores never write it.
         */
        const val PILL_OPACITY_LINEAR_KEY = "pill_opacity_linear_v1"

        /** A [PILL_OPACITY] value saved before [PILL_OPACITY_LINEAR_KEY], as the pill's real opacity. */
        fun pillOpacityFromOldScale(stored: Int): Int = if (stored == 50) 100 else stored

        /**
         * Set once [SHORTCUT_RESULTS_COUNT] caps the chosen Quick Launch apps too. Older versions capped only recent
         * apps and showed every chosen one, so a store (or backup) without this flag has the max raised to fit its
         * chosen apps. Backups carry it, so a restore can tell which kind of file it has; restores never write it.
         */
        const val QUICK_PANEL_CAPS_CHOSEN_APPS_KEY = "quick_panel_caps_chosen_apps_v1"

        /**
         * Raises [SHORTCUT_RESULTS_COUNT] in [editor] to the number of chosen Quick Launch apps in [sp] when the panel
         * shows them (Context Aware Quick Apps off) and the max is lower, so the panel shows what it did before the
         * max applied to them.
         */
        fun fitQuickPanelToChosenApps(sp: SharedPreferences, editor: SharedPreferences.Editor) {
            if (sp[CONTEXT_AWARE_QUICK_APPS]) return
            val chosen = sp[SEARCH_PILLS].split(",").map { it.trim() }.filter { it.isNotBlank() }.distinct().size
            if (chosen > sp[SHORTCUT_RESULTS_COUNT]) editor.put(SHORTCUT_RESULTS_COUNT, chosen)
        }
    }

    private class PrefsWatcher(
        val prefs: SharedPreferences,
        private val counter: java.util.concurrent.atomic.AtomicLong,
        private val onSnapshotChanged: (SharedPreferences) -> Unit,
        private val onKeyChanged: (SharedPreferences, String?) -> Unit
    ) : SharedPreferences.OnSharedPreferenceChangeListener {
        override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences?, key: String?) {
            val sp = sharedPreferences ?: prefs
            counter.incrementAndGet()
            // A null key means the file was cleared. Ignore unrelated keys (e.g., Gallery/AI/Today/Widget
            // profiles) so their writes never rebuild all 44 fields or recompose settings consumers.
            if (key == null || key in SNAPSHOT_STORED_NAMES) {
                onSnapshotChanged(sp)
            }
            onKeyChanged(sp, key)
        }
    }

    private val revisionCounter = java.util.concurrent.atomic.AtomicLong(0L)
    private val keyListenerLock = Any()
    private val keyListeners = HashMap<String, MutableList<(SharedPreferences) -> Unit>>()
    private val allKeyListeners = LinkedHashSet<(SharedPreferences) -> Unit>()
    // Held in a wrapper whose `prefs` is read on every access, so R8 doesn't strip the field and drop the weak listener.
    @Volatile
    private var prefsWatcher: PrefsWatcher? = null
    @Volatile
    private var sharedSettingsState: MutableStateFlow<IntelligentSearchSettings>? = null

    private fun dispatchKeyChange(sp: SharedPreferences, key: String?) {
        var single: ((SharedPreferences) -> Unit)? = null
        var snapshot: Array<(SharedPreferences) -> Unit>? = null
        synchronized(keyListenerLock) {
            val targets: Collection<(SharedPreferences) -> Unit>? =
                if (key == null) allKeyListeners else keyListeners[key]
            if (targets != null && targets.isNotEmpty()) {
                if (targets.size == 1) {
                    single = targets.first()
                } else {
                    snapshot = targets.toTypedArray()
                }
            }
        }
        single?.invoke(sp)
        snapshot?.forEach { it(sp) }
        // Even if LiveAnswerEngine hasn't been lazily instantiated in this process yet, toggling Web or
        // Web Suggestions off must purge any cached answer files from cacheDir/answers right away.
        val affectsWebAnswers = key == null ||
            key in SEARCH_WEB.allNames ||
            key in SEARCH_WEB_SUGGESTIONS.allNames
        if (affectsWebAnswers && !NetworkPolicy.webAnswersKept(sp)) {
            LiveAnswerEngine.purgeDiskCachesAsync(context)
        }
    }

    /**
     * Registers an O(1) key-indexed listener routed through the single shared [PrefsWatcher] so screens
     * with many controls do not fan out every unrelated preference write across N platform listeners.
     */
    internal fun registerKeyListener(
        key: SettingKey<*>,
        listener: (SharedPreferences) -> Unit
    ): () -> Unit {
        ensurePrefsWatcher()
        synchronized(keyListenerLock) {
            allKeyListeners.add(listener)
            for (name in key.allNames) {
                keyListeners.getOrPut(name) { ArrayList(2) }.add(listener)
            }
        }
        return {
            synchronized(keyListenerLock) {
                allKeyListeners.remove(listener)
                for (name in key.allNames) {
                    val list = keyListeners[name]
                    if (list != null) {
                        list.remove(listener)
                        if (list.isEmpty()) keyListeners.remove(name)
                    }
                }
            }
        }
    }

    private fun ensurePrefsWatcher(): SharedPreferences {
        val current = prefs
        if (prefsWatcher?.prefs !== current) {
            var switched = false
            synchronized(this) {
                val old = prefsWatcher
                if (old?.prefs !== current) {
                    old?.prefs?.unregisterOnSharedPreferenceChangeListener(old)
                    val next = PrefsWatcher(
                        prefs = current,
                        counter = revisionCounter,
                        onSnapshotChanged = { sp -> sharedSettingsState?.value = snapshotOf(sp) },
                        onKeyChanged = ::dispatchKeyChange
                    )
                    current.registerOnSharedPreferenceChangeListener(next)
                    prefsWatcher = next
                    revisionCounter.incrementAndGet()
                    sharedSettingsState?.value = snapshotOf(current)
                    switched = old != null
                }
            }
            if (switched) dispatchKeyChange(current, null)
        }
        return current
    }

    private fun ensureSettingsState(): StateFlow<IntelligentSearchSettings> {
        val current = ensurePrefsWatcher()
        sharedSettingsState?.let { return it }
        return synchronized(this) {
            sharedSettingsState
                ?: MutableStateFlow(snapshotOf(prefsWatcher?.prefs ?: current)).also { sharedSettingsState = it }
        }
    }

    /** Monotonic counter bumped on every write to [prefs]; O(1) change check without copying all preferences. */
    val revision: Long
        get() {
            ensurePrefsWatcher()
            return revisionCounter.get()
        }

    /**
     * The backing file. Before the user's first unlock only device-protected storage is readable, so reads
     * there see defaults (and widgets render defaults) until unlock.
     */
    val prefs: SharedPreferences
        get() = storedPrefs(context)

    operator fun <T : Any> get(key: SettingKey<T>): T = prefs[key]

    fun <T : Any> set(key: SettingKey<T>, value: T) {
        prefs.edit { put(key, value) }
    }

    /** Suspend form of [set] for call sites already in coroutines; the write itself is asynchronous. */
    suspend fun <T : Any> updateSetting(key: SettingKey<T>, value: T) = set(key, value)

    /** The current value of [key], then every change to it. */
    fun <T : Any> observe(key: SettingKey<T>): Flow<T> = callbackFlow {
        val unregister = registerKeyListener(key) { sp -> trySend(sp[key]) }
        trySend(prefs[key])
        awaitClose(unregister)
    }.conflate().distinctUntilChanged()

    /**
     * The current settings snapshot, then a new one whenever a key read by [snapshotOf] changes.
     * Shared across all collectors through one [StateFlow] and one [PrefsWatcher] listener on the active
     * [prefs] file (automatically re-attaching if Direct Boot unlocks into credential-encrypted storage).
     */
    val settingsFlow: Flow<IntelligentSearchSettings> = flow {
        emitAll(ensureSettingsState())
    }

    /** The settings right now, read synchronously (SharedPreferences keeps them in memory). */
    fun getInitialSettings(): IntelligentSearchSettings {
        val current = ensurePrefsWatcher()
        val snap = snapshotOf(current)
        sharedSettingsState?.value = snap
        return snap
    }

    private fun snapshotOf(sp: SharedPreferences) = IntelligentSearchSettings(
        theme = sp[THEME],
        searchApps = sp[SEARCH_APPS],
        searchContacts = sp[SEARCH_CONTACTS],
        searchFiles = sp[SEARCH_FILES],
        searchWeb = sp[SEARCH_WEB],
        searchCalculator = sp[SEARCH_CALCULATOR],
        backgroundBlur = sp[BACKGROUND_BLUR],
        showWallpaper = sp[SHOW_WALLPAPER],
        backgroundTransparency = sp[BACKGROUND_TRANSPARENCY],
        pillOpacity = sp[PILL_OPACITY],
        searchEngine = sp[SEARCH_ENGINE],
        customSearchEngineUrl = sp[CUSTOM_SEARCH_ENGINE_URL],
        filesHiddenFiles = sp[FILES_HIDDEN_FILES],
        filesThumbnails = sp[FILES_THUMBNAILS],
        bottomSearch = sp[BOTTOM_SEARCH],
        bottomSearchResult = sp[BOTTOM_SEARCH_RESULT],
        searchPills = sp[SEARCH_PILLS],
        widgetThemeStyle = sp[WIDGET_THEME_STYLE],
        hiddenApps = sp[HIDDEN_APPS],
        appQuickLaunch = sp[APP_QUICK_LAUNCH],
        contactDirectCall = sp[CONTACT_DIRECT_CALL],
        appFuzzySearch = sp[APP_FUZZY_SEARCH],
        quickSearchHorizontal = sp[QUICK_SEARCH_HORIZONTAL],
        webResultsCount = sp[WEB_RESULTS_COUNT],
        contactResultsCount = sp[CONTACT_RESULTS_COUNT],
        fileResultsCount = sp[FILE_RESULTS_COUNT],
        shortcutResultsCount = sp[SHORTCUT_RESULTS_COUNT],
        contextAwareQuickApps = sp[CONTEXT_AWARE_QUICK_APPS],
        suggestedApps = sp[SUGGESTED_APPS],
        smartClipboardSuggestions = sp[SMART_CLIPBOARD_SUGGESTIONS],
        activeIconPack = sp[ACTIVE_ICON_PACK],
        customIconPills = sp[CUSTOM_ICON_PILLS],
        searchPreviousSearches = sp[SEARCH_PREVIOUS_SEARCHES],
        customBangsJson = sp[CUSTOM_BANGS_JSON],
        webShortcutTriggerSymbol = sp[WEB_SHORTCUT_TRIGGER_SYMBOL],
        matrixAnimationEnabled = sp[MATRIX_ANIMATION_ENABLED],
        disabledWebShortcuts = sp[DISABLED_WEB_SHORTCUTS],
        recallDismissedNotifications = sp[RECALL_DISMISSED_NOTIFICATIONS]
    )

    private class DirectBootMirror(
        val source: SharedPreferences,
        private val target: SharedPreferences,
        private val isMirrored: (String) -> Boolean,
        private val copyAll: (SharedPreferences, SharedPreferences) -> Unit,
        private val copyBatch: (SharedPreferences, SharedPreferences, Set<String>) -> Unit
    ) : SharedPreferences.OnSharedPreferenceChangeListener {
        private val lock = Any()
        private val pendingKeys = LinkedHashSet<String>()
        private var pendingAll = false
        private var flushScheduled = false
        private val mainHandler by lazy(LazyThreadSafetyMode.NONE) { Handler(Looper.getMainLooper()) }
        private val mirrorExecutor = Dispatchers.IO.asExecutor()

        override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences?, key: String?) {
            val sp = sharedPreferences ?: source
            if (isRobolectricTest) {
                if (key == null) {
                    copyAll(sp, target)
                } else if (isMirrored(key)) {
                    copyBatch(sp, target, setOf(key))
                }
                return
            }
            val shouldSchedule: Boolean
            synchronized(lock) {
                if (key == null) {
                    pendingAll = true
                    pendingKeys.clear()
                } else if (!pendingAll && isMirrored(key)) {
                    pendingKeys.add(key)
                } else {
                    return
                }
                shouldSchedule = !flushScheduled
                if (shouldSchedule) flushScheduled = true
            }
            if (shouldSchedule) {
                // SharedPreferencesImpl notifies every key of one edit{} batch within a single main-looper turn;
                // posting once collapses 26-60 key callbacks into a single off-main batch mirror write.
                val dispatchFlush = Runnable {
                    mirrorExecutor.execute { flush(sp) }
                }
                if (Looper.myLooper() == Looper.getMainLooper()) {
                    mainHandler.post(dispatchFlush)
                } else {
                    dispatchFlush.run()
                }
            }
        }

        private fun flush(sp: SharedPreferences) {
            while (true) {
                val doAll: Boolean
                val keys: Set<String>
                synchronized(lock) {
                    if (!pendingAll && pendingKeys.isEmpty()) {
                        flushScheduled = false
                        return
                    }
                    doAll = pendingAll
                    keys = if (doAll) emptySet() else LinkedHashSet(pendingKeys)
                    pendingAll = false
                    pendingKeys.clear()
                }
                if (doAll) {
                    copyAll(sp, target)
                } else if (keys.isNotEmpty()) {
                    copyBatch(sp, target, keys)
                }
            }
        }
    }

    /**
     * Widgets can render before the user's first unlock, when only device-protected storage is readable.
     * Keeps a copy of the settings they draw with there: widget appearance keys plus a few app-wide ones.
     * Private data (hidden apps, chosen files) is never copied. Call once the user is unlocked.
     */
    fun startDirectBootMirror() {
        ensurePrefsWatcher()
        val credentialPrefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (directBootMirror?.source === credentialPrefs) return
        synchronized(this) {
            val old = directBootMirror
            if (old?.source === credentialPrefs) return
            old?.source?.unregisterOnSharedPreferenceChangeListener(old)
            val deviceProtectedPrefs = context.createDeviceProtectedStorageContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val mirror = DirectBootMirror(
                source = credentialPrefs,
                target = deviceProtectedPrefs,
                isMirrored = ::isMirroredForWidgets,
                copyAll = ::copyAllMirrored,
                copyBatch = ::copyEntries
            )
            // Register first, then diff-sync once so any mirrored key edited before deferred warmup
            // attaches (e.g. within 350ms of launch or via AppWidget configure) is never left stale in DE.
            // copyAllMirrored skips writing entirely when DE already matches CE.
            credentialPrefs.registerOnSharedPreferenceChangeListener(mirror)
            directBootMirror = mirror
            copyAllMirrored(credentialPrefs, deviceProtectedPrefs)
        }
    }

    // Held in a wrapper whose `source` is read on re-entry, so R8 doesn't strip the field and drop the weak listener.
    @Volatile
    private var directBootMirror: DirectBootMirror? = null

    private val widgetAppWideNames =
        listOf(THEME, WIDGET_SHOW_VOICE, WIDGET_THEME_STYLE, SEARCH_OVERLAY_ENABLED, SEARCH_ENGINE)
            .map { it.name }.toSet()

    private fun isMirroredForWidgets(name: String): Boolean = name.startsWith("widget") || name in widgetAppWideNames

    private fun copyAllMirrored(from: SharedPreferences, to: SharedPreferences) {
        val desired = HashMap<String, Any?>()
        from.all.forEach { (name, value) -> if (isMirroredForWidgets(name)) desired[name] = value }
        val existing = to.all
        val alreadySynced = existing[MIRRORED_STORAGE_VERSION_KEY] == CURRENT_STORAGE_VERSION &&
            existing.size == desired.size + 1 &&
            desired.all { (k, v) -> existing.containsKey(k) && existing[k] == v }
        if (alreadySynced) return
        to.edit {
            clear()
            desired.forEach { (name, value) -> putEntry(this, name, value) }
            putInt(MIRRORED_STORAGE_VERSION_KEY, CURRENT_STORAGE_VERSION)
        }
    }

    private val declaredKeysByName: Map<String, SettingKey<*>> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        ALL.associateBy { it.name }
    }

    @Suppress("UNCHECKED_CAST")
    private fun copyEntries(from: SharedPreferences, to: SharedPreferences, names: Set<String>) {
        var allSnapshot: Map<String, *>? = null
        to.edit {
            for (name in names) {
                if (!from.contains(name)) {
                    remove(name)
                    continue
                }
                val typedKey = declaredKeysByName[name]
                if (typedKey != null) {
                    val value = typedKey.readRaw(from, name)
                    if (value != null) {
                        (typedKey as SettingKey<Any>).writeRaw(this, value)
                    } else {
                        remove(name)
                    }
                } else {
                    val map = allSnapshot ?: from.all.also { allSnapshot = it }
                    putEntry(this, name, map[name])
                }
            }
        }
    }

    private fun putEntry(editor: SharedPreferences.Editor, name: String, value: Any?) {
        when (value) {
            is Boolean -> editor.putBoolean(name, value)
            is Int -> editor.putInt(name, value)
            is Long -> editor.putLong(name, value)
            is Float -> editor.putFloat(name, value)
            is String -> editor.putString(name, value)
            is Set<*> -> editor.putStringSet(name, value.filterIsInstance<String>().toSet())
            else -> editor.remove(name)
        }
    }

    /**
     * One-time move to the single store (run after the user is unlocked): imports values only the old
     * DataStore copy still held, folds every legacy spelling into its canonical name, normalizes the theme,
     * drops retired keys, and deletes the DataStore file. Then moves the pill opacity to its linear meaning (see
     * [migratePillOpacity]), fits the quick panel's max to the chosen apps (see [migrateQuickPanelMax]), moves the
     * widget's Saved Themes into its profiles ([WidgetProfiles.migrateSavedThemes]) and drops removed settings
     * ([REMOVED_NAMES], after [REMOVED_WEATHER_USE_DEVICE_LOCATION] is honoured) and the removed Saved Links' icon
     * files. Safe to call repeatedly.
     */
    suspend fun migrateToSingleStore() = withContext(Dispatchers.IO) {
        val sp = ensurePrefsWatcher()
        val version = sp.getInt(STORAGE_VERSION_KEY, 0)
        if (version >= CURRENT_STORAGE_VERSION) return@withContext
        if (version < SINGLE_STORE_VERSION && !foldIntoSingleStore(sp)) return@withContext
        migratePillOpacity(sp)
        migrateQuickPanelMax(sp)
        WidgetProfiles.migrateSavedThemes(sp)
        if (sp.getBoolean(REMOVED_WEATHER_USE_DEVICE_LOCATION, false)) sp.edit { remove(WEATHER_HOME_LOCATION.name) }
        if (REMOVED_NAMES.any(sp::contains)) sp.edit { REMOVED_NAMES.forEach(::remove) }
        java.io.File(context.filesDir, REMOVED_SAVED_LINK_ICONS_DIR).takeIf { it.exists() }?.let { runCatching { it.deleteRecursively() } }
        sp.edit { putInt(STORAGE_VERSION_KEY, CURRENT_STORAGE_VERSION) }
        sharedSettingsState?.value = snapshotOf(sp)
    }

    /** The single-store move itself; false if it couldn't be saved, so it runs again at the next start. */
    private fun foldIntoSingleStore(sp: SharedPreferences): Boolean {
        val editor = sp.edit()
        importLegacyDataStore(sp, editor)
        for (key in ALL) {
            if (key.legacyNames.isEmpty() || key.allNames.none(sp::contains)) continue
            @Suppress("UNCHECKED_CAST")
            val typed = key as SettingKey<Any>
            editor.put(typed, sp[typed])
        }
        if (sp.contains(THEME.name) || THEME.legacyNames.any(sp::contains)) {
            editor.put(THEME, ThemeMode.from(sp[THEME]).storedValue)
        }
        RETIRED_NAMES.forEach(editor::remove)
        editor.putInt(STORAGE_VERSION_KEY, SINGLE_STORE_VERSION)
        // The old store may hold the only copy of what was imported: keep it until the import is on disk, and the
        // migration runs again at the next start.
        if (!editor.commit()) return false
        runCatching { legacySettingsFile(context).delete() }
        return true
    }

    /**
     * Once per install: older versions drew a pill opacity of 50 (their default) fully opaque, so a stored 50 becomes
     * 100 and the pill looks the same after the update. Any other value already meant its own opacity.
     */
    private fun migratePillOpacity(sp: SharedPreferences) {
        if (sp.getBoolean(PILL_OPACITY_LINEAR_KEY, false)) return
        sp.edit {
            if (PILL_OPACITY.allNames.any(sp::contains)) put(PILL_OPACITY, pillOpacityFromOldScale(sp[PILL_OPACITY]))
            putBoolean(PILL_OPACITY_LINEAR_KEY, true)
        }
    }

    /**
     * Once per install: Max Quick Panel Apps used to cap only recent apps, so an install that chose more Quick Launch
     * apps than its max has the max raised to fit them, and the panel looks the same after the update.
     */
    private fun migrateQuickPanelMax(sp: SharedPreferences) {
        if (sp.getBoolean(QUICK_PANEL_CAPS_CHOSEN_APPS_KEY, false)) return
        sp.edit {
            fitQuickPanelToChosenApps(sp, this)
            putBoolean(QUICK_PANEL_CAPS_CHOSEN_APPS_KEY, true)
        }
    }

    /**
     * Copies DataStore values for settings that SharedPreferences doesn't hold under any spelling. Every
     * write since DataStore was added went to SharedPreferences first, so it wins whenever both have a value.
     */
    private fun importLegacyDataStore(sp: SharedPreferences, editor: SharedPreferences.Editor) {
        val file = legacySettingsFile(context)
        if (!file.exists()) return
        val stored: Map<String, Any> = try {
            readLegacySettings(file.readBytes())
        } catch (e: Exception) {
            Log.w(TAG, "Old settings store unreadable; keeping current settings", e)
            return
        }
        for ((name, value) in stored) {
            val key = keyFor(name) ?: continue
            if (key.allNames.any(sp::contains)) continue
            when (key) {
                is BooleanSetting -> (value as? Boolean)?.let { editor.put(key, it) }
                is IntSetting -> (value as? Int)?.let { editor.put(key, it) }
                is StringSetting -> (value as? String)?.let { editor.put(key, it) }
                is StringSetSetting -> (value as? Set<*>)?.filterIsInstance<String>()?.let { editor.put(key, it.toSet()) }
            }
        }
    }
}
