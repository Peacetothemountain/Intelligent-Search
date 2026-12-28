package com.pixel.intelligentsearch.core.data
import com.pixel.intelligentsearch.di.appEntryPoint
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Build
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.provider.MediaStore
import androidx.annotation.VisibleForTesting
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

import androidx.compose.runtime.Immutable

@Immutable
data class AppAction(
    val title: String,
    val action: String,
    val dataUri: String? = null,
    val mimeType: String? = null
) {
    /** Builds the activity [Intent] for this action, preserving both data URI and MIME type when set. */
    fun toIntent(packageName: String? = null): Intent = Intent(action).apply {
        val uri = dataUri?.takeIf { it.isNotBlank() }?.toUri()
        val type = mimeType?.takeIf { it.isNotBlank() }
        when {
            uri != null && type != null -> setDataAndType(uri, type)
            uri != null -> data = uri
            type != null -> this.type = type
        }
        if (!packageName.isNullOrBlank()) setPackage(packageName)
    }
}

enum class ProfileType {
    PERSONAL,
    WORK,
    PRIVATE,
    CLONE
}

@Immutable
data class AppItem(
    val name: String,
    val packageName: String,
    val icon: Drawable? = null,
    val actions: List<AppAction> = emptyList(),
    val userHandle: android.os.UserHandle? = null,
    val profileType: ProfileType = ProfileType.PERSONAL,
    val isPrivateProfile: Boolean = false,
    val isQuietMode: Boolean = false,
    val activityName: String? = null
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is AppItem) return false
        if (packageName != other.packageName) return false
        if (activityName != other.activityName) return false
        if (userHandle != other.userHandle) return false
        if (profileType != other.profileType) return false
        if (isPrivateProfile != other.isPrivateProfile) return false
        if (isQuietMode != other.isQuietMode) return false
        if (name != other.name) return false
        if (actions != other.actions) return false
        return true
    }

    override fun hashCode(): Int {
        var result = packageName.hashCode()
        result = 31 * result + (activityName?.hashCode() ?: 0)
        result = 31 * result + (userHandle?.hashCode() ?: 0)
        result = 31 * result + profileType.hashCode()
        result = 31 * result + isPrivateProfile.hashCode()
        result = 31 * result + isQuietMode.hashCode()
        result = 31 * result + name.hashCode()
        result = 31 * result + actions.hashCode()
        return result
    }
}

/** An upcoming event instance. [startTime] reads "All day" when [allDay]; [beginMillis] is the instance's own start. */
@Immutable
data class CalendarEvent(
    val title: String,
    val startTime: String,
    val eventId: Long = 0L,
    val beginMillis: Long = 0L,
    val allDay: Boolean = false,
    /** Where the event is, as typed in the calendar but without an online meeting's link or name; empty when it has no place. */
    val location: String = "",
    /** A phone number found in the event's place or notes, to call; empty when it has none. */
    val phone: String = "",
    /** The instance's end time, or [beginMillis] when unknown. */
    val endMillis: Long = beginMillis,
    /** Validated HTTPS video-meeting link (Google Meet, Zoom, Teams, Webex, etc.) extracted from location/description. */
    val meetingUrl: String = ""
) {
    /** Pre-folded search fields computed once on construction so keystrokes avoid repeated Normalizer passes. */
    internal val foldedTitle: String = com.pixel.intelligentsearch.core.search.QueryNormalizer.normalize(title)
    internal val foldedLocation: String = if (location.isBlank()) "" else com.pixel.intelligentsearch.core.search.QueryNormalizer.normalize(location)
    internal val titleTokens: List<String> = foldedTitle.split(' ').filter { it.isNotEmpty() }
    internal val locationTokens: List<String> = if (foldedLocation.isEmpty()) emptyList() else foldedLocation.split(' ').filter { it.isNotEmpty() }
    internal val searchTokens: List<String> = if (locationTokens.isEmpty()) titleTokens else titleTokens + locationTokens
}

@Immutable
data class ContactItem(
    val name: String,
    val phoneNumber: String,
    val lookupUri: String,
    /** The contact's default email address (else its first), blank when it has none. */
    val email: String = "",
    /**
     * The number the chat buttons use: the contact's default number, else a mobile one, else [phoneNumber]. Blank
     * means [phoneNumber].
     */
    val chatNumber: String = "",
    /** Starred (a favorite) in the Contacts app, which lifts it in search. */
    val starred: Boolean = false,
    /** Additional phone numbers stored on this contact beyond [phoneNumber], kept searchable. */
    val alternateNumbers: List<String> = emptyList(),
    /** Contact nickname (e.g. "Mom", "Doc"), blank when unset. */
    val nickname: String = "",
    /** Contact organization (company and/or title), blank when unset. */
    val organization: String = ""
) {
    /** What a result shows under the name: the number, else the email address of a contact saved with only that. */
    val detail: String get() = phoneNumber.ifBlank { email }

    /** Combined non-empty secondary metadata (email, nickname, organization) for search indexing. */
    val searchableMetadata: String
        get() = buildString {
            if (email.isNotBlank()) append(email.trim())
            if (nickname.isNotBlank()) {
                if (isNotEmpty()) append(' ')
                append(nickname.trim())
            }
            if (organization.isNotBlank()) {
                if (isNotEmpty()) append(' ')
                append(organization.trim())
            }
        }
}

@Immutable
data class FileItem(
    val name: String,
    val path: String,
    val mimeType: String,
    val uri: String,
    val lastModifiedMs: Long = 0L,
    /** Matched FTS5 document text snippet (with `\uE001`/`\uE002` highlight sentinels), or null for filename-only hits. */
    val contentSnippet: String? = null,
    /** 1-based matched page/section number for FTS5 content hits (0 when matched by filename only). */
    val matchedPage: Int = 0
) {
    /** Extension-stripped normalized filename tokens, computed lazily once for O(1) Person Hub matching. */
    internal val normalizedBaseTokens: List<String> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        com.pixel.intelligentsearch.core.search.QueryNormalizer.normalize(base)
            .split(' ')
            .filter { it.isNotEmpty() }
    }
}

object SystemDataProvider {

    private val APP_ITEM_COMPARATOR: Comparator<AppItem> =
        compareBy<AppItem, String>(String.CASE_INSENSITIVE_ORDER) { it.name }
            .thenBy { it.profileType.ordinal }

    @Volatile
    private var cachedApps: List<AppItem>? = null

    @Volatile
    private var cachedAppMetadata: Pair<Long, List<AppItem>>? = null

    /** Bumped on [invalidateAppsCache] so an in-flight scan or incremental update cannot publish stale pre-locale labels. */
    private val cacheGeneration = java.util.concurrent.atomic.AtomicLong(0L)
    /** Bumped on both [invalidateAppsCache] and [appChanged] so metadata-only callers stay fresh without draining [changedApps]. */
    private val metadataGeneration = java.util.concurrent.atomic.AtomicLong(0L)

    /** Uses the Hilt singleton so only one LauncherApps callback and profile cache exist per process. */
    private fun getMultiProfileManager(context: Context): com.pixel.intelligentsearch.core.profile.MultiProfileManager =
        context.appEntryPoint.multiProfileManager()

    fun invalidateAppsCache() {
        cachedApps = null
        cachedAppMetadata = null
        changedApps.clear()
        cacheGeneration.incrementAndGet()
        metadataGeneration.incrementAndGet()
    }

    /** Apps a package event named since the list was read, as (package, profile); [getAllApps] reads just these again. */
    private val changedApps: MutableSet<Pair<String, android.os.UserHandle>> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /**
     * Notes that [packageName] was installed, updated, removed, suspended or had a component turned on or off in
     * [user]'s profile. The next [getAllApps] reads that one package again and keeps every other app, icon included,
     * rather than scanning the device: with every package visible to this app such events arrive all day, and each
     * full scan loads every app's icon. A package that had no launcher icon and still has none changes nothing.
     */
    fun appChanged(packageName: String, user: android.os.UserHandle) {
        changedApps.add(packageName to user)
        metadataGeneration.incrementAndGet()
    }

    /** Reads every launchable app from the device. Replaceable in tests, which count how often a scan runs. */
    @VisibleForTesting
    internal var appScanner: suspend (Context, Boolean) -> List<AppItem> = { context, forceRefresh -> scanApps(context, forceRefresh) }

