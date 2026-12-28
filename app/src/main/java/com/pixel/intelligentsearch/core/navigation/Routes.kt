package com.pixel.intelligentsearch.core.navigation

import androidx.compose.runtime.Immutable
import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Immutable
@Serializable
sealed class Route : NavKey {
    abstract val key: String

    @Serializable @SerialName("main") data object Main : Route() { override val key: String get() = "main" }
    @Serializable @SerialName("appearance") data object Appearance : Route() { override val key: String get() = "appearance" }
    @Serializable @SerialName("search_sources") data object SearchSources : Route() { override val key: String get() = "search_sources" }
    @Serializable @SerialName("search_behavior") data object SearchBehavior : Route() { override val key: String get() = "search_behavior" }
    @Serializable @SerialName("discover") data object Discover : Route() { override val key: String get() = "discover" }
    @Serializable @SerialName("about") data object About : Route() { override val key: String get() = "about" }
    @Serializable @SerialName("launch_portal") data object LaunchPortal : Route() { override val key: String get() = "launch_portal" }
    @Serializable @SerialName("app_search") data object AppSearch : Route() { override val key: String get() = "app_search" }
    @Serializable @SerialName("search_pills") data object SearchPills : Route() { override val key: String get() = "search_pills" }
    @Serializable @SerialName("web_search") data object WebSearch : Route() { override val key: String get() = "web_search" }
    @Serializable @SerialName("contact_search") data object ContactSearch : Route() { override val key: String get() = "contact_search" }
    @Serializable @SerialName("file_search") data object FileSearch : Route() { override val key: String get() = "file_search" }
    @Serializable @SerialName("widget_customization") data object WidgetCustomization : Route() { override val key: String get() = "widget_customization" }
    @Serializable @SerialName("manage_hidden_apps") data object ManageHiddenApps : Route() { override val key: String get() = "manage_hidden_apps" }
    @Serializable @SerialName("custom_icons") data object CustomIcons : Route() { override val key: String get() = "custom_icons" }
    @Serializable @SerialName("debug") data object Debug : Route() { override val key: String get() = "debug" }
    @Serializable @SerialName("backup_restore") data object BackupRestore : Route() { override val key: String get() = "backup_restore" }
    @Serializable @SerialName("setup") data object Setup : Route() { override val key: String get() = "setup" }
    @Serializable @SerialName("ai_answers") data object AiAnswers : Route() { override val key: String get() = "ai_answers" }
    @Serializable @SerialName("device_health") data class DeviceHealth(val initialTab: Int = 0) : Route() {
        override val key: String get() = if (initialTab == 0) "device_health" else "device_health:${initialTab.coerceIn(0, 1)}"
    }

    companion object {
        fun fromKey(key: String?): Route {
            val normalized = key?.lowercase()?.trim() ?: return Main
            if (normalized.startsWith("device_health:")) {
                val tab = normalized.removePrefix("device_health:").toIntOrNull()?.coerceIn(0, 1) ?: 0
                return DeviceHealth(initialTab = tab)
            }
            return when (normalized) {
                "main" -> Main
                "appearance" -> Appearance
                "search_sources" -> SearchSources
                "search_behavior" -> SearchBehavior
                "discover" -> Discover
                "about" -> About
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
                "device_health", "diagnostics" -> DeviceHealth(initialTab = 0)
                "hardware_security", "security_posture" -> DeviceHealth(initialTab = 1)
                "debug" -> Debug
                else -> Main
            }
        }
    }
}
