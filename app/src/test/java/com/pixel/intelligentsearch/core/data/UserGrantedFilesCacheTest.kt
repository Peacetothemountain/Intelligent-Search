package com.pixel.intelligentsearch.core.data

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Verifies picked-media [FileItem.lastModifiedMs] retention across SAF and MediaStore/Photo Picker URIs
 * and incremental SAF directory cache reuse + invalidation.
 */
@RunWith(RobolectricTestRunner::class)
class UserGrantedFilesCacheTest {

    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val prefs get() = context.getSharedPreferences(SettingsManager.PREFS_NAME, Context.MODE_PRIVATE)

    @Before
    fun setUp() {
        UserGrantedFiles.clearCaches()
        prefs.edit().clear().commit()
        FakePickedDocsProvider.reset()
        FakePickedMediaProvider.reset()
        FakeSafTreeProvider.reset()
    }

    @After
    fun tearDown() {
        UserGrantedFiles.clearCaches()
    }

    @Test
    fun pickedMediaRetainsNonZeroLastModifiedFromDocumentsAndMediaStore() = runBlocking {
        Robolectric.setupContentProvider(FakePickedDocsProvider::class.java, FakePickedDocsProvider.AUTHORITY)
        Robolectric.setupContentProvider(FakePickedMediaProvider::class.java, MediaStore.AUTHORITY)

        val docUri = "content://${FakePickedDocsProvider.AUTHORITY}/document/photo1".toUri()
        val mediaUri = "content://${MediaStore.AUTHORITY}/picker/0/101".toUri()
        FakePickedDocsProvider.entries[docUri.toString()] = FakePickedDocsProvider.DocMeta(
            displayName = "receipt.jpg",
            mimeType = "image/jpeg",
            lastModifiedMs = 1_715_000_000_123L
        )
        FakePickedMediaProvider.entries[mediaUri.toString()] = FakePickedMediaProvider.MediaMeta(
            displayName = "vacation.mp4",
            mimeType = "video/mp4",
            dateModifiedSec = 1_716_000_000L
        )

        assertEquals(2, UserGrantedFiles.addMedia(context, prefs, listOf(docUri, mediaUri)))

        val loaded = UserGrantedFiles.loadAll(context, prefs).associateBy { it.uri }
        val docItem = loaded.getValue(docUri.toString())
        assertEquals("receipt.jpg", docItem.name)
        assertEquals("image/jpeg", docItem.mimeType)
        assertEquals(1_715_000_000_123L, docItem.lastModifiedMs)

        val mediaItem = loaded.getValue(mediaUri.toString())
        assertEquals("vacation.mp4", mediaItem.name)
        assertEquals("video/mp4", mediaItem.mimeType)
        assertEquals(1_716_000_000_000L, mediaItem.lastModifiedMs)
    }

