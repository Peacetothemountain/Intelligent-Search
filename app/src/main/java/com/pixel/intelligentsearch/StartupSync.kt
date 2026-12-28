package com.pixel.intelligentsearch

import android.content.Context
import androidx.core.content.edit
import com.pixel.intelligentsearch.core.answers.LiveAnswerEngine
import com.pixel.intelligentsearch.core.backup.AutoBackup
import com.pixel.intelligentsearch.core.currency.CurrencyRateRepository
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.security.NetworkPolicy
import com.pixel.intelligentsearch.feature.launch.LaunchSurfaces
import com.pixel.intelligentsearch.feature.search.SelectedTextSearchActivity
import com.pixel.intelligentsearch.feature.widget.WidgetDoodles

/**
 * Things [App] brings in line with the settings at every start, once the user is unlocked: state Android keeps outside
 * the app's settings, which a restore, a data clear, a force stop or an update can leave out of step.
 */
internal object StartupSync {

    private const val KEY_UPGRADE_CLEANUP_VERSION = "startup_upgrade_cleanup_version_code"
    private const val KEY_LAST_ANSWER_CACHE_PRUNE_MS = "last_answer_cache_prune_ms"
    private const val KEY_ANSWER_CACHES_CLEARED = "answer_caches_cleared"
    private const val ANSWER_CACHE_PRUNE_INTERVAL_MS = 6L * 60 * 60 * 1000

    suspend fun afterUnlock(
        context: Context,
        currencyRates: CurrencyRateRepository,
        instantAnswers: LiveAnswerEngine
    ) {
        afterUnlock(context, currencyRates) { instantAnswers }
    }

    suspend fun afterUnlock(
        context: Context,
        currencyRates: CurrencyRateRepository,
        liveAnswerEngineProvider: () -> LiveAnswerEngine
    ) {
        val maintenance = context.getSharedPreferences(App.MAINTENANCE_PREFS, Context.MODE_PRIVATE)
        // One-time per install/upgrade legacy cleanups rather than repeating on every cold start.
        if (maintenance.getInt(KEY_UPGRADE_CLEANUP_VERSION, -1) != BuildConfig.VERSION_CODE) {
            // Component states are kept by Android, outside the app's data; turn the selection entry back on where an
            // older version's switch turned it off.
            SelectedTextSearchActivity.ensureEnabled(context)
            AppJobs.removeWorkManagerLeftovers(context)
            maintenance.edit { putInt(KEY_UPGRADE_CLEANUP_VERSION, BuildConfig.VERSION_CODE) }
        }
        // A force stop cancels every scheduled job, so each start arranges again the ones the settings call for.
        AutoBackup.syncSchedule(context)
        // Redraw the widgets when the day's doodle next changes (a doodle day starts or ends at midnight). One already
        // arranged is kept: the start Android makes to run that redraw must not replace it before it has run.
        WidgetDoodles.scheduleNextChange(context, keepExisting = true)
        // Keep the daily currency refresh only while the Calculator and Live Currency Rates are on and Tor isn't the
        // engine.
        currencyRates.syncSchedule()
        // Wellbeing's daily catch-up, while it has a summary to keep.
        com.pixel.intelligentsearch.core.wellbeing.WellbeingCatchUp.syncSchedule(context)
        // Reconcile the on-device FTS5 file content index & periodic idle job with live File Search settings.
        try {
            val app = context.applicationContext
            val ep = dagger.hilt.android.EntryPointAccessors.fromApplication(
                app,
                com.pixel.intelligentsearch.di.AppEntryPoint::class.java
            )
            ep.fileContentIndex().syncWithSettings(app, pruneRevoked = false)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {}
        // Saved definitions and forecasts: clear once when turned off, and throttle expiry pruning to 6h when kept.
        val settingsPrefs = context.getSharedPreferences(SettingsManager.PREFS_NAME, Context.MODE_PRIVATE)
        val kept = NetworkPolicy.webAnswersKept(settingsPrefs)
        val now = System.currentTimeMillis()
        if (!kept) {
            if (!maintenance.getBoolean(KEY_ANSWER_CACHES_CLEARED, false)) {
                liveAnswerEngineProvider().syncCaches()
                maintenance.edit { putBoolean(KEY_ANSWER_CACHES_CLEARED, true) }
            }
        } else {
            val lastPrune = maintenance.getLong(KEY_LAST_ANSWER_CACHE_PRUNE_MS, 0L)
            if (lastPrune <= 0L || now < lastPrune || now - lastPrune >= ANSWER_CACHE_PRUNE_INTERVAL_MS ||
                maintenance.getBoolean(KEY_ANSWER_CACHES_CLEARED, false)
            ) {
                liveAnswerEngineProvider().syncCaches()
                maintenance.edit {
                    putLong(KEY_LAST_ANSWER_CACHE_PRUNE_MS, now)
                    putBoolean(KEY_ANSWER_CACHES_CLEARED, false)
                }
            }
        }
        // Launch Portal's Notification Shortcut and floating button, when on and allowed. This start also runs
        // after a reboot (the boot receiver starts the process) and brings back a notification the user swiped away.
        LaunchSurfaces.start(context)
    }
}
