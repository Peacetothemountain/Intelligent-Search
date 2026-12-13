package com.pixel.intelligentsearch.core.backup

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.core.data.FailingCommitContext
import com.pixel.intelligentsearch.core.data.IntelligentSearchDatabase
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.security.StrongBoxSecurityManager
import com.pixel.intelligentsearch.core.system.WidgetUpdater
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.io.IOException
import javax.crypto.KeyGenerator

/**
 * Backups made with a passkey set up (schema 2): one file opens with the passkey, or with the passphrase when one was
 * given, and with nothing else. The passkey is a fake with a fixed PRF output, as a password manager would give.
 */
@RunWith(RobolectricTestRunner::class)
class PasskeyBackupRoundTripTest {

    /** A password manager whose passkey gives [output] for any salt (enough to tell two passkeys apart). */
    private class FakePrf(val output: ByteArray, val credentialId: String = "cred-1") : PasskeyPrf {
        var created = 0
        var asked = 0
        var lastRequestedCredentials: List<String>? = null

        override suspend fun create(activity: Activity, userId: ByteArray, prfSalt: ByteArray): PasskeyPrfResult {
            created++
            return PasskeyPrfResult(credentialId, output.copyOf())
        }

        override suspend fun evaluate(activity: Activity, credentialIds: List<String>, prfSalt: ByteArray): PasskeyPrfResult {
            asked++
            lastRequestedCredentials = credentialIds
            if (credentialIds.isNotEmpty() && credentialId !in credentialIds) throw PasskeyException("not here")
            return PasskeyPrfResult(credentialId, output.copyOf())
        }
    }

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val activity: Activity by lazy { Robolectric.buildActivity(Activity::class.java).get() }
    private val wrapKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private lateinit var db: IntelligentSearchDatabase
    private lateinit var settingsManager: SettingsManager
    private lateinit var backupManager: BackupManager
    private lateinit var prf: FakePrf
    private lateinit var passkey: BackupPasskey
    private val file get() = File(context.cacheDir, "passkey-backup.json")
    private val uri get() = Uri.fromFile(file)

