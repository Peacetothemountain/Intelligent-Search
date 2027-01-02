package com.pixel.intelligentsearch.core.files

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteOpenHelper
import android.os.CancellationSignal
import android.os.UserManager
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.util.Log
import androidx.core.database.sqlite.transaction
import androidx.core.net.toUri
import com.pixel.intelligentsearch.AppJob
import com.pixel.intelligentsearch.core.data.FileItem
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.SystemDataProvider
import com.pixel.intelligentsearch.core.data.UserGrantedFiles
import com.pixel.intelligentsearch.core.security.NetworkPolicy
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.Normalizer
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantReadWriteLock
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.concurrent.read
import kotlin.concurrent.write
import kotlin.coroutines.resume
import kotlin.math.ln

/*
 * On-Device Incremental SQLite FTS5 File Content Search Index by NG Designs.
 *
 * Indexes text content of user-granted documents (.txt, .md, .csv, .json, .docx, .pdf) inside a
 * dedicated Credential-Encrypted (CE) SQLite database: an FTS5 virtual table where the SQLite build has
 * it, else FTS4, which is all Android's own SQLite is built with.
 *
 * Key invariants:
 * - Zero Direct Boot reads: refuses to open CE database before UserManager.isUserUnlocked.
 * - Incremental keying on (uri, last_modified_ms, size_bytes): unchanged files skip in <0.1ms.
 * - Every file tried gets a row with its outcome (text, none, can't be read, failed): a failure is tried again up to
 *   MAX_EXTRACTION_ATTEMPTS times for the same version of the file, and nothing else is read twice.
 * - Strict revocation & opt-out hygiene: clearAll() closes any open handle and unconditionally
 *   deletes the SQLite database (+ WAL/SHM) on disk even when the helper was never opened in this
 *   process; search() also filters against the live granted URI set.
 * - A provider outage is never a revocation: folders that couldn't be read, unreadable grants and failed photo
 *   lookups keep their saved text (no pruning, no clearAll) until a pass can tell for sure.
 * - Safe FTS query sanitization: NFC-normalizes and strips FTS operators so arbitrary queries never throw.
 * - FTS4 results are ranked by BM25 on the text column (from matchinfo), with a mild preference for recent files.
 */

@androidx.compose.runtime.Immutable
data class FileContentHit(
    val uri: String,
    val name: String,
    val path: String,
    val mimeType: String,
    val lastModifiedMs: Long,
    val matchedPage: Int,
    val snippet: String
)

/**
 * How far content indexing has got for a set of files: counts only, for whoever shows progress.
 *
 * @property pendingDocs Documents with no settled outcome yet (never read, changed, or failed with tries left).
 * @property pendingImages The same for images, counted only while "Search Text in Images" is on.
 * @property indexedImages Images with a settled outcome.
 * @property totalImages Every image among the files.
 * @property pausedByTor Images are waiting and Tor, as the search engine, keeps them from being read.
 */
data class IndexProgress(
    val pendingDocs: Int,
    val pendingImages: Int,
    val indexedImages: Int,
    val totalImages: Int,
    val pausedByTor: Boolean
)

