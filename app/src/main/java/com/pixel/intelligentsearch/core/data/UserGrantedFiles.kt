package com.pixel.intelligentsearch.core.data

import com.pixel.intelligentsearch.core.data.settings.get
import com.pixel.intelligentsearch.core.data.settings.put
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Log
import androidx.core.content.edit
import androidx.core.net.toUri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Files the user explicitly shared with Intelligent Search: folders picked with the system folder
 * picker and items chosen in the Android photo picker.
 *
 * Both routes hand out per-item access through the Storage Access Framework, so file search needs
 * no storage or media permission. Google Play's Photo and Video Permissions policy reserves
 * READ_MEDIA_IMAGES / READ_MEDIA_VIDEO for apps whose core purpose is broad media access and points
 * everyone else to the system pickers, and MANAGE_EXTERNAL_STORAGE needs a separate Play declaration.
 */
object UserGrantedFiles {
    private const val TAG = "UserGrantedFiles"

    /**
     * What one [loadAllDetailed] pass found, and what it couldn't be sure of, so a provider outage is never read as
     * the user removing their files.
     *
     * @property files The chosen photos, then the newest folder files, as [loadAll] returns them.
     * @property filesByTreeUri Each chosen folder's share of [files], by its tree URI.
     * @property failedTreeUris Folders that couldn't be read whole this time (provider error or no answer): their
     *   earlier files should be kept rather than taken as gone.
     * @property pickedMediaFailed Every chosen photo that had to be asked about failed to answer.
     * @property grantsUnavailable Android's list of kept grants couldn't be read, so nothing can be taken as revoked.
     * @property hitCap More files were found than are kept, or a folder was too big to look through whole.
     */
    data class FolderLoadResult(
        val files: List<FileItem>,
        val filesByTreeUri: Map<String, List<FileItem>>,
        val failedTreeUris: Set<String>,
        val pickedMediaFailed: Boolean,
        val grantsUnavailable: Boolean,
        val hitCap: Boolean
    )

    const val KEY_FOLDER_URIS = "search.files.tree_uris"
    const val KEY_MEDIA_URIS = "search.files.media_uris"
    private const val LEGACY_KEY_FOLDER_URI = "search.files.uri"
    private const val LEGACY_KEY_PHOTO_COUNT = "search.files.photo_count"

    /**
     * Keys that only mean something on this phone: Android grants access to picked folders and photos per
     * device, so another phone can't open them. Backups leave them out and a restore never replaces them.
     */
    val DEVICE_LOCAL_KEYS = setOf(
        KEY_FOLDER_URIS, KEY_MEDIA_URIS, LEGACY_KEY_FOLDER_URI, LEGACY_KEY_PHOTO_COUNT,
        SettingsManager.FILES_EXCLUDED_FOLDERS.name
    )

    /** Keys whose change means the file index has to be rebuilt. */
    val INDEX_KEYS = setOf(
        KEY_FOLDER_URIS, KEY_MEDIA_URIS, LEGACY_KEY_FOLDER_URI
    ) + SettingsManager.SEARCH_FILES.allNames + SettingsManager.FILES_HIDDEN_FILES.allNames +
        SettingsManager.FILES_EXCLUDED_FOLDERS.allNames

    /** Shown as the location of photo-picker items, which have no folder path. */
    const val PICKED_MEDIA_LOCATION = "Chosen photos & videos"

    // Android keeps at most 512 persisted grants per app and silently drops the oldest beyond that,
    // which could cost a folder grant, so picked media stays well below the ceiling.
    const val MAX_PICKED_MEDIA = 300
    private const val MAX_FOLDER_FILES = 3000
    /**
     * How many entries of one chosen folder are looked at for the newest [MAX_FOLDER_FILES], so a huge tree ends. The
     * scan runs again when the index is old, so it stays a few times the files kept, not every entry of a photo library.
     */
    private const val MAX_FOLDER_SCAN = 10_000
    private const val MAX_FOLDER_DEPTH = 8
    private const val MAX_CONCURRENT_MEDIA_QUERIES = 4
    private const val MAX_CONCURRENT_FOLDER_WALKS = 4
    private const val MAX_CACHED_DIRECTORIES = 2000
    /** Bound SAF directory cache entries so in-place file edits (which leave parent dir mtime unchanged) are picked up. */
    private const val SAF_DIR_CACHE_TTL_MS = 5 * 60 * 1000L
    private const val SECONDS_TIMESTAMP_CEILING = 10_000_000_000L

    private data class CachedChildFile(
        val name: String,
        val mimeType: String,
        val uri: String,
        val lastModifiedMs: Long
    )

    private data class CachedChildDir(
        val docId: String,
        val name: String
    )

