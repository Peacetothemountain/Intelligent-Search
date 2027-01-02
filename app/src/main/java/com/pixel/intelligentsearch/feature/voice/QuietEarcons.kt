package com.pixel.intelligentsearch.feature.voice

import android.app.Activity
import android.app.Application
import android.content.Context
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.edit
import com.pixel.intelligentsearch.di.appEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlin.coroutines.EmptyCoroutineContext
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Keeps the speech engine's start and stop tones quieter where the app can't stop them: only when the engine opens the
 * microphone itself (Android 12, or an engine that won't take the app's audio). Elsewhere the app hands the engine its
 * own recording ([MicFeed]) and no tone plays at all. Google's engine plays them itself on the notification channel
 * (Speech Services by Google: "Playing beep com.google.android.tts:raw/open", as a notification event), and Android
 * gives apps no switch for them, so that channel is muted for the moment a tone can play and given back right after.
 * It can't be relied on: the tone starts a few milliseconds before the mute reaches it, and the stop tone can come
 * seconds later. A channel the user had muted is left as it is.
 *
 * The channel is often given back after the app's screen has closed (the tone comes as listening stops, as Google's
 * search opens). Android 17 can ignore a volume change from an app with nothing on screen, so the mute is also written
 * down, and [LeftMutedCheck] gives the channel back the next time any of the app's screens shows. Without that, a
 * dropped unmute would leave notifications silent until the user noticed.
 *
 * Main thread only.
 */
internal class QuietEarcons(context: Context, private val main: Handler) {
    private val app = context.applicationContext
    private val audio = app.getSystemService(AudioManager::class.java)
    private val giveBack = Runnable { restore() }

    /** A tone may play now: quiet the channel, and give it back [HOLD_MS] after the last such moment. */
    fun hold() {
        main.removeCallbacks(giveBack)
        val manager = audio
        val now = SystemClock.uptimeMillis()
        pruneExpired(now)
        if (ownsMute && manager != null && !manager.isStreamMute(CHANNEL)) {
            // Something outside the app already unmuted the channel; clear stale ownership.
            ownsMute = false
            holders.clear()
            heldUntil = 0L
            note(app, false)
        }
        if (!ownsMute && manager != null && !manager.isStreamMute(CHANNEL)) {
            // A phone that ties notifications to the ringer may refuse this without Do Not Disturb access: verify
            // the stream actually muted before recording ownership so silent refusal doesn't leave a stale flag.
            val mutedNow = runCatching {
                manager.adjustStreamVolume(CHANNEL, AudioManager.ADJUST_MUTE, 0)
                manager.isStreamMute(CHANNEL)
            }.getOrDefault(false)
            if (mutedNow) {
                ownsMute = true
                note(app, true)
            }
        }
        if (ownsMute) {
            holders[this] = now + HOLD_MS
            recomputeHeldUntil()
            main.postDelayed(giveBack, HOLD_MS)
        }
    }

    /** Gives the channel back now once no other overlapping instance is still holding a mute. */
    fun restore() {
        main.removeCallbacks(giveBack)
        val now = SystemClock.uptimeMillis()
        val removed = holders.remove(this) != null
        pruneExpired(now)
        if (!removed && !(ownsMute && holders.isEmpty())) return
        if (holders.isNotEmpty()) {
            recomputeHeldUntil()
            return
        }
        if (!ownsMute) return
        ownsMute = false
        heldUntil = 0L
        unmute(app, forceClear = false)
    }

    /** Gives the channel back when a screen of the app shows and an earlier unmute didn't take. */
    object LeftMutedCheck : Application.ActivityLifecycleCallbacks {
        override fun onActivityResumed(activity: Activity) {
            // While a recognizer has just muted it for a tone, the mute is meant to be on. A time, not a count, so a
            // recognizer whose give-back never ran can't keep the channel muted for good.
            if (SystemClock.uptimeMillis() < heldUntil) return
            val appContext = activity.applicationContext ?: activity
            if (everMutedInProcess.get()) {
                if (!leftMutedInMemory) return
                holders.clear()
                ownsMute = false
                heldUntil = 0L
                // The app is visibly resumed now: clear KEY_MUTED after attempting unmute so Vibrate/Silent/DND
                // (where isStreamMute stays true) doesn't loop forever on every resume.
                unmute(activity, forceClear = true)
                return
            }
            // Normal resumes never touch device-protected SharedPreferences on the Main Thread: run a single
            // async crash-recovery check per process/application instance to restore a channel left muted by a
            // prior crashed process.
            if (crashRecoveryCheckedApp?.get() === appContext) return
            crashRecoveryCheckedApp = WeakReference(appContext)
            val check = Runnable {
                val leftMuted = runCatching { wasLeftMuted(appContext) }.getOrDefault(false)
                if (leftMuted) {
                    Handler(Looper.getMainLooper()).post {
                        if (SystemClock.uptimeMillis() < heldUntil || ownsMute) return@post
                        holders.clear()
                        ownsMute = false
                        heldUntil = 0L
                        unmute(appContext, forceClear = true)
                    }
                }
            }
            val appScope = runCatching { appContext.appEntryPoint.applicationScope() }.getOrNull()
            if (appScope != null) {
                appScope.launch(recoveryDispatcher) { check.run() }
            } else {
                recoveryDispatcher.dispatch(EmptyCoroutineContext, check)
            }
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
        override fun onActivityStarted(activity: Activity) {}
        override fun onActivityPaused(activity: Activity) {}
        override fun onActivityStopped(activity: Activity) {}
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
        override fun onActivityDestroyed(activity: Activity) {}
    }

