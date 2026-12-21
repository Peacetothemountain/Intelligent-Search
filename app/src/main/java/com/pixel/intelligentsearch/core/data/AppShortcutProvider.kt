package com.pixel.intelligentsearch.core.data

import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.content.pm.ShortcutInfo
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.util.Log
import com.pixel.intelligentsearch.core.glance.NotificationExtractor
import com.pixel.intelligentsearch.core.system.launchSafeIntent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Loads and launches searchable app shortcuts from Android's [LauncherApps.getShortcuts]
 * (when Intelligent Search holds shortcut host permission, e.g. as default assistant or launcher)
 * and supplements missing apps with verified exported [AppAction] intents.
 *
 * Strictly enforces hidden-app, OS App-Lock, and locked Private Space exclusions so private
 * or hidden shortcuts never appear in search results.
 *
 * Engineered by NG Designs.
 */
object AppShortcutProvider {

    private const val TAG = "AppShortcutProvider"
    private const val MAX_SHORTCUTS_PER_APP = 6
    private const val MAX_TOTAL_SHORTCUTS = 300

    /** Whether Android currently grants this app shortcut-host access ([LauncherApps.hasShortcutHostPermission]). */
    fun hasShortcutHostAccess(context: Context): Boolean = runCatching {
        context.getSystemService(LauncherApps::class.java)?.hasShortcutHostPermission() == true
    }.getOrDefault(false)

    /**
     * Loads all searchable app shortcuts for visible [apps], excluding [hiddenApps], OS App-Locked
     * packages, and locked Private Space profiles.
     */
    suspend fun loadShortcuts(
        context: Context,
        apps: List<AppItem>,
        hiddenApps: Set<String>
    ): List<AppShortcutItem> = withContext(Dispatchers.IO) {
        if (apps.isEmpty()) return@withContext emptyList()
        val ownPackage = context.packageName
        val systemLauncherApps = runCatching { context.getSystemService(LauncherApps::class.java) }
            .getOrNull()
            ?.takeIf { runCatching { it.hasShortcutHostPermission() }.getOrDefault(false) }
        val userManager = runCatching { context.getSystemService(UserManager::class.java) }.getOrNull()

        val visibleApps = apps.filter { app ->
            app.packageName != ownPackage &&
                app.packageName !in hiddenApps &&
                !app.isPrivateProfile &&
                app.profileType != ProfileType.PRIVATE &&
                !app.isQuietMode &&
                !NotificationExtractor.isAppLocked(context, app.packageName)
        }
        if (visibleApps.isEmpty()) return@withContext emptyList()

        val results = ArrayList<AppShortcutItem>(minOf(visibleApps.size * 2, MAX_TOTAL_SHORTCUTS))
        val packagesWithSystemShortcuts = HashSet<String>()

        if (systemLauncherApps != null) {
            // Group visible apps by UserHandle so we make one LauncherApps IPC per unlocked profile.
            val appsByProfile = LinkedHashMap<UserHandle, MutableMap<String, AppItem>>()
            val myUser = Process.myUserHandle()
            for (app in visibleApps) {
                val handle = app.userHandle ?: myUser
                if (handle != myUser && userManager != null) {
                    val unlocked = runCatching { userManager.isUserUnlocked(handle) && !userManager.isQuietModeEnabled(handle) }
                        .getOrDefault(false)
                    if (!unlocked) continue
                }
                appsByProfile.getOrPut(handle) { LinkedHashMap() }.putIfAbsent(app.packageName, app)
            }

            val flags = LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or
                LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or
                LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED

            for ((handle, appMap) in appsByProfile) {
                if (results.size >= MAX_TOTAL_SHORTCUTS) break
                val rawShortcuts = runCatching {
                    val query = LauncherApps.ShortcutQuery().setQueryFlags(flags)
                    systemLauncherApps.getShortcuts(query, handle).orEmpty()
                }.onFailure { err ->
                    Log.w(TAG, "getShortcuts failed for profile: ${err.javaClass.simpleName}")
                }.getOrDefault(emptyList())

                if (rawShortcuts.isEmpty()) continue
                val grouped = LinkedHashMap<String, MutableList<ShortcutInfo>>()
                for (info in rawShortcuts) {
                    if (!info.isEnabled) continue
                    // Respect Android 13+ share-sheet-only exclusion (apps hiding conversation/share shortcuts from launcher surfaces).
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        info.isExcludedFromSurfaces(ShortcutInfo.SURFACE_LAUNCHER)
                    ) continue
                    // Skip dynamic conversation/people shortcuts (Android notifications/bubbles/people-tile cached
                    // shortcuts, Direct Share conversation targets, and locusId conversation threads) so private
                    // contact names/phone numbers never leak into App Shortcuts or Best Match cards, while keeping
                    // static manifest actions like Google Messages' "New conversation" and dynamic app actions.
                    val isConversationShortcut = !info.isDeclaredInManifest && !info.isPinned && (
                        info.isCached ||
                            info.locusId != null ||
                            info.categories?.contains(ShortcutInfo.SHORTCUT_CATEGORY_CONVERSATION) == true
                        )
                    if (isConversationShortcut) continue
                    val pkg = info.`package`
                    if (pkg !in appMap) continue
                    val shortLabel = info.shortLabel?.toString()?.trim().orEmpty()
                    val longLabel = info.longLabel?.toString()?.trim().orEmpty()
                    if (shortLabel.isEmpty() && longLabel.isEmpty()) continue
                    grouped.getOrPut(pkg) { ArrayList() }.add(info)
                }

                for ((pkg, infos) in grouped) {
                    if (results.size >= MAX_TOTAL_SHORTCUTS) break
                    val parentApp = appMap[pkg] ?: continue
                    // Rank pinned → static manifest actions ("Start chat", "Start timer") → dynamic shortcuts → rank.
                    infos.sortWith(
                        compareByDescending<ShortcutInfo> { it.isPinned }
                            .thenByDescending { it.isDeclaredInManifest }
                            .thenByDescending { it.isDynamic }
                            .thenBy { it.rank }
                    )
                    val seenLabels = HashSet<String>()
                    var addedForPkg = 0
                    for (info in infos) {
                        if (addedForPkg >= MAX_SHORTCUTS_PER_APP || results.size >= MAX_TOTAL_SHORTCUTS) break
                        val shortLabel = info.shortLabel?.toString()?.trim().orEmpty()
                        val longLabel = info.longLabel?.toString()?.trim().orEmpty()
                        val keyLabel = (longLabel.ifBlank { shortLabel }).lowercase(Locale.ROOT)
                        if (!seenLabels.add(keyLabel)) continue
                        results.add(
                            AppShortcutItem(
                                id = info.id,
                                packageName = pkg,
                                appLabel = parentApp.name,
                                shortLabel = shortLabel.ifBlank { longLabel },
                                longLabel = longLabel,
                                userHandle = handle,
                                profileType = parentApp.profileType,
                                isDynamic = info.isDynamic,
                                isPinned = info.isPinned,
                                fallbackAction = null
                            )
                        )
                        addedForPkg++
                    }
                    if (addedForPkg > 0) packagesWithSystemShortcuts.add("$pkg/${handle.hashCode()}")
                }
            }
        }