    private data class CachedDirectory(
        val treeUri: String,
        val lastModifiedMs: Long,
        val cachedAtMs: Long,
        val files: List<CachedChildFile>,
        val subdirs: List<CachedChildDir>
    )

    private data class PendingDir(
        val docId: String,
        val relativePath: String,
        val depth: Int,
        val knownLastModifiedMs: Long?
    )

    private data class PickedQueryResult(
        val name: String?,
        val mime: String?,
        val lastModifiedMs: Long
    )

    /** What walking one chosen folder came to. */
    private class FolderWalk(val failed: Boolean, val hitScanCap: Boolean)

    /** A folder's root name and last change, and whether its provider answered for it. */
    private class RootMeta(val name: String, val lastModifiedMs: Long, val answered: Boolean)

    /** What asking about one chosen photo came to. */
    private sealed interface PickedOutcome {
        class Found(val item: FileItem) : PickedOutcome
        /** The provider answered without it (deleted, or no name). */
        data object Missing : PickedOutcome
        /** The provider failed or gave no answer. */
        data object Failed : PickedOutcome
    }

    /** Cached picked-media display name, MIME & modified metadata, pruned against active persisted read grants. */
    private val pickedMediaCache = ConcurrentHashMap<String, FileItem>()

    /**
     * Incremental SAF directory listing cache keyed by directory document URI string.
     * Each entry records the directory's [DocumentsContract.Document.COLUMN_LAST_MODIFIED] so unchanged
     * directories reuse cached direct children without repeating child-listing ContentProvider IPCs.
     */
    private val safDirectoryCache = ConcurrentHashMap<String, CachedDirectory>()

    @Volatile
    private var lastCachedExcludedFolders: Set<String> = emptySet()

    internal fun clearCaches() {
        pickedMediaCache.clear()
        safDirectoryCache.clear()
        lastCachedExcludedFolders = emptySet()
    }

    /** Evicts cross-profile (e.g. Work / secondary user `10@...`) cached SAF/media entries on profile lock/unlock. */
    internal fun evictCrossProfileCaches() {
        pickedMediaCache.keys.removeIf { isCrossProfileUri(it) }
        safDirectoryCache.entries.removeIf { (key, entry) ->
            isCrossProfileUri(key) || isCrossProfileUri(entry.treeUri)
        }
    }

    internal fun isCrossProfileUri(uriString: String): Boolean =
        runCatching { uriString.toUri().authority?.contains('@') == true }.getOrDefault(false)

    private val PICKED_DOC_PROJECTION = arrayOf(
        OpenableColumns.DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_MIME_TYPE,
        DocumentsContract.Document.COLUMN_LAST_MODIFIED
    )
    private val PICKED_MEDIASTORE_PROJECTION = arrayOf(
        OpenableColumns.DISPLAY_NAME,
        MediaStore.MediaColumns.MIME_TYPE,
        MediaStore.MediaColumns.DATE_MODIFIED
    )
    private val PICKED_MEDIA_PROJECTION = arrayOf(
        OpenableColumns.DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_MIME_TYPE
    )
    private val PICKED_MEDIA_NAME_PROJECTION = arrayOf(OpenableColumns.DISPLAY_NAME)

    private val ROOT_DOC_PROJECTION = arrayOf(
        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_LAST_MODIFIED
    )
    private val DIR_MODIFIED_PROJECTION = arrayOf(DocumentsContract.Document.COLUMN_LAST_MODIFIED)

    private val CHILD_PROJECTION = arrayOf(
        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_MIME_TYPE,
        DocumentsContract.Document.COLUMN_LAST_MODIFIED
    )

    fun isFileSearchEnabled(prefs: SharedPreferences): Boolean = prefs[SettingsManager.SEARCH_FILES]

    fun includeHiddenFiles(prefs: SharedPreferences): Boolean = prefs[SettingsManager.FILES_HIDDEN_FILES]

    fun folderUris(prefs: SharedPreferences): Set<String> {
        prefs.getStringSet(KEY_FOLDER_URIS, null)?.let { return it.toSet() }
        // Before multi-folder support a single folder was stored under the legacy key.
        val legacy = prefs.getString(LEGACY_KEY_FOLDER_URI, null)
        return if (legacy.isNullOrBlank()) emptySet() else setOf(legacy)
    }

    fun mediaUris(prefs: SharedPreferences): Set<String> =
        prefs.getStringSet(KEY_MEDIA_URIS, null)?.toSet().orEmpty()

    /** The subfolders of the chosen folders that file search skips, as tree URIs. */
    fun excludedFolderUris(prefs: SharedPreferences): Set<String> = prefs[SettingsManager.FILES_EXCLUDED_FOLDERS]

