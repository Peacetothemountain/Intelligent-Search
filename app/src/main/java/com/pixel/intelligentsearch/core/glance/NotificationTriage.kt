package com.pixel.intelligentsearch.core.glance

import android.app.ActivityOptions
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import com.pixel.intelligentsearch.core.system.OutgoingLaunch
import com.pixel.intelligentsearch.core.system.openPendingOrApp

/*
 * Inline Notification Triage & RemoteInput Quick-Reply helper by NG Designs.
 *
 * Fires live Notification.Action PendingIntents strictly in memory (never persisting reply text),
 * with Android 14-17 BAL ActivityOptions opt-in, FLAG_RECEIVER_FOREGROUND priority, immutability
 * verification, and automatic fallback to opening the conversation if a third-party app already
 * invalidated its RemoteInput PendingIntent.
 */
object NotificationTriage {

    sealed interface ReplyResult {
        data object Sent : ReplyResult
        data object FallbackOpened : ReplyResult
        data object Failed : ReplyResult
    }

    sealed interface ActionResult {
        data object Executed : ActionResult
        data object FallbackOpened : ActionResult
        data object Failed : ActionResult
    }

    /**
     * Sends [rawText] via [entry]'s live [IndexedNotification.replyAction]. Falls back cleanly to
     * opening the conversation when the messaging app has already expired its PendingIntent or
     * mistakenly marked it FLAG_IMMUTABLE (which silently drops RemoteInput fill-in extras).
     */
    fun sendReply(context: Context, entry: IndexedNotification, rawText: String): ReplyResult {
        val text = rawText.trim()
        if (text.isEmpty() || entry.isDismissed) return ReplyResult.Failed
        val reply = entry.replyAction ?: return fallbackOpenReply(context, entry)
        if (reply.pendingIntent.isImmutable) return fallbackOpenReply(context, entry)
        return try {
            val fillIn = Intent().addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            val results = Bundle(1).apply { putCharSequence(reply.resultKey, text) }
            val remoteInput = RemoteInput.Builder(reply.resultKey).build()
            RemoteInput.addResultsToIntent(arrayOf(remoteInput), fillIn, results)
            if (sendWithBalOptIn(context, reply.pendingIntent, fillIn)) {
                ReplyResult.Sent
            } else {
                fallbackOpenReply(context, entry)
            }
        } catch (_: PendingIntent.CanceledException) {
            fallbackOpenReply(context, entry)
        } catch (_: SecurityException) {
            fallbackOpenReply(context, entry)
        } catch (_: Exception) {
            fallbackOpenReply(context, entry)
        }
    }

    /** Fires a safe non-destructive quick action (Mark as read / Archive) on a live notification. */
    fun runQuickAction(
        context: Context,
        entry: IndexedNotification,
        action: IndexedNotification.QuickAction
    ): ActionResult {
        if (entry.isDismissed) return ActionResult.Failed
        return try {
            if (sendWithBalOptIn(context, action.pendingIntent, fillIn = null)) {
                ActionResult.Executed
            } else if (openPendingOrApp(context, entry.contentIntent, entry.packageName, userHandle = entry.userHandle)) {
                ActionResult.FallbackOpened
            } else {
                ActionResult.Failed
            }
        } catch (_: PendingIntent.CanceledException) {
            if (openPendingOrApp(context, entry.contentIntent, entry.packageName, userHandle = entry.userHandle)) {
                ActionResult.FallbackOpened
            } else {
                ActionResult.Failed
            }
        } catch (_: SecurityException) {
            ActionResult.Failed
        } catch (_: Exception) {
            ActionResult.Failed
        }
    }

    /** Dismisses a live clearable notification via the active [NotificationAccessListener]. */
    fun dismiss(entry: IndexedNotification): Boolean {
        if (entry.isDismissed || !entry.isClearable) return false
        return NotificationAccessListener.dismissActive(entry.key)
    }

    private fun sendWithBalOptIn(context: Context, pendingIntent: PendingIntent, fillIn: Intent?): Boolean {
        // Route Activity PendingIntents through Launch.kt so ComesBackContext waits behind opened apps in Discover.
        if (pendingIntent.isActivity) {
            return com.pixel.intelligentsearch.core.system.sendPendingIntent(context, pendingIntent, fillIn)
        }
        val options = when {
            Build.VERSION.SDK_INT >= 36 -> ActivityOptions.makeBasic()
                .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_IF_VISIBLE)
                .toBundle()
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> ActivityOptions.makeBasic()
                .setPendingIntentBackgroundActivityStartMode(@Suppress("DEPRECATION") ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                .toBundle()
            else -> null
        }
        pendingIntent.send(context, 0, fillIn, null, null, null, options)
        return true
    }

    private fun fallbackOpenReply(context: Context, entry: IndexedNotification): ReplyResult =
        if (openPendingOrApp(context, entry.contentIntent, entry.packageName, userHandle = entry.userHandle)) {
            ReplyResult.FallbackOpened
        } else {
            ReplyResult.Failed
        }
}
