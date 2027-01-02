package com.pixel.intelligentsearch.core.glance

import com.pixel.intelligentsearch.core.util.isRobolectricTest
import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.AlarmClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.get
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * The app's one notification listener, so it appears once in Android's Notification Access list and one grant covers
 * everything that needs it ([NotificationAccess]):
 * - Notification search and At a Glance's timers: reads the phone's notifications into the in-memory
 *   [NotificationIndex] while the user grants notification access.
 * - At a Glance's Media Controls: Android shares media sessions only with a granted listener. At a Glance asks for
 *   them itself while the search is open, which needs only the grant; it reads no notifications.
 *
 * Google Play policy: notification listener access is allowed for an app's core feature with a prominent
 * disclosure. Here each use is the user's own opt-in, granted by the user on Android's Notification Access screen
 * after the app explains it (the shared rationale dialog), and used only for those features. Nothing read is stored
 * (memory only, cleared when access goes), backed up or sent anywhere, and the app sees only what each notification
 * itself shows, never the messages or emails behind it. The user turns it off where they turned it on, on Android's
 * Notification Access screen; Android then disconnects the listener and everything read is forgotten.
 */
@AndroidEntryPoint
class NotificationAccessListener : NotificationListenerService() {

    @Inject lateinit var index: NotificationIndex

    @OptIn(ExperimentalCoroutinesApi::class)
    private val scope = CoroutineScope(
        SupervisorJob() +
            Dispatchers.Default.limitedParallelism(1) +
            kotlinx.coroutines.CoroutineExceptionHandler { _, throwable ->
                android.util.Log.w("NotificationListener", "Notification processing failed", throwable)
            }
    )
    private lateinit var indexer: NotificationIndexer
    // Touched only on the single-threaded notification processing dispatcher (`limitedParallelism(1)`).
    private val reusableRanking = Ranking()
    @Volatile
    private var hiddenApps: Set<String> = emptySet()
    @Volatile
    private var recallDismissed: Boolean = SettingsManager.RECALL_DISMISSED_NOTIFICATIONS.default
    @Volatile
    private var destroyed = false
    @Volatile
    private var prefs: SharedPreferences? = null
    // Strong reference required because SharedPreferences keeps listeners weakly.
    @Volatile
    private var prefsListener: SharedPreferences.OnSharedPreferenceChangeListener? = null
    /**
     * Tracks group keys whose FLAG_GROUP_SUMMARY was explicitly swiped away by the user so their
     * immediately-following REASON_GROUP_SUMMARY_CANCELED child removals enter the 24h recall buffer.
     * Accessed solely on the single-threaded FIFO [scope].
     */
    private val recentlyDismissedGroups = LinkedHashMap<String, Long>()

    override fun onCreate() {
        super.onCreate()
        val isExcluded: (String) -> Boolean = { pkg ->
            pkg in hiddenApps || NotificationExtractor.isAppLocked(applicationContext, pkg, allowCached = true)
        }
        indexer = NotificationIndexer(
            index = index,
            // The grant is the opt-in: connected but no longer granted (revoked mid-connect), read nothing.
            isOptedIn = { NotificationAccess.isGranted(applicationContext) },
            extract = NotificationExtractor(
                context = applicationContext,
                lockscreenVisibilityOverride = { key -> lockscreenVisibilityOverride(key) },
                // NotificationIndexer already checked `isExcluded` (hidden + App-Locked) before calling extract().
                isHiddenPackage = { false },
                isLockedPackage = { false }
            )::extract,
            unbind = { runCatching { requestUnbind() } },
            isExcludedPackage = isExcluded,
            recallDismissed = { recallDismissed }
        )
        val initPrefs = {
            if (!destroyed) {
                val storedPrefs = runCatching { SettingsManager.storedPrefs(applicationContext) }.getOrNull()
                if (!destroyed && storedPrefs != null) {
                    prefs = storedPrefs
                    hiddenApps = runCatching { storedPrefs[SettingsManager.HIDDEN_APPS] }.getOrNull().orEmpty()
                    recallDismissed = runCatching { storedPrefs[SettingsManager.RECALL_DISMISSED_NOTIFICATIONS] }
                        .getOrDefault(SettingsManager.RECALL_DISMISSED_NOTIFICATIONS.default)
                    if (!recallDismissed) index.clearDismissed()
                    val listener = SharedPreferences.OnSharedPreferenceChangeListener { sp, key ->
                        if (key == null || key == SettingsManager.HIDDEN_APPS.name) {
                            hiddenApps = runCatching { sp[SettingsManager.HIDDEN_APPS] }.getOrDefault(emptySet())
                            scope.launch { indexer.purgeExcluded() }
                        }
                        if (key == null || key == SettingsManager.RECALL_DISMISSED_NOTIFICATIONS.name) {
                            val enabled = runCatching { sp[SettingsManager.RECALL_DISMISSED_NOTIFICATIONS] }
                                .getOrDefault(SettingsManager.RECALL_DISMISSED_NOTIFICATIONS.default)
                            recallDismissed = enabled
                            if (!enabled) scope.launch { index.clearDismissed() }
                        }
                    }
                    prefsListener = listener
                    runCatching { storedPrefs.registerOnSharedPreferenceChangeListener(listener) }
                    if (destroyed) {
                        runCatching { storedPrefs.unregisterOnSharedPreferenceChangeListener(listener) }
                        prefsListener = null
                        prefs = null
                    }
                }
            }
        }
        if (isRobolectricTest) {
            initPrefs()
        } else {
            // Single-threaded FIFO scope guarantees prefs initialize before any queued listener event.
            scope.launch { initPrefs() }
        }
    }