    /** What adding an excluded subfolder came to. */
    enum class ExcludeResult { ADDED, ALREADY_EXCLUDED, NOT_INSIDE_A_CHOSEN_FOLDER }

    /**
     * Skips the folder [treeUri] (picked with the system folder picker) in file search, if it lies inside one of
     * the chosen folders. No access to it is kept: indexing reaches it through the chosen folder's own grant.
     */
    fun addExcludedFolder(prefs: SharedPreferences, treeUri: String): ExcludeResult {
        val folder = FolderExclusions.parseTreeUri(treeUri) ?: return ExcludeResult.NOT_INSIDE_A_CHOSEN_FOLDER
        val chosen = folderUris(prefs).mapNotNull(FolderExclusions::parseTreeUri)
        if (chosen.none { FolderExclusions.isInside(it, folder) }) return ExcludeResult.NOT_INSIDE_A_CHOSEN_FOLDER
        val current = excludedFolderUris(prefs)
        if (current.mapNotNull(FolderExclusions::parseTreeUri).any { it == folder }) return ExcludeResult.ALREADY_EXCLUDED
        prefs.edit { put(SettingsManager.FILES_EXCLUDED_FOLDERS, current + treeUri) }
        safDirectoryCache.clear()
        return ExcludeResult.ADDED
    }

    fun removeExcludedFolder(prefs: SharedPreferences, treeUri: String) {
        prefs.edit { put(SettingsManager.FILES_EXCLUDED_FOLDERS, excludedFolderUris(prefs) - treeUri) }
        safDirectoryCache.clear()
    }

    /** The excluded subfolders that lie in no chosen folder any more, once [chosen] are what is left. */
    private fun orphanedExclusions(prefs: SharedPreferences, chosen: Set<String>): Set<String> {
        val folders = chosen.mapNotNull(FolderExclusions::parseTreeUri)
        return excludedFolderUris(prefs).filterTo(HashSet()) { uri ->
            val excluded = FolderExclusions.parseTreeUri(uri)
            excluded == null || folders.none { FolderExclusions.isInside(it, excluded) }
        }
    }

    /** Persists read access to a picked folder. Returns false if the grant could not be kept. */
    fun addFolder(context: Context, prefs: SharedPreferences, treeUri: Uri): Boolean {
        if (!takeReadGrant(context, treeUri)) return false
        val updated = folderUris(prefs) + treeUri.toString()
        prefs.edit {
            putStringSet(KEY_FOLDER_URIS, updated)
            remove(LEGACY_KEY_FOLDER_URI)
            // Choosing a folder means wanting it searched.
            put(SettingsManager.SEARCH_FILES, true)
        }
        safDirectoryCache.entries.removeIf { it.value.treeUri == treeUri.toString() }
        return true
    }

    fun removeFolder(context: Context, prefs: SharedPreferences, treeUri: String) {
        // The same folder may be the automatic backup folder, which shares this grant; it keeps its access then.
        if (com.pixel.intelligentsearch.core.backup.AutoBackup(context).folderUri?.toString() != treeUri) {
            releaseReadGrant(context, treeUri)
        }
        val updated = folderUris(prefs) - treeUri
        val orphaned = orphanedExclusions(prefs, updated)
        prefs.edit {
            putStringSet(KEY_FOLDER_URIS, updated)
            remove(LEGACY_KEY_FOLDER_URI)
            // Subfolders excluded from this folder alone go with it.
            if (orphaned.isNotEmpty()) put(SettingsManager.FILES_EXCLUDED_FOLDERS, excludedFolderUris(prefs) - orphaned)
        }
        safDirectoryCache.entries.removeIf { it.value.treeUri == treeUri }
    }

    /** Persists read access to picked media, up to [MAX_PICKED_MEDIA] in total. Returns how many were added. */
    fun addMedia(context: Context, prefs: SharedPreferences, uris: List<Uri>): Int {
        val current = mediaUris(prefs)
        val room = (MAX_PICKED_MEDIA - current.size).coerceAtLeast(0)
        val added = uris.asSequence()
            .distinctBy { it.toString() }
            .filter { it.toString() !in current }
            .filter { takeReadGrant(context, it) }
            .take(room)
            .map { it.toString() }
            .toList()
        prefs.edit {
            putStringSet(KEY_MEDIA_URIS, current + added)
            remove(LEGACY_KEY_PHOTO_COUNT)
            // Choosing photos means wanting them searched, as with a folder.
            if (added.isNotEmpty()) put(SettingsManager.SEARCH_FILES, true)
        }
        return added.size
    }

    fun clearMedia(context: Context, prefs: SharedPreferences) {
        mediaUris(prefs).forEach { releaseReadGrant(context, it) }
        pickedMediaCache.clear()
        prefs.edit {
            remove(KEY_MEDIA_URIS)
            remove(LEGACY_KEY_PHOTO_COUNT)
        }
    }

