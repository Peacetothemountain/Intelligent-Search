package com.pixel.intelligentsearch.core.backup

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.security.keystore.KeyInfo
import android.util.Log
import com.pixel.intelligentsearch.core.security.BiometricSearchGate
import com.pixel.intelligentsearch.core.security.MemorySanitizer
import com.pixel.intelligentsearch.core.security.StrongBoxSecurityManager
import com.pixel.intelligentsearch.di.appEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.IOException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.coroutines.resume

/**
 * The passkey that protects encrypted backups. Creating it is the only time the user is asked: the key its PRF gives
 * ([BackupKeySlots.passkeyKek]) is kept here wrapped by a non-exportable Keystore key, so manual exports and the weekly
 * automatic backup encrypt without a prompt. Restoring asks for the passkey, which the user's password manager syncs
 * to their other phones, so a backup restores on any phone signed in to it.
 *
 * Kept in its own preferences file, which backups never include. Forgetting it here leaves the passkey in the password
 * manager, so backups already made with it still restore.
 */
class BackupPasskey internal constructor(
    context: Context,
    /** The Keystore key the passkey's backup key is wrapped with; tests pass a software key. */
    private val wrapKey: () -> SecretKey,
    private val prf: PasskeyPrf = CredentialManagerPasskeyPrf(),
    /** Deletes the Keystore key above, once nothing is wrapped with it any more. */
    private val forgetWrapKey: () -> Unit = {},
    /**
     * Verifies interactive user presence before decrypting an unauthenticated local wrap key during restore.
     * Background [AutoBackup] only calls [slotFor] and never triggers this prompt.
     */
    private val authenticateLocalUnlock: suspend (Activity) -> LocalUnlockAuth = defaultLocalUnlockAuth(context)
) {

    internal enum class LocalUnlockAuth { VERIFIED, DENIED, FALLBACK_TO_PRF }

    private var wrapKeyForSlot: ((Int) -> SecretKey)? = null
    private var forgetWrapKeyForSlot: ((Int) -> Unit)? = null

    constructor(context: Context, manager: StrongBoxSecurityManager) : this(
        context,
        { manager.getOrCreateSymmetricKey(WRAP_KEY_ALIAS, purgeIfUnrecoverable = false).first },
        forgetWrapKey = { manager.deleteKey(WRAP_KEY_ALIAS) }
    ) {
        wrapKeyForSlot = { slot ->
            manager.getOrCreateSymmetricKey(wrapAlias(slot), purgeIfUnrecoverable = false).first
        }
        forgetWrapKeyForSlot = { slot -> manager.deleteKey(wrapAlias(slot)) }
    }

    constructor(context: Context) : this(
        context,
        { context.appEntryPoint.strongBoxSecurityManager().getOrCreateSymmetricKey(WRAP_KEY_ALIAS, purgeIfUnrecoverable = false).first },
        forgetWrapKey = { context.appEntryPoint.strongBoxSecurityManager().deleteKey(WRAP_KEY_ALIAS) }
    ) {
        wrapKeyForSlot = { slot ->
            context.appEntryPoint.strongBoxSecurityManager().getOrCreateSymmetricKey(wrapAlias(slot), purgeIfUnrecoverable = false).first
        }
        forgetWrapKeyForSlot = { slot -> context.appEntryPoint.strongBoxSecurityManager().deleteKey(wrapAlias(slot)) }
    }

    private val state = context.getSharedPreferences(STATE_FILE, Context.MODE_PRIVATE)

    val isSetUp: Boolean get() = state.contains(KEY_CREDENTIAL) && state.contains(KEY_WRAPPED)

    /**
     * Creates the backup passkey (the system's passkey sheet, then the screen lock) and keeps its backup key. Throws
     * [PasskeyException] with a message for the user when it can't.
     */
    suspend fun create(activity: Activity) {
        val userId = ByteArray(16).also(random::nextBytes)
        val prfSalt = ByteArray(32).also(random::nextBytes)
        val result = prf.create(activity, userId, prfSalt)
        withContext(Dispatchers.IO) {
            keep(result.credentialId, prfSalt, result.prfOutput, linked = false)
        }
    }

    /**
     * Links an existing synced backup passkey from the user's password manager (e.g. on a new phone or after a
     * reinstall) without creating a duplicate passkey, and keeps its backup key for future exports and automatic
     * backups. Throws [PasskeyException] with a message for the user when it can't.
     */
    suspend fun linkExisting(activity: Activity) {
        val prfSalt = ByteArray(32).also(random::nextBytes)
        val result = prf.evaluate(activity, emptyList(), prfSalt)
        withContext(Dispatchers.IO) {
            keep(result.credentialId, prfSalt, result.prfOutput, linked = true)
        }
    }

    /** Forgets the passkey on this phone. Backups already made still restore with it. */
    @SuppressLint("UseKtx", "ApplySharedPref")
    fun forget() {
        state.edit().clear().commit()
        // Nothing is wrapped with the Keystore key any more. One that exists but can no longer be loaded is never
        // replaced while it protects something, so left in place it made every new passkey fail to be kept.
        forgetSlot(0, allowLegacyDelete = true)
        forgetSlot(1, allowLegacyDelete = true)
    }

    /** The key-slot for a new backup's [contentKey], or null when no passkey is set up (or its key can't be read). */
    fun slotFor(contentKey: ByteArray): KeySlot? = buildSlot(contentKey, headerHashForSlot = null)

    /**
     * Schema v3 key-slot overload: binds the wrapped content key to the canonical envelope header hash computed
     * from the resolved `(credentialId, rpId, prfSaltBase64)` metadata in a single Keystore unwrap.
     */
    internal fun slotFor(
        contentKey: ByteArray,
        headerHashForSlot: (credentialId: String, rpId: String, prfSaltBase64: String) -> String
    ): KeySlot? = buildSlot(contentKey, headerHashForSlot = headerHashForSlot)

    private fun buildSlot(
        contentKey: ByteArray,
        headerHashForSlot: ((credentialId: String, rpId: String, prfSaltBase64: String) -> String)?
    ): KeySlot? {
        if (!isSetUp) return null
        val credential = state.getString(KEY_CREDENTIAL, null) ?: return null
        val prfSalt = state.getString(KEY_PRF_SALT, null) ?: return null
        val kek = try {
            backupKey()
        } catch (e: Exception) {
            Log.w(TAG, "The backup passkey's key can't be read: ${e.javaClass.simpleName}")
            return null
        } ?: return null
        val headerHash = headerHashForSlot?.invoke(credential, RP_ID, prfSalt)
        val (iv, wrapped) = BackupKeySlots.wrap(contentKey, kek, KeySlot.TYPE_PASSKEY, headerHash = headerHash)
        return KeySlot(
            type = KeySlot.TYPE_PASSKEY,
            wrapIvBase64 = BackupCryptoEngine.encodeBase64(iv),
            wrappedKeyBase64 = BackupCryptoEngine.encodeBase64(wrapped),
            credentialId = credential,
            rpId = RP_ID,
            prfSaltBase64 = prfSalt
        )
    }

    /**
     * The key that opens [slot]. When the slot matches this phone's kept passkey and salt, interactive user
     * verification is still enforced whenever the local wrap key is not hardware user-authentication-bound (as
     * [WRAP_KEY_ALIAS] is intentionally kept unauthenticated so background [AutoBackup] can encrypt unattended);
     * otherwise the passkey is evaluated directly through Credential Manager. Throws [PasskeyException] with a
     * message for the user.
     */
    suspend fun unlock(activity: Activity, slot: KeySlot): SecretKey {
        val credential = slot.credentialId ?: throw PasskeyException("This backup's passkey details are missing.")
        val prfSalt = try {
            slot.prfSaltBase64?.let(BackupCryptoEngine::decodeBase64)
        } catch (e: IllegalArgumentException) {
            throw PasskeyException("This backup's passkey details are damaged.", cause = e)
        } ?: throw PasskeyException("This backup's passkey details are missing.")
        if (slot.rpId != null && slot.rpId != RP_ID) throw PasskeyException("This backup was made with a passkey for ${slot.rpId.take(60)}.")

        val cachedSlot = withContext(Dispatchers.IO) {
            if (credential == state.getString(KEY_CREDENTIAL, null) && state.contains(KEY_WRAPPED)) {
                val storedSalt = runCatching { state.getString(KEY_PRF_SALT, null)?.let(BackupCryptoEngine::decodeBase64) }.getOrNull()
                if (storedSalt != null && storedSalt.contentEquals(prfSalt)) state.getInt(KEY_WRAP_SLOT, 0) else null
            } else {
                null
            }
        }
        if (cachedSlot != null) {
            val currentWrapKey = withContext(Dispatchers.IO) { runCatching { keyForSlot(cachedSlot) }.getOrNull() }
            if (currentWrapKey != null) {
                if (isKeyUserAuthenticated(currentWrapKey)) {
                    val cached = withContext(Dispatchers.IO) { runCatching { backupKey(currentWrapKey) }.getOrNull() }
                    if (cached != null) return cached
                } else {
                    when (authenticateLocalUnlock(activity)) {
                        LocalUnlockAuth.VERIFIED -> {
                            val cached = withContext(Dispatchers.IO) { runCatching { backupKey(currentWrapKey) }.getOrNull() }
                            if (cached != null) return cached
                        }
                        LocalUnlockAuth.DENIED -> throw PasskeyException(
                            "Verify it’s you to restore with your backup passkey.",
                            cancelled = true
                        )
                        LocalUnlockAuth.FALLBACK_TO_PRF -> {
                            // No local biometric/screen-lock gate available: require Credential Manager PRF user verification.
                        }
                    }
                }
            }
        }

        val result = prf.evaluate(activity, listOf(credential), prfSalt)
        val output = result.prfOutput
        return try {
            BackupKeySlots.passkeyKek(output)
        } catch (e: IllegalArgumentException) {
            throw PasskeyException("Your password manager didn't return a usable passkey key.", cause = e)
        } finally {
            MemorySanitizer.wipe(output)
        }
    }

    @SuppressLint("UseKtx", "ApplySharedPref")
    private fun keep(credentialId: String, prfSalt: ByteArray, prfOutput: ByteArray, linked: Boolean = false) {
        val kek = try {
            BackupKeySlots.passkeyKek(prfOutput)
        } catch (e: IllegalArgumentException) {
            throw PasskeyException("Your password manager didn't return a usable passkey key.", cause = e)
        } finally {
            MemorySanitizer.wipe(prfOutput)
        }
        val raw = kek.encoded
        // Never delete the active wrap key while stored metadata still depends on it.
        val hadExisting = state.contains(KEY_WRAPPED)
        val previousSlot = state.getInt(KEY_WRAP_SLOT, 0)
        val usesTwoAliases = wrapKeyForSlot != null && forgetWrapKeyForSlot != null
        val targetSlot = if (hadExisting && usesTwoAliases) 1 - previousSlot else previousSlot
        forgetSlot(targetSlot, allowLegacyDelete = !hadExisting)
        try {
            val (iv, wrapped) = try {
                encryptWithWrapKey(raw, targetSlot)
            } catch (e: Exception) {
                if (!isPermanentKeystoreFailure(e)) throw e
                // Replacing a passkey whose wrap key became unrecoverable: reset only the inactive staged slot.
                forgetSlot(targetSlot, allowLegacyDelete = !hadExisting)
                encryptWithWrapKey(raw, targetSlot)
            }
            val previousCredential = state.getString(KEY_CREDENTIAL, null)
            val previousSalt = state.getString(KEY_PRF_SALT, null)
            val previousWrapped = state.getString(KEY_WRAPPED, null)
            val previousIv = state.getString(KEY_WRAP_IV, null)
            val previousCreated = if (state.contains(KEY_CREATED)) state.getLong(KEY_CREATED, 0L) else null
            val hadPreviousSlot = state.contains(KEY_WRAP_SLOT)

            val committed = state.edit()
                .putString(KEY_CREDENTIAL, credentialId)
                .putString(KEY_PRF_SALT, BackupCryptoEngine.encodeBase64(prfSalt))
                .putString(KEY_WRAPPED, BackupCryptoEngine.encodeBase64(wrapped))
                .putString(KEY_WRAP_IV, BackupCryptoEngine.encodeBase64(iv))
                .putInt(KEY_WRAP_SLOT, targetSlot)
                .putLong(KEY_CREATED, System.currentTimeMillis())
                .commit()
            if (!committed) {
                // commit() updates the in-memory map even when disk persistence fails; roll back so Keystore and
                // stored wrapped metadata never desync.
                val rollback = state.edit()
                if (previousCredential == null) rollback.remove(KEY_CREDENTIAL) else rollback.putString(KEY_CREDENTIAL, previousCredential)
                if (previousSalt == null) rollback.remove(KEY_PRF_SALT) else rollback.putString(KEY_PRF_SALT, previousSalt)
                if (previousWrapped == null) rollback.remove(KEY_WRAPPED) else rollback.putString(KEY_WRAPPED, previousWrapped)
                if (previousIv == null) rollback.remove(KEY_WRAP_IV) else rollback.putString(KEY_WRAP_IV, previousIv)
                if (!hadPreviousSlot) rollback.remove(KEY_WRAP_SLOT) else rollback.putInt(KEY_WRAP_SLOT, previousSlot)
                if (previousCreated == null) rollback.remove(KEY_CREATED) else rollback.putLong(KEY_CREATED, previousCreated)
                rollback.commit()
                if (!hadExisting || targetSlot != previousSlot) forgetSlot(targetSlot, allowLegacyDelete = !hadExisting)
                throw IOException("Failed to persist backup passkey metadata")
            }
            if (hadExisting && targetSlot != previousSlot) {
                forgetSlot(previousSlot, allowLegacyDelete = true)
            }
        } catch (e: PasskeyException) {
            throw e
        } catch (e: Exception) {
            val message = if (linked) {
                "The passkey was verified, but this phone couldn't save its key. Try again."
            } else {
                "The passkey was made, but this phone couldn't protect its key. Try again."
            }
            throw PasskeyException(message, cause = e)
        } finally {
            MemorySanitizer.wipe(raw)
        }
    }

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

    private fun encryptWithWrapKey(raw: ByteArray, slot: Int): Pair<ByteArray, ByteArray> {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, keyForSlot(slot))
        return cipher.iv to cipher.doFinal(raw)
    }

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

    private fun backupKey(key: SecretKey = keyForSlot(state.getInt(KEY_WRAP_SLOT, 0))): SecretKey? {
        val wrapped = state.getString(KEY_WRAPPED, null)?.let(BackupCryptoEngine::decodeBase64) ?: return null
        val iv = state.getString(KEY_WRAP_IV, null)?.let(BackupCryptoEngine::decodeBase64) ?: return null
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        val raw = cipher.doFinal(wrapped)
        return try {
            SecretKeySpec(raw, "AES")
        } finally {
            MemorySanitizer.wipe(raw)
        }
    }

    companion object {
        private const val TAG = "BackupPasskey"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"

        /**
         * Returns true only when [key] is an Android Keystore key enforcing hardware user authentication.
         * Unauthenticated Keystore keys (such as [WRAP_KEY_ALIAS]) and software test keys return false.
         */
        internal fun isKeyUserAuthenticated(key: SecretKey): Boolean = try {
            val factory = SecretKeyFactory.getInstance(key.algorithm, ANDROID_KEYSTORE)
            val keyInfo = factory.getKeySpec(key, KeyInfo::class.java) as? KeyInfo
            keyInfo?.isUserAuthenticationRequired == true
        } catch (_: Exception) {
            false
        }

        private fun defaultLocalUnlockAuth(context: Context): suspend (Activity) -> LocalUnlockAuth {
            val appContext = context.applicationContext ?: context
            return { activity ->
                val gate = runCatching { appContext.appEntryPoint.biometricSearchGate() }
                    .getOrElse { BiometricSearchGate(appContext) }
                if (!gate.isDeviceSecure() || !gate.canPrompt()) {
                    LocalUnlockAuth.FALLBACK_TO_PRF
                } else {
                    withContext(Dispatchers.Main.immediate) {
                        suspendCancellableCoroutine { cont ->
                            val signal = gate.authenticate(
                                activity = activity,
                                title = "Verify It’s You",
                                subtitle = "To Restore with Your Backup Passkey.",
                                onSuccess = {
                                    if (cont.isActive) cont.resume(LocalUnlockAuth.VERIFIED)
                                },
                                onFailure = {
                                    if (cont.isActive) cont.resume(LocalUnlockAuth.DENIED)
                                },
                                faceFirst = true
                            )
                            cont.invokeOnCancellation { signal.cancel() }
                        }
                    }
                }
            }
        }

        /** What the user is told when the passkey's kept key can't be read ([canWrap]). */
        const val UNREADABLE = "This phone can't read its backup passkey's key. Set up the passkey again."

        /**
         * The website passkeys are made for. Its /.well-known/assetlinks.json names this app's signing certificates,
         * which is how the password manager knows the app may use passkeys for it. Changing it orphans every passkey
         * made so far, so it never changes.
         */
        const val RP_ID = "intelligentsearchapp.github.io"

        private const val STATE_FILE = "backup_passkey_state"
        private const val WRAP_KEY_ALIAS = "backup_passkey_wrap_key"
        private const val WRAP_KEY_ALIAS_ALT = "backup_passkey_wrap_key_alt"
        private const val KEY_CREDENTIAL = "credential_id"
        private const val KEY_PRF_SALT = "prf_salt"
        private const val KEY_WRAPPED = "wrapped_key"
        private const val KEY_WRAP_IV = "wrapped_key_iv"
        private const val KEY_WRAP_SLOT = "wrap_key_slot"
        private const val KEY_CREATED = "created_ms"

        private val random = SecureRandom()
    }
}
