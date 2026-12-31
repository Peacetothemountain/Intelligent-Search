package com.pixel.intelligentsearch.feature.settings

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.vector.ImageVector
import com.pixel.intelligentsearch.core.navigation.Route
import com.pixel.intelligentsearch.core.ui.symbols.Symbols

/**
 * A single searchable setting entry surfaced by [MainSettingsScreen]'s Search-in-Settings bar.
 * [highlightKey] matches the title passed to `Modifier.settingHighlightPulse` on the destination page.
 */
@Immutable
internal data class SettingsSearchEntry(
    val id: String,
    val title: String,
    val subtitle: String,
    val section: String,
    val route: Route,
    val icon: ImageVector,
    val synonyms: List<String> = emptyList(),
    val highlightKey: String = title,
    val requiresDebug: Boolean = false
)

/**
 * In-app index of setting titles, subtitles and user-facing synonyms across all settings routes.
 */
internal object SettingsSearchIndex {

    val allEntries: List<SettingsSearchEntry> = listOf(
        // Appearance
        SettingsSearchEntry(
            id = "appearance_root",
            title = "Appearance",
            subtitle = "Theme, temperature units, icons, haptics, and wallpaper",
            section = "Appearance",
            route = Route.Appearance,
            icon = Symbols.Outlined.Palette,
            synonyms = listOf("theme", "dark mode", "light mode", "colors", "material you", "wallpaper")
        ),
        SettingsSearchEntry(
            id = "app_theme",
            title = "App Theme",
            subtitle = "Choose System, Light, Dark, Material You, or seasonal themes",
            section = "Appearance",
            route = Route.Appearance,
            icon = Symbols.Outlined.Palette,
            synonyms = listOf("dark", "light", "system", "dynamic color", "monet", "christmas", "seasonal")
        ),
        SettingsSearchEntry(
            id = "custom_icons",
            title = "Custom Icons",
            subtitle = "Apply an icon pack or themed icons to app results",
            section = "Appearance",
            route = Route.CustomIcons,
            icon = Symbols.Outlined.Apps,
            synonyms = listOf("icon pack", "themed icons", "launcher icons", "app icons")
        ),
        SettingsSearchEntry(
            id = "temperature_unit",
            title = "Temperature",
            subtitle = "Display weather temperatures in Fahrenheit or Celsius",
            section = "Appearance",
            route = Route.Appearance,
            icon = Symbols.Outlined.Thermostat,
            synonyms = listOf("celsius", "fahrenheit", "weather", "degrees", "units")
        ),
        SettingsSearchEntry(
            id = "system_vibration",
            title = "System Vibration",
            subtitle = "Subtle haptic feedback for taps, sliders, and gestures",
            section = "Appearance",
            route = Route.Appearance,
            icon = Symbols.Outlined.Vibration,
            synonyms = listOf("haptics", "vibrate", "tactile", "feedback", "buzz")
        ),
        SettingsSearchEntry(
            id = "show_mic",
            title = "Show Microphone in Search Bar",
            subtitle = "Start voice search directly from the search bar",
            section = "Appearance",
            route = Route.Appearance,
            icon = Symbols.Outlined.Mic,
            synonyms = listOf("voice", "mic", "microphone", "dictation")
        ),
        SettingsSearchEntry(
            id = "drifting_stars",
            title = "Drifting Stars",
            subtitle = "Subtle animated starfield behind search results",
            section = "Appearance",
            route = Route.Appearance,
            icon = Symbols.Outlined.AutoAwesome,
            synonyms = listOf("stars", "sparkles", "ambient", "animation", "effects"),
            highlightKey = "Drifting Stars on Search Overlay Page"
        ),
        SettingsSearchEntry(
            id = "material_morph",
            title = "Material Morph",
            subtitle = "Animated geometric shapes on settings screens",
            section = "Appearance",
            route = Route.Appearance,
            icon = Symbols.Outlined.Animation,
            synonyms = listOf("morph", "motion", "animation", "halftone", "shader", "shapes"),
            highlightKey = "Enable Material Morph Animation"
        ),
        SettingsSearchEntry(
            id = "show_wallpaper",
            title = "Show Wallpaper",
            subtitle = "Display your wallpaper behind the search screen",
            section = "Appearance",
            route = Route.Appearance,
            icon = Symbols.Outlined.Wallpaper,
            synonyms = listOf("background", "blur", "transparency", "dim", "wallpaper")
        ),
        SettingsSearchEntry(
            id = "background_blur",
            title = "Background Blur and Opacity",
            subtitle = "Adjust wallpaper blur strength, overlay dim, and pill opacity",
            section = "Appearance",
            route = Route.Appearance,
            icon = Symbols.Outlined.BlurOn,
            synonyms = listOf("blur", "opacity", "dim", "frosted", "glass", "transparency", "pill opacity"),
            highlightKey = "Background Blur"
        ),

        // Search Sources
        SettingsSearchEntry(
            id = "search_sources_root",
            title = "Search Sources",
            subtitle = "Choose which sources appear in search results",
            section = "Search Sources",
            route = Route.SearchSources,
            icon = Symbols.Outlined.SavedSearch,
            synonyms = listOf("sources", "categories", "apps", "web", "contacts", "files", "calculator")
        ),
        SettingsSearchEntry(
            id = "calculator",
            title = "Calculator and Unit Conversions",
            subtitle = "Evaluate math expressions, currency, and unit conversions inline",
            section = "Search Sources",
            route = Route.SearchSources,
            icon = Symbols.Outlined.Calculate,
            synonyms = listOf("math", "calc", "convert", "currency", "units", "expressions"),
            highlightKey = "Calculator"
        ),

        // App Search
        SettingsSearchEntry(
            id = "app_search",
            title = "App Search",
            subtitle = "Quick App Panel, hidden apps, fuzzy matching, and priority",
            section = "Search Sources › Apps",
            route = Route.AppSearch,
            icon = Symbols.Outlined.Apps,
            synonyms = listOf("applications", "installed apps", "launcher", "drawer", "priority")
        ),
        SettingsSearchEntry(
            id = "quick_app_panel",
            title = "Quick App Panel",
            subtitle = "Pinned apps shown before you start typing",
            section = "Search Sources › Apps",
            route = Route.AppSearch,
            icon = Symbols.Outlined.Apps,
            synonyms = listOf("favorites", "dock", "pinned apps", "recent apps", "quick apps")
        ),
        SettingsSearchEntry(
            id = "context_aware_quick_apps",
            title = "Context-Aware Quick Apps",
            subtitle = "Automatically show your most relevant recent apps instead of pinned ones",
            section = "Search Sources › Apps",
            route = Route.AppSearch,
            icon = Symbols.Outlined.Insights,
            synonyms = listOf("smart apps", "predictions", "context", "routine", "recent", "quick panel")
        ),
        SettingsSearchEntry(
            id = "max_quick_panel_apps",
            title = "Max Quick Panel Apps",
            subtitle = "Choose how many apps appear in the Quick App Panel",
            section = "Search Sources › Apps",
            route = Route.AppSearch,
            icon = Symbols.Outlined.Tune,
            synonyms = listOf("count", "limit", "columns", "rows", "quick panel")
        ),
        SettingsSearchEntry(
            id = "hidden_apps",
            title = "Manage Hidden Apps",
            subtitle = "Hide selected apps from search behind screen lock",
            section = "Search Sources › Apps",
            route = Route.ManageHiddenApps,
            icon = Symbols.Outlined.VisibilityOff,
            synonyms = listOf("hide", "private", "biometric", "lock", "exclude apps")
        ),
        SettingsSearchEntry(
            id = "fuzzy_search",
            title = "Fuzzy Search",
            subtitle = "Match app names even with minor typos",
            section = "Search Sources › Apps",
            route = Route.AppSearch,
            icon = Symbols.Outlined.Spellcheck,
            synonyms = listOf("fuzzy", "typos", "spelling", "typo", "approximate", "apps"),
            highlightKey = "Fuzzy Search"
        ),
        SettingsSearchEntry(
            id = "search_pills",
            title = "Search Pills",
            subtitle = "Select and reorder apps in your Quick App Panel profiles",
            section = "Search Sources › Apps",
            route = Route.SearchPills,
            icon = Symbols.Outlined.AppShortcut,
            synonyms = listOf("chips", "shortcuts", "pills", "quick actions", "profiles")
        ),

        // Web Search and AI
        SettingsSearchEntry(
            id = "web_search",
            title = "Web Search",
            subtitle = "Search engine, live suggestions, history, and quick shortcuts",
            section = "Search Sources › Web",
            route = Route.WebSearch,
            icon = Symbols.Outlined.TravelExplore,
            synonyms = listOf("google", "duckduckgo", "bing", "tor", "browser", "search engine", "url", "priority")
        ),
        SettingsSearchEntry(
            id = "search_engine",
            title = "Search Engine",
            subtitle = "Choose Google, DuckDuckGo, Bing, Tor, or a custom search URL",
            section = "Search Sources › Web",
            route = Route.WebSearch,
            icon = Symbols.Outlined.TravelExplore,
            synonyms = listOf("google", "duckduckgo", "ddg", "bing", "brave", "kagi", "custom url", "provider")
        ),
        SettingsSearchEntry(
            id = "web_suggestions",
            title = "Web Suggestions and History",
            subtitle = "Show live search suggestions, recent searches, and browser history",
            section = "Search Sources › Web",
            route = Route.WebSearch,
            icon = Symbols.Outlined.History,
            synonyms = listOf("history", "recent searches", "autocomplete", "suggestions", "browser history", "google activity"),
            highlightKey = "Web Suggestions"
        ),
        SettingsSearchEntry(
            id = "clear_search_history",
            title = "Clear Search History",
            subtitle = "Remove all saved searches and recent calculations from this device",
            section = "Search Sources › Web",
            route = Route.WebSearch,
            icon = Symbols.Outlined.Delete,
            synonyms = listOf("delete history", "erase", "remove searches", "privacy", "recent searches"),
            highlightKey = "Clear Search History"
        ),
        SettingsSearchEntry(
            id = "quick_web_shortcuts",
            title = "Quick Web Shortcuts",
            subtitle = "Type prefixes like !w or !yt to search sites or apps directly",
            section = "Search Sources › Web",
            route = Route.WebSearch,
            icon = Symbols.Filled.Bolt,
            synonyms = listOf("bangs", "shortcuts", "custom bangs", "prefixes", "youtube", "wikipedia"),
            highlightKey = "Enable Quick Web Shortcuts"
        ),
        SettingsSearchEntry(
            id = "ai_answers",
            title = "AI Answers",
            subtitle = "Answer questions with your Claude, OpenAI, or Gemini key, or on-device AI",
            section = "Search Sources › Web",
            route = Route.AiAnswers,
            icon = Symbols.Outlined.AutoAwesome,
            synonyms = listOf("gemini", "openai", "claude", "llm", "api key", "ai", "assistant", "chat", "gemini nano", "on device", "on this phone", "follow up")
        ),

        // Contacts and Files
        SettingsSearchEntry(
            id = "contact_search",
            title = "Contact Search",
            subtitle = "Search phone contacts, direct call, and ranking priority",
            section = "Search Sources › Contacts",
            route = Route.ContactSearch,
            icon = Symbols.Outlined.Contacts,
            synonyms = listOf("people", "phonebook", "call", "direct call", "sms", "whatsapp", "contacts permission", "share with assistants")
        ),
        SettingsSearchEntry(
            id = "contact_share_with_assistants",
            title = "Share Contacts with Assistants",
            subtitle = "Allow digital assistants on this device to search your contacts",
            section = "Search Sources › Contacts",
            route = Route.ContactSearch,
            icon = Symbols.Outlined.Contacts,
            synonyms = listOf("share with assistants", "app functions", "assistants", "gemini", "contacts"),
            highlightKey = "Share with Assistants"
        ),
        SettingsSearchEntry(
            id = "file_search",
            title = "File Search",
            subtitle = "Search chosen folders, documents, photos, videos, and skipped subfolders",
            section = "Search Sources › Files",
            route = Route.FileSearch,
            icon = Symbols.Outlined.Folder,
            synonyms = listOf("documents", "pdf", "downloads", "photos", "videos", "storage", "folders", "exclude", "open files with", "thumbnails", "share with assistants")
        ),
        SettingsSearchEntry(
            id = "file_image_text",
            title = "Search Text in Images",
            subtitle = "Find screenshots and photos by the text inside them",
            section = "Search Sources › Files",
            route = Route.FileSearch,
            icon = Symbols.Filled.ImageSearch,
            synonyms = listOf("ocr", "screenshot text", "read text", "photo text", "text recognition", "words in pictures")
        ),
        SettingsSearchEntry(
            id = "file_share_with_assistants",
            title = "Share Files with Assistants",
            subtitle = "Allow digital assistants on this device to search your indexed folders",
            section = "Search Sources › Files",
            route = Route.FileSearch,
            icon = Symbols.Outlined.Folder,
            synonyms = listOf("share with assistants", "app functions", "assistants", "gemini", "files"),
            highlightKey = "Share with Assistants"
        ),

        // Search Behavior
        SettingsSearchEntry(
            id = "search_behavior_root",
            title = "Search Behavior",
            subtitle = "Layout, overlay, Discover, keyboard, voice, and At a Glance",
            section = "Search Behavior",
            route = Route.SearchBehavior,
            icon = Symbols.Outlined.Tune,
            synonyms = listOf("behavior", "layout", "keyboard", "voice", "at a glance", "overlay", "clipboard")
        ),
        SettingsSearchEntry(
            id = "bottom_search_bar",
            title = "Bottom Search Bar",
            subtitle = "Move the search bar and results to the bottom for one-handed reach",
            section = "Search Behavior",
            route = Route.SearchBehavior,
            icon = Symbols.Outlined.VerticalAlignBottom,
            synonyms = listOf("one handed", "bottom", "thumb", "reach", "reverse results")
        ),
        SettingsSearchEntry(
            id = "bottom_search_results",
            title = "Bottom Search Results",
            subtitle = "Order top matches closest to the bottom search bar",
            section = "Search Behavior",
            route = Route.SearchBehavior,
            icon = Symbols.Outlined.AlignVerticalBottom,
            synonyms = listOf("bottom results", "reverse", "one handed")
        ),
        SettingsSearchEntry(
            id = "keyboard_settings",
            title = "Show Keyboard When Search Opens",
            subtitle = "Open the keyboard automatically whenever search launches",
            section = "Search Behavior",
            route = Route.SearchBehavior,
            icon = Symbols.Outlined.Keyboard,
            synonyms = listOf("ime", "typing", "autofocus", "keyboard", "gboard", "open keyboard automatically"),
            highlightKey = "Show Keyboard When Search Opens"
        ),
        SettingsSearchEntry(
            id = "smart_clipboard",
            title = "Smart Clipboard Suggestions",
            subtitle = "Offer quick actions for copied links, numbers, math, colors, and images",
            section = "Search Behavior",
            route = Route.SearchBehavior,
            icon = Symbols.Outlined.ContentPaste,
            synonyms = listOf("clipboard", "paste", "smart clipboard"),
            highlightKey = "Smart Clipboard Suggestions"
        ),
        SettingsSearchEntry(
            id = "recall_dismissed_notifications",
            title = "Recall Dismissed Notifications",
            subtitle = "Keep dismissed notifications searchable for 24 hours",
            section = "Search Behavior",
            route = Route.SearchBehavior,
            icon = Symbols.Outlined.History,
            synonyms = listOf("dismissed", "recall", "notification history", "notifications", "24 hours"),
            highlightKey = "Recall Dismissed Notifications"
        ),
        SettingsSearchEntry(
            id = "at_a_glance",
            title = "At a Glance",
            subtitle = "Calendar events, alarms, timers, media controls, and clock above search",
            section = "Search Behavior",
            route = Route.SearchBehavior,
            icon = Symbols.Outlined.Today,
            synonyms = listOf("weather", "calendar", "events", "clock", "media", "smartspace", "timer", "alarm")
        ),
        SettingsSearchEntry(
            id = "enable_search_overlay",
            title = "Enable Search Overlay Page",
            subtitle = "Show the in-app search overlay when launching search",
            section = "Search Behavior › Overlay",
            route = Route.SearchBehavior,
            icon = Symbols.Outlined.Layers,
            synonyms = listOf("overlay", "search page", "redirect", "launcher search")
        ),
        SettingsSearchEntry(
            id = "back_swipe_overlay",
            title = "Back Swipe to Enter Search Overlay Page",
            subtitle = "Open the search overlay when swiping back from Settings",
            section = "Search Behavior › Overlay",
            route = Route.SearchBehavior,
            icon = Symbols.Outlined.Layers,
            synonyms = listOf("back gesture", "back swipe", "navigation", "overlay")
        ),
        SettingsSearchEntry(
            id = "discover_overlay",
            title = "Discover Overlay",
            subtitle = "Daily overview with weather, schedule, quick controls, and custom cards",
            section = "Search Behavior › Discover",
            route = Route.SearchBehavior,
            icon = Symbols.Outlined.Today,
            synonyms = listOf("today", "cards", "weather", "calendar", "quick controls", "widgets", "minus one", "discover")
        ),

        SettingsSearchEntry(
            id = "assistant_voice",
            title = "Start Assistant with Voice",
            subtitle = "Open search with voice input active when triggered via the assistant gesture",
            section = "Search Behavior › Voice",
            route = Route.SearchBehavior,
            icon = Symbols.Outlined.Keyboard,
            synonyms = listOf("assistant", "voice", "microphone", "gesture"),
            highlightKey = "Start Assistant with Voice"
        ),
        SettingsSearchEntry(
            id = "enter_first_app",
            title = "Enter Opens the First App",
            subtitle = "Launch the top matching app on Enter when no instant answer is shown",
            section = "Search Behavior › Keyboard",
            route = Route.SearchBehavior,
            icon = Symbols.Outlined.Keyboard,
            synonyms = listOf("enter key", "quick launch", "open app", "keyboard"),
            highlightKey = "Enter Opens the First App"
        ),
        SettingsSearchEntry(
            id = "glance_timers",
            title = "Timers and Stopwatches",
            subtitle = "Display active timers and stopwatches",
            section = "Search Behavior › At a Glance",
            route = Route.SearchBehavior,
            icon = Symbols.Outlined.Today,
            synonyms = listOf("timer", "stopwatch"),
            highlightKey = "Timers and Stopwatches"
        ),
        SettingsSearchEntry(
            id = "glance_alarm",
            title = "Next Alarm",
            subtitle = "Display upcoming alarms within the next 12 hours",
            section = "Search Behavior › At a Glance",
            route = Route.SearchBehavior,
            icon = Symbols.Outlined.Today,
            synonyms = listOf("alarm", "clock"),
            highlightKey = "Next Alarm"
        ),
        SettingsSearchEntry(
            id = "glance_media",
            title = "Media Controls",
            subtitle = "Control active playback directly from At a Glance",
            section = "Search Behavior › At a Glance",
            route = Route.SearchBehavior,
            icon = Symbols.Outlined.Today,
            synonyms = listOf("music", "media", "playing"),
            highlightKey = "Media Controls"
        ),
        SettingsSearchEntry(
            id = "glance_calendar",
            title = "Calendar Events",
            subtitle = "Display upcoming calendar events for the next 24 hours",
            section = "Search Behavior › At a Glance",
            route = Route.SearchBehavior,
            icon = Symbols.Outlined.Today,
            synonyms = listOf("calendar", "events", "schedule"),
            highlightKey = "Calendar Events"
        ),
        SettingsSearchEntry(
            id = "glance_birthdays",
            title = "Birthdays",
            subtitle = "Show upcoming contact birthdays this week",
            section = "Search Behavior › At a Glance",
            route = Route.SearchBehavior,
            icon = Symbols.Outlined.Today,
            synonyms = listOf("birthday", "contacts"),
            highlightKey = "Birthdays"
        ),
        SettingsSearchEntry(
            id = "glance_clock",
            title = "Show Clock",
            subtitle = "Display a clock beside At a Glance",
            section = "Search Behavior › At a Glance",
            route = Route.SearchBehavior,
            icon = Symbols.Outlined.Today,
            synonyms = listOf("clock", "time"),
            highlightKey = "Show Clock"
        ),

        // Widget Customization
        SettingsSearchEntry(
            id = "widget_customization",
            title = "Widget Customization",
            subtitle = "Colors, transparency, icons, doodles, shortcuts, and profiles",
            section = "Widget",
            route = Route.WidgetCustomization,
            icon = Symbols.Outlined.Widgets,
            synonyms = listOf("search bar widget", "home screen widget", "doodles", "transparency", "profiles", "setup code", "shortcuts")
        ),
        SettingsSearchEntry(
            id = "widget_doodles",
            title = "Widget Doodles and Action Icon",
            subtitle = "Show seasonal doodles and choose the circle action icon on your widget",
            section = "Widget",
            route = Route.WidgetCustomization,
            icon = Symbols.Outlined.AutoAwesome,
            synonyms = listOf("doodles", "action icon", "circle icon", "search icon", "bar shape", "corner radius", "outline", "transparency"),
            highlightKey = "Doodles"
        ),

        // Launch Portal
        SettingsSearchEntry(
            id = "launch_portal",
            title = "Launch Portal",
            subtitle = "Quick Settings tile, home shortcut, notification bar, and floating button",
            section = "Launch Portal",
            route = Route.LaunchPortal,
            icon = Symbols.Outlined.RocketLaunch,
            synonyms = listOf("tile", "floating button", "bubble", "notification shortcut", "assist", "corner swipe", "gemini")
        ),

        // Backup and Security
        SettingsSearchEntry(
            id = "encrypted_backup",
            title = "Encrypted Backup",
            subtitle = "Export, restore, passkey encryption, and weekly automatic backups",
            section = "Backup and Security",
            route = Route.BackupRestore,
            icon = Symbols.Outlined.Security,
            synonyms = listOf("backup", "restore", "export", "import", "passkey", "passphrase", "auto backup", "automatic backups", "encryption", "zip")
        ),
        SettingsSearchEntry(
            id = "device_health_diagnostics",
            title = "Device Health and Diagnostics",
            subtitle = "Battery health, charging power, memory usage, and internal storage",
            section = "Device Health and Security",
            route = Route.DeviceHealth(initialTab = 0),
            icon = Symbols.Outlined.Memory,
            synonyms = listOf("battery", "ram", "memory", "storage", "diagnostics", "watts", "temperature", "cycles", "health", "zram")
        ),
        SettingsSearchEntry(
            id = "hardware_security",
            title = "Hardware Security and Attestation",
            subtitle = "Hardware key verification, security posture score, and patch status",
            section = "Device Health and Security",
            route = Route.DeviceHealth(initialTab = 1),
            icon = Symbols.Outlined.VerifiedUser,
            synonyms = listOf("strongbox", "titan", "tee", "keystore", "attestation", "posture", "advanced protection", "security patch")
        ),

        // Setup
        SettingsSearchEntry(
            id = "setup_checklist",
            title = "Finish Setting Up",
            subtitle = "Search bar widget, contacts, notifications, files, and home screen search",
            section = "Setup",
            route = Route.Setup,
            icon = Symbols.Outlined.Checklist,
            synonyms = listOf("setup", "set up", "onboarding", "permissions", "default search", "checklist")
        ),

        // Debug (only shown when Debug Mode is unlocked)
        SettingsSearchEntry(
            id = "debug_menu",
            title = "Debug Tools",
            subtitle = "Index rebuild, widget refresh, cache controls, 2027 doodles, and performance HUD",
            section = "Developer",
            route = Route.Debug,
            icon = Symbols.Outlined.BugReport,
            synonyms = listOf("debug", "developer", "hud", "fps", "doodle preview", "holiday", "diagnostics", "cache", "reindex", "widgets"),
            requiresDebug = true
        )
    )

