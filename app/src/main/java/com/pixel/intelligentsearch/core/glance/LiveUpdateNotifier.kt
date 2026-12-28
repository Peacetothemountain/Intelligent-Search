package com.pixel.intelligentsearch.core.glance

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.pixel.intelligentsearch.R
import com.pixel.intelligentsearch.di.appEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/*
 * Android 16-18 Live Updates (Notification.ProgressStyle) & Graceful Fallback Notifier by NG Designs.
 *
 * Publishes promoted status-bar / lock-screen progress pills for active Compound Mode sessions
 * (Focus / Bedtime / Commute) and opt-in Leave-By event countdowns on Android 16+ (API 36+),
 * using AOSP's native chronometer TimeDifference chip (never shadowed by static shortCriticalText),
 * single-segment isStyledByProgress ProgressStyle, IMPORTANCE_DEFAULT silent channel so Live Updates
 * remain in Android's promotable non-silent tier, automatic timeout expiry for Leave-By pills,
 * Discover contentIntent routing, and goAsync() BroadcastReceiver handling.
 */

@Singleton
class LiveUpdateNotifier @Inject constructor(
    @param:ApplicationContext private val context: Context
) {
    private val manager: NotificationManager?
        get() = context.getSystemService(NotificationManager::class.java)

    /** True when the app may post notifications at all (always true on API 31-32; checks runtime permission on API 33+). */
    fun canPostNotifications(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** True on Android 16+ when the system allows promoted Live Updates status-bar chips. */
    fun canPostPromotedLiveUpdates(): Boolean {
        if (!canPostNotifications()) return false
        if (Build.VERSION.SDK_INT < 36) return false
        return runCatching { manager?.canPostPromotedNotifications() == true }.getOrDefault(false)
    }

    /**
     * Posts or updates the live progress pill for an active Compound Mode session (e.g. Focus 25m).
     * Returns true if posted to NotificationManager.
     */
    @SuppressLint("MissingPermission")
    fun postModeSession(
        title: String,
        subtitle: String,
        progressPermille: Int,
        endsAtMs: Long,
        accentArgb: Int
    ): Boolean {
        if (!canPostNotifications()) return false
        val nm = manager ?: return false
        ensureChannel(nm)

        val nowMs = System.currentTimeMillis()
        val useChronometer = endsAtMs > nowMs
        val clampedProgress = progressPermille.coerceIn(0, PROGRESS_MAX)
        val openIntent = buildDiscoverPendingIntent(REQ_OPEN_MODE)
        val extendPending = actionPendingIntent(ACTION_EXTEND_MODE, REQ_EXTEND_MODE)
        val endPending = actionPendingIntent(ACTION_END_MODE, REQ_END_MODE)

        val builder = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setColor(accentArgb)
            .setWhen(endsAtMs)
            .setShowWhen(true)
            .setUsesChronometer(useChronometer)
            .setChronometerCountDown(true)
            .setDeleteIntent(actionPendingIntent(ACTION_DISMISS_MODE, REQ_DISMISS_MODE))
            .addAction(Notification.Action.Builder(null, "+5 min", extendPending).build())
            .addAction(Notification.Action.Builder(null, "End & restore", endPending).build())
        if (useChronometer) {
            // Auto-expire shortly past endsAtMs so Doze/App Freezer deferral never leaves a negative countdown pill.
            builder.setTimeoutAfter((endsAtMs - nowMs).coerceAtLeast(1_000L) + 15_000L)
        }
        if (openIntent != null) builder.setContentIntent(openIntent)

        // Omit setShortCriticalText when chronometer is active so Android 16-18 SystemUI renders
        // a true zero-wakeup native countdown chip (Metric.TimeDifference) instead of frozen text.
        applyLiveUpdateStyle(
            builder = builder,
            progressPermille = clampedProgress,
            staticShortChipText = if (useChronometer) null else "Done",
            accentArgb = accentArgb
        )

        return runCatching {
            nm.notify(NOTIF_ID_MODE, builder.build())
            true
        }.getOrDefault(false)
    }

    fun cancelModeSession() {
        runCatching { manager?.cancel(NOTIF_ID_MODE) }
    }

    /**
     * Posts or updates an opt-in Leave-By countdown pill for an upcoming calendar event.
     * Uses native chronometer countdown and [Notification.Builder.setTimeoutAfter] so Android
     * automatically removes the pill the instant the event begins.
     */
    @SuppressLint("MissingPermission")
    fun postLeaveBy(
        eventTitle: String,
        detail: String,
        progressPermille: Int,
        eventStartMs: Long,
        accentArgb: Int
    ): Boolean {
        if (!canPostNotifications()) return false
        val nm = manager ?: return false
        val nowMs = System.currentTimeMillis()
        val remainingMs = eventStartMs - nowMs
        if (remainingMs <= 1_000L) return false
        ensureChannel(nm)

        val clampedProgress = progressPermille.coerceIn(0, PROGRESS_MAX)
        val dismissPending = actionPendingIntent(ACTION_DISMISS_LEAVE_BY, REQ_DISMISS_LEAVE_BY)
        val openIntent = buildDiscoverPendingIntent(REQ_OPEN_LEAVE_BY)

        val builder = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(eventTitle)
            .setContentText(detail)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_EVENT)
            .setColor(accentArgb)
            .setWhen(eventStartMs)
            .setShowWhen(true)
            .setUsesChronometer(true)
            .setChronometerCountDown(true)
            .setTimeoutAfter(remainingMs)
            .addAction(Notification.Action.Builder(null, "Dismiss", dismissPending).build())
        if (openIntent != null) builder.setContentIntent(openIntent)

        applyLiveUpdateStyle(
            builder = builder,
            progressPermille = clampedProgress,
            staticShortChipText = null,
            accentArgb = accentArgb
        )

        return runCatching {
            nm.notify(NOTIF_ID_LEAVE_BY, builder.build())
            true
        }.getOrDefault(false)
    }

    fun cancelLeaveBy() {
        runCatching { manager?.cancel(NOTIF_ID_LEAVE_BY) }
    }

    private fun applyLiveUpdateStyle(
        builder: Notification.Builder,
        progressPermille: Int,
        staticShortChipText: String?,
        accentArgb: Int
    ) {
        if (Build.VERSION.SDK_INT >= 36) {
            // Single full-span Segment with default isStyledByProgress = true: AOSP natively dims
            // the unfilled tail after [progressPermille] without double-dimming or topology churn.
            val style = Notification.ProgressStyle()
                .setProgress(progressPermille)
                .setProgressSegments(
                    listOf(Notification.ProgressStyle.Segment(PROGRESS_MAX).setColor(accentArgb))
                )
            builder.setStyle(style)
            if (staticShortChipText != null) {
                builder.setShortCriticalText(staticShortChipText.take(7))
            }
            if (Build.VERSION.SDK_INT_FULL >= Build.VERSION_CODES_FULL.BAKLAVA_1 && canPostPromotedLiveUpdates()) {
                builder.setRequestPromotedOngoing(true)
            }
        } else {
            builder.setProgress(PROGRESS_MAX, progressPermille, false)
        }
    }

    private fun buildDiscoverPendingIntent(requestCode: Int): PendingIntent? {
        val discover = Intent(ACTION_OPEN_DISCOVER)
            .setPackage(context.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val resolved = if (discover.resolveActivity(context.packageManager) != null) {
            discover
        } else {
            context.packageManager.getLaunchIntentForPackage(context.packageName)
        } ?: return null
        return PendingIntent.getActivity(
            context,
            requestCode,
            resolved,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    internal fun actionPendingIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(context, LiveUpdateActionReceiver::class.java).setAction(action)
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    private fun ensureChannel(nm: NotificationManager) {
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        // IMPORTANCE_DEFAULT with sound=null and vibration=false keeps Live Updates completely
        // silent while remaining in Android 16-18's non-silent promotable status-bar chip tier.
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Live sessions & countdowns",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Shows live countdown progress for Focus sessions and pinned departure alerts"
            setShowBadge(false)
            enableVibration(false)
            setSound(null, null)
        }
        runCatching { nm.createNotificationChannel(channel) }
    }

    companion object {
        internal const val CHANNEL_ID = "live_updates_v2"
        internal const val PROGRESS_MAX = 1000
        internal const val NOTIF_ID_MODE = 41021
        internal const val NOTIF_ID_LEAVE_BY = 41022
        private const val REQ_OPEN_MODE = 41101
        private const val REQ_EXTEND_MODE = 41102
        private const val REQ_END_MODE = 41103
        private const val REQ_OPEN_LEAVE_BY = 41104
        private const val REQ_DISMISS_LEAVE_BY = 41105
        internal const val REQ_EXPIRE_MODE = 41106
        private const val REQ_DISMISS_MODE = 41107

        private const val ACTION_OPEN_DISCOVER = "com.pixel.intelligentsearch.action.OPEN_DISCOVER"
        internal const val ACTION_EXTEND_MODE = "com.pixel.intelligentsearch.action.LIVE_EXTEND_MODE"
        internal const val ACTION_END_MODE = "com.pixel.intelligentsearch.action.LIVE_END_MODE"
        internal const val ACTION_EXPIRE_MODE = "com.pixel.intelligentsearch.action.LIVE_EXPIRE_MODE"
        internal const val ACTION_DISMISS_MODE = "com.pixel.intelligentsearch.action.LIVE_DISMISS_MODE"
        internal const val ACTION_DISMISS_LEAVE_BY = "com.pixel.intelligentsearch.action.LIVE_DISMISS_LEAVE_BY"
    }
}

/**
 * Internal non-exported receiver handling +5m, End & Restore, OS expiry alarm, and Dismiss actions
 * from Live Updates pills. Uses goAsync() + IO dispatch so process-death restoration and commit=true
 * hardware snapshot cleanup complete reliably without blocking Main or getting killed mid-write.
 */
class LiveUpdateActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val graph = runCatching { context.appEntryPoint }.getOrNull() ?: return
        val pending = goAsync()
        graph.applicationScope().launch(Dispatchers.IO) {
            try {
                when (action) {
                    LiveUpdateNotifier.ACTION_EXTEND_MODE,
                    LiveUpdateNotifier.ACTION_END_MODE,
                    LiveUpdateNotifier.ACTION_EXPIRE_MODE,
                    LiveUpdateNotifier.ACTION_DISMISS_MODE -> graph.compoundModeManager().handleLiveUpdateAction(action)
                    LiveUpdateNotifier.ACTION_DISMISS_LEAVE_BY -> graph.liveUpdateNotifier().cancelLeaveBy()
                }
            } finally {
                pending.finish()
            }
        }
    }
}
