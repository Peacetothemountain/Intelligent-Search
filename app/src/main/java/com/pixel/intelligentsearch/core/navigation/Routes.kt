package com.pixel.intelligentsearch.core.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
sealed class Route(val key: String) : NavKey {
    @Serializable @SerialName("main") data object Main : Route("main")
    @Serializable @SerialName("appearance") data object Appearance : Route("appearance")
    @Serializable @SerialName("search_sources") data object SearchSources : Route("search_sources")
    @Serializable @SerialName("search_behavior") data object SearchBehavior : Route("search_behavior")
    @Serializable @SerialName("launch_portal") data object LaunchPortal : Route("launch_portal")
    @Serializable @SerialName("app_search") data object AppSearch : Route("app_search")
    @Serializable @SerialName("search_pills") data object SearchPills : Route("search_pills")
    @Serializable @SerialName("web_search") data object WebSearch : Route("web_search")
    @Serializable @SerialName("contact_search") data object ContactSearch : Route("contact_search")
    @Serializable @SerialName("file_search") data object FileSearch : Route("file_search")
    @Serializable @SerialName("widget_customization") data object WidgetCustomization : Route("widget_customization")
    @Serializable @SerialName("manage_hidden_apps") data object ManageHiddenApps : Route("manage_hidden_apps")
    @Serializable @SerialName("custom_icons") data object CustomIcons : Route("custom_icons")
    @Serializable @SerialName("debug") data object Debug : Route("debug")
    @Serializable @SerialName("backup_restore") data object BackupRestore : Route("backup_restore")
    @Serializable @SerialName("setup") data object Setup : Route("setup")
    @Serializable @SerialName("ai_answers") data object AiAnswers : Route("ai_answers")

    companion object {
        fun fromKey(key: String?): Route = when (key?.lowercase()?.trim()) {
            "main" -> Main
            "appearance" -> Appearance
            "search_sources" -> SearchSources
            "search_behavior" -> SearchBehavior
            "launch_portal" -> LaunchPortal
            "app_search" -> AppSearch
            "search_pills" -> SearchPills
            "web_search" -> WebSearch
            "contact_search" -> ContactSearch
            "file_search" -> FileSearch
            "widget", "widget_customization" -> WidgetCustomization
            "manage_hidden_apps" -> ManageHiddenApps
            "custom_icons" -> CustomIcons
            "backup_restore" -> BackupRestore
            "setup" -> Setup
            "ai_answers" -> AiAnswers
            "debug" -> Debug
            else -> Main
        }
    }
}
