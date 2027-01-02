package com.pixel.intelligentsearch.core.profile

import com.pixel.intelligentsearch.core.util.isRobolectricTest
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.util.Log
import androidx.core.content.ContextCompat
import com.pixel.intelligentsearch.core.data.AppItem
import com.pixel.intelligentsearch.core.data.ProfileType
import com.pixel.intelligentsearch.core.data.SystemDataProvider
import com.pixel.intelligentsearch.core.ui.compactAppIcon
import com.pixel.intelligentsearch.core.ui.evictThemedAppIcon
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton

data class ProfileDescriptor(
    val userHandle: UserHandle,
    val profileType: ProfileType,
    val label: String,
    val isLocked: Boolean,
    val isQuietMode: Boolean
)

@Singleton
class MultiProfileManager @Inject constructor(
    @ApplicationContext context: Context
) {

    companion object {
        private const val TAG = "MultiProfileManager"
        private const val USER_TYPE_PRIVATE = "android.os.usertype.profile.PRIVATE"
        private const val USER_TYPE_MANAGED = "android.os.usertype.profile.MANAGED"
        private const val USER_TYPE_CLONE = "android.os.usertype.profile.CLONE"
        private const val APP_LOAD_WORKERS = 4
        private val PROFILE_APP_COMPARATOR: Comparator<AppItem> =
            compareBy<AppItem> { it.profileType.ordinal }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
    }

    private val appContext = context.applicationContext ?: context
    private val userManager = appContext.getSystemService(Context.USER_SERVICE) as? UserManager
    private val launcherApps = appContext.getSystemService(Context.LAUNCHER_APPS_SERVICE) as? LauncherApps
    private val refreshScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _profilesState = MutableStateFlow<List<ProfileDescriptor>>(emptyList())
    val profilesState: StateFlow<List<ProfileDescriptor>> = _profilesState.asStateFlow()

    /** Cached Private Space lock state updated by profile broadcasts and background refreshes for lock-free Tier 0 reads. */
    private val privateSpaceLockedCache = AtomicBoolean(false)

    private val _packageChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /**
     * Fires when an app was installed, removed, updated, disabled or suspended. The widgets' taps name other apps (a
     * shortcut's app, Translate, the Google app) as resolved when a widget was drawn, so they are drawn again then.
     */
    val packageChanges: SharedFlow<Unit> = _packageChanges

    private val _changedPackages = MutableSharedFlow<Set<String>?>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /**
     * Emits the affected package names for targeted package events, or `null` for bulk events (such as profile or
     * external storage availability changes) so observers can filter work like widget redraws.
     */
    val changedPackages: SharedFlow<Set<String>?> = _changedPackages

    private val _shortcutChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Fires when an app publishes or removes dynamic/manifest/pinned shortcuts. */
    val shortcutChanges: SharedFlow<Unit> = _shortcutChanges

    /** Monotonic counter bumped on bulk package availability events so [com.pixel.intelligentsearch.core.search.CorpusIndexManager] triggers a full rescan. */
    internal val fullRescanVersion = AtomicLong(0L)

    enum class ProfileChangeKind {
        AVAILABLE,
        UNAVAILABLE
    }

    data class ProfileChangeEvent(
        val action: String,
        val kind: ProfileChangeKind,
        val userHandle: UserHandle?
    )

    private val _profileChanges = MutableSharedFlow<ProfileChangeEvent>(
        extraBufferCapacity = 8,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )

    /**
     * Emits whenever a Work Profile or Private Space becomes available/unlocked/accessible,
     * unavailable/locked/inaccessible, added, or removed so background observers reindex profile apps
     * even when the search overlay UI is closed.
     */
    val profileChanges: SharedFlow<ProfileChangeEvent> = _profileChanges

    // An install, update or removal can change an app's icon, and nothing else drops a cached icon while the
    // process lives, so those events forget the package's icon along with its place in the app list. An event that
    // names one package (or a few) has only those read again ([SystemDataProvider.appChanged]); apps arriving or
    // leaving together (a profile turned on or off, an SD card) have the whole list read again.
    private fun notifyPackageChanged(packages: Set<String>? = null) {
        com.pixel.intelligentsearch.core.system.GoogleApps.invalidateCache()
        _changedPackages.tryEmit(packages)
        _packageChanges.tryEmit(Unit)
    }

    private val launcherCallback = object : LauncherApps.Callback() {
        override fun onPackageRemoved(packageName: String, user: UserHandle) {
            SystemDataProvider.appChanged(packageName, user)
            notifyPackageChanged(setOf(packageName))
            evictThemedAppIcon(packageName)
        }

        override fun onPackageAdded(packageName: String, user: UserHandle) {
            SystemDataProvider.appChanged(packageName, user)
            notifyPackageChanged(setOf(packageName))
            evictThemedAppIcon(packageName)
        }

        override fun onPackageChanged(packageName: String, user: UserHandle) {
            SystemDataProvider.appChanged(packageName, user)
            notifyPackageChanged(setOf(packageName))
            evictThemedAppIcon(packageName)
        }

        override fun onPackagesAvailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) {
            refreshProfilesAsync()
            SystemDataProvider.invalidateAppsCache()
            fullRescanVersion.incrementAndGet()
            notifyPackageChanged(null)
            packageNames.forEach(::evictThemedAppIcon)
        }

        override fun onPackagesUnavailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) {
            refreshProfilesAsync()
            SystemDataProvider.invalidateAppsCache()
            fullRescanVersion.incrementAndGet()
            notifyPackageChanged(null)
            packageNames.forEach(::evictThemedAppIcon)
        }

        override fun onPackagesSuspended(packageNames: Array<out String>, user: UserHandle) {
            packageNames.forEach { SystemDataProvider.appChanged(it, user) }
            notifyPackageChanged(packageNames.toSet().ifEmpty { null })
        }

        override fun onPackagesUnsuspended(packageNames: Array<out String>, user: UserHandle) {
            packageNames.forEach { SystemDataProvider.appChanged(it, user) }
            notifyPackageChanged(packageNames.toSet().ifEmpty { null })
        }

        override fun onShortcutsChanged(
            packageName: String,
            shortcuts: MutableList<android.content.pm.ShortcutInfo>,
            user: UserHandle
        ) {
            _shortcutChanges.tryEmit(Unit)
        }
    }

    private val profileBroadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            val isUnavailable = action == Intent.ACTION_MANAGED_PROFILE_UNAVAILABLE ||
                action == Intent.ACTION_MANAGED_PROFILE_REMOVED ||
                action == Intent.ACTION_PROFILE_INACCESSIBLE ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                    action == Intent.ACTION_PROFILE_REMOVED) ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM &&
                    action == Intent.ACTION_PROFILE_UNAVAILABLE)
            val isAvailable = action == Intent.ACTION_MANAGED_PROFILE_AVAILABLE ||
                action == Intent.ACTION_MANAGED_PROFILE_UNLOCKED ||
                action == Intent.ACTION_MANAGED_PROFILE_ADDED ||
                action == Intent.ACTION_PROFILE_ACCESSIBLE ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                    action == Intent.ACTION_PROFILE_ADDED) ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM &&
                    action == Intent.ACTION_PROFILE_AVAILABLE)
            if (!isUnavailable && !isAvailable) return

            val user = extractExtraUser(intent)
            val privateUser = _profilesState.value.firstOrNull { it.profileType == ProfileType.PRIVATE }?.userHandle
            if (isUnavailable) {
                if (privateUser != null && (user == null || user == privateUser)) {
                    privateSpaceLockedCache.set(true)
                }
            } else if (privateUser != null && user == privateUser) {
                privateSpaceLockedCache.set(false)
            }

            SystemDataProvider.invalidateAppsCache()
            fullRescanVersion.incrementAndGet()
            pendingProfileEvent.set(
                ProfileChangeEvent(
                    action = action,
                    kind = if (isUnavailable) ProfileChangeKind.UNAVAILABLE else ProfileChangeKind.AVAILABLE,
                    userHandle = user
                )
            )
            refreshProfilesAsync()
        }
    }

    /**
     * Personal-profile package broadcast fallback alongside [LauncherApps.Callback]: on some OEM ROMs,
     * sideloaded APKs and dynamic `<activity-alias>` icon switches (e.g. Solid Explorer, MiXplorer) can
     * miss a LauncherApps callback while still firing standard package broadcasts.
     */
    private val packageBroadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val packageName = intent?.data?.schemeSpecificPart?.takeIf { it.isNotBlank() } ?: return
            val action = intent.action ?: return
            if (action == Intent.ACTION_PACKAGE_REMOVED && intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) {
                return
            }
            SystemDataProvider.appChanged(packageName, Process.myUserHandle())
            notifyPackageChanged(setOf(packageName))
            evictThemedAppIcon(packageName)
        }
    }

    private val registrationLock = Any()
    private var isCallbackRegistered = false
    private var isReceiverRegistered = false
    private var isPackageReceiverRegistered = false
    private val refreshLock = Any()
    private val refreshInFlight = AtomicBoolean(false)
    private val refreshAgain = AtomicBoolean(false)
    private val pendingProfileEvent = AtomicReference<ProfileChangeEvent?>(null)

    init {
        if (!isRobolectricTest && Looper.myLooper() == Looper.getMainLooper()) {
            refreshScope.launch {
                registerCallbackSafely()
                registerProfileReceiverSafely()
                refreshProfilesAsync()
            }
        } else {
            registerCallbackSafely()
            registerProfileReceiverSafely()
            refreshProfilesAsync()
        }
    }

    private fun extractExtraUser(intent: Intent): UserHandle? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_USER, UserHandle::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_USER)
        }

    private fun registerCallbackSafely() = synchronized(registrationLock) {
        if (!isCallbackRegistered) {
            try {
                launcherApps?.registerCallback(launcherCallback, Handler(Looper.getMainLooper()))
                isCallbackRegistered = true
            } catch (e: Exception) {
                Log.w(TAG, "Failed to register LauncherApps callback", e)
            }
        }
    }

    private fun registerProfileReceiverSafely() = synchronized(registrationLock) {
        if (!isReceiverRegistered) {
            try {
                val filter = IntentFilter().apply {
                    addAction(Intent.ACTION_MANAGED_PROFILE_AVAILABLE)
                    addAction(Intent.ACTION_MANAGED_PROFILE_UNAVAILABLE)
                    addAction(Intent.ACTION_MANAGED_PROFILE_UNLOCKED)
                    addAction(Intent.ACTION_MANAGED_PROFILE_ADDED)
                    addAction(Intent.ACTION_MANAGED_PROFILE_REMOVED)
                    addAction(Intent.ACTION_PROFILE_ACCESSIBLE)
                    addAction(Intent.ACTION_PROFILE_INACCESSIBLE)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        addAction(Intent.ACTION_PROFILE_ADDED)
                        addAction(Intent.ACTION_PROFILE_REMOVED)
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                        addAction(Intent.ACTION_PROFILE_AVAILABLE)
                        addAction(Intent.ACTION_PROFILE_UNAVAILABLE)
                    }
                }
                ContextCompat.registerReceiver(appContext, profileBroadcastReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
                isReceiverRegistered = true
            } catch (e: Exception) {
                Log.w(TAG, "Failed to register profile BroadcastReceiver", e)
            }
        }
        if (!isPackageReceiverRegistered) {
            try {
                val pkgFilter = IntentFilter().apply {
                    addAction(Intent.ACTION_PACKAGE_ADDED)
                    addAction(Intent.ACTION_PACKAGE_REMOVED)
                    addAction(Intent.ACTION_PACKAGE_REPLACED)
                    addAction(Intent.ACTION_PACKAGE_CHANGED)
                    addDataScheme("package")
                }
                ContextCompat.registerReceiver(appContext, packageBroadcastReceiver, pkgFilter, ContextCompat.RECEIVER_NOT_EXPORTED)
                isPackageReceiverRegistered = true
            } catch (e: Exception) {
                Log.w(TAG, "Failed to register package BroadcastReceiver", e)
            }
        }
    }

    private fun refreshProfilesAsync() {
        if (!refreshInFlight.compareAndSet(false, true)) {
            refreshAgain.set(true)
            return
        }
        refreshScope.launch {
            try {
                do {
                    refreshAgain.set(false)
                    val eventToEmit = pendingProfileEvent.getAndSet(null)
                    try {
                        refreshProfiles()
                    } finally {
                        if (eventToEmit != null) {
                            _profileChanges.tryEmit(eventToEmit)
                        }
                    }
                } while (refreshAgain.getAndSet(false) || pendingProfileEvent.get() != null)
            } catch (e: Exception) {
                Log.w(TAG, "Background profile refresh failed", e)
            } finally {
                refreshInFlight.set(false)
                if (refreshAgain.getAndSet(false) || pendingProfileEvent.get() != null) {
                    refreshProfilesAsync()
                }
            }
        }
    }

    fun refreshProfiles(): List<ProfileDescriptor> = synchronized(refreshLock) {
        val um = userManager ?: return emptyList()
        val la = launcherApps ?: return emptyList()

        val profiles = try {
            la.profiles
        } catch (e: Exception) {
            try {
                um.userProfiles
            } catch (_: Exception) {
                listOf(Process.myUserHandle())
            }
        }

        val descriptors = mutableListOf<ProfileDescriptor>()
        val currentUser = Process.myUserHandle()

        val previousByUser = _profilesState.value.associateBy { it.userHandle }
        for (user in profiles) {
            val type = resolveProfileType(user, currentUser, previousByUser[user]?.profileType) ?: continue
            val isSecondary = type == ProfileType.PRIVATE || type == ProfileType.WORK
            val isQuiet = try {
                um.isQuietModeEnabled(user)
            } catch (_: Exception) {
                // Fail closed for Private Space (and any secondary profile) so errors never expose locked apps.
                type == ProfileType.PRIVATE || previousByUser[user]?.isLocked == true
            }
            val isUnlocked = if (isSecondary) {
                try {
                    um.isUserUnlocked(user)
                } catch (_: Exception) {
                    type != ProfileType.PRIVATE && previousByUser[user]?.isLocked != true
                }
            } else {
                true
            }
            val label = resolveProfileLabel(user, type)

            descriptors.add(
                ProfileDescriptor(
                    userHandle = user,
                    profileType = type,
                    label = label,
                    isLocked = isSecondary && (isQuiet || !isUnlocked),
                    isQuietMode = isQuiet
                )
            )
        }

        privateSpaceLockedCache.set(descriptors.any { it.profileType == ProfileType.PRIVATE && it.isLocked })
        _profilesState.value = descriptors
        return descriptors
    }

    private fun resolveProfileType(user: UserHandle, currentUser: UserHandle, cachedType: ProfileType? = null): ProfileType? {
        if (user == currentUser) return ProfileType.PERSONAL

        // Android 15+ exposes the profile's user type through LauncherUserInfo. UserManager's
        // isPrivateProfile()/isManagedProfile() describe the *calling* user rather than [user], so they
        // cannot classify other profiles. Never default an unclassifiable API 35+ secondary profile to WORK.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM && launcherApps != null) {
            try {
                when (launcherApps.getLauncherUserInfo(user)?.userType) {
                    USER_TYPE_PRIVATE -> return ProfileType.PRIVATE
                    USER_TYPE_MANAGED -> return ProfileType.WORK
                    USER_TYPE_CLONE -> return ProfileType.CLONE
                }
            } catch (_: Throwable) {}
            return cachedType
        }

        // Before Android 15 the only secondary profile LauncherApps exposes is effectively a work profile.
        return ProfileType.WORK
    }

    private fun resolveProfileLabel(user: UserHandle, type: ProfileType): String {
        return when (type) {
            ProfileType.PERSONAL -> "Personal"
            ProfileType.WORK -> "Work"
            ProfileType.PRIVATE -> "Private Space"
            ProfileType.CLONE -> "Dual App"
        }
    }

    suspend fun getAllProfileApps(forceRefresh: Boolean = false, sorted: Boolean = true): List<AppItem> = withContext(Dispatchers.IO) {
        val la = launcherApps ?: return@withContext emptyList()
        val descriptors = if (forceRefresh || _profilesState.value.isEmpty()) refreshProfiles() else _profilesState.value
        val rawActivities = ArrayList<Pair<LauncherActivityInfo, ProfileDescriptor>>()

        for (desc in descriptors) {
            // Cryptographic Biometric Isolation: If Private Space is locked, NEVER return apps into the active search index!
            if (desc.profileType == ProfileType.PRIVATE) {
                val locked = isProfileLockedLive(desc)
                privateSpaceLockedCache.set(locked)
                if (locked) continue
            }

            try {
                val activities: List<LauncherActivityInfo> = la.getActivityList(null, desc.userHandle)
                for (activity in activities) rawActivities.add(activity to desc)
            } catch (e: Throwable) {
                Log.w(TAG, "Failed to load apps for profile ${desc.userHandle}", e)
            }
        }

        if (rawActivities.isEmpty()) return@withContext emptyList()
        com.pixel.intelligentsearch.App.markExternalAppResourcesLoaded()

        fun safeAppItemOf(activity: LauncherActivityInfo, desc: ProfileDescriptor): AppItem? = try {
            appItemOf(activity, desc)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.w(TAG, "Failed to load app ${activity.applicationInfo.packageName} for profile ${desc.userHandle}", e)
            null
        }

        val appList = if (rawActivities.size <= APP_LOAD_WORKERS * 2) {
            rawActivities.mapNotNull { (activity, desc) -> safeAppItemOf(activity, desc) }
        } else {
            val chunkSize = (rawActivities.size + APP_LOAD_WORKERS - 1) / APP_LOAD_WORKERS
            coroutineScope {
                rawActivities.chunked(chunkSize).map { chunk ->
                    async(Dispatchers.IO) {
                        chunk.mapNotNull { (activity, desc) -> safeAppItemOf(activity, desc) }
                    }
                }.awaitAll().flatten()
            }
        }

        if (sorted) appList.sortedWith(PROFILE_APP_COMPARATOR) else appList
    }

    /** Metadata-only profile app list without decoding icons or resolving actions (for AppFunctions). */
    internal suspend fun getAllProfileAppMetadata(): List<AppItem> = withContext(Dispatchers.IO) {
        val la = launcherApps ?: return@withContext emptyList()
        val descriptors = if (_profilesState.value.isEmpty()) refreshProfiles() else _profilesState.value
        val appList = ArrayList<AppItem>()

        for (desc in descriptors) {
            if (desc.profileType == ProfileType.PRIVATE) {
                val locked = isProfileLockedLive(desc)
                privateSpaceLockedCache.set(locked)
                if (locked) continue
            }
            try {
                val activities: List<LauncherActivityInfo> = la.getActivityList(null, desc.userHandle)
                if (activities.isNotEmpty()) com.pixel.intelligentsearch.App.markExternalAppResourcesLoaded()
                for (activity in activities) {
                    appList.add(
                        AppItem(
                            name = activity.label.toString(),
                            packageName = activity.applicationInfo.packageName,
                            icon = null,
                            userHandle = desc.userHandle,
                            profileType = desc.profileType,
                            isPrivateProfile = desc.profileType == ProfileType.PRIVATE,
                            isQuietMode = desc.isQuietMode,
                            activityName = activity.componentName.className
                        )
                    )
                }
            } catch (e: Throwable) {
                Log.w(TAG, "Failed to load app metadata for profile ${desc.userHandle}", e)
            }
        }
        appList
    }

    /**
     * [packageName]'s launchable activities in [user]'s profile, read as [getAllProfileApps] reads every app, so an
     * event naming one package updates the app list without loading every other app's icon again. Empty when the
     * package has none there (removed, or its launcher activity turned off) or the profile is a locked Private Space
     * or gone; null when they can't be read, so the caller reads every app instead.
     */
    suspend fun getProfileApps(packageName: String, user: UserHandle): List<AppItem>? = withContext(Dispatchers.IO) {
        val la = launcherApps ?: return@withContext null
        val desc = _profilesState.value.firstOrNull { it.userHandle == user }
            ?: refreshProfiles().firstOrNull { it.userHandle == user }
            ?: return@withContext emptyList()
        // As in getAllProfileApps: a locked Private Space's apps never enter the search index.
        if (desc.profileType == ProfileType.PRIVATE) {
            val locked = isProfileLockedLive(desc)
            privateSpaceLockedCache.set(locked)
            if (locked) return@withContext emptyList()
        }
        try {
            val list = la.getActivityList(packageName, user)
            if (list.isNotEmpty()) com.pixel.intelligentsearch.App.markExternalAppResourcesLoaded()
            val items = LinkedHashMap<String, AppItem>(list.size)
            for (activity in list) {
                val item = try {
                    appItemOf(activity, desc)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    Log.w(TAG, "Failed to load activity ${activity.componentName} for $packageName", e)
                    null
                }
                if (item != null) {
                    items[item.activityName.orEmpty()] = item
                }
            }
            // Personal profile fallback: merge any launchable activities PackageManager exposes that LauncherApps
            // omitted (e.g. sideloaded APKs or dynamically enabled <activity-alias> components on OEM ROMs).
            if (desc.profileType == ProfileType.PERSONAL) {
                val pm = appContext.packageManager
                val queryIntent = Intent(Intent.ACTION_MAIN).apply {
                    addCategory(Intent.CATEGORY_LAUNCHER)
                    setPackage(packageName)
                }
                val resolves = try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        pm.queryIntentActivities(queryIntent, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong()))
                    } else {
                        @Suppress("DEPRECATION")
                        pm.queryIntentActivities(queryIntent, PackageManager.MATCH_ALL)
                    }
                } catch (_: Throwable) {
                    emptyList()
                }
                if (resolves.isNotEmpty()) com.pixel.intelligentsearch.App.markExternalAppResourcesLoaded()
                for (ri in resolves) {
                    val actName = ri.activityInfo?.name ?: continue
                    if (actName in items) continue
                    val label = runCatching { ri.loadLabel(pm).toString() }.getOrNull()?.takeIf { it.isNotBlank() }
                        ?: runCatching { pm.getApplicationLabel(ri.activityInfo.applicationInfo).toString() }.getOrNull()?.takeIf { it.isNotBlank() }
                        ?: packageName
                    items[actName] = AppItem(
                        name = label,
                        packageName = packageName,
                        icon = null,
                        actions = SystemDataProvider.getAppActions(packageName),
                        userHandle = desc.userHandle,
                        profileType = ProfileType.PERSONAL,
                        activityName = actName
                    )
                }
            }
            items.values.toList()
        } catch (e: Throwable) {
            Log.w(TAG, "Failed to load $packageName for profile $user", e)
            null
        }
    }

    /** One launchable activity as the app list holds it; its icon is loaded lazily on demand. */
    private fun appItemOf(activity: LauncherActivityInfo, desc: ProfileDescriptor): AppItem {
        val packageName = activity.applicationInfo.packageName
        val pm = appContext.packageManager
        val name = runCatching { activity.label?.toString() }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: runCatching { pm.getApplicationLabel(activity.applicationInfo).toString() }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: packageName
        return AppItem(
            name = name,
            packageName = packageName,
            icon = null,
            actions = SystemDataProvider.getAppActions(packageName),
            userHandle = desc.userHandle,
            profileType = desc.profileType,
            isPrivateProfile = desc.profileType == ProfileType.PRIVATE,
            isQuietMode = desc.isQuietMode,
            activityName = activity.componentName.className
        )
    }

    /**
     * Loads and compacts the badged icon for [packageName] (matching [activityName] when specified) in [userHandle]'s
     * profile on demand. Uses [LauncherApps.getActivityList] and falls back to [PackageManager.getUserBadgedIcon] so
     * Work, Private Space, Clone, and personal apps load icons lazily into bounded UI caches instead of pinning
     * bitmaps across the full app index.
     */
    fun loadActivityBadgedIcon(
        packageName: String,
        activityName: String? = null,
        userHandle: UserHandle? = null
    ): Drawable? {
        val me = Process.myUserHandle()
        val targetUser = userHandle ?: me
        val pm = appContext.packageManager
        val la = launcherApps

        if (targetUser != me) {
            val descriptors = _profilesState.value.ifEmpty { refreshProfiles() }
            val userDesc = descriptors.firstOrNull { it.userHandle == targetUser } ?: return null
            if (userDesc.profileType == ProfileType.PRIVATE && isProfileLockedLive(userDesc)) {
                privateSpaceLockedCache.set(true)
                return null
            }
        }

        val raw: Drawable? = run {
            if (la != null) {
                val activities = runCatching { la.getActivityList(packageName, targetUser) }.getOrNull().orEmpty()
                val matched = if (activityName != null) {
                    activities.firstOrNull { it.componentName.className == activityName } ?: activities.firstOrNull()
                } else {
                    activities.firstOrNull()
                }
                if (matched != null) {
                    com.pixel.intelligentsearch.App.markExternalAppResourcesLoaded()
                    runCatching { matched.getBadgedIcon(0) }.getOrNull()
                        ?: runCatching { matched.getIcon(0) }.getOrNull()
                } else {
                    null
                }
            } else {
                null
            }
        }
        if (raw == null && targetUser != me) return null
        val fallbackRaw = raw ?: run {
            com.pixel.intelligentsearch.App.markExternalAppResourcesLoaded()
            (if (activityName != null) {
                runCatching { pm.getActivityIcon(ComponentName(packageName, activityName)) }.getOrNull()
            } else null)
                ?: runCatching { pm.getApplicationIcon(packageName) }.getOrNull()
                ?: runCatching { pm.defaultActivityIcon }.getOrNull()
        }

        if (fallbackRaw == null) return null
        return runCatching { compactAppIcon(fallbackRaw, appContext.resources) }.getOrElse {
            runCatching { compactAppIcon(pm.defaultActivityIcon, appContext.resources) }.getOrNull()
        }
    }

    /**
     * Resolves the badged icon for [packageName] in a non-personal profile when the caller did not specify a
     * [UserHandle] (checking cached non-personal profiles while respecting Private Space lock isolation).
     */
    internal fun loadOtherProfileBadgedIcon(
        packageName: String,
        activityName: String? = null
    ): Drawable? {
        val me = Process.myUserHandle()
        val descriptors = _profilesState.value.ifEmpty { refreshProfiles() }
        val nonPersonal = descriptors.filter { it.userHandle != me }
        val la = launcherApps
        if (la != null) {
            for (desc in nonPersonal) {
                if (desc.profileType == ProfileType.PRIVATE) {
                    val locked = isProfileLockedLive(desc)
                    privateSpaceLockedCache.set(locked)
                    if (locked) continue
                }
                val activities = runCatching { la.getActivityList(packageName, desc.userHandle) }.getOrNull().orEmpty()
                val matched = if (activityName != null) {
                    activities.firstOrNull { it.componentName.className == activityName } ?: activities.firstOrNull()
                } else {
                    activities.firstOrNull()
                }
                if (matched != null) {
                    com.pixel.intelligentsearch.App.markExternalAppResourcesLoaded()
                    val raw = runCatching { matched.getBadgedIcon(0) }.getOrNull()
                        ?: runCatching { matched.getIcon(0) }.getOrNull()
                        ?: continue
                    return runCatching { compactAppIcon(raw, appContext.resources) }.getOrDefault(raw)
                }
            }
        }
        return null
    }

    private fun isProfileLockedLive(desc: ProfileDescriptor): Boolean {
        val isSecondary = desc.profileType == ProfileType.PRIVATE || desc.profileType == ProfileType.WORK
        if (!isSecondary) return false
        val um = userManager ?: return desc.profileType == ProfileType.PRIVATE || desc.isLocked
        return try {
            um.isQuietModeEnabled(desc.userHandle) || !um.isUserUnlocked(desc.userHandle)
        } catch (_: Exception) {
            if (desc.profileType == ProfileType.PRIVATE) true else desc.isLocked
        }
    }

    /**
     * Lock-free cached Private Space lock state, kept fresh by profile broadcasts and background refreshes so
     * latency-critical Main-thread paths (Tier 0 keystrokes) incur zero Binder IPC.
     */
    fun isPrivateSpaceLocked(): Boolean = privateSpaceLockedCache.get()

    /**
     * Live check against [UserManager.isQuietModeEnabled] for off-Main indexing and background search paths;
     * also refreshes [privateSpaceLockedCache].
     */
    fun isPrivateSpaceLockedLive(): Boolean {
        val privateProfile = _profilesState.value.firstOrNull { it.profileType == ProfileType.PRIVATE }
            ?: return privateSpaceLockedCache.get()
        val locked = isProfileLockedLive(privateProfile)
        privateSpaceLockedCache.set(locked)
        return locked
    }

    enum class ProfileUnlockOutcome { PROMPTED, UNLOCKED, UNAVAILABLE }

    /**
     * Attempts to unlock [userHandle]. Returns [ProfileUnlockOutcome.PROMPTED] only when an OS credential
     * prompt or profile launch UI was actually started (so the caller should wait for the user to return),
     * [ProfileUnlockOutcome.UNLOCKED] when quiet mode turned off immediately without UI, or
     * [ProfileUnlockOutcome.UNAVAILABLE] when no unlock UI could be launched.
     */
    fun requestUnlockProfile(userHandle: UserHandle): ProfileUnlockOutcome {
        val um = userManager ?: return ProfileUnlockOutcome.UNAVAILABLE
        try {
            // AOSP UserManager.requestQuietModeEnabled(false, user): returns false when a credential
            // confirmation UI was launched, true when quiet mode was turned off immediately without UI.
            val disabledImmediately = um.requestQuietModeEnabled(false, userHandle)
            return if (disabledImmediately) ProfileUnlockOutcome.UNLOCKED else ProfileUnlockOutcome.PROMPTED
        } catch (e: Exception) {
            Log.e(TAG, "Failed to request quiet mode disabled", e)
            // Fallback: Launch a component from that profile to prompt system keyguard/biometric gate
            try {
                val apps = launcherApps
                if (apps != null) {
                    val activities = apps.getActivityList(null, userHandle)
                    if (!activities.isNullOrEmpty()) {
                        apps.startMainActivity(activities.first().componentName, userHandle, null, null)
                        return ProfileUnlockOutcome.PROMPTED
                    }
                }
            } catch (_: Exception) {}
            return ProfileUnlockOutcome.UNAVAILABLE
        }
    }

    fun launchApp(
        packageName: String,
        userHandle: UserHandle? = null,
        activityName: String? = null,
        sourceBounds: Rect? = null,
        opts: Bundle? = null,
        activity: Activity? = null,
        intentFlags: Int = 0
    ): Boolean {
        com.pixel.intelligentsearch.core.system.OutgoingLaunch.mark()
        val targetUser = userHandle ?: Process.myUserHandle()
        val isCurrentUser = targetUser == Process.myUserHandle()

        if (!isCurrentUser && launcherApps != null) {
            try {
                val component = if (activityName != null) {
                    ComponentName(packageName, activityName)
                } else {
                    val acts = launcherApps.getActivityList(packageName, targetUser)
                    acts.firstOrNull()?.componentName ?: ComponentName(packageName, "")
                }
                launcherApps.startMainActivity(component, targetUser, sourceBounds, opts)
                return true
            } catch (e: Exception) {
                Log.w(TAG, "LauncherApps failed to start activity for $packageName on $targetUser", e)
                return false
            }
        }

        if (!isCurrentUser) {
            // Never leak cross-profile launches to the personal profile
            return false
        }

        // Personal profile: the indexed launcher activity when known (packages can have several), else the default.
        val pm = appContext.packageManager
        val launchIntent = (activityName?.let { Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setClassName(packageName, it) }
            ?: pm.getLaunchIntentForPackage(packageName))?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or intentFlags)
            sourceBounds?.let { bounds -> this.sourceBounds = bounds }
        }
        if (launchIntent != null) {
            try {
                if (activity != null) {
                    activity.startActivity(launchIntent, opts)
                } else {
                    appContext.startActivity(launchIntent, opts)
                }
                return true
            } catch (e: Exception) {
                Log.w(TAG, "Standard launch intent failed for $packageName", e)
            }
        }

        // Explicit component resolution fallback for OEM apps (e.g. Samsung Calendar/Notes/Gallery, Xiaomi, Motorola)
        try {
            val queryIntent = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
                setPackage(packageName)
            }
            val resolves = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(queryIntent, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(queryIntent, PackageManager.MATCH_ALL)
            }
            val targetClass = resolves.firstOrNull()?.activityInfo?.name ?: activityName
            if (targetClass != null) {
                val explicitIntent = Intent(Intent.ACTION_MAIN).apply {
                    addCategory(Intent.CATEGORY_LAUNCHER)
                    component = ComponentName(packageName, targetClass)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or intentFlags)
                    sourceBounds?.let { bounds -> this.sourceBounds = bounds }
                }
                if (activity != null) {
                    activity.startActivity(explicitIntent, opts)
                } else {
                    appContext.startActivity(explicitIntent, opts)
                }
                return true
            }
        } catch (e: Exception) {
            Log.w(TAG, "Explicit component launch fallback failed for $packageName", e)
        }

        return false
    }
}