    companion object {
        private const val CHANNEL = AudioManager.STREAM_NOTIFICATION
        /** Each tone is about half a second, and comes as listening starts or stops. */
        private const val HOLD_MS = 1_500L
        private const val STORE = "quiet_earcons"
        private const val KEY_MUTED = "notification_channel_muted"

        private val recoveryDispatcher = Dispatchers.IO.limitedParallelism(1, "QuietEarconsRecovery")
        /** True once this process has ever muted [CHANNEL], avoiding disk XML reads on normal Activity resumes. */
        private val everMutedInProcess = AtomicBoolean(false)
        /** In-memory mirror of [KEY_MUTED] once this process has muted [CHANNEL]. */
        @Volatile
        private var leftMutedInMemory = false
        /** The application instance for which the one-time async crash-recovery check has already been dispatched. */
        private var crashRecoveryCheckedApp: WeakReference<Context>? = null

        /** Active holders' mute deadlines (uptime ms); shared across overlapping Dictation & VoiceNebulaActivity instances. */
        private val holders = HashMap<QuietEarcons, Long>()
        /** Whether this process currently owns an active mute on [CHANNEL]. */
        private var ownsMute = false
        /** Until when a recognizer in this process means the channel to be muted (uptime); 0 when none does. */
        private var heldUntil = 0L

        private fun pruneExpired(now: Long) {
            val iter = holders.entries.iterator()
            while (iter.hasNext()) {
                if (iter.next().value <= now) iter.remove()
            }
            recomputeHeldUntil()
        }

        private fun recomputeHeldUntil() {
            heldUntil = holders.values.maxOrNull() ?: 0L
        }

        /**
         * Unmutes the channel and forgets the mute once Android shows it took, when [forceClear] is set (foreground
         * recovery), or when the phone isn't in normal ringer mode (Vibrate/Silent keeps the stream muted).
         */
        private fun unmute(context: Context, forceClear: Boolean = false) {
            val manager = context.getSystemService(AudioManager::class.java) ?: return
            runCatching { manager.adjustStreamVolume(CHANNEL, AudioManager.ADJUST_UNMUTE, 0) }
            val nonNormalRinger = runCatching { manager.ringerMode != AudioManager.RINGER_MODE_NORMAL }.getOrDefault(false)
            if (forceClear || !manager.isStreamMute(CHANNEL) || nonNormalRinger) {
                note(context, false)
            }
        }

        private fun wasLeftMuted(context: Context): Boolean = store(context).getBoolean(KEY_MUTED, false)

        /**
         * Best-effort startup crash recovery invoked from [com.pixel.intelligentsearch.App.onCreate]: if a previous
         * process died during the 1.5 s mute window, attempts a background unmute off-Main while preserving
         * [KEY_MUTED] if Android 17 ignores background volume changes in normal ringer mode (so [LeftMutedCheck]
         * finishes restoring the channel on the next visible resume).
         */
        fun recoverOnProcessStart(context: Context) {
            val appContext = context.applicationContext ?: context
            val task = Runnable {
                val leftMuted = runCatching { wasLeftMuted(appContext) }.getOrDefault(false)
                if (leftMuted) {
                    Handler(Looper.getMainLooper()).post {
                        if (SystemClock.uptimeMillis() < heldUntil || ownsMute) return@post
                        holders.clear()
                        ownsMute = false
                        heldUntil = 0L
                        unmute(appContext, forceClear = false)
                    }
                }
            }
            val appScope = runCatching { appContext.appEntryPoint.applicationScope() }.getOrNull()
            if (appScope != null) {
                appScope.launch(recoveryDispatcher) { task.run() }
            } else {
                recoveryDispatcher.dispatch(EmptyCoroutineContext, task)
            }
        }

        private fun note(context: Context, muted: Boolean) {
            leftMutedInMemory = muted
            if (muted) everMutedInProcess.set(true)
            val appContext = context.applicationContext ?: context
            if (com.pixel.intelligentsearch.core.util.isRobolectricTest) {
                store(appContext).edit(commit = true) { putBoolean(KEY_MUTED, muted) }
                return
            }
            val persist = Runnable {
                runCatching { store(appContext).edit(commit = true) { putBoolean(KEY_MUTED, muted) } }
            }
            val appScope = runCatching { appContext.appEntryPoint.applicationScope() }.getOrNull()
            if (appScope != null) {
                appScope.launch(recoveryDispatcher) { persist.run() }
            } else {
                recoveryDispatcher.dispatch(EmptyCoroutineContext, persist)
            }
        }

        // Device-protected: the overlay can open on the lock screen before the first unlock.
        private fun store(context: Context) =
            context.applicationContext.createDeviceProtectedStorageContext().getSharedPreferences(STORE, Context.MODE_PRIVATE)
    }
}