    override fun onListenerConnected() {
        activeListenerRef.set(this)
        val token = indexer.beginSession()
        scope.launch {
            indexer.onConnected(runCatching { activeNotifications?.toList() }.getOrNull().orEmpty(), token)
        }
    }

    override fun onListenerDisconnected() {
        val wasActive = activeListenerRef.compareAndSet(this, null)
        indexer.onDisconnected(clearIndex = wasActive)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn ?: return
        val token = indexer.currentSession()
        scope.launch { indexer.onPosted(sbn, token) }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?, rankingMap: RankingMap?, reason: Int) {
        sbn ?: return
        // Only explicit user dismissals (swipe away, Clear All, Android 17 Notification Bundles, or
        // grouped child removals triggered by a user-dismissed group summary) enter the 24h recall buffer.
        // Profile locks (REASON_PROFILE_TURNED_OFF), lockdown, app cancellations, bans, and clicks are dropped.
        val isDirectUserDismiss = reason == REASON_CANCEL ||
            reason == REASON_CANCEL_ALL ||
            isBundleDismissedReason(reason)
        val isGroupSummary = (sbn.notification?.flags ?: 0) and Notification.FLAG_GROUP_SUMMARY != 0
        val groupKey = sbn.groupKey
        scope.launch {
            if (isGroupSummary) {
                if (isDirectUserDismiss && !groupKey.isNullOrBlank()) {
                    recordDismissedGroup(groupKey)
                }
                indexer.onRemoved(sbn.key, sbn.packageName, recallable = false)
            } else {
                val groupUserDismissed = reason == REASON_GROUP_SUMMARY_CANCELED &&
                    !groupKey.isNullOrBlank() &&
                    isRecentlyDismissedGroup(groupKey)
                indexer.onRemoved(sbn.key, sbn.packageName, recallable = isDirectUserDismiss || groupUserDismissed)
            }
        }
    }

    private fun isBundleDismissedReason(reason: Int): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA &&
            Build.VERSION.SDK_INT_FULL >= Build.VERSION_CODES_FULL.BAKLAVA_1 &&
            reason == REASON_BUNDLE_DISMISSED

    private fun recordDismissedGroup(groupKey: String) {
        val now = SystemClock.elapsedRealtime()
        pruneDismissedGroups(now)
        recentlyDismissedGroups[groupKey] = now
        while (recentlyDismissedGroups.size > MAX_TRACKED_DISMISSED_GROUPS) {
            val oldestKey = recentlyDismissedGroups.entries.firstOrNull()?.key ?: break
            recentlyDismissedGroups.remove(oldestKey)
        }
    }

    private fun isRecentlyDismissedGroup(groupKey: String): Boolean {
        val now = SystemClock.elapsedRealtime()
        pruneDismissedGroups(now)
        val ts = recentlyDismissedGroups[groupKey] ?: return false
        return now - ts <= GROUP_DISMISS_CORRELATION_MS
    }

    private fun pruneDismissedGroups(now: Long) {
        val iter = recentlyDismissedGroups.entries.iterator()
        while (iter.hasNext()) {
            if (now - iter.next().value > GROUP_DISMISS_CORRELATION_MS) iter.remove()
        }
    }

    override fun onNotificationRankingUpdate(rankingMap: RankingMap?) {
        if (!::indexer.isInitialized) return
        scope.launch {
            // Ranking updates can only change lockscreen visibility (VISIBILITY_SECRET), never OS App Lock.
            // Purge in-memory with zero PackageManager IPCs; App Lock is verified live on overlay resume via syncIndex.
            indexer.purgeMatchingEntries { entry ->
                lockscreenVisibilityOverride(entry.key, rankingMap) == Notification.VISIBILITY_SECRET
            }
        }
    }

    override fun onDestroy() {
        destroyed = true
        val wasActive = activeListenerRef.compareAndSet(this, null)
        val listener = prefsListener
        val storedPrefs = prefs
        prefsListener = null
        prefs = null
        if (listener != null && storedPrefs != null) {
            runCatching { storedPrefs.unregisterOnSharedPreferenceChangeListener(listener) }
        }
        if (::indexer.isInitialized) {
            indexer.onDisconnected(clearIndex = wasActive)
        }
        scope.cancel()
        super.onDestroy()
    }

    /** The lock screen visibility the notification's channel (or the user) sets for notification [key], if any. */
    private fun lockscreenVisibilityOverride(key: String, rankingMap: RankingMap? = currentRanking): Int = runCatching {
        if (rankingMap?.getRanking(key, reusableRanking) == true) reusableRanking.lockscreenVisibilityOverride else null
    }.getOrNull() ?: NotificationListenerService.Ranking.VISIBILITY_NO_OVERRIDE

    companion object {
        private const val GROUP_DISMISS_CORRELATION_MS = 2_500L
        private const val MAX_TRACKED_DISMISSED_GROUPS = 32

        private val activeListenerRef = java.util.concurrent.atomic.AtomicReference<NotificationAccessListener?>(null)

        internal val isConnected: Boolean
            get() = activeListenerRef.get() != null

        /** Cancels a live clearable notification by [key] when the listener is actively connected. */
        internal fun dismissActive(key: String): Boolean {
            val service = activeListenerRef.get() ?: return false
            return runCatching {
                service.cancelNotification(key)
                true
            }.getOrDefault(false)
        }

        fun component(context: Context) = ComponentName(context, NotificationAccessListener::class.java)
    }
}

