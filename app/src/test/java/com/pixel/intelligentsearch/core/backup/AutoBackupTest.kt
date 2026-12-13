package com.pixel.intelligentsearch.core.backup

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.core.data.IntelligentSearchDatabase
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.security.StrongBoxSecurityManager
import com.pixel.intelligentsearch.core.system.WidgetUpdater
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.IOException
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.KeyGenerator

@RunWith(RobolectricTestRunner::class)
class AutoBackupTest {

    @Test
    fun anAutomaticBackupRestoresWithJustThePassphrase() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, IntelligentSearchDatabase::class.java).allowMainThreadQueries().build()
        val settingsManager = SettingsManager(context)
        val backupManager = BackupManager(context, settingsManager, db.historyDao(), StrongBoxSecurityManager(context), WidgetUpdater { }).apply {
            pbkdf2Iterations = BackupCryptoEngine.MIN_ACCEPTED_ITERATIONS
        }

        settingsManager.updateSetting(SettingsManager.BACKGROUND_BLUR, 41)
        // What the weekly job does: encrypt with the key derived once from the passphrase and its salt.
        val salt = BackupCryptoEngine.generateRandomSalt()
        val key = BackupCryptoEngine.deriveKeyFromPassphrase(
            "correct horse battery".toCharArray(),
            salt,
            BackupCryptoEngine.MIN_ACCEPTED_ITERATIONS
        )
        val file = File(context.cacheDir, "auto.json")
        backupManager.exportWithDerivedKey(Uri.fromFile(file), key, salt).getOrThrow()
        assertTrue(file.length() > 0)

        // Restoring on any phone needs only the passphrase.
        settingsManager.updateSetting(SettingsManager.BACKGROUND_BLUR, 90)
        assertTrue(backupManager.importFromFile(Uri.fromFile(file), "wrong passphrase").isFailure)
        backupManager.importFromFile(Uri.fromFile(file), "correct horse battery").getOrThrow()
        assertEquals(41, settingsManager.settingsFlow.first().backgroundBlur)
        db.close()
    }

    @Test
    fun onlyTheOldestAutomaticBackupsArePruned() {
        val names = listOf(
            "IntelligentSearch-auto-2026-09-01-0900.json",
            "IntelligentSearch-auto-2026-10-06-0900.json",
            "intelligent_search_backup_1760000000000.json", // saved by hand: never an automatic backup
            "IntelligentSearch-auto-2026-09-22-0900.json",
            "IntelligentSearch-auto-2026-10-13-0900.json",
            "IntelligentSearch-auto-2026-09-29-0900.json",
        )
        val ours = names.filter(AutoBackup::isAutomaticBackupName).map { it to it }
        assertFalse(AutoBackup.isAutomaticBackupName("intelligent_search_backup_1760000000000.json"))
        val deleted = AutoBackup.oldestBeyond(ours, keep = 4).map { it.second }
        assertEquals(listOf("IntelligentSearch-auto-2026-09-01-0900.json"), deleted)
    }

    @Test
    fun secondPrecisionAndLegacyAutomaticFilenamesAreRecognizedAndPrunedChronologically() {
        val names = listOf(
            "IntelligentSearch-auto-2026-09-01-0900.json",
            "IntelligentSearch-auto-2026-10-13-0900.json",
            "IntelligentSearch-auto-2026-10-13-090005.json",
            "IntelligentSearch-auto-2026-10-13-090042.json",
            "IntelligentSearch-auto-2026-10-13-090101.json",
            "IntelligentSearch-auto-2026-10-13-090059.json",
            "IntelligentSearch-auto-notadate.json",
            "IntelligentSearch-auto-2026-10-13-09001.json",
            "intelligent_search_backup_1760000000000.json"
        )
        assertTrue(AutoBackup.isAutomaticBackupName("IntelligentSearch-auto-2026-09-01-0900.json"))
        assertTrue(AutoBackup.isAutomaticBackupName("IntelligentSearch-auto-2026-10-13-090042.json"))
        assertFalse(AutoBackup.isAutomaticBackupName("IntelligentSearch-auto-notadate.json"))
        assertFalse(AutoBackup.isAutomaticBackupName("IntelligentSearch-auto-2026-10-13-09001.json"))

        val ours = names.filter(AutoBackup::isAutomaticBackupName).map { it to it }
        assertEquals(6, ours.size)
        val deleted = AutoBackup.oldestBeyond(ours, keep = 4).map { it.second }
        assertEquals(
            listOf(
                "IntelligentSearch-auto-2026-10-13-0900.json",
                "IntelligentSearch-auto-2026-09-01-0900.json"
            ),
            deleted
        )
    }

    @Test
    fun runOnceWritesSecondPrecisionFilenames() = runBlocking {
        val setup = AutoBackupSetup()
        setup.autoBackup.runOnce(setup.backupManager).getOrThrow()

        val written = setup.folder.automaticBackupNames()
        assertEquals(1, written.size)
        assertTrue(
            "expected yyyy-MM-dd-HHmmss filename, got ${written.single()}",
            Regex("""^IntelligentSearch-auto-\d{4}-\d{2}-\d{2}-\d{6}\.json$""").matches(written.single())
        )
        setup.close()
    }

    @Test
    fun rapidDisableThenEnableDuringActiveRunDoesNotWipeNewConfig() = runBlocking {
        val setup = AutoBackupSetup()
        val writing = CountDownLatch(1)
        val release = CountDownLatch(1)
        setup.folder.onOpen = {
            writing.countDown()
            release.await(10, TimeUnit.SECONDS)
        }

        val runJob = CoroutineScope(Dispatchers.IO).launch {
            setup.autoBackup.runOnce(setup.backupManager)
        }
        assertTrue("runOnce started and holds operationLock", writing.await(10, TimeUnit.SECONDS))

        // On Main thread: disable() contends with operationLock and queues async cleanup on disableScope.
        assertTrue(Looper.myLooper() == Looper.getMainLooper())
        setup.autoBackup.disable()

        // Immediately re-enable with a new folder and passphrase before runOnce() finishes.
        val newTree = DocumentsContract.buildTreeDocumentUri(FakeBackupFolderProvider.AUTHORITY, "root-2")
        assertTrue(setup.autoBackup.enable(newTree, "brand new passphrase 2".toCharArray()))

        // Let the in-flight runOnce() finish and the queued disableScope task run against operationLock.
        val queuedDisable = AutoBackup.lastDisableJob
        assertNotNull("contended Main-thread disable should queue async cleanup", queuedDisable)
        release.countDown()
        runJob.join()
        queuedDisable?.join()

        assertTrue("queued disable must not wipe newer enable()", setup.autoBackup.isEnabled)
        assertEquals(newTree, setup.autoBackup.folderUri)
        assertTrue(setup.autoBackup.usesPassphrase)

        // A subsequent backup uses the newly enabled passphrase cleanly.
        setup.folder.onOpen = {}
        val pickedFolder = File(setup.context.cacheDir, "picked-folder")
        val existingFiles = pickedFolder.listFiles().orEmpty().map { it.name }.toSet()
        setup.autoBackup.runOnce(setup.backupManager).getOrThrow()
        val written = pickedFolder.listFiles().orEmpty().single { it.name !in existingFiles && it.length() > 0 }
        assertTrue(setup.backupManager.importFromFile(Uri.fromFile(written), "brand new passphrase 2").isSuccess)
        assertTrue(setup.backupManager.importFromFile(Uri.fromFile(written), "correct horse battery").isFailure)
        setup.close()
    }

    @Test
    fun enableAndEnableWithPasskeyFailClosedWhenCommitFails() {
        val baseContext = ApplicationProvider.getApplicationContext<Context>()
        baseContext.getSharedPreferences("auto_backup_state", Context.MODE_PRIVATE).edit().clear().commit()
        val failingContext = object : ContextWrapper(baseContext) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
                val real = super.getSharedPreferences(name, mode)
                return if (name == "auto_backup_state") FailingCommitPrefs(real) else real
            }
        }
        val wrapKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        var wrapKeyPresent = false
        val forgetCount = AtomicInteger(0)
        val tree = DocumentsContract.buildTreeDocumentUri(FakeBackupFolderProvider.AUTHORITY, FakeBackupFolderProvider.ROOT_ID)
        val autoBackup = AutoBackup(
            failingContext,
            hasPasskey = { true },
            forgetWrapKey = {
                wrapKeyPresent = false
                forgetCount.incrementAndGet()
            },
            wrapKey = {
                wrapKeyPresent = true
                wrapKey
            }
        ).apply { pbkdf2Iterations = BackupCryptoEngine.MIN_ACCEPTED_ITERATIONS }

        assertFalse(autoBackup.enable(tree, "correct horse battery".toCharArray()))
        assertFalse(autoBackup.isEnabled)
        assertFalse("rollback should delete newly created wrap key after failed commit", wrapKeyPresent)
        assertTrue("rollback should clean up newly created wrap key", forgetCount.get() >= 1)

        forgetCount.set(0)
        wrapKeyPresent = true
        assertFalse(autoBackup.enableWithPasskey(tree))
        assertFalse(autoBackup.isEnabled)
        assertTrue("failed passkey commit must leave existing wrap key intact", wrapKeyPresent)
        assertEquals("failed passkey commit must not delete existing wrap key", 0, forgetCount.get())
    }

    @Test
    fun turnedOffUntilSetUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val autoBackup = AutoBackup(context)
        assertFalse(autoBackup.isEnabled)
        assertEquals(null, autoBackup.lastFailure)
    }

    @Test
    fun aBackupThatCantBeWrittenLeavesNoFileBehind() = runBlocking {
        val setup = AutoBackupSetup()
        setup.folder.onOpen = { throw IOException("No space left on device") }

        val result = setup.autoBackup.runOnce(setup.backupManager)

        assertTrue(result.isFailure)
        assertEquals(emptyList<String>(), setup.folder.automaticBackupNames())
        assertNotNull(setup.autoBackup.lastFailure)
        setup.close()
    }

    @Test
    fun aCancelledBackupLeavesNoFileAndIsNotAFailure() = runBlocking {
        val setup = AutoBackupSetup()
        val writing = CountDownLatch(1)
        val release = CountDownLatch(1)
        setup.folder.onOpen = {
            writing.countDown()
            release.await(10, TimeUnit.SECONDS)
        }

        var thrown: Throwable? = null
        val job = CoroutineScope(Dispatchers.IO).launch {
            try {
                setup.autoBackup.runOnce(setup.backupManager)
            } catch (e: Throwable) {
                thrown = e
                throw e
            }
        }
        assertTrue("the backup started writing", writing.await(10, TimeUnit.SECONDS))
        job.cancel()
        release.countDown()
        job.join()

        assertTrue("cancellation reached the caller: $thrown", thrown is CancellationException)
        assertEquals(emptyList<String>(), setup.folder.automaticBackupNames())
        assertNull(setup.autoBackup.lastFailure)
        setup.close()
    }

    @Test
    fun theFolderIsNeverTouchedOnTheMainThread() = runBlocking {
        val setup = AutoBackupSetup()
        assertTrue(Looper.myLooper() == Looper.getMainLooper())

        setup.autoBackup.runOnce(setup.backupManager).getOrThrow()

        assertEquals(1, setup.folder.automaticBackupNames().size)
        assertEquals(emptyList<String>(), setup.folder.calledOnMainThread.toList())
        setup.close()
    }

    @Test
    fun anEmptyLeftoverFileDoesNotTakeThePlaceOfARealBackup() = runBlocking {
        val setup = AutoBackupSetup()
        for (day in 1..4) setup.folder.add("IntelligentSearch-auto-2020-01-0$day-0900.json", "{\"backup\":$day}")
        val empty = "IntelligentSearch-auto-2099-01-01-0900.json"
        setup.folder.add(empty, "") // left by a run that never wrote, or another run's file still being written
        setup.folder.add("intelligent_search_backup_1.json", "{}") // saved by hand
        val before = setup.folder.automaticBackupNames().toSet()

        setup.autoBackup.runOnce(setup.backupManager).getOrThrow()

        val written = setup.folder.automaticBackupNames() - before
        assertEquals(1, written.size)
        val realBackups = setup.folder.automaticBackupNames() - empty
        assertEquals(
            "the four newest real backups are kept",
            setOf("IntelligentSearch-auto-2020-01-02-0900.json", "IntelligentSearch-auto-2020-01-03-0900.json", "IntelligentSearch-auto-2020-01-04-0900.json") + written,
            realBackups.toSet()
        )
        assertTrue("an empty file is left alone, it may still be written", setup.folder.names().contains(empty))
        assertTrue(setup.folder.names().contains("intelligent_search_backup_1.json"))
        setup.close()
    }

    @Test
    fun theNewBackupIsKeptWhileTheFolderStillListsItAsEmpty() = runBlocking {
        val setup = AutoBackupSetup()
        for (day in 1..4) setup.folder.add("IntelligentSearch-auto-2020-01-0$day-0900.json", "{\"backup\":$day}")
        val before = setup.folder.automaticBackupNames().toSet()
        // Like a cloud provider that lists the size recorded at createDocument until its upload finishes.
        setup.folder.listsCreatedDocumentsAsEmpty = true

        setup.autoBackup.runOnce(setup.backupManager).getOrThrow()

        val written = setup.folder.automaticBackupNames() - before
        assertEquals("the backup just written is still there", 1, written.size)
        assertEquals(
            "it takes one of the places, so the oldest is pruned",
            setOf("IntelligentSearch-auto-2020-01-02-0900.json", "IntelligentSearch-auto-2020-01-03-0900.json", "IntelligentSearch-auto-2020-01-04-0900.json"),
            (setup.folder.automaticBackupNames() - written).toSet()
        )
        assertNull(setup.autoBackup.lastFailure)
        setup.close()
    }

    @Test
    fun theNewBackupIsKeptAfterTheClockWasSetBack() = runBlocking {
        val setup = AutoBackupSetup()
        // Named while the clock was years ahead: the backup written now sorts below all four.
        for (day in 1..4) setup.folder.add("IntelligentSearch-auto-2099-01-0$day-0900.json", "{\"backup\":$day}")
        val before = setup.folder.automaticBackupNames().toSet()

        setup.autoBackup.runOnce(setup.backupManager).getOrThrow()

        val written = setup.folder.automaticBackupNames() - before
        assertEquals("the backup just written is still there", 1, written.size)
        assertEquals(
            "the oldest of the others is pruned",
            setOf("IntelligentSearch-auto-2099-01-02-0900.json", "IntelligentSearch-auto-2099-01-03-0900.json", "IntelligentSearch-auto-2099-01-04-0900.json"),
            (setup.folder.automaticBackupNames() - written).toSet()
        )
        setup.close()
    }

    /** With a backup passkey set up, automatic backup needs no passphrase, and what it writes opens with the passkey. */
    @Test
    fun withAPasskeyAutomaticBackupNeedsNoPassphrase() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        Robolectric.setupContentProvider(FakeBackupFolderProvider::class.java, FakeBackupFolderProvider.AUTHORITY)
        context.getSharedPreferences("backup_passkey_state", Context.MODE_PRIVATE).edit().clear().commit()
        val db = Room.inMemoryDatabaseBuilder(context, IntelligentSearchDatabase::class.java).allowMainThreadQueries().build()
        val backupManager = BackupManager(context, SettingsManager(context), db.historyDao(), StrongBoxSecurityManager(context), WidgetUpdater { }).apply {
            pbkdf2Iterations = BackupCryptoEngine.MIN_ACCEPTED_ITERATIONS
        }
        val wrapKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val prf = object : PasskeyPrf {
            override suspend fun create(activity: android.app.Activity, userId: ByteArray, prfSalt: ByteArray) = PasskeyPrfResult("cred", ByteArray(32) { 5 })
            override suspend fun evaluate(activity: android.app.Activity, credentialIds: List<String>, prfSalt: ByteArray) = PasskeyPrfResult("cred", ByteArray(32) { 5 })
        }
        val passkey = BackupPasskey(context, { wrapKey }, prf)
        backupManager.backupPasskey = passkey
        val tree = DocumentsContract.buildTreeDocumentUri(FakeBackupFolderProvider.AUTHORITY, FakeBackupFolderProvider.ROOT_ID)
        val autoBackup = AutoBackup(context, hasPasskey = { passkey.isSetUp }) { wrapKey }.apply {
            pbkdf2Iterations = BackupCryptoEngine.MIN_ACCEPTED_ITERATIONS
        }

        assertFalse("no passkey yet", autoBackup.enableWithPasskey(tree))
        assertFalse(autoBackup.isEnabled)

        passkey.create(Robolectric.buildActivity(android.app.Activity::class.java).get())
        assertTrue(autoBackup.enableWithPasskey(tree))
        assertTrue(autoBackup.isEnabled)
        assertFalse(autoBackup.usesPassphrase)

        autoBackup.runOnce(backupManager).getOrThrow()
        val written = File(context.cacheDir, "picked-folder").listFiles().orEmpty().filter { it.length() > 0 }.maxByOrNull { it.lastModified() }
        assertNotNull(written)
        val envelope = backupManager.inspectBackupEnvelope(Uri.fromFile(written)).getOrThrow()
        assertNotNull(envelope.passkeySlot)
        assertNull(envelope.passphraseSlot)
        db.close()
    }

    /**
     * The passkey's kept key can be lost (its Keystore key replaced) while the passphrase's is still good, or the other
     * way round. The weekly backup is then made for the key that still works and says so; it used to fail every week,
     * telling the user to choose the folder again. With the passkey alone there is nothing to fall back on, and the
     * failure names the passkey.
     */
    @Test
    fun aPasskeyThisPhoneCantReadFallsBackToThePassphrase() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        Robolectric.setupContentProvider(FakeBackupFolderProvider::class.java, FakeBackupFolderProvider.AUTHORITY)
        context.getSharedPreferences("backup_passkey_state", Context.MODE_PRIVATE).edit().clear().commit()
        val db = Room.inMemoryDatabaseBuilder(context, IntelligentSearchDatabase::class.java).allowMainThreadQueries().build()
        val backupManager = BackupManager(context, SettingsManager(context), db.historyDao(), StrongBoxSecurityManager(context), WidgetUpdater { }).apply {
            pbkdf2Iterations = BackupCryptoEngine.MIN_ACCEPTED_ITERATIONS
        }
        val keys = KeyGenerator.getInstance("AES").apply { init(256) }
        var autoWrapKey = keys.generateKey()
        val readablePasskeyKey = keys.generateKey()
        var passkeyWrapKey = readablePasskeyKey
        val prf = object : PasskeyPrf {
            override suspend fun create(activity: android.app.Activity, userId: ByteArray, prfSalt: ByteArray) = PasskeyPrfResult("cred", ByteArray(32) { 5 })
            override suspend fun evaluate(activity: android.app.Activity, credentialIds: List<String>, prfSalt: ByteArray) = PasskeyPrfResult("cred", ByteArray(32) { 5 })
        }
        val passkey = BackupPasskey(context, { passkeyWrapKey }, prf)
        backupManager.backupPasskey = passkey
        val tree = DocumentsContract.buildTreeDocumentUri(FakeBackupFolderProvider.AUTHORITY, FakeBackupFolderProvider.ROOT_ID)
        val autoBackup = AutoBackup(context, hasPasskey = { passkey.isSetUp }) { autoWrapKey }.apply {
            pbkdf2Iterations = BackupCryptoEngine.MIN_ACCEPTED_ITERATIONS
        }
        passkey.create(Robolectric.buildActivity(android.app.Activity::class.java).get())
        assertTrue(autoBackup.enable(tree, "correct horse battery".toCharArray()))
        val folder = File(context.cacheDir, "picked-folder")

        passkeyWrapKey = keys.generateKey()
        autoBackup.runOnce(backupManager).getOrThrow()

        val written = folder.listFiles().orEmpty().single { it.length() > 0 }
        assertNull(backupManager.inspectBackupEnvelope(Uri.fromFile(written)).getOrThrow().passkeySlot)
        assertTrue(backupManager.importFromFile(Uri.fromFile(written), "correct horse battery").isSuccess)
        assertEquals(AutoBackup.PASSPHRASE_ONLY, autoBackup.lastFailure)
        assertTrue(autoBackup.lastSuccessMs > 0L)

        written.delete()
        passkeyWrapKey = readablePasskeyKey
        autoWrapKey = keys.generateKey()
        autoBackup.runOnce(backupManager).getOrThrow()

        val forPasskey = folder.listFiles().orEmpty().single { it.length() > 0 }
        val envelope = backupManager.inspectBackupEnvelope(Uri.fromFile(forPasskey)).getOrThrow()
        assertNotNull(envelope.passkeySlot)
        assertNull(envelope.passphraseSlot)
        assertEquals(AutoBackup.PASSKEY_ONLY, autoBackup.lastFailure)

        forPasskey.delete()
        passkeyWrapKey = keys.generateKey()
        assertTrue(autoBackup.runOnce(backupManager).isFailure)
        assertEquals(AutoBackup.BOTH_UNREADABLE, autoBackup.lastFailure)
        assertTrue(autoBackup.enableWithPasskey(tree))
        assertTrue(autoBackup.runOnce(backupManager).isFailure)
        assertEquals(BackupPasskey.UNREADABLE, autoBackup.lastFailure)
        assertEquals(emptyList<File>(), folder.listFiles().orEmpty().filter { it.length() > 0 })
        db.close()
    }

    private class FailingCommitPrefs(private val delegate: SharedPreferences) : SharedPreferences by delegate {
        override fun edit(): SharedPreferences.Editor = FailingCommitEditor()
    }

    private class FailingCommitEditor : SharedPreferences.Editor {
        override fun putString(key: String?, value: String?): SharedPreferences.Editor = this
        override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = this
        override fun putInt(key: String?, value: Int): SharedPreferences.Editor = this
        override fun putLong(key: String?, value: Long): SharedPreferences.Editor = this
        override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = this
        override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = this
        override fun remove(key: String?): SharedPreferences.Editor = this
        override fun clear(): SharedPreferences.Editor = this
        override fun commit(): Boolean = false
        override fun apply() {}
    }

    /** Automatic backup switched on for a folder in [FakeBackupFolderProvider], with a software wrap key. */
    private class AutoBackupSetup {
        val context: Context = ApplicationProvider.getApplicationContext()
        val folder: FakeBackupFolderProvider = Robolectric.setupContentProvider(FakeBackupFolderProvider::class.java, FakeBackupFolderProvider.AUTHORITY)
        private val db = Room.inMemoryDatabaseBuilder(context, IntelligentSearchDatabase::class.java).allowMainThreadQueries().build()
        val backupManager = BackupManager(context, SettingsManager(context), db.historyDao(), StrongBoxSecurityManager(context), WidgetUpdater { }).apply {
            pbkdf2Iterations = BackupCryptoEngine.MIN_ACCEPTED_ITERATIONS
        }
        private val wrapKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val autoBackup = AutoBackup(context) { wrapKey }.apply {
            pbkdf2Iterations = BackupCryptoEngine.MIN_ACCEPTED_ITERATIONS
        }

        init {
                val tree = DocumentsContract.buildTreeDocumentUri(FakeBackupFolderProvider.AUTHORITY, FakeBackupFolderProvider.ROOT_ID)
            assertTrue(autoBackup.enable(tree, "correct horse battery".toCharArray()))
            folder.calledOnMainThread.clear()
        }

        fun close() = db.close()
    }
}