    /**
     * Reads one package's launchable apps in one profile
     * ([com.pixel.intelligentsearch.core.profile.MultiProfileManager.getProfileApps]); null when they can't
     * be read. Replaceable in tests.
     */
    @VisibleForTesting
    internal var packageScanner: suspend (Context, String, android.os.UserHandle) -> List<AppItem>? = { context, packageName, user ->
        try {
            getMultiProfileManager(context).getProfileApps(packageName, user)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    /**
     * [apps] with one entry per package, in the order they come, for lists that work per package (Hidden Apps):
     * of a package's launcher icons (Phone and Contacts in one package on some phones), the screen the package opens
     * to stands for it, not the first by name. Only packages with more than one icon ask PackageManager.
     */
    fun onePerPackage(context: Context, apps: List<AppItem>): List<AppItem> =
        apps.groupBy { it.packageName }.values.map { icons ->
            if (icons.all { it.activityName == icons.first().activityName }) return@map icons.first()
            val opensTo = launchActivity(context, icons.first().packageName)
            icons.firstOrNull { it.activityName == opensTo } ?: icons.first()
        }

    /**
     * The name of the screen [packageName] opens to, as its launcher icon shows it; for a package with several icons,
     * where the app's own label may name another. Null when it has none. Asks PackageManager, so not on the main thread.
     */
    fun launchScreenName(context: Context, packageName: String): String? = runCatching {
        val pm = context.packageManager
        val launch = pm.getLaunchIntentForPackage(packageName) ?: return@runCatching null
        com.pixel.intelligentsearch.App.markExternalAppResourcesLoaded()
        pm.resolveActivity(launch, 0)?.loadLabel(pm)?.toString()?.takeIf { it.isNotBlank() }
    }.getOrNull()

    private fun launchActivity(context: Context, packageName: String): String? =
        runCatching { context.packageManager.getLaunchIntentForPackage(packageName)?.component?.className }.getOrNull()

    /** One app scan at a time: callers that arrive together (overlay, index, widget at start-up) share its result. */
    private val appsLock = Mutex()

    /** Test hook invoked when a caller arrives while another scan already holds [appsLock]. */
    @Volatile
    @VisibleForTesting
    internal var onAppsLockContended: (() -> Unit)? = null

    /**
     * Every launchable app, from the list last read unless [forceRefresh]. Packages an event named since ([appChanged])
     * are read again first; the list returned is the same instance when that changed nothing.
     */
    suspend fun getAllApps(context: Context, forceRefresh: Boolean = false): List<AppItem> = withContext(Dispatchers.IO) {
        if (!forceRefresh && changedApps.isEmpty()) {
            val generation = cacheGeneration.get()
            cachedApps?.let { if (cacheGeneration.get() == generation) return@withContext it }
        }

        if (!appsLock.tryLock()) {
            onAppsLockContended?.invoke()
            appsLock.lock()
        }
        try {
            // A caller that waited here usually finds the scan it was waiting on already cached.
            val cachedGeneration = cacheGeneration.get()
            if (!forceRefresh) cachedApps?.let { cached -> withChangedApps(context, cached, cachedGeneration)?.let { return@withContext it } }
            val scanGeneration = cacheGeneration.get()
            // A full scan reads every change noted so far; one noted while it runs is read again after it.
            val noted = changedApps.toList()
            changedApps.removeAll(noted.toSet())
            val finalApps = try {
                appScanner(context, forceRefresh)
            } catch (t: Throwable) {
                // A scan that was cancelled read none of them.
                if (cacheGeneration.get() == scanGeneration) changedApps.addAll(noted)
                throw t
            }
            if (cacheGeneration.get() == scanGeneration && (finalApps.isNotEmpty() || cachedApps == null)) {
                cachedApps = finalApps
            }
            finalApps
        } finally {
            appsLock.unlock()
        }
    }

    /**
     * Fast metadata-only list of launchable apps (for callers such as AppFunctions that only read names, packages,
     * and profile flags and never render icons). Reuses [cachedApps] when warm; otherwise queries
     * `LauncherApps.getActivityList` directly without decoding icons or building actions.
     */
    suspend fun getAllAppMetadata(context: Context): List<AppItem> = withContext(Dispatchers.IO) {
        val generation = cacheGeneration.get()
        val metaGen = metadataGeneration.get()
        if (changedApps.isEmpty()) {
            cachedApps?.let { if (cacheGeneration.get() == generation) return@withContext it }
        }
        cachedAppMetadata?.let { (cachedGen, items) ->
            if (cachedGen == metaGen) return@withContext items
        }
        val mergedMap = LinkedHashMap<String, AppItem>()
        try {
            val multiProfileManager = getMultiProfileManager(context)
            val profileApps = multiProfileManager.getAllProfileAppMetadata()
            for (app in profileApps) {
                val activity = "${app.packageName}/${app.activityName.orEmpty()}"
                val key = if (app.profileType != ProfileType.PERSONAL) "${activity}_${app.userHandle}" else activity
                mergedMap[key] = app
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {}

        // 2. Always merge any personal-profile launcher activities PackageManager exposes that LauncherApps omitted.
        val pm = context.packageManager
        val resolveInfos = try {
            queryPersonalLauncherActivities(pm)
        } catch (_: Throwable) {
            emptyList()
        }
        resolveInfos.asSequence()
            .distinctBy { it.activityInfo.packageName to it.activityInfo.name }
            .forEach {
                val packageName = it.activityInfo.packageName
                val activityName = it.activityInfo.name
                val key = "$packageName/$activityName"
                if (key in mergedMap) return@forEach
                val label = runCatching { it.loadLabel(pm).toString() }.getOrNull()?.takeIf { s -> s.isNotBlank() }
                    ?: runCatching { pm.getApplicationLabel(it.activityInfo.applicationInfo).toString() }.getOrNull()?.takeIf { s -> s.isNotBlank() }
                    ?: packageName
                mergedMap[key] = AppItem(
                    name = label,
                    packageName = packageName,
                    icon = null,
                    activityName = activityName
                )
            }
        val sorted = mergedMap.values.sortedWith(APP_ITEM_COMPARATOR)
        if (metadataGeneration.get() == metaGen && cacheGeneration.get() == generation) {
            cachedAppMetadata = metaGen to sorted
        }
        sorted
    }

    /**
     * [cached] with each package in [changedApps] read again in its profile, and caches it; [cached] itself when that
     * changed nothing. Null when a package can't be read, for a full scan instead. Like [scanApps], it keeps one entry
     * per launcher icon (a package can have several, such as Phone and Contacts) in each profile. Called under [appsLock].
     */
    private suspend fun withChangedApps(context: Context, cached: List<AppItem>, generation: Long): List<AppItem>? {
        if (changedApps.isEmpty()) return if (cacheGeneration.get() == generation) cached else null
        val changed = changedApps.toList()
        changedApps.removeAll(changed.toSet())
        val me = android.os.Process.myUserHandle()
        var updated: MutableList<AppItem>? = null
        try {
            for ((packageName, user) in changed) {
                val fresh = packageScanner(context, packageName, user) ?: run {
                    // The full scan that follows takes these with it, and puts them back if it is cancelled.
                    if (cacheGeneration.get() == generation) changedApps.addAll(changed)
                    return null
                }
                // The personal profile's apps read through PackageManager carry no user.
                fun sameApp(app: AppItem) = app.packageName == packageName && (app.userHandle ?: me) == user
                val current = updated ?: cached
                // A package that had no launcher icon here and still has none (most updates and component changes).
                if (fresh.isEmpty() && current.none(::sameApp)) continue
                val list = updated ?: cached.toMutableList().also { updated = it }
                list.removeAll(::sameApp)
                list.addAll(fresh)
            }
        } catch (t: Throwable) {
            // A reindex cancelled by the next package event would lose these: noted again, they're read next time.
            if (cacheGeneration.get() == generation) changedApps.addAll(changed)
            throw t
        }
        if (cacheGeneration.get() != generation) return null
        val apps = if (updated != null) {
            // In scanApps' order: by name, a personal app before its copies in other profiles.
            updated.sortWith(APP_ITEM_COMPARATOR)
            updated
        } else {
            cached
        }
        if (apps !== cached) cachedApps = apps
        return apps
    }

    /**
     * Every launchable app in every profile, by name: one entry per launcher icon, as the home screen shows them, so a
     * package with two (Phone and Contacts on some phones) keeps both. When nothing at all can be read, the last list
     * read stands in, so a failed PackageManager query never empties the results.
     */
    private suspend fun scanApps(context: Context, forceRefresh: Boolean): List<AppItem> {
        val mergedMap = LinkedHashMap<String, AppItem>()

        // 1. Discover multi-profile apps (Personal, Work Profile, Private Space, Dual Apps) first via LauncherApps
        try {
            val multiProfileManager = getMultiProfileManager(context)
            val profileApps = multiProfileManager.getAllProfileApps(forceRefresh, sorted = false)
            for (app in profileApps) {
                val activity = "${app.packageName}/${app.activityName.orEmpty()}"
                val key = if (app.profileType != ProfileType.PERSONAL) "${activity}_${app.userHandle}" else activity
                mergedMap[key] = app
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            // Fall through to PackageManager fallback below
        }

        // 2. Always merge personal-profile launcher activities from PackageManager that LauncherApps omitted
        //    (e.g. sideloaded APKs like MiXplorer or dynamically switched <activity-alias> icons like Solid Explorer).
        //    Keys already in mergedMap are skipped before decoding any icon/label, so normal delta cost is negligible.
        val pm = context.packageManager
        val resolveInfos = try {
            queryPersonalLauncherActivities(pm)
        } catch (e: Throwable) {
            android.util.Log.w("SystemDataProvider", "IPC binder transaction error querying activities", e)
            if (mergedMap.isEmpty()) {
                cachedApps?.let { return it }
            }
            emptyList()
        }
        var loadedPmResources = false
        resolveInfos.asSequence()
            .distinctBy { it.activityInfo.packageName to it.activityInfo.name }
            .forEach { ri ->
                val packageName = ri.activityInfo.packageName
                val activityName = ri.activityInfo.name
                val key = "$packageName/$activityName"
                if (key in mergedMap) return@forEach
                loadedPmResources = true
                val label = runCatching { ri.loadLabel(pm).toString() }.getOrNull()?.takeIf { it.isNotBlank() }
                    ?: runCatching { pm.getApplicationLabel(ri.activityInfo.applicationInfo).toString() }.getOrNull()?.takeIf { it.isNotBlank() }
                    ?: packageName
                mergedMap[key] = AppItem(
                    name = label,
                    packageName = packageName,
                    icon = null,
                    actions = getAppActions(packageName),
                    activityName = activityName
                )
            }
        if (loadedPmResources) com.pixel.intelligentsearch.App.markExternalAppResourcesLoaded()

        return mergedMap.values.sortedWith(APP_ITEM_COMPARATOR)
    }

    private fun queryPersonalLauncherActivities(pm: PackageManager): List<android.content.pm.ResolveInfo> {
        val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(mainIntent, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(mainIntent, PackageManager.MATCH_ALL)
        }
    }

    /** How much an app has been used lately: on how many of the last days, and when it was last in the foreground. */
    data class AppUsage(val daysUsed: Int, val lastUsedMs: Long)

    /**
     * Usage per package over the last [days] from daily usage buckets, for ranking apps people actually open.
     * Empty when usage access isn't granted.
     */
    fun getAppUsage(context: Context, days: Int = 14): Map<String, AppUsage> {
        val usageStatsManager = context.getSystemService(UsageStatsManager::class.java) ?: return emptyMap()
        val now = System.currentTimeMillis()
        val buckets = try {
            usageStatsManager.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, now - days * 24L * 60 * 60 * 1000, now)
        } catch (_: Exception) {
            null
        } ?: return emptyMap()
        return buckets.filter { it.totalTimeInForeground > 0 }
            .groupBy { it.packageName }
            .mapValues { (_, stats) -> AppUsage(stats.size.coerceAtMost(days), stats.maxOf { it.lastTimeUsed }) }
    }

    /**
     * The apps used in the last 24 hours, latest first, at most eight. Hidden apps are left out, and so is this app:
     * it is the one open, so a slot for it opens nothing new.
     */
    suspend fun getRecentApps(context: Context, hiddenApps: Set<String> = emptySet(), fallbackToAll: Boolean = true): List<AppItem> = withContext(Dispatchers.IO) {
        val leftOut = hiddenApps + context.packageName
        val usageStatsManager = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            ?: run {
                if (!fallbackToAll) return@withContext emptyList()
                return@withContext getAllApps(context).filter { !leftOut.contains(it.packageName) }.take(8)
            }
        val time = System.currentTimeMillis()
        val stats = try {
            usageStatsManager.queryUsageStats(
                UsageStatsManager.INTERVAL_DAILY,
                time - 1000 * 60 * 60 * 24, // Last 24 hours
                time
            ) ?: emptyList()
        } catch (_: Throwable) {
            emptyList()
        }

        // The last 24 hours span two daily buckets, so an app used on both days comes back twice; only its latest
        // use counts, or the duplicates would take the slots of other apps.
        val sortedStats = stats.filter { it.totalTimeInForeground > 0 && !leftOut.contains(it.packageName) }
            .sortedByDescending { it.lastTimeUsed }
            .distinctBy { it.packageName }

        if (sortedStats.isEmpty() && !fallbackToAll) {
            return@withContext emptyList()
        }

        val allApps = getAllApps(context)
        if (sortedStats.isNotEmpty()) {
            val appByPackage = HashMap<String, AppItem>(allApps.size)
            for (app in allApps) {
                val existing = appByPackage[app.packageName]
                if (existing == null || (existing.profileType != ProfileType.PERSONAL && app.profileType == ProfileType.PERSONAL)) {
                    appByPackage[app.packageName] = app
                }
            }
            val recentApps = ArrayList<AppItem>(8)
            val pm = context.packageManager
            for (stat in sortedStats) {
                if (recentApps.size >= 8) break // Max 8 recent apps
                val app = appByPackage[stat.packageName] ?: run {
                    if (pm.getLaunchIntentForPackage(stat.packageName) == null) null
                    else try {
                        val appInfo = pm.getApplicationInfo(stat.packageName, 0)
                        val name = pm.getApplicationLabel(appInfo).toString()
                        com.pixel.intelligentsearch.App.markExternalAppResourcesLoaded()
                        AppItem(name = name, packageName = stat.packageName, icon = null, actions = getAppActions(stat.packageName))
                    } catch (_: Exception) {
                        null
                    }
                } ?: continue
                recentApps.add(app)
            }
            if (recentApps.isNotEmpty()) {
                return@withContext recentApps
            }
        }

        if (!fallbackToAll) return@withContext emptyList()
        allApps.filter { !leftOut.contains(it.packageName) }.take(8)
    }

    suspend fun getContextAwareQuickApps(context: Context, hiddenApps: Set<String> = emptySet()): List<AppItem> = withContext(Dispatchers.IO) {
        val recents = getRecentApps(context, hiddenApps)
        if (recents.size >= 6) {
            return@withContext recents.take(6)
        }
        // As in getRecentApps, this app itself isn't one to offer.
        val allApps = getAllApps(context).filter { it.packageName !in hiddenApps && it.packageName != context.packageName }
        val combined = (recents + allApps).distinctBy { it.packageName }
        combined.take(6)
    }

    /**
     * The first phone number in [text] with at least seven digits, as written there; empty when it has none. Digits
     * inside a link and a meeting's ID, passcode or PIN are not numbers to call.
     */
    internal fun phoneIn(text: String): String {
        var digits = 0
        for (i in 0 until text.length) {
            if (text[i].isDigit() && ++digits >= 7) break
        }
        if (digits < 7) return ""
        val plain = android.util.Patterns.WEB_URL.matcher(text).replaceAll(" ")
        val matcher = android.util.Patterns.PHONE.matcher(plain)
        while (matcher.find()) {
            val found = matcher.group().trim()
            val label = plain.substring(maxOf(0, matcher.start() - 16), matcher.start())
            if (found.count { it.isDigit() } >= 7 && !MEETING_CODE_LABEL.containsMatchIn(label)) return found
        }
        return ""
    }

    /** "Meeting ID:", "Passcode", "PIN:" and the like, just before a run of digits. */
    private val MEETING_CODE_LABEL = Regex("""(\bid|\bpin|passcode|password|\bcode)\s*[:#]?\s*$""", RegexOption.IGNORE_CASE)

    /**
     * The places in an event's [location], as typed, without its online meeting: a link, or the name calendar apps put
     * there for one ("Microsoft Teams Meeting", "Zoom"). Empty when that is all it holds.
     */
    internal fun placeIn(location: String): String {
        if (location.isBlank()) return ""
        return location.split(';')
            .map { it.trim() }
            .filter { it.isNotEmpty() && !ONLINE_MEETING.matches(it) && !android.util.Patterns.WEB_URL.matcher(it).matches() }
            .joinToString("; ")
    }

    private val ONLINE_MEETING = Regex(
        """(microsoft teams|teams|zoom|google meet|webex|skype|skype for business)( meeting)?|online( meeting)?""",
        RegexOption.IGNORE_CASE
    )

    /**
     * Calendar instances from now to the end of tomorrow, in start order: tomorrow's first event can be more than a day
     * away, and the Discover Overlay's Tomorrow card needs it. Each reader keeps the span it shows. [wholeToday] also
     * keeps today's events that have already ended, for the 24-hour Day Arc dial.
     */
    suspend fun getUpcomingEvents(context: Context, wholeToday: Boolean = false): List<CalendarEvent> = withContext(Dispatchers.IO) {
        val events = mutableListOf<CalendarEvent>()
        if (context.checkSelfPermission(android.Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
            return@withContext events
        }

        try {
            val now = System.currentTimeMillis()
            val zone = java.time.ZoneId.systemDefault()
            val today = java.time.LocalDate.now(zone)
            val tomorrow = today.plusDays(1)
            val tomorrowEnd = today.plusDays(2).atStartOfDay(zone).toInstant().toEpochMilli()
            val earliest = if (wholeToday) today.atStartOfDay(zone).toInstant().toEpochMilli() else now
            // All-day instances are stored at midnight UTC, so pad the query window to cover both local
            // [earliest, tomorrowEnd] and UTC [todayUtcStart, todayUtcStart + 2 days) across all time zones.
            val todayUtcStart = today.atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
            val tomorrowUtcEnd = today.plusDays(2).atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
            val queryStart = minOf(earliest, todayUtcStart)
            val queryEnd = maxOf(tomorrowEnd, tomorrowUtcEnd)

            val builder = CalendarContract.Instances.CONTENT_URI.buildUpon()
            android.content.ContentUris.appendId(builder, queryStart)
            android.content.ContentUris.appendId(builder, queryEnd)

            val projection = arrayOf(
                CalendarContract.Instances.TITLE,
                CalendarContract.Instances.BEGIN,
                CalendarContract.Instances.END,
                CalendarContract.Instances.EVENT_ID,
                CalendarContract.Instances.ALL_DAY,
                CalendarContract.Instances.EVENT_LOCATION,
                CalendarContract.Instances.DESCRIPTION,
                CalendarContract.Instances.SELF_ATTENDEE_STATUS
            )

            context.contentResolver.query(
                builder.build(),
                projection,
                // Calendars the user hid in their calendar app stay hidden here too.
                "${CalendarContract.Instances.VISIBLE} = 1",
                null,
                "${CalendarContract.Instances.BEGIN} ASC"
            )?.use { cursor ->
                val titleIndex = cursor.getColumnIndex(CalendarContract.Instances.TITLE)
                val dtStartIndex = cursor.getColumnIndex(CalendarContract.Instances.BEGIN)
                val dtEndIndex = cursor.getColumnIndex(CalendarContract.Instances.END)
                val eventIdIndex = cursor.getColumnIndex(CalendarContract.Instances.EVENT_ID)
                val allDayIndex = cursor.getColumnIndex(CalendarContract.Instances.ALL_DAY)
                val locationIndex = cursor.getColumnIndex(CalendarContract.Instances.EVENT_LOCATION)
                val descriptionIndex = cursor.getColumnIndex(CalendarContract.Instances.DESCRIPTION)
                val responseIndex = cursor.getColumnIndex(CalendarContract.Instances.SELF_ATTENDEE_STATUS)
                // Honours the user's 12/24-hour preference and locale instead of always printing AM/PM.
                val timeFormat = android.text.format.DateFormat.getTimeFormat(context)

                // Every instance in the window: At a Glance shows the first few of the next day, the Discover Overlay the timed ones ahead.
                while (cursor.moveToNext()) {
                    // A meeting the user declined isn't part of their day.
                    if (responseIndex >= 0 && !cursor.isNull(responseIndex) &&
                        cursor.getInt(responseIndex) == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED
                    ) continue
                    val title = if (titleIndex >= 0) cursor.getString(titleIndex) else null
                    val startTimeMillis = if (dtStartIndex >= 0) cursor.getLong(dtStartIndex) else 0L
                    val hasEnd = dtEndIndex >= 0 && !cursor.isNull(dtEndIndex)
                    val endTimeMillis = if (hasEnd) cursor.getLong(dtEndIndex) else startTimeMillis
                    val eventId = if (eventIdIndex >= 0) cursor.getLong(eventIdIndex) else 0L
                    val allDay = allDayIndex >= 0 && cursor.getInt(allDayIndex) != 0
                    if (hasEnd) {
                        if (allDay) {
                            val startDate = java.time.Instant.ofEpochMilli(startTimeMillis).atOffset(java.time.ZoneOffset.UTC).toLocalDate()
                            val endDate = if (endTimeMillis > startTimeMillis) {
                                val rawEnd = java.time.Instant.ofEpochMilli(endTimeMillis).atOffset(java.time.ZoneOffset.UTC).toLocalDate()
                                if (rawEnd.isAfter(startDate)) rawEnd else startDate.plusDays(1)
                            } else {
                                startDate.plusDays(1)
                            }
                            val inRange = !startDate.isAfter(tomorrow) && endDate.isAfter(today)
                            if (!inRange) continue
                        } else {
                            if (endTimeMillis <= earliest || startTimeMillis >= tomorrowEnd) continue
                        }
                    }
                    // An all-day event starts at midnight UTC, which local time would show as some odd hour.
                    val timeString = if (allDay) "All day" else timeFormat.format(java.util.Date(startTimeMillis))

                    val rawLocation = if (locationIndex >= 0) cursor.getString(locationIndex).orEmpty() else ""
                    val location = placeIn(rawLocation)
                    val description = if (descriptionIndex >= 0) cursor.getString(descriptionIndex).orEmpty() else ""
                    val combinedNotes = "$rawLocation\n$description"
                    events.add(
                        CalendarEvent(
                            title = title ?: "Event",
                            startTime = timeString,
                            eventId = eventId,
                            beginMillis = startTimeMillis,
                            allDay = allDay,
                            location = location,
                            phone = phoneIn(combinedNotes),
                            endMillis = endTimeMillis,
                            meetingUrl = extractMeetingUrl(combinedNotes)
                        )
                    )
                }
            }
        } catch (_: Throwable) {}
        events
    }

    private val HTTPS_URL_REGEX = Regex("""https://[^\s<>"'()\[\]{}\\]+""", RegexOption.IGNORE_CASE)
    private val DNS_LABEL_REGEX = Regex("""^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$""")
    private val TRUSTED_MEETING_HOSTS = setOf(
        "meet.google.com",
        "zoom.us",
        "teams.microsoft.com",
        "teams.live.com",
        "webex.com",
        "meet.jit.si",
        "whereby.com",
        "discord.gg"
    )
    private const val SEARCHABLE_EVENTS_PAST_DAYS = 7L
    private const val SEARCHABLE_EVENTS_FUTURE_DAYS = 90L
    private const val MAX_SEARCHABLE_EVENTS = 400
    private const val MAX_SEARCHABLE_CURSOR_ROWS = 3_000

    /**
     * Extracts the first strictly validated HTTPS video-meeting link from [text] (Google Meet, Zoom,
     * Teams, Webex, Jitsi, Whereby, or Discord), returning an empty string if none is valid.
     *
     * Uses [java.net.URI] and strict ASCII DNS label validation to reject userinfo (`@`), backslashes,
     * percent-encoded authorities (`%2f`/`%40`), non-443 ports, and malformed hostnames.
     */
    internal fun extractMeetingUrl(text: String): String {
        if (text.isBlank() || !text.contains("https://", ignoreCase = true)) return ""
        for (match in HTTPS_URL_REGEX.findAll(text)) {
            val cleaned = match.value.trimEnd('.', ',', ';', ':', '!', '?', ')', ']', '}')
            if (cleaned.any { it.isISOControl() || it.isWhitespace() || it == '\\' || it == '"' || it == '\'' }) continue
            val uri = runCatching { java.net.URI(cleaned) }.getOrNull() ?: continue
            if (!uri.scheme.equals("https", ignoreCase = true)) continue
            if (uri.rawUserInfo != null) continue
            val rawAuthority = uri.rawAuthority ?: continue
            if ('@' in rawAuthority || '%' in rawAuthority || '\\' in rawAuthority) continue
            if (uri.port != -1 && uri.port != 443) continue
            val rawHost = uri.host?.lowercase(java.util.Locale.ROOT) ?: continue
            val host = rawHost.trimEnd('.')
            if (host.isEmpty() || host.length > 253) continue
            val labels = host.split('.')
            if (labels.size < 2 || labels.any { !DNS_LABEL_REGEX.matches(it) }) continue
            val rawPath = uri.rawPath.orEmpty()
            // Require a non-root meeting path so bare homepages (e.g. "https://zoom.us" or "https://meet.google.com/")
            // neither show a bogus Join Call chip nor shadow an actual join URL later in the description.
            if (rawPath.length <= 1 || !rawPath.startsWith("/")) continue
            val trusted = host in TRUSTED_MEETING_HOSTS ||
                host.endsWith(".zoom.us") ||
                host.endsWith(".webex.com") ||
                (host == "discord.com" && (rawPath.startsWith("/channels/") || rawPath.startsWith("/invite/")))
            if (!trusted) continue
            val canonical = buildString {
                append("https://")
                append(host)
                append(rawPath)
                uri.rawQuery?.let { append('?').append(it) }
                uri.rawFragment?.let { append('#').append(it) }
            }
            return canonical
        }
        return ""
    }

    /**
     * Calendar event instances across a practical search window (7 days back through 90 days ahead)
     * for in-overlay search. Requires [android.Manifest.permission.READ_CALENDAR]; returns empty if
     * ungranted, skips hidden calendars and declined invitations, and deduplicates recurring series
     * during cursor traversal so daily/weekday series cannot crowd out events later in the 90-day window.
     */
    suspend fun getSearchableEvents(context: Context): List<CalendarEvent> = withContext(Dispatchers.IO) {
        if (context.checkSelfPermission(android.Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
            return@withContext emptyList()
        }
        val byEventId = LinkedHashMap<Long, CalendarEvent>()
        val noIdEvents = ArrayList<CalendarEvent>()
        try {
            val zone = java.time.ZoneId.systemDefault()
            val nowMs = System.currentTimeMillis()
            val today = java.time.LocalDate.now(zone)
            val pastStartDay = today.minusDays(SEARCHABLE_EVENTS_PAST_DAYS)
            val futureEndDay = today.plusDays(SEARCHABLE_EVENTS_FUTURE_DAYS)
            val pastWindowStart = minOf(
                pastStartDay.atStartOfDay(zone).toInstant().toEpochMilli(),
                pastStartDay.atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
            )
            // Start 1 day before today so all-day events stored at UTC midnight today are always included in the upcoming pass.
            val upcomingWindowStart = minOf(
                today.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(),
                today.minusDays(1).atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
            )
            val futureWindowEnd = maxOf(
                futureEndDay.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(),
                futureEndDay.plusDays(1).atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
            )

            val projection = arrayOf(
                CalendarContract.Instances.TITLE,
                CalendarContract.Instances.BEGIN,
                CalendarContract.Instances.END,
                CalendarContract.Instances.EVENT_ID,
                CalendarContract.Instances.ALL_DAY,
                CalendarContract.Instances.EVENT_LOCATION,
                CalendarContract.Instances.DESCRIPTION,
                CalendarContract.Instances.SELF_ATTENDEE_STATUS
            )
            val timeFormat = android.text.format.DateFormat.getTimeFormat(context)
            var scannedRows = 0

            fun scanWindow(windowStart: Long, windowEnd: Long, sortOrder: String, wantUpcoming: Boolean) {
                val builder = CalendarContract.Instances.CONTENT_URI.buildUpon()
                android.content.ContentUris.appendId(builder, windowStart)
                android.content.ContentUris.appendId(builder, windowEnd)
                context.contentResolver.query(
                    builder.build(),
                    projection,
                    "${CalendarContract.Instances.VISIBLE} = 1",
                    null,
                    sortOrder
                )?.use { cursor ->
                    val titleIndex = cursor.getColumnIndex(CalendarContract.Instances.TITLE)
                    val dtStartIndex = cursor.getColumnIndex(CalendarContract.Instances.BEGIN)
                    val dtEndIndex = cursor.getColumnIndex(CalendarContract.Instances.END)
                    val eventIdIndex = cursor.getColumnIndex(CalendarContract.Instances.EVENT_ID)
                    val allDayIndex = cursor.getColumnIndex(CalendarContract.Instances.ALL_DAY)
                    val locationIndex = cursor.getColumnIndex(CalendarContract.Instances.EVENT_LOCATION)
                    val descriptionIndex = cursor.getColumnIndex(CalendarContract.Instances.DESCRIPTION)
                    val responseIndex = cursor.getColumnIndex(CalendarContract.Instances.SELF_ATTENDEE_STATUS)

                    while (cursor.moveToNext() && scannedRows < MAX_SEARCHABLE_CURSOR_ROWS) {
                        scannedRows++
                        if (responseIndex >= 0 && !cursor.isNull(responseIndex) &&
                            cursor.getInt(responseIndex) == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED
                        ) continue
                        val title = if (titleIndex >= 0) cursor.getString(titleIndex)?.trim().orEmpty() else ""
                        if (title.isEmpty()) continue
                        val startMillis = if (dtStartIndex >= 0) cursor.getLong(dtStartIndex) else 0L
                        val hasEnd = dtEndIndex >= 0 && !cursor.isNull(dtEndIndex)
                        val endMillis = if (hasEnd) cursor.getLong(dtEndIndex) else startMillis
                        val eventId = if (eventIdIndex >= 0) cursor.getLong(eventIdIndex) else 0L
                        val allDay = allDayIndex >= 0 && cursor.getInt(allDayIndex) != 0
                        val isUpcoming = com.pixel.intelligentsearch.core.search.CalendarSearchMatcher.effectiveEndMillis(
                            startMillis, endMillis, allDay, zone
                        ) >= nowMs
                        if (isUpcoming != wantUpcoming) continue

                        // Skip worse occurrences of an already-tracked recurring series before doing string/regex work.
                        val existing = if (eventId > 0L) byEventId[eventId] else null
                        if (existing != null) {
                            val candidateBetter = com.pixel.intelligentsearch.core.search.CalendarSearchMatcher.isBetterTiming(
                                candBegin = startMillis,
                                candEnd = endMillis,
                                candAllDay = allDay,
                                currBegin = existing.beginMillis,
                                currEnd = existing.endMillis,
                                currAllDay = existing.allDay,
                                nowMs = nowMs,
                                zone = zone
                            )
                            if (!candidateBetter) continue
                        } else if (byEventId.size + noIdEvents.size >= MAX_SEARCHABLE_EVENTS) {
                            continue
                        }

                        val timeString = if (allDay) "All day" else timeFormat.format(java.util.Date(startMillis))
                        val rawLocation = if (locationIndex >= 0) cursor.getString(locationIndex).orEmpty() else ""
                        val location = placeIn(rawLocation)
                        val description = if (descriptionIndex >= 0) cursor.getString(descriptionIndex).orEmpty() else ""
                        val combinedNotes = "$rawLocation\n$description"
                        val event = CalendarEvent(
                            title = title,
                            startTime = timeString,
                            eventId = eventId,
                            beginMillis = startMillis,
                            allDay = allDay,
                            location = location,
                            phone = phoneIn(combinedNotes),
                            endMillis = endMillis,
                            meetingUrl = extractMeetingUrl(combinedNotes)
                        )
                        if (eventId > 0L) {
                            byEventId[eventId] = event
                        } else if (byEventId.size + noIdEvents.size < MAX_SEARCHABLE_EVENTS) {
                            noIdEvents.add(event)
                        }
                    }
                }
            }

            // Pass 1: upcoming and in-progress events first (ASC) so far-future appointments/flights are never evicted.
            scanWindow(upcomingWindowStart, futureWindowEnd, "${CalendarContract.Instances.BEGIN} ASC", wantUpcoming = true)
            // Pass 2: backfill recent past 7 days (DESC, most recent first) with remaining slots.
            if (byEventId.size + noIdEvents.size < MAX_SEARCHABLE_EVENTS && scannedRows < MAX_SEARCHABLE_CURSOR_ROWS) {
                scanWindow(pastWindowStart, nowMs, "${CalendarContract.Instances.BEGIN} DESC", wantUpcoming = false)
            }
        } catch (_: Throwable) {}
        ArrayList<CalendarEvent>(byEventId.size + noIdEvents.size).apply {
            addAll(byEventId.values)
            addAll(noIdEvents)
        }
    }

    /**
     * Contacts whose name or number matches [query]. [forActions] also reads what the contact buttons need, their
     * email addresses and chat numbers; callers that only want names and numbers skip those queries.
     */
    suspend fun getContacts(context: Context, query: String, forActions: Boolean = true): List<ContactItem> = withContext(Dispatchers.IO) {
        if (query.isEmpty() || context.checkSelfPermission(android.Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return@withContext emptyList()
        }

        val phoneRows = ArrayList<RawContact>(15)
        val phoneIds = HashSet<Long>(15)
        try {
            val uri = ContactsContract.CommonDataKinds.Phone.CONTENT_FILTER_URI.buildUpon()
                .appendPath(query)
                .build()
            val projection = arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER,
                ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
                ContactsContract.CommonDataKinds.Phone.LOOKUP_KEY
            )

            context.contentResolver.query(
                uri,
                projection,
                null,
                null,
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC, " +
                    "${ContactsContract.Data.IS_SUPER_PRIMARY} DESC, " +
                    "${ContactsContract.Data.IS_PRIMARY} DESC"
            )?.use { cursor ->
                val nameIndex = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numberIndex = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                val lookupKeyIndex = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.LOOKUP_KEY)
                val idIndex = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.CONTACT_ID)

                val seenKeys = HashSet<String>(15)
                while (cursor.moveToNext() && phoneRows.size < 15) {
                    val name = if (nameIndex >= 0) cursor.getString(nameIndex) ?: "" else ""
                    val number = if (numberIndex >= 0) cursor.getString(numberIndex) ?: "" else ""
                    val lookupKey = if (lookupKeyIndex >= 0) cursor.getString(lookupKeyIndex) ?: "" else ""
                    val id = if (idIndex >= 0) cursor.getLong(idIndex) else 0L

                    val lookupUri = ContactsContract.Contacts.getLookupUri(id, lookupKey)?.toString() ?: ""

                    if (name.isNotBlank() || number.isNotBlank()) {
                        val uniqueKey = lookupUri.ifEmpty { "$name:$number" }
                        if (seenKeys.add(uniqueKey)) {
                            phoneRows.add(RawContact(id, name, number, lookupUri))
                            phoneIds.add(id)
                        }
                    }
                }
            }
        } catch (_: Throwable) {}

        if (!forActions) {
            val seen = HashSet<String>(phoneRows.size)
            val result = ArrayList<ContactItem>(phoneRows.size)
            for (row in phoneRows) {
                val key = row.lookupUri.ifEmpty { "${row.name}:${row.number}" }
                if (seen.add(key)) result.add(ContactItem(row.name, row.number, row.lookupUri))
            }
            return@withContext result
        }

        // Contacts with no number, which only an email address makes useful; not for callers that skip addresses.
        val numberless = if (phoneRows.size < 15) {
            val filter = ContactsContract.Contacts.CONTENT_FILTER_URI.buildUpon().appendPath(query).build()
            contactsWithoutNumbers(context, filter, phoneIds, limit = 15 - phoneRows.size)
        } else emptyList()

        val allIds = ArrayList<Long>(phoneIds.size + numberless.size).apply {
            addAll(phoneIds)
            for (row in numberless) add(row.id)
        }
        val (chatNumbers, emails) = coroutineScope {
            // Exclude numberless IDs from phone chat-number lookup; run chat numbers and emails concurrently.
            val chatDeferred = async {
                if (phoneIds.isEmpty()) null else readChatNumbers(context, phoneIds.toList())
            }
            val emailDeferred = async {
                if (allIds.isEmpty()) emptyMap() else readEmails(context, allIds, onlyThese = true)
            }
            chatDeferred.await() to emailDeferred.await()
        }

        val seen = HashSet<String>(phoneRows.size + numberless.size)
        val result = ArrayList<ContactItem>(phoneRows.size + numberless.size)
        for (row in phoneRows) {
            val email = emails[row.id].orEmpty()
            val chat = chatNumbers?.bestFor(row.id)?.takeIf { it != row.number }.orEmpty()
            val key = row.lookupUri.ifEmpty { "${row.name}:${row.number}" }
            if (seen.add(key)) {
                result.add(ContactItem(row.name, row.number, row.lookupUri, email = email, chatNumber = chat))
            }
        }
        for (row in numberless) {
            val email = emails[row.id]
            if (email.isNullOrBlank()) continue
            val key = row.lookupUri.ifEmpty { "${row.name}:" }
            if (seen.add(key)) {
                result.add(ContactItem(row.name, "", row.lookupUri, email = email))
            }
        }
        result
    }

    private class RawContact(
        val id: Long,
        val name: String,
        val number: String,
        val lookupUri: String,
        val primaryRank: Int = 0
    )

    private data class ContactExtras(
        val nicknames: Map<Long, String>,
        val organizations: Map<Long, String>
    )

    /**
     * Contacts saved with no phone number (often ones synced from Gmail with only an email address), which the phone
     * rows never list, by contact id: read from [uri] (every contact, or the ones matching a search), leaving out
     * [phoneContactIds], at most [limit].
     */
    private fun contactsWithoutNumbers(
        context: Context,
        uri: android.net.Uri,
        phoneContactIds: Set<Long>,
        limit: Int = Int.MAX_VALUE
    ): List<RawContact> {
        val found = LinkedHashMap<Long, RawContact>()
        try {
            context.contentResolver.query(
                uri,
                arrayOf(ContactsContract.Contacts._ID, ContactsContract.Contacts.DISPLAY_NAME, ContactsContract.Contacts.LOOKUP_KEY),
                "${ContactsContract.Contacts.HAS_PHONE_NUMBER} = 0",
                null,
                ContactsContract.Contacts.DISPLAY_NAME + " ASC"
            )?.use { cursor ->
                val idIndex = cursor.getColumnIndexOrThrow(ContactsContract.Contacts._ID)
                val nameIndex = cursor.getColumnIndexOrThrow(ContactsContract.Contacts.DISPLAY_NAME)
                val lookupKeyIndex = cursor.getColumnIndexOrThrow(ContactsContract.Contacts.LOOKUP_KEY)
                while (found.size < limit && cursor.moveToNext()) {
                    val id = cursor.getLong(idIndex)
                    if (id <= 0L || id in phoneContactIds || id in found) continue
                    val name = cursor.getString(nameIndex)?.takeIf { it.isNotBlank() } ?: continue
                    val lookupUri = ContactsContract.Contacts.getLookupUri(id, cursor.getString(lookupKeyIndex).orEmpty())?.toString() ?: ""
                    found[id] = RawContact(id, name, "", lookupUri)
                }
            }
        } catch (e: Exception) {
            android.util.Log.w("IntelligentSearch", "Contacts without numbers unreadable", e)
        }
        return found.values.toList()
    }

    /** The most phone rows [readChatNumbers] reads, however many numbers the found contacts have saved. */
    private const val CHAT_NUMBER_ROWS = 300

    /**
     * Reads all phone rows for [contactIds] so a mobile beyond the search's 15-row cut-off still counts,
     * while the search's own query (which contacts it finds, their order, the number shown) stays as it was.
     */
    private fun readChatNumbers(context: Context, contactIds: List<Long>): ChatNumbers {
        val chatNumbers = ChatNumbers()
        if (contactIds.isEmpty()) return chatNumbers
        val wanted = contactIds.distinct()
        try {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI.buildUpon()
                    .appendQueryParameter(ContactsContract.LIMIT_PARAM_KEY, CHAT_NUMBER_ROWS.toString())
                    .build(),
                arrayOf(
                    ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
                    ContactsContract.CommonDataKinds.Phone.NUMBER,
                    *ChatNumbers.COLUMNS
                ),
                "${ContactsContract.CommonDataKinds.Phone.CONTACT_ID} IN (${wanted.joinToString(",") { "?" }})",
                wanted.map { it.toString() }.toTypedArray(),
                // The numbers marked as default come first, so the row cap never drops them.
                "${ContactsContract.CommonDataKinds.Phone.IS_SUPER_PRIMARY} DESC, ${ContactsContract.CommonDataKinds.Phone.IS_PRIMARY} DESC"
            )?.use { cursor ->
                val idIndex = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.CONTACT_ID)
                val numberIndex = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.NUMBER)
                val chatColumns = ChatNumbers.columnsOf(cursor)
                var rows = 0
                while (rows++ < CHAT_NUMBER_ROWS && cursor.moveToNext()) {
                    chatNumbers.offer(cursor, chatColumns, cursor.getLong(idIndex), cursor.getString(numberIndex).orEmpty())
                }
            }
        } catch (e: Exception) {
            android.util.Log.w("IntelligentSearch", "Contact chat numbers unreadable", e)
        }
        return chatNumbers
    }

    /**
     * Each contact's number for the chat buttons, picked from its phone rows as they are read: the number marked as
     * default first, then a mobile, then the first. Only [ContactItem.chatNumber] comes from it; which contacts are
     * found, their order and the number shown stay as the rows came.
     */
    private class ChatNumbers {
        private val best = HashMap<Long, Pair<Int, String>>()

        fun offer(cursor: android.database.Cursor, columns: IntArray, contactId: Long, number: String) {
            if (number.isBlank()) return
            fun int(i: Int) = if (columns[i] >= 0) cursor.getInt(columns[i]) else 0
            val type = int(2)
            val rank = when {
                int(0) != 0 -> 3 // IS_SUPER_PRIMARY: the default the user picked
                int(1) != 0 -> 2 // IS_PRIMARY
                type == ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE ||
                    type == ContactsContract.CommonDataKinds.Phone.TYPE_WORK_MOBILE -> 1
                else -> 0
            }
            val current = best[contactId]
            if (current == null || rank > current.first) best[contactId] = rank to number
        }

        fun bestFor(contactId: Long): String? = best[contactId]?.second

        companion object {
            val COLUMNS = arrayOf(
                ContactsContract.CommonDataKinds.Phone.IS_SUPER_PRIMARY,
                ContactsContract.CommonDataKinds.Phone.IS_PRIMARY,
                ContactsContract.CommonDataKinds.Phone.TYPE
            )

            /** Where [COLUMNS] are in [cursor] (-1 when missing). */
            fun columnsOf(cursor: android.database.Cursor): IntArray = IntArray(COLUMNS.size) { cursor.getColumnIndex(COLUMNS[it]) }
        }
    }

    /**
     * Reads default/primary email addresses by contact id. [onlyThese] asks for just [contactIds]'s addresses
     * rather than reading every address on the device.
     */
    private fun readEmails(context: Context, contactIds: List<Long> = emptyList(), onlyThese: Boolean): Map<Long, String> {
        if (onlyThese && contactIds.isEmpty()) return emptyMap()
        val emails = HashMap<Long, String>()
        val ranks = HashMap<Long, Int>()
        val wanted = if (onlyThese) contactIds.distinct() else emptyList()
        val selection = if (onlyThese) {
            "${ContactsContract.CommonDataKinds.Email.CONTACT_ID} IN (${wanted.joinToString(",") { "?" }})"
        } else null
        try {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Email.CONTENT_URI,
                arrayOf(
                    ContactsContract.CommonDataKinds.Email.CONTACT_ID,
                    ContactsContract.CommonDataKinds.Email.ADDRESS,
                    ContactsContract.Data.IS_SUPER_PRIMARY,
                    ContactsContract.Data.IS_PRIMARY
                ),
                selection,
                if (onlyThese) wanted.map { it.toString() }.toTypedArray() else null,
                // The address marked as default comes first, so it is the one kept.
                "${ContactsContract.Data.IS_SUPER_PRIMARY} DESC, ${ContactsContract.Data.IS_PRIMARY} DESC"
            )?.use { cursor ->
                val idIndex = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Email.CONTACT_ID)
                val addressIndex = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Email.ADDRESS)
                val superPrimaryIndex = cursor.getColumnIndex(ContactsContract.Data.IS_SUPER_PRIMARY)
                val primaryIndex = cursor.getColumnIndex(ContactsContract.Data.IS_PRIMARY)
                while (cursor.moveToNext()) {
                    val address = cursor.getString(addressIndex)?.trim().orEmpty()
                    if (address.isEmpty()) continue
                    val contactId = cursor.getLong(idIndex)
                    val superPrimary = if (superPrimaryIndex >= 0 && !cursor.isNull(superPrimaryIndex)) cursor.getInt(superPrimaryIndex) else 0
                    val primary = if (primaryIndex >= 0 && !cursor.isNull(primaryIndex)) cursor.getInt(primaryIndex) else 0
                    val rank = when {
                        superPrimary != 0 -> 2
                        primary != 0 -> 1
                        else -> 0
                    }
                    val existingRank = ranks[contactId]
                    if (existingRank == null || rank > existingRank) {
                        emails[contactId] = address
                        ranks[contactId] = rank
                    }
                }
            }
        } catch (e: Exception) {
            android.util.Log.w("IntelligentSearch", "Contact emails unreadable", e)
        }
        return emails
    }

    /**
     * Reads contact nicknames and organizations (company / job title) in a single Data query, preferring
     * `IS_SUPER_PRIMARY` then `IS_PRIMARY` rows when a contact has multiple entries.
     */
    private fun readContactExtras(context: Context): ContactExtras {
        val nicknames = HashMap<Long, String>()
        val nicknameRanks = HashMap<Long, Int>()
        val organizations = HashMap<Long, String>()
        val orgRanks = HashMap<Long, Int>()
        try {
            val projection = arrayOf(
                ContactsContract.Data.CONTACT_ID,
                ContactsContract.Data.MIMETYPE,
                ContactsContract.Data.DATA1,
                ContactsContract.Data.DATA4,
                ContactsContract.Data.IS_SUPER_PRIMARY,
                ContactsContract.Data.IS_PRIMARY
            )
            context.contentResolver.query(
                ContactsContract.Data.CONTENT_URI,
                projection,
                "${ContactsContract.Data.MIMETYPE} IN (?, ?)",
                arrayOf(
                    ContactsContract.CommonDataKinds.Nickname.CONTENT_ITEM_TYPE,
                    ContactsContract.CommonDataKinds.Organization.CONTENT_ITEM_TYPE
                ),
                "${ContactsContract.Data.IS_SUPER_PRIMARY} DESC, ${ContactsContract.Data.IS_PRIMARY} DESC"
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(ContactsContract.Data.CONTACT_ID)
                val mimeIdx = cursor.getColumnIndex(ContactsContract.Data.MIMETYPE)
                val data1Idx = cursor.getColumnIndex(ContactsContract.Data.DATA1)
                val data4Idx = cursor.getColumnIndex(ContactsContract.Data.DATA4)
                val superPrimaryIdx = cursor.getColumnIndex(ContactsContract.Data.IS_SUPER_PRIMARY)
                val primaryIdx = cursor.getColumnIndex(ContactsContract.Data.IS_PRIMARY)
                if (idIdx < 0 || mimeIdx < 0 || data1Idx < 0) return ContactExtras(emptyMap(), emptyMap())

                while (cursor.moveToNext()) {
                    if (cursor.isNull(idIdx) || cursor.isNull(mimeIdx)) continue
                    val contactId = cursor.getLong(idIdx)
                    val mimeType = cursor.getString(mimeIdx) ?: continue
                    val superPrimary = if (superPrimaryIdx >= 0 && !cursor.isNull(superPrimaryIdx)) cursor.getInt(superPrimaryIdx) else 0
                    val primary = if (primaryIdx >= 0 && !cursor.isNull(primaryIdx)) cursor.getInt(primaryIdx) else 0
                    val rank = when {
                        superPrimary != 0 -> 2
                        primary != 0 -> 1
                        else -> 0
                    }
                    when (mimeType) {
                        ContactsContract.CommonDataKinds.Nickname.CONTENT_ITEM_TYPE -> {
                            val nick = if (!cursor.isNull(data1Idx)) cursor.getString(data1Idx)?.trim().orEmpty() else ""
                            if (nick.isNotEmpty()) {
                                val existingRank = nicknameRanks[contactId]
                                if (existingRank == null || rank > existingRank) {
                                    nicknames[contactId] = nick
                                    nicknameRanks[contactId] = rank
                                }
                            }
                        }
                        ContactsContract.CommonDataKinds.Organization.CONTENT_ITEM_TYPE -> {
                            val company = if (!cursor.isNull(data1Idx)) cursor.getString(data1Idx)?.trim().orEmpty() else ""
                            val title = if (data4Idx >= 0 && !cursor.isNull(data4Idx)) cursor.getString(data4Idx)?.trim().orEmpty() else ""
                            val org = when {
                                company.isNotEmpty() && title.isNotEmpty() -> "$company · $title"
                                company.isNotEmpty() -> company
                                title.isNotEmpty() -> title
                                else -> ""
                            }
                            if (org.isNotEmpty()) {
                                val existingRank = orgRanks[contactId]
                                if (existingRank == null || rank > existingRank) {
                                    organizations[contactId] = org
                                    orgRanks[contactId] = rank
                                }
                            }
                        }
                    }
                }
            }
        } catch (e: Exception) {
            android.util.Log.w("IntelligentSearch", "Contact nicknames/organizations unreadable", e)
        }
        return ContactExtras(nicknames = nicknames, organizations = organizations)
    }

    /**
     * The ids of contacts starred in the Contacts app, read on their own so a provider that can't answer only loses
     * the stars, never the contacts. Empty when they can't be read.
     */
    private fun starredContactIds(context: Context): Set<Long> = try {
        context.contentResolver.query(
            ContactsContract.Contacts.CONTENT_URI,
            arrayOf(ContactsContract.Contacts._ID),
            "${ContactsContract.Contacts.STARRED} = 1",
            null,
            null
        )?.use { cursor ->
            buildSet { while (cursor.moveToNext()) add(cursor.getLong(0)) }
        }.orEmpty()
    } catch (e: Exception) {
        android.util.Log.w("IntelligentSearch", "Starred contacts unreadable", e)
        emptySet()
    }

    private fun readAllPhoneContacts(context: Context): Triple<List<RawContact>, Set<Long>, ChatNumbers> {
        val rows = ArrayList<RawContact>()
        val phoneContactIds = HashSet<Long>()
        val chatNumbers = ChatNumbers()
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
            ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
            ContactsContract.CommonDataKinds.Phone.LOOKUP_KEY,
            *ChatNumbers.COLUMNS
        )
        try {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projection,
                null,
                null,
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC, " +
                    "${ContactsContract.Data.IS_SUPER_PRIMARY} DESC, " +
                    "${ContactsContract.Data.IS_PRIMARY} DESC"
            )?.use { cursor ->
                val nameIndex = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numberIndex = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.NUMBER)
                val lookupKeyIndex = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.LOOKUP_KEY)
                val idIndex = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.CONTACT_ID)
                val chatColumns = ChatNumbers.columnsOf(cursor)

                while (cursor.moveToNext()) {
                    val name = cursor.getString(nameIndex) ?: continue
                    val number = cursor.getString(numberIndex) ?: ""
                    val lookupKey = cursor.getString(lookupKeyIndex) ?: ""
                    val id = cursor.getLong(idIndex)
                    val superPrimary = if (chatColumns[0] >= 0 && !cursor.isNull(chatColumns[0])) cursor.getInt(chatColumns[0]) else 0
                    val primary = if (chatColumns[1] >= 0 && !cursor.isNull(chatColumns[1])) cursor.getInt(chatColumns[1]) else 0
                    val primaryRank = when {
                        superPrimary != 0 -> 2
                        primary != 0 -> 1
                        else -> 0
                    }

                    val lookupUri = ContactsContract.Contacts.getLookupUri(id, lookupKey)?.toString() ?: ""
                    rows.add(RawContact(id, name, number, lookupUri, primaryRank))
                    phoneContactIds.add(id)
                    chatNumbers.offer(cursor, chatColumns, id, number)
                }
            }
        } catch (e: Exception) {
            android.util.Log.w("IntelligentSearch", "Unexpected error", e)
        }
        return Triple(rows, phoneContactIds, chatNumbers)
    }

    suspend fun getAllContacts(context: Context): List<ContactItem> = withContext(Dispatchers.IO) {
        if (context.checkSelfPermission(android.Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return@withContext emptyList()
        }

        // Execute all 5 independent ContactsContract queries concurrently and merge in a single pass.
        coroutineScope {
            val starredDeferred = async { starredContactIds(context) }
            val phoneDeferred = async { readAllPhoneContacts(context) }
            val numberlessDeferred = async {
                contactsWithoutNumbers(context, ContactsContract.Contacts.CONTENT_URI, emptySet())
            }
            val emailsDeferred = async { readEmails(context, onlyThese = false) }
            val extrasDeferred = async { readContactExtras(context) }

            val starredIds = starredDeferred.await()
            val (phoneRows, phoneContactIds, chatNumbers) = phoneDeferred.await()
            val numberlessRows = numberlessDeferred.await()
            val emails = emailsDeferred.await()
            val extras = extrasDeferred.await()

            val indexByKey = HashMap<String, Int>(phoneRows.size + numberlessRows.size)
            val primaryRankByKey = HashMap<String, Int>(phoneRows.size)
            val altNumbersByKey = HashMap<String, MutableList<String>>()
            val result = ArrayList<ContactItem>(phoneRows.size + numberlessRows.size)
            for (row in phoneRows) {
                val key = row.lookupUri.ifEmpty { "${row.name}:${row.number}" }
                val existingIdx = indexByKey[key]
                if (existingIdx == null) {
                    val email = emails[row.id].orEmpty()
                    val chat = chatNumbers.bestFor(row.id)?.takeIf { it != row.number }.orEmpty()
                    indexByKey[key] = result.size
                    primaryRankByKey[key] = row.primaryRank
                    result.add(
                        ContactItem(
                            name = row.name,
                            phoneNumber = row.number,
                            lookupUri = row.lookupUri,
                            email = email,
                            chatNumber = chat,
                            starred = row.id in starredIds,
                            nickname = extras.nicknames[row.id].orEmpty(),
                            organization = extras.organizations[row.id].orEmpty()
                        )
                    )
                } else {
                    val existing = result[existingIdx]
                    val existingRank = primaryRankByKey[key] ?: 0
                    if (row.number.isNotBlank() && row.primaryRank > existingRank) {
                        val alts = altNumbersByKey.getOrPut(key) { ArrayList(2) }
                        if (existing.phoneNumber.isNotBlank() && existing.phoneNumber != row.number && existing.phoneNumber !in alts) {
                            alts.add(existing.phoneNumber)
                        }
                        alts.remove(row.number)
                        val chat = chatNumbers.bestFor(row.id)?.takeIf { it != row.number }.orEmpty()
                        result[existingIdx] = existing.copy(phoneNumber = row.number, chatNumber = chat)
                        primaryRankByKey[key] = row.primaryRank
                    } else if (row.number.isNotBlank() && row.number != existing.phoneNumber) {
                        val alts = altNumbersByKey.getOrPut(key) { ArrayList(2) }
                        if (row.number !in alts) alts.add(row.number)
                    }
                }
            }
            for ((key, alts) in altNumbersByKey) {
                val idx = indexByKey[key] ?: continue
                if (alts.isNotEmpty()) {
                    result[idx] = result[idx].copy(alternateNumbers = alts)
                }
            }
            for (row in numberlessRows) {
                if (row.id in phoneContactIds) continue
                val email = emails[row.id]
                if (email.isNullOrBlank()) continue
                val key = row.lookupUri.ifEmpty { "${row.name}:" }
                if (key !in indexByKey) {
                    indexByKey[key] = result.size
                    result.add(
                        ContactItem(
                            name = row.name,
                            phoneNumber = "",
                            lookupUri = row.lookupUri,
                            email = email,
                            starred = row.id in starredIds,
                            nickname = extras.nicknames[row.id].orEmpty(),
                            organization = extras.organizations[row.id].orEmpty()
                        )
                    )
                }
            }
            result
        }
    }

    suspend fun getAllRecentFiles(context: Context, limit: Int = 300, includeHidden: Boolean = false): List<FileItem> = withContext(Dispatchers.IO) {
        val files = mutableListOf<FileItem>()
        try {
            val safeLimit = limit.coerceAtLeast(1)
            val projection = arrayOf(
                MediaStore.Files.FileColumns.DISPLAY_NAME,
                MediaStore.Files.FileColumns.DATA,
                MediaStore.Files.FileColumns.MIME_TYPE,
                MediaStore.Files.FileColumns._ID,
                MediaStore.Files.FileColumns.DATE_MODIFIED
            )

            val queryArgs = android.os.Bundle().apply {
                putStringArray(
                    android.content.ContentResolver.QUERY_ARG_SORT_COLUMNS,
                    arrayOf(MediaStore.Files.FileColumns.DATE_MODIFIED)
                )
                putInt(
                    android.content.ContentResolver.QUERY_ARG_SORT_DIRECTION,
                    android.content.ContentResolver.QUERY_SORT_DIRECTION_DESCENDING
                )
                putInt(
                    android.content.ContentResolver.QUERY_ARG_LIMIT,
                    if (includeHidden) safeLimit else safeLimit * 2
                )
            }

            val externalFilesUri = MediaStore.Files.getContentUri("external")
            context.contentResolver.query(
                externalFilesUri,
                projection,
                queryArgs,
                null
            )?.use { cursor ->
                val nameIndex = cursor.getColumnIndex(MediaStore.Files.FileColumns.DISPLAY_NAME)
                val dataIndex = cursor.getColumnIndex(MediaStore.Files.FileColumns.DATA)
                val mimeIndex = cursor.getColumnIndex(MediaStore.Files.FileColumns.MIME_TYPE)
                val idIndex = cursor.getColumnIndex(MediaStore.Files.FileColumns._ID)
                val modifiedIndex = cursor.getColumnIndex(MediaStore.Files.FileColumns.DATE_MODIFIED)

                while (cursor.moveToNext() && files.size < safeLimit) {
                    if (nameIndex != -1) {
                        val name = cursor.getString(nameIndex) ?: continue
                        if (!includeHidden && name.startsWith(".")) continue

                        val path = if (dataIndex != -1) cursor.getString(dataIndex) ?: "" else ""
                        val mimeType = if (mimeIndex != -1) cursor.getString(mimeIndex) ?: "*/*" else "*/*"
                        val id = if (idIndex != -1) cursor.getLong(idIndex) else 0L
                        val modifiedSec = if (modifiedIndex != -1) cursor.getLong(modifiedIndex) else 0L
                        val lastModifiedMs = if (modifiedSec > 0L) modifiedSec * 1000L else 0L
                        val uri = android.content.ContentUris.withAppendedId(externalFilesUri, id).toString()

                        files.add(FileItem(name, path, mimeType, uri, lastModifiedMs))
                    }
                }
            }
        } catch (e: Exception) {
            android.util.Log.w("IntelligentSearch", "Unexpected error", e)
        }
        files
    }

    fun getAppActions(packageName: String): List<AppAction> {
        return when (packageName) {
            "com.google.android.deskclock",
            "com.sec.android.app.clockpackage",
            "com.android.deskclock",
            "com.coloros.alarm",
            "com.oneplus.deskclock",
            "com.motorola.blur.alarmclock" -> listOf(
                AppAction("Set alarm", android.provider.AlarmClock.ACTION_SET_ALARM),
                AppAction("Start timer", android.provider.AlarmClock.ACTION_SET_TIMER)
            )
            "com.android.vending" -> listOf(
                AppAction("My apps", "com.google.android.finsky.VIEW_MY_DOWNLOADS")
            )
            "com.google.android.youtube" -> listOf(
                AppAction("Search", Intent.ACTION_SEARCH)
            )
            "com.google.android.apps.maps" -> listOf(
                AppAction("Navigate home", Intent.ACTION_VIEW, "google.navigation:q=Home")
            )
            "com.google.android.calendar",
            "com.samsung.android.calendar" -> listOf(
                AppAction("New event", Intent.ACTION_INSERT, "content://com.android.calendar/events")
            )
            "com.google.android.GoogleCamera",
            "com.android.camera",
            "com.android.camera2",
            "com.sec.android.app.camera",
            "com.oplus.camera" -> listOf(
                AppAction("Take photo", android.provider.MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA),
                AppAction("Record video", android.provider.MediaStore.INTENT_ACTION_VIDEO_CAMERA)
            )
            "com.google.android.contacts",
            "com.android.contacts",
            "com.samsung.android.app.contacts" -> listOf(
                AppAction(
                    title = "New contact",
                    action = ContactsContract.Intents.Insert.ACTION,
                    mimeType = ContactsContract.RawContacts.CONTENT_TYPE
                )
            )
            "com.google.android.gm" -> listOf(
                AppAction("Compose email", Intent.ACTION_SENDTO, "mailto:")
            )
            else -> emptyList()
        }
    }
}