    @Test
    fun incrementalSafCacheSkipsUnchangedDirectoriesAndInvalidatesOnLastModifiedOrExclusionChange() = runBlocking {
        Robolectric.setupContentProvider(FakeSafTreeProvider::class.java, FakeSafTreeProvider.AUTHORITY)

        val rootId = "primary:Documents"
        val invoicesId = "primary:Documents/Invoices"
        val archiveId = "primary:Documents/Archive"

        FakeSafTreeProvider.dirMeta[rootId] = FakeSafTreeProvider.DirMeta("Documents", 10_000L)
        FakeSafTreeProvider.dirMeta[invoicesId] = FakeSafTreeProvider.DirMeta("Invoices", 20_000L)
        FakeSafTreeProvider.dirMeta[archiveId] = FakeSafTreeProvider.DirMeta("Archive", 30_000L)

        FakeSafTreeProvider.children[rootId] = listOf(
            FakeSafTreeProvider.ChildRow(invoicesId, "Invoices", DocumentsContract.Document.MIME_TYPE_DIR, 20_000L),
            FakeSafTreeProvider.ChildRow(archiveId, "Archive", DocumentsContract.Document.MIME_TYPE_DIR, 30_000L),
            FakeSafTreeProvider.ChildRow("primary:Documents/notes.txt", "notes.txt", "text/plain", 9_000L)
        )
        FakeSafTreeProvider.children[invoicesId] = listOf(
            FakeSafTreeProvider.ChildRow("primary:Documents/Invoices/jan.pdf", "jan.pdf", "application/pdf", 19_000L)
        )
        FakeSafTreeProvider.children[archiveId] = listOf(
            FakeSafTreeProvider.ChildRow("primary:Documents/Archive/old.pdf", "old.pdf", "application/pdf", 25_000L)
        )

        val treeUri = DocumentsContract.buildTreeDocumentUri(FakeSafTreeProvider.AUTHORITY, rootId)
        assertTrue(UserGrantedFiles.addFolder(context, prefs, treeUri))

        // Pass 1 (cold crawl): every directory's children are queried once.
        val first = UserGrantedFiles.loadAll(context, prefs)
        assertEquals(setOf("notes.txt", "jan.pdf", "old.pdf"), first.map { it.name }.toSet())
        assertEquals(1, FakeSafTreeProvider.childQueryCount(rootId))
        assertEquals(1, FakeSafTreeProvider.childQueryCount(invoicesId))
        assertEquals(1, FakeSafTreeProvider.childQueryCount(archiveId))

        // Pass 2 (nothing changed): zero child-listing queries are issued for any cached directory.
        val second = UserGrantedFiles.loadAll(context, prefs)
        assertEquals(setOf("notes.txt", "jan.pdf", "old.pdf"), second.map { it.name }.toSet())
        assertEquals(1, FakeSafTreeProvider.childQueryCount(rootId))
        assertEquals(1, FakeSafTreeProvider.childQueryCount(invoicesId))
        assertEquals(1, FakeSafTreeProvider.childQueryCount(archiveId))

        // Pass 3 (only Invoices's lastModified changes): only Invoices is re-queried; root and Archive stay cached.
        FakeSafTreeProvider.dirMeta[invoicesId] = FakeSafTreeProvider.DirMeta("Invoices", 28_000L)
        FakeSafTreeProvider.children[invoicesId] = listOf(
            FakeSafTreeProvider.ChildRow("primary:Documents/Invoices/jan.pdf", "jan.pdf", "application/pdf", 19_000L),
            FakeSafTreeProvider.ChildRow("primary:Documents/Invoices/feb.pdf", "feb.pdf", "application/pdf", 28_000L)
        )
        val third = UserGrantedFiles.loadAll(context, prefs)
        assertEquals(setOf("notes.txt", "jan.pdf", "feb.pdf", "old.pdf"), third.map { it.name }.toSet())
        assertEquals(1, FakeSafTreeProvider.childQueryCount(rootId))
        assertEquals(2, FakeSafTreeProvider.childQueryCount(invoicesId))
        assertEquals(1, FakeSafTreeProvider.childQueryCount(archiveId))

        // Pass 4 (excluding Archive invalidates cache and drops Archive's files).
        val archiveTreeUri = DocumentsContract.buildTreeDocumentUri(FakeSafTreeProvider.AUTHORITY, archiveId).toString()
        assertEquals(UserGrantedFiles.ExcludeResult.ADDED, UserGrantedFiles.addExcludedFolder(prefs, archiveTreeUri))
        val fourth = UserGrantedFiles.loadAll(context, prefs)
        assertEquals(setOf("notes.txt", "jan.pdf", "feb.pdf"), fourth.map { it.name }.toSet())
        assertEquals(2, FakeSafTreeProvider.childQueryCount(rootId))
        assertEquals(1, FakeSafTreeProvider.childQueryCount(archiveId))

        // Pass 5 (removing the folder grant drops its files and cache entries).
        UserGrantedFiles.removeFolder(context, prefs, treeUri.toString())
        assertTrue(UserGrantedFiles.loadAll(context, prefs).isEmpty())
    }

    class FakePickedDocsProvider : ContentProvider() {
        data class DocMeta(val displayName: String, val mimeType: String, val lastModifiedMs: Long)

        companion object {
            const val AUTHORITY = "com.example.pickeddocs"
            val entries = ConcurrentHashMap<String, DocMeta>()
            fun reset() = entries.clear()
        }

