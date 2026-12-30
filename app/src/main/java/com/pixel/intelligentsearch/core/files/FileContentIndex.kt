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
import com.pixel.intelligentsearch.core.data.FileItem
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.SystemDataProvider
import com.pixel.intelligentsearch.core.data.UserGrantedFiles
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
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantReadWriteLock
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.concurrent.read
import kotlin.concurrent.write
import kotlin.coroutines.resume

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
 * - Strict revocation & opt-out hygiene: clearAll() closes any open handle and unconditionally
 *   deletes the SQLite database (+ WAL/SHM) on disk even when the helper was never opened in this
 *   process; search() also filters against the live granted URI set.
 * - Safe FTS query sanitization: NFC-normalizes and strips FTS operators so arbitrary queries never throw.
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

    /**
     * Incrementally indexes [files], purging any stale URIs no longer present in [files] and
     * skipping documents whose `(uri, lastModifiedMs, sizeBytes)` fingerprint is unchanged.
     * Enforces [maxFilesToExtract] and [timeBudgetMs] so interactive or idle runs stay lightweight.
     */
    suspend fun indexFilesIncremental(
        files: List<FileItem>,
        maxFilesToExtract: Int = 80,
        timeBudgetMs: Long = 15_000L,
        expectedGeneration: Long = mutationGeneration.get()
    ): Int = withContext(Dispatchers.IO) {
        if (!isUserUnlocked()) return@withContext 0
        indexMutex.withLock {
            if (mutationGeneration.get() != expectedGeneration) return@withLock 0
            if (!UserGrantedFiles.isFileSearchEnabled(SettingsManager.storedPrefs(context))) {
                deleteDatabaseLocked()
                return@withLock 0
            }
            if (files.isEmpty()) {
                deleteDatabaseLocked()
                return@withLock 0
            }

            val existingMeta = dbLock.read {
                val h = getOrCreateHelperLocked() ?: return@read null
                val db = runCatching { h.writableDatabase }.getOrNull() ?: return@read null
                val activeUris = keptUris(files)
                pruneRemovedUris(db, activeUris)
                readExistingMeta(db)
            } ?: return@withLock 0

            val startedAt = android.os.SystemClock.elapsedRealtime()
            var extractedCount = 0

            // Index newest indexable documents first so recent PDFs/notes become searchable immediately.
            // Among images, prioritize screenshots (receipts, notes, tickets) ahead of general camera photos.
            val documents = files.filter { FileTextExtractor.isIndexable(it) }.sortedByDescending { it.lastModifiedMs }
            val images = if (ImageTextReader.isEnabled(context)) {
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
                    if (!UserGrantedFiles.isFileSearchEnabled(SettingsManager.storedPrefs(context))) {
                        deleteDatabaseLocked()
                        break
                    }
                    if (extractedCount >= maxFilesToExtract) break
                    if (android.os.SystemClock.elapsedRealtime() - startedAt > timeBudgetMs) break

                    // Unchanged since it was read: no need to ask its provider about it.
                    if (file.lastModifiedMs > 0L && existingMeta[file.uri]?.first == file.lastModifiedMs) continue
                    val (sizeBytes, liveModifiedMs) = queryFileMetadata(file.uri)
                    if (sizeBytes < 0L) continue
                    val isImage = ImageTextReader.isImage(file)
                    val maxBytes = if (isImage) ImageTextReader.MAX_IMAGE_BYTES else FileTextExtractor.MAX_INDEXABLE_BYTES
                    if (sizeBytes == 0L || sizeBytes > maxBytes) {
                        if (file.uri in existingMeta) {
                            dbLock.read {
                                val h = getOrCreateHelperLocked() ?: return@read
                                val db = runCatching { h.writableDatabase }.getOrNull() ?: return@read
                                deleteDocument(db, file.uri)
                            }
                        }
                        continue
                    }

                    val effectiveModifiedMs = if (liveModifiedMs > 0L) liveModifiedMs else file.lastModifiedMs
                    val prev = existingMeta[file.uri]
                    if (prev != null && prev.first == effectiveModifiedMs && prev.second == sizeBytes) {
                        continue
                    }

                    // Perform interruptible file extraction outside dbLock so cancellation stops promptly and search/clearAll never stall.
                    val pages = if (isImage) {
                        if (!imageReaderAsked) {
                            imageReaderAsked = true
                            imageReader = ImageTextReader.open(context)
                        }
                        // Not ready, or it failed: left unsaved, so the next run tries these images again.
                        val text = (imageReader ?: break).read(file) ?: continue
                        if (text.isEmpty()) emptyList() else listOf(ExtractedPage(IMAGE_PAGE, text))
                    } else {
                        runInterruptible(Dispatchers.IO) { FileTextExtractor.extract(context, file) }?.pages.orEmpty()
                    }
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
                        runCatching { upsertDocument(db, updatedFile, sizeBytes, pages, nowMs) }.isSuccess
                    }
                    if (persisted) extractedCount++
                }
            } finally {
                imageReader?.close()
            }
            if (extractedCount > 0) _contentRevision.value = _contentRevision.value + 1L
            extractedCount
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
        val includeHidden = UserGrantedFiles.includeHiddenFiles(prefs)
        val files = try {
            val granted = UserGrantedFiles.loadAll(appContext, prefs, bypassDirectoryCache = true)
            val ownMedia = SystemDataProvider.getAllRecentFiles(appContext, limit = 300, includeHidden = includeHidden)
                .filter(UserGrantedFiles::keepsOwnMedia)
            (granted + ownMedia).distinctBy { it.uri }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Never wipe the existing index on a transient SAF / MediaStore provider failure.
            Log.w(TAG, "Scheduled file load failed; keeping existing index: ${e.javaClass.simpleName}")
            return
        }
        if (mutationGeneration.get() != gen) return
        if (files.isEmpty()) {
            clearAll()
            return
        }
        try {
            indexFilesIncremental(files, maxFilesToExtract = 120, timeBudgetMs = 30_000L, expectedGeneration = gen)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Scheduled file content indexing failed: ${e.javaClass.simpleName}")
        }
    }

    /** Returns `(indexedImages, totalImages)` for the granted [files], or `0 to 0` when none are granted. */
    suspend fun imageIndexCounts(files: List<FileItem>): Pair<Int, Int> = withContext(Dispatchers.IO) {
        if (!isUserUnlocked()) return@withContext 0 to 0
        val imageUris = files.asSequence().filter { ImageTextReader.isImage(it) }.map { it.uri }.toSet()
        if (imageUris.isEmpty()) return@withContext 0 to 0
        if (helper == null && !context.applicationContext.getDatabasePath(DB_NAME).exists()) {
            return@withContext 0 to imageUris.size
        }
        val existing = dbLock.read {
            val h = getOrCreateHelperLocked() ?: return@read emptySet<String>()
            val db = runCatching { h.readableDatabase }.getOrNull() ?: return@read emptySet<String>()
            readExistingMeta(db).keys
        }
        val readCount = imageUris.count { it in existing }
        readCount to imageUris.size
    }

    /**
     * Reconciles the persisted FTS5 database and periodic idle job with live File Search settings.
     * Safe to invoke from cold Settings processes or [com.pixel.intelligentsearch.StartupSync.afterUnlock].
     * When [pruneRevoked] is true and a database already exists on disk, immediately prunes any URIs
     * belonging to removed folders or excluded subfolders (or deletes the DB if no files remain).
     */
    suspend fun syncWithSettings(appContext: Context, pruneRevoked: Boolean = false) = withContext(Dispatchers.IO) {
        if (!isUserUnlocked()) return@withContext
        val app = appContext.applicationContext
        val prefs = SettingsManager.storedPrefs(app)
        if (!UserGrantedFiles.isFileSearchEnabled(prefs)) {
            mutationGeneration.incrementAndGet()
            com.pixel.intelligentsearch.AppJob.FILE_CONTENT_INDEX.cancel(app)
            clearAll()
            return@withContext
        }
        if (pruneRevoked) {
            mutationGeneration.incrementAndGet()
            com.pixel.intelligentsearch.AppJob.FILE_CONTENT_INDEX.cancel(app)
        }
        val dbExists = helper != null || app.getDatabasePath(DB_NAME).exists()
        if (pruneRevoked && dbExists) {
            val includeHidden = UserGrantedFiles.includeHiddenFiles(prefs)
            val activeFiles = try {
                val granted = UserGrantedFiles.loadAll(app, prefs, bypassDirectoryCache = true)
                val ownMedia = SystemDataProvider.getAllRecentFiles(app, limit = 300, includeHidden = includeHidden)
                    .filter(UserGrantedFiles::keepsOwnMedia)
                (granted + ownMedia).distinctBy { it.uri }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Prune check failed; deferring to next sync: ${e.javaClass.simpleName}")
                null
            }
            if (activeFiles != null) {
                if (activeFiles.isEmpty()) {
                    com.pixel.intelligentsearch.AppJob.FILE_CONTENT_INDEX.cancel(app)
                    clearAll()
                    return@withContext
                }
                indexMutex.withLock {
                    dbLock.read {
                        val h = getOrCreateHelperLocked() ?: return@read
                        val db = runCatching { h.writableDatabase }.getOrNull() ?: return@read
                        val activeUris = keptUris(activeFiles)
                        pruneRemovedUris(db, activeUris)
                    }
                    _contentRevision.value = _contentRevision.value + 1L
                }
            }
        }

        val hasGranted = UserGrantedFiles.folderUris(prefs).isNotEmpty() ||
            UserGrantedFiles.mediaUris(prefs).isNotEmpty()
        if (hasGranted) {
            com.pixel.intelligentsearch.AppJob.FILE_CONTENT_INDEX.schedule(app, keepExisting = true) {
                setRequiresDeviceIdle(true)
                setRequiresBatteryNotLow(true)
                setPeriodic(6L * 60L * 60L * 1000L)
                setPersisted(true)
            }
        } else {
            val includeHidden = UserGrantedFiles.includeHiddenFiles(prefs)
            val hasOwnMedia = runCatching {
                SystemDataProvider.getAllRecentFiles(app, limit = 16, includeHidden = includeHidden)
                    .any(UserGrantedFiles::keepsOwnMedia)
            }.getOrDefault(false)
            if (!hasOwnMedia) {
                com.pixel.intelligentsearch.AppJob.FILE_CONTENT_INDEX.cancel(app)
                clearAll()
            }
        }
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
        if (helper == null && !context.applicationContext.getDatabasePath(DB_NAME).exists()) {
            return@read emptyList()
        }
        val h = getOrCreateHelperLocked() ?: return@read emptyList()
        val db = runCatching { h.readableDatabase }.getOrNull() ?: return@read emptyList()
        val isFts5 = h.usesFts5
        val ftsQuery = buildSafeFtsQuery(rawQuery, isFts5) ?: return@read emptyList()

        runCatching {
            // Ranked without any text, which is read below for the few files shown: a common word matches hundreds of chunks.
            val order = if (isFts5) "bm25($TABLE_FTS) ASC, m.last_modified_ms DESC" else "m.last_modified_ms DESC"
            val sql = """
                SELECT m.uri, m.name, m.path, m.mime, m.last_modified_ms, f.page_num, f.rowid
                FROM $TABLE_FTS f
                JOIN $TABLE_META m ON m.uri = f.uri
                WHERE $TABLE_FTS MATCH ?
                ORDER BY $order
                LIMIT ?
            """.trimIndent()
            val seen = HashSet<String>(limit * 2)
            val hits = ArrayList<FileContentHit>(limit)
            db.rawQuery(sql, arrayOf(ftsQuery, MAX_SCAN_CHUNKS.toString()), cancellation).use { c ->
                while (c.moveToNext() && hits.size < limit) {
                    val uri = c.getString(0) ?: continue
                    if (allowedUris != null && uri !in allowedUris) continue
                    if (!seen.add(uri)) continue
                    val name = c.getString(1).orEmpty()
                    val path = c.getString(2).orEmpty()
                    val mime = c.getString(3).orEmpty()
                    val mod = c.getLong(4)
                    val page = c.getInt(5).coerceAtLeast(IMAGE_PAGE)
                    val snippet = readSnippet(db, isFts5, ftsQuery, rawTerms, c.getLong(6), uri, cancellation)
                    if (snippet.isNotEmpty()) {
                        hits.add(
                            FileContentHit(
                                uri = uri,
                                name = name,
                                path = path,
                                mimeType = mime,
                                lastModifiedMs = mod,
                                matchedPage = page,
                                snippet = snippet
                            )
                        )
                    }
                }
            }
            hits
        }.getOrDefault(emptyList())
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

    private fun readExistingMeta(db: SQLiteDatabase): Map<String, Pair<Long, Long>> {
        val out = HashMap<String, Pair<Long, Long>>()
        runCatching {
            db.rawQuery("SELECT uri, last_modified_ms, size_bytes FROM $TABLE_META", null).use { c ->
                while (c.moveToNext()) {
                    val uri = c.getString(0) ?: continue
                    out[uri] = c.getLong(1) to c.getLong(2)
                }
            }
        }
        return out
    }

    private fun pruneRemovedUris(db: SQLiteDatabase, activeUris: Set<String>) {
        val existing = ArrayList<String>()
        runCatching {
            db.rawQuery("SELECT uri FROM $TABLE_META", null).use { c ->
                while (c.moveToNext()) {
                    val u = c.getString(0) ?: continue
                    if (u !in activeUris) existing.add(u)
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

    private fun deleteDocument(db: SQLiteDatabase, uri: String) {
        runCatching {
            db.beginTransactionNonExclusive()
            try {
                db.delete(TABLE_META, "uri = ?", arrayOf(uri))
                db.delete(TABLE_FTS, "uri = ?", arrayOf(uri))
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
        indexedAtMs: Long
    ) {
        db.transaction(exclusive = false) {
            // Finding a file's chunks reads the whole index, so only for a file saved before. A file's row and its
            // chunks are always written and deleted together: with no row there are no chunks.
            val savedBefore = db.rawQuery("SELECT 1 FROM $TABLE_META WHERE uri = ?", arrayOf(file.uri)).use { it.moveToFirst() }
            if (savedBefore) db.delete(TABLE_FTS, "uri = ?", arrayOf(file.uri))
            val meta = ContentValues(8).apply {
                put("uri", file.uri)
                put("name", file.name)
                put("path", file.path)
                put("mime", file.mimeType)
                put("last_modified_ms", file.lastModifiedMs)
                put("size_bytes", sizeBytes)
                put("page_count", pages.size)
                put("indexed_at_ms", indexedAtMs)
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
                    indexed_at_ms INTEGER NOT NULL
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
            // Content index is strictly derived cache; safe to rebuild cleanly on schema bump.
            db.execSQL("DROP TABLE IF EXISTS $TABLE_FTS")
            db.execSQL("DROP TABLE IF EXISTS $TABLE_META")
            onCreate(db)
        }
    }

    companion object {
        private const val TAG = "FileContentIndex"
        private const val DB_NAME = "file_content_index_v1.db"
        private const val DB_VERSION = 1
        private const val TABLE_META = "file_meta"
        private const val TABLE_FTS = "file_chunks_fts"
        /** High chunk scan ceiling so a single 64-page PDF or filtered URIs never crowd out other matching files. */
        private const val MAX_SCAN_CHUNKS = 512
        private val PRAGMAS = listOf(
            "PRAGMA synchronous = NORMAL",
            "PRAGMA temp_store = MEMORY",
            "PRAGMA busy_timeout = 3000"
        )

        /** Private-use sentinels delimiting FTS5 snippet highlight spans (never collide with document guillemets). */
        const val SNIPPET_MARK_START = '\uE001'
        const val SNIPPET_MARK_END = '\uE002'

        /** Minimum trimmed query length before running on-device FTS5 document content queries. */
        const val MIN_QUERY_LENGTH = 3

        /** The page saved for an image, which has none: results show "Page n" only above it. */
        private const val IMAGE_PAGE = 0

        private fun isLikelyScreenshot(file: FileItem): Boolean =
            file.name.contains("screenshot", ignoreCase = true) ||
                file.name.contains("screen_shot", ignoreCase = true) ||
                file.uri.contains("screenshot", ignoreCase = true) ||
                file.uri.contains("screen_shot", ignoreCase = true)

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