    /** Human-readable folder name, e.g. "Documents". Does a provider query, so call off the main thread. */
    fun folderDisplayName(context: Context, treeUri: String): String {
        val uri = treeUri.toUri()
        return try {
            folderRootDocumentUri(treeUri)?.let { rootDoc ->
                context.contentResolver.query(rootDoc, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
            }
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        } catch (e: Exception) {
            null
        } ?: uri.lastPathSegment?.substringAfterLast(':')?.ifBlank { null } ?: "Folder"
    }

    /** The document URI of the chosen folder [treeUri] itself, e.g. to open the folder picker there; null if invalid. */
    fun folderRootDocumentUri(treeUri: String): Uri? = try {
        val uri = treeUri.toUri()
        DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))
    } catch (e: IllegalArgumentException) {
        null
    }

    /**
     * A name for the excluded subfolder [treeUri]: its path on phone storage ("Documents/Old"), else the name its
     * provider gives through a chosen folder's access. May do a provider query, so call off the main thread.
     */
    fun excludedFolderName(context: Context, prefs: SharedPreferences, treeUri: String): String {
        val excluded = FolderExclusions.parseTreeUri(treeUri) ?: return "Folder"
        if (':' !in excluded.documentId) {
            for (tree in folderUris(prefs)) {
                val parent = tree.toUri()
                if (parent.authority != excluded.authority) continue
                val name = try {
                    val doc = DocumentsContract.buildDocumentUriUsingTree(parent, excluded.documentId)
                    context.contentResolver.query(doc, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
                        ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
                } catch (e: Exception) {
                    null
                }
                if (!name.isNullOrBlank()) return name
            }
        }
        return FolderExclusions.label(excluded)
    }

    /**
     * Whether the persisted grant for [uri] still exists (users can revoke it, or the folder can vanish). True when
     * Android's list of grants can't be read, which says nothing about this one.
     */
    fun hasReadGrant(context: Context, uri: String): Boolean =
        grantedUris(context)?.contains(uri) ?: true

    /**
     * Every file in the user's chosen folders and photo-picker selections that is still accessible: the chosen photos,
     * then the newest of the folders' files by last change, up to [MAX_FOLDER_FILES] in all, so today's screenshot in
     * a big folder is kept over old ones rather than whichever the folder happens to list first.
     */
    suspend fun loadAll(
        context: Context,
        prefs: SharedPreferences,
        bypassDirectoryCache: Boolean = false
    ): List<FileItem> = loadAllDetailed(context, prefs, bypassDirectoryCache).files

    /**
     * [loadAll], with each folder's files and what couldn't be read: see [FolderLoadResult]. When Android's list of
     * grants can't be read every chosen folder and photo is tried, and [FolderLoadResult.grantsUnavailable] is set.
     */
    suspend fun loadAllDetailed(
        context: Context,
        prefs: SharedPreferences,
        bypassDirectoryCache: Boolean = false
    ): FolderLoadResult = withContext(Dispatchers.IO) {
        val granted = grantedUris(context)
        val grantsUnavailable = granted == null
        val excludedUris = excludedFolderUris(prefs)
        if (excludedUris != lastCachedExcludedFolders) {
            safDirectoryCache.clear()
            lastCachedExcludedFolders = excludedUris
        }
        val rules = FolderRules(
            includeHidden = includeHiddenFiles(prefs),
            excludedFolders = excludedUris.mapNotNull(FolderExclusions::parseTreeUri)
        )
        // Unknown grants: every chosen item is tried, and one whose access is gone simply fails to answer.
        val (picked, pickedMediaFailed) = loadPickedMedia(
            context,
            mediaUris(prefs).filter { granted == null || it in granted },
            keepCachedOnFailure = grantsUnavailable
        )
        val newest = NewestFiles(MAX_FOLDER_FILES - picked.size)
        val grantedFolders = folderUris(prefs).filter { granted == null || it in granted }
        val activeTrees = grantedFolders.toHashSet()
        if (!grantsUnavailable) safDirectoryCache.entries.removeIf { it.value.treeUri !in activeTrees }
        val walks: List<Pair<String, FolderWalk>> = if (grantedFolders.size <= 1) {
            grantedFolders.map { it to loadFolder(context, it, rules, newest, bypassDirectoryCache) }
        } else {
            val semaphore = Semaphore(MAX_CONCURRENT_FOLDER_WALKS)
            coroutineScope {
                grantedFolders.map { tree ->
                    async(Dispatchers.IO) {
                        semaphore.withPermit {
                            tree to loadFolder(context, tree, rules, newest, bypassDirectoryCache)
                        }
                    }
                }.awaitAll()
            }
        }
        val kept = newest.newestFirst()
        val byTree = LinkedHashMap<String, MutableList<FileItem>>(grantedFolders.size * 2)
        for (tree in grantedFolders) byTree[tree] = ArrayList()
        for ((tree, file) in kept) byTree.getOrPut(tree) { ArrayList() }.add(file)
        FolderLoadResult(
            files = picked + kept.map { it.second },
            filesByTreeUri = byTree,
            failedTreeUris = walks.filter { it.second.failed }.mapTo(HashSet()) { it.first },
            pickedMediaFailed = pickedMediaFailed,
            grantsUnavailable = grantsUnavailable,
            hitCap = newest.droppedAny || walks.any { it.second.hitScanCap }
        )
    }

    /**
     * The [keep] most recently changed files offered, held in a heap with the oldest on top, so each file is weighed
     * against that one alone and nothing beyond [keep] is held. On equal times the one offered first stays.
     * Thread-safe for concurrent folder walks with a lock-free fast rejection floor once full.
     */
    private class NewestFiles(private val keep: Int) {
        private val lock = Any()
        /** Each kept file with the chosen folder (tree URI) it came from. */
        private val files = java.util.PriorityQueue<Pair<String, FileItem>>(
            keep.coerceAtLeast(1),
            compareBy { it.second.lastModifiedMs }
        )
        @Volatile
        private var floorModifiedMs: Long = Long.MIN_VALUE

        /** Whether any file offered, or passed over by [wants], was left out for want of room. */
        @Volatile
        var droppedAny: Boolean = false
            private set

        /** Whether a file changed at [modifiedMs] would be kept, so one that wouldn't isn't built at all. */
        fun wants(modifiedMs: Long): Boolean {
            if (keep <= 0) {
                droppedAny = true
                return false
            }
            val floor = floorModifiedMs
            if (floor != Long.MIN_VALUE && modifiedMs <= floor) {
                droppedAny = true
                return false
            }
            val wanted = synchronized(lock) {
                files.size < keep || modifiedMs > files.peek()!!.second.lastModifiedMs
            }
            if (!wanted) droppedAny = true
            return wanted
        }

        fun offer(treeUri: String, file: FileItem) {
            if (keep <= 0) {
                droppedAny = true
                return
            }
            synchronized(lock) {
                if (files.size >= keep && file.lastModifiedMs <= files.peek()!!.second.lastModifiedMs) {
                    droppedAny = true
                    return
                }
                if (files.size >= keep) {
                    files.poll()
                    droppedAny = true
                }
                files.add(treeUri to file)
                if (files.size >= keep) {
                    floorModifiedMs = files.peek()!!.second.lastModifiedMs
                }
            }
        }

        fun newestFirst(): List<Pair<String, FileItem>> = synchronized(lock) {
            files.sortedByDescending { it.second.lastModifiedMs }
        }
    }

    /**
     * Whether a file found outside the chosen folders (this app's own MediaStore files) belongs in the index: not in a
     * folder file search always skips.
     */
    fun keepsOwnMedia(file: FileItem): Boolean = !FolderExclusions.isInAlwaysSkippedFolder(file.path)

    /** What indexing a chosen folder leaves out, with precomputed lowercased prefixes per provider authority. */
    private class FolderRules(
        val includeHidden: Boolean,
        excludedFolders: List<FolderExclusions.Excluded>
    ) {
        private class CompiledExclusion(
            val exactId: String,
            val isPathLike: Boolean,
            val lowerId: String,
            val lowerPrefix: String
        )

        private val byAuthority: Map<String, List<CompiledExclusion>> =
            if (excludedFolders.isEmpty()) emptyMap()
            else excludedFolders.groupBy(
                keySelector = { it.authority },
                valueTransform = { ex ->
                    val pathLike = ':' in ex.documentId
                    val lower = if (pathLike) ex.documentId.lowercase(Locale.ROOT) else ex.documentId
                    val prefix = if (pathLike) (if (lower.endsWith(':')) lower else "$lower/") else ""
                    CompiledExclusion(ex.documentId, pathLike, lower, prefix)
                }
            )

        fun isExcluded(authority: String, documentId: String): Boolean {
            val rules = byAuthority[authority] ?: return false
            val id = FolderExclusions.normalize(documentId)
            val idPathLike = ':' in id
            var lowerId: String? = null
            for (ex in rules) {
                if (!idPathLike || !ex.isPathLike) {
                    if (id == ex.exactId) return true
                } else {
                    val a = lowerId ?: id.lowercase(Locale.ROOT).also { lowerId = it }
                    if (a == ex.lowerId || a.startsWith(ex.lowerPrefix)) return true
                }
            }
            return false
        }
    }

    private fun queryRootMeta(context: Context, treeUriString: String): RootMeta {
        val uri = treeUriString.toUri()
        var displayName: String? = null
        var lastModifiedMs = 0L
        var answered = false
        val rootDoc = folderRootDocumentUri(treeUriString)
        if (rootDoc != null) {
            try {
                context.contentResolver.query(rootDoc, ROOT_DOC_PROJECTION, null, null, null)?.use { c ->
                    answered = true
                    if (c.moveToFirst()) {
                        val nameIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME).takeIf { it >= 0 } ?: 0
                        if (nameIdx < c.columnCount && !c.isNull(nameIdx)) {
                            displayName = c.getString(nameIdx)
                        }
                        val modIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                        if (modIdx >= 0 && modIdx < c.columnCount && !c.isNull(modIdx)) {
                            lastModifiedMs = c.getLong(modIdx)
                        }
                    }
                }
            } catch (_: IllegalArgumentException) {
                try {
                    context.contentResolver.query(
                        rootDoc,
                        arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                        null,
                        null,
                        null
                    )?.use { c ->
                        answered = true
                        if (c.moveToFirst() && c.columnCount > 0 && !c.isNull(0)) {
                            displayName = c.getString(0)
                        }
                    }
                } catch (_: Exception) {
                }
            } catch (_: Exception) {
            }
        }
        val resolvedName = displayName?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast(':')?.ifBlank { null }
            ?: "Folder"
        return RootMeta(resolvedName, lastModifiedMs, answered)
    }

    private fun queryDirLastModified(context: Context, docUri: Uri): Long = try {
        context.contentResolver.query(docUri, DIR_MODIFIED_PROJECTION, null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val modIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED).takeIf { it >= 0 } ?: 0
                if (modIdx < c.columnCount && !c.isNull(modIdx)) c.getLong(modIdx) else 0L
            } else {
                0L
            }
        } ?: 0L
    } catch (_: Exception) {
        0L
    }

    private suspend fun loadFolder(
        context: Context,
        treeUriString: String,
        rules: FolderRules,
        newest: NewestFiles,
        bypassDirectoryCache: Boolean = false
    ): FolderWalk {
        var looked = 0
        var hitScanCap = false
        var failed = false
        val visitedDirs = HashSet<String>()
        val nowMs = android.os.SystemClock.elapsedRealtime()
        try {
            val treeUri = treeUriString.toUri()
            val authority = treeUri.authority.orEmpty()
            val root = queryRootMeta(context, treeUriString)
            if (!root.answered) failed = true
            val rootName = root.name
            val rootLastModifiedMs = root.lastModifiedMs
            // Breadth first, so in a tree too big to look through whole the shallower files are the ones seen.
            val queue = ArrayDeque<PendingDir>()
            queue.add(PendingDir(DocumentsContract.getTreeDocumentId(treeUri), rootName, 0, rootLastModifiedMs))
            while (queue.isNotEmpty() && looked < MAX_FOLDER_SCAN) {
                currentCoroutineContext().ensureActive()
                val (docId, relativePath, depth, knownLastModifiedMs) = queue.removeFirst()
                val dirDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                val cacheKey = dirDocUri.toString()
                visitedDirs.add(cacheKey)

                val cached = if (bypassDirectoryCache) null else safDirectoryCache[cacheKey]
                val currentModifiedMs = knownLastModifiedMs ?: queryDirLastModified(context, dirDocUri)
                if (cached != null && nowMs >= cached.cachedAtMs && (nowMs - cached.cachedAtMs) < SAF_DIR_CACHE_TTL_MS &&
                    currentModifiedMs > 0L && currentModifiedMs == cached.lastModifiedMs
                ) {
                    for (sub in cached.subdirs) {
                        if (looked >= MAX_FOLDER_SCAN) {
                            hitScanCap = true
                            break
                        }
                        looked++
                        if (FolderExclusions.isAlwaysSkipped(relativePath, sub.name)) continue
                        if (rules.isExcluded(authority, sub.docId)) continue
                        if (depth < MAX_FOLDER_DEPTH) {
                            queue.add(PendingDir(sub.docId, "$relativePath/${sub.name}", depth + 1, knownLastModifiedMs = null))
                        }
                    }
                    for (file in cached.files) {
                        if (looked >= MAX_FOLDER_SCAN) {
                            hitScanCap = true
                            break
                        }
                        looked++
                        if (!rules.includeHidden && file.name.startsWith(".")) continue
                        if (!newest.wants(file.lastModifiedMs)) continue
                        newest.offer(treeUriString, FileItem(file.name, "$relativePath/${file.name}", file.mimeType, file.uri, file.lastModifiedMs))
                    }
                    continue
                }

                val children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
                val childFiles = ArrayList<CachedChildFile>()
                val childDirs = ArrayList<CachedChildDir>()
                var queried = false
                var truncated = false
                context.contentResolver.query(children, CHILD_PROJECTION, null, null, null)?.use { c ->
                    queried = true
                    val idIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID).takeIf { it >= 0 } ?: 0
                    val nameIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME).takeIf { it >= 0 } ?: 1
                    val mimeIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE).takeIf { it >= 0 } ?: 2
                    val modIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED).takeIf { it >= 0 } ?: 3
                    while (c.moveToNext()) {
                        if (looked >= MAX_FOLDER_SCAN) {
                            truncated = true
                            hitScanCap = true
                            break
                        }
                        looked++
                        val childId = if (idIdx < c.columnCount) c.getString(idIdx) else null
                        val name = if (nameIdx < c.columnCount) c.getString(nameIdx) else null
                        if (childId == null || name == null) continue
                        val mime = (if (mimeIdx < c.columnCount) c.getString(mimeIdx) else null) ?: "application/octet-stream"
                        val modified = if (modIdx < c.columnCount && !c.isNull(modIdx)) c.getLong(modIdx) else 0L
                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            childDirs.add(CachedChildDir(childId, name))
                            // Hidden folders, caches and excluded subfolders are skipped with everything in them.
                            if (FolderExclusions.isAlwaysSkipped(relativePath, name)) continue
                            if (rules.isExcluded(authority, childId)) continue
                            if (depth < MAX_FOLDER_DEPTH) {
                                queue.add(PendingDir(childId, "$relativePath/$name", depth + 1, knownLastModifiedMs = modified))
                            }
                        } else {
                            val documentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId).toString()
                            childFiles.add(CachedChildFile(name, mime, documentUri, modified))
                            if (!rules.includeHidden && name.startsWith(".")) continue
                            // Older than every file kept so far, with no room left: it would only be let go.
                            if (!newest.wants(modified)) continue
                            newest.offer(treeUriString, FileItem(name, "$relativePath/$name", mime, documentUri, modified))
                        }
                    }
                }
                // No cursor at all is the provider not answering, not an empty folder.
                if (!queried) failed = true
                if (queried && !truncated && currentModifiedMs > 0L) {
                    if (safDirectoryCache.size < MAX_CACHED_DIRECTORIES || safDirectoryCache.containsKey(cacheKey)) {
                        safDirectoryCache[cacheKey] = CachedDirectory(
                            treeUri = treeUriString,
                            lastModifiedMs = currentModifiedMs,
                            cachedAtMs = android.os.SystemClock.elapsedRealtime(),
                            files = childFiles,
                            subdirs = childDirs
                        )
                    }
                } else {
                    safDirectoryCache.remove(cacheKey)
                }
            }
            if (!hitScanCap && !failed) {
                safDirectoryCache.entries.removeIf { (key, entry) ->
                    entry.treeUri == treeUriString && key !in visitedDirs
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A deleted folder or a provider error must not stop the remaining folders from indexing.
            failed = true
            Log.w(TAG, "Could not index folder: ${e.javaClass.simpleName}") // messages can name folders
        }
        return FolderWalk(failed = failed, hitScanCap = hitScanCap)
    }

    /**
     * The chosen photos still there, and whether every one that had to be asked about failed to answer. Items already
     * known are kept from the cache; with [keepCachedOnFailure] (grants unknown) the cache isn't trimmed either.
     */
    private suspend fun loadPickedMedia(
        context: Context,
        uris: List<String>,
        keepCachedOnFailure: Boolean = false
    ): Pair<List<FileItem>, Boolean> {
        if (uris.isEmpty()) {
            if (!keepCachedOnFailure) pickedMediaCache.clear()
            return emptyList<FileItem>() to false
        }
        val active = uris.toHashSet()
        if (!keepCachedOnFailure) pickedMediaCache.keys.retainAll(active)

        val uncached = uris.filter { !pickedMediaCache.containsKey(it) }
        var failedAll = false
        if (uncached.isNotEmpty()) {
            val resolver = context.contentResolver
            val semaphore = Semaphore(MAX_CONCURRENT_MEDIA_QUERIES)
            val outcomes = coroutineScope {
                uncached.map { uriString ->
                    async(Dispatchers.IO) {
                        semaphore.withPermit {
                            currentCoroutineContext().ensureActive()
                            queryPickedMediaItem(resolver, uriString).also { outcome ->
                                if (outcome is PickedOutcome.Found) pickedMediaCache[uriString] = outcome.item
                            }
                        }
                    }
                }.awaitAll()
            }
            failedAll = outcomes.all { it is PickedOutcome.Failed }
        }
        return uris.mapNotNull { pickedMediaCache[it] } to failedAll
    }

    private fun normalizeEpochMs(raw: Long): Long = when {
        raw <= 0L -> 0L
        raw < SECONDS_TIMESTAMP_CEILING -> raw * 1000L
        else -> raw
    }

    private fun queryPickedProjection(
        resolver: android.content.ContentResolver,
        uri: Uri,
        projection: Array<String>
    ): PickedQueryResult? = resolver.query(uri, projection, null, null, null)?.use { c ->
        // An answer without the item (deleted) is still an answer; only no cursor at all (null) is a failure.
        if (!c.moveToFirst()) return@use PickedQueryResult(name = null, mime = null, lastModifiedMs = 0L)
        val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 } ?: 0
        val name = if (nameIdx < c.columnCount && !c.isNull(nameIdx)) c.getString(nameIdx) else null
        val mimeIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
        val mime = if (mimeIdx >= 0 && mimeIdx < c.columnCount && !c.isNull(mimeIdx)) c.getString(mimeIdx) else null
        val docModIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
        val mediaModIdx = c.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)
        val lastModifiedMs = when {
            docModIdx >= 0 && docModIdx < c.columnCount && !c.isNull(docModIdx) -> {
                val raw = c.getLong(docModIdx)
                if (raw > 0L) raw else 0L
            }
            mediaModIdx >= 0 && mediaModIdx < c.columnCount && !c.isNull(mediaModIdx) -> {
                normalizeEpochMs(c.getLong(mediaModIdx))
            }
            else -> 0L
        }
        PickedQueryResult(name = name, mime = mime, lastModifiedMs = lastModifiedMs)
    }

    private fun queryPickedMediaItem(resolver: android.content.ContentResolver, uriString: String): PickedOutcome {
        return try {
            val uri = uriString.toUri()
            var answered = false
            var name: String? = null
            var mime: String? = null
            var lastModifiedMs = 0L

            val preferMediaStore = uri.authority == MediaStore.AUTHORITY
            val primaryProjection = if (preferMediaStore) PICKED_MEDIASTORE_PROJECTION else PICKED_DOC_PROJECTION
            val secondaryProjection = if (preferMediaStore) PICKED_DOC_PROJECTION else PICKED_MEDIASTORE_PROJECTION

            fun merge(res: PickedQueryResult?) {
                if (res == null) return
                answered = true
                if (name.isNullOrBlank() && !res.name.isNullOrBlank()) name = res.name
                if (mime.isNullOrBlank() && !res.mime.isNullOrBlank()) mime = res.mime
                if (lastModifiedMs <= 0L && res.lastModifiedMs > 0L) lastModifiedMs = res.lastModifiedMs
            }

            try {
                merge(queryPickedProjection(resolver, uri, primaryProjection))
            } catch (_: IllegalArgumentException) {
            }

            if (name == null || lastModifiedMs <= 0L) {
                try {
                    merge(queryPickedProjection(resolver, uri, secondaryProjection))
                } catch (_: IllegalArgumentException) {
                }
            }

            if (name == null) {
                try {
                    merge(queryPickedProjection(resolver, uri, PICKED_MEDIA_PROJECTION))
                } catch (_: IllegalArgumentException) {
                    merge(queryPickedProjection(resolver, uri, PICKED_MEDIA_NAME_PROJECTION))
                }
            }

            val displayName = name ?: return if (answered) PickedOutcome.Missing else PickedOutcome.Failed
            val resolvedMime = mime?.takeIf { it.isNotBlank() } ?: resolver.getType(uri) ?: "image/*"
            PickedOutcome.Found(FileItem(displayName, PICKED_MEDIA_LOCATION, resolvedMime, uriString, lastModifiedMs))
        } catch (_: Exception) {
            PickedOutcome.Failed
        }
    }

    /** The URIs this app keeps read access to; null when Android's list can't be read, which isn't "none". */
    private fun grantedUris(context: Context): Set<String>? =
        try {
            context.contentResolver.persistedUriPermissions
                .filter { it.isReadPermission }
                .mapTo(HashSet()) { it.uri.toString() }
        } catch (e: Exception) {
            Log.w(TAG, "Kept grants unreadable: ${e.javaClass.simpleName}")
            null
        }

    private fun takeReadGrant(context: Context, uri: Uri): Boolean =
        try {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            true
        } catch (e: SecurityException) {
            Log.w(TAG, "Persistable read access not offered for picked item", e)
            false
        }

    private fun releaseReadGrant(context: Context, uri: String) {
        try {
            context.contentResolver.releasePersistableUriPermission(uri.toUri(), Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (e: SecurityException) {
            // Already gone (revoked or never persisted).
        }
    }
}
