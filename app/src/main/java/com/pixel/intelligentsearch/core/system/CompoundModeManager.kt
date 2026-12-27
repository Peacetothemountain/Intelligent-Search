package com.pixel.intelligentsearch.core.system

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.Immutable
import androidx.core.content.edit
import com.pixel.intelligentsearch.core.glance.LiveUpdateNotifier
import com.pixel.intelligentsearch.core.glance.NotificationAccess
import com.pixel.intelligentsearch.core.glance.NotificationIndex
import com.pixel.intelligentsearch.di.ApplicationScope
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.ceil
import kotlin.math.roundToInt

/*
 * Compound Modes Engine with Atomic Pre-Mode Snapshot & Restore by NG Designs.
 *
 * Understands natural mode intents ("focus", "focus 45m", "bedtime", "commute", "end focus"),
 * remembers per-mode user chip preferences, serializes every load/start/extend/end/expire transition
 * behind a single lock with synchronous lazy process-death hydration, persists pre-mode hardware
 * snapshots with commit=true BEFORE changing hardware, schedules an OS AlarmManager expiry trigger
 * so sessions restore reliably across Doze/App Freezer/process death, preserves original baselines
 * across mode-to-mode switches (avoiding Android 15+ async DND turn-off races), restores Adaptive
 * Brightness cleanly without injecting manual bias, and produces a privacy-strict Catch-Up recap.
 */

enum class CompoundModeKind(
    val key: String,
    val label: String,
    val defaultMinutes: Int
) {
    FOCUS("focus", "Focus", 25),
    BEDTIME("bedtime", "Bedtime", 480),
    COMMUTE("commute", "Commute", 35)
}

@Immutable
data class CompoundModeRequest(
    val kind: CompoundModeKind,
    val durationMinutes: Int,
    val isStopCommand: Boolean = false
)

@Immutable
data class CompoundModeOptions(
    val enableDnd: Boolean,
    val dimScreen: Boolean,
    val adjustMediaVolume: Boolean,
    val showLiveUpdate: Boolean
)

@Immutable
data class ActiveModeSession(
    val kind: CompoundModeKind,
    val startedAtMs: Long,
    val endsAtMs: Long,
    val totalDurationMs: Long,
    val options: CompoundModeOptions,
    val appliedDnd: Boolean,
    val appliedDim: Boolean,
    val appliedMediaVolume: Boolean,
    val accentArgb: Int
)

@Immutable
data class ModeRecap(
    val kind: CompoundModeKind,
    val completed: Boolean,
    val summary: String,
    val createdAtMs: Long
)

object CompoundModeParser {
    private val FOCUS_REGEX = Regex("^(?:start\\s+)?focus(?:\\s+mode)?(?:\\s+(?:for\\s+)?(\\d{1,3})\\s*(m|min|mins|minute|minutes|h|hr|hrs|hour|hours)?)?$")
    private val STOP_REGEX = Regex("^(?:end|stop|cancel|exit)\\s+(?:focus|bedtime|commute)(?:\\s+mode)?$")
    private val BEDTIME_SET = setOf("bedtime", "bedtime mode", "sleep mode", "wind down", "winddown", "goodnight mode")
    private val COMMUTE_SET = setOf("commute", "commute mode", "drive mode", "driving mode", "heading home")

    fun parse(rawQuery: String): CompoundModeRequest? {
        val q = rawQuery.trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")
        if (q.length !in 5..40) return null
        if (STOP_REGEX.matches(q)) {
            val kind = when {
                "bedtime" in q -> CompoundModeKind.BEDTIME
                "commute" in q -> CompoundModeKind.COMMUTE
                else -> CompoundModeKind.FOCUS
            }
            return CompoundModeRequest(kind = kind, durationMinutes = 0, isStopCommand = true)
        }
        val focusMatch = FOCUS_REGEX.matchEntire(q)
        if (focusMatch != null) {
            val numStr = focusMatch.groupValues[1]
            val unit = focusMatch.groupValues[2]
            val mins = if (numStr.isEmpty()) {
                CompoundModeKind.FOCUS.defaultMinutes
            } else {
                val n = numStr.toIntOrNull() ?: return null
                if (n <= 0) return null
                // Reject tiny bare numbers without a unit (e.g. "focus 2" could be a movie/version name).
                if (unit.isEmpty() && n < 5) return null
                val raw = if (unit.startsWith("h")) n * 60 else n
                raw.coerceIn(5, 180)
            }
            return CompoundModeRequest(CompoundModeKind.FOCUS, mins)
        }
        if (q in BEDTIME_SET) return CompoundModeRequest(CompoundModeKind.BEDTIME, CompoundModeKind.BEDTIME.defaultMinutes)
        if (q in COMMUTE_SET) return CompoundModeRequest(CompoundModeKind.COMMUTE, CompoundModeKind.COMMUTE.defaultMinutes)
        return null
    }
}