        // Supplement personal-profile apps that had no LauncherApps shortcuts with verified curated actions.
        val pm = context.packageManager
        val myUser = Process.myUserHandle()
        for (app in visibleApps) {
            if (results.size >= MAX_TOTAL_SHORTCUTS) break
            if (app.profileType != ProfileType.PERSONAL) continue
            val profileKey = "${app.packageName}/${(app.userHandle ?: myUser).hashCode()}"
            if (!packagesWithSystemShortcuts.add(profileKey)) continue
            val actions = app.actions.ifEmpty { SystemDataProvider.getAppActions(app.packageName) }
            if (actions.isEmpty()) continue
            var added = 0
            for (action in actions) {
                if (added >= MAX_SHORTCUTS_PER_APP || results.size >= MAX_TOTAL_SHORTCUTS) break
                if (!resolvesExportedAction(pm, app.packageName, action)) continue
                results.add(
                    AppShortcutItem(
                        id = "action_${action.title.lowercase(Locale.ROOT).replace(' ', '_')}",
                        packageName = app.packageName,
                        appLabel = app.name,
                        shortLabel = action.title,
                        longLabel = action.title,
                        userHandle = app.userHandle,
                        profileType = app.profileType,
                        isDynamic = false,
                        isPinned = false,
                        fallbackAction = action
                    )
                )
                added++
            }
        }

        results
    }

    /**
     * Launches [shortcut] using [LauncherApps.startShortcut] for system shortcuts or a strictly
     * package-pinned verified [Intent] for curated fallback actions. Marks outgoing launch so
     * pressing Back from the opened shortcut returns Home instead of bouncing the overlay back.
     */
    fun launchShortcut(
        context: Context,
        shortcut: AppShortcutItem,
        sourceBounds: Rect? = null,
        options: Bundle? = null
    ): Boolean {
        com.pixel.intelligentsearch.core.system.OutgoingLaunch.mark()
        if (shortcut.isSystemShortcut) {
            val targetUser = shortcut.userHandle ?: Process.myUserHandle()
            val launcherApps = runCatching { context.getSystemService(LauncherApps::class.java) }.getOrNull()
            if (launcherApps != null) {
                val started = runCatching {
                    launcherApps.startShortcut(
                        shortcut.packageName,
                        shortcut.id,
                        sourceBounds,
                        options,
                        targetUser
                    )
                    true
                }.onFailure { err ->
                    Log.w(TAG, "startShortcut failed: ${err.javaClass.simpleName}")
                }.getOrDefault(false)
                if (started) return true

                // Profile-safe fallback when a dynamic shortcut expired: open the parent app in the same profile.
                val activityComponent = runCatching {
                    launcherApps.getActivityList(shortcut.packageName, targetUser).firstOrNull()?.componentName
                }.getOrNull()
                if (activityComponent != null) {
                    val launchedProfileApp = runCatching {
                        launcherApps.startMainActivity(activityComponent, targetUser, sourceBounds, options)
                        true
                    }.getOrDefault(false)
                    if (launchedProfileApp) return true
                }
            }
            if (targetUser != Process.myUserHandle()) return false
            val fallback = runCatching { context.packageManager.getLaunchIntentForPackage(shortcut.packageName) }.getOrNull()
            return fallback != null && launchSafeIntent(context, fallback, options)
        }

        val action = shortcut.fallbackAction ?: return false
        val intent = action.toIntent(shortcut.packageName).apply {
            this.sourceBounds = sourceBounds
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        return launchSafeIntent(context, intent, options)
    }

    private fun resolvesExportedAction(pm: PackageManager, packageName: String, action: AppAction): Boolean = runCatching {
        resolveExported(pm, action.toIntent(packageName))
    }.getOrDefault(false)

    private fun resolveExported(pm: PackageManager, intent: Intent): Boolean {
        val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.resolveActivity(intent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.resolveActivity(intent, 0)
        } ?: return false
        return resolved.activityInfo?.exported == true
    }
}