/**
 * A folder the user picked, as the Storage Access Framework presents it: its documents can be listed, created,
 * written and deleted. Records which of those calls arrived on the main thread.
 */
class FakeBackupFolderProvider : ContentProvider() {

    private class Doc(val name: String, val file: File, val created: Boolean)

    private val docs = ConcurrentHashMap<String, Doc>()
    private val nextId = AtomicInteger()
    private lateinit var dir: File

    /** Runs whenever a document is opened, before it is handed out. */
    @Volatile
    var onOpen: () -> Unit = {}

    /** Lists documents made by createDocument with size 0 whatever was written, as some cloud providers do. */
    @Volatile
    var listsCreatedDocumentsAsEmpty = false

    val calledOnMainThread: MutableList<String> = Collections.synchronizedList(mutableListOf())

    override fun onCreate(): Boolean {
        dir = File(context!!.cacheDir, "picked-folder").apply { mkdirs() }
        return true
    }

    fun add(name: String, content: String): String = add(name, content, created = false)

    private fun add(name: String, content: String, created: Boolean): String {
        val id = "doc" + nextId.incrementAndGet()
        val file = File(dir, id).apply { writeText(content) }
        docs[id] = Doc(name, file, created)
        return id
    }

    fun names(): List<String> = docs.values.map { it.name }.sorted()