@Singleton
class CompoundModeManager @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val notificationIndex: NotificationIndex,
    private val liveUpdateNotifier: LiveUpdateNotifier,
    @param:ApplicationScope private val appScope: CoroutineScope
) {
    private val prefs by lazy(LazyThreadSafetyMode.PUBLICATION) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }
    private val lock = Any()
    private val ioActor = Dispatchers.IO.limitedParallelism(1)
    private var hydratedFromDisk = false
    private val dirtyOptionKinds = java.util.EnumSet.noneOf(CompoundModeKind::class.java)

    private val _activeSession = MutableStateFlow<ActiveModeSession?>(null)
    val activeSession: StateFlow<ActiveModeSession?> = _activeSession.asStateFlow()

    private val _lastRecap = MutableStateFlow<ModeRecap?>(null)
    val lastRecap: StateFlow<ModeRecap?> = _lastRecap.asStateFlow()

    private val _optionsByKind = MutableStateFlow<Map<CompoundModeKind, CompoundModeOptions>>(
        CompoundModeKind.entries.associateWith { defaultOptionsFor(it) }
    )
    /** Reactive per-mode toggle chip preferences kept in sync across Search Overlay and Discover Focus Dial. */
    val optionsByKind: StateFlow<Map<CompoundModeKind, CompoundModeOptions>> = _optionsByKind.asStateFlow()

    private var timerJob: Job? = null

    private data class StoredSnapshot(
        val kind: CompoundModeKind,
        val startedAtMs: Long,
        val endsAtMs: Long,
        val totalDurationMs: Long,
        val options: CompoundModeOptions,
        val changedDnd: Boolean,
        val priorDndOn: Boolean,
        val changedBrightness: Boolean,
        val priorBrightness: Int,
        val priorBrightnessMode: Int,
        val changedMediaVolume: Boolean,
        val priorMediaVolume: Int,
        val accentArgb: Int,
        /** Strictly in-memory baseline of notification keys at session start (NEVER persisted to disk). */
        val notifKeysAtStart: Set<String>?,
        /** The output [priorMediaVolume] was read from: Android keeps a media volume for each ([mediaOutputType]). */
        val priorMediaOutput: Int = OUTPUT_UNKNOWN,
        /** The user swiped this session's Live Update away: it isn't posted again unless they extend the session. */
        val liveUpdateDismissed: Boolean = false
    )

    private var currentSnapshot: StoredSnapshot? = null

    init {
        appScope.launch(ioActor) {
            hydrateAndReconcileBlocking()
        }
    }

    /** Returns the current in-memory options for [kind] (zero Main-thread disk I/O). */
    fun optionsFor(kind: CompoundModeKind): CompoundModeOptions =
        _optionsByKind.value[kind] ?: defaultOptionsFor(kind)

    /** Persists a user's toggle chip choice so [kind] adapts automatically next time across all surfaces. */
    fun saveOptions(kind: CompoundModeKind, options: CompoundModeOptions) {
        synchronized(lock) {
            dirtyOptionKinds.add(kind)
            _optionsByKind.value = _optionsByKind.value + (kind to options)
        }
        appScope.launch(ioActor) {
            synchronized(lock) {
                ensureHydratedLocked()
                val latest = _optionsByKind.value[kind] ?: options
                persistOptionsLocked(kind, latest)
            }
        }
    }

    /**
     * Atomically transforms [kind]'s persisted options AFTER hydrating from disk so cold-start
     * updates (e.g. granting POST_NOTIFICATIONS) never clobber the user's saved chip preferences.
     */
    fun updateOptions(kind: CompoundModeKind, transform: (CompoundModeOptions) -> CompoundModeOptions) {
        appScope.launch(ioActor) {
            synchronized(lock) {
                ensureHydratedLocked()
                val current = _optionsByKind.value[kind] ?: defaultOptionsFor(kind)
                val updated = transform(current)
                if (updated != current) {
                    dirtyOptionKinds.add(kind)
                    _optionsByKind.value = _optionsByKind.value + (kind to updated)
                    persistOptionsLocked(kind, updated)
                }
            }
        }
    }

    private fun persistOptionsLocked(kind: CompoundModeKind, options: CompoundModeOptions) {
        val k = kind.key
        prefs.edit {
            putBoolean("opt_${k}_dnd", options.enableDnd)
            putBoolean("opt_${k}_dim", options.dimScreen)
            putBoolean("opt_${k}_media", options.adjustMediaVolume)
            putBoolean("opt_${k}_live", options.showLiveUpdate)
        }
    }

    /** Whether Intelligent Search can switch Do Not Disturb directly (otherwise opens Android's grant page). */
    fun hasDndAccess(): Boolean = runCatching {
        context.getSystemService(NotificationManager::class.java)?.isNotificationPolicyAccessGranted == true
    }.getOrDefault(false)

    /** Whether Intelligent Search can adjust screen brightness directly via WRITE_SETTINGS. */
    fun canAdjustBrightness(): Boolean = runCatching { Settings.System.canWrite(context) }.getOrDefault(false)

    /** Whether the app can post Live Updates notifications (checks runtime POST_NOTIFICATIONS on API 33+). */
    fun canPostLiveUpdates(): Boolean = liveUpdateNotifier.canPostNotifications()

    /** Opens Android's Do Not Disturb access grant page. */
    fun dndAccessIntent(): Intent = Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)

    /** Opens Android's Modify System Settings grant page for this package. */
    fun writeSettingsIntent(): Intent =
        Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, android.net.Uri.fromParts("package", context.packageName, null))

    /** Opens Android's App Notification settings page for this package. */
    fun notificationSettingsIntent(): Intent =
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)

    /** Starts [kind] asynchronously on the serialized IO actor (resolves hydrated options if [options] is null). */
    fun startMode(
        kind: CompoundModeKind,
        durationMinutes: Int,
        options: CompoundModeOptions? = null,
        accentArgb: Int = DEFAULT_ACCENT_ARGB
    ) {
        if (options != null) saveOptions(kind, options)
        appScope.launch(ioActor) {
            startModeBlocking(kind, durationMinutes, options, accentArgb)
        }
    }

    /** Extends the active session by [extraMinutes] asynchronously on the serialized IO actor. */
    fun extendActiveMode(extraMinutes: Int = 5, accentArgb: Int? = null) {
        appScope.launch(ioActor) {
            extendActiveModeBlocking(extraMinutes, accentArgb)
        }
    }

    /** Ends the active mode asynchronously on the serialized IO actor. */
    fun endActiveMode(completed: Boolean = false) {
        appScope.launch(ioActor) {
            endActiveModeBlocking(completed = completed, emitRecap = true)
        }
    }

    fun dismissRecap() {
        _lastRecap.value = null
    }

    /**
     * Reconciles active session expiry and refreshes the Live Update pill / timer loop after CPU sleep or Doze.
     * Non-blocking: executes on the serialized IO actor so UI resumption never stalls the main thread.
     */
    fun reconcileNow() {
        appScope.launch(ioActor) {
            reconcileNowBlocking()
        }
    }

    /** Executes a Live Update broadcast action on the serialized [ioActor] to eliminate timer-loop races. */
    internal suspend fun handleLiveUpdateAction(action: String) = kotlinx.coroutines.withContext(ioActor) {
        when (action) {
            LiveUpdateNotifier.ACTION_EXTEND_MODE -> extendActiveModeBlocking(5)
            LiveUpdateNotifier.ACTION_END_MODE -> endActiveModeBlocking(completed = false)
            LiveUpdateNotifier.ACTION_EXPIRE_MODE -> onExpiryAlarmFiredBlocking()
            LiveUpdateNotifier.ACTION_DISMISS_MODE -> onLiveUpdateDismissedBlocking()
        }
    }

    private fun onLiveUpdateDismissedBlocking() = synchronized(lock) {
        ensureHydratedLocked()
        val snap = currentSnapshot
        // Android's own timeout sends this too, but only once the session is over.
        if (snap != null && snap.endsAtMs > System.currentTimeMillis()) {
            val next = snap.copy(liveUpdateDismissed = true)
            currentSnapshot = next
            persistSnapshotCommit(next)
            // A process started by the swipe itself has just posted it again while loading the session.
            liveUpdateNotifier.cancelModeSession()
        }
    }

    private fun reconcileNowBlocking() {
        val expiredThresholdMs: Long? = synchronized(lock) {
            ensureHydratedLocked()
            val snap = currentSnapshot ?: return@synchronized null
            val nowMs = System.currentTimeMillis()
            if (snap.endsAtMs <= nowMs) {
                nowMs
            } else {
                publishSessionStateLocked(snap)
                scheduleExpiryAlarm(snap.endsAtMs)
                startTimerLoopLocked()
                if (snap.options.showLiveUpdate) {
                    publishLiveUpdate(snap, nowMs)
                }
                null
            }
        }
        if (expiredThresholdMs != null) {
            endActiveModeBlocking(completed = true, emitRecap = true, onlyIfEndsAtAtMostMs = expiredThresholdMs)
        }
    }

    /** Ensures any persisted session is loaded and reconciled (used by App warmup & DirectBootReceiver). */
    internal fun hydrateAndReconcileBlocking() {
        val expiredThresholdMs: Long? = synchronized(lock) {
            ensureHydratedLocked()
            val snap = currentSnapshot ?: return@synchronized null
            val nowMs = System.currentTimeMillis()
            if (snap.endsAtMs <= nowMs) {
                nowMs
            } else {
                publishSessionStateLocked(snap)
                scheduleExpiryAlarm(snap.endsAtMs)
                startTimerLoopLocked()
                if (snap.options.showLiveUpdate) {
                    publishLiveUpdate(snap, nowMs)
                }
                null
            }
        }
        if (expiredThresholdMs != null) {
            endActiveModeBlocking(completed = true, emitRecap = true, onlyIfEndsAtAtMostMs = expiredThresholdMs)
        }
    }

    internal fun onExpiryAlarmFiredBlocking() {
        val expiredThresholdMs: Long? = synchronized(lock) {
            ensureHydratedLocked()
            val snap = currentSnapshot ?: return@synchronized null
            val threshold = System.currentTimeMillis() + 5_000L
            if (snap.endsAtMs <= threshold) {
                threshold
            } else {
                scheduleExpiryAlarm(snap.endsAtMs)
                null
            }
        }
        if (expiredThresholdMs != null) {
            endActiveModeBlocking(completed = true, emitRecap = true, onlyIfEndsAtAtMostMs = expiredThresholdMs)
        }
    }

    internal fun startModeBlocking(
        kind: CompoundModeKind,
        durationMinutes: Int,
        explicitOptions: CompoundModeOptions?,
        accentArgb: Int
    ): ActiveModeSession = synchronized(lock) {
        ensureHydratedLocked()
        val options = explicitOptions ?: (_optionsByKind.value[kind] ?: defaultOptionsFor(kind))
        val nowMs = System.currentTimeMillis()
        val safeMins = durationMinutes.coerceIn(5, 720)
        val totalMs = safeMins * 60_000L
        val endsAtMs = nowMs + totalMs
        val prev = currentSnapshot

        val nm = context.getSystemService(NotificationManager::class.java)
        val audio = context.getSystemService(AudioManager::class.java)

        // Preserve original pre-mode hardware baseline when switching directly from one active mode
        // to another so Android 15+'s async DND toggle never turns DND off mid-transition!
        val priorDndOn = prev?.priorDndOn ?: DoNotDisturb.isOn(nm)
        val priorBrightness = prev?.priorBrightness ?: runCatching {
            Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, -1)
        }.getOrDefault(-1)
        val priorBrightnessMode = prev?.priorBrightnessMode ?: runCatching {
            Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, -1)
        }.getOrDefault(-1)
        val priorMediaVol = prev?.priorMediaVolume ?: runCatching {
            audio?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: -1
        }.getOrDefault(-1)
        val priorMediaOutput = if (prev != null) prev.priorMediaOutput else mediaOutputType(audio)
        val maxMediaVol = runCatching { audio?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 15 }.getOrDefault(15)

        // Keep baseline notification keys strictly in RAM (never written to disk) and only when access is granted.
        val notifKeysAtStart: Set<String>? = prev?.notifKeysAtStart ?: if (NotificationAccess.isGranted(context)) {
            NotificationAccess.syncIndex(context, notificationIndex)
            notificationIndex.entries.value.mapTo(HashSet()) { it.key }
        } else null

        // 1. Persist pre-mode baseline snapshot synchronously with commit=true BEFORE changing hardware
        //    so even an abrupt kill mid-apply never loses the user's original settings.
        val wantsDnd = options.enableDnd && !priorDndOn && hasDndAccess()
        val targetBrightnessLevel = if (kind == CompoundModeKind.BEDTIME) 28 else 56
        // Never brighten an already-dim manual display (e.g. reading in bed below targetBrightnessLevel).
        val alreadyDimmerManual = priorBrightnessMode == Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL &&
            priorBrightness in 0 until targetBrightnessLevel
        val wantsDim = options.dimScreen && canAdjustBrightness() && !alreadyDimmerManual
        val targetMediaVol = if (options.adjustMediaVolume && audio != null && priorMediaVol >= 0) {
            when (kind) {
                CompoundModeKind.BEDTIME -> (maxMediaVol * 0.12f).roundToInt().coerceAtMost(priorMediaVol)
                CompoundModeKind.COMMUTE -> (maxMediaVol * 0.65f).roundToInt().coerceIn(1, maxMediaVol)
                CompoundModeKind.FOCUS -> 0
            }
        } else null
        val wantsMedia = targetMediaVol != null && targetMediaVol != priorMediaVol

        val preSnap = StoredSnapshot(
            kind = kind,
            startedAtMs = nowMs,
            endsAtMs = endsAtMs,
            totalDurationMs = totalMs,
            options = options,
            changedDnd = wantsDnd || (prev?.changedDnd == true),
            priorDndOn = priorDndOn,
            changedBrightness = wantsDim || (prev?.changedBrightness == true),
            priorBrightness = priorBrightness,
            priorBrightnessMode = priorBrightnessMode,
            changedMediaVolume = wantsMedia || (prev?.changedMediaVolume == true),
            priorMediaVolume = priorMediaVol,
            accentArgb = accentArgb,
            notifKeysAtStart = notifKeysAtStart,
            priorMediaOutput = priorMediaOutput
        )
        persistSnapshotCommit(preSnap)

        // 2. Apply or selectively restore each hardware knob against the preserved baseline
        val appliedDnd = when {
            // Asked again even when the mode before had it on: the user may have switched it off since.
            wantsDnd -> DoNotDisturb.switch(context, true) == null || prev?.changedDnd == true
            prev?.changedDnd == true -> {
                val restored = !priorDndOn && hasDndAccess() && DoNotDisturb.switch(context, false) == null
                !restored
            }
            else -> false
        }

        val appliedDim = when {
            wantsDim -> runCatching {
                val mOk = Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
                if (!mOk) {
                    false
                } else {
                    val bOk = runCatching {
                        Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, targetBrightnessLevel)
                    }.getOrDefault(false)
                    if (!bOk) {
                        if (priorBrightnessMode >= 0) {
                            runCatching {
                                Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, priorBrightnessMode)
                            }
                        }
                        false
                    } else {
                        true
                    }
                }
            }.getOrDefault(false)
            prev?.changedBrightness == true -> {
                val restored = canAdjustBrightness() && restoreBrightnessInternal(priorBrightnessMode, priorBrightness)
                !restored
            }
            else -> false
        }

        val appliedMedia = when {
            wantsMedia && audio != null -> runCatching {
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, targetMediaVol, 0)
                true
            }.getOrDefault(false)
            prev?.changedMediaVolume == true -> {
                val restored = priorMediaVol >= 0 && audio != null && isMediaOutput(audio, priorMediaOutput) && runCatching {
                    audio.setStreamVolume(AudioManager.STREAM_MUSIC, priorMediaVol, 0)
                    true
                }.getOrDefault(false)
                !restored
            }
            else -> false
        }

        val finalSnap = preSnap.copy(
            changedDnd = appliedDnd,
            changedBrightness = appliedDim,
            changedMediaVolume = appliedMedia
        )
        currentSnapshot = finalSnap
        persistSnapshotCommit(finalSnap)
        _lastRecap.value = null
        val session = publishSessionStateLocked(finalSnap)
        scheduleExpiryAlarm(finalSnap.endsAtMs)
        startTimerLoopLocked()
        if (options.showLiveUpdate) {
            publishLiveUpdate(finalSnap, nowMs)
        } else {
            liveUpdateNotifier.cancelModeSession()
        }
        session
    }

    internal fun extendActiveModeBlocking(extraMinutes: Int = 5, accentArgb: Int? = null) {
        synchronized(lock) {
            ensureHydratedLocked()
            val snap = currentSnapshot ?: return
            val nowMs = System.currentTimeMillis()
            val addMs = extraMinutes.coerceIn(1, 120) * 60_000L
            // Extend from max(endsAtMs, now) so a Doze-delayed "+5 min" tap always grants 5 fresh minutes.
            val newEndsAt = maxOf(snap.endsAtMs, nowMs) + addMs
            val newTotal = maxOf(snap.totalDurationMs + addMs, newEndsAt - snap.startedAtMs)
            val next = snap.copy(
                endsAtMs = newEndsAt,
                totalDurationMs = newTotal,
                accentArgb = accentArgb ?: snap.accentArgb,
                liveUpdateDismissed = false
            )
            currentSnapshot = next
            persistSnapshotCommit(next)
            publishSessionStateLocked(next)
            scheduleExpiryAlarm(next.endsAtMs)
            startTimerLoopLocked()
            if (next.options.showLiveUpdate) {
                publishLiveUpdate(next, nowMs)
            }
        }
    }

    internal fun endActiveModeBlocking(
        completed: Boolean = false,
        emitRecap: Boolean = true,
        onlyIfEndsAtAtMostMs: Long? = null
    ): ModeRecap? {
        val snap = synchronized(lock) {
            ensureHydratedLocked()
            val prev = currentSnapshot
            if (prev == null) {
                if (onlyIfEndsAtAtMostMs == null) {
                    timerJob?.cancel()
                    timerJob = null
                    cancelExpiryAlarm()
                    liveUpdateNotifier.cancelModeSession()
                }
                return null
            }
            if (onlyIfEndsAtAtMostMs != null && prev.endsAtMs > onlyIfEndsAtAtMostMs) {
                return null
            }
            timerJob?.cancel()
            timerJob = null
            cancelExpiryAlarm()
            liveUpdateNotifier.cancelModeSession()

            val restoredParts = ArrayList<String>(3)
            if (prev.changedDnd && !prev.priorDndOn && hasDndAccess()) {
                if (DoNotDisturb.switch(context, false) == null) restoredParts += "DND"
            }
            if (prev.changedBrightness && canAdjustBrightness()) {
                if (restoreBrightnessInternal(prev.priorBrightnessMode, prev.priorBrightness)) {
                    restoredParts += "brightness"
                }
            }
            if (prev.changedMediaVolume && prev.priorMediaVolume >= 0) {
                val audio = context.getSystemService(AudioManager::class.java)
                val restored = audio != null && isMediaOutput(audio, prev.priorMediaOutput) && runCatching {
                    audio.setStreamVolume(AudioManager.STREAM_MUSIC, prev.priorMediaVolume, 0)
                    true
                }.getOrDefault(false)
                if (restored) restoredParts += "media volume"
            }

            currentSnapshot = null
            clearPersistedSnapshotCommit()
            _activeSession.value = null
            prev to restoredParts
        }
        if (!emitRecap) return null

        val (prevSnap, restoredParts) = snap
        val statusLead = if (completed) "${prevSnap.kind.label} complete" else "${prevSnap.kind.label} ended"
        val restoredClause = if (restoredParts.isNotEmpty()) "${restoredParts.joinToString(" & ")} restored" else null

        // Privacy-strict Catch-Up count: omit completely when Notification Access is off, sync
        // App-Locked/hidden/profile filters first, and report only counts (zero notification metadata persisted).
        val msgClause = if (NotificationAccess.isGranted(context)) {
            NotificationAccess.syncIndex(context, notificationIndex)
            val keys = prevSnap.notifKeysAtStart
            val arrivedCount = notificationIndex.entries.value.count { entry ->
                NotificationIndex.isRecallable(entry) &&
                    if (keys != null) entry.key !in keys else entry.postedAt >= prevSnap.startedAtMs
            }
            when (arrivedCount) {
                0 -> "no new messages"
                1 -> "1 new message arrived"
                else -> "$arrivedCount new messages arrived"
            }
        } else null

        val summary = listOfNotNull(statusLead, restoredClause, msgClause).joinToString(" · ")
        val recap = ModeRecap(
            kind = prevSnap.kind,
            completed = completed,
            summary = summary,
            createdAtMs = System.currentTimeMillis()
        )
        _lastRecap.value = recap
        return recap
    }

    /** The kind of output media plays on now ([android.media.AudioDeviceInfo.getType]), or [OUTPUT_UNKNOWN]. */
    private fun mediaOutputType(audio: AudioManager?): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return OUTPUT_UNKNOWN
        if (audio == null) return OUTPUT_UNKNOWN
        val media = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()
        return runCatching { audio.getAudioDevicesForAttributes(media).firstOrNull()?.type }.getOrNull() ?: OUTPUT_UNKNOWN
    }

    /**
     * Whether media still plays on [output], so a volume read there may be set again: on another one (the car joined
     * since) it would be that output's volume that changes. True when either isn't known.
     */
    private fun isMediaOutput(audio: AudioManager, output: Int): Boolean {
        if (output == OUTPUT_UNKNOWN) return true
        val now = mediaOutputType(audio)
        return now == OUTPUT_UNKNOWN || now == output
    }

    private fun restoreBrightnessInternal(priorMode: Int, priorLevel: Int): Boolean = runCatching {
        if (priorMode == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC) {
            // Restore Adaptive Brightness WITHOUT writing a stale manual SCREEN_BRIGHTNESS override.
            Settings.System.putInt(
                context.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
            )
        } else {
            var ok = true
            if (priorLevel >= 0) {
                ok = Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, priorLevel) && ok
            }
            if (priorMode >= 0) {
                ok = Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, priorMode) && ok
            }
            ok
        }
    }.getOrDefault(false)

    private fun ensureHydratedLocked() {
        if (hydratedFromDisk) return
        hydratedFromDisk = true
        // Load persisted per-mode options first, preserving any pre-hydration edits recorded in dirtyOptionKinds.
        val currentMap = _optionsByKind.value
        val loadedOpts = CompoundModeKind.entries.associateWith { kind ->
            if (kind in dirtyOptionKinds) {
                currentMap[kind] ?: defaultOptionsFor(kind)
            } else {
                val d = defaultOptionsFor(kind)
                val k = kind.key
                CompoundModeOptions(
                    enableDnd = prefs.getBoolean("opt_${k}_dnd", d.enableDnd),
                    dimScreen = prefs.getBoolean("opt_${k}_dim", d.dimScreen),
                    adjustMediaVolume = prefs.getBoolean("opt_${k}_media", d.adjustMediaVolume),
                    showLiveUpdate = prefs.getBoolean("opt_${k}_live", d.showLiveUpdate)
                )
            }
        }
        _optionsByKind.value = loadedOpts

        val raw = runCatching { prefs.getString(KEY_SNAPSHOT, null) }.getOrNull() ?: return
        val snap = decodeSnapshot(raw)
        if (snap == null) {
            clearPersistedSnapshotCommit()
            cancelExpiryAlarm()
            liveUpdateNotifier.cancelModeSession()
            return
        }
        currentSnapshot = snap
    }

    private fun publishSessionStateLocked(snap: StoredSnapshot): ActiveModeSession {
        val session = ActiveModeSession(
            kind = snap.kind,
            startedAtMs = snap.startedAtMs,
            endsAtMs = snap.endsAtMs,
            totalDurationMs = snap.totalDurationMs,
            options = snap.options,
            appliedDnd = snap.changedDnd,
            appliedDim = snap.changedBrightness,
            appliedMediaVolume = snap.changedMediaVolume,
            accentArgb = snap.accentArgb
        )
        _activeSession.value = session
        return session
    }

    private fun startTimerLoopLocked() {
        timerJob?.cancel()
        timerJob = appScope.launch(ioActor) {
            while (isActive) {
                val nextDelayMs: Long? = synchronized(lock) {
                    val snap = currentSnapshot ?: return@synchronized null
                    val now = System.currentTimeMillis()
                    val remaining = snap.endsAtMs - now
                    if (remaining <= 0L) {
                        0L
                    } else {
                        if (snap.options.showLiveUpdate) {
                            publishLiveUpdate(snap, now)
                        }
                        minOf(remaining, LIVE_UPDATE_TICK_MS)
                    }
                }
                when (nextDelayMs) {
                    null -> break
                    0L -> {
                        endActiveModeBlocking(completed = true, emitRecap = true, onlyIfEndsAtAtMostMs = System.currentTimeMillis())
                        break
                    }
                    else -> delay(nextDelayMs)
                }
            }
        }
    }

    private fun scheduleExpiryAlarm(endsAtMs: Long) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val pi = liveUpdateNotifier.actionPendingIntent(
            LiveUpdateNotifier.ACTION_EXPIRE_MODE,
            LiveUpdateNotifier.REQ_EXPIRE_MODE
        )
        runCatching {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, endsAtMs, pi)
        }
    }

    private fun cancelExpiryAlarm() {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val pi = liveUpdateNotifier.actionPendingIntent(
            LiveUpdateNotifier.ACTION_EXPIRE_MODE,
            LiveUpdateNotifier.REQ_EXPIRE_MODE
        )
        runCatching { am.cancel(pi) }
    }

    private fun publishLiveUpdate(snap: StoredSnapshot, nowMs: Long) {
        if (snap.liveUpdateDismissed) return
        val remainingMs = (snap.endsAtMs - nowMs).coerceAtLeast(0L)
        val remMin = ceil(remainingMs / 60_000.0).toInt().coerceAtLeast(1)
        val elapsedFrac = ((nowMs - snap.startedAtMs).toFloat() / snap.totalDurationMs.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)
        val permille = (elapsedFrac * LiveUpdateNotifier.PROGRESS_MAX).roundToInt()
        val extras = buildList {
            if (snap.changedDnd) add("DND on")
            if (snap.changedBrightness) add("Dimmed")
            if (snap.changedMediaVolume) add("Audio adjusted")
        }
        val subtitle = buildString {
            append("$remMin min remaining")
            if (extras.isNotEmpty()) append(" · ").append(extras.joinToString(" · "))
        }
        liveUpdateNotifier.postModeSession(
            title = "${snap.kind.label} Session",
            subtitle = subtitle,
            progressPermille = permille,
            endsAtMs = snap.endsAtMs,
            accentArgb = snap.accentArgb
        )
    }

    private fun persistSnapshotCommit(snap: StoredSnapshot) {
        val obj = JSONObject().apply {
            put("kind", snap.kind.key)
            put("startedAtMs", snap.startedAtMs)
            put("endsAtMs", snap.endsAtMs)
            put("totalDurationMs", snap.totalDurationMs)
            put("optDnd", snap.options.enableDnd)
            put("optDim", snap.options.dimScreen)
            put("optMedia", snap.options.adjustMediaVolume)
            put("optLive", snap.options.showLiveUpdate)
            put("changedDnd", snap.changedDnd)
            put("priorDndOn", snap.priorDndOn)
            put("changedBrightness", snap.changedBrightness)
            put("priorBrightness", snap.priorBrightness)
            put("priorBrightnessMode", snap.priorBrightnessMode)
            put("changedMediaVolume", snap.changedMediaVolume)
            put("priorMediaVolume", snap.priorMediaVolume)
            put("accentArgb", snap.accentArgb)
            put("priorMediaOutput", snap.priorMediaOutput)
            put("liveUpdateDismissed", snap.liveUpdateDismissed)
        }
        prefs.edit(commit = true) { putString(KEY_SNAPSHOT, obj.toString()) }
    }

    private fun clearPersistedSnapshotCommit() {
        prefs.edit(commit = true) { remove(KEY_SNAPSHOT) }
    }

    private fun decodeSnapshot(raw: String): StoredSnapshot? = runCatching {
        val obj = JSONObject(raw)
        val kind = CompoundModeKind.entries.firstOrNull { it.key == obj.optString("kind") } ?: return null
        StoredSnapshot(
            kind = kind,
            startedAtMs = obj.getLong("startedAtMs"),
            endsAtMs = obj.getLong("endsAtMs"),
            totalDurationMs = obj.getLong("totalDurationMs").coerceAtLeast(60_000L),
            options = CompoundModeOptions(
                enableDnd = obj.optBoolean("optDnd", true),
                dimScreen = obj.optBoolean("optDim", false),
                adjustMediaVolume = obj.optBoolean("optMedia", false),
                showLiveUpdate = obj.optBoolean("optLive", true)
            ),
            changedDnd = obj.optBoolean("changedDnd", false),
            priorDndOn = obj.optBoolean("priorDndOn", false),
            changedBrightness = obj.optBoolean("changedBrightness", false),
            priorBrightness = obj.optInt("priorBrightness", -1),
            priorBrightnessMode = obj.optInt("priorBrightnessMode", -1),
            changedMediaVolume = obj.optBoolean("changedMediaVolume", false),
            priorMediaVolume = obj.optInt("priorMediaVolume", -1),
            accentArgb = obj.optInt("accentArgb", DEFAULT_ACCENT_ARGB),
            notifKeysAtStart = null,
            priorMediaOutput = obj.optInt("priorMediaOutput", OUTPUT_UNKNOWN),
            liveUpdateDismissed = obj.optBoolean("liveUpdateDismissed", false)
        )
    }.getOrNull()

    companion object {
        private const val PREFS_NAME = "compound_modes_prefs"
        private const val KEY_SNAPSHOT = "active_mode_snapshot_v1"
        private const val LIVE_UPDATE_TICK_MS = 30_000L
        private const val OUTPUT_UNKNOWN = -1
        private const val DEFAULT_ACCENT_ARGB = 0xFF4F7AD6.toInt()

        private fun defaultOptionsFor(kind: CompoundModeKind): CompoundModeOptions = CompoundModeOptions(
            enableDnd = kind == CompoundModeKind.FOCUS || kind == CompoundModeKind.BEDTIME,
            dimScreen = kind == CompoundModeKind.BEDTIME,
            adjustMediaVolume = kind == CompoundModeKind.BEDTIME || kind == CompoundModeKind.COMMUTE,
            showLiveUpdate = kind == CompoundModeKind.FOCUS || kind == CompoundModeKind.COMMUTE
        )

        /**
         * Zero-overhead check for App warmup / DirectBootReceiver: only instantiates [CompoundModeManager]
         * if an active session snapshot is actually persisted on disk.
         */
        fun hasPersistedSnapshot(context: Context): Boolean = runCatching {
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .contains(KEY_SNAPSHOT)
        }.getOrDefault(false)
    }
}
