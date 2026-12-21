package com.pixel.intelligentsearch.core.glance

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.service.notification.NotificationListenerService
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.get

/**
 * Notification Access, the one grant behind notification search, At a Glance's timers and its Media Controls: the
 * app's single listener ([component]), whether it is granted, where to grant it, and connecting it. There is no switch
 * of the app's own: the grant on Android's Notification Access screen turns it all on, and taking it back there turns
 * it all off.
 */
object NotificationAccess {

    /** Last observed grant state in this process so screens avoid a 1-frame layout shift before IO check completes. */
    @Volatile
    var lastKnownGranted: Boolean? = null
        private set

    /** The app's one notification listener, which Android's Notification Access screen lists and grants. */
    fun component(context: Context): ComponentName = NotificationAccessListener.component(context)

    /** Whether the user has granted this app notification access on Android's Notification Access screen. */
    fun isGranted(context: Context): Boolean = runCatching {
        context.getSystemService(NotificationManager::class.java)
            ?.isNotificationListenerAccessGranted(component(context)) == true
    }.getOrDefault(false).also { lastKnownGranted = it }

    /** Android's page for granting this app's listener, or the list of all listeners where the page is missing. */
    fun settingsIntents(context: Context): List<Intent> = listOf(
        Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
            .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component(context).flattenToString()),
        Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
    ).map { it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }

    /** Access was just granted (or something needs the listener): asks Android to connect it if granted and not already connected. */
    fun start(context: Context) {
        if (!NotificationAccessListener.isConnected && isGranted(context)) {
            runCatching { NotificationListenerService.requestRebind(component(context)) }
        }
    }

    /**
     * Brings the index in line with Android's grant and current privacy exclusions, as the search opens:
     * whatever was read is forgotten the moment access is revoked, and notifications from hidden or OS
     * App-Locked packages are purged immediately so locked text never lingers in memory.
     */
    fun syncIndex(
        context: Context,
        index: NotificationIndex,
        isAppLocked: (String) -> Boolean = { pkg -> NotificationExtractor.isAppLocked(context, pkg) }
    ) {
        if (!isGranted(context)) {
            index.clear()
            return
        }
        val storedPrefs = runCatching { SettingsManager.storedPrefs(context) }.getOrNull()
        val hidden = storedPrefs?.let { runCatching { it[SettingsManager.HIDDEN_APPS] }.getOrNull() }
            .orEmpty()
        val recallEnabled = storedPrefs?.let {
            runCatching { it[SettingsManager.RECALL_DISMISSED_NOTIFICATIONS] }.getOrNull()
        } ?: SettingsManager.RECALL_DISMISSED_NOTIFICATIONS.default
        if (!recallEnabled) {
            index.clearDismissed()
        } else {
            index.pruneExpiredDismissed()
        }
        // Pre-evaluate OS App Lock and profile Binder IPCs outside NotificationIndex.stateLock
        // so Main-thread listener disconnect/clear never contends on IPC.
        val activeSnapshot = index.entries.value
        val dismissedSnapshot = index.dismissed.value
        if (activeSnapshot.isEmpty() && dismissedSnapshot.isEmpty()) return
        val distinctPackages = HashSet<String>(activeSnapshot.size + dismissedSnapshot.size)
        val distinctHandles = HashSet<android.os.UserHandle>(2)
        for (entry in activeSnapshot) {
            distinctPackages.add(entry.packageName)
            entry.userHandle?.let(distinctHandles::add)
        }
        for (entry in dismissedSnapshot) {
            distinctPackages.add(entry.packageName)
            entry.userHandle?.let(distinctHandles::add)
        }
        val excludedPackages = HashSet<String>()
        for (pkg in distinctPackages) {
            if (pkg in hidden || isAppLocked(pkg)) excludedPackages.add(pkg)
        }
        val blockedProfiles = HashSet<android.os.UserHandle>()
        for (handle in distinctHandles) {
            if (!NotificationExtractor.isAllowedSecondaryProfile(context, handle)) blockedProfiles.add(handle)
        }
        if (excludedPackages.isEmpty() && blockedProfiles.isEmpty()) return
        index.removeWhere { entry ->
            entry.packageName in excludedPackages ||
                (entry.userHandle != null && entry.userHandle in blockedProfiles)
        }
    }
}