/**
 * The listener's decisions, apart from Android so they can be tested: index only while the user has opted in, and
 * forget everything when the listener disconnects (access revoked) or the opt-in goes.
 */
internal class NotificationIndexer(
    private val index: NotificationIndex,
    private val isOptedIn: () -> Boolean,
    private val extract: (StatusBarNotification) -> IndexedNotification?,
    private val unbind: () -> Unit,
    private val isExcludedPackage: (String) -> Boolean = { false },
    private val recallDismissed: () -> Boolean = { false }
) {
    private val lock = Any()
    /** Monotonic session token bumped on connect/disconnect so a stale async connect cannot repopulate after disconnect. */
    private val session = java.util.concurrent.atomic.AtomicLong(0L)
    /** False once disconnected, so a notification still queued from before can't land in the cleared index. */
    @Volatile private var connected = false

    fun beginSession(): Long = session.incrementAndGet()

    fun currentSession(): Long = session.get()

    fun onConnected(active: List<StatusBarNotification>, sessionToken: Long = beginSession()) {
        if (session.get() != sessionToken) return
        if (!isOptedIn()) {
            synchronized(lock) {
                if (session.get() != sessionToken) return
                connected = false
                index.clear()
            }
            unbind()
            return
        }
        val excludedCache = HashMap<String, Boolean>(active.size)
        val entries = active.mapNotNull { sbn ->
            val excluded = excludedCache.getOrPut(sbn.packageName) { isExcludedPackage(sbn.packageName) }
            if (excluded) null else runCatching { extract(sbn) }.getOrNull()
        }
        // Re-check opt-in outside the lock so NotificationManager IPC never stalls Main-thread disconnect.
        val stillOptedIn = isOptedIn()
        synchronized(lock) {
            if (session.get() != sessionToken) return
            if (!stillOptedIn) {
                connected = false
                index.clear()
                return
            }
            connected = true
            index.replaceAll(entries)
        }
    }

    fun onPosted(sbn: StatusBarNotification, sessionToken: Long = session.get()) {
        // Trust `connected` (maintained by onConnected/onDisconnected/onOptInChanged and UI syncIndex) instead of
        // repeating a NotificationManager.isNotificationListenerAccessGranted Binder IPC on every notification.
        if (!connected || session.get() != sessionToken) return
        if (isExcludedPackage(sbn.packageName)) {
            synchronized(lock) {
                if (!connected || session.get() != sessionToken) return
                index.removePackage(sbn.packageName)
            }
            return
        }
        val entry = runCatching { extract(sbn) }.getOrNull()
        synchronized(lock) {
            if (!connected || session.get() != sessionToken) return
            if (entry != null) index.post(entry) else index.remove(sbn.key)
        }
    }

    fun onRemoved(key: String, packageName: String? = null, recallable: Boolean = false) {
        val excluded = packageName != null && recallable && isExcludedPackage(packageName)
        synchronized(lock) {
            if (!connected) return
            if (recallable && !excluded && recallDismissed()) {
                index.markDismissed(key)
            } else {
                index.remove(key)
            }
        }
    }

    /** Purges cached active and dismissed notifications matching [isEntryExcluded] without PackageManager IPCs. */
    fun purgeMatchingEntries(isEntryExcluded: (IndexedNotification) -> Boolean) {
        synchronized(lock) {
            index.removeWhere(isEntryExcluded)
        }
    }

    /** Purges cached active and dismissed notifications for hidden/App-Locked packages or entries matching [isEntryExcluded]. */
    fun purgeExcluded(isEntryExcluded: (IndexedNotification) -> Boolean = { false }) {
        // Evaluate PackageManager IPCs outside the lock once per distinct package so onDisconnected() never stalls.
        val activeSnapshot = index.entries.value
        val dismissedSnapshot = index.dismissed.value
        if (activeSnapshot.isEmpty() && dismissedSnapshot.isEmpty()) return
        val distinctPackages = HashSet<String>(activeSnapshot.size + dismissedSnapshot.size)
        for (entry in activeSnapshot) distinctPackages.add(entry.packageName)
        for (entry in dismissedSnapshot) distinctPackages.add(entry.packageName)
        val excludedPackages = HashSet<String>()
        for (pkg in distinctPackages) {
            if (isExcludedPackage(pkg)) excludedPackages.add(pkg)
        }
        synchronized(lock) {
            index.removeWhere { entry -> entry.packageName in excludedPackages || isEntryExcluded(entry) }
        }
    }

    fun onDisconnected(clearIndex: Boolean = true) {
        synchronized(lock) {
            session.incrementAndGet()
            connected = false
            if (clearIndex) index.clear()
        }
    }

    fun onOptInChanged(on: Boolean) {
        if (on) return
        onDisconnected()
        unbind()
    }
}

/**
 * Turns a notification into what the index keeps, or null for one it leaves out. [lockscreenVisibilityOverride] is
 * the lock screen visibility a notification's channel or the user sets for it, by key
 * ([NotificationListenerService.Ranking.VISIBILITY_NO_OVERRIDE] for none).
 */