    fun automaticBackupNames(): List<String> = names().filter(AutoBackup::isAutomaticBackupName)

    private fun note(call: String) {
        if (Looper.myLooper() == Looper.getMainLooper()) calledOnMainThread += call
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val bundle = extras ?: return super.call(method, arg, null)
        val target = bundle.getParcelable("uri", Uri::class.java) ?: return super.call(method, arg, bundle)
        return when (method) {
            "android:createDocument" -> {
                note("createDocument")
                val id = add(bundle.getString(Document.COLUMN_DISPLAY_NAME) ?: "untitled", "", created = true)
                Bundle().apply { putParcelable("uri", DocumentsContract.buildDocumentUriUsingTree(target, id)) }
            }
            "android:deleteDocument" -> {
                note("deleteDocument")
                docs.remove(DocumentsContract.getDocumentId(target))?.file?.delete()
                Bundle()
            }
            else -> super.call(method, arg, extras)
        }
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
        val columns = projection ?: arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_SIZE)
        val cursor = MatrixCursor(columns)
        if (uri.lastPathSegment == "children") {
            note("queryChildDocuments")
            for ((id, doc) in docs) {
                cursor.addRow(columns.map { column ->
                    when (column) {
                        Document.COLUMN_DOCUMENT_ID -> id
                        Document.COLUMN_DISPLAY_NAME -> doc.name
                        Document.COLUMN_SIZE -> if (listsCreatedDocumentsAsEmpty && doc.created) 0L else doc.file.length()
                        Document.COLUMN_MIME_TYPE -> "application/json"
                        else -> null
                    }
                })
            }
        } else {
            note("queryDocument")
            cursor.addRow(columns.map { column ->
                when (column) {
                    Document.COLUMN_DOCUMENT_ID -> ROOT_ID
                    Document.COLUMN_DISPLAY_NAME -> "Backups"
                    Document.COLUMN_MIME_TYPE -> Document.MIME_TYPE_DIR
                    else -> null
                }
            })
        }
        return cursor
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        note("openDocument")
        val doc = docs[DocumentsContract.getDocumentId(uri)] ?: throw java.io.FileNotFoundException(uri.toString())
        onOpen()
        return ParcelFileDescriptor.open(doc.file, ParcelFileDescriptor.parseMode(mode))
    }

    override fun getType(uri: Uri): String = "application/json"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    companion object {
        const val AUTHORITY = "com.pixel.intelligentsearch.test.backupfolder"
        const val ROOT_ID = "root"
    }
}