    @Before
    fun setUp() = runBlocking {
        context.getSharedPreferences("backup_passkey_state", Context.MODE_PRIVATE).edit().clear().commit()
        db = Room.inMemoryDatabaseBuilder(context, IntelligentSearchDatabase::class.java).allowMainThreadQueries().build()
        settingsManager = SettingsManager(context)
        backupManager = BackupManager(context, settingsManager, db.historyDao(), StrongBoxSecurityManager(context), WidgetUpdater { })
        backupManager.pbkdf2Iterations = BackupCryptoEngine.MIN_ACCEPTED_ITERATIONS
        prf = FakePrf(ByteArray(32) { 42 })
        passkey = BackupPasskey(context, { wrapKey }, prf)
        backupManager.backupPasskey = passkey
        passkey.create(activity)
        settingsManager.updateSetting(SettingsManager.HIDDEN_APPS, setOf("com.example.secret"))
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun hidden(): Set<String> = runBlocking { settingsManager.settingsFlow.first().hiddenApps }

    @Test
    fun aPasskeyBackupOpensWithThePasskeyAlone() = runBlocking {
        backupManager.exportToFile(uri, null).getOrThrow()
        assertFalse("not plaintext", file.readText().contains("com.example.secret"))
        val envelope = backupManager.inspectBackupEnvelope(uri).getOrThrow()
        assertEquals(BackupKeySlots.SCHEMA_VERSION, envelope.schemaVersion)
        assertNotNull(envelope.passkeySlot)
        assertNull(envelope.passphraseSlot)
        assertFalse(envelope.opensWithPassphrase)
        assertEquals("cred-1", envelope.passkeySlot?.credentialId)
        assertEquals(BackupPasskey.RP_ID, envelope.passkeySlot?.rpId)

        settingsManager.updateSetting(SettingsManager.HIDDEN_APPS, emptySet())
        // Restoring on another phone, which has never kept this passkey's key: the passkey is asked for.
        context.getSharedPreferences("backup_passkey_state", Context.MODE_PRIVATE).edit().clear().commit()
        val key = BackupPasskey(context, { wrapKey }, prf).unlock(activity, envelope.passkeySlot!!)
        assertEquals(1, prf.asked)
        backupManager.importWithPasskeyKey(uri, key).getOrThrow()
        assertEquals(setOf("com.example.secret"), hidden())

        // Typing a passphrase can't open it.
        val error = backupManager.importFromFile(uri, "correct horse battery").exceptionOrNull()?.message.orEmpty()
        assertTrue(error, error.contains("passkey"))
    }

    @Test
    fun thisPhonesOwnPasskeyRequiresLocalVerificationBeforeUsingCachedKey() = runBlocking {
        var localAuthChecks = 0
        val verifiedPasskey = BackupPasskey(
            context = context,
            wrapKey = { wrapKey },
            prf = prf,
            authenticateLocalUnlock = {
                localAuthChecks++
                BackupPasskey.LocalUnlockAuth.VERIFIED
            }
        )
        backupManager.backupPasskey = verifiedPasskey
        backupManager.exportToFile(uri, null).getOrThrow()
        val slot = backupManager.inspectBackupEnvelope(uri).getOrThrow().passkeySlot!!

        val key = verifiedPasskey.unlock(activity, slot)
        assertEquals("local biometric/screen-lock verification ran once", 1, localAuthChecks)
        assertEquals("cached key is used after local verification without PRF", 0, prf.asked)
        backupManager.importWithPasskeyKey(uri, key).getOrThrow()
        Unit
    }

    @Test
    fun cancellingLocalVerificationRefusesCachedPasskeyRestore() = runBlocking {
        val deniedPasskey = BackupPasskey(
            context = context,
            wrapKey = { wrapKey },
            prf = prf,
            authenticateLocalUnlock = { BackupPasskey.LocalUnlockAuth.DENIED }
        )
        backupManager.backupPasskey = deniedPasskey
        backupManager.exportToFile(uri, null).getOrThrow()
        val slot = backupManager.inspectBackupEnvelope(uri).getOrThrow().passkeySlot!!

        try {
            deniedPasskey.unlock(activity, slot)
            fail("Expected PasskeyException when local verification is denied")
        } catch (e: PasskeyException) {
            assertTrue(e.cancelled)
        }
        assertEquals("must not fall through to PRF when user cancelled", 0, prf.asked)
    }

    @Test
    fun withoutScreenLockLocalCachedUnlockFallsBackToPrfUserVerification() = runBlocking {
        // Without a screen lock (KeyguardManager.isDeviceSecure == false),
        // unlock must NOT silently decrypt an unauthenticated local wrap key; it requires PRF evaluation.
        shadowOf(context.getSystemService(KeyguardManager::class.java)).setIsDeviceSecure(false)
        backupManager.exportToFile(uri, null).getOrThrow()
        val slot = backupManager.inspectBackupEnvelope(uri).getOrThrow().passkeySlot!!

        val key = passkey.unlock(activity, slot)
        assertEquals("falls back to Credential Manager PRF user verification", 1, prf.asked)
        backupManager.importWithPasskeyKey(uri, key).getOrThrow()
        Unit
    }

    @Test
    fun linkExistingLinksSyncedPasskeyWithoutCreatingDuplicate() = runBlocking {
        passkey.forget()
        assertFalse(passkey.isSetUp)
        val createdBefore = prf.created

        passkey.linkExisting(activity)
        assertTrue(passkey.isSetUp)
        assertEquals("linkExisting never creates a new passkey", createdBefore, prf.created)
        assertEquals(1, prf.asked)
        assertEquals(emptyList<String>(), prf.lastRequestedCredentials)

        // Linked passkey immediately protects exports and restores cleanly.
        backupManager.exportToFile(uri, null).getOrThrow()
        val envelope = backupManager.inspectBackupEnvelope(uri).getOrThrow()
        assertEquals("cred-1", envelope.passkeySlot?.credentialId)
    }

    @Test
    fun keepFailsClosedAndRollsBackWhenCommitFails() = runBlocking {
        val failingContext = FailingCommitContext(context)
        failingContext.getSharedPreferences("backup_passkey_state", Context.MODE_PRIVATE).edit().clear().commit()
        var forgotWrapKeyCount = 0
        val failingPasskey = BackupPasskey(
            context = failingContext,
            wrapKey = { wrapKey },
            prf = prf,
            forgetWrapKey = { forgotWrapKeyCount++ }
        )

        failingContext.failCommits = true
        try {
            failingPasskey.create(activity)
            fail("Expected PasskeyException when SharedPreferences.commit() fails")
        } catch (e: PasskeyException) {
            assertTrue("Cause should be IOException, was ${e.cause}", e.cause is IOException)
        }
        assertFalse("In-memory passkey state must be rolled back on failed commit", failingPasskey.isSetUp)
        assertTrue("Newly-created wrap key must be cleaned up on failed commit", forgotWrapKeyCount >= 2)
    }

    @Test
    fun anotherPasskeyCannotOpenIt() = runBlocking {
        backupManager.exportToFile(uri, null).getOrThrow()
        val wrongKey = BackupKeySlots.passkeyKek(ByteArray(32) { 1 })
        assertEquals("That passkey doesn't open this backup.", backupManager.importWithPasskeyKey(uri, wrongKey).exceptionOrNull()?.message)
    }

    @Test
    fun withAPassphraseTooEitherOpensIt() = runBlocking {
        backupManager.exportToFile(uri, "correct horse battery").getOrThrow()
        val envelope = backupManager.inspectBackupEnvelope(uri).getOrThrow()
        assertNotNull(envelope.passkeySlot)
        assertNotNull(envelope.passphraseSlot)
        assertTrue(envelope.opensWithPassphrase)

        val wrong = backupManager.importFromFile(uri, "wrong passphrase").exceptionOrNull()?.message.orEmpty()
        assertTrue(wrong, wrong.contains("Incorrect passphrase"))

        settingsManager.updateSetting(SettingsManager.HIDDEN_APPS, emptySet())
        backupManager.importFromFile(uri, "correct horse battery").getOrThrow()
        assertEquals(setOf("com.example.secret"), hidden())
    }

    @Test
    fun automaticBackupsUseThePasskeyWithoutAPassphrase() = runBlocking {
        backupManager.exportAutomatic(uri, null).getOrThrow()
        val envelope = backupManager.inspectBackupEnvelope(uri).getOrThrow()
        assertNotNull(envelope.passkeySlot)
        assertNull(envelope.passphraseSlot)
    }

    @Test
    fun forgettingThePasskeyGoesBackToPassphraseBackups() = runBlocking {
        passkey.forget()
        backupManager.exportToFile(uri, "correct horse battery").getOrThrow()
        val envelope = backupManager.inspectBackupEnvelope(uri).getOrThrow()
        assertEquals("a schema 3 passphrase file without key slots", BackupCryptoEngine.SCHEMA_VERSION_V3, envelope.schemaVersion)
        assertTrue(envelope.keySlots.isEmpty())
        assertNotNull(envelope.kdf)
    }

    @Test
    fun schemaThreeMultiSlotRejectsHeaderTamperingAndStrippedSlots() = runBlocking {
        backupManager.exportToFile(uri, "correct horse battery").getOrThrow()
        val originalJson = file.readText()
        val passkeyKek = BackupKeySlots.passkeyKek(ByteArray(32) { 42 })

        fun assertTamperedFails(label: String, mutate: (JSONObject) -> Unit) {
            val mutated = JSONObject(originalJson)
            mutate(mutated)
            file.writeText(mutated.toString(2))
            val passkeyResult = runBlocking { backupManager.importWithPasskeyKey(uri, passkeyKek) }
            assertTrue("$label must fail passkey decrypt", passkeyResult.isFailure)
            val passResult = runBlocking { backupManager.importFromFile(uri, "correct horse battery") }
            assertTrue("$label must fail passphrase decrypt", passResult.isFailure)
        }

        assertTamperedFails("hardwareChip") { it.put("hardwareChip", "Spoofed Titan M99") }
        assertTamperedFails("deviceModel") { it.put("deviceModel", "Spoofed Pixel 99") }
        assertTamperedFails("timestampMs") { it.put("timestampMs", it.getLong("timestampMs") + 1_000L) }
        assertTamperedFails("schemaVersion downgrade to 2") { it.put("schemaVersion", 2) }
        assertTamperedFails("passphrase slot kdf.iterations") { root ->
            val slots = root.getJSONArray("keySlots")
            for (i in 0 until slots.length()) {
                val slot = slots.getJSONObject(i)
                if (slot.getString("type") == KeySlot.TYPE_PASSPHRASE) {
                    val kdf = slot.getJSONObject("kdf")
                    kdf.put("iterations", kdf.getInt("iterations") + 1_000)
                }
            }
        }

        // Stripping the passphrase slot must cause passkey decryption to fail GCM authentication.
        val withoutPassphrase = JSONObject(originalJson).apply {
            val slots = getJSONArray("keySlots")
            val kept = JSONArray()
            for (i in 0 until slots.length()) {
                val slot = slots.getJSONObject(i)
                if (slot.getString("type") == KeySlot.TYPE_PASSKEY) kept.put(slot)
            }
            put("keySlots", kept)
        }
        file.writeText(withoutPassphrase.toString(2))
        assertTrue("stripping passphrase slot must fail passkey decrypt", backupManager.importWithPasskeyKey(uri, passkeyKek).isFailure)

        // Stripping the passkey slot must cause passphrase decryption to fail GCM authentication.
        val withoutPasskey = JSONObject(originalJson).apply {
            val slots = getJSONArray("keySlots")
            val kept = JSONArray()
            for (i in 0 until slots.length()) {
                val slot = slots.getJSONObject(i)
                if (slot.getString("type") == KeySlot.TYPE_PASSPHRASE) kept.put(slot)
            }
            put("keySlots", kept)
        }
        file.writeText(withoutPasskey.toString(2))
        assertTrue("stripping passkey slot must fail passphrase decrypt", backupManager.importFromFile(uri, "correct horse battery").isFailure)

        // Reordering keySlots without changing values must still decrypt cleanly (canonical sorted descriptors).
        val reordered = JSONObject(originalJson).apply {
            val slots = getJSONArray("keySlots")
            val reversed = JSONArray()
            for (i in slots.length() - 1 downTo 0) reversed.put(slots.getJSONObject(i))
            put("keySlots", reversed)
        }
        file.writeText(reordered.toString(2))
        settingsManager.updateSetting(SettingsManager.HIDDEN_APPS, emptySet())
        backupManager.importWithPasskeyKey(uri, passkeyKek).getOrThrow()
        assertEquals(setOf("com.example.secret"), hidden())
        settingsManager.updateSetting(SettingsManager.HIDDEN_APPS, emptySet())
        backupManager.importFromFile(uri, "correct horse battery").getOrThrow()
        assertEquals(setOf("com.example.secret"), hidden())
    }

    @Test
    fun legacySchemaTwoKeySlotBackupStillRestores() = runBlocking {
        val contentKey = BackupKeySlots.newContentKey()
        val passkeyKek = BackupKeySlots.passkeyKek(ByteArray(32) { 42 })
        val salt = BackupCryptoEngine.generateRandomSalt()
        val passphraseKek = BackupCryptoEngine.deriveKeyFromPassphrase("correct horse battery".toCharArray(), salt, 10_000)

        val (pkIv, pkWrapped) = BackupKeySlots.wrap(contentKey, passkeyKek, KeySlot.TYPE_PASSKEY)
        val (pwIv, pwWrapped) = BackupKeySlots.wrap(contentKey, passphraseKek, KeySlot.TYPE_PASSPHRASE)
        val payloadJson = JSONObject()
            .put("schemaVersion", 2)
            .put("exportTimestampMs", 1_700_000_000_000L)
            .put("appVersionCode", 147)
            .put("preferencesMap", JSONObject())
            .put("customBangsJson", "[]")
            .put("searchHistory", JSONArray())
            .put("hiddenApps", JSONArray(listOf("com.example.v2legacy")))
            .put("sharedPreferencesJson", "{}")
            .toString()
        val payloadIv = BackupCryptoEngine.generateRandomIv()
        val v2Aad = "INTELLIGENT_SEARCH_ENCRYPTED_BACKUP|2".toByteArray(Charsets.UTF_8)
        val cipherBytes = BackupCryptoEngine.encryptPayload(
            payloadJson,
            javax.crypto.spec.SecretKeySpec(contentKey, "AES"),
            payloadIv,
            v2Aad
        )

        val v2Envelope = JSONObject()
            .put("format", "INTELLIGENT_SEARCH_ENCRYPTED_BACKUP")
            .put("schemaVersion", 2)
            .put("timestampMs", 1_700_000_000_000L)
            .put("isHardwareBacked", false)
            .put("hardwareChip", "Legacy TEE")
            .put("deviceModel", "Legacy Pixel")
            .put("cipher", JSONObject().put("ivBase64", BackupCryptoEngine.encodeBase64(payloadIv)))
            .put("encryptedPayloadBase64", BackupCryptoEngine.encodeBase64(cipherBytes))
            .put("payloadSha256", BackupCryptoEngine.calculateSha256(cipherBytes))
            .put(
                "keySlots",
                JSONArray()
                    .put(
                        JSONObject()
                            .put("type", KeySlot.TYPE_PASSKEY)
                            .put("wrapIvBase64", BackupCryptoEngine.encodeBase64(pkIv))
                            .put("wrappedKeyBase64", BackupCryptoEngine.encodeBase64(pkWrapped))
                            .put("credentialId", "cred-1")
                            .put("rpId", BackupPasskey.RP_ID)
                            .put("prfSaltBase64", BackupCryptoEngine.encodeBase64(ByteArray(32) { 9 }))
                    )
                    .put(
                        JSONObject()
                            .put("type", KeySlot.TYPE_PASSPHRASE)
                            .put("wrapIvBase64", BackupCryptoEngine.encodeBase64(pwIv))
                            .put("wrappedKeyBase64", BackupCryptoEngine.encodeBase64(pwWrapped))
                            .put(
                                "kdf",
                                JSONObject()
                                    .put("iterations", 10_000)
                                    .put("saltBase64", BackupCryptoEngine.encodeBase64(salt))
                            )
                    )
            )
        file.writeText(v2Envelope.toString(2))

        settingsManager.updateSetting(SettingsManager.HIDDEN_APPS, emptySet())
        backupManager.importWithPasskeyKey(uri, passkeyKek).getOrThrow()
        assertEquals(setOf("com.example.v2legacy"), hidden())

        settingsManager.updateSetting(SettingsManager.HIDDEN_APPS, emptySet())
        backupManager.importFromFile(uri, "correct horse battery").getOrThrow()
        assertEquals(setOf("com.example.v2legacy"), hidden())
    }
}
