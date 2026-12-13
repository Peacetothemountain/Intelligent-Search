package com.pixel.intelligentsearch.core.backup

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.core.data.IntelligentSearchDatabase
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.security.HardwareSecurityDetector
import com.pixel.intelligentsearch.core.security.StrongBoxSecurityManager
import com.pixel.intelligentsearch.core.system.WidgetUpdater
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowBuild
import java.io.File
import java.io.IOException

/**
 * The security hardware a passphrase or automatic backup names in its header, which the restore dialog shows: where
 * this phone keeps its keys, never a separate security chip it doesn't use. (The test phones have no StrongBox.)
 */
@RunWith(RobolectricTestRunner::class)
class BackupEnvelopeHeaderTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val db = Room.inMemoryDatabaseBuilder(context, IntelligentSearchDatabase::class.java).allowMainThreadQueries().build()
    private val settingsManager = SettingsManager(context)
    private val backupManager = BackupManager(
        context, settingsManager, db.historyDao(), StrongBoxSecurityManager(context), WidgetUpdater { }
    )
    private val file = File(context.cacheDir, "backup.json")

    @After
    fun closeDatabase() = db.close()

    /** The chip named by a backup made with the passphrase on the Backup page. */
    private suspend fun passphraseBackupChip(): String {
        backupManager.exportToFile(Uri.fromFile(file), "long passphrase 1").getOrThrow()
        return backupManager.inspectBackupEnvelope(Uri.fromFile(file)).getOrThrow().hardwareChip.orEmpty()
    }

    /** The chip named by an automatic backup, made with the key saved from the passphrase. */
    private suspend fun automaticBackupChip(): String {
        val salt = BackupCryptoEngine.generateRandomSalt()
        val key = BackupCryptoEngine.deriveKeyFromPassphrase("long passphrase 1".toCharArray(), salt)
        backupManager.exportWithDerivedKey(Uri.fromFile(file), key, salt).getOrThrow()
        return backupManager.inspectBackupEnvelope(Uri.fromFile(file)).getOrThrow().hardwareChip.orEmpty()
    }

    @Test
    fun aQualcommPhoneWithoutStrongBoxNamesItsTee() = runBlocking {
        ShadowBuild.setManufacturer("Example")
        ShadowBuild.setSystemOnChipManufacturer("QTI")
        ShadowBuild.setSystemOnChipModel("SM8650")
        val info = HardwareSecurityDetector.detect(context)

        for (chip in listOf(passphraseBackupChip(), automaticBackupChip())) {
            assertEquals(info.keyHolderName, chip)
            assertEquals("Qualcomm Secure Execution Environment (QTEE)", chip)
            assertFalse(chip, chip.contains("SPU"))
        }
    }

    @Test
    fun aOnePlusPhoneWithoutStrongBoxNamesItsTee() = runBlocking {
        ShadowBuild.setManufacturer("OnePlus")
        ShadowBuild.setBrand("OnePlus")
        val info = HardwareSecurityDetector.detect(context)

        for (chip in listOf(passphraseBackupChip(), automaticBackupChip())) {
            assertEquals(info.keyHolderName, chip)
            assertFalse(chip, chip.contains("StrongBox"))
            assertFalse(chip, chip.contains("Security Element"))
        }
    }

    @Test
    fun schemaThreePassphraseBackupRejectsTamperedHeaderMetadata() = runBlocking {
        settingsManager.updateSetting(SettingsManager.BACKGROUND_BLUR, 42)
        backupManager.exportToFile(Uri.fromFile(file), "long passphrase 1").getOrThrow()
        val envelope = backupManager.inspectBackupEnvelope(Uri.fromFile(file)).getOrThrow()
        assertEquals(BackupCryptoEngine.SCHEMA_VERSION_V3, envelope.schemaVersion)

        val originalJson = file.readText()
        settingsManager.updateSetting(SettingsManager.BACKGROUND_BLUR, 99)

        fun assertTamperedFails(label: String, mutate: (JSONObject) -> Unit) {
            val mutated = JSONObject(originalJson)
            mutate(mutated)
            file.writeText(mutated.toString(2))
            val result = runBlocking { backupManager.importFromFile(Uri.fromFile(file), "long passphrase 1") }
            assertTrue("$label tampering must fail GCM authentication", result.isFailure)
        }

        assertTamperedFails("hardwareChip") { it.put("hardwareChip", "Spoofed StrongBox") }
        assertTamperedFails("deviceModel") { it.put("deviceModel", "Spoofed Device") }
        assertTamperedFails("timestampMs") { it.put("timestampMs", it.getLong("timestampMs") + 5_000L) }
        assertTamperedFails("missing timestampMs") { it.remove("timestampMs") }
        assertTamperedFails("kdf.iterations") { it.getJSONObject("kdf").put("iterations", 10_000) }
        assertTamperedFails("schemaVersion downgrade to 1") { it.put("schemaVersion", 1) }
        assertTamperedFails("schemaVersion downgrade to 2") { it.put("schemaVersion", 2) }

        // Compact JSON reformatting without modifying header field values still authenticates and restores.
        file.writeText(JSONObject(originalJson).toString())
        backupManager.importFromFile(Uri.fromFile(file), "long passphrase 1").getOrThrow()
        assertEquals(42, settingsManager[SettingsManager.BACKGROUND_BLUR])
    }

    @Test
    fun legacySchemaOneAndTwoPassphraseBackupsStillRestore() = runBlocking {
        for (version in listOf(1, 2)) {
            val salt = BackupCryptoEngine.generateRandomSalt()
            val iv = BackupCryptoEngine.generateRandomIv()
            val key = BackupCryptoEngine.deriveKeyFromPassphrase("long passphrase 1".toCharArray(), salt, 10_000)
            val payload = JSONObject()
                .put("schemaVersion", version)
                .put("exportTimestampMs", 1_700_000_000_000L)
                .put("appVersionCode", 120)
                .put("preferencesMap", JSONObject().put("backgroundBlur", (20 + version).toString()))
                .put("customBangsJson", "[]")
            val cipherBytes = BackupCryptoEngine.encryptPayload(payload.toString(), key, iv)
            val envelope = JSONObject()
                .put("format", "INTELLIGENT_SEARCH_ENCRYPTED_BACKUP")
                .put("schemaVersion", version)
                .put("isHardwareBacked", false)
                .put("kdf", JSONObject().put("iterations", 10_000).put("saltBase64", BackupCryptoEngine.encodeBase64(salt)))
                .put("cipher", JSONObject().put("ivBase64", BackupCryptoEngine.encodeBase64(iv)))
                .put("encryptedPayloadBase64", BackupCryptoEngine.encodeBase64(cipherBytes))
                .put("payloadSha256", BackupCryptoEngine.calculateSha256(cipherBytes))
            file.writeText(envelope.toString())

            settingsManager.updateSetting(SettingsManager.BACKGROUND_BLUR, 80)
            backupManager.importFromFile(Uri.fromFile(file), "long passphrase 1").getOrThrow()
            assertEquals("schema $version backup should still restore", 20 + version, settingsManager[SettingsManager.BACKGROUND_BLUR])
        }
    }

    @Test
    fun writeEnvelopeTruncatesWModeAndFailsClosedWhenTruncationFails() = runBlocking {
        val provider = Robolectric.setupContentProvider(
            NonTruncatingModeBackupProvider::class.java,
            NonTruncatingModeBackupProvider.AUTHORITY
        )
        val contentUri = Uri.parse("content://${NonTruncatingModeBackupProvider.AUTHORITY}/backup.json")
        val backing = provider.backingFile

        // Non-truncating "w" mode that can truncate must shrink a larger pre-existing file cleanly.
        backing.writeText("Z".repeat(32_768))
        backupManager.exportToFile(contentUri, "long passphrase 1").getOrThrow()
        assertTrue("file should be truncated below stale size", backing.length() < 32_768L)
        assertFalse("no trailing stale bytes", backing.readText().endsWith("ZZZZ"))
        backupManager.importFromFile(contentUri, "long passphrase 1").getOrThrow()

        // Non-truncating "w" mode whose channel fails to truncate must fail closed instead of returning success.
        val defaultTruncator = backupManager.channelTruncator
        try {
            backing.writeText("Z".repeat(32_768))
            backupManager.channelTruncator = { _, _ -> throw IOException("ESPIPE: illegal seek") }
            val throwResult = backupManager.exportToFile(contentUri, "long passphrase 1")
            assertTrue("non-truncating w failure must fail closed", throwResult.isFailure)
            assertTrue("failure cause must be IOException", throwResult.exceptionOrNull()?.cause is IOException)

            // Even if truncate silently no-ops leaving stale bytes behind, size verification must fail closed.
            backing.writeText("Z".repeat(32_768))
            backupManager.channelTruncator = { _, _ -> }
            val mismatchResult = backupManager.exportToFile(contentUri, "long passphrase 1")
            assertTrue("trailing bytes after no-op truncate must fail closed", mismatchResult.isFailure)
            assertTrue("mismatch cause must be IOException", mismatchResult.exceptionOrNull()?.cause is IOException)

            // A truncating mode ("rwt") still succeeds when channelTruncator throws (as on cloud SAF pipes).
            backupManager.channelTruncator = { _, _ -> throw IOException("ESPIPE") }
            backupManager.exportToFile(Uri.fromFile(file), "long passphrase 1").getOrThrow()
        } finally {
            backupManager.channelTruncator = defaultTruncator
        }
        Unit
    }
}

/**
 * Test ContentProvider that rejects truncating modes ("rwt", "wt") and only accepts non-truncating "w" (plus "r" for reads),
 * mirroring SAF providers that force fallback to mode "w".
 */
class NonTruncatingModeBackupProvider : ContentProvider() {
    lateinit var backingFile: File
        private set

    override fun onCreate(): Boolean {
        backingFile = File(context!!.cacheDir, "non-truncating-provider-backup.json")
        return true
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode == "r") {
            return ParcelFileDescriptor.open(backingFile, ParcelFileDescriptor.MODE_READ_ONLY)
        }
        if ('t' in mode) {
            throw IllegalArgumentException("Truncating mode not supported: $mode")
        }
        return ParcelFileDescriptor.open(backingFile, ParcelFileDescriptor.MODE_WRITE_ONLY)
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String = "application/json"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    companion object {
        const val AUTHORITY = "com.pixel.intelligentsearch.test.nontruncatingbackup"
    }
}
