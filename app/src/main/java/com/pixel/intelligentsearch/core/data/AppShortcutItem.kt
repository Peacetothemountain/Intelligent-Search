package com.pixel.intelligentsearch.core.data

import android.os.UserHandle
import androidx.compose.runtime.Immutable

/**
 * A searchable in-app shortcut surfaced directly in search results and on Best Match app cards.
 *
 * When Intelligent Search holds Android's shortcut host permission (for example as the default
 * digital assistant), entries come straight from [android.content.pm.LauncherApps.getShortcuts]
 * ([fallbackAction] is null). Otherwise, verified exported [AppAction] intents supply a
 * curated fallback catalog for common installed apps.
 *
 * Engineered by NG Designs.
 */
@Immutable
data class AppShortcutItem(
    val id: String,
    val packageName: String,
    val appLabel: String,
    val shortLabel: String,
    val longLabel: String = "",
    val userHandle: UserHandle? = null,
    val profileType: ProfileType = ProfileType.PERSONAL,
    val isDynamic: Boolean = false,
    val isPinned: Boolean = false,
    /** Non-null only for curated fallback shortcuts when LauncherApps shortcut host access is unavailable. */
    val fallbackAction: AppAction? = null
) {
    /** The most descriptive label to display ("New Incognito Tab" over "Incognito"). */
    val displayLabel: String get() = longLabel.ifBlank { shortLabel }

    /** Whether this shortcut is backed by Android's [android.content.pm.LauncherApps] shortcut registry. */
    val isSystemShortcut: Boolean get() = fallbackAction == null

    /** Stable unique key across profiles and packages. */
    val uniqueKey: String get() = "$packageName/${userHandle?.hashCode() ?: 0}/$id"

    val inPrivateSpace: Boolean get() = profileType == ProfileType.PRIVATE

    /** Pre-folded search fields computed once at index time so keystrokes avoid repeated Normalizer passes. */
    internal val foldedShort: String = com.pixel.intelligentsearch.core.search.QueryNormalizer.normalize(shortLabel)
    internal val foldedLong: String = if (longLabel.isBlank()) foldedShort else com.pixel.intelligentsearch.core.search.QueryNormalizer.normalize(longLabel)
    internal val foldedApp: String = com.pixel.intelligentsearch.core.search.QueryNormalizer.normalize(appLabel)
    internal val foldedDisplay: String = if (longLabel.isBlank()) foldedShort else foldedLong
    internal val foldedLabelSpace: String = if (foldedLong == foldedShort) foldedShort else "$foldedShort $foldedLong"
    internal val labelTokens: List<String> = foldedLabelSpace.split(' ').filter { it.isNotEmpty() }
    internal val combinedTokens: List<String> = foldedApp.split(' ').filter { it.isNotEmpty() } + labelTokens
}
