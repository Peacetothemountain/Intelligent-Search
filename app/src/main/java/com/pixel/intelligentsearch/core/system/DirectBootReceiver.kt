package com.pixel.intelligentsearch.core.system

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.pixel.intelligentsearch.core.data.SystemDataProvider
import com.pixel.intelligentsearch.di.appEntryPoint
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * After boot (delivered once the user has unlocked), marks storage unlocked, reconciles any persisted
 * Compound Mode hardware snapshot (restoring expired modes or re-arming active expiry alarms), and
 * redraws widgets from the user's real settings. Unlocks later in a session are observed at runtime
 * by [DirectBootManager]; manifest receivers never get ACTION_USER_UNLOCKED.
 */
@AndroidEntryPoint
class DirectBootReceiver : BroadcastReceiver() {

    @Inject
    lateinit var directBootManager: DirectBootManager

    @Inject
    lateinit var widgetUpdater: WidgetUpdater

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        (context.applicationContext as? com.pixel.intelligentsearch.App)?.ensureFullWarmup()
        directBootManager.onUserUnlocked()
        SystemDataProvider.invalidateAppsCache()
        // goAsync keeps the low-priority boot-time process alive until mode reconciliation and widget redraw finish.
        val pending = goAsync()
        if (CompoundModeManager.hasPersistedSnapshot(context)) {
            val graph = runCatching { context.applicationContext.appEntryPoint }.getOrNull()
            if (graph != null) {
                graph.applicationScope().launch(Dispatchers.IO) {
                    try {
                        graph.compoundModeManager().hydrateAndReconcileBlocking()
                    } finally {
                        widgetUpdater.updateAll(pending)
                    }
                }
                return
            }
        }
        widgetUpdater.updateAll(pending)
    }
}
