package com.pixel.intelligentsearch.core.search

import com.pixel.intelligentsearch.di.ApplicationScope
import com.pixel.intelligentsearch.di.IoDispatcher
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.get
import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.util.Log
import com.pixel.intelligentsearch.core.data.UserGrantedFiles
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Corpus Index Manager.
 * Orchestrates eager in-memory index construction and real-time delta updates for:
 * 1. Applications (with usage metadata and package add/replace/remove observers)
 * 2. Contacts (with ContactsContract ContentObserver)
 * 3. Local Files (folders and photos the user chose, plus MediaStore entries this app can see)
 *
 * Guarantees that keystroke queries execute 100% in-memory without ContentProvider Binder IPC stalls.
 */
@Singleton
class CorpusIndexManager @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val sources: com.pixel.intelligentsearch.core.data.DeviceSearchSources,
    private val searchCoordinator: dagger.Lazy<UnifiedSearchCoordinator>,
    @param:ApplicationScope private val scope: CoroutineScope,
    private val multiProfileManager: dagger.Lazy<com.pixel.intelligentsearch.core.profile.MultiProfileManager>,
    private val selectionMemory: dagger.Lazy<SelectionMemory>,
    private val fileContentIndex: dagger.Lazy<com.pixel.intelligentsearch.core.files.FileContentIndex>,
    @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher
) {
    /** Outside Hilt (tests): builds without explicit MultiProfileManager / SelectionMemory injection. */
    constructor(
        context: Context,
        sources: com.pixel.intelligentsearch.core.data.DeviceSearchSources,
        searchCoordinator: UnifiedSearchCoordinator,
        scope: CoroutineScope,
        multiProfileManager: com.pixel.intelligentsearch.core.profile.MultiProfileManager =
            com.pixel.intelligentsearch.core.profile.MultiProfileManager(context),
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    ) : this(
        context = context,
        sources = sources,
        searchCoordinator = dagger.Lazy { searchCoordinator },
        scope = scope,
        multiProfileManager = dagger.Lazy { multiProfileManager },
        selectionMemory = dagger.Lazy { SelectionMemory(context) },
        fileContentIndex = dagger.Lazy { com.pixel.intelligentsearch.core.files.FileContentIndex(context) },
        ioDispatcher = ioDispatcher
    )

    companion object {
        private const val TAG = "CorpusIndexManager"
        private const val SETTINGS_PREFS = SettingsManager.PREFS_NAME
        private const val FILES_REFRESH_INTERVAL_MS = 10 * 60 * 1000L
        private const val APP_USAGE_REFRESH_INTERVAL_MS = 5 * 60 * 1000L
        private const val APP_USAGE_SNAPSHOT_TTL_MS = 30 * 1000L
        private const val CONTACTS_REFRESH_INTERVAL_MS = 60 * 1000L
        private const val CONTACTS_OBSERVER_DEBOUNCE_MS = 5000L
        private const val CALENDAR_REFRESH_INTERVAL_MS = 5 * 60 * 1000L
        private const val CALENDAR_OBSERVER_DEBOUNCE_MS = 3000L
        private const val SHORTCUTS_REFRESH_INTERVAL_MS = 5 * 60 * 1000L
        private val CONTACTS_WATERMARK_PROJECTION = arrayOf(ContactsContract.Contacts.CONTACT_LAST_UPDATED_TIMESTAMP)
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    // Cap concurrent background indexing threads to avoid a 20+ thread DefaultDispatcher startup burst on big cores,
    // while preserving injected test dispatchers verbatim in unit tests.
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val indexDispatcher: CoroutineDispatcher =
        if (ioDispatcher === Dispatchers.IO) Dispatchers.IO.limitedParallelism(3) else ioDispatcher

    private val _isAppsReady = MutableStateFlow(false)
    val isAppsReady: StateFlow<Boolean> = _isAppsReady.asStateFlow()

    private val _isContactsReady = MutableStateFlow(false)
    val isContactsReady: StateFlow<Boolean> = _isContactsReady.asStateFlow()

    private val _isFilesReady = MutableStateFlow(false)
    val isFilesReady: StateFlow<Boolean> = _isFilesReady.asStateFlow()

    private val _isIndexReady = MutableStateFlow(false)
    val isIndexReady: StateFlow<Boolean> = _isIndexReady.asStateFlow()
    private val isInitialized = java.util.concurrent.atomic.AtomicBoolean(false)

    // Observer registration runs on the IO scope and is serialized on observerLock, so passes that overlap
    // never register an observer twice. The debounce jobs are touched from the main-thread observer
    // callbacks and therefore stay volatile.
    private val observerLock = Any()
    private var contactsObserver: ContentObserver? = null
    private var calendarObserver: ContentObserver? = null
    private var packageChangesJob: Job? = null
    private var profileChangesJob: Job? = null
    private var shortcutChangesJob: Job? = null
    /** Set by LauncherApps.Callback.onShortcutsChanged so shortcuts refresh lazily on next search open instead of waking in background. */
    @Volatile
    private var shortcutsDirty: Boolean = false
    /** Coalesces a burst of package events (an update fires several) into one re-scan. */
    @Volatile
    private var pendingAppReindex: kotlinx.coroutines.Job? = null
    /**
     * Events since the last full app scan finished that need every app read again (many apps arriving or leaving at
     * once). Counted rather than flagged, so one arriving while a scan runs, or a scan cancelled by a newer event, still
     * gets its own.
     */
    private val fullAppScansWanted = java.util.concurrent.atomic.AtomicInteger(0)
    /** The app list last indexed: a re-read that changed nothing (an event for a package with no launcher icon) is skipped. */
    @Volatile
    private var indexedApps: List<com.pixel.intelligentsearch.core.data.AppItem>? = null
    @Volatile
    private var lastFilesFingerprint: Long? = null
    @Volatile
    private var lastFilesCount: Int = -1
    @Volatile
    private var lastContactsWatermark: Pair<Int, Long>? = null
    @Volatile
    private var contactsDebounceJob: Job? = null
    @Volatile
    private var calendarDebounceJob: Job? = null
    private val appsMutex = Mutex()
    private val contactsMutex = Mutex()
    private val filesMutex = Mutex()
    private val appUsageMutex = Mutex()
    private val calendarMutex = Mutex()
    private val shortcutsMutex = Mutex()

    @Volatile
    private var cachedCalendarEvents: List<com.pixel.intelligentsearch.core.data.CalendarEvent> = emptyList()
    @Volatile
    private var lastCalendarIndexAtMs = 0L
    private val _calendarRevision = MutableStateFlow(0L)
    /** Monotonic revision incremented whenever [calendarEventsSnapshot] changes. */
    val calendarRevision: StateFlow<Long> = _calendarRevision.asStateFlow()

    @Volatile
    private var cachedAppShortcuts: List<com.pixel.intelligentsearch.core.data.AppShortcutItem> = emptyList()
    @Volatile
    private var cachedShortcutsByPackage: Map<String, List<com.pixel.intelligentsearch.core.data.AppShortcutItem>> = emptyMap()
    @Volatile
    private var lastShortcutsIndexAtMs = 0L
    @Volatile
    private var lastShortcutHostState: Boolean? = null
    private val _shortcutsRevision = MutableStateFlow(0L)
    /** Monotonic revision incremented whenever [appShortcutsSnapshot] changes. */
    val shortcutsRevision: StateFlow<Long> = _shortcutsRevision.asStateFlow()

    @Volatile
    private var cachedContacts: List<com.pixel.intelligentsearch.core.data.ContactItem> = emptyList()
    @Volatile
    private var cachedFiles: List<com.pixel.intelligentsearch.core.data.FileItem> = emptyList()
    @Volatile
    private var cachedFileUris: Set<String> = emptySet()
    /** Each chosen folder's files from the last pass that read it, kept for a folder its provider can't list for now. */
    private var cachedFilesByTreeUri: Map<String, List<com.pixel.intelligentsearch.core.data.FileItem>> = emptyMap()
    /** The chosen photos from the last pass that could look them up. */
    private var cachedPickedFiles: List<com.pixel.intelligentsearch.core.data.FileItem> = emptyList()
    @Volatile
    private var contentIndexJob: Job? = null
    private val _fileIndexCapReached = MutableStateFlow(false)
    /** Whether the last file pass found more files than are kept, or a chosen folder too big to look through whole. */
    val fileIndexCapReached: StateFlow<Boolean> = _fileIndexCapReached.asStateFlow()
    private val _appsRevision = MutableStateFlow(0L)
    /** Monotonic revision incremented whenever indexed apps change (e.g. Private Space unlock or package change). */
    val appsRevision: StateFlow<Long> = _appsRevision.asStateFlow()

    private val _contactsRevision = MutableStateFlow(0L)
    /** Monotonic revision incremented whenever [contactsSnapshot] changes. */
    val contactsRevision: StateFlow<Long> = _contactsRevision.asStateFlow()
    private val _filesRevision = MutableStateFlow(0L)
    /** Monotonic revision incremented whenever [filesSnapshot] changes. */
    val filesRevision: StateFlow<Long> = _filesRevision.asStateFlow()
    private val _fileContentRevision = MutableStateFlow(0L)
    /** Monotonic revision incremented when async FTS5 file content indexing finishes a new batch. */
    val fileContentRevision: StateFlow<Long> = _fileContentRevision.asStateFlow()

    /** Lock-free read of indexed contacts for Person Hub resolution. */
    val contactsSnapshot: List<com.pixel.intelligentsearch.core.data.ContactItem>
        get() = cachedContacts

    /** Lock-free read of indexed files for Person Hub resolution. */
    val filesSnapshot: List<com.pixel.intelligentsearch.core.data.FileItem>
        get() = cachedFiles

    /** Lock-free read of active granted/visible file URIs used to gate FTS5 content search hits. */
    val fileUrisSnapshot: Set<String>
        get() = cachedFileUris

    /** Lock-free read of indexed calendar events for sub-millisecond in-overlay search. */
    val calendarEventsSnapshot: List<com.pixel.intelligentsearch.core.data.CalendarEvent>
        get() = cachedCalendarEvents

    /** Lock-free read of indexed app shortcuts for sub-millisecond in-overlay search. */
    val appShortcutsSnapshot: List<com.pixel.intelligentsearch.core.data.AppShortcutItem>
        get() = cachedAppShortcuts

    /** Returns indexed shortcuts for personal-profile [packageName] (used by Best Match cards). */
    fun shortcutsForPackage(packageName: String): List<com.pixel.intelligentsearch.core.data.AppShortcutItem> =
        cachedShortcutsByPackage[packageName].orEmpty()

    // Folder and photo-picker choices live in settings prefs; any change there rebuilds the file index.
    // SharedPreferences keeps listeners weakly, so the listener must stay referenced from this field.
    private var filesPrefListener: android.content.SharedPreferences.OnSharedPreferenceChangeListener? = null
    @Volatile
    private var filesDebounceJob: Job? = null
    @Volatile
    private var lastFilesIndexAtMs = 0L
    @Volatile
    private var lastContactsIndexAtMs = 0L
    @Volatile
    private var lastAppUsageAtMs = Long.MIN_VALUE
    @Volatile
    private var cachedAppUsage: Map<String, com.pixel.intelligentsearch.core.data.SystemDataProvider.AppUsage>? = null
    @Volatile
    private var cachedAppUsageAtMs = Long.MIN_VALUE

    /**
     * Bootstraps eager background indexing of all corpuses.
     */
    fun initialize() {
        if (isInitialized.getAndSet(true)) {
            return
        }
        scope.launch(indexDispatcher) {
            try {
                val startMs = System.currentTimeMillis()
                // Register live system listeners before the first scan so package changes arriving mid-scan are never missed.
                registerObservers()

                // Index typing-critical fast corpuses (calculator memory, selection memory, installed apps) first on a
                // bounded dispatcher so big cores stay free for Frame 0/1 UI, then hydrate secondary corpuses cleanly.
                coroutineScope {
                    val calcDeferred = async { searchCoordinator.get().calculatorMemory.preload() }
                    val selectionDeferred = async { selectionMemory.get().preload() }
                    val appsDeferred = async {
                        try {
                            reindexAppsInternal()
                        } finally {
                            if (isActive) _isAppsReady.value = true
                        }
                    }
                    awaitAll(calcDeferred, selectionDeferred, appsDeferred)
                }

                coroutineScope {
                    val usageDeferred = async { refreshAppUsageIfStale() }
                    val contactsDeferred = async {
                        try {
                            reindexContactsInternal(skipIfWatermarkUnchanged = true)
                        } finally {
                            if (isActive) _isContactsReady.value = true
                        }
                    }
                    val filesDeferred = async {
                        try {
                            reindexFilesInternal(onlyIfOlderThanMs = FILES_REFRESH_INTERVAL_MS)
                        } finally {
                            if (isActive) _isFilesReady.value = true
                        }
                    }
                    val calendarDeferred = async { reindexCalendarInternal(onlyIfOlderThanMs = CALENDAR_REFRESH_INTERVAL_MS) }
                    awaitAll(usageDeferred, contactsDeferred, filesDeferred, calendarDeferred)
                }

                _isIndexReady.value = true
                val totalMs = System.currentTimeMillis() - startMs
                Log.d(TAG, "Corpus indexing completed in ${totalMs}ms")
            } catch (e: CancellationException) {
                // Cancelled with its scope: allow a later initialize() to start over.
                isInitialized.set(false)
                throw e
            } catch (e: Exception) {
                isInitialized.set(false)
                Log.e(TAG, "Error during corpus indexing initialization", e)
            }
        }
    }

    /** Many apps arrived or left at once (a profile turned on or off, an SD card): every app is read again. */
    private fun allAppsChanged() {
        fullAppScansWanted.incrementAndGet()
        scheduleAppReindex()
    }

    private fun scheduleAppReindex() {
        pendingAppReindex?.cancel()
        pendingAppReindex = scope.launch(ioDispatcher) {
            kotlinx.coroutines.delay(300)
            val full = fullAppScansWanted.get()
            reindexAppsInternal(forceRefresh = full > 0)
            if (full > 0) fullAppScansWanted.addAndGet(-full)
        }
    }

    fun reindexApps() {
        scope.launch(ioDispatcher) {
            reindexAppsInternal(forceRefresh = true)
        }
    }

    /**
     * Ensures the search index stays in sync when another reader (such as [SearchViewModel.loadInitialData])
     * observed a newer cached app list than [indexedApps]. O(1) no-op when already current.
     */
    fun syncAppsIfChanged(currentApps: List<com.pixel.intelligentsearch.core.data.AppItem>) {
        if (currentApps.isEmpty() || currentApps === indexedApps) return
        scope.launch(ioDispatcher) {
            reindexAppsInternal(forceRefresh = false)
        }
    }

    fun reindexContacts() {
        scope.launch(ioDispatcher) {
            reindexContactsInternal()
        }
    }

    /**
     * Re-reads contacts only if the last full read is older than [CONTACTS_REFRESH_INTERVAL_MS] and the
     * ContactsContract watermark (row count + latest update timestamp) actually changed. The ContentObserver
     * already picks up edits, so overlay opens avoid redundant full reloads when nothing changed.
     */
    fun reindexContactsIfStale() {
        scope.launch(ioDispatcher) {
            reindexContactsInternal(
                onlyIfOlderThanMs = CONTACTS_REFRESH_INTERVAL_MS,
                skipIfWatermarkUnchanged = true
            )
        }
    }

    /**
     * Picks up files added to the user's chosen folders since the last pass. Folder providers send no
     * reliable change notifications, so the search overlay calls this each time it opens.
     */
    fun reindexFilesIfStale() {
        scope.launch(ioDispatcher) {
            reindexFilesInternal(onlyIfOlderThanMs = FILES_REFRESH_INTERVAL_MS)
        }
    }

    /** Snapshot of current in-memory corpus counts for Developer Settings inspection and diagnostics reports. */
    data class IndexCounts(
        val apps: Int,
        val contacts: Int,
        val files: Int,
        val shortcuts: Int,
        val calendarEvents: Int
    )

    fun diagnosticsCounts(): IndexCounts = IndexCounts(
        apps = indexedApps?.size ?: 0,
        contacts = cachedContacts.size,
        files = cachedFiles.size,
        shortcuts = cachedAppShortcuts.size,
        calendarEvents = cachedCalendarEvents.size
    )

    /** Forces a full refresh of all in-memory search corpora (Apps, Contacts, Files, Calendar, Shortcuts). */
    suspend fun forceReindexAll() = withContext(ioDispatcher) {
        coroutineScope {
            val jobs = listOf(
                async { reindexAppsInternal(forceRefresh = true) },
                async { reindexContactsInternal(onlyIfOlderThanMs = null, skipIfWatermarkUnchanged = false) },
                async { reindexFilesInternal(onlyIfOlderThanMs = null, bypassDirectoryCache = true) },
                async { reindexCalendarInternal(onlyIfOlderThanMs = null) },
                async { reindexShortcutsInternal(onlyIfOlderThanMs = null) }
            )
            jobs.awaitAll()
        }
    }

    /** Forces a fresh file scan immediately (used by explicit pull-to-refresh on Discover Saved Searches). */
    fun forceReindexFiles() {
        scope.launch(ioDispatcher) {
            // Asked for by the user: every folder is listed afresh rather than from the directory cache.
            reindexFilesInternal(onlyIfOlderThanMs = null, bypassDirectoryCache = true)
        }
    }

    /** Refreshes searchable calendar events when stale (or clears immediately if READ_CALENDAR was revoked). */
    fun reindexCalendarIfStale() {
        scope.launch(ioDispatcher) {
            reindexCalendarInternal(onlyIfOlderThanMs = CALENDAR_REFRESH_INTERVAL_MS)
        }
    }

    /** Refreshes searchable app shortcuts when stale or when Android shortcut-host access changed, and immediately purges OS App-Locked apps. */
    fun reindexShortcutsIfStale() {
        scope.launch(ioDispatcher) {
            purgeAppLockedShortcutsInternal()
            reindexShortcutsInternal(onlyIfOlderThanMs = SHORTCUTS_REFRESH_INTERVAL_MS)
        }
    }

    /** Fast per-resume purge of dynamic shortcuts belonging to packages whose OS App-Lock was enabled since the last scan. */
    private suspend fun purgeAppLockedShortcutsInternal() {
        val current = cachedAppShortcuts
        if (current.isEmpty()) return
        val distinctPkgs = HashSet<String>(current.size)
        for (item in current) distinctPkgs.add(item.packageName)
        val lockedPkgs = HashSet<String>()
        for (pkg in distinctPkgs) {
            if (com.pixel.intelligentsearch.core.glance.NotificationExtractor.isAppLocked(context, pkg)) {
                lockedPkgs.add(pkg)
            }
        }
        if (lockedPkgs.isEmpty()) return
        shortcutsMutex.withLock {
            val latest = cachedAppShortcuts
            val filtered = latest.filterNot { it.packageName in lockedPkgs }
            if (filtered.size != latest.size) {
                cachedAppShortcuts = filtered
                cachedShortcutsByPackage = cachedShortcutsByPackage.filterKeys { it !in lockedPkgs }
                _shortcutsRevision.update { it + 1 }
            }
        }
    }

    /**
     * Returns a recent [sources.appUsage] snapshot shared across ranking and quick-app recents,
     * reusing the cached snapshot when younger than [maxAgeMs] and coalescing concurrent reads.
     */
    suspend fun getAppUsageSnapshot(
        maxAgeMs: Long = APP_USAGE_SNAPSHOT_TTL_MS
    ): Map<String, com.pixel.intelligentsearch.core.data.SystemDataProvider.AppUsage> {
        val now = android.os.SystemClock.elapsedRealtime()
        val current = cachedAppUsage
        if (current != null && cachedAppUsageAtMs != Long.MIN_VALUE && now - cachedAppUsageAtMs < maxAgeMs) {
            return current
        }
        return appUsageMutex.withLock {
            val recheckNow = android.os.SystemClock.elapsedRealtime()
            val recheck = cachedAppUsage
            if (recheck != null && cachedAppUsageAtMs != Long.MIN_VALUE && recheckNow - cachedAppUsageAtMs < maxAgeMs) {
                return@withLock recheck
            }
            val usage = sources.appUsage()
            val stampedAt = android.os.SystemClock.elapsedRealtime()
            cachedAppUsage = usage
            cachedAppUsageAtMs = stampedAt
            lastAppUsageAtMs = stampedAt
            searchCoordinator.get().updateAppUsage(usage)
            usage
        }
    }

    /** Re-reads app usage for ranking at most every [APP_USAGE_REFRESH_INTERVAL_MS]; one cheap system call. */
    fun refreshAppUsageIfStale() {
        val now = android.os.SystemClock.elapsedRealtime()
        if (lastAppUsageAtMs != Long.MIN_VALUE && now - lastAppUsageAtMs < APP_USAGE_REFRESH_INTERVAL_MS) return
        scope.launch(ioDispatcher) {
            getAppUsageSnapshot(maxAgeMs = APP_USAGE_REFRESH_INTERVAL_MS)
        }
    }

    private suspend fun reindexAppsInternal(forceRefresh: Boolean = false) {
        var updatedAppsForShortcuts: List<com.pixel.intelligentsearch.core.data.AppItem>? = null
        appsMutex.withLock {
            try {
                if (forceRefresh) {
                    sources.invalidateAppsCache()
                }
                val apps = sources.allApps(forceRefresh = forceRefresh)
                if (forceRefresh || apps !== indexedApps) {
                    searchCoordinator.get().bulkIndexApps(apps)
                    indexedApps = apps
                    _appsRevision.value++
                    updatedAppsForShortcuts = apps
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed indexing apps", e)
            }
        }
        // Scan shortcuts asynchronously AFTER releasing appsMutex so cold-start _isAppsReady flips immediately.
        updatedAppsForShortcuts?.let { apps ->
            scope.launch(ioDispatcher) {
                reindexShortcutsInternal(appsOverride = apps, onlyIfOlderThanMs = null)
            }
        }
    }

    private suspend fun reindexContactsInternal(
        onlyIfOlderThanMs: Long? = null,
        skipIfWatermarkUnchanged: Boolean = false
    ) {
        contactsMutex.withLock {
            // 0 means never read; the uptime clock is itself small just after boot, so it must not count as recent.
            if (onlyIfOlderThanMs != null && lastContactsIndexAtMs != 0L &&
                android.os.SystemClock.elapsedRealtime() - lastContactsIndexAtMs < onlyIfOlderThanMs
            ) return
            try {
                // With contact search off nothing is indexed, so no surface (global search included) can show them.
                val contactsOn = context.getSharedPreferences(SETTINGS_PREFS, Context.MODE_PRIVATE)[SettingsManager.SEARCH_CONTACTS]
                val hasPermission = context.checkSelfPermission(android.Manifest.permission.READ_CONTACTS) ==
                    android.content.pm.PackageManager.PERMISSION_GRANTED
                val watermarkBefore = if (contactsOn && hasPermission) queryContactsWatermark() else null
                if (contactsOn && hasPermission && skipIfWatermarkUnchanged &&
                    watermarkBefore != null && watermarkBefore == lastContactsWatermark
                ) {
                    lastContactsIndexAtMs = android.os.SystemClock.elapsedRealtime()
                    return
                }
                val contacts = if (contactsOn) sources.allContacts() else emptyList()
                // Atomic swap: searches never observe an empty or partially rebuilt contact index.
                cachedContacts = contacts
                searchCoordinator.get().replaceContacts(contacts)
                _contactsRevision.update { it + 1 }
                // When Contacts search is turned off, clear the freshness timestamp so re-enabling within 60s
                // reindexes immediately. Otherwise store the pre-read watermark so any edit racing with allContacts()
                // still triggers the next observer refresh.
                if (!contactsOn) {
                    lastContactsIndexAtMs = 0L
                    lastContactsWatermark = null
                } else if (hasPermission) {
                    lastContactsIndexAtMs = android.os.SystemClock.elapsedRealtime()
                    lastContactsWatermark = watermarkBefore
                    com.pixel.intelligentsearch.core.glance.Birthdays.onContactsChanged()
                    watchContacts()
                }
                Log.d(TAG, "Indexed ${contacts.size} contacts into memory")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed indexing contacts: ${e.javaClass.simpleName}") // messages can name contacts
            }
        }
    }

    /** Cheap contact-provider watermark (row count + latest update timestamp) to skip no-op observer sync storms. */
    private fun queryContactsWatermark(): Pair<Int, Long>? = try {
        var count = 0
        var maxUpdated = 0L
        var hasTimestampColumn = false
        context.contentResolver.query(
            ContactsContract.Contacts.CONTENT_URI,
            CONTACTS_WATERMARK_PROJECTION,
            null,
            null,
            null
        )?.use { cursor ->
            count = cursor.count
            val tsIdx = cursor.getColumnIndex(ContactsContract.Contacts.CONTACT_LAST_UPDATED_TIMESTAMP)
            if (tsIdx >= 0) {
                hasTimestampColumn = true
                while (cursor.moveToNext()) {
                    if (!cursor.isNull(tsIdx)) {
                        val ts = cursor.getLong(tsIdx)
                        if (ts > maxUpdated) maxUpdated = ts
                    }
                }
            }
        }
        if (!hasTimestampColumn || count == 0 || maxUpdated <= 0L) null else count to maxUpdated
    } catch (_: Exception) {
        null
    }

    private fun computeFilesFingerprint(files: List<com.pixel.intelligentsearch.core.data.FileItem>): Long {
        var hash = 1469598103934665603L
        for (file in files) {
            hash = (hash xor file.uri.hashCode().toLong()) * 1099511628211L
            hash = (hash xor file.lastModifiedMs) * 1099511628211L
            hash = (hash xor file.name.hashCode().toLong()) * 1099511628211L
            hash = (hash xor file.path.hashCode().toLong()) * 1099511628211L
        }
        return hash
    }

    private suspend fun reindexFilesInternal(onlyIfOlderThanMs: Long? = null, bypassDirectoryCache: Boolean = false) {
        filesMutex.withLock {
            // 0 means never indexed; the uptime clock is itself small just after boot, so it must not count as recent.
            if (onlyIfOlderThanMs != null && lastFilesIndexAtMs != 0L &&
                android.os.SystemClock.elapsedRealtime() - lastFilesIndexAtMs < onlyIfOlderThanMs
            ) return
            try {
                val prefs = context.getSharedPreferences(SETTINGS_PREFS, Context.MODE_PRIVATE)
                if (!UserGrantedFiles.isFileSearchEnabled(prefs)) {
                    // Files search is off: drop the index + FTS5 content cache and cancel idle indexing.
                    contentIndexJob?.cancel()
                    contentIndexJob = null
                    cancelFileJobs()
                    fileContentIndex.get().clearAll()
                    cachedFilesByTreeUri = emptyMap()
                    cachedPickedFiles = emptyList()
                    _fileIndexCapReached.value = false
                    if (lastFilesCount != 0) {
                        cachedFiles = emptyList()
                        cachedFileUris = emptySet()
                        searchCoordinator.get().replaceFiles(emptyList())
                        _filesRevision.update { it + 1 }
                        lastFilesCount = 0
                        lastFilesFingerprint = 0L
                    }
                } else {
                    // Without broad storage permissions (see UserGrantedFiles) MediaStore only returns
                    // this app's own files; the user's chosen folders and photos are the main source.
                    val includeHidden = UserGrantedFiles.includeHiddenFiles(prefs)
                    val (load, ownMedia) = coroutineScope {
                        val grantedDeferred = async { UserGrantedFiles.loadAllDetailed(context, prefs, bypassDirectoryCache) }
                        val ownMediaDeferred = async {
                            sources.recentFiles(limit = 300, includeHidden = includeHidden)
                                .filter(UserGrantedFiles::keepsOwnMedia)
                        }
                        grantedDeferred.await() to ownMediaDeferred.await()
                    }
                    val granted = keepUnreadFiles(load)
                    val files = if (load.grantsUnavailable) {
                        // Android's grant list couldn't be read: nothing found missing this time is taken as gone.
                        (granted + ownMedia + cachedFiles).distinctBy { it.uri }
                    } else {
                        (granted + ownMedia).distinctBy { it.uri }
                    }
                    _fileIndexCapReached.value = load.hitCap
                    val fp = computeFilesFingerprint(files)
                    val changed = files.size != lastFilesCount || fp != lastFilesFingerprint
                    if (changed) {
                        cachedFiles = files
                        cachedFileUris = files.mapTo(HashSet(files.size * 2)) { it.uri }
                        searchCoordinator.get().replaceFiles(files)
                        _filesRevision.update { it + 1 }
                        lastFilesCount = files.size
                        lastFilesFingerprint = fp
                    }
                    val protectAll = load.grantsUnavailable || load.pickedMediaFailed
                    // Run a short off-Main incremental FTS5 pass on newest documents and keep the idle job scheduled.
                    if (files.isNotEmpty()) {
                        com.pixel.intelligentsearch.core.files.FileContentIndex.schedulePeriodicIndex(context)
                        val contentIndex = fileContentIndex.get()
                        // Also when nothing changed, while documents still wait: each overlay open works off some of them.
                        val shouldRunForeground = changed ||
                            (contentIndexJob?.isActive != true && contentIndex.hasPendingDocuments(files))
                        if (shouldRunForeground) {
                            contentIndexJob?.cancel()
                            contentIndexJob = scope.launch(ioDispatcher) {
                                val updated = runCatching {
                                    contentIndex.indexFilesIncremental(
                                        files = files,
                                        maxFilesToExtract = 25,
                                        timeBudgetMs = 2_500L,
                                        protectedTreeUris = load.failedTreeUris,
                                        protectAllExisting = protectAll
                                    )
                                }.getOrDefault(0)
                                if (updated > 0) {
                                    _fileContentRevision.update { it + 1 }
                                }
                                scheduleContentCatchUp(files)
                            }
                        } else if (contentIndexJob?.isActive != true) {
                            scheduleContentCatchUp(files)
                        }
                    } else if (!load.grantsUnavailable && load.failedTreeUris.isEmpty() && !load.pickedMediaFailed) {
                        contentIndexJob?.cancel()
                        contentIndexJob = null
                        cancelFileJobs()
                        fileContentIndex.get().clearAll()
                    }
                    Log.d(TAG, "Indexed ${files.size} files (${granted.size} from chosen folders and photos)")
                }
                lastFilesIndexAtMs = android.os.SystemClock.elapsedRealtime()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed indexing files: ${e.javaClass.simpleName}") // messages can name files
            }
        }
    }

    /**
     * The chosen folders' and photos' files from [load], with the earlier files of any folder that couldn't be read
     * this time, and the earlier photos when they couldn't be looked up, so a provider outage never drops them from
     * name search. Remembers what was read for the next pass. Call holding [filesMutex].
     */
    private fun keepUnreadFiles(load: UserGrantedFiles.FolderLoadResult): List<com.pixel.intelligentsearch.core.data.FileItem> {
        if (load.grantsUnavailable) return load.files // caches kept as they are; the caller adds the earlier files
        val treeUris = HashSet<String>()
        for (files in load.filesByTreeUri.values) for (file in files) treeUris.add(file.uri)
        val picked = load.files.filter { it.uri !in treeUris }
        val byTree = HashMap<String, List<com.pixel.intelligentsearch.core.data.FileItem>>(load.filesByTreeUri.size * 2)
        val kept = ArrayList<com.pixel.intelligentsearch.core.data.FileItem>(load.files.size)
        val keptPicked = if (load.pickedMediaFailed) (picked + cachedPickedFiles).distinctBy { it.uri } else picked
        kept.addAll(keptPicked)
        for ((tree, files) in load.filesByTreeUri) {
            val merged = if (tree in load.failedTreeUris) {
                (files + cachedFilesByTreeUri[tree].orEmpty()).distinctBy { it.uri }
            } else {
                files
            }
            byTree[tree] = merged
            kept.addAll(merged)
        }
        cachedFilesByTreeUri = byTree
        cachedPickedFiles = keptPicked
        return kept.distinctBy { it.uri }
    }

    /** Backlog passes for what the foreground pass left: documents now, images while charging. */
    private suspend fun scheduleContentCatchUp(files: List<com.pixel.intelligentsearch.core.data.FileItem>) {
        try {
            fileContentIndex.get().scheduleCatchUpIfPending(context, files)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Content catch-up not scheduled: ${e.javaClass.simpleName}")
        }
    }

    private fun cancelFileJobs() {
        com.pixel.intelligentsearch.AppJob.FILE_CONTENT_INDEX.cancel(context)
        com.pixel.intelligentsearch.AppJob.FILE_CONTENT_CATCH_UP.cancel(context)
        com.pixel.intelligentsearch.AppJob.FILE_OCR_CATCH_UP.cancel(context)
    }

    /**
     * Android refuses a Contacts observer without READ_CONTACTS, so it is registered from the first read made with
     * the permission: on start when it is already held, or on the re-read that follows the user granting it.
     */
    private fun watchContacts(): Unit = synchronized(observerLock) {
        if (contactsObserver != null) return
        val observer = object : ContentObserver(mainHandler) {
            override fun onChange(selfChange: Boolean, uri: Uri?) {
                super.onChange(selfChange, uri)
                com.pixel.intelligentsearch.core.glance.Birthdays.onContactsChanged()
                contactsDebounceJob?.cancel()
                contactsDebounceJob = scope.launch(ioDispatcher) {
                    delay(CONTACTS_OBSERVER_DEBOUNCE_MS)
                    reindexContactsInternal(skipIfWatermarkUnchanged = true)
                }
            }
        }
        try {
            context.contentResolver.registerContentObserver(ContactsContract.Contacts.CONTENT_URI, true, observer)
            contactsObserver = observer
        } catch (e: Exception) {
            Log.w(TAG, "Could not register Contacts ContentObserver", e)
        }
    }

    private suspend fun reindexCalendarInternal(onlyIfOlderThanMs: Long? = null) {
        calendarMutex.withLock {
            val hasPermission = context.checkSelfPermission(android.Manifest.permission.READ_CALENDAR) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
            if (!hasPermission) {
                val hadEvents = cachedCalendarEvents.isNotEmpty()
                cachedCalendarEvents = emptyList()
                lastCalendarIndexAtMs = 0L
                if (hadEvents) _calendarRevision.update { it + 1 }
                return
            }
            if (onlyIfOlderThanMs != null && lastCalendarIndexAtMs != 0L &&
                android.os.SystemClock.elapsedRealtime() - lastCalendarIndexAtMs < onlyIfOlderThanMs
            ) return
            try {
                val nextEvents = sources.calendarEvents()
                val changed = nextEvents != cachedCalendarEvents
                cachedCalendarEvents = nextEvents
                lastCalendarIndexAtMs = android.os.SystemClock.elapsedRealtime()
                if (changed) _calendarRevision.update { it + 1 }
                watchCalendar()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Failed indexing calendar events: ${e.javaClass.simpleName}")
            }
        }
    }

    private suspend fun reindexShortcutsInternal(
        appsOverride: List<com.pixel.intelligentsearch.core.data.AppItem>? = null,
        onlyIfOlderThanMs: Long? = null
    ) {
        shortcutsMutex.withLock {
            val hostNow = com.pixel.intelligentsearch.core.data.AppShortcutProvider.hasShortcutHostAccess(context)
            val hostChanged = lastShortcutHostState != null && lastShortcutHostState != hostNow
            val wasDirty = shortcutsDirty
            if (!wasDirty && !hostChanged && onlyIfOlderThanMs != null && lastShortcutsIndexAtMs != 0L &&
                android.os.SystemClock.elapsedRealtime() - lastShortcutsIndexAtMs < onlyIfOlderThanMs
            ) return
            shortcutsDirty = false
            try {
                val prefs = context.getSharedPreferences(SETTINGS_PREFS, Context.MODE_PRIVATE)
                val searchAppsOn = prefs[SettingsManager.SEARCH_APPS]
                val hiddenApps = prefs[SettingsManager.HIDDEN_APPS]
                if (!searchAppsOn) {
                    val hadShortcuts = cachedAppShortcuts.isNotEmpty()
                    cachedAppShortcuts = emptyList()
                    cachedShortcutsByPackage = emptyMap()
                    lastShortcutsIndexAtMs = 0L
                    lastShortcutHostState = hostNow
                    if (hadShortcuts) _shortcutsRevision.update { it + 1 }
                    return
                }
                val apps = appsOverride ?: indexedApps ?: sources.allApps(forceRefresh = false)
                val shortcuts = sources.appShortcuts(apps, hiddenApps)
                val byPkg = LinkedHashMap<String, MutableList<com.pixel.intelligentsearch.core.data.AppShortcutItem>>()
                for (item in shortcuts) {
                    if (item.profileType == com.pixel.intelligentsearch.core.data.ProfileType.PERSONAL) {
                        byPkg.getOrPut(item.packageName) { ArrayList(4) }.add(item)
                    }
                }
                val changed = shortcuts != cachedAppShortcuts
                cachedAppShortcuts = shortcuts
                cachedShortcutsByPackage = byPkg
                lastShortcutsIndexAtMs = android.os.SystemClock.elapsedRealtime()
                lastShortcutHostState = hostNow
                if (changed) _shortcutsRevision.update { it + 1 }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Failed indexing app shortcuts: ${e.javaClass.simpleName}")
            }
        }
    }

    private fun watchCalendar(): Unit = synchronized(observerLock) {
        if (calendarObserver != null) return
        val observer = object : ContentObserver(mainHandler) {
            override fun onChange(selfChange: Boolean, uri: Uri?) {
                super.onChange(selfChange, uri)
                calendarDebounceJob?.cancel()
                calendarDebounceJob = scope.launch(ioDispatcher) {
                    delay(CALENDAR_OBSERVER_DEBOUNCE_MS)
                    reindexCalendarInternal()
                }
            }
        }
        try {
            context.contentResolver.registerContentObserver(android.provider.CalendarContract.Events.CONTENT_URI, true, observer)
            calendarObserver = observer
        } catch (e: Exception) {
            Log.w(TAG, "Could not register Calendar ContentObserver", e)
        }
    }

    private fun registerObservers() = synchronized(observerLock) {
        // Rebuild the file index when the user adds or removes folders, picks photos, or toggles Files search.
        try {
            if (filesPrefListener == null) {
                val prefs = context.getSharedPreferences(SETTINGS_PREFS, Context.MODE_PRIVATE)
                val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                    if (key in UserGrantedFiles.INDEX_KEYS) {
                        filesDebounceJob?.cancel()
                        filesDebounceJob = scope.launch(ioDispatcher) {
                            delay(500L)
                            reindexFilesInternal()
                        }
                    } else if (key == SettingsManager.SEARCH_CONTACTS.name) {
                        reindexContacts()
                    } else if (key == SettingsManager.HIDDEN_APPS.name || key == SettingsManager.SEARCH_APPS.name) {
                        scope.launch(ioDispatcher) {
                            shortcutsMutex.withLock {
                                val hidden = prefs[SettingsManager.HIDDEN_APPS]
                                if (hidden.isNotEmpty()) {
                                    val filtered = cachedAppShortcuts.filterNot { it.packageName in hidden }
                                    if (filtered.size != cachedAppShortcuts.size) {
                                        cachedAppShortcuts = filtered
                                        cachedShortcutsByPackage = cachedShortcutsByPackage.filterKeys { it !in hidden }
                                        _shortcutsRevision.update { it + 1 }
                                    }
                                }
                            }
                            reindexShortcutsInternal()
                        }
                    }
                }
                prefs.registerOnSharedPreferenceChangeListener(listener)
                filesPrefListener = listener
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not watch file search settings", e)
        }

        // Reuse MultiProfileManager's single LauncherApps.Callback and profile availability receiver
        // instead of registering duplicate system callbacks.
        try {
            val profiles = multiProfileManager.get()
            if (packageChangesJob == null) {
                var seenFullVersion = profiles.fullRescanVersion.get()
                packageChangesJob = scope.launch(ioDispatcher, start = CoroutineStart.UNDISPATCHED) {
                    profiles.packageChanges.collect {
                        val currentFull = profiles.fullRescanVersion.get()
                        if (currentFull != seenFullVersion) {
                            seenFullVersion = currentFull
                            allAppsChanged()
                        } else {
                            scheduleAppReindex()
                        }
                    }
                }
            }
            if (profileChangesJob == null) {
                profileChangesJob = scope.launch(ioDispatcher, start = CoroutineStart.UNDISPATCHED) {
                    profiles.profileChanges.collect { event ->
                        if (event.kind == com.pixel.intelligentsearch.core.profile.MultiProfileManager.ProfileChangeKind.UNAVAILABLE) {
                            val privateLocked = profiles.isPrivateSpaceLocked()
                            if (privateLocked) {
                                searchCoordinator.get().purgePrivateProfileItems()
                            }
                            val unavailableHandle = event.userHandle
                            shortcutsMutex.withLock {
                                val filtered = cachedAppShortcuts.filterNot { item ->
                                    (privateLocked && item.inPrivateSpace) ||
                                        (unavailableHandle != null && item.userHandle == unavailableHandle)
                                }
                                if (filtered.size != cachedAppShortcuts.size) {
                                    cachedAppShortcuts = filtered
                                    val byPkg = LinkedHashMap<String, MutableList<com.pixel.intelligentsearch.core.data.AppShortcutItem>>()
                                    for (item in filtered) {
                                        if (item.profileType == com.pixel.intelligentsearch.core.data.ProfileType.PERSONAL) {
                                            byPkg.getOrPut(item.packageName) { ArrayList(4) }.add(item)
                                        }
                                    }
                                    cachedShortcutsByPackage = byPkg
                                    _shortcutsRevision.update { it + 1 }
                                }
                            }
                        }
                        val prefs = context.getSharedPreferences(SETTINGS_PREFS, Context.MODE_PRIVATE)
                        val hasCrossProfileFiles = cachedFiles.any { com.pixel.intelligentsearch.core.data.UserGrantedFiles.isCrossProfileUri(it.uri) } ||
                            com.pixel.intelligentsearch.core.data.UserGrantedFiles.folderUris(prefs).any(com.pixel.intelligentsearch.core.data.UserGrantedFiles::isCrossProfileUri) ||
                            com.pixel.intelligentsearch.core.data.UserGrantedFiles.mediaUris(prefs).any(com.pixel.intelligentsearch.core.data.UserGrantedFiles::isCrossProfileUri)
                        if (hasCrossProfileFiles) {
                            com.pixel.intelligentsearch.core.data.UserGrantedFiles.evictCrossProfileCaches()
                            scope.launch(ioDispatcher) { reindexFilesInternal(onlyIfOlderThanMs = null) }
                        }
                        allAppsChanged()
                    }
                }
            }
            if (shortcutChangesJob == null) {
                shortcutChangesJob = scope.launch(ioDispatcher, start = CoroutineStart.UNDISPATCHED) {
                    profiles.shortcutChanges.collect {
                        // Mark stale rather than running a full multi-profile shortcut scan in the background on
                        // every messaging notification; reindexShortcutsIfStale() refreshes lazily on next search open.
                        shortcutsDirty = true
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not watch app changes", e)
        }
    }

}
