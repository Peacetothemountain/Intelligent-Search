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
            subtitle = "Theme, Temperature, Icons, Vibration and Wallpaper.",
            section = "Appearance",
            route = Route.Appearance,
            icon = Symbols.Outlined.Palette,
            synonyms = listOf("theme", "dark mode", "light mode", "colors", "material you", "wallpaper")
        ),
        SettingsSearchEntry(
            id = "app_theme",
            title = "App Theme",
            subtitle = "Choose System, Light, Dark, Material You or Seasonal Themes.",
            section = "Appearance",
            route = Route.Appearance,
            icon = Symbols.Outlined.Palette,
            synonyms = listOf("dark", "light", "system", "dynamic color", "monet", "christmas", "seasonal")
        ),
        SettingsSearchEntry(
            id = "custom_icons",
            title = "Custom Icons",
            subtitle = "Use an Icon Pack or Themed Icons for App Results.",
            section = "Appearance",
            route = Route.CustomIcons,
            icon = Symbols.Outlined.Apps,
            synonyms = listOf("icon pack", "themed icons", "launcher icons", "app icons")
        ),
        SettingsSearchEntry(
            id = "temperature_unit",
            title = "Temperature",
            subtitle = "Switch Weather Display Between Fahrenheit and Celsius.",
            section = "Appearance",
            route = Route.Appearance,
            icon = Symbols.Outlined.Thermostat,
            synonyms = listOf("celsius", "fahrenheit", "weather", "degrees", "units")
        ),
        SettingsSearchEntry(
            id = "system_vibration",
            title = "System Vibration",
            subtitle = "Enable Haptic Feedback Across Taps, Sliders and Searches.",
            section = "Appearance",
            route = Route.Appearance,
            icon = Symbols.Outlined.Vibration,
            synonyms = listOf("haptics", "vibrate", "tactile", "feedback", "buzz")
        ),
        SettingsSearchEntry(
            id = "show_mic",
            title = "Show Microphone in Search Bar",
            subtitle = "Display the Voice Search Microphone Inside the Overlay Bar.",
            section = "Appearance",
            route = Route.Appearance,
            icon = Symbols.Outlined.Mic,
            synonyms = listOf("voice", "mic", "microphone", "dictation")
        ),
        SettingsSearchEntry(
            id = "drifting_stars",
            title = "Drifting Stars",
            subtitle = "Subtle Ambient Starfield Animation Behind Search Results.",
            section = "Appearance",
            route = Route.Appearance,
            icon = Symbols.Outlined.AutoAwesome,
            synonyms = listOf("stars", "sparkles", "ambient", "animation", "effects"),
            highlightKey = "Drifting Stars on Search Overlay Page"
        ),
        SettingsSearchEntry(
            id = "material_morph",
            title = "Material Morph",
            subtitle = "Choose the Background Shape Morphing Animation Behind the Overlay.",
            section = "Appearance",
            route = Route.Appearance,
            icon = Symbols.Outlined.Animation,
            synonyms = listOf("morph", "motion", "animation", "halftone", "shader", "shapes"),
            highlightKey = "Enable Material Morph Animation"
        ),
        SettingsSearchEntry(
            id = "show_wallpaper",
            title = "Show Wallpaper",
            subtitle = "Let Your Home Screen Wallpaper Show Behind the Search Page.",
            section = "Appearance",
            route = Route.Appearance,
            icon = Symbols.Outlined.Wallpaper,
            synonyms = listOf("background", "blur", "transparency", "dim", "wallpaper")
        ),
        SettingsSearchEntry(
            id = "background_blur",
            title = "Background Blur and Opacity",
            subtitle = "Adjust Wallpaper Blur Strength, Overlay Dim and Pill Opacity.",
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
            subtitle = "Choose Which Sources Appear in Search Results.",
            section = "Search Sources",
            route = Route.SearchSources,
            icon = Symbols.Outlined.SavedSearch,
            synonyms = listOf("sources", "categories", "apps", "web", "contacts", "files", "calculator")
        ),
        SettingsSearchEntry(
            id = "calculator",
            title = "Calculator and Unit Conversions",
            subtitle = "Evaluate Math Expressions, Currency and Unit Conversions Inline.",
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
            subtitle = "Quick App Panel, Search Pills, Hidden Apps and Priority.",
            section = "Search Sources › Apps",
            route = Route.AppSearch,
            icon = Symbols.Outlined.Apps,
            synonyms = listOf("applications", "installed apps", "launcher", "drawer", "priority")
        ),
        SettingsSearchEntry(
            id = "quick_app_panel",
            title = "Quick App Panel",
            subtitle = "Your Chosen Apps Shown Before You Type.",
            section = "Search Sources › Apps",
            route = Route.AppSearch,
            icon = Symbols.Outlined.Apps,
            synonyms = listOf("favorites", "dock", "pinned apps", "recent apps", "quick apps")
        ),
        SettingsSearchEntry(
            id = "context_aware_quick_apps",
            title = "Context-Aware Quick Apps",
            subtitle = "Fill the Quick App Panel with Your Most Recently Used Apps.",
            section = "Search Sources › Apps",
            route = Route.AppSearch,
            icon = Symbols.Outlined.Insights,
            synonyms = listOf("smart apps", "predictions", "context", "routine", "recent", "quick panel")
        ),
        SettingsSearchEntry(
            id = "max_quick_panel_apps",
            title = "Max Quick Panel Apps",
            subtitle = "Choose How Many Apps Appear in the Quick App Panel.",
            section = "Search Sources › Apps",
            route = Route.AppSearch,
            icon = Symbols.Outlined.Tune,
            synonyms = listOf("count", "limit", "columns", "rows", "quick panel")
        ),
        SettingsSearchEntry(
            id = "hidden_apps",
            title = "Manage Hidden Apps",
            subtitle = "Hide Selected Apps from Search Results Behind Screen Lock.",
            section = "Search Sources › Apps",
            route = Route.ManageHiddenApps,
            icon = Symbols.Outlined.VisibilityOff,
            synonyms = listOf("hide", "private", "biometric", "lock", "exclude apps")
        ),
        SettingsSearchEntry(
            id = "fuzzy_search",
            title = "Fuzzy Search",
            subtitle = "Match Close Typo Spellings When Searching Your Apps.",
            section = "Search Sources › Apps",
            route = Route.AppSearch,
            icon = Symbols.Outlined.Spellcheck,
            synonyms = listOf("fuzzy", "typos", "spelling", "typo", "approximate", "apps"),
            highlightKey = "Fuzzy Search"
        ),
        SettingsSearchEntry(
            id = "search_pills",
            title = "Search Pills",
            subtitle = "Choose Apps and Profiles Shown in Your Quick App Panel.",
            section = "Search Sources › Apps",
            route = Route.SearchPills,
            icon = Symbols.Outlined.AppShortcut,
            synonyms = listOf("chips", "shortcuts", "pills", "quick actions", "profiles")
        ),

        // Web Search and AI
        SettingsSearchEntry(
            id = "web_search",
            title = "Web Search",
            subtitle = "Search Engine, Suggestions, History and Quick Shortcuts.",
            section = "Search Sources › Web",
            route = Route.WebSearch,
            icon = Symbols.Outlined.TravelExplore,
            synonyms = listOf("google", "duckduckgo", "bing", "tor", "browser", "search engine", "url", "priority")
        ),
        SettingsSearchEntry(
            id = "search_engine",
            title = "Search Engine",
            subtitle = "Pick Google, DuckDuckGo, Bing, Tor or a Custom Search URL.",
            section = "Search Sources › Web",
            route = Route.WebSearch,
            icon = Symbols.Outlined.TravelExplore,
            synonyms = listOf("google", "duckduckgo", "ddg", "bing", "brave", "kagi", "custom url", "provider")
        ),
        SettingsSearchEntry(
            id = "web_suggestions",
            title = "Web Suggestions and History",
            subtitle = "Show Live Web Suggestions, Recent Searches and Browser History.",
            section = "Search Sources › Web",
            route = Route.WebSearch,
            icon = Symbols.Outlined.History,
            synonyms = listOf("history", "recent searches", "autocomplete", "suggestions", "browser history", "google activity"),
            highlightKey = "Web Suggestions"
        ),
        SettingsSearchEntry(
            id = "clear_search_history",
            title = "Clear Search History",
            subtitle = "Delete the Searches Kept on This Phone.",
            section = "Search Sources › Web",
            route = Route.WebSearch,
            icon = Symbols.Outlined.Delete,
            synonyms = listOf("delete history", "erase", "remove searches", "privacy", "recent searches"),
            highlightKey = "Clear Search History"
        ),
        SettingsSearchEntry(
            id = "quick_web_shortcuts",
            title = "Quick Web Shortcuts",
            subtitle = "Type Bang Prefixes Like !w or !yt to Search Sites Directly.",
            section = "Search Sources › Web",
            route = Route.WebSearch,
            icon = Symbols.Filled.Bolt,
            synonyms = listOf("bangs", "shortcuts", "custom bangs", "prefixes", "youtube", "wikipedia"),
            highlightKey = "Enable Quick Web Shortcuts"
        ),
        SettingsSearchEntry(
            id = "ai_answers",
            title = "AI Answers",
            subtitle = "Use Your Own Claude, OpenAI or Gemini API Key, or Phone AI if Available.",
            section = "Search Sources › Web",
            route = Route.AiAnswers,
            icon = Symbols.Outlined.AutoAwesome,
            synonyms = listOf("gemini", "openai", "claude", "llm", "api key", "ai", "assistant", "chat", "gemini nano", "on device", "on this phone", "web lookup", "follow up")
        ),

        // Contacts and Files
        SettingsSearchEntry(
            id = "contact_search",
            title = "Contact Search",
            subtitle = "Search Phone Contacts, Direct Call and Priority.",
            section = "Search Sources › Contacts",
            route = Route.ContactSearch,
            icon = Symbols.Outlined.Contacts,
            synonyms = listOf("people", "phonebook", "call", "direct call", "sms", "whatsapp", "contacts permission", "share with assistants")
        ),
        SettingsSearchEntry(
            id = "contact_share_with_assistants",
            title = "Share Contacts with Assistants",
            subtitle = "Let Digital Assistants Search Your Contacts Through App Functions.",
            section = "Search Sources › Contacts",
            route = Route.ContactSearch,
            icon = Symbols.Outlined.Contacts,
            synonyms = listOf("share with assistants", "app functions", "assistants", "gemini", "contacts"),
            highlightKey = "Share with Assistants"
        ),
        SettingsSearchEntry(
            id = "file_search",
            title = "File Search",
            subtitle = "Search Folders, Documents, Photos, Videos and Excluded Subfolders.",
            section = "Search Sources › Files",
            route = Route.FileSearch,
            icon = Symbols.Outlined.Folder,
            synonyms = listOf("documents", "pdf", "downloads", "photos", "videos", "storage", "folders", "exclude", "open files with", "thumbnails", "share with assistants")
        ),
        SettingsSearchEntry(
            id = "file_image_text",
            title = "Search Text in Images",
            subtitle = "Find Screenshots and Photos by the Words in Them.",
            section = "Search Sources › Files",
            route = Route.FileSearch,
            icon = Symbols.Filled.ImageSearch,
            synonyms = listOf("ocr", "screenshot text", "read text", "photo text", "text recognition", "words in pictures")
        ),
        SettingsSearchEntry(
            id = "file_share_with_assistants",
            title = "Share Files with Assistants",
            subtitle = "Let Digital Assistants Search Your Chosen Folders Through App Functions.",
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
            subtitle = "Layout, Overlay, Discover, Keyboard, Voice and At a Glance.",
            section = "Search Behavior",
            route = Route.SearchBehavior,
            icon = Symbols.Outlined.Tune,
            synonyms = listOf("behavior", "layout", "keyboard", "voice", "at a glance", "overlay", "clipboard")
        ),
        SettingsSearchEntry(
            id = "bottom_search_bar",
            title = "Bottom Search Bar",
            subtitle = "Move the Search Bar and Results to the Bottom for One-Handed Reach.",
            section = "Search Behavior",
            route = Route.SearchBehavior,
            icon = Symbols.Outlined.VerticalAlignBottom,
            synonyms = listOf("one handed", "bottom", "thumb", "reach", "reverse results")
        ),
        SettingsSearchEntry(
            id = "bottom_search_results",
            title = "Bottom Search Results",
            subtitle = "Order Matching Results Closest to the Bottom Search Bar.",
            section = "Search Behavior",
            route = Route.SearchBehavior,
            icon = Symbols.Outlined.AlignVerticalBottom,
            synonyms = listOf("bottom results", "reverse", "one handed")
        ),
        SettingsSearchEntry(
            id = "keyboard_settings",
            title = "Show Keyboard When Search Opens",
            subtitle = "Raise the Keyboard Immediately When Opening Search.",
            section = "Search Behavior",
            route = Route.SearchBehavior,
            icon = Symbols.Outlined.Keyboard,
            synonyms = listOf("ime", "typing", "autofocus", "keyboard", "gboard", "open keyboard automatically"),
            highlightKey = "Show Keyboard When Search Opens"
        ),
        SettingsSearchEntry(
            id = "smart_clipboard",
            title = "Smart Clipboard Suggestions",
            subtitle = "Suggest Actions for Copied Links, Numbers, Math, Colors or Images.",
            section = "Search Behavior",
            route = Route.SearchBehavior,
            icon = Symbols.Outlined.ContentPaste,
            synonyms = listOf("clipboard", "paste", "smart clipboard"),
            highlightKey = "Smart Clipboard Suggestions"
        ),
        SettingsSearchEntry(
            id = "recall_dismissed_notifications",
            title = "Recall Dismissed Notifications",
            subtitle = "Keep Dismissed Notifications Searchable in Memory for 24 Hours.",
            section = "Search Behavior",
            route = Route.SearchBehavior,
            icon = Symbols.Outlined.History,
            synonyms = listOf("dismissed", "recall", "notification history", "notifications", "24 hours"),
            highlightKey = "Recall Dismissed Notifications"
        ),
        SettingsSearchEntry(
            id = "at_a_glance",
            title = "At a Glance",
            subtitle = "Calendar, Alarms, Timer, Media and Clock on the Search Page.",
            section = "Search Behavior",
            route = Route.SearchBehavior,
            icon = Symbols.Outlined.Today,
            synonyms = listOf("weather", "calendar", "events", "clock", "media", "smartspace", "timer", "alarm")
        ),
        SettingsSearchEntry(
            id = "enable_search_overlay",
            title = "Enable Search Overlay Page",
            subtitle = "Open the In-App Search Page When Launching Search.",
            section = "Search Behavior › Overlay",
            route = Route.SearchBehavior,
            icon = Symbols.Outlined.Layers,
            synonyms = listOf("overlay", "search page", "redirect", "launcher search")
        ),
        SettingsSearchEntry(
            id = "back_swipe_overlay",
            title = "Back Swipe to Enter Search Overlay Page",
            subtitle = "Return to the Search Overlay When Swiping Back from Settings.",
            section = "Search Behavior › Overlay",
            route = Route.SearchBehavior,
            icon = Symbols.Outlined.Layers,
            synonyms = listOf("back gesture", "back swipe", "navigation", "overlay")
        ),
        SettingsSearchEntry(
            id = "discover_overlay",
            title = "Discover Overlay",
            subtitle = "Open Discover for Weather, Calendar, Quick Controls and Custom Cards.",
            section = "Search Behavior › Discover",
            route = Route.SearchBehavior,
            icon = Symbols.Outlined.Today,
            synonyms = listOf("today", "cards", "weather", "calendar", "quick controls", "widgets", "minus one", "discover")
        ),

        SettingsSearchEntry(
            id = "assistant_voice",
            title = "Start Assistant with Voice",
            subtitle = "The Assistant Gesture Opens Search with the Microphone On.",
            section = "Search Behavior › Voice",
            route = Route.SearchBehavior,
            icon = Symbols.Outlined.Keyboard,
            synonyms = listOf("assistant", "voice", "microphone", "gesture"),
            highlightKey = "Start Assistant with Voice"
        ),
        SettingsSearchEntry(
            id = "enter_first_app",
            title = "Enter Opens the First App",
            subtitle = "With No Best Match, Open the First App Instead of the Web.",
            section = "Search Behavior › Keyboard",
            route = Route.SearchBehavior,
            icon = Symbols.Outlined.Keyboard,
            synonyms = listOf("enter key", "quick launch", "open app", "keyboard"),
            highlightKey = "Enter Opens the First App"
        ),
        SettingsSearchEntry(
            id = "glance_timers",
            title = "Timers and Stopwatches",
            subtitle = "Show Running Timers and Stopwatches.",
            section = "Search Behavior › At a Glance",
            route = Route.SearchBehavior,
            icon = Symbols.Outlined.Today,
            synonyms = listOf("timer", "stopwatch"),
            highlightKey = "Timers and Stopwatches"
        ),
        SettingsSearchEntry(
            id = "glance_alarm",
            title = "Next Alarm",
            subtitle = "Show Your Next Alarm Within 12 Hours.",
            section = "Search Behavior › At a Glance",
            route = Route.SearchBehavior,
            icon = Symbols.Outlined.Today,
            synonyms = listOf("alarm", "clock"),
            highlightKey = "Next Alarm"
        ),
        SettingsSearchEntry(
            id = "glance_media",
            title = "Media Controls",
            subtitle = "Play, Pause and Skip What's Playing.",
            section = "Search Behavior › At a Glance",
            route = Route.SearchBehavior,
            icon = Symbols.Outlined.Today,
            synonyms = listOf("music", "media", "playing"),
            highlightKey = "Media Controls"
        ),
        SettingsSearchEntry(
            id = "glance_calendar",
            title = "Calendar Events",
            subtitle = "Show Your Calendar Events for the Next 24 Hours.",
            section = "Search Behavior › At a Glance",
            route = Route.SearchBehavior,
            icon = Symbols.Outlined.Today,
            synonyms = listOf("calendar", "events", "schedule"),
            highlightKey = "Calendar Events"
        ),
        SettingsSearchEntry(
            id = "glance_birthdays",
            title = "Birthdays",
            subtitle = "Show Contacts' Birthdays This Week.",
            section = "Search Behavior › At a Glance",
            route = Route.SearchBehavior,
            icon = Symbols.Outlined.Today,
            synonyms = listOf("birthday", "contacts"),
            highlightKey = "Birthdays"
        ),
        SettingsSearchEntry(
            id = "glance_clock",
            title = "Show Clock",
            subtitle = "Show a Clock in the Corner of At a Glance.",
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
            subtitle = "Colors, Transparency, Icons, Doodles, Shortcuts and Profiles.",
            section = "Widget",
            route = Route.WidgetCustomization,
            icon = Symbols.Outlined.Widgets,
            synonyms = listOf("search bar widget", "home screen widget", "doodles", "transparency", "profiles", "setup code", "shortcuts")
        ),
        SettingsSearchEntry(
            id = "widget_doodles",
            title = "Widget Doodles and Action Icon",
            subtitle = "Show Seasonal Doodles and Pick the Circle Action Icon on Your Widget.",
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
            subtitle = "Quick Settings Tile, Home Shortcut, Notification and Floating Button.",
            section = "Launch Portal",
            route = Route.LaunchPortal,
            icon = Symbols.Outlined.RocketLaunch,
            synonyms = listOf("tile", "floating button", "bubble", "notification shortcut", "assist", "corner swipe", "gemini")
        ),

        // Backup and Security
        SettingsSearchEntry(
            id = "encrypted_backup",
            title = "Encrypted Backup",
            subtitle = "Export, Restore, Passkey Protection and Weekly Automatic Backups.",
            section = "Backup and Security",
            route = Route.BackupRestore,
            icon = Symbols.Outlined.Security,
            synonyms = listOf("backup", "restore", "export", "import", "passkey", "passphrase", "auto backup", "automatic backups", "encryption", "zip")
        ),
        SettingsSearchEntry(
            id = "device_health_diagnostics",
            title = "Device Health and Diagnostics",
            subtitle = "Battery Telemetry, Charging Rate, RAM Usage and Internal Storage.",
            section = "Device Health and Security",
            route = Route.DeviceHealth(initialTab = 0),
            icon = Symbols.Outlined.Memory,
            synonyms = listOf("battery", "ram", "memory", "storage", "diagnostics", "watts", "temperature", "cycles", "health", "zram")
        ),
        SettingsSearchEntry(
            id = "hardware_security",
            title = "Hardware Security and Attestation",
            subtitle = "StrongBox / Titan M Key Attestation, Security Posture and Patch Level.",
            section = "Device Health and Security",
            route = Route.DeviceHealth(initialTab = 1),
            icon = Symbols.Outlined.VerifiedUser,
            synonyms = listOf("strongbox", "titan", "tee", "keystore", "attestation", "posture", "advanced protection", "security patch")
        ),

        // Setup
        SettingsSearchEntry(
            id = "setup_checklist",
            title = "Finish Setting Up",
            subtitle = "Search Bar Widget, Contacts, Notifications, Files and Home Screen Search Bar.",
            section = "Setup",
            route = Route.Setup,
            icon = Symbols.Outlined.Checklist,
            synonyms = listOf("setup", "set up", "onboarding", "permissions", "default search", "checklist")
        ),

        // Debug (only shown when Debug Mode is unlocked)
        SettingsSearchEntry(
            id = "debug_menu",
            title = "Debug Tools",
            subtitle = "Tutorial Flags, Holiday Doodles, Latency Simulation and Performance HUD.",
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
