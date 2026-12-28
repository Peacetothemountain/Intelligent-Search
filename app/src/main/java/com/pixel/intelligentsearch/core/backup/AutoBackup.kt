package com.pixel.intelligentsearch.core.backup

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import androidx.core.content.edit
import com.pixel.intelligentsearch.AppJob
import com.pixel.intelligentsearch.core.security.MemorySanitizer
import com.pixel.intelligentsearch.di.appEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Weekly automatic backups into a folder the user picked, encrypted so a backup restores on any phone (a backup tied
 * to this phone's hardware key would be lost with the phone): with the backup passkey when one is set up
 * ([BackupPasskey]), and with a passphrase they chose once when they gave one. Either opens the file.
 *
 * The passphrase itself is never stored. The key derived from it is kept wrapped by a non-exportable key in this
 * phone's Keystore, so the weekly job can encrypt without asking; restoring still needs the passphrase or passkey.
 * All of this lives in its own preferences file, which backups never include.
 */
class AutoBackup internal constructor(
    private val context: Context,
    /** Whether a backup passkey is set up, so backups can be made with it alone. */
    private val hasPasskey: () -> Boolean = { BackupPasskey(context).isSetUp },
    /** Deletes the Keystore key below, once nothing is wrapped with it any more. */
    private val forgetWrapKey: () -> Unit = {},
    /** The Keystore key the derived key is wrapped with; tests pass a software key. */
    private val wrapKey: () -> SecretKey
) {

    private var wrapKeyForSlot: ((Int) -> SecretKey)? = null
    private var forgetWrapKeyForSlot: ((Int) -> Unit)? = null

    // Never replaced silently: a new key could not unwrap the stored one, and the job reports that instead.
    constructor(context: Context) : this(
        context,
        forgetWrapKey = { context.appEntryPoint.strongBoxSecurityManager().deleteKey(WRAP_KEY_ALIAS) },
        wrapKey = { context.appEntryPoint.strongBoxSecurityManager().getOrCreateSymmetricKey(WRAP_KEY_ALIAS, purgeIfUnrecoverable = false).first }
    ) {
        wrapKeyForSlot = { slot ->
            context.appEntryPoint.strongBoxSecurityManager().getOrCreateSymmetricKey(wrapAlias(slot), purgeIfUnrecoverable = false).first
        }
        forgetWrapKeyForSlot = { slot ->
            context.appEntryPoint.strongBoxSecurityManager().deleteKey(wrapAlias(slot))
        }
    }

    private val state = context.getSharedPreferences(STATE_FILE, Context.MODE_PRIVATE)

    /** Test seam allowing non-KDF-benchmark unit tests to lower PBKDF2 iterations within the valid >=10,000 floor. */
    @androidx.annotation.VisibleForTesting
    internal var pbkdf2Iterations: Int = BackupCryptoEngine.PBKDF2_ITERATIONS

    val isEnabled: Boolean
        get() = state.getBoolean(KEY_ENABLED, false) && folderUri != null && (state.contains(KEY_WRAPPED) || hasPasskey())

    /** Whether the backups also open with the passphrase given when this was turned on. */
    val usesPassphrase: Boolean get() = state.contains(KEY_WRAPPED)
    val folderUri: Uri? get() = state.getString(KEY_FOLDER, null)?.let(Uri::parse)
    val lastSuccessMs: Long get() = state.getLong(KEY_LAST_SUCCESS, 0L)
    /**
     * A short reason the last run failed, or [PASSPHRASE_ONLY] or [PASSKEY_ONLY] after one that was made for one of the
     * user's two keys alone; null when it succeeded in full (or never ran).
     */
    val lastFailure: String? get() = state.getString(KEY_LAST_FAILURE, null)

    /** Name of the chosen folder as the user knows it, e.g. "Backups". */
    fun folderName(): String? = folderUri?.let { uri ->
        runCatching {
            val doc = DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))
            context.contentResolver.query(doc, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast(':')
    }

    /**
     * Turns automatic backups on: keeps access to [folder], derives the key from [passphrase] (which is wiped
     * here), stores it wrapped by the Keystore and schedules the weekly job. Returns false if the key could not
     * be protected or the wrap metadata could not be durably committed, in which case nothing is changed.
     */
    @SuppressLint("UseKtx", "ApplySharedPref") // Must inspect synchronous commit() result to fail closed on write failure.
    fun enable(folder: Uri, passphrase: CharArray, rekeying: Boolean = false): Boolean {
        // A backup no one can restore is worse than none: an empty or short passphrase is refused here, whatever the UI did.
        if (passphrase.size < MIN_PASSPHRASE_LENGTH) {
            MemorySanitizer.wipe(passphrase)
            return false
        }
        val salt = BackupCryptoEngine.generateRandomSalt()
        val derived = try {
            BackupCryptoEngine.deriveKeyFromPassphrase(passphrase, salt, pbkdf2Iterations)
        } finally {
            MemorySanitizer.wipe(passphrase)
        }
        val raw = derived.encoded
        return try {
            synchronized(configLock) {
                val hadWrapped = state.contains(KEY_WRAPPED)
                val previousSlot = state.getInt(KEY_WRAP_SLOT, 0)
                val previousFolder = folderUri
                val usesTwoAliases = wrapKeyForSlot != null && forgetWrapKeyForSlot != null
                val targetSlot = if (hadWrapped && usesTwoAliases) 1 - previousSlot else previousSlot
                // Only clear an inactive alias: never delete the active wrap key while stored metadata still depends on it.
                forgetSlot(targetSlot, allowLegacyDelete = !hadWrapped)
                val wrapped = try {
                    try {
                        wrap(raw, targetSlot)
                    } catch (e: Exception) {
                        if (!isPermanentKeystoreFailure(e)) throw e
                        // Retry on the inactive staged slot only; keep the previous active alias intact until commit succeeds.
                        forgetSlot(targetSlot, allowLegacyDelete = !hadWrapped)
                        wrap(raw, targetSlot)
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Could not protect the automatic backup key: ${e.javaClass.simpleName}")
                    return false
                }
                val tookPermission = runCatching {
                    context.contentResolver.takePersistableUriPermission(
                        folder,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    )
                    true
                }.getOrDefault(false)
                if (!tookPermission && !hasPersistedFolderGrant(folder)) {
                    Log.w(TAG, "Could not keep persisted access to the backup folder")
                    if (!hadWrapped || targetSlot != previousSlot) forgetSlot(targetSlot, allowLegacyDelete = !hadWrapped)
                    return false
                }
                val prevSnapshot = captureConfigSnapshot()
                val editor = state.edit()
                    .putBoolean(KEY_ENABLED, true)
                    .putString(KEY_FOLDER, folder.toString())
                    .putString(KEY_SALT, BackupCryptoEngine.encodeBase64(salt))
                    .putString(KEY_WRAPPED, BackupCryptoEngine.encodeBase64(wrapped.second))
                    .putString(KEY_WRAP_IV, BackupCryptoEngine.encodeBase64(wrapped.first))
                    .putInt(KEY_WRAP_SLOT, targetSlot)
                // A new passphrase mends only its own key: a lost folder or an unreadable passkey is still to be told.
                if (!rekeying || lastFailure == PASSKEY_ONLY) editor.remove(KEY_LAST_FAILURE)
                if (!editor.commit()) {
                    Log.w(TAG, "Could not commit automatic backup wrap metadata")
                    // SharedPreferencesImpl mutates its in-memory map before disk write fails; roll memory back
                    // so AutoBackup.isEnabled never reports "On" backed by a deleted Keystore key.
                    restoreConfigSnapshot(prevSnapshot)
                    if (!hadWrapped || targetSlot != previousSlot) forgetSlot(targetSlot, allowLegacyDelete = !hadWrapped)
                    if (tookPermission && previousFolder != folder) releaseFolderPermission(folder)
                    return false
                }
                if (hadWrapped && targetSlot != previousSlot && !operationLock.isLocked) {
                    forgetSlot(previousSlot, allowLegacyDelete = true)
                }
                configGeneration.incrementAndGet()
                schedule(context)
                true
            }
        } finally {
            MemorySanitizer.wipe(raw)
        }
    }

    /**
     * Turns automatic backups on with the backup passkey alone: keeps access to [folder] and schedules the weekly job.
     * Returns false, changing nothing, when no passkey is set up or the configuration could not be durably committed.
     */
    @SuppressLint("UseKtx", "ApplySharedPref") // Must inspect synchronous commit() result to fail closed on write failure.
    fun enableWithPasskey(folder: Uri): Boolean {
        if (!hasPasskey()) return false
        return synchronized(configLock) {
            if (!hasPasskey()) return false
            val previousFolder = folderUri
            val tookPermission = runCatching {
                context.contentResolver.takePersistableUriPermission(
                    folder,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
                true
            }.getOrDefault(false)
            if (!tookPermission && !hasPersistedFolderGrant(folder)) {
                Log.w(TAG, "Could not keep persisted access to the backup folder")
                return false
            }
            val prevSnapshot = captureConfigSnapshot()
            val committed = state.edit()
                .putBoolean(KEY_ENABLED, true)
                .putString(KEY_FOLDER, folder.toString())
                .remove(KEY_SALT)
                .remove(KEY_WRAPPED)
                .remove(KEY_WRAP_IV)
                .remove(KEY_WRAP_SLOT)
                .remove(KEY_LAST_FAILURE)
                .commit()
            if (!committed) {
                Log.w(TAG, "Could not commit passkey automatic backup configuration")
                restoreConfigSnapshot(prevSnapshot)
                if (tookPermission && previousFolder != folder) releaseFolderPermission(folder)
                return false
            }
            configGeneration.incrementAndGet()
            if (!operationLock.isLocked) {
                forgetSlot(0, allowLegacyDelete = true)
                forgetSlot(1, allowLegacyDelete = true)
            }
            schedule(context)
            true
        }
    }

    private data class ConfigSnapshot(
        val hadEnabled: Boolean,
        val enabled: Boolean,
        val folder: String?,
        val salt: String?,
        val wrapped: String?,
        val wrapIv: String?,
        val hadWrapSlot: Boolean,
        val wrapSlot: Int,
        val lastFailure: String?
    )

    private fun captureConfigSnapshot(): ConfigSnapshot = ConfigSnapshot(
        hadEnabled = state.contains(KEY_ENABLED),
        enabled = state.getBoolean(KEY_ENABLED, false),
        folder = state.getString(KEY_FOLDER, null),
        salt = state.getString(KEY_SALT, null),
        wrapped = state.getString(KEY_WRAPPED, null),
        wrapIv = state.getString(KEY_WRAP_IV, null),
        hadWrapSlot = state.contains(KEY_WRAP_SLOT),
        wrapSlot = state.getInt(KEY_WRAP_SLOT, 0),
        lastFailure = state.getString(KEY_LAST_FAILURE, null)
    )

    private fun restoreConfigSnapshot(snapshot: ConfigSnapshot) {
        state.edit {
            if (snapshot.hadEnabled) putBoolean(KEY_ENABLED, snapshot.enabled) else remove(KEY_ENABLED)
            if (snapshot.folder != null) putString(KEY_FOLDER, snapshot.folder) else remove(KEY_FOLDER)
            if (snapshot.salt != null) putString(KEY_SALT, snapshot.salt) else remove(KEY_SALT)
            if (snapshot.wrapped != null) putString(KEY_WRAPPED, snapshot.wrapped) else remove(KEY_WRAPPED)
            if (snapshot.wrapIv != null) putString(KEY_WRAP_IV, snapshot.wrapIv) else remove(KEY_WRAP_IV)
            if (snapshot.hadWrapSlot) putInt(KEY_WRAP_SLOT, snapshot.wrapSlot) else remove(KEY_WRAP_SLOT)
            if (snapshot.lastFailure != null) putString(KEY_LAST_FAILURE, snapshot.lastFailure) else remove(KEY_LAST_FAILURE)
        }
    }

    /** Turns automatic backups off and forgets the key and folder access. Backups already written stay. */
    fun disable() {
        val disableGen = synchronized(configLock) {
            val gen = configGeneration.incrementAndGet()
            AppJob.AUTO_BACKUP.cancel(context)
            state.edit { putBoolean(KEY_ENABLED, false) }
            gen
        }
        // Fast uncontended path avoids runBlocking completely on all threads.
        if (operationLock.tryLock()) {
            try {
                performDisableLocked(disableGen)
            } finally {
                operationLock.unlock()
            }
            return
        }
        // Contended with an in-flight runOnce(): enabled is already false and the job is cancelled; finish cleanup
        // off the Main Thread once runOnce() releases operationLock, aborting if a newer enable*() superseded it.
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            lastDisableJob = disableScope.launch {
                operationLock.withLock { performDisableLocked(disableGen) }
            }
        } else {
            runBlocking {
                operationLock.withLock { performDisableLocked(disableGen) }
            }
        }
    }

    /** Suspend variant of [disable] for coroutine callers. */
    suspend fun disableAsync() = withContext(Dispatchers.IO) {
        val disableGen = synchronized(configLock) {
            val gen = configGeneration.incrementAndGet()
            AppJob.AUTO_BACKUP.cancel(context)
            state.edit { putBoolean(KEY_ENABLED, false) }
            gen
        }
        operationLock.withLock {
            performDisableLocked(disableGen)
        }
    }

    private fun releaseFolderPermission(uri: Uri) {
        val settings = context.getSharedPreferences(com.pixel.intelligentsearch.core.data.SettingsManager.PREFS_NAME, Context.MODE_PRIVATE)
        val stillSearched = uri.toString() in com.pixel.intelligentsearch.core.data.UserGrantedFiles.folderUris(settings)
        val release = if (stillSearched) Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        else Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { context.contentResolver.releasePersistableUriPermission(uri, release) }
    }

    @SuppressLint("UseKtx", "ApplySharedPref")
    private fun performDisableLocked(expectedGen: Long) {
        synchronized(configLock) {
            if (configGeneration.get() != expectedGen) return
            AppJob.AUTO_BACKUP.cancel(context)
            folderUri?.let(::releaseFolderPermission)
            state.edit().clear().commit()
            // Nothing is wrapped with the Keystore key any more. A key that exists but can no longer be loaded is never
            // replaced while it protects something, so left in place it made turning backups on again fail for good.
            forgetSlot(0, allowLegacyDelete = true)
            forgetSlot(1, allowLegacyDelete = true)
        }
    }

    /**
     * Writes one backup now and removes the oldest beyond [KEEP]. Runs on the IO dispatcher, since the Keystore and
     * the folder's provider can both block. A file that isn't written in full is deleted again, and a cancelled run
     * is passed on to the caller rather than recorded as a failure.
     */
    suspend fun runOnce(backupManager: BackupManager): Result<Unit> = withContext(Dispatchers.IO) {
        operationLock.withLock {
            val (runGen, folder, passphraseMaterial) = synchronized(configLock) {
                val gen = configGeneration.get()
                val uri = folderUri
                val salt = runCatching { state.getString(KEY_SALT, null)?.let(BackupCryptoEngine::decodeBase64) }.getOrNull()
                val wrapped = runCatching { state.getString(KEY_WRAPPED, null)?.let(BackupCryptoEngine::decodeBase64) }.getOrNull()
                val iv = runCatching { state.getString(KEY_WRAP_IV, null)?.let(BackupCryptoEngine::decodeBase64) }.getOrNull()
                val slot = state.getInt(KEY_WRAP_SLOT, 0)
                Triple(
                    gen,
                    uri,
                    if (salt != null && wrapped != null && iv != null) Pair(Triple(salt, wrapped, iv), slot) else null
                )
            }
            if (folder == null) return@withLock Result.failure(IllegalStateException("No backup folder"))
            val hasPassphraseKey = passphraseMaterial != null
            if (!hasPassphraseKey && !hasPasskey()) {
                return@withLock Result.failure(IllegalStateException("Automatic backup is not set up"))
            }

            var unfinished: Uri? = null
            var note: String? = null
            var passphraseUnread = false
            val result = try {
                // The passphrase's key can be lost with the Keystore key that wraps it; with a passkey as well, the backup
                // is still made, for the passkey alone.
                val raw = if (passphraseMaterial == null) null else try {
                    unwrap(passphraseMaterial.first.third, passphraseMaterial.first.second, passphraseMaterial.second)
                } catch (e: Exception) {
                    if (!hasPasskey()) throw e
                    passphraseUnread = true
                    Log.w(TAG, "The passphrase's key can't be read: ${e.javaClass.simpleName}")
                    null
                }
                val passphraseKey = if (raw != null && passphraseMaterial != null) {
                    SecretKeySpec(raw, "AES") to passphraseMaterial.first.first
                } else null
                val writtenId = try {
                    val treeDoc = DocumentsContract.buildDocumentUriUsingTree(folder, DocumentsContract.getTreeDocumentId(folder))
                    val name = FILE_PREFIX + SimpleDateFormat("yyyy-MM-dd-HHmmss", Locale.US).format(Date()) + FILE_SUFFIX
                    val file = DocumentsContract.createDocument(context.contentResolver, treeDoc, "application/json", name)
                        ?: throw IllegalStateException("The backup folder can't be written to")
                    unfinished = file
                    val id = DocumentsContract.getDocumentId(file)
                    val written = backupManager.exportAutomatic(file, passphraseKey).getOrThrow()
                    unfinished = null
                    // Made, but for one key of the two the user set up: the page says which, and what to mend.
                    note = when {
                        hasPassphraseKey && !written.passphrase -> PASSKEY_ONLY
                        hasPasskey() && !written.passkey -> PASSPHRASE_ONLY
                        else -> null
                    }
                    id
                } finally {
                    MemorySanitizer.wipe(raw)
                }
                runCatching { prune(folder, writtenId) }.onFailure { e ->
                    if (e is CancellationException) throw e
                    Log.w(TAG, "Could not prune old automatic backups: ${e.javaClass.simpleName}")
                }
                Result.success(Unit)
            } catch (e: Throwable) {
                // An empty or partial file can't be restored; pruning leaves empty ones alone, and a partial one would take
                // one of the KEEP places from a real backup.
                unfinished?.let { file ->
                    withContext(NonCancellable) {
                        runCatching { DocumentsContract.deleteDocument(context.contentResolver, file) }
                    }
                }
                if (e is CancellationException) throw e
                Result.failure(e)
            }
            synchronized(configLock) {
                if (configGeneration.get() == runGen && isEnabled) {
                    state.edit {
                        if (result.isSuccess) {
                            putLong(KEY_LAST_SUCCESS, System.currentTimeMillis())
                            if (note != null) putString(KEY_LAST_FAILURE, note) else remove(KEY_LAST_FAILURE)
                        } else {
                            val e = result.exceptionOrNull()
                            putString(KEY_LAST_FAILURE, if (passphraseUnread && e is PasskeyException) BOTH_UNREADABLE else failureText(e))
                        }
                    }
                }
            }
            result
        }
    }

    /**
     * Keeps the newest [KEEP] automatic backups in the folder; files the user saved by hand are never touched.
     *
     * An automatic file listed as empty is left alone and doesn't take one of the places: it may be another run's
     * file still being written, or a finished one whose provider hasn't caught up on its size yet. The file this
     * run just wrote ([writtenId]) always counts, since some cloud providers list it as empty until the upload ends.
     */
    private fun prune(folder: Uri, writtenId: String) {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(folder, DocumentsContract.getTreeDocumentId(folder))
        val ours = mutableListOf<Pair<String, String>>() // document id, name
        context.contentResolver.query(
            children,
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_SIZE
            ),
            null, null, null
        )?.use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0) ?: continue
                val name = c.getString(1) ?: continue
                if (!isAutomaticBackupName(name)) continue
                // Providers may leave the size unknown (null); only a known 0 marks a file as empty.
                val listedEmpty = !c.isNull(2) && c.getLong(2) == 0L
                if (id == writtenId || !listedEmpty) ours += id to name
            }
        }
        // The file just written is never pruned: after the clock is set back its name sorts below the older ones.
        for ((id, _) in oldestBeyond(ours.filter { it.first != writtenId }, KEEP - 1)) {
            runCatching { DocumentsContract.deleteDocument(context.contentResolver, DocumentsContract.buildDocumentUriUsingTree(folder, id)) }
        }
    }

    private fun hasPersistedFolderGrant(folder: Uri): Boolean = runCatching {
        context.contentResolver.persistedUriPermissions.any {
            it.uri == folder && it.isReadPermission && it.isWritePermission
        }
    }.getOrDefault(false)

    private fun wrapAlias(slot: Int): String = if (slot == 1) WRAP_KEY_ALIAS_ALT else WRAP_KEY_ALIAS

    private fun keyForSlot(slot: Int): SecretKey = wrapKeyForSlot?.invoke(slot) ?: wrapKey()

    private fun forgetSlot(slot: Int, allowLegacyDelete: Boolean) {
        val bySlot = forgetWrapKeyForSlot
        if (bySlot != null) {
            runCatching { bySlot(slot) }
        } else if (allowLegacyDelete) {
            runCatching(forgetWrapKey)
        }
    }

    /**
     * Only explicit permanent invalidation errors may purge or rotate a Keystore alias; unknown errors (including all
     * failures on API 31/32 where [android.security.KeyStoreException.isTransientFailure] does not exist) fail closed.
     */
    private fun isPermanentKeystoreFailure(error: Throwable): Boolean {
        var cause: Throwable? = error
        while (cause != null) {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
                cause is android.security.KeyStoreException &&
                cause.isTransientFailure
            ) {
                return false
            }
            if (cause is android.security.keystore.KeyPermanentlyInvalidatedException ||
                cause is java.security.UnrecoverableKeyException ||
                cause is javax.crypto.AEADBadTagException
            ) {
                return true
            }
            cause = cause.cause
        }
        return false
    }

    private fun wrap(raw: ByteArray, slot: Int): Pair<ByteArray, ByteArray> {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, keyForSlot(slot))
        return cipher.iv to cipher.doFinal(raw)
    }

    private fun unwrap(iv: ByteArray, wrapped: ByteArray, slot: Int = state.getInt(KEY_WRAP_SLOT, 0)): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, keyForSlot(slot), GCMParameterSpec(128, iv))
        return cipher.doFinal(wrapped)
    }

    private fun failureText(e: Throwable?): String = when (e) {
        // The passkey alone protects these backups and its key can't be read: choosing the folder again wouldn't help.
        is PasskeyException -> e.message ?: BackupPasskey.UNREADABLE
        is SecurityException -> "Lost access to the backup folder. Turn automatic backup off and on again to choose a folder."
        is java.io.FileNotFoundException -> "The backup folder was moved or deleted. Turn automatic backup off and on again to choose a folder."
        is javax.crypto.AEADBadTagException, is java.security.GeneralSecurityException -> "The backup key is no longer available. Turn automatic backup off and on again."
        else -> "The last automatic backup didn't finish. It will try again."
    }

    companion object {
        private const val TAG = "AutoBackup"
        private val operationLock = Mutex()
        private val configLock = Any()
        private val configGeneration = AtomicLong(0L)
        private val disableScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        @Volatile
        internal var lastDisableJob: Job? = null
        const val KEEP = 4
        /** Shown under a backup that was made, but for the passphrase alone, since the passkey's key couldn't be read. */
        const val PASSPHRASE_ONLY = "Saved for your passphrase only: this phone couldn't read its backup passkey's key. If this stays, set up the passkey again."
        /** Shown under a backup that was made, but for the passkey alone, since the passphrase's key couldn't be read. */
        const val PASSKEY_ONLY = "Saved for your passkey only: this phone couldn't read the key for your passphrase. If this stays, turn automatic backup off and on again."
        /** Shown when no backup could be made because neither of the two keys could be read. */
        const val BOTH_UNREADABLE = "This phone can't read the keys for your passphrase or your backup passkey. Turn automatic backup off and on again, and set up the passkey again."
        const val MIN_PASSPHRASE_LENGTH = 10
        const val FILE_PREFIX = "IntelligentSearch-auto-"
        const val FILE_SUFFIX = ".json"
        private val AUTOMATIC_BACKUP_NAME_REGEX = Regex(
            "^" + Regex.escape(FILE_PREFIX) + """\d{4}-\d{2}-\d{2}-\d{4}(?:\d{2})?""" + Regex.escape(FILE_SUFFIX) + "$"
        )
        private const val STATE_FILE = "auto_backup_state"
        private const val WRAP_KEY_ALIAS = "auto_backup_wrap_key"
        private const val WRAP_KEY_ALIAS_ALT = "auto_backup_wrap_key_alt"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_FOLDER = "folder_uri"
        private const val KEY_SALT = "salt"
        private const val KEY_WRAPPED = "wrapped_key"
        private const val KEY_WRAP_IV = "wrapped_key_iv"
        private const val KEY_WRAP_SLOT = "wrap_key_slot"
        private const val KEY_LAST_SUCCESS = "last_success_ms"
        private const val KEY_LAST_FAILURE = "last_failure"

        /** Recognizes both legacy (`yyyy-MM-dd-HHmm.json`) and second-precision (`yyyy-MM-dd-HHmmss.json`) names. */
        fun isAutomaticBackupName(name: String): Boolean = AUTOMATIC_BACKUP_NAME_REGEX.matches(name)

        /** The entries to delete so only the newest [keep] remain; names sort by their timestamp. */
        fun <T> oldestBeyond(entries: List<Pair<T, String>>, keep: Int): List<Pair<T, String>> =
            entries.sortedByDescending { it.second }.drop(keep)

        /** Schedules the weekly job, unless it is already waiting; it runs when the battery and storage aren't low. */
        fun schedule(context: Context) {
            AppJob.AUTO_BACKUP.schedule(context, keepExisting = true) {
                setPeriodic(TimeUnit.DAYS.toMillis(7))
                setRequiresBatteryNotLow(true)
                setRequiresStorageNotLow(true)
                setPersisted(true)
            }
        }

        /** Keeps the weekly job while automatic backups are on; a force stop cancels it. */
        fun syncSchedule(context: Context) {
            if (AutoBackup(context).isEnabled) schedule(context)
        }

        /** The weekly job. A failure is recorded for the Encrypted Backup page and tried again at the next run. */
        suspend fun runScheduled(context: Context) {
            val autoBackup = AutoBackup(context)
            if (autoBackup.isEnabled) autoBackup.runOnce(context.appEntryPoint.backupManager())
        }
    }
}
