package com.pixel.intelligentsearch.core.search

/**
 * Intelligent Search's own settings pages, searchable beside Android's ([AndroidSettingsCatalog]): typing "theme",
 * "hidden apps" or "backup" offers the page that changes it. Each page carries its route key
 * ([com.pixel.intelligentsearch.core.navigation.Route.fromKey]) instead of a Settings action, and opens in the app's
 * own settings rather than the phone's. Keywords avoid app names ("contacts", "files"): those are the apps'.
 */
object AppSettingsCatalog {

    /** The id prefix that marks a result as one of these pages, so a pinned one finds its way back. */
    const val ID_PREFIX = "app_page:"

    private fun page(route: String, title: String, iconType: String, vararg keywords: String) =
        AndroidSettingsCatalog.Page(ID_PREFIX + route, title, action = "", iconType = iconType, keywords = keywords.toList(), appRoute = route)

    val pages: List<AndroidSettingsCatalog.Page> = listOf(
        page("appearance", "Appearance", "is_appearance",
            "app theme", "theme", "wallpaper", "background blur", "transparency", "pill opacity", "vibration",
            "haptics", "matrix animation", "drifting stars", "stars", "morph animation", "microphone button", "temperature", "fahrenheit",
            "celsius"),
        page("search_sources", "Results", "is_sources",
            "sources", "what to search", "app search", "contact search", "direct call", "quick app panel", "result order"),
        page("search_behavior", "Search page", "is_behavior",
            "keyboard", "bottom search bar", "clipboard suggestions", "enter key"),
        page("discover", "Discover", "is_discover",
            "discover", "discover overlay", "at a glance", "calendar events", "word of the day"),
        page("widget", "Widget customization", "is_widget",
            "widget", "widgets", "search bar widget", "color studio", "widget shortcuts", "g icon", "doodles", "doodle"),
        page("launch_portal", "Widget and shortcuts", "is_launch",
            "quick settings tile", "search tile", "home screen shortcut", "floating button", "notification shortcut"),
        page("search_pills", "Quick panel apps", "is_pills",
            "search pills", "application search", "quick app panel", "add applications", "quick launch", "app pills"),
        page("manage_hidden_apps", "Manage hidden apps", "is_hidden",
            "hidden apps", "hide apps", "hide an app", "unhide apps"),
        page("web_search", "Web and AI Answers", "is_web",
            "search engine", "web suggestions", "quick web shortcuts", "bangs", "custom search engine", "tor"),
        page("file_search", "Files", "is_files",
            "search folders", "photos and videos", "documents"),
        page("custom_icons", "Custom icons", "is_icons",
            "icon pack", "icon packs", "icons"),
        page("backup_restore", "Backup", "is_backup",
            "backup", "restore", "export settings", "import settings", "passkey", "passphrase"),
        page("ai_answers", "AI Answers", "is_ai",
            "ai", "api key", "claude", "chatgpt", "gemini", "openai"),
        page("about", "Health and about", "is_about",
            "device health", "send feedback", "contact developer"),
        page("setup", "Finish setting up", "is_setup",
            "setup", "set up", "permissions"),
        // The tabs beside Settings: their keys open the main page on that tab (SettingsActivity).
        page("gallery", "Gallery", "is_gallery",
            "gallery", "looks", "look", "swatch", "swatch cards"),
        page("wellbeing", "Wellbeing", "is_wellbeing",
            "wellbeing", "screen time history", "unlocks", "app usage"),
    )
}
