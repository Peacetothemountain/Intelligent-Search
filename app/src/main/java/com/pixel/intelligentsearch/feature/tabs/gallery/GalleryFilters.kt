package com.pixel.intelligentsearch.feature.tabs.gallery

import androidx.compose.runtime.Immutable

/** How All Looks is browsed: the tactile Swatch Fan or a filterable multi-column Grid. */
internal enum class GalleryBrowseMode { Fan, Grid }

/** Color source facet: wallpaper-driven dynamic colors vs fixed custom palette. */
internal enum class ColorModeFilter(val label: String) {
    Any("All Colors"),
    Dynamic("Dynamic"),
    Fixed("Fixed")
}

/** Surface tone facet: dark, light, or translucent glass looks. */
internal enum class SurfaceToneFilter(val label: String) {
    Any("All Tones"),
    Dark("Dark"),
    Light("Light"),
    Glass("Glass")
}

/** Hero widget design facet: System bar vs Material bar. */
internal enum class DesignFilter(val label: String) {
    Any("All Styles"),
    System("System"),
    Material("Material")
}

/**
 * Multi-facet filter and search state for Gallery's catalog.
 * Combines free-text search (name, description, tags, season, and facet keywords) with category,
 * color mode (Dynamic vs Fixed), surface tone (Dark / Light / Glass), and widget design (System vs Material).
 */
@Immutable
internal data class GalleryFilterState(
    val query: String = "",
    val category: String? = null,
    val colorMode: ColorModeFilter = ColorModeFilter.Any,
    val surfaceTone: SurfaceToneFilter = SurfaceToneFilter.Any,
    val design: DesignFilter = DesignFilter.Any
) {
    val isActive: Boolean
        get() = query.isNotBlank() ||
            category != null ||
            colorMode != ColorModeFilter.Any ||
            surfaceTone != SurfaceToneFilter.Any ||
            design != DesignFilter.Any

    val activeFacetCount: Int
        get() = (if (category != null) 1 else 0) +
            (if (colorMode != ColorModeFilter.Any) 1 else 0) +
            (if (surfaceTone != SurfaceToneFilter.Any) 1 else 0) +
            (if (design != DesignFilter.Any) 1 else 0)

    fun clear(): GalleryFilterState = GalleryFilterState()

    fun matches(look: Look): Boolean {
        if (category != null) {
            val group = FAN_GROUPS.firstOrNull { it.f == category }
            val inCategory = if (group != null) look.id in group.ids || look.matches(category) else look.matches(category)
            if (!inCategory) return false
        }
        when (colorMode) {
            ColorModeFilter.Any -> Unit
            ColorModeFilter.Dynamic -> if (!look.dyn) return false
            ColorModeFilter.Fixed -> if (look.dyn) return false
        }
        when (surfaceTone) {
            SurfaceToneFilter.Any -> Unit
            SurfaceToneFilter.Dark -> if (!isDarkTone(look)) return false
            SurfaceToneFilter.Light -> if (!isLightTone(look)) return false
            SurfaceToneFilter.Glass -> if (!isGlassTone(look)) return false
        }
        when (design) {
            DesignFilter.Any -> Unit
            DesignFilter.System -> if (look.hero != Design.SYSTEM) return false
            DesignFilter.Material -> if (look.hero != Design.MATERIAL) return false
        }
        val trimmed = query.trim()
        if (trimmed.isNotEmpty()) {
            val tokens = trimmed.lowercase().split(WHITESPACE_REGEX).filter { it.isNotEmpty() }
            val haystack = buildSearchText(look)
            if (tokens.any { token -> !haystack.contains(token) }) return false
        }
        return true
    }

    fun filterLooks(looks: List<Look>): List<Look> =
        if (!isActive) looks else looks.filter(::matches)

    companion object {
        private val WHITESPACE_REGEX = Regex("\\s+")

        internal fun isDarkTone(look: Look): Boolean =
            look.search.theme == ThemeChoice.Dark ||
                "dark" in look.tags ||
                look.system.subtheme == "Dark"

        internal fun isLightTone(look: Look): Boolean =
            look.search.theme == ThemeChoice.Light ||
                "light" in look.tags ||
                look.system.subtheme == "Light"

        internal fun isGlassTone(look: Look): Boolean =
            "glass" in look.tags ||
                (look.system.transparency ?: 0) >= 20 ||
                (look.material.transparency ?: 0) >= 20

        private fun buildSearchText(look: Look): String = buildString {
            append(look.name.lowercase())
            append(' ')
            append(look.desc.lowercase())
            append(' ')
            for (tag in look.tags) {
                append(tag.lowercase())
                append(' ')
            }
            look.season?.let {
                append(it.title.lowercase())
                append(' ')
                append(it.months.lowercase())
                append(' ')
            }
            if (look.id in FAN_ORDER) {
                append(fanGroupOf(look.id).name.lowercase())
                append(' ')
            }
            append(if (look.dyn) "dynamic wallpaper colors " else "fixed custom ")
            append(if (look.hero == Design.MATERIAL) "material " else "system ")
            if (isDarkTone(look)) append("dark ")
            if (isLightTone(look)) append("light ")
            if (isGlassTone(look)) append("glass translucent transparent ")
        }
    }
}