internal class NotificationExtractor(
    private val context: Context,
    private val lockscreenVisibilityOverride: (String) -> Int = { NotificationListenerService.Ranking.VISIBILITY_NO_OVERRIDE },
    private val isHiddenPackage: (String) -> Boolean = { pkg ->
        runCatching { pkg in SettingsManager.storedPrefs(context)[SettingsManager.HIDDEN_APPS] }.getOrDefault(false)
    },
    private val isLockedPackage: (String) -> Boolean = { pkg -> isAppLocked(context, pkg) }
) {

    private val labels = HashMap<Pair<android.os.UserHandle?, String>, String>()

    /** Apps that run timers and stopwatches: whatever opens timers, plus the clocks phones ship with. */
    private val clockPackages: Set<String> by lazy {
        val resolved = runCatching {
            context.packageManager.queryIntentActivities(Intent(AlarmClock.ACTION_SHOW_TIMERS), PackageManager.MATCH_DEFAULT_ONLY)
                .map { it.activityInfo.packageName }
        }.getOrNull().orEmpty()
        resolved.toSet() + KNOWN_CLOCKS
    }

    fun extract(sbn: StatusBarNotification): IndexedNotification? {
        if (sbn.packageName == context.packageName) return null
        val user = sbn.user
        val isPersonal = user == null || user == android.os.Process.myUserHandle()
        if (!isPersonal && !isAllowedSecondaryProfile(context, user)) return null
        if (isHiddenPackage(sbn.packageName)) return null
        val notification = sbn.notification ?: return null
        // Cheap in-memory checks before any PackageManager / Ranking IPC or label lookups.
        if (notification.visibility == Notification.VISIBILITY_SECRET) return null
        if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return null
        val extras = notification.extras ?: Bundle.EMPTY
        // Third-party notifications can carry custom Parcelables in extras that fail during Bundle.unparcel().
        val hasMediaSession = runCatching { extras.containsKey(Notification.EXTRA_MEDIA_SESSION) }.getOrElse { return null }
        if (hasMediaSession) return null
        if (lockscreenVisibilityOverride(sbn.key) == Notification.VISIBILITY_SECRET) return null
        if (isLockedPackage(sbn.packageName)) return null
        return extractChecked(
            key = sbn.key,
            packageName = sbn.packageName,
            appLabel = label(sbn.packageName, user, isPersonal),
            postedAt = sbn.postTime,
            notification = notification,
            extras = extras,
            clockPackages = clockPackages,
            bootTime = System.currentTimeMillis() - SystemClock.elapsedRealtime(),
            isPersonalProfile = isPersonal,
            userHandle = user,
            isClearable = sbn.isClearable
        )
    }

    private fun label(packageName: String, user: android.os.UserHandle?, isPersonal: Boolean): String {
        val cacheKey = (if (isPersonal) null else user) to packageName
        labels[cacheKey]?.let { return it }
        val resolved = runCatching {
            val pm = context.packageManager
            if (!isPersonal && user != null) {
                val launcherApps = context.getSystemService(android.content.pm.LauncherApps::class.java)
                val appInfo = runCatching { launcherApps?.getApplicationInfo(packageName, 0, user) }.getOrNull()
                if (appInfo != null) {
                    pm.getApplicationLabel(appInfo).toString().takeIf { it.isNotBlank() }
                } else {
                    runCatching { launcherApps?.getActivityList(packageName, user)?.firstOrNull()?.label?.toString() }
                        .getOrNull()?.takeIf { it.isNotBlank() }
                }
            } else {
                pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString().takeIf { it.isNotBlank() }
            }
        }.getOrNull()
        if (resolved != null) {
            labels[cacheKey] = resolved
            return resolved
        }
        return packageName
    }

    companion object {
        /**
         * Fails closed for non-personal profiles: Private Space notifications are never indexed, and
         * Work/Clone notifications are allowed only while that profile is unlocked and not in quiet mode.
         */
        internal fun isAllowedSecondaryProfile(context: Context, user: android.os.UserHandle?): Boolean {
            if (user == null || user == android.os.Process.myUserHandle()) return true
            val userManager = runCatching { context.getSystemService(android.os.UserManager::class.java) }.getOrNull()
                ?: return false
            val unlockedAndActive = runCatching {
                userManager.isUserUnlocked(user) && !userManager.isQuietModeEnabled(user)
            }.getOrDefault(false)
            if (!unlockedAndActive) return false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                val launcherApps = runCatching { context.getSystemService(android.content.pm.LauncherApps::class.java) }.getOrNull()
                    ?: return false
                val userType = runCatching { launcherApps.getLauncherUserInfo(user)?.userType }.getOrNull()
                    ?: return false
                if (userType == "android.os.usertype.profile.PRIVATE") return false
                if (userType != "android.os.usertype.profile.MANAGED" &&
                    userType != "android.os.usertype.profile.CLONE"
                ) return false
            }
            return true
        }

        private const val APP_LOCK_CACHE_TTL_MS = 15_000L

        private data class CachedAppLock(val locked: Boolean, val sampledAtMs: Long)

        private val appLockCache = java.util.concurrent.ConcurrentHashMap<String, CachedAppLock>()

        /**
         * Android 17 QPR2 / Android 18+ native App Lock: notifications from OS-locked apps must never be indexed into
         * unauthenticated search results.
         *
         * Live by default so resume-time purges (`NotificationAccess.syncIndex`, shortcut purges, and shortcut scans)
         * immediately reflect a newly locked app. High-frequency background notification events may pass
         * [allowCached] = true for a short TTL cache; lookup failures are never cached.
         */
        internal fun isAppLocked(context: Context, packageName: String, allowCached: Boolean = false): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.CINNAMON_BUN ||
                Build.VERSION.SDK_INT_FULL < Build.VERSION_CODES_FULL.CINNAMON_BUN_2
            ) return false
            val nowMs = SystemClock.elapsedRealtime()
            if (allowCached) {
                val cached = appLockCache[packageName]
                if (cached != null && nowMs >= cached.sampledAtMs && (nowMs - cached.sampledAtMs) <= APP_LOCK_CACHE_TTL_MS) {
                    return cached.locked
                }
            }
            val result = runCatching {
                val flags = PackageManager.ApplicationInfoFlags.of(PackageManager.GET_APP_LOCK_INFO)
                context.packageManager.getApplicationInfo(packageName, flags).isAppLockEnabled
            }.getOrNull() ?: return false
            if (appLockCache.size >= 256 && !appLockCache.containsKey(packageName)) {
                appLockCache.entries.removeIf { (_, entry) -> nowMs - entry.sampledAtMs > APP_LOCK_CACHE_TTL_MS }
            }
            appLockCache[packageName] = CachedAppLock(result, nowMs)
            return result
        }
        private val KNOWN_CLOCKS = setOf(
            "com.google.android.deskclock", "com.android.deskclock", "com.sec.android.app.clockpackage",
            "com.oneplus.deskclock", "com.motorola.timeweatherwidget"
        )
        /** Long enough for any message preview; a huge notification can't swell the index. */
        private const val MAX_TEXT = 1_000
        private const val MESSAGES_KEPT = 3

        /**
         * The index entry for [notification], or null for what search leaves out: secret notifications (one-time
         * codes, banking: their app or channel keeps them off the lock screen altogether), group summaries (their
         * children are indexed), media players (Media Controls show those), one-time sign-in codes whatever their
         * visibility ([looksLikeOneTimeCode]) and notifications with no words or timer. Other private notifications
         * (every notification's default) are indexed: that only hides their content on a lock screen set to hide it.
         * [bootTime] is the wall-clock time the phone started, to place a timer Android 17 counts in time since boot.
         */
        fun fromNotification(
            key: String,
            packageName: String,
            appLabel: String,
            postedAt: Long,
            notification: Notification,
            clockPackages: Set<String>,
            lockscreenVisibilityOverride: Int = NotificationListenerService.Ranking.VISIBILITY_NO_OVERRIDE,
            bootTime: Long = 0L
        ): IndexedNotification? {
            if (notification.visibility == Notification.VISIBILITY_SECRET) return null
            if (lockscreenVisibilityOverride == Notification.VISIBILITY_SECRET) return null
            if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return null
            val extras = notification.extras ?: Bundle.EMPTY
            // Third-party notifications can carry custom Parcelables in extras that fail during Bundle.unparcel().
            val hasMediaSession = runCatching { extras.containsKey(Notification.EXTRA_MEDIA_SESSION) }.getOrElse { return null }
            if (hasMediaSession) return null
            return extractChecked(key, packageName, appLabel, postedAt, notification, extras, clockPackages, bootTime)
        }

        private fun extractChecked(
            key: String,
            packageName: String,
            appLabel: String,
            postedAt: Long,
            notification: Notification,
            extras: Bundle,
            clockPackages: Set<String>,
            bootTime: Long,
            isPersonalProfile: Boolean = true,
            userHandle: android.os.UserHandle? = null,
            isClearable: Boolean = true
        ): IndexedNotification? {
            val messages = messagesOf(extras)
            val chronometer = chronometerOf(notification, packageName, clockPackages, bootTime, postedAt = postedAt)
            val isOngoingOrProgress = (notification.flags and (Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE)) != 0 ||
                runCatching {
                    extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0) > 0 ||
                        extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false)
                }.getOrDefault(false)
            // Android 17's Clock posts no title: the timer's name ("10m Timer") is the label of its time.
            val title = runCatching {
                (extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)
                    ?: extras.getCharSequence(Notification.EXTRA_TITLE_BIG)
                    ?: extras.getCharSequence(Notification.EXTRA_TITLE)
                    ?: chronometer?.let { timerMetricOf(extras)?.getCharSequence(METRIC_LABEL) })?.toString()?.trim().orEmpty()
            }.getOrElse { return null }
            val lines = runCatching { extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.joinToString("\n").orEmpty() }
                .getOrDefault("")
            val body = runCatching {
                (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))
                    ?.toString().orEmpty()
            }.getOrDefault("")
            val whole = when {
                messages.isNotEmpty() -> messages.joinToString("\n")
                lines.isNotBlank() -> lines
                else -> body
            }.trim()
            // Codes are often posted only as private, which hides them on the lock screen but not from search. Read
            // before the cut and in each message alone, so no length of thread or message hides one from the check.
            if (looksLikeOneTimeCode("$title\n$whole") || messages.any { looksLikeOneTimeCode(it) }) return null
            val text = whole.take(MAX_TEXT)
            if (title.isEmpty() && text.isEmpty() && chronometer == null) return null
            val (replyAction, triageActions) = extractActions(notification)
            val senderHint = extractSenderUriHint(extras)
            return IndexedNotification(
                key = key,
                packageName = packageName,
                appLabel = appLabel,
                title = title.take(MAX_TEXT),
                text = text,
                postedAt = postedAt,
                category = notification.category,
                contentIntent = notification.contentIntent,
                chronometer = chronometer,
                newest = messages.lastOrNull()?.trim()?.take(MAX_TEXT) ?: text,
                isOngoingOrProgress = isOngoingOrProgress,
                isPersonalProfile = isPersonalProfile,
                userHandle = userHandle,
                replyAction = replyAction,
                triageActions = triageActions,
                isClearable = isClearable && !isOngoingOrProgress,
                senderUriHint = senderHint
            )
        }

        /**
         * Extracts an inline RemoteInput reply capability plus up to 2 safe non-destructive triage actions
         * (Mark as read, Archive) from [notification]. Destructive actions (Delete, Block, Unsubscribe) are never kept.
         */
        private fun extractActions(
            notification: Notification
        ): Pair<IndexedNotification.ReplyAction?, List<IndexedNotification.QuickAction>> {
            val actions = notification.actions ?: return null to emptyList()
            var reply: IndexedNotification.ReplyAction? = null
            val triage = ArrayList<IndexedNotification.QuickAction>(2)
            val seenKinds = HashSet<IndexedNotification.QuickActionKind>(2)
            for (action in actions) {
                val pending = action?.actionIntent ?: continue
                val remoteInputs = action.remoteInputs
                if (reply == null && !remoteInputs.isNullOrEmpty() && !pending.isImmutable) {
                    val ri = remoteInputs.firstOrNull { it != null && it.resultKey?.isNotBlank() == true }
                    val key = ri?.resultKey?.takeIf { it.isNotBlank() }
                    if (ri != null && key != null) {
                        val choices = ri.choices
                            ?.mapNotNull { it?.toString()?.trim()?.takeIf { s -> s.isNotEmpty() && s.length <= 48 } }
                            ?.distinct()
                            ?.take(3)
                            .orEmpty()
                        if (ri.allowFreeFormInput || choices.isNotEmpty()) {
                            val label = action.title?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: "Reply"
                            reply = IndexedNotification.ReplyAction(
                                label = label,
                                pendingIntent = pending,
                                resultKey = key,
                                choices = choices,
                                allowFreeFormInput = ri.allowFreeFormInput
                            )
                            continue
                        }
                    }
                }
                if (!remoteInputs.isNullOrEmpty() || triage.size >= 2) continue
                val rawTitle = action.title?.toString()?.trim().orEmpty()
                val lower = rawTitle.lowercase(java.util.Locale.ROOT)
                val kind = when {
                    action.semanticAction == Notification.Action.SEMANTIC_ACTION_MARK_AS_READ ->
                        IndexedNotification.QuickActionKind.MARK_READ
                    action.semanticAction == Notification.Action.SEMANTIC_ACTION_ARCHIVE ->
                        IndexedNotification.QuickActionKind.ARCHIVE
                    lower == "mark as read" || lower == "mark read" ->
                        IndexedNotification.QuickActionKind.MARK_READ
                    lower == "archive" ->
                        IndexedNotification.QuickActionKind.ARCHIVE
                    else -> null
                } ?: continue
                if (seenKinds.add(kind)) {
                    val cleanLabel = when (kind) {
                        IndexedNotification.QuickActionKind.MARK_READ -> "Mark read"
                        IndexedNotification.QuickActionKind.ARCHIVE -> "Archive"
                    }
                    triage.add(IndexedNotification.QuickAction(cleanLabel, kind, pending))
                }
            }
            return reply to triage
        }

        /** Reads an optional sender URI (`mailto:...` or `tel:...`) from Android's Person metadata for Person Hub matching. */
        private fun extractSenderUriHint(extras: Bundle): String = runCatching {
            @Suppress("DEPRECATION")
            val people = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                extras.getParcelableArrayList(Notification.EXTRA_PEOPLE_LIST, android.app.Person::class.java)
            } else {
                extras.getParcelableArrayList(Notification.EXTRA_PEOPLE_LIST)
            }
            val uri = people?.firstNotNullOfOrNull { it?.uri?.trim()?.takeIf { u -> u.startsWith("mailto:", true) || u.startsWith("tel:", true) } }
            uri.orEmpty()
        }.getOrDefault("")

        /**
         * A code's digits, in any script ("482913", Arabic "٤٨٢٩١٣", Hindi "४८२९१३"): 4 to 8 of them, grouped 3-3,
         * 4-4, 2-2-2 or one by one ("1 2 3 4 5 6"), or Google's "G-123456".
         */
        private const val DIGITS = "(?:G-\\p{Nd}{5,8}|\\p{Nd}{3}[ -]\\p{Nd}{3}|\\p{Nd}{4}[ -]\\p{Nd}{4}|" +
            "\\p{Nd}{2} \\p{Nd}{2} \\p{Nd}{2}|\\p{Nd}(?: \\p{Nd}){3,7}|\\p{Nd}{4,8})"
        /**
         * A code not part of a longer number; a word may run into it ("OTP-482913"), a number can't ("555-1234"), nor a
         * decimal point (the "37.4219,-122.0840" of a dropped pin).
         */
        /** Deferred holder for OTP detection regexes so calling [isAppLocked] never triggers regex compilation. */
        private object OtpPatterns {
            val CODE = Regex("(?<!\\p{N})(?<!\\p{N}-)(?<!\\p{N}[.,])$DIGITS(?!\\p{N})(?![.,]\\p{N})")
            val ADDRESS_AFTER = Regex(
                "^\\s+(?:\\p{Lu}\\p{L}*\\.?\\s+){1,3}(?:St|Street|Ave|Avenue|Rd|Road|Blvd|Boulevard|Dr|Drive|Ln|Lane|Way|" +
                    "Pkwy|Parkway|Ct|Court|Pl|Place|Hwy|Highway|Sq|Square|Ter|Terrace|Cres|Crescent)(?!\\p{L})"
            )
            val PLACE_BEFORE = Regex(
                "(?<!\\p{L})(?:room|rm|suite|ste|gate|unit|apt|flat|floor|platform|flight|at)\\.?\\s*#?\\s*$",
                RegexOption.IGNORE_CASE
            )
            val SHOPPING_WORD = Regex(
                "(?<!\\p{L})(?:checkout|check out|discount|promo|coupon|voucher|sale|free shipping|\\d+\\s?% off|off your|" +
                    "off orders?|save \\d+)(?!\\p{L})",
                RegexOption.IGNORE_CASE
            )
            val PLAIN_CODE_WORD = Regex("codes?", RegexOption.IGNORE_CASE)
            val PROMO_CODE = Regex("[A-Z]+\\d+(?:OFF)?|\\d+[A-Z]+")
            val DROPPED_PIN = Regex("(?<!\\p{L})dropped\\s+pin(?!\\p{L})", RegexOption.IGNORE_CASE)
            val GOOGLE_CODE = Regex("(?<![\\p{L}\\p{N}])G-\\p{Nd}{5,8}(?![\\p{N}])")
            val SIGN_IN_PROMPT = Regex(
                "(?<!\\p{L})(?:enter|use|type)\\s+$DIGITS(?!\\p{N})\\s+to\\s+(?:sign|log)[- ]?in(?!\\p{L})",
                RegexOption.IGNORE_CASE
            )
            val LETTERS_CODE = Regex(
                "(?<![\\p{L}\\p{N}-])(?=[A-Z\\d-]*\\d)(?=[A-Z\\d-]*[A-Z])(?:[A-Z\\d]{4,8}|[A-Z\\d]{3,4}-[A-Z\\d]{3,4})(?![\\p{L}\\p{N}-])"
            )
            val CODE_WORD = Regex(
                "(?<![\\p{L}\\p{M}\\p{N}])(?:" +
                    "otp|passcode|verification|verify|one[- ]?time|2fa|two[- ]factor|pin|clave|token|authentication|" +
                    "temporary password|einmalpasswort|m[ãa] x[áa]c (?:th[ựu]c|nh[ậa]n|minh)|(?:ה)?קוד|" +
                    "mot de passe [àa] usage unique|do[ğg]rulama|(?:ال)?رمز(?:ك|كم)?|كود|कोड|ओटीपी|код(?:а|у|ом|ы)?|" +
                    "\\p{L}*(?:codes?|kod(?:u|y|e|em|un|um|unuz)?|codic[ei]|c[oó]digos?)" +
                    ")(?![\\p{L}\\p{M}\\p{N}])" +
                    "|验证码|驗證碼|校验码|校驗碼|动态码|動態碼|認証コード|確認コード|認証番号|確認番号|인증\\s?(?:번호|코드)",
                RegexOption.IGNORE_CASE
            )
            val NOT_SIGN_IN_CODE = Regex(
                "(?<![\\p{L}\\p{N}])(?:(?:bar|post(?:al)?|zip|promo|qr|area|dress|country|source|discount|coupon|voucher|gift|pin|" +
                    "error|status|course|tax|product|tracking)[ -]?|uni|en|de)codes?(?![\\p{L}\\p{N}])",
                RegexOption.IGNORE_CASE
            )
            val PIN_CODE = Regex("(?<![\\p{L}\\p{N}])pin[ -]codes?(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)
            val DELIVERY_WORD = Regex("(?<!\\p{L})(?:deliver\\p{L}*|address\\p{L}*|courier|shipping|parcel|postal)(?!\\p{L})", RegexOption.IGNORE_CASE)
            val POSTAL_PIN = Regex("(?<!\\p{N})[1-9]\\p{Nd}{2} ?\\p{Nd}{3}(?!\\p{N})")
            val ACCESS_WORD = Regex("(?<!\\p{L})(?:share|locker|agent|pick ?up|collect\\p{L}*|unlock|open)(?!\\p{L})", RegexOption.IGNORE_CASE)
        }
        /** How far apart a code and its word may be and still be one sign-in code. */
        private const val CODE_WORD_REACH = 40
        /** How far after its word a letters-and-digits code may start: "code: K7P-2Q9", "code is A1B2C3". */
        private const val LABEL_REACH = 6

        /**
         * Whether [text] holds a one-time sign-in code: a code ("482913", "482 913", "G-482913") within
         * [CODE_WORD_REACH] characters of a word saying so ([OtpPatterns.CODE_WORD]: code, OTP, verification, código, код, 验证码...),
         * a letters-and-digits code right after one ("code: K7P-2Q9"), or "Enter 482913 to sign in". Kept narrow so
         * "Your order 123456 has shipped", "Your zip code 94103" and a delivery's "pincode 560001" are still found, as
         * are a shop's "Use code FALL2026 at checkout", a "Dropped pin" and an address ("verify 1600 Amphitheatre Pkwy").
         */
        internal fun looksLikeOneTimeCode(text: String): Boolean {
            if (text.none { it.isDigit() }) return false
            if (OtpPatterns.GOOGLE_CODE.containsMatchIn(text) || OtpPatterns.SIGN_IN_PROMPT.containsMatchIn(text)) return true
            val rawWords = OtpPatterns.CODE_WORD.findAll(text).toList()
            if (rawWords.isEmpty()) return false
            var postalComputed = false
            var postal = false
            fun isPostal(): Boolean {
                if (!postalComputed) {
                    postalComputed = true
                    postal = OtpPatterns.DELIVERY_WORD.containsMatchIn(text) &&
                        OtpPatterns.POSTAL_PIN.containsMatchIn(text) &&
                        !OtpPatterns.ACCESS_WORD.containsMatchIn(text)
                }
                return postal
            }
            val notSignIn = OtpPatterns.NOT_SIGN_IN_CODE.findAll(text).map { it.range }
                .filter { range -> !OtpPatterns.PIN_CODE.matches(text.substring(range)) || isPostal() }.toList()
            val droppedPins = OtpPatterns.DROPPED_PIN.findAll(text).map { it.range }.toList()
            val words = rawWords.filterNot { word ->
                notSignIn.any { word.range.first in it } || droppedPins.any { word.range.first in it }
            }
            if (words.isEmpty()) return false
            // Beside a shop's offer a plain "code" is a promo code ("FALL2026"); a code of digits alone is still one.
            val shopping = OtpPatterns.SHOPPING_WORD.containsMatchIn(text)
            fun isPromoWord(word: MatchResult) = shopping && OtpPatterns.PLAIN_CODE_WORD.matches(word.value)
            val digits = OtpPatterns.CODE.findAll(text).filterNot { code ->
                OtpPatterns.ADDRESS_AFTER.containsMatchIn(text.substring(code.range.last + 1)) ||
                    OtpPatterns.PLACE_BEFORE.containsMatchIn(text.substring(0, code.range.first))
            }.any { code ->
                val runIntoWord = code.range.first > 0 && text[code.range.first - 1].isLetter()
                words.any { match ->
                    val word = match.range
                    val gap = if (word.first > code.range.last) word.first - code.range.last else code.range.first - word.last
                    gap <= CODE_WORD_REACH && !(runIntoWord && isPromoWord(match))
                }
            }
            // A promo code is a word and a number ("FALL2026", "BF2026"); one that mixes them ("A1B2C3") is a sign-in
            // code even beside a shop's offer.
            return digits || OtpPatterns.LETTERS_CODE.findAll(text).any { code ->
                words.any { match ->
                    val word = match.range
                    !(isPromoWord(match) && OtpPatterns.PROMO_CODE.matches(code.value)) && word.last < code.range.first &&
                        code.range.first - word.last <= LABEL_REACH
                }
            }
        }

        /** The last few messages of a conversation, "Sender: text" where the sender is named. */
        private fun messagesOf(extras: Bundle): List<String> {
            @Suppress("DEPRECATION")
            val parcels = runCatching { extras.getParcelableArray(Notification.EXTRA_MESSAGES) }.getOrNull() ?: return emptyList()
            return parcels.mapNotNull { runCatching { (it as? Bundle)?.getCharSequence("text")?.toString() }.getOrNull() }.takeLast(MESSAGES_KEPT)
        }

        /**
         * A clock app's running timer (counting down) or stopwatch (counting up). Read from its chronometer, or, on
         * Android 17, from its MetricStyle time ([timerMetricOf]), which may count in time since boot: [bootTime] is
         * the wall-clock time the phone started. A paused timer has no running time and is left out, as before.
         */
        fun chronometerOf(
            notification: Notification,
            packageName: String,
            clockPackages: Set<String>,
            bootTime: Long = 0L,
            postedAt: Long = 0L
        ): IndexedNotification.Chronometer? {
            val extras = notification.extras ?: return null
            val fromClock = packageName in clockPackages || notification.category == Notification.CATEGORY_STOPWATCH
            if (!fromClock) return null
            return runCatching {
                if (extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER)) {
                    val rawWhen = notification.`when`
                    return@runCatching IndexedNotification.Chronometer(
                        countDown = extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN),
                        baseTime = if (rawWhen > 0L) rawWhen else postedAt
                    )
                }
                val time = timerMetricOf(extras)?.getBundle(METRIC_VALUE) ?: return@runCatching null
                val baseTime = if (time.containsKey(TIME_ZERO)) time.getLong(TIME_ZERO) else bootTime + time.getLong(TIME_ZERO_ELAPSED)
                IndexedNotification.Chronometer(countDown = time.getBoolean(TIME_COUNT_DOWN), baseTime = baseTime)
            }.getOrNull()
        }

        /**
         * The running time among a MetricStyle notification's metrics, the one it marks most important first.
         * Android 17's Clock posts its timer this way with no chronometer, as
         * `android.metrics=[Bundle{label=10m Timer, value=Bundle{zeroElapsedRealtime=6895293, countDown=true, ...}}]`;
         * paused, the value holds `pausedDuration` instead.
         */
        private fun timerMetricOf(extras: Bundle): Bundle? {
            @Suppress("DEPRECATION")
            val metrics = runCatching { extras.getParcelableArrayList<Bundle>(EXTRA_METRICS) }.getOrNull() ?: return null
            val critical = metrics.getOrNull(extras.getInt(EXTRA_CRITICAL_METRIC, -1))
            return (listOfNotNull(critical) + metrics).firstOrNull { metric ->
                val time = runCatching { metric.getBundle(METRIC_VALUE) }.getOrNull() ?: return@firstOrNull false
                time.containsKey(TIME_COUNT_DOWN) && (time.containsKey(TIME_ZERO) || time.containsKey(TIME_ZERO_ELAPSED))
            }
        }

        // Android 17's MetricStyle extras (Notification.Metric and Metric.TimeDifference), read as plain bundles.
        private const val EXTRA_METRICS = "android.metrics"
        private const val EXTRA_CRITICAL_METRIC = "android.metrics.criticalIndex"
        private const val METRIC_LABEL = "label"
        private const val METRIC_VALUE = "value"
        /** When the time reaches zero (or a stopwatch started): wall-clock or since-boot milliseconds. */
        private const val TIME_ZERO = "zeroTime"
        private const val TIME_ZERO_ELAPSED = "zeroElapsedRealtime"
        private const val TIME_COUNT_DOWN = "countDown"
    }
}