        override fun onCreate() = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): Cursor? {
            if (projection != null && MediaStore.MediaColumns.DATE_MODIFIED in projection) {
                throw IllegalArgumentException("Unsupported MediaStore column")
            }
            val meta = entries[uri.toString()] ?: return null
            val cols = projection ?: arrayOf(
                OpenableColumns.DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED
            )
            return MatrixCursor(cols).apply {
                addRow(cols.map { col ->
                    when (col) {
                        OpenableColumns.DISPLAY_NAME -> meta.displayName
                        DocumentsContract.Document.COLUMN_MIME_TYPE -> meta.mimeType
                        DocumentsContract.Document.COLUMN_LAST_MODIFIED -> meta.lastModifiedMs
                        else -> null
                    }
                })
            }
        }

        override fun getType(uri: Uri): String? = entries[uri.toString()]?.mimeType
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
    }

    class FakePickedMediaProvider : ContentProvider() {
        data class MediaMeta(val displayName: String, val mimeType: String, val dateModifiedSec: Long)

        companion object {
            val entries = ConcurrentHashMap<String, MediaMeta>()
            fun reset() = entries.clear()
        }

        override fun onCreate() = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): Cursor? {
            if (projection != null && DocumentsContract.Document.COLUMN_LAST_MODIFIED in projection) {
                throw IllegalArgumentException("Unsupported SAF column")
            }
            val meta = entries[uri.toString()] ?: return null
            val cols = projection ?: arrayOf(
                OpenableColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.MIME_TYPE,
                MediaStore.MediaColumns.DATE_MODIFIED
            )
            return MatrixCursor(cols).apply {
                addRow(cols.map { col ->
                    when (col) {
                        OpenableColumns.DISPLAY_NAME -> meta.displayName
                        MediaStore.MediaColumns.MIME_TYPE -> meta.mimeType
                        MediaStore.MediaColumns.DATE_MODIFIED -> meta.dateModifiedSec
                        else -> null
                    }
                })
            }
        }

        override fun getType(uri: Uri): String? = entries[uri.toString()]?.mimeType
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
    }

    class FakeSafTreeProvider : ContentProvider() {
        data class DirMeta(val displayName: String, val lastModifiedMs: Long)
        data class ChildRow(val docId: String, val name: String, val mimeType: String, val lastModifiedMs: Long)

        companion object {
            const val AUTHORITY = "com.example.saftree"
            val dirMeta = ConcurrentHashMap<String, DirMeta>()
            val children = ConcurrentHashMap<String, List<ChildRow>>()
            private val childQueries = ConcurrentHashMap<String, AtomicInteger>()

            fun childQueryCount(docId: String): Int = childQueries[docId]?.get() ?: 0

            fun reset() {
                dirMeta.clear()
                children.clear()
                childQueries.clear()
            }
        }

        override fun onCreate() = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): Cursor? {
            val docId = DocumentsContract.getDocumentId(uri)
            val cols = projection ?: emptyArray()
            if (uri.pathSegments.lastOrNull() == "children") {
                childQueries.computeIfAbsent(docId) { AtomicInteger(0) }.incrementAndGet()
                val rows = children[docId].orEmpty()
                return MatrixCursor(cols).apply {
                    for (row in rows) {
                        addRow(cols.map { col ->
                            when (col) {
                                DocumentsContract.Document.COLUMN_DOCUMENT_ID -> row.docId
                                DocumentsContract.Document.COLUMN_DISPLAY_NAME -> row.name
                                DocumentsContract.Document.COLUMN_MIME_TYPE -> row.mimeType
                                DocumentsContract.Document.COLUMN_LAST_MODIFIED -> row.lastModifiedMs
                                else -> null
                            }
                        })
                    }
                }
            }
            val meta = dirMeta[docId] ?: return null
            return MatrixCursor(cols).apply {
                addRow(cols.map { col ->
                    when (col) {
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME -> meta.displayName
                        DocumentsContract.Document.COLUMN_LAST_MODIFIED -> meta.lastModifiedMs
                        else -> null
                    }
                })
            }
        }

        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
    }
}