    private class IndexedEntry(
        val entry: SettingsSearchEntry,
        val titleLower: String,
        val subtitleLower: String,
        val sectionLower: String,
        val synonymsLower: List<String>
    )

    private val WHITESPACE_REGEX = Regex("\\s+")

    private val indexedEntries: List<IndexedEntry> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        allEntries.map { entry ->
            IndexedEntry(
                entry = entry,
                titleLower = entry.title.lowercase(java.util.Locale.ROOT),
                subtitleLower = entry.subtitle.lowercase(java.util.Locale.ROOT),
                sectionLower = entry.section.lowercase(java.util.Locale.ROOT),
                synonymsLower = entry.synonyms.map { it.lowercase(java.util.Locale.ROOT) }
            )
        }
    }

    /**
     * Filters and ranks settings entries matching every whitespace-separated token in [query].
     * Returns an empty list for blank queries.
     */
    fun search(query: String, includeDebug: Boolean = false): List<SettingsSearchEntry> {
        val trimmed = query.trim().lowercase(java.util.Locale.ROOT)
        if (trimmed.isEmpty()) return emptyList()
        val tokens = trimmed.split(WHITESPACE_REGEX).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return emptyList()

        val matches = ArrayList<Pair<SettingsSearchEntry, Int>>(indexedEntries.size)
        for (item in indexedEntries) {
            val entry = item.entry
            if (entry.requiresDebug && !includeDebug) continue
            val titleLower = item.titleLower
            val subtitleLower = item.subtitleLower
            val sectionLower = item.sectionLower
            val synonymsLower = item.synonymsLower

            var totalScore = 0
            var matchedAll = true
            for (token in tokens) {
                val tokenScore = when {
                    titleLower == token -> 120
                    titleLower.startsWith(token) -> 90
                    titleLower.contains(token) -> 70
                    synonymsLower.any { it == token } -> 65
                    synonymsLower.any { it.startsWith(token) } -> 55
                    synonymsLower.any { it.contains(token) } -> 45
                    sectionLower.contains(token) -> 35
                    subtitleLower.contains(token) -> 25
                    else -> 0
                }
                if (tokenScore == 0) {
                    matchedAll = false
                    break
                }
                totalScore += tokenScore
            }
            if (!matchedAll) continue
            if (titleLower.startsWith(trimmed)) totalScore += 60
            else if (titleLower.contains(trimmed)) totalScore += 30
            matches.add(entry to totalScore)
        }
        if (matches.size > 1) {
            matches.sortWith(compareByDescending<Pair<SettingsSearchEntry, Int>> { it.second }.thenBy { it.first.title })
        }
        return matches.map { it.first }
    }
}
