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
            subtitle = "Theme, temperature, icons, vibration and wallpaper",
            section = "Appearance",
            route = Route.Appearance,
            icon = Symbols.Outlined.Palette,
            synonyms = listOf("theme", "dark mode", "light mode", "colors", "material you", "wallpaper")
        ),
        SettingsSearchEntry(
            id = "app_theme",
            title = "App theme",
            subtitle = "Choose system, light, dark, Material You or seasonal themes",
            section = "Appearance",
            route = Route.Appearance,
            icon = Symbols.Outlined.Palette,
            synonyms = listOf("dark", "light", "system", "dynamic color", "monet", "christmas", "seasonal")
        ),
        SettingsSearchEntry(
            id = "custom_icons",
            title = "Custom icons",
            subtitle = "Use an icon pack or themed icons for app results",
            section = "Appearance",
            route = Route.CustomIcons,
            icon = Symbols.Outlined.Apps,
            synonyms = listOf("icon pack", "themed icons", "launcher icons", "app icons")
        ),
        SettingsSearchEntry(
            id = "temperature_unit",
            title = "Temperature",
            subtitle = "Switch weather between Fahrenheit and Celsius",
            section = "Appearance",
            route = Route.Appearance,
            icon = Symbols.Outlined.Thermostat,
            synonyms = listOf("celsius", "fahrenheit", "weather", "degrees", "units")
        ),
        SettingsSearchEntry(
            id = "system_vibration",
            title = "System vibration",
            subtitle = "Light vibration for taps, sliders and searches",
            section = "Appearance",
            route = Route.Appearance,
            icon = Symbols.Outlined.Vibration,
            synonyms = listOf("haptics", "vibrate", "tactile", "feedback", "buzz")
        ),
        SettingsSearchEntry(
            id = "show_mic",
            title = "Show microphone in search bar",
            subtitle = "Show the voice search microphone in the search bar",
            section = "Appearance",
            route = Route.Appearance,
            icon = Symbols.Outlined.Mic,
            synonyms = listOf("voice", "mic", "microphone", "dictation")
        ),
        SettingsSearchEntry(
            id = "drifting_stars",
            title = "Drifting stars",
            subtitle = "Small stars drift behind the search page",
            section = "Appearance",
            route = Route.Appearance,
            icon = Symbols.Outlined.AutoAwesome,
            synonyms = listOf("stars", "sparkles", "ambient", "animation", "effects"),
            highlightKey = "Drifting stars"
        ),
        SettingsSearchEntry(
            id = "material_morph",
            title = "Morphing shapes",
            subtitle = "Shapes bounce below the cards on AI Answers and Widget and shortcuts",
            section = "Appearance",
            route = Route.Appearance,
            icon = Symbols.Outlined.Animation,
            synonyms = listOf("morph", "motion", "animation", "halftone", "shader", "shapes"),
            highlightKey = "Morphing shapes"
        ),
        SettingsSearchEntry(
            id = "show_wallpaper",
            title = "Show wallpaper",
            subtitle = "Show your home screen wallpaper behind the search page",
            section = "Appearance",
            route = Route.Appearance,
            icon = Symbols.Outlined.Wallpaper,
            synonyms = listOf("background", "blur", "transparency", "dim", "wallpaper")
        ),
        SettingsSearchEntry(
            id = "background_blur",
            title = "Background blur and opacity",
            subtitle = "Adjust wallpaper blur, background transparency and pill opacity",
            section = "Appearance",
            route = Route.Appearance,
            icon = Symbols.Outlined.BlurOn,
            synonyms = listOf("blur", "opacity", "dim", "frosted", "glass", "transparency", "pill opacity"),
            highlightKey = "Background blur"
        ),

        SettingsSearchEntry(
            id = "result_order",
            title = "Order",
            subtitle = "Drag the kinds of results into the order you want",
            section = "Results",
            route = Route.SearchSources,
            icon = Symbols.Outlined.SavedSearch,
            synonyms = listOf("priority", "weight", "rank", "reorder", "order")
        ),
        SettingsSearchEntry(
            id = "result_counts",
            title = "How many to show",
            subtitle = "Set how many contacts, web and file results show",
            section = "Results",
            route = Route.SearchSources,
            icon = Symbols.Outlined.ViewAgenda,
            synonyms = listOf("count", "number of results", "limit", "fewer results", "more results"),
            highlightKey = "Contact results"
        ),
        SettingsSearchEntry(
            id = "suggested_apps",
            title = "Suggested apps",
            subtitle = "Apps you're likely to open next before you type, when the quick app panel is off",
            section = "Results",
            route = Route.SearchSources,
            icon = Symbols.Outlined.AutoAwesome,
            synonyms = listOf("suggested", "predicted", "recent apps", "empty search")
        ),
        SettingsSearchEntry(
            id = "direct_call",
            title = "Direct call",
            subtitle = "Tap a contact to call right away instead of opening the dialer",
            section = "Results",
            route = Route.SearchSources,
            icon = Symbols.Outlined.Call,
            synonyms = listOf("call", "dial", "phone", "contacts", "contact search")
        ),
        SettingsSearchEntry(
            id = "discover_root",
            title = "Discover",
            subtitle = "Cards, order, At a Glance",
            section = "Discover",
            route = Route.Discover,
            icon = Symbols.Outlined.Today,
            synonyms = listOf("today", "cards", "feed"),
            highlightKey = "Discover overlay"
        ),
        SettingsSearchEntry(
            id = "about_root",
            title = "Health and about",
            subtitle = "Battery, activity, feedback",
            section = "Health and about",
            route = Route.About,
            icon = Symbols.Outlined.Info,
            synonyms = listOf("about", "rate", "feedback", "history", "google activity", "browser history", "contact developer"),
            highlightKey = "Send feedback"
        ),
        // Results
        SettingsSearchEntry(
            id = "search_sources_root",
            title = "Results",
            subtitle = "What to search, counts, order, apps and contacts",
            section = "Results",
            route = Route.SearchSources,
            icon = Symbols.Outlined.SavedSearch,
            synonyms = listOf("sources", "categories", "apps", "web", "contacts", "files", "calculator")
        ),
        SettingsSearchEntry(
            id = "calculator",
            title = "Calculator and unit conversions",
            subtitle = "Answer math, unit conversions and currency as you type",
            section = "Results",
            route = Route.SearchSources,
            icon = Symbols.Outlined.Calculate,
            synonyms = listOf("math", "calc", "convert", "currency", "units", "expressions"),
            highlightKey = "Calculator"
        ),

        // Results
        SettingsSearchEntry(
            id = "quick_app_panel",
            title = "Quick app panel",
            subtitle = "Show your chosen apps above the bar before you type",
            section = "Results",
            route = Route.SearchSources,
            icon = Symbols.Outlined.Apps,
            synonyms = listOf("favorites", "dock", "pinned apps", "recent apps", "quick apps")
        ),
        SettingsSearchEntry(
            id = "context_aware_quick_apps",
            title = "Context-aware quick apps",
            subtitle = "Fill the quick app panel with your most recently used apps",
            section = "Results",
            route = Route.SearchSources,
            icon = Symbols.Outlined.Insights,
            synonyms = listOf("smart apps", "predictions", "context", "routine", "recent", "quick panel")
        ),
        SettingsSearchEntry(
            id = "max_quick_panel_apps",
            title = "Max quick panel apps",
            subtitle = "Choose how many apps appear in the quick app panel",
            section = "Results",
            route = Route.SearchSources,
            icon = Symbols.Outlined.Tune,
            synonyms = listOf("count", "limit", "columns", "rows", "quick panel")
        ),
        SettingsSearchEntry(
            id = "hidden_apps",
            title = "Manage hidden apps",
            subtitle = "Hide chosen apps from search behind your screen lock",
            section = "Results",
            route = Route.ManageHiddenApps,
            icon = Symbols.Outlined.VisibilityOff,
            synonyms = listOf("hide", "private", "biometric", "lock", "exclude apps")
        ),
        SettingsSearchEntry(
            id = "fuzzy_search",
            title = "Fuzzy search",
            subtitle = "Allow typos when searching your apps",
            section = "Results",
            route = Route.SearchSources,
            icon = Symbols.Outlined.Spellcheck,
            synonyms = listOf("fuzzy", "typos", "spelling", "typo", "approximate", "apps"),
            highlightKey = "Fuzzy search"
        ),
        SettingsSearchEntry(
            id = "search_pills",
            title = "Quick panel apps",
            subtitle = "Choose the apps and profiles in your quick app panel",
            section = "Results",
            route = Route.SearchPills,
            icon = Symbols.Outlined.AppShortcut,
            synonyms = listOf("chips", "shortcuts", "pills", "quick actions", "profiles")
        ),

        // Web and AI Answers
        SettingsSearchEntry(
            id = "web_search",
            title = "Web and AI Answers",
            subtitle = "Search engine, suggestions, history, shortcuts and AI Answers",
            section = "Web and AI Answers",
            route = Route.WebSearch,
            icon = Symbols.Outlined.TravelExplore,
            synonyms = listOf("google", "duckduckgo", "bing", "tor", "browser", "search engine", "url", "priority")
        ),
        SettingsSearchEntry(
            id = "search_engine",
            title = "Search engine",
            subtitle = "Pick Google, DuckDuckGo, Bing, Tor or a custom search URL",
            section = "Web and AI Answers",
            route = Route.WebSearch,
            icon = Symbols.Outlined.TravelExplore,
            synonyms = listOf("google", "duckduckgo", "ddg", "bing", "brave", "kagi", "custom url", "provider")
        ),
        SettingsSearchEntry(
            id = "web_suggestions",
            title = "Web suggestions and history",
            subtitle = "Show live web suggestions and recent searches",
            section = "Web and AI Answers",
            route = Route.WebSearch,
            icon = Symbols.Outlined.History,
            synonyms = listOf("history", "recent searches", "autocomplete", "suggestions", "browser history", "google activity"),
            highlightKey = "Web suggestions"
        ),
        SettingsSearchEntry(
            id = "clear_search_history",
            title = "Clear search history",
            subtitle = "Delete the searches kept on this phone",
            section = "Web and AI Answers",
            route = Route.WebSearch,
            icon = Symbols.Outlined.Delete,
            synonyms = listOf("delete history", "erase", "remove searches", "privacy", "recent searches"),
            highlightKey = "Clear search history"
        ),
        SettingsSearchEntry(
            id = "quick_web_shortcuts",
            title = "Quick web shortcuts",
            subtitle = "Type prefixes like !w or !yt to search sites directly",
            section = "Web and AI Answers",
            route = Route.WebSearch,
            icon = Symbols.Filled.Bolt,
            synonyms = listOf("bangs", "shortcuts", "custom bangs", "prefixes", "youtube", "wikipedia"),
            highlightKey = "Use quick web shortcuts"
        ),
        SettingsSearchEntry(
            id = "ai_answers",
            title = "AI Answers",
            subtitle = "Use your own Claude, OpenAI or Gemini API key, or this phone's AI if available",
            section = "Web and AI Answers",
            route = Route.AiAnswers,
            icon = Symbols.Outlined.AutoAwesome,
            synonyms = listOf("gemini", "openai", "claude", "llm", "api key", "ai", "assistant", "chat", "gemini nano", "on device", "on this phone", "web lookup", "follow up")
        ),

        // Contacts and Files
        SettingsSearchEntry(
            id = "contact_share_with_assistants",
            title = "Share contacts with assistants",
            subtitle = "Let on-device assistants search your contacts through Intelligent Search",
            section = "Results",
            route = Route.SearchSources,
            icon = Symbols.Outlined.Contacts,
            synonyms = listOf("share with assistants", "app functions", "assistants", "gemini", "contacts"),
            highlightKey = "Share with assistants"
        ),
        SettingsSearchEntry(
            id = "file_search",
            title = "Files",
            subtitle = "Folders, photos, videos, text in images and skipped subfolders",
            section = "Files",
            route = Route.FileSearch,
            icon = Symbols.Outlined.Folder,
            synonyms = listOf("documents", "pdf", "downloads", "photos", "videos", "storage", "folders", "exclude", "open files with", "thumbnails", "share with assistants")
        ),
        SettingsSearchEntry(
            id = "file_image_text",
            title = "Search text in images",
            subtitle = "Find screenshots and photos by the words in them",
            section = "Files",
            route = Route.FileSearch,
            icon = Symbols.Filled.ImageSearch,
            synonyms = listOf("ocr", "screenshot text", "read text", "photo text", "text recognition", "words in pictures")
        ),
        SettingsSearchEntry(
            id = "file_share_with_assistants",
            title = "Share files with assistants",
            subtitle = "Let on-device assistants search your chosen folders through Intelligent Search",
            section = "Files",
            route = Route.FileSearch,
            icon = Symbols.Outlined.Folder,
            synonyms = listOf("share with assistants", "app functions", "assistants", "gemini", "files"),
            highlightKey = "Share with assistants"
        ),

        // Search page
        SettingsSearchEntry(
            id = "search_behavior_root",
            title = "Search page",
            subtitle = "Bar position, keyboard, voice, clipboard and search overlay",
            section = "Search page",
            route = Route.SearchBehavior,
            icon = Symbols.Outlined.Tune,
            synonyms = listOf("behavior", "layout", "keyboard", "voice", "at a glance", "overlay", "clipboard")
        ),
        SettingsSearchEntry(
            id = "bottom_search_bar",
            title = "Bottom search bar",
            subtitle = "Move the search bar to the bottom for one-handed reach",
            section = "Search page",
            route = Route.SearchBehavior,
            icon = Symbols.Outlined.VerticalAlignBottom,
            synonyms = listOf("one handed", "bottom", "thumb", "reach", "reverse results")
        ),
        SettingsSearchEntry(
            id = "bottom_search_results",
            title = "Bottom search results",
            subtitle = "List matching results from the bottom up, closest to the bar",
            section = "Search page",
            route = Route.SearchBehavior,
            icon = Symbols.Outlined.AlignVerticalBottom,
            synonyms = listOf("bottom results", "reverse", "one handed")
        ),
        SettingsSearchEntry(
            id = "keyboard_settings",
            title = "Show keyboard when search opens",
            subtitle = "Open the keyboard right away when you open search",
            section = "Search page",
            route = Route.SearchBehavior,
            icon = Symbols.Outlined.Keyboard,
            synonyms = listOf("ime", "typing", "autofocus", "keyboard", "gboard", "open keyboard automatically"),
            highlightKey = "Show keyboard when search opens"
        ),
        SettingsSearchEntry(
            id = "smart_clipboard",
            title = "Smart clipboard suggestions",
            subtitle = "Suggest actions for copied links, numbers, math, colors or images",
            section = "Search page",
            route = Route.SearchBehavior,
            icon = Symbols.Outlined.ContentPaste,
            synonyms = listOf("clipboard", "paste", "smart clipboard"),
            highlightKey = "Smart clipboard suggestions"
        ),
        SettingsSearchEntry(
            id = "recall_dismissed_notifications",
            title = "Recall dismissed notifications",
            subtitle = "Keep dismissed notifications searchable in memory for 24 hours",
            section = "Results",
            route = Route.SearchSources,
            icon = Symbols.Outlined.History,
            synonyms = listOf("dismissed", "recall", "notification history", "notifications", "24 hours"),
            highlightKey = "Recall dismissed notifications"
        ),
        SettingsSearchEntry(
            id = "at_a_glance",
            title = "At a Glance",
            subtitle = "Calendar, alarms, timers, media and clock above empty search",
            section = "Discover",
            route = Route.Discover,
            icon = Symbols.Outlined.Today,
            synonyms = listOf("weather", "calendar", "events", "clock", "media", "smartspace", "timer", "alarm")
        ),
        SettingsSearchEntry(
            id = "enable_search_overlay",
            title = "Use search overlay",
            subtitle = "Open the in-app search page when launching search",
            section = "Search page",
            route = Route.SearchBehavior,
            icon = Symbols.Outlined.Layers,
            synonyms = listOf("overlay", "search page", "redirect", "launcher search")
        ),
        SettingsSearchEntry(
            id = "back_swipe_overlay",
            title = "Swipe back to search",
            subtitle = "Return to search when swiping back from Settings",
            section = "Search page",
            route = Route.SearchBehavior,
            icon = Symbols.Outlined.Layers,
            synonyms = listOf("back gesture", "back swipe", "navigation", "overlay")
        ),
        SettingsSearchEntry(
            id = "discover_overlay",
            title = "Discover overlay",
            subtitle = "Weather, calendar, quick controls and custom cards",
            section = "Discover",
            route = Route.Discover,
            icon = Symbols.Outlined.Today,
            synonyms = listOf("today", "cards", "weather", "calendar", "quick controls", "widgets", "minus one", "discover")
        ),

        SettingsSearchEntry(
            id = "assistant_voice",
            title = "Start assistant with voice",
            subtitle = "The assistant gesture opens search with the microphone on",
            section = "Search page",
            route = Route.SearchBehavior,
            icon = Symbols.Outlined.Keyboard,
            synonyms = listOf("assistant", "voice", "microphone", "gesture"),
            highlightKey = "Start assistant with voice"
        ),
        SettingsSearchEntry(
            id = "enter_first_app",
            title = "Enter opens the first app",
            subtitle = "With no best match, open the first app instead of the web",
            section = "Search page",
            route = Route.SearchBehavior,
            icon = Symbols.Outlined.Keyboard,
            synonyms = listOf("enter key", "quick launch", "open app", "keyboard"),
            highlightKey = "Enter opens the first app"
        ),
        SettingsSearchEntry(
            id = "glance_timers",
            title = "Timers and stopwatches",
            subtitle = "Show running timers and stopwatches",
            section = "Discover",
            route = Route.Discover,
            icon = Symbols.Outlined.Today,
            synonyms = listOf("timer", "stopwatch"),
            highlightKey = "Timers and stopwatches"
        ),
        SettingsSearchEntry(
            id = "glance_alarm",
            title = "Next alarm",
            subtitle = "Show your next alarm within 12 hours",
            section = "Discover",
            route = Route.Discover,
            icon = Symbols.Outlined.Today,
            synonyms = listOf("alarm", "clock"),
            highlightKey = "Next alarm"
        ),
        SettingsSearchEntry(
            id = "glance_media",
            title = "Media controls",
            subtitle = "Play, pause and skip what's playing",
            section = "Discover",
            route = Route.Discover,
            icon = Symbols.Outlined.Today,
            synonyms = listOf("music", "media", "playing"),
            highlightKey = "Media controls"
        ),
        SettingsSearchEntry(
            id = "glance_calendar",
            title = "Calendar events",
            subtitle = "Show your calendar events for the next 24 hours",
            section = "Discover",
            route = Route.Discover,
            icon = Symbols.Outlined.Today,
            synonyms = listOf("calendar", "events", "schedule"),
            highlightKey = "Calendar events"
        ),
        SettingsSearchEntry(
            id = "glance_birthdays",
            title = "Birthdays",
            subtitle = "Show contacts' birthdays this week",
            section = "Discover",
            route = Route.Discover,
            icon = Symbols.Outlined.Today,
            synonyms = listOf("birthday", "contacts"),
            highlightKey = "Birthdays"
        ),
        SettingsSearchEntry(
            id = "glance_clock",
            title = "Show clock",
            subtitle = "Show a clock in the corner of At a Glance",
            section = "Discover",
            route = Route.Discover,
            icon = Symbols.Outlined.Today,
            synonyms = listOf("clock", "time"),
            highlightKey = "Show clock"
        ),

        // Widget Customization
        SettingsSearchEntry(
            id = "widget_customization",
            title = "Widget customization",
            subtitle = "Colors, transparency, icons, doodles, shortcuts and profiles",
            section = "Widget and shortcuts",
            route = Route.WidgetCustomization,
            icon = Symbols.Outlined.Widgets,
            synonyms = listOf("search bar widget", "home screen widget", "doodles", "transparency", "profiles", "setup code", "shortcuts")
        ),
        SettingsSearchEntry(
            id = "widget_doodles",
            title = "Widget doodles and action icon",
            subtitle = "Show seasonal doodles and pick the circle action icon on your widget",
            section = "Widget and shortcuts",
            route = Route.WidgetCustomization,
            icon = Symbols.Outlined.AutoAwesome,
            synonyms = listOf("doodles", "action icon", "circle icon", "search icon", "bar shape", "corner radius", "outline", "transparency"),
            highlightKey = "Doodles"
        ),

        // Widget and shortcuts
        SettingsSearchEntry(
            id = "launch_portal",
            title = "Widget and shortcuts",
            subtitle = "Widget, Quick Settings tile, home shortcut, notification and floating button",
            section = "Widget and shortcuts",
            route = Route.LaunchPortal,
            icon = Symbols.Outlined.RocketLaunch,
            synonyms = listOf("tile", "floating button", "bubble", "notification shortcut", "assist", "corner swipe", "gemini")
        ),

        // Backup and Security
        SettingsSearchEntry(
            id = "encrypted_backup",
            title = "Backup",
            subtitle = "Export, restore, passkey and weekly automatic backups",
            section = "Backup",
            route = Route.BackupRestore,
            icon = Symbols.Outlined.Security,
            synonyms = listOf("backup", "restore", "export", "import", "passkey", "passphrase", "auto backup", "automatic backups", "encryption", "zip")
        ),
        SettingsSearchEntry(
            id = "device_health_diagnostics",
            title = "Device health and diagnostics",
            subtitle = "Battery readings, charging rate, RAM usage and internal storage",
            section = "Health and about",
            route = Route.DeviceHealth(initialTab = 0),
            icon = Symbols.Outlined.Memory,
            synonyms = listOf("battery", "ram", "memory", "storage", "diagnostics", "watts", "temperature", "cycles", "health", "zram")
        ),
        SettingsSearchEntry(
            id = "hardware_security",
            title = "Hardware security and attestation",
            subtitle = "StrongBox / Titan M key verification, security posture and patch level",
            section = "Health and about",
            route = Route.DeviceHealth(initialTab = 1),
            icon = Symbols.Outlined.VerifiedUser,
            synonyms = listOf("strongbox", "titan", "tee", "keystore", "attestation", "posture", "advanced protection", "security patch")
        ),

        // Setup
        SettingsSearchEntry(
            id = "setup_checklist",
            title = "Finish setting up",
            subtitle = "Search bar widget, contacts, notifications, files and home screen search bar",
            section = "Finish setting up",
            route = Route.Setup,
            icon = Symbols.Outlined.Checklist,
            synonyms = listOf("setup", "set up", "onboarding", "permissions", "default search", "checklist")
        ),

        // Debug (only shown when Debug Mode is unlocked)
        SettingsSearchEntry(
            id = "debug_menu",
            title = "Debug tools",
            subtitle = "Tutorial flags, holiday doodles, latency simulation and performance HUD",
            section = "Developer",
            route = Route.Debug,
            icon = Symbols.Outlined.BugReport,
            synonyms = listOf("debug", "developer", "hud", "fps", "doodle preview", "holiday", "fault injection", "latency"),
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
