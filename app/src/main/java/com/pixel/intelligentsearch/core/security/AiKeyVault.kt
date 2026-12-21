package com.pixel.intelligentsearch.core.security

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import android.util.Log
import com.pixel.intelligentsearch.core.ai.AiProvider
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The AI Answers API keys the user pastes in, one per provider, encrypted with an AES-256-GCM key that lives in the
 * Android Keystore (StrongBox where the phone has one), as the saved backup passphrase is. The ciphertext sits in its
 * own credential-protected preferences file, outside the settings the app's backups export and outside Android's
 * backup and device transfer (data_extraction_rules.xml excludes every preferences file). A key is decrypted only to
 * send a question the user tapped Ask on, is never logged, and Remove Key deletes it.
 *
 * Unlike the passphrase's, this Keystore key isn't bound to a recent unlock: Ask runs from the search overlay, where
 * asking for the fingerprint before every question would make the feature unusable. The phone's storage encryption and
 * the Keystore still keep the key unreadable to anything but this app.
 *
 * Engineered by NG Designs.
 */
@Singleton
class AiKeyVault internal constructor(
    private val context: Context,
    private val keys: Keys
) {

    /**
     * Health of a provider's stored API key:
     * - [VALID]: ciphertext is stored and decrypts cleanly with the current Keystore key.
     * - [UNREADABLE]: ciphertext is stored, but decryption fails (e.g. Keystore key invalidated/missing or AEAD failure).
     * - [ABSENT]: no key is stored for this provider.
     */
    enum class KeyState {
        VALID,
        UNREADABLE,
        ABSENT
    }

    /** The Keystore steps; tests supply a software key, since Robolectric has no AndroidKeyStore. */
    internal interface Keys {
        fun getOrCreate(): SecretKey
        /** The key if it exists; null when none was ever made (or it was deleted). */
        fun existing(): SecretKey?
        fun delete()
    }

    @Inject constructor(@ApplicationContext context: Context, security: StrongBoxSecurityManager) : this(
        context,
        object : Keys {
            override fun getOrCreate(): SecretKey = security.getOrCreateSymmetricKeyOnly(KEY_ALIAS, purgeIfUnrecoverable = false)
            override fun existing(): SecretKey? = security.getExistingSymmetricKey(KEY_ALIAS)
            override fun delete() {
                security.deleteKey(KEY_ALIAS)
            }
        }
    )

    private val prefs get() = context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)

    // Separate from @Synchronized crypto methods so presence reads never stall behind StrongBox/Keystore IPCs.
    private val presenceLock = Any()
    @Volatile
    private var presenceMask: Int = UNINITIALIZED_MASK
    private var listenerRegistered = false
    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { sp, _ ->
        presenceMask = computePresenceMask(sp)
    }

    /** Warms the in-memory provider-key presence bitmask off the main thread. */
    fun preload() {
        loadPresenceMask()
    }

    /** Returns the already-warmed provider-key presence map without performing I/O, or null if not yet loaded. */
    fun peekPresence(): Map<AiProvider, Boolean>? {
        val mask = presenceMask
        if (mask == UNINITIALIZED_MASK) return null
        return AiProvider.entries.associateWith { (mask and providerBit(it)) != 0 }
    }

    private fun loadPresenceMask(): Int {
        val cached = presenceMask
        if (cached != UNINITIALIZED_MASK) return cached
        return synchronized(presenceLock) {
            val again = presenceMask
            if (again != UNINITIALIZED_MASK) return@synchronized again
            // Do not latch before first unlock if credential-encrypted storage is unavailable.
            val sp = runCatching { prefs }.getOrNull() ?: return@synchronized 0
            if (!listenerRegistered) {
                sp.registerOnSharedPreferenceChangeListener(prefsListener)
                listenerRegistered = true
            }
            computePresenceMask(sp).also { presenceMask = it }
        }
    }

    /** Whether a key is saved for [provider], without decrypting it. */
    fun has(provider: AiProvider): Boolean = (loadPresenceMask() and providerBit(provider)) != 0

    /**
     * Checks whether [provider]'s stored key is decryptable ([KeyState.VALID]), stored but unreadable
     * ([KeyState.UNREADABLE]), or absent ([KeyState.ABSENT]). Wipes decrypted bytes immediately without
     * retaining a plaintext [String] on the heap.
     */
    @Synchronized
    fun keyState(provider: AiProvider): KeyState {
        if (!has(provider)) return KeyState.ABSENT
        var decrypted: ByteArray? = null
        return try {
            decrypted = decryptBytes(provider)
            if (decrypted != null && decrypted.isNotEmpty()) KeyState.VALID else KeyState.UNREADABLE
        } catch (e: Exception) {
            Log.w(TAG, "Stored AI key is unreadable: ${e.javaClass.simpleName}")
            KeyState.UNREADABLE
        } finally {
            MemorySanitizer.wipe(decrypted)
        }
    }

    /** Encrypts and saves [apiKey] for [provider]; false if disallowed or if it couldn't be stored. */
    @Synchronized
    fun save(provider: AiProvider, apiKey: String): Boolean {
        // No key has spaces or control characters; a line break pasted inside one would make every Ask fail.
        val clean = apiKey.filterNot { it.isWhitespace() || it.isISOControl() }
        // Always block consumer OAuth/session/admin tokens at the storage boundary; cross-provider prefix
        // mismatches are blocked in AiAnswersScreen on Save and in AiAnswers before any network request.
        if (clean.isEmpty() || disallowedKeyReason(clean) != null) return false
        val bytes = clean.toByteArray(Charsets.UTF_8)
        return try {
            // When no provider currently has a saved key, clear any stale/unrecoverable Keystore alias before creating one.
            if (loadPresenceMask() == 0) runCatching { keys.delete() }
            try {
                encryptAndStore(provider, bytes)
            } catch (first: Exception) {
                // Recover once when the shared Keystore alias is permanently unrecoverable (not a transient failure)
                // and no other provider still has a decryptable key under it, so stale unreadable entries on other
                // providers cannot trap save() in a permanent failure loop.
                val canReset = isPermanentKeystoreFailure(first) &&
                    AiProvider.entries.none { it != provider && keyState(it) == KeyState.VALID }
                if (!canReset) throw first
                Log.w(TAG, "Resetting unrecoverable AI Keystore key after ${first.javaClass.simpleName}")
                clearAllAndResetKey()
                encryptAndStore(provider, bytes)
            }
        } catch (e: Exception) {
            // The exception's class only: a message could quote what was being encrypted.
            Log.w(TAG, "Couldn't save the AI key: ${e.javaClass.simpleName}")
            false
        } finally {
            MemorySanitizer.wipe(bytes)
        }
    }

    @SuppressLint("UseKtx", "ApplySharedPref") // Synchronous commit() result is required so callers know whether persistence succeeded.
    private fun encryptAndStore(provider: AiProvider, bytes: ByteArray): Boolean {
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.ENCRYPT_MODE, keys.getOrCreate())
        val encrypted = cipher.doFinal(bytes)
        val sp = prefs
        val cipherText = Base64.encodeToString(encrypted, Base64.NO_WRAP)
        // Written at once (a Remove Key or a save right after must see it), and checked via actual commit() result.
        val committed = sp.edit()
            .putString(cipherName(provider), cipherText)
            .putString(ivName(provider), Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .commit()
        if (committed) {
            val current = presenceMask
            presenceMask = if (current != UNINITIALIZED_MASK) {
                current or providerBit(provider)
            } else {
                computePresenceMask(sp)
            }
        }
        return committed
    }

    private fun decryptBytes(provider: AiProvider): ByteArray? {
        val sp = prefs
        val cipherText = sp.getString(cipherName(provider), null) ?: return null
        val iv = sp.getString(ivName(provider), null) ?: return null
        val key = keys.existing() ?: return null
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, Base64.decode(iv, Base64.NO_WRAP)))
        return cipher.doFinal(Base64.decode(cipherText, Base64.NO_WRAP))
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

    /** The saved key for [provider], decrypted, or null when there is none or it can't be read. */
    @Synchronized
    fun get(provider: AiProvider): String? {
        var decrypted: ByteArray? = null
        return try {
            decrypted = decryptBytes(provider) ?: return null
            String(decrypted, Charsets.UTF_8)
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't read the AI key: ${e.javaClass.simpleName}")
            null
        } finally {
            MemorySanitizer.wipe(decrypted)
        }
    }

    /**
     * True when [provider] has a decryptable, non-blank key that passes [disallowedKeyReason] for [provider].
     * Call off the main thread (performs Keystore decryption) so auto-fallback skips unreadable or mismatched keys.
     */
    @Synchronized
    fun hasUsableKey(provider: AiProvider): Boolean {
        if (!has(provider)) return false
        var decrypted: ByteArray? = null
        return try {
            decrypted = decryptBytes(provider) ?: return false
            val text = String(decrypted, Charsets.UTF_8)
            text.isNotBlank() && disallowedKeyReason(text, provider) == null
        } catch (_: Exception) {
            false
        } finally {
            MemorySanitizer.wipe(decrypted)
        }
    }

    /**
     * Removes every provider's stored ciphertext/IV and deletes the shared Keystore alias so a permanently
     * invalidated or unreadable Keystore key can be recovered cleanly on the next [save].
     */
    @Synchronized
    @SuppressLint("UseKtx", "ApplySharedPref") // Synchronous commit() result is required so callers know whether reset persisted.
    fun clearAllAndResetKey(): Boolean {
        val sp = prefs
        val editor = sp.edit()
        for (provider in AiProvider.entries) {
            editor.remove(cipherName(provider)).remove(ivName(provider))
        }
        val committed = editor.commit()
        presenceMask = if (committed) 0 else UNINITIALIZED_MASK
        runCatching { keys.delete() }
        return committed
    }

    /**
     * Clears [provider]'s unreadable key entry. If no other provider has a readable key (for example because the
     * shared Keystore alias was invalidated), resets all unreadable entries and deletes the broken Keystore alias too.
     */
    @Synchronized
    fun clearUnreadable(provider: AiProvider): Boolean {
        val otherValid = AiProvider.entries.any { it != provider && keyState(it) == KeyState.VALID }
        return if (otherValid) remove(provider) else clearAllAndResetKey()
    }

    /** Remove Key: forgets [provider]'s key; once no provider has one, the Keystore key goes too. */
    @Synchronized
    @SuppressLint("UseKtx", "ApplySharedPref") // Synchronous commit() result is required so callers know whether removal persisted.
    fun remove(provider: AiProvider): Boolean {
        val sp = prefs
        val committed = sp.edit()
            .remove(cipherName(provider))
            .remove(ivName(provider))
            .commit()
        if (committed) {
            val current = presenceMask
            presenceMask = if (current != UNINITIALIZED_MASK) {
                current and providerBit(provider).inv()
            } else {
                computePresenceMask(sp)
            }
        } else {
            presenceMask = UNINITIALIZED_MASK
        }
        if (loadPresenceMask() == 0) runCatching { keys.delete() }
        return committed
    }

    /** The key as the settings page shows it: its last four characters, the rest masked. */
    fun masked(provider: AiProvider): String? = get(provider)?.let(::mask)

    companion object {
        private const val TAG = "AiKeyVault"
        private const val KEY_ALIAS = "com.pixel.intelligentsearch.vault.ai_answers_v1"
        /** Credential-protected storage only, never read before the first unlock. */
        internal const val PREFS_FILE = "ai_answers_vault"
        private const val CIPHER = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
        private const val UNINITIALIZED_MASK = -1

        private fun providerBit(provider: AiProvider): Int = 1 shl provider.ordinal

        private fun computePresenceMask(sp: SharedPreferences): Int {
            var mask = 0
            for (provider in AiProvider.entries) {
                if (sp.contains(cipherName(provider))) {
                    mask = mask or providerBit(provider)
                }
            }
            return mask
        }

        private fun cipherName(provider: AiProvider) = "ai_key_${provider.id}_cipher"
        private fun ivName(provider: AiProvider) = "ai_key_${provider.id}_iv"

        /** "••••••••abcd": never more than the last four characters, and nothing of a short key. */
        fun mask(key: String): String {
            val tail = if (key.length >= 12) key.takeLast(4) else ""
            return "•".repeat(8) + tail
        }

        /**
         * Returns a plain-English reason when [apiKey] uses a known consumer subscription, OAuth, or organization
         * admin token prefix that must not be stored or sent from a third-party mobile app, or (when [provider] is
         * supplied) when its prefix clearly belongs to a different AI provider so a key is never transmitted to the
         * wrong vendor; returns null when allowed.
         */
        fun disallowedKeyReason(apiKey: String, provider: AiProvider? = null): String? {
            val clean = apiKey.filterNot { it.isWhitespace() || it.isISOControl() }
            if (clean.isEmpty()) return null
            return when {
                clean.startsWith("sk-ant-oat", ignoreCase = true) ||
                    clean.startsWith("sk-ant-ort", ignoreCase = true) ->
                    "Use a Claude API key from platform.claude.com, not a Claude subscription OAuth token."
                clean.startsWith("sk-ant-admin", ignoreCase = true) ||
                    clean.startsWith("sk-admin-", ignoreCase = true) ->
                    "Admin API keys aren't supported. Use a standard API key instead."
                clean.startsWith("sess-", ignoreCase = true) ->
                    "Use an OpenAI API key from platform.openai.com, not a ChatGPT session token."
                clean.startsWith("ya29.", ignoreCase = true) ->
                    "Use a Gemini API key from aistudio.google.com, not a Google OAuth token."
                provider != null && provider != AiProvider.ANTHROPIC &&
                    clean.startsWith("sk-ant-", ignoreCase = true) ->
                    "This looks like a Claude API key. Paste it under Claude."
                provider != null && provider != AiProvider.GEMINI &&
                    clean.startsWith("AIza") ->
                    "This looks like a Gemini API key. Paste it under Gemini."
                provider != null && provider != AiProvider.OPENAI &&
                    clean.startsWith("sk-", ignoreCase = true) &&
                    !clean.startsWith("sk-ant-", ignoreCase = true) ->
                    "This looks like an OpenAI API key. Paste it under ChatGPT."
                else -> null
            }
        }
    }
}