@Singleton
class FileContentIndex @Inject constructor(
    @param:ApplicationContext private val context: Context
) {
    private val indexMutex = Mutex()
    /** Coordinates concurrent read queries against destructive close+delete in [clearAll]. */
    private val dbLock = ReentrantReadWriteLock()
    /** Monotonic counter bumped on opt-out/revocation so stale background snapshots never re-insert pruned plaintext. */
    private val mutationGeneration = AtomicLong(0L)
    private val _contentRevision = kotlinx.coroutines.flow.MutableStateFlow(0L)
    /** Monotonic revision incremented whenever indexed content is written, pruned, or cleared. */
    val contentRevision: kotlinx.coroutines.flow.StateFlow<Long> = _contentRevision
    @Volatile
    private var helper: FtsDbHelper? = null

    /** A saved row's fingerprint and outcome. */
    private class MetaRow(val lastModifiedMs: Long, val sizeBytes: Long, val status: Int, val attempts: Int) {
        /** Whether this version of the file needs no further try: anything but a failure with tries left. */
        val settled: Boolean get() = status != STATUS_FAILED || attempts >= MAX_EXTRACTION_ATTEMPTS
    }

    /** What trying one file came to, ready to save. */
    private class Outcome(val status: Int, val pages: List<ExtractedPage>, val attempts: Int)

    /** What one indexing run saved: every outcome, and those that settled a file (anything but a failure). */
    private class IndexRun(val saved: Int, val settled: Int) {
        companion object {
            val NONE = IndexRun(0, 0)
        }
    }

    /** The files to index now, with what couldn't be read while loading them. */
    private class ActiveFiles(val files: List<FileItem>, val load: UserGrantedFiles.FolderLoadResult) {
        /** Nothing may be pruned: grants unknown, or the chosen photos couldn't be looked up. */
        val protectAll: Boolean get() = load.grantsUnavailable || load.pickedMediaFailed
        /** An empty [files] really means nothing is chosen, not that a provider didn't answer. */
        val emptyMeansNone: Boolean
            get() = !load.grantsUnavailable && load.failedTreeUris.isEmpty() && !load.pickedMediaFailed
    }

    private fun isUserUnlocked(): Boolean = runCatching {
        context.getSystemService(UserManager::class.java)?.isUserUnlocked != false
    }.getOrDefault(true)

    /** Must be called while holding either [dbLock] read or write lock. */
    private fun getOrCreateHelperLocked(): FtsDbHelper? {
        if (!isUserUnlocked()) return null
        val existing = helper
        if (existing != null) return existing
        return synchronized(this) {
            helper ?: FtsDbHelper(context.applicationContext).also { helper = it }
        }
    }

    private fun databaseExists(): Boolean = helper != null || context.applicationContext.getDatabasePath(DB_NAME).exists()

    /**
     * Incrementally indexes [files], purging any stale URIs no longer present in [files] and
     * skipping documents whose `(uri, lastModifiedMs, sizeBytes)` fingerprint is unchanged and settled.
     * Enforces [maxFilesToExtract] and [timeBudgetMs] so interactive or idle runs stay lightweight.
     *
     * Files inside [protectedTreeUris] (folders that couldn't be read this time) are never pruned, and with
     * [protectAllExisting] nothing is. [includeDocuments] and [includeImages] pick what is read this run.
     *
     * @return How many files' outcomes were saved.
     */
    suspend fun indexFilesIncremental(
        files: List<FileItem>,
        maxFilesToExtract: Int = 80,
        timeBudgetMs: Long = 15_000L,
        expectedGeneration: Long = mutationGeneration.get(),
        protectedTreeUris: Set<String> = emptySet(),
        protectAllExisting: Boolean = false,
        includeDocuments: Boolean = true,
        includeImages: Boolean = true
    ): Int = indexRun(
        files, maxFilesToExtract, timeBudgetMs, expectedGeneration,
        protectedTreeUris, protectAllExisting, includeDocuments, includeImages
    ).saved

    private suspend fun indexRun(
        files: List<FileItem>,
        maxFilesToExtract: Int,
        timeBudgetMs: Long,
        expectedGeneration: Long,
        protectedTreeUris: Set<String>,
        protectAllExisting: Boolean,
        includeDocuments: Boolean,
        includeImages: Boolean
    ): IndexRun = withContext(Dispatchers.IO) {
        if (!isUserUnlocked()) return@withContext IndexRun.NONE
        indexMutex.withLock {
            if (mutationGeneration.get() != expectedGeneration) return@withLock IndexRun.NONE
            if (!UserGrantedFiles.isFileSearchEnabled(SettingsManager.storedPrefs(context))) {
                deleteDatabaseLocked()
                return@withLock IndexRun.NONE
            }
            if (files.isEmpty()) {
                // Nothing found is only "nothing chosen" when no provider failed to answer.
                if (!protectAllExisting && protectedTreeUris.isEmpty()) deleteDatabaseLocked()
                return@withLock IndexRun.NONE
            }

            val existingMeta = dbLock.read {
                val h = getOrCreateHelperLocked() ?: return@read null
                val db = runCatching { h.writableDatabase }.getOrNull() ?: return@read null
                if (!protectAllExisting) pruneRemovedUris(db, keptUris(files), protectedTreeUris)
                readExistingMeta(db)
            } ?: return@withLock IndexRun.NONE

            val startedAt = android.os.SystemClock.elapsedRealtime()
            var extractedCount = 0
            var persistedCount = 0
            var settledCount = 0
            var consecutiveFailures = 0
            val protectedPrefixes = protectedTreeUris.map { "$it/document/" }
            val pdfPlatform = IsolatedPdfExtractor.isAvailable()

            // Index newest indexable documents first so recent PDFs/notes become searchable immediately.
            // Among images, prioritize screenshots (receipts, notes, tickets) ahead of general camera photos.
            val documents = if (includeDocuments) {
                files.filter { FileTextExtractor.isIndexable(it) }.sortedByDescending { it.lastModifiedMs }
            } else {
                emptyList()
            }
            val images = if (includeImages && ImageTextReader.isEnabled(context) &&
                !NetworkPolicy.torSelected(SettingsManager.storedPrefs(context))
            ) {
                files.filter { ImageTextReader.isImage(it) }
                    .sortedWith(compareByDescending<FileItem> { isLikelyScreenshot(it) }.thenByDescending { it.lastModifiedMs })
            } else {
                emptyList()
            }
            var imageReader: ImageTextReader.Session? = null
            var imageReaderAsked = false

            try {
                for (file in documents + images) {
                    currentCoroutineContext().ensureActive()
                    if (mutationGeneration.get() != expectedGeneration) break
                    val prefs = SettingsManager.storedPrefs(context)
                    if (!UserGrantedFiles.isFileSearchEnabled(prefs)) {
                        deleteDatabaseLocked()
                        break
                    }
                    if (extractedCount >= maxFilesToExtract) break
                    if (android.os.SystemClock.elapsedRealtime() - startedAt > timeBudgetMs) break
                    // Several failures in a row: the provider or the reader is down, so the rest waits for a later run.
                    if (consecutiveFailures >= MAX_CONSECUTIVE_FAILURES) break
                    // Its folder couldn't be listed this time, so its provider is likely down: not a try worth spending.
                    if (protectedPrefixes.isNotEmpty() && protectedPrefixes.any { file.uri.startsWith(it) }) continue
                    val isImage = ImageTextReader.isImage(file)
                    // Tor chosen mid-run: no more pictures are read, and what was saved stays.
                    if (isImage && NetworkPolicy.torSelected(prefs)) break

                    // Unchanged since it was read: no need to ask its provider about it.
                    val prev = existingMeta[file.uri]
                    if (file.lastModifiedMs > 0L && prev != null && prev.lastModifiedMs == file.lastModifiedMs && prev.settled) continue
                    val (sizeBytes, liveModifiedMs) = queryFileMetadata(file.uri)
                    val effectiveModifiedMs = if (liveModifiedMs > 0L) liveModifiedMs else file.lastModifiedMs
                    val samePrev = prev?.takeIf { it.lastModifiedMs == effectiveModifiedMs && it.sizeBytes == sizeBytes }
                    if (samePrev != null && samePrev.settled) continue
                    val prevAttempts = if (samePrev != null && samePrev.status == STATUS_FAILED) samePrev.attempts else 0
                    val failed = Outcome(STATUS_FAILED, emptyList(), (prevAttempts + 1).coerceAtMost(MAX_EXTRACTION_ATTEMPTS))

                    val maxBytes = when {
                        isImage -> ImageTextReader.MAX_IMAGE_BYTES
                        pdfPlatform && FileTextExtractor.isPdfFile(file) -> FileTextExtractor.MAX_PDF_PLATFORM_BYTES
                        else -> FileTextExtractor.MAX_INDEXABLE_BYTES
                    }
                    val outcome = when {
                        // The provider couldn't say how big it is: a failure, with a limited number of tries.
                        sizeBytes < 0L -> failed
                        // Phone storage reports sizes truthfully: an empty file is done. Elsewhere 0 can mean unknown.
                        sizeBytes == 0L && isLocalStorage(file.uri) -> Outcome(STATUS_EMPTY, emptyList(), 0)
                        sizeBytes > maxBytes -> Outcome(STATUS_UNSUPPORTED, emptyList(), 0)
                        isImage -> {
                            if (!imageReaderAsked) {
                                imageReaderAsked = true
                                imageReader = ImageTextReader.open(context)
                            }
                            // Not ready (or Tor): left unsaved, so a later run tries these images again.
                            val reader = imageReader ?: break
                            extractedCount++
                            when (val read = reader.readResult(file)) {
                                is ImageTextReader.ReadResult.Text ->
                                    Outcome(STATUS_OK, listOf(ExtractedPage(IMAGE_PAGE, read.text)), 0)
                                ImageTextReader.ReadResult.Empty -> Outcome(STATUS_EMPTY, emptyList(), 0)
                                ImageTextReader.ReadResult.Unsupported -> Outcome(STATUS_UNSUPPORTED, emptyList(), 0)
                                ImageTextReader.ReadResult.TransientFailure -> failed
                            }
                        }
                        else -> {
                            extractedCount++
                            // Interruptible and outside dbLock, so cancellation stops promptly and search/clearAll never stall.
                            when (val result = runInterruptible(Dispatchers.IO) { FileTextExtractor.extractResult(context, file) }) {
                                is ExtractionResult.Text -> Outcome(STATUS_OK, result.document.pages, 0)
                                ExtractionResult.Empty -> Outcome(STATUS_EMPTY, emptyList(), 0)
                                ExtractionResult.Unsupported -> Outcome(STATUS_UNSUPPORTED, emptyList(), 0)
                                ExtractionResult.TransientFailure -> failed
                            }
                        }
                    }
                    consecutiveFailures = if (outcome.status == STATUS_FAILED) consecutiveFailures + 1 else 0

                    currentCoroutineContext().ensureActive()
                    if (mutationGeneration.get() != expectedGeneration) break
                    if (!UserGrantedFiles.isFileSearchEnabled(SettingsManager.storedPrefs(context))) {
                        deleteDatabaseLocked()
                        break
                    }
                    if (isImage && !ImageTextReader.isEnabled(context)) break // turned off while this one was read
                    val nowMs = System.currentTimeMillis()
                    val persisted = dbLock.read {
                        val h = getOrCreateHelperLocked() ?: return@read false
                        val db = runCatching { h.writableDatabase }.getOrNull() ?: return@read false
                        val updatedFile = if (effectiveModifiedMs != file.lastModifiedMs) file.copy(lastModifiedMs = effectiveModifiedMs) else file
                        runCatching {
                            if (outcome.status == STATUS_FAILED) {
                                markFailed(db, updatedFile, sizeBytes, outcome.attempts, nowMs)
                            } else {
                                upsertDocument(db, updatedFile, sizeBytes, outcome.pages, nowMs, outcome.status)
                            }
                        }.isSuccess
                    }
                    if (persisted) {
                        persistedCount++
                        if (outcome.status != STATUS_FAILED) settledCount++
                    }
                }
            } finally {
                imageReader?.close()
            }
            if (persistedCount > 0) _contentRevision.value = _contentRevision.value + 1L
            IndexRun(persistedCount, settledCount)
        }
    }

    /** Background idle indexing entry point invoked by [com.pixel.intelligentsearch.AppJob.FILE_CONTENT_INDEX]. */
    suspend fun runScheduledIndex(appContext: Context) {
        if (!isUserUnlocked()) return
        val prefs = SettingsManager.storedPrefs(appContext)
        if (!UserGrantedFiles.isFileSearchEnabled(prefs)) {
            clearAll()
            return
        }
        val gen = mutationGeneration.get()
        // Never wipes the existing index on a transient SAF / MediaStore provider failure.
        val active = loadActiveFiles(appContext, prefs, bypassDirectoryCache = true) ?: return
        if (mutationGeneration.get() != gen) return
        if (active.files.isEmpty()) {
            if (active.emptyMeansNone) clearAll()
            return
        }
        try {
            indexFilesIncremental(
                active.files,
                maxFilesToExtract = 120,
                timeBudgetMs = 30_000L,
                expectedGeneration = gen,
                protectedTreeUris = active.load.failedTreeUris,
                protectAllExisting = active.protectAll
            )
            scheduleCatchUpIfPending(appContext, active.files)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Scheduled file content indexing failed: ${e.javaClass.simpleName}")
        }
    }

    /**
     * The document backlog pass run by [AppJob.FILE_CONTENT_CATCH_UP]: a bounded batch, then another pass only while
     * this one got somewhere and documents are still waiting.
     */
    suspend fun runCatchUpDocs(appContext: Context) {
        if (!isUserUnlocked()) return
        val app = appContext.applicationContext
        val prefs = SettingsManager.storedPrefs(app)
        if (!UserGrantedFiles.isFileSearchEnabled(prefs)) return
        val gen = mutationGeneration.get()
        val active = loadActiveFiles(app, prefs, bypassDirectoryCache = false) ?: return
        if (active.files.isEmpty() || mutationGeneration.get() != gen) return
        val run = try {
            indexRun(
                active.files,
                maxFilesToExtract = CATCH_UP_DOCS_PER_RUN,
                timeBudgetMs = CATCH_UP_DOCS_BUDGET_MS,
                expectedGeneration = gen,
                protectedTreeUris = active.load.failedTreeUris,
                protectAllExisting = active.protectAll,
                includeDocuments = true,
                includeImages = false
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Document catch-up failed: ${e.javaClass.simpleName}")
            IndexRun.NONE
        }
        val remaining = progressCounts(active.files).pendingDocs
        Log.d(TAG, "Document catch-up settled ${run.settled} of ${run.saved}, $remaining waiting")
        // Only while it moves forward: a run of failures alone (a provider that is down) waits for the next trigger
        // rather than using up every file's tries.
        if (run.settled > 0 && remaining > 0) scheduleDocsCatchUp(app, CATCH_UP_DOCS_DELAY_MS, keepExisting = false)
    }

    /**
     * The image text backlog pass run by [AppJob.FILE_OCR_CATCH_UP] while charging: never under Tor, a bounded
     * batch, then another pass only while this one got somewhere and images are still waiting.
     */
    suspend fun runCatchUpOcr(appContext: Context) {
        if (!isUserUnlocked()) return
        val app = appContext.applicationContext
        val prefs = SettingsManager.storedPrefs(app)
        if (!UserGrantedFiles.isFileSearchEnabled(prefs) || !ImageTextReader.isEnabled(app)) return
        if (NetworkPolicy.torSelected(prefs)) return
        val gen = mutationGeneration.get()
        val active = loadActiveFiles(app, prefs, bypassDirectoryCache = false) ?: return
        if (active.files.isEmpty() || mutationGeneration.get() != gen) return
        val run = try {
            indexRun(
                active.files,
                maxFilesToExtract = CATCH_UP_IMAGES_PER_RUN,
                timeBudgetMs = CATCH_UP_IMAGES_BUDGET_MS,
                expectedGeneration = gen,
                protectedTreeUris = active.load.failedTreeUris,
                protectAllExisting = active.protectAll,
                includeDocuments = false,
                includeImages = true
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Image text catch-up failed: ${e.javaClass.simpleName}")
            IndexRun.NONE
        }
        val progress = progressCounts(active.files)
        Log.d(TAG, "Image text catch-up settled ${run.settled} of ${run.saved}, ${progress.pendingImages} waiting")
        if (run.settled > 0 && progress.pendingImages > 0 && !progress.pausedByTor) {
            scheduleOcrCatchUp(app, CATCH_UP_IMAGES_DELAY_MS, keepExisting = false)
        }
    }

    /**
     * Schedules the catch-up passes [files] still need: documents waiting, and images waiting while "Search Text in
     * Images" is on and Tor isn't the engine. One already waiting is left as it is.
     */
    suspend fun scheduleCatchUpIfPending(appContext: Context, files: List<FileItem>): IndexProgress {
        val progress = progressCounts(files)
        val app = appContext.applicationContext
        if (progress.pendingDocs > 0) scheduleDocsCatchUp(app, CATCH_UP_DOCS_DELAY_MS, keepExisting = true)
        if (progress.pendingImages > 0 && !progress.pausedByTor) {
            scheduleOcrCatchUp(app, CATCH_UP_IMAGES_DELAY_MS, keepExisting = true)
        }
        return progress
    }

    /**
     * How far indexing of [files] has got. Files that ran out of tries count as settled, so they never keep a
     * catch-up pass coming back.
     */
    suspend fun progressCounts(files: List<FileItem>): IndexProgress = withContext(Dispatchers.IO) {
        progressCountsLocked(files, documentsOnly = false)
    }

    /** Whether any document among [files] still waits for a settled outcome. */
    suspend fun hasPendingDocuments(files: List<FileItem>): Boolean = withContext(Dispatchers.IO) {
        progressCountsLocked(files, documentsOnly = true).pendingDocs > 0
    }

    private fun progressCountsLocked(files: List<FileItem>, documentsOnly: Boolean): IndexProgress {
        if (!isUserUnlocked()) return IndexProgress(0, 0, 0, 0, pausedByTor = false)
        val prefs = SettingsManager.storedPrefs(context)
        val docs = files.filter { FileTextExtractor.isIndexable(it) }
        val images = if (documentsOnly) emptyList() else files.filter { ImageTextReader.isImage(it) }
        if (docs.isEmpty() && images.isEmpty()) return IndexProgress(0, 0, 0, 0, pausedByTor = false)
        val meta = if (databaseExists()) {
            dbLock.read {
                val h = getOrCreateHelperLocked() ?: return@read emptyMap()
                val db = runCatching { h.readableDatabase }.getOrNull() ?: return@read emptyMap()
                readExistingMeta(db)
            }
        } else {
            emptyMap()
        }
        fun settled(file: FileItem): Boolean {
            val row = meta[file.uri] ?: return false
            return row.settled && (file.lastModifiedMs <= 0L || row.lastModifiedMs == file.lastModifiedMs)
        }
        val pendingDocs = docs.count { !settled(it) }
        val indexedImages = images.count { settled(it) }
        val imagesOn = ImageTextReader.isEnabled(context)
        val pendingImages = if (imagesOn) images.size - indexedImages else 0
        return IndexProgress(
            pendingDocs = pendingDocs,
            pendingImages = pendingImages,
            indexedImages = indexedImages,
            totalImages = images.size,
            pausedByTor = pendingImages > 0 && NetworkPolicy.torSelected(prefs)
        )
    }

    /** Returns `(indexedImages, totalImages)` for the granted [files], or `0 to 0` when none are granted. */
    suspend fun imageIndexCounts(files: List<FileItem>): Pair<Int, Int> = withContext(Dispatchers.IO) {
        if (!isUserUnlocked()) return@withContext 0 to 0
        val imageUris = files.asSequence().filter { ImageTextReader.isImage(it) }.map { it.uri }.toSet()
        if (imageUris.isEmpty()) return@withContext 0 to 0
        if (!databaseExists()) return@withContext 0 to imageUris.size
        val settled = dbLock.read {
            val h = getOrCreateHelperLocked() ?: return@read emptySet<String>()
            val db = runCatching { h.readableDatabase }.getOrNull() ?: return@read emptySet<String>()
            // A failure with tries left isn't indexed yet.
            readExistingMeta(db).filterValues { it.settled }.keys
        }
        val readCount = imageUris.count { it in settled }
        readCount to imageUris.size
    }

    /**
     * Reconciles the persisted FTS5 database and periodic idle job with live File Search settings.
     * Safe to invoke from cold Settings processes or [com.pixel.intelligentsearch.StartupSync.afterUnlock].
     * When [pruneRevoked] is true and a database already exists on disk, immediately prunes any URIs
     * belonging to removed folders or excluded subfolders (or deletes the DB if no files remain). Folders that
     * couldn't be read keep their text, and nothing is pruned when grants or chosen photos couldn't be looked up.
     */
    suspend fun syncWithSettings(appContext: Context, pruneRevoked: Boolean = false) = withContext(Dispatchers.IO) {
        if (!isUserUnlocked()) return@withContext
        val app = appContext.applicationContext
        val prefs = SettingsManager.storedPrefs(app)
        if (!UserGrantedFiles.isFileSearchEnabled(prefs)) {
            mutationGeneration.incrementAndGet()
            cancelAllJobs(app)
            clearAll()
            return@withContext
        }
        if (!ImageTextReader.isEnabled(app) || NetworkPolicy.torSelected(prefs)) AppJob.FILE_OCR_CATCH_UP.cancel(app)
        if (pruneRevoked) {
            mutationGeneration.incrementAndGet()
            AppJob.FILE_CONTENT_INDEX.cancel(app)
        }
        var activeFiles: List<FileItem>? = null
        if (pruneRevoked && databaseExists()) {
            val active = loadActiveFiles(app, prefs, bypassDirectoryCache = true)
            if (active != null) {
                if (active.files.isEmpty() && active.emptyMeansNone) {
                    cancelAllJobs(app)
                    clearAll()
                    return@withContext
                }
                activeFiles = active.files
                if (!active.protectAll) {
                    indexMutex.withLock {
                        dbLock.read {
                            val h = getOrCreateHelperLocked() ?: return@read
                            val db = runCatching { h.writableDatabase }.getOrNull() ?: return@read
                            pruneRemovedUris(db, keptUris(active.files), active.load.failedTreeUris)
                        }
                        _contentRevision.value = _contentRevision.value + 1L
                    }
                }
            }
        }

        val hasGranted = UserGrantedFiles.folderUris(prefs).isNotEmpty() ||
            UserGrantedFiles.mediaUris(prefs).isNotEmpty()
        if (hasGranted) {
            schedulePeriodicIndex(app)
            activeFiles?.takeIf { it.isNotEmpty() }?.let { scheduleCatchUpIfPending(app, it) }
        } else {
            val includeHidden = UserGrantedFiles.includeHiddenFiles(prefs)
            val hasOwnMedia = runCatching {
                SystemDataProvider.getAllRecentFiles(app, limit = 16, includeHidden = includeHidden)
                    .any(UserGrantedFiles::keepsOwnMedia)
            }.getOrDefault(false)
            if (!hasOwnMedia) {
                cancelAllJobs(app)
                clearAll()
            }
        }
    }

    /** The chosen folders' and photos' files plus this app's own media; null when loading them failed outright. */
    private suspend fun loadActiveFiles(app: Context, prefs: android.content.SharedPreferences, bypassDirectoryCache: Boolean): ActiveFiles? =
        try {
            val includeHidden = UserGrantedFiles.includeHiddenFiles(prefs)
            val load = UserGrantedFiles.loadAllDetailed(app, prefs, bypassDirectoryCache = bypassDirectoryCache)
            val ownMedia = SystemDataProvider.getAllRecentFiles(app, limit = 300, includeHidden = includeHidden)
                .filter(UserGrantedFiles::keepsOwnMedia)
            ActiveFiles((load.files + ownMedia).distinctBy { it.uri }, load)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "File load failed; keeping existing index: ${e.javaClass.simpleName}")
            null
        }

    private fun cancelAllJobs(app: Context) {
        AppJob.FILE_CONTENT_INDEX.cancel(app)
        AppJob.FILE_CONTENT_CATCH_UP.cancel(app)
        AppJob.FILE_OCR_CATCH_UP.cancel(app)
    }

    /**
     * Immediately closes any open SQLite handle and unconditionally deletes the CE database file
     * (plus WAL/SHM/journal sidecars) from disk — even when [helper] was never lazily opened in
     * this process. Guarantees zero lingering plaintext after opt-out or folder revocation.
     */
    suspend fun clearAll() = withContext(Dispatchers.IO) {
        mutationGeneration.incrementAndGet()
        if (!isUserUnlocked()) return@withContext
        indexMutex.withLock {
            deleteDatabaseLocked()
        }
    }

    private fun deleteDatabaseLocked() {
        dbLock.write {
            val existing = helper
            helper = null
            runCatching { existing?.close() }
            runCatching { context.applicationContext.deleteDatabase(DB_NAME) }
        }
        _contentRevision.value = _contentRevision.value + 1L
    }

    /**
     * Content query returning up to [limit] deduplicated files with matched page number and snippet.
     * Strictly filters results to [allowedUris] when provided so revoked or excluded files can never
     * surface. Cancelling the caller stops the query inside SQLite.
     */
    suspend fun search(
        rawQuery: String,
        limit: Int = 6,
        allowedUris: Set<String>? = null
    ): List<FileContentHit> = withContext(Dispatchers.IO) {
        if (!isUserUnlocked() || limit <= 0) return@withContext emptyList()
        if (allowedUris != null && allowedUris.isEmpty()) return@withContext emptyList()
        if (rawQuery.trim().length < MIN_QUERY_LENGTH) return@withContext emptyList()
        val rawTerms = extractQueryTerms(rawQuery)
        if (rawTerms.isEmpty() || (rawTerms.size == 1 && rawTerms[0].length < MIN_QUERY_LENGTH)) {
            return@withContext emptyList()
        }
        suspendCancellableCoroutine { continuation ->
            val cancellation = CancellationSignal()
            continuation.invokeOnCancellation { cancellation.cancel() }
            continuation.resume(queryHits(rawQuery, rawTerms, limit, allowedUris, cancellation))
        }
    }

    private fun queryHits(
        rawQuery: String,
        rawTerms: List<String>,
        limit: Int,
        allowedUris: Set<String>?,
        cancellation: CancellationSignal
    ): List<FileContentHit> = dbLock.read {
        // Avoid creating an empty 0-row DB + WAL on disk when nothing has ever been indexed (or right after clearAll).
        if (!databaseExists()) return@read emptyList()
        val h = getOrCreateHelperLocked() ?: return@read emptyList()
        val db = runCatching { h.readableDatabase }.getOrNull() ?: return@read emptyList()
        val isFts5 = h.usesFts5
        val ftsQuery = buildSafeFtsQuery(rawQuery, isFts5) ?: return@read emptyList()

        runCatching {
            if (isFts5) {
                queryHitsFts5(db, ftsQuery, rawTerms, limit, allowedUris, cancellation)
            } else {
                queryHitsFts4(db, ftsQuery, rawTerms, limit, allowedUris, cancellation)
            }
        }.getOrDefault(emptyList())
    }

    private fun queryHitsFts5(
        db: SQLiteDatabase,
        ftsQuery: String,
        rawTerms: List<String>,
        limit: Int,
        allowedUris: Set<String>?,
        cancellation: CancellationSignal
    ): List<FileContentHit> {
        // Ranked without any text, which is read below for the few files shown: a common word matches hundreds of chunks.
        val sql = """
            SELECT m.uri, m.name, m.path, m.mime, m.last_modified_ms, f.page_num, f.rowid
            FROM $TABLE_FTS f
            JOIN $TABLE_META m ON m.uri = f.uri
            WHERE $TABLE_FTS MATCH ?
            ORDER BY bm25($TABLE_FTS) ASC, m.last_modified_ms DESC
            LIMIT ?
        """.trimIndent()
        val seen = HashSet<String>(limit * 2)
        val hits = ArrayList<FileContentHit>(limit)
        db.rawQuery(sql, arrayOf(ftsQuery, MAX_SCAN_CHUNKS.toString()), cancellation).use { c ->
            while (c.moveToNext() && hits.size < limit) {
                val uri = c.getString(0) ?: continue
                if (allowedUris != null && uri !in allowedUris) continue
                if (!seen.add(uri)) continue
                val snippet = readSnippet(db, true, ftsQuery, rawTerms, c.getLong(6), uri, cancellation)
                if (snippet.isNotEmpty()) {
                    hits.add(
                        FileContentHit(
                            uri = uri,
                            name = c.getString(1).orEmpty(),
                            path = c.getString(2).orEmpty(),
                            mimeType = c.getString(3).orEmpty(),
                            lastModifiedMs = c.getLong(4),
                            matchedPage = c.getInt(5).coerceAtLeast(IMAGE_PAGE),
                            snippet = snippet
                        )
                    )
                }
            }
        }
        return hits
    }

    /** One chunk's BM25 score, the best seen so far for its file. */
    private class Candidate(val uri: String, val page: Int, val rowId: Long, val score: Double)

    private class MetaInfo(val name: String, val path: String, val mime: String, val lastModifiedMs: Long)

    /**
     * FTS4, which has no ranking of its own: every matching chunk is scored with BM25 on the text column from
     * `matchinfo('pcnalx')`, each file keeps its best page, and only the best few files are looked up and given a
     * snippet. A search whose words only meet across pages of one file finds it through [addCrossPageCandidates].
     */
    private fun queryHitsFts4(
        db: SQLiteDatabase,
        ftsQuery: String,
        rawTerms: List<String>,
        limit: Int,
        allowedUris: Set<String>?,
        cancellation: CancellationSignal
    ): List<FileContentHit> {
        val best = HashMap<String, Candidate>()
        val seenRows = HashSet<Long>()
        val scanned = scanFts4(db, ftsQuery, "", allowedUris, best, seenRows, cancellation)
        if (scanned >= FTS4_SCAN_CAP) {
            // Capped: the newest chunks too, from the other end of the docid range, so new files aren't crowded out.
            scanFts4(db, ftsQuery, "ORDER BY docid DESC", allowedUris, best, seenRows, cancellation)
        }
        if (rawTerms.size >= 2 && best.size < limit) {
            addCrossPageCandidates(db, rawTerms, allowedUris, best, cancellation)
        }
        if (best.isEmpty()) return emptyList()

        val top = best.values.sortedByDescending { it.score }.take(maxOf(limit * 4, 24))
        val meta = readMetaFor(db, top.map { it.uri }, cancellation)
        val nowMs = System.currentTimeMillis()
        val ranked = top.mapNotNull { candidate ->
            val info = meta[candidate.uri] ?: return@mapNotNull null
            val ageDays = (nowMs - info.lastModifiedMs).coerceAtLeast(0L) / DAY_MS
            Triple(candidate, info, candidate.score * (1.0 + RECENCY_WEIGHT / (1.0 + ageDays / RECENCY_DAYS)))
        }.sortedByDescending { it.third }

        val hits = ArrayList<FileContentHit>(limit)
        for ((candidate, info, _) in ranked) {
            if (hits.size >= limit) break
            val snippet = readSnippet(db, false, ftsQuery, rawTerms, candidate.rowId, candidate.uri, cancellation)
            if (snippet.isEmpty()) continue
            hits.add(
                FileContentHit(
                    uri = candidate.uri,
                    name = info.name,
                    path = info.path,
                    mimeType = info.mime,
                    lastModifiedMs = info.lastModifiedMs,
                    matchedPage = candidate.page,
                    snippet = snippet
                )
            )
        }
        return hits
    }

    /** Scores up to [FTS4_SCAN_CAP] chunks matching [ftsQuery] into [best]; returns how many rows were read. */
    private fun scanFts4(
        db: SQLiteDatabase,
        ftsQuery: String,
        order: String,
        allowedUris: Set<String>?,
        best: HashMap<String, Candidate>,
        seenRows: HashSet<Long>,
        cancellation: CancellationSignal
    ): Int {
        val sql = "SELECT uri, page_num, rowid, matchinfo($TABLE_FTS, 'pcnalx') FROM $TABLE_FTS " +
            "WHERE $TABLE_FTS MATCH ? $order LIMIT $FTS4_SCAN_CAP"
        var rows = 0
        db.rawQuery(sql, arrayOf(ftsQuery), cancellation).use { c ->
            while (c.moveToNext()) {
                rows++
                val rowId = c.getLong(2)
                if (!seenRows.add(rowId)) continue
                val uri = c.getString(0) ?: continue
                if (allowedUris != null && uri !in allowedUris) continue
                keepBest(best, Candidate(uri, c.getInt(1).coerceAtLeast(IMAGE_PAGE), rowId, bm25Fts4(c.getBlob(3))))
            }
        }
        return rows
    }

    /**
     * Files where every word of the search appears, though on different pages: each word's files are intersected,
     * then the pages of those files matching any word are scored and each file keeps its best page.
     */
    private fun addCrossPageCandidates(
        db: SQLiteDatabase,
        rawTerms: List<String>,
        allowedUris: Set<String>?,
        best: HashMap<String, Candidate>,
        cancellation: CancellationSignal
    ) {
        var common: MutableSet<String>? = null
        for (term in rawTerms) {
            val withTerm = HashSet<String>()
            db.rawQuery(
                "SELECT DISTINCT uri FROM $TABLE_FTS WHERE $TABLE_FTS MATCH ? LIMIT $CROSS_PAGE_URI_CAP",
                arrayOf(fts4Term(term)),
                cancellation
            ).use { c -> while (c.moveToNext()) c.getString(0)?.let(withTerm::add) }
            common = common?.apply { retainAll(withTerm) } ?: withTerm
            if (common.isEmpty()) return
        }
        val targets = common.orEmpty()
            .filter { it !in best && (allowedUris == null || it in allowedUris) }
            .take(CROSS_PAGE_MAX_FILES)
        if (targets.isEmpty()) return
        val anyTerm = rawTerms.joinToString(" OR ") { fts4Term(it) }
        for (chunk in targets.chunked(SQL_IN_CHUNK)) {
            val placeholders = chunk.joinToString(",") { "?" }
            db.rawQuery(
                "SELECT uri, page_num, rowid, matchinfo($TABLE_FTS, 'pcnalx') FROM $TABLE_FTS " +
                    "WHERE $TABLE_FTS MATCH ? AND uri IN ($placeholders)",
                arrayOf(anyTerm) + chunk.toTypedArray(),
                cancellation
            ).use { c ->
                while (c.moveToNext()) {
                    val uri = c.getString(0) ?: continue
                    keepBest(best, Candidate(uri, c.getInt(1).coerceAtLeast(IMAGE_PAGE), c.getLong(2), bm25Fts4(c.getBlob(3))))
                }
            }
        }
    }

    private fun keepBest(best: HashMap<String, Candidate>, candidate: Candidate) {
        val current = best[candidate.uri]
        if (current == null || candidate.score > current.score) best[candidate.uri] = candidate
    }

    /** Name, path, type and last change of [uris], in one query. */
    private fun readMetaFor(db: SQLiteDatabase, uris: List<String>, cancellation: CancellationSignal): Map<String, MetaInfo> {
        val out = HashMap<String, MetaInfo>(uris.size * 2)
        for (chunk in uris.chunked(SQL_IN_CHUNK)) {
            val placeholders = chunk.joinToString(",") { "?" }
            db.rawQuery(
                "SELECT uri, name, path, mime, last_modified_ms FROM $TABLE_META WHERE uri IN ($placeholders)",
                chunk.toTypedArray(),
                cancellation
            ).use { c ->
                while (c.moveToNext()) {
                    val uri = c.getString(0) ?: continue
                    out[uri] = MetaInfo(c.getString(1).orEmpty(), c.getString(2).orEmpty(), c.getString(3).orEmpty(), c.getLong(4))
                }
            }
        }
        return out
    }

    /** The matched passage of the chunk [rowId]; empty when it no longer belongs to [uri] (reindexed since it was ranked). */
    private fun readSnippet(
        db: SQLiteDatabase,
        isFts5: Boolean,
        ftsQuery: String,
        rawTerms: List<String>,
        rowId: Long,
        uri: String,
        cancellation: CancellationSignal
    ): String {
        val ofChunk = "rowid = CAST(? AS INTEGER) AND uri = ?"
        val cursor = if (isFts5) {
            db.rawQuery(
                "SELECT snippet($TABLE_FTS, 2, '$SNIPPET_MARK_START', '$SNIPPET_MARK_END', '…', 14) " +
                    "FROM $TABLE_FTS WHERE $TABLE_FTS MATCH ? AND $ofChunk",
                arrayOf(ftsQuery, rowId.toString(), uri),
                cancellation
            )
        } else {
            db.rawQuery("SELECT chunk_text FROM $TABLE_FTS WHERE $ofChunk", arrayOf(rowId.toString(), uri), cancellation)
        }
        val text = cursor.use { if (it.moveToFirst()) it.getString(0).orEmpty() else "" }
        return if (isFts5) cleanSnippet(text) else buildFallbackSnippet(text, rawTerms)
    }

    /** The files whose saved text stays: every one, except images once "Search Text in Images" is off. */
    private fun keptUris(files: List<FileItem>): Set<String> {
        val keepImages = ImageTextReader.isEnabled(context)
        return files.filter { keepImages || !ImageTextReader.isImage(it) }.mapTo(HashSet(files.size * 2)) { it.uri }
    }

    private fun readExistingMeta(db: SQLiteDatabase): Map<String, MetaRow> {
        val out = HashMap<String, MetaRow>()
        runCatching {
            db.rawQuery("SELECT uri, last_modified_ms, size_bytes, status, attempts FROM $TABLE_META", null).use { c ->
                while (c.moveToNext()) {
                    val uri = c.getString(0) ?: continue
                    out[uri] = MetaRow(c.getLong(1), c.getLong(2), c.getInt(3), c.getInt(4))
                }
            }
        }
        return out
    }

    /** Removes files no longer in [activeUris], except those inside [protectedTreeUris] (folders not read this time). */
    private fun pruneRemovedUris(db: SQLiteDatabase, activeUris: Set<String>, protectedTreeUris: Set<String> = emptySet()) {
        val protectedPrefixes = protectedTreeUris.map { "$it/document/" }
        val existing = ArrayList<String>()
        runCatching {
            db.rawQuery("SELECT uri FROM $TABLE_META", null).use { c ->
                while (c.moveToNext()) {
                    val u = c.getString(0) ?: continue
                    if (u in activeUris) continue
                    if (u in protectedTreeUris || protectedPrefixes.any { u.startsWith(it) }) continue
                    existing.add(u)
                }
            }
        }
        if (existing.isEmpty()) return
        runCatching {
            db.beginTransactionNonExclusive()
            try {
                for (u in existing) db.delete(TABLE_META, "uri = ?", arrayOf(u))
                // The chunks' uri isn't indexed, so each delete reads them all: once for every removed file together.
                db.delete(TABLE_FTS, "uri NOT IN (SELECT uri FROM $TABLE_META)", null)
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    }

    private fun upsertDocument(
        db: SQLiteDatabase,
        file: FileItem,
        sizeBytes: Long,
        pages: List<ExtractedPage>,
        indexedAtMs: Long,
        status: Int = STATUS_OK
    ) {
        db.transaction(exclusive = false) {
            // Finding a file's chunks reads the whole index, so only for a file saved before. A file's row and its
            // chunks are always written and deleted together: with no row there are no chunks.
            val savedBefore = db.rawQuery("SELECT 1 FROM $TABLE_META WHERE uri = ?", arrayOf(file.uri)).use { it.moveToFirst() }
            if (savedBefore) db.delete(TABLE_FTS, "uri = ?", arrayOf(file.uri))
            val meta = ContentValues(10).apply {
                put("uri", file.uri)
                put("name", file.name)
                put("path", file.path)
                put("mime", file.mimeType)
                put("last_modified_ms", file.lastModifiedMs)
                put("size_bytes", sizeBytes)
                put("page_count", pages.size)
                put("indexed_at_ms", indexedAtMs)
                put("status", status)
                put("attempts", 0)
            }
            db.insertWithOnConflict(TABLE_META, null, meta, SQLiteDatabase.CONFLICT_REPLACE)
            for (p in pages) {
                val chunk = ContentValues(3).apply {
                    put("uri", file.uri)
                    put("page_num", p.pageNumber)
                    put("chunk_text", p.text)
                }
                db.insert(TABLE_FTS, null, chunk)
            }
        }
    }

    /**
     * Saves a failed try of this version of [file]. Text saved from an earlier version stays searchable meanwhile:
     * a provider that is down for a while doesn't make a file unfindable.
     */
    private fun markFailed(db: SQLiteDatabase, file: FileItem, sizeBytes: Long, attempts: Int, indexedAtMs: Long) {
        db.transaction(exclusive = false) {
            val values = ContentValues(8).apply {
                put("name", file.name)
                put("path", file.path)
                put("mime", file.mimeType)
                put("last_modified_ms", file.lastModifiedMs)
                put("size_bytes", sizeBytes)
                put("indexed_at_ms", indexedAtMs)
                put("status", STATUS_FAILED)
                put("attempts", attempts)
            }
            if (db.update(TABLE_META, values, "uri = ?", arrayOf(file.uri)) == 0) {
                values.put("uri", file.uri)
                values.put("page_count", 0)
                db.insertWithOnConflict(TABLE_META, null, values, SQLiteDatabase.CONFLICT_REPLACE)
            }
        }
    }

    private fun queryFileMetadata(uriString: String): Pair<Long, Long> {
        val uri = runCatching { uriString.toUri() }.getOrNull() ?: return -1L to 0L
        val combined = runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED),
                null,
                null,
                null
            )?.use { c ->
                if (!c.moveToFirst()) return@use null
                val size = if (!c.isNull(0)) c.getLong(0) else -1L
                val mod = if (c.columnCount > 1 && !c.isNull(1)) c.getLong(1) else 0L
                size to mod
            }
        }.getOrNull()
        if (combined != null) return combined
        val sizeOnly = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else -1L
            } ?: -1L
        }.getOrDefault(-1L)
        return sizeOnly to 0L
    }

    private class FtsDbHelper(context: Context) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {
        @Volatile
        var usesFts5: Boolean = true
            private set

        override fun onConfigure(db: SQLiteDatabase) {
            super.onConfigure(db)
            runCatching { db.enableWriteAheadLogging() }
        }

        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS $TABLE_META (
                    uri TEXT PRIMARY KEY NOT NULL,
                    name TEXT NOT NULL,
                    path TEXT NOT NULL,
                    mime TEXT NOT NULL,
                    last_modified_ms INTEGER NOT NULL,
                    size_bytes INTEGER NOT NULL,
                    page_count INTEGER NOT NULL,
                    indexed_at_ms INTEGER NOT NULL,
                    status INTEGER NOT NULL DEFAULT 0,
                    attempts INTEGER NOT NULL DEFAULT 0
                )
                """.trimIndent()
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_file_meta_modified ON $TABLE_META (last_modified_ms DESC)")
            try {
                db.execSQL(
                    "CREATE VIRTUAL TABLE IF NOT EXISTS $TABLE_FTS USING fts5(uri UNINDEXED, page_num UNINDEXED, chunk_text, tokenize='unicode61 remove_diacritics 2')"
                )
                usesFts5 = true
            } catch (_: SQLiteException) {
                db.execSQL(
                    "CREATE VIRTUAL TABLE IF NOT EXISTS $TABLE_FTS USING fts4(uri, page_num, chunk_text, notindexed=uri, notindexed=page_num, tokenize=unicode61)"
                )
                usesFts5 = false
            }
        }

        override fun onOpen(db: SQLiteDatabase) {
            super.onOpen(db)
            for (p in PRAGMAS) {
                runCatching { db.rawQuery(p, null).use { it.moveToFirst() } }
            }
            usesFts5 = runCatching {
                db.rawQuery("SELECT sql FROM sqlite_master WHERE name = ?", arrayOf(TABLE_FTS)).use { c ->
                    if (c.moveToFirst()) c.getString(0)?.contains("fts5", ignoreCase = true) == true else true
                }
            }.getOrDefault(true)
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            // Never dropped: the saved text, image text above all, takes long to read again.
            if (oldVersion < 2) {
                addColumnIfMissing(db, "status", "INTEGER NOT NULL DEFAULT 0")
                addColumnIfMissing(db, "attempts", "INTEGER NOT NULL DEFAULT 0")
                // PDFs saved without text were skipped by the old parser (owner-password PDFs among them): read again.
                val pdfWithoutText = "page_count = 0 AND (LOWER(mime) = 'application/pdf' OR LOWER(name) LIKE '%.pdf')"
                val hasAny = db.rawQuery("SELECT 1 FROM $TABLE_META WHERE $pdfWithoutText LIMIT 1", null).use { it.moveToFirst() }
                if (hasAny) {
                    // A row without text has no chunks, so this is a safeguard that normally deletes nothing.
                    db.execSQL("DELETE FROM $TABLE_FTS WHERE uri IN (SELECT uri FROM $TABLE_META WHERE $pdfWithoutText)")
                    db.execSQL("DELETE FROM $TABLE_META WHERE $pdfWithoutText")
                }
            }
        }

        private fun addColumnIfMissing(db: SQLiteDatabase, column: String, definition: String) {
            val exists = db.rawQuery("PRAGMA table_info($TABLE_META)", null).use { c ->
                val nameIdx = c.getColumnIndex("name")
                var found = false
                while (c.moveToNext()) if (c.getString(nameIdx) == column) found = true
                found
            }
            if (!exists) db.execSQL("ALTER TABLE $TABLE_META ADD COLUMN $column $definition")
        }
    }

    companion object {
        private const val TAG = "FileContentIndex"
        private const val DB_NAME = "file_content_index_v1.db"
        private const val DB_VERSION = 2
        private const val TABLE_META = "file_meta"
        private const val TABLE_FTS = "file_chunks_fts"
        /** High chunk scan ceiling so a single 64-page PDF or filtered URIs never crowd out other matching files. */
        private const val MAX_SCAN_CHUNKS = 512
        private val PRAGMAS = listOf(
            "PRAGMA synchronous = NORMAL",
            "PRAGMA temp_store = MEMORY",
            "PRAGMA busy_timeout = 3000"
        )

        /** Saved outcomes of reading a file. */
        const val STATUS_OK = 0
        const val STATUS_EMPTY = 1
        const val STATUS_UNSUPPORTED = 2
        const val STATUS_FAILED = 3

        /** Tries of one version of a file before it counts as settled. */
        const val MAX_EXTRACTION_ATTEMPTS = 3

        /** Failures in a row after which a run stops: the provider or the reader is likely down. */
        private const val MAX_CONSECUTIVE_FAILURES = 3

        /** Raised when the periodic job's setup changes, so a waiting one from an older version is replaced. */
        const val FILE_INDEX_JOB_REVISION = 1
        private const val CATCH_UP_JOB_REVISION = 1

        private const val CATCH_UP_DOCS_PER_RUN = 60
        private const val CATCH_UP_DOCS_BUDGET_MS = 20_000L
        private const val CATCH_UP_DOCS_DELAY_MS = 15_000L
        private const val CATCH_UP_IMAGES_PER_RUN = 40
        private const val CATCH_UP_IMAGES_BUDGET_MS = 25_000L
        private const val CATCH_UP_IMAGES_DELAY_MS = 30_000L

        private const val LOCAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"

        /** FTS4 ranking: chunks scored from each end of the docid range, BM25 constants and the recency blend. */
        private const val FTS4_SCAN_CAP = 4000
        private const val CROSS_PAGE_URI_CAP = 1000
        private const val CROSS_PAGE_MAX_FILES = 200
        private const val SQL_IN_CHUNK = 400
        /** The FTS table's text column; uri and page_num are stored, not indexed. */
        private const val FTS_TEXT_COLUMN = 2
        private const val BM25_K1 = 1.2
        private const val BM25_B = 0.75
        private const val RECENCY_WEIGHT = 0.15
        private const val RECENCY_DAYS = 30.0
        private const val DAY_MS = 86_400_000.0

        /** Private-use sentinels delimiting FTS5 snippet highlight spans (never collide with document guillemets). */
        const val SNIPPET_MARK_START = '\uE001'
        const val SNIPPET_MARK_END = '\uE002'

        /** Minimum trimmed query length before running on-device FTS5 document content queries. */
        const val MIN_QUERY_LENGTH = 3

        /** The page saved for an image, which has none: results show "Page n" only above it. */
        private const val IMAGE_PAGE = 0

        /** Keeps the periodic idle pass scheduled, replacing one scheduled with an older revision. */
        fun schedulePeriodicIndex(context: Context) {
            AppJob.FILE_CONTENT_INDEX.schedule(context, keepExisting = true, revision = FILE_INDEX_JOB_REVISION) {
                setRequiresDeviceIdle(true)
                setRequiresBatteryNotLow(true)
                setPeriodic(6L * 60L * 60L * 1000L)
                setPersisted(true)
            }
        }

        /** A one-off document backlog pass after [delayMs], with battery not low but no idle wait. */
        fun scheduleDocsCatchUp(context: Context, delayMs: Long, keepExisting: Boolean) {
            AppJob.FILE_CONTENT_CATCH_UP.schedule(context, keepExisting = keepExisting, revision = CATCH_UP_JOB_REVISION) {
                setMinimumLatency(delayMs)
                setRequiresBatteryNotLow(true)
            }
        }

        /** A one-off image text backlog pass after [delayMs], while charging with battery not low. */
        fun scheduleOcrCatchUp(context: Context, delayMs: Long, keepExisting: Boolean) {
            AppJob.FILE_OCR_CATCH_UP.schedule(context, keepExisting = keepExisting, revision = CATCH_UP_JOB_REVISION) {
                setMinimumLatency(delayMs)
                setRequiresCharging(true)
                setRequiresBatteryNotLow(true)
            }
        }

        private fun isLocalStorage(uriString: String): Boolean =
            runCatching { uriString.toUri().authority == LOCAL_STORAGE_AUTHORITY }.getOrDefault(false)

        private fun isLikelyScreenshot(file: FileItem): Boolean =
            file.name.contains("screenshot", ignoreCase = true) ||
                file.name.contains("screen_shot", ignoreCase = true) ||
                file.uri.contains("screenshot", ignoreCase = true) ||
                file.uri.contains("screen_shot", ignoreCase = true)

        /**
         * BM25 of one FTS4 row from its `matchinfo('pcnalx')` blob (32-bit ints in the machine's byte order: phrases,
         * columns, rows, average tokens per column, this row's tokens per column, then per phrase and column the hits
         * in this row, in all rows, and the rows with a hit). Only the text column counts: the others aren't indexed,
         * so their averages are 0 and never divided by.
         */
        private fun bm25Fts4(blob: ByteArray?): Double {
            if (blob == null || blob.size < 12) return 0.0
            val buf = ByteBuffer.wrap(blob).order(ByteOrder.nativeOrder())
            val count = blob.size / 4
            fun at(i: Int): Long = buf.getInt(i * 4).toLong() and 0xFFFFFFFFL
            val phrases = at(0).toInt()
            val columns = at(1).toInt()
            if (phrases <= 0 || columns <= FTS_TEXT_COLUMN) return 0.0
            val xBase = 3 + 2 * columns
            if (xBase + 3 * columns * phrases > count) return 0.0
            val rows = at(2).toDouble()
            val avgTokens = at(3 + FTS_TEXT_COLUMN).toDouble().takeIf { it > 0.0 } ?: 1.0
            val rowTokens = at(3 + columns + FTS_TEXT_COLUMN).toDouble()
            var score = 0.0
            for (phrase in 0 until phrases) {
                val base = xBase + 3 * (phrase * columns + FTS_TEXT_COLUMN)
                val hits = at(base).toDouble()
                if (hits <= 0.0) continue
                val docsWithPhrase = at(base + 2).toDouble()
                // Always positive, even for a word in most chunks.
                val idf = ln(1.0 + (rows - docsWithPhrase + 0.5) / (docsWithPhrase + 0.5))
                score += idf * (hits * (BM25_K1 + 1.0)) /
                    (hits + BM25_K1 * (1.0 - BM25_B + BM25_B * rowTokens / avgTokens))
            }
            return score
        }

        /** One word as an FTS4 prefix phrase; words hold only letters, digits and marks, so quoting is safe. */
        private fun fts4Term(term: String): String = "\"$term*\""

        private fun isWordChar(ch: Char): Boolean {
            if (ch.isLetterOrDigit()) return true
            val type = Character.getType(ch)
            return type == Character.NON_SPACING_MARK.toInt() ||
                type == Character.COMBINING_SPACING_MARK.toInt() ||
                type == Character.ENCLOSING_MARK.toInt()
        }

        internal fun extractQueryTerms(rawQuery: String): List<String> {
            val normalized = Normalizer.normalize(rawQuery.trim(), Normalizer.Form.NFC)
            val out = ArrayList<String>(4)
            val cur = StringBuilder()
            for (ch in normalized) {
                if (isWordChar(ch)) {
                    cur.append(ch.lowercaseChar())
                } else if (cur.isNotEmpty()) {
                    val tok = cur.toString()
                    if (tok.length >= 2) out.add(tok)
                    cur.setLength(0)
                    if (out.size >= 5) break
                }
            }
            if (cur.length >= 2 && out.size < 5) out.add(cur.toString())
            return out
        }

        /**
         * Builds a safe quoted prefix FTS query: `"term"* AND "term2"*` for FTS5, and space-separated
         * `"term*" "term2*"` for FTS4 (standard FTS4 builds without `SQLITE_ENABLE_FTS3_PARENTHESIS`
         * treat `AND` as a literal word and use whitespace as implicit logical AND).
         */
        internal fun buildSafeFtsQuery(rawQuery: String, usesFts5: Boolean = true): String? {
            if (rawQuery.trim().length < MIN_QUERY_LENGTH) return null
            val terms = extractQueryTerms(rawQuery)
            if (terms.isEmpty()) return null
            if (terms.size == 1 && terms[0].length < MIN_QUERY_LENGTH) return null
            return if (usesFts5) {
                terms.joinToString(" AND ") { "\"$it\"*" }
            } else {
                terms.joinToString(" ") { "\"$it*\"" }
            }
        }

        private fun cleanSnippet(raw: String): String =
            raw.replace('\n', ' ').replace(Regex("\\s+"), " ").trim().take(180)

        private fun buildFallbackSnippet(chunkText: String, terms: List<String>): String {
            if (chunkText.isBlank()) return ""
            // Match directly against chunkText with ignoreCase so Unicode case-folding length expansions (İ -> i̇) never OOB.
            val firstIdx = terms.mapNotNull { t ->
                chunkText.indexOf(t, startIndex = 0, ignoreCase = true).takeIf { it >= 0 }
            }.minOrNull() ?: 0
            val safeIdx = firstIdx.coerceIn(0, chunkText.length)
            val start = (safeIdx - 48).coerceIn(0, chunkText.length)
            val end = (safeIdx + 112).coerceIn(start, chunkText.length)
            val slice = chunkText.substring(start, end).replace('\n', ' ').replace(Regex("\\s+"), " ").trim()
            val prefix = if (start > 0) "…" else ""
            val suffix = if (end < chunkText.length) "…" else ""
            return "$prefix$slice$suffix"
        }
    }
}
