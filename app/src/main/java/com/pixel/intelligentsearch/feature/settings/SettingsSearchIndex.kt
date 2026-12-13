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
 * In-app index of setting titles, subtitles, and user-facing synonyms across all settings routes.
 */
internal object SettingsSearchIndex {

    val allEntries: List<SettingsSearchEntry> = listOf(
        // Appearance
        SettingsSearchEntry(
            id = "appearance_root",
            title = "Appearance",
            subtitle = "Theme, Custom Icons, Visual Effects and Wallpaper.",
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
            subtitle = "Expressive Shape Morphing Transitions in the Search Overlay.",
            section = "Appearance",
            route = Route.Appearance,
            icon = Symbols.Outlined.Animation,
            synonyms = listOf("morph", "motion", "animation", "halftone", "shader"),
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
            title = "Background Blur & Opacity",
            subtitle = "Adjust Wallpaper Blur Strength and Overlay Opacity.",
            section = "Appearance",
            route = Route.Appearance,
            icon = Symbols.Outlined.BlurOn,
            synonyms = listOf("blur", "opacity", "dim", "frosted", "glass", "transparency"),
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
            title = "Calculator & Unit Conversions",
            subtitle = "Evaluate Math Expressions and Currency/Unit Conversions Inline.",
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
            section = "Search Sources • Apps",
            route = Route.AppSearch,
            icon = Symbols.Outlined.Apps,
            synonyms = listOf("applications", "installed apps", "launcher", "drawer")
        ),
        SettingsSearchEntry(
            id = "quick_app_panel",
            title = "Quick App Panel",
            subtitle = "Pinned and Frequently Used Apps Shown Before You Type.",
            section = "Search Sources • Apps",
            route = Route.AppSearch,
            icon = Symbols.Outlined.Apps,
            synonyms = listOf("favorites", "dock", "pinned apps", "recent apps", "quick apps")
        ),
        SettingsSearchEntry(
            id = "context_aware_quick_apps",
            title = "Context-Aware Quick Apps",
            subtitle = "Adapt Quick App Panel Suggestions to Time of Day and Usage.",
            section = "Search Sources • Apps",
            route = Route.AppSearch,
            icon = Symbols.Outlined.Psychology,
            synonyms = listOf("smart apps", "predictions", "context", "routine", "quick panel")
        ),
        SettingsSearchEntry(
            id = "max_quick_panel_apps",
            title = "Max Quick Panel Apps",
            subtitle = "Choose How Many Apps Appear in the Quick App Panel.",
            section = "Search Sources • Apps",
            route = Route.AppSearch,
            icon = Symbols.Outlined.Tune,
            synonyms = listOf("count", "limit", "columns", "rows", "quick panel")
        ),
        SettingsSearchEntry(
            id = "hidden_apps",
            title = "Manage Hidden Apps",
            subtitle = "Hide Selected Apps from Search Results Behind Screen Lock.",
            section = "Search Sources • Apps",
            route = Route.ManageHiddenApps,
            icon = Symbols.Outlined.VisibilityOff,
            synonyms = listOf("hide", "private", "biometric", "lock", "exclude apps")
        ),
        SettingsSearchEntry(
            id = "search_pills",
            title = "Search Pills",
            subtitle = "Customize Quick Action Chips and Profiles on the Search Page.",
            section = "Search Sources • Apps",
            route = Route.SearchPills,
            icon = Symbols.Outlined.AppShortcut,
            synonyms = listOf("chips", "shortcuts", "pills", "quick actions")
        ),

        // Web Search & AI
        SettingsSearchEntry(
            id = "web_search",
            title = "Web Search",
            subtitle = "Search Engine, Suggestions, Trending Queries and Quick Shortcuts.",
            section = "Search Sources • Web",
            route = Route.WebSearch,
            icon = Symbols.Outlined.TravelExplore,
            synonyms = listOf("google", "duckduckgo", "bing", "tor", "browser", "search engine", "url")
        ),
        SettingsSearchEntry(
            id = "search_engine",
            title = "Search Engine",
            subtitle = "Pick Google, DuckDuckGo, Bing, Tor or a Custom Search URL.",
            section = "Search Sources • Web",
            route = Route.WebSearch,
            icon = Symbols.Outlined.TravelExplore,
            synonyms = listOf("google", "duckduckgo", "ddg", "bing", "brave", "kagi", "custom url", "provider")
        ),
        SettingsSearchEntry(
            id = "ai_answers",
            title = "AI Answers",
            subtitle = "Configure Gemini or Custom OpenAI-Compatible API Keys and Models.",
            section = "Search Sources • Web",
            route = Route.AiAnswers,
            icon = Symbols.Outlined.AutoAwesome,
            synonyms = listOf("gemini", "openai", "claude", "llm", "api key", "ai", "assistant", "chat")
        ),

        // Contacts & Files
        SettingsSearchEntry(
            id = "contact_search",
            title = "Contact Search",
            subtitle = "Search Phone Contacts, Quick Call/Message Actions and Priority.",
            section = "Search Sources • Contacts",
            route = Route.ContactSearch,
            icon = Symbols.Outlined.Contacts,
            synonyms = listOf("people", "phonebook", "call", "sms", "whatsapp", "contacts permission")
        ),
        SettingsSearchEntry(
            id = "file_search",
            title = "File Search",
            subtitle = "Search Folders, Documents, Photos, Videos and Excluded Subfolders.",
            section = "Search Sources • Files",
            route = Route.FileSearch,
            icon = Symbols.Outlined.Folder,
            synonyms = listOf("documents", "pdf", "downloads", "photos", "videos", "storage", "folders", "exclude")
        ),

        // Search Behavior (including re-homed Overlay, Discover, Temperature, Vibration)
        SettingsSearchEntry(
            id = "search_behavior_root",
            title = "Search Behavior",
            subtitle = "Layout, Keyboard, Voice, Overlay Navigation, Discover and Haptics.",
            section = "Search Behavior",
            route = Route.SearchBehavior,
            icon = Symbols.Outlined.Tune,
            synonyms = listOf("behavior", "layout", "keyboard", "voice", "at a glance", "overlay")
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
            title = "Open Keyboard Automatically",
            subtitle = "Raise the Keyboard Immediately When Opening Search.",
            section = "Search Behavior",
            route = Route.SearchBehavior,
            icon = Symbols.Outlined.Keyboard,
            synonyms = listOf("ime", "typing", "autofocus", "keyboard", "gboard")
        ),
        SettingsSearchEntry(
            id = "at_a_glance",
            title = "At a Glance",
            subtitle = "Calendar, Weather, Alarms, Timer and Media Cards on the Search Page.",
            section = "Search Behavior",
            route = Route.SearchBehavior,
            icon = Symbols.Outlined.Today,
            synonyms = listOf("weather", "calendar", "events", "clock", "media", "smartspace")
        ),
        SettingsSearchEntry(
            id = "enable_search_overlay",
            title = "Enable Search Overlay Page",
            subtitle = "Open the In-App Search Page When Launching Search.",
            section = "Search Behavior • Overlay",
            route = Route.SearchBehavior,
            icon = Symbols.Outlined.Layers,
            synonyms = listOf("overlay", "search page", "redirect", "launcher search")
        ),
        SettingsSearchEntry(
            id = "back_swipe_overlay",
            title = "Back Swipe to Enter Search Overlay Page",
            subtitle = "Return to the Search Overlay When Swiping Back from Settings.",
            section = "Search Behavior • Overlay",
            route = Route.SearchBehavior,
            icon = Symbols.Outlined.Layers,
            synonyms = listOf("back gesture", "back swipe", "navigation", "overlay")
        ),
        SettingsSearchEntry(
            id = "temperature_unit",
            title = "Temperature",
            subtitle = "Switch Weather Display Between Fahrenheit and Celsius.",
            section = "Search Behavior • Overlay",
            route = Route.SearchBehavior,
            icon = Symbols.Outlined.Thermostat,
            synonyms = listOf("celsius", "fahrenheit", "weather", "degrees", "units")
        ),
        SettingsSearchEntry(
            id = "system_vibration",
            title = "System Vibration",
            subtitle = "Enable Haptic Feedback Across Taps, Sliders and Searches.",
            section = "Search Behavior • Overlay",
            route = Route.SearchBehavior,
            icon = Symbols.Outlined.Vibration,
            synonyms = listOf("haptics", "vibrate", "tactile", "feedback", "buzz")
        ),
        SettingsSearchEntry(
            id = "discover_overlay",
            title = "Discover Overlay",
            subtitle = "Swipe Right for Today's Weather, Calendar, Quick Controls and Cards.",
            section = "Search Behavior • Discover",
            route = Route.SearchBehavior,
            icon = Symbols.Outlined.Today,
            synonyms = listOf("today", "cards", "weather", "calendar", "quick controls", "widgets", "minus one", "discover")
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

        // Backup & Security
        SettingsSearchEntry(
            id = "encrypted_backup",
            title = "Encrypted Backup",
            subtitle = "Export, Restore, Passkey Protection and Weekly Automatic Backups.",
            section = "Backup & Security",
            route = Route.BackupRestore,
            icon = Symbols.Outlined.Security,
            synonyms = listOf("backup", "restore", "export", "import", "passkey", "passphrase", "auto backup", "encryption", "zip")
        ),
        SettingsSearchEntry(
            id = "device_health_diagnostics",
            title = "Device Health & Diagnostics",
            subtitle = "Live Battery Telemetry, Charging Rate, Memory Pressure and RAM Usage.",
            section = "Device Health & Security",
            route = Route.DeviceHealth(initialTab = 0),
            icon = Symbols.Outlined.Memory,
            synonyms = listOf("battery", "ram", "memory", "diagnostics", "watts", "temperature", "cycles", "health", "zram")
        ),
        SettingsSearchEntry(
            id = "hardware_security",
            title = "Hardware Security & Attestation",
            subtitle = "StrongBox / Titan M Key Attestation, Security Posture and Patch Level.",
            section = "Device Health & Security",
            route = Route.DeviceHealth(initialTab = 1),
            icon = Symbols.Outlined.VerifiedUser,
            synonyms = listOf("strongbox", "titan", "tee", "keystore", "attestation", "posture", "advanced protection", "security patch")
        ),

        // Setup & Tutorial
        SettingsSearchEntry(
            id = "setup_checklist",
            title = "Setup Checklist & Tutorial",
            subtitle = "Permissions, Default Search Engine Setup and App Tour Replay.",
            section = "Setup & Help",
            route = Route.Setup,
            icon = Symbols.Outlined.Checklist,
            synonyms = listOf("onboarding", "tutorial", "tour", "permissions", "default search", "adb", "checklist", "guide")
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

    /**
     * Filters and ranks settings entries matching every whitespace-separated token in [query].
     * Returns an empty list for blank queries.
     */
    fun search(query: String, includeDebug: Boolean = false): List<SettingsSearchEntry> {
        val trimmed = query.trim().lowercase(java.util.Locale.ROOT)
        if (trimmed.isEmpty()) return emptyList()
        val tokens = trimmed.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return emptyList()

        return allEntries
            .asSequence()
            .filter { !it.requiresDebug || includeDebug }
            .mapNotNull { entry ->
                val titleLower = entry.title.lowercase(java.util.Locale.ROOT)
                val subtitleLower = entry.subtitle.lowercase(java.util.Locale.ROOT)
                val sectionLower = entry.section.lowercase(java.util.Locale.ROOT)
                val synonymsLower = entry.synonyms.map { it.lowercase(java.util.Locale.ROOT) }

                var totalScore = 0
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
                    if (tokenScore == 0) return@mapNotNull null
                    totalScore += tokenScore
                }
                if (titleLower.startsWith(trimmed)) totalScore += 60
                else if (titleLower.contains(trimmed)) totalScore += 30
                entry to totalScore
            }
            .sortedWith(compareByDescending<Pair<SettingsSearchEntry, Int>> { it.second }.thenBy { it.first.title })
            .map { it.first }
            .toList()
    }
}
