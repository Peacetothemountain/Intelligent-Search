package com.pixel.intelligentsearch.core.data.settings

import android.content.SharedPreferences
import androidx.core.content.edit
import com.pixel.intelligentsearch.core.data.SettingsManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * A structured value (pinned results, saved widget themes, countdown events) kept as one text
 * setting, so backups carry it like any other setting. Reads are synchronous (SharedPreferences holds the text in
 * memory) and decoded once per change, so search can read it on every keystroke; [update] applies a change and
 * writes it back atomically with respect to other updates through this object. Text that no longer decodes reads as
 * [decode] makes of it (each store decodes leniently, dropping what it can't read).
 */
class ParsedSetting<T>(
    private val prefs: () -> SharedPreferences,
    val key: StringSetting,
    private val decode: (String) -> T,
    private val encode: (T) -> String
) {
    @Volatile private var cache: Pair<String, T>? = null

    private fun decodeCached(text: String): T {
        val hit = cache
        if (hit != null && hit.first == text) return hit.second
        return decode(text).also { cache = text to it }
    }

    /** What is stored right now. */
    val current: T
        get() = decodeCached(prefs()[key])

    /** Applies [change] to what is stored and saves the result when it differs; returns what is stored after. */
    fun update(change: (T) -> T): T = synchronized(this) {
        val before = current
        val after = change(before)
        if (after != before) {
            val encoded = encode(after)
            cache = encoded to after
            prefs().edit { put(key, encoded) }
        }
        after
    }

    /** What is stored now, then every change (from any screen, a widget or a restore). */
    fun observe(settingsManager: SettingsManager): Flow<T> =
        settingsManager.observe(key).map(::decodeCached).distinctUntilChanged()
}
