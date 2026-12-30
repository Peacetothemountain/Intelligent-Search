package com.pixel.intelligentsearch.feature.search.today

import android.content.Context
import com.pixel.intelligentsearch.core.backup.DiscoverBackupPart
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import com.pixel.intelligentsearch.feature.search.today.cards.grid.dayModesForBackup
import com.pixel.intelligentsearch.feature.search.today.cards.grid.layoutForBackup
import com.pixel.intelligentsearch.feature.search.today.cards.grid.restoreDiscoverLayoutsDetailed
import org.json.JSONObject
import javax.inject.Inject

/*
 * Discover's part of the app's own backup: the page as the user arranged it (cards, places, shapes, hidden parts,
 * website addresses) and the quick controls chosen. What cards read from apps and websites, and the app cards' widgets,
 * stay on the phone.
 *
 * NG Designs
 */

class DiscoverBackup @Inject constructor(@param:ApplicationContext private val context: Context) : DiscoverBackupPart {
    private companion object {
        const val LAYOUT = "layout"
        const val CONTROLS = "controls"
        const val DAY_MODES = "day_modes"
    }

    override fun export(): String {
        val root = JSONObject()
        layoutForBackup(context)?.let { root.put(LAYOUT, it) }
        savedQuickControls(context)?.let { root.put(CONTROLS, it) }
        dayModesForBackup(context)?.let { root.put(DAY_MODES, it) }
        return if (root.length() == 0) "" else root.toString()
    }

    /**
     * Restores what [export] wrote: each part the file has replaces this phone's, a part it doesn't have is left as it
     * is. Returns how many parts were restored; 0 for a file from before Discover was backed up, or one that can't be read.
     *
     * Website cards (`CardKind.SITE`) are never silently injected from a backup: a restored one is kept only if its
     * normalized URL was already present on this phone, blocking unconsented third-party beacon fetches on the next
     * Discover open. With Tor selected or Web search off those stay too, and fetch nothing meanwhile.
     */
    override fun restore(json: String): Int = restoreDetailed(json).restoredParts

    override fun restoreDetailed(json: String): DiscoverBackupPart.RestoreResult {
        if (json.isBlank()) return DiscoverBackupPart.RestoreResult(0)
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return DiscoverBackupPart.RestoreResult(0)
        var restored = 0
        var skippedSiteCards = false
        val layoutJson = root.optString(LAYOUT).takeIf { it.isNotEmpty() }
        val dayModesJson = root.optString(DAY_MODES).takeIf { it.isNotEmpty() }
        if (layoutJson != null || dayModesJson != null) {
            val outcome = restoreDiscoverLayoutsDetailed(
                context = context,
                layoutJson = layoutJson,
                dayModesJson = dayModesJson
            )
            restored += outcome.restoredParts
            skippedSiteCards = outcome.skippedSiteCards
        }
        root.optString(CONTROLS).takeIf { it.isNotEmpty() }?.let { if (restoreQuickControls(context, it)) restored++ }
        return DiscoverBackupPart.RestoreResult(restoredParts = restored, skippedSiteCards = skippedSiteCards)
    }
}

/** Gives core's backup Discover's part, in a module of its own so tests that replace the app's module keep it. */
@Module
@InstallIn(SingletonComponent::class)
abstract class DiscoverBackupModule {
    @Binds
    abstract fun bindDiscoverBackup(impl: DiscoverBackup): DiscoverBackupPart
}
