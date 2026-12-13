package com.pixel.intelligentsearch.core.wellbeing

import android.content.Context
import androidx.core.content.edit

/**
 * On-device Wellbeing preferences stored locally in private SharedPreferences.
 * Nothing is synced or leaves the device.
 */
object WellbeingPrefs {
    private const val PREFS_NAME = "wellbeing"
    private const val KEY_DAILY_GOAL_MIN = "daily_goal_minutes"

    const val MIN_DAILY_GOAL_MIN = 15
    const val MAX_DAILY_GOAL_MIN = 720
    const val DEFAULT_DAILY_GOAL_MIN = 180

    fun sanitizeGoalMinutes(minutes: Int?): Int? =
        minutes?.coerceIn(MIN_DAILY_GOAL_MIN, MAX_DAILY_GOAL_MIN)

    /** Returns the user's optional daily screen time goal in minutes, or null when unset. */
    fun dailyGoalMinutes(context: Context): Int? = runCatching {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.contains(KEY_DAILY_GOAL_MIN)) return@runCatching null
        val raw = prefs.getInt(KEY_DAILY_GOAL_MIN, -1)
        if (raw <= 0) null else sanitizeGoalMinutes(raw)
    }.getOrNull()

    /** Saves [minutes] as the daily screen time goal, or clears it when null. */
    fun setDailyGoalMinutes(context: Context, minutes: Int?) {
        val sanitized = sanitizeGoalMinutes(minutes)
        runCatching {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit {
                if (sanitized == null) remove(KEY_DAILY_GOAL_MIN)
                else putInt(KEY_DAILY_GOAL_MIN, sanitized)
            }
        }
    }
}
