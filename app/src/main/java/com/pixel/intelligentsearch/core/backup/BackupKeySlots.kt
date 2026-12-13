package com.pixel.intelligentsearch.core.backup

import androidx.compose.runtime.Immutable
import com.pixel.intelligentsearch.core.security.MemorySanitizer
import kotlinx.serialization.Serializable
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * One way to open a key-slot backup (schema 2). The backup's settings are encrypted once with a random content key, and
 * each slot holds that key wrapped (AES-256-GCM) by one unlock method, so a single file opens with whichever the user
 * has: their passkey, or their passphrase. Adding a way to open a backup never re-encrypts its settings.
 */
@Immutable
@Serializable
data class KeySlot(
    /** [TYPE_PASSKEY] or [TYPE_PASSPHRASE]. */
    val type: String,
    val wrapIvBase64: String,
    val wrappedKeyBase64: String,
    /** A passkey slot's credential, so the system offers only that passkey on restore. Base64url, no padding. */
    val credentialId: String? = null,
    /** The website the passkey belongs to ([BackupPasskey.RP_ID]). */
    val rpId: String? = null,
    /** What the passkey's PRF is evaluated on; the same for every backup made with one passkey. */
    val prfSaltBase64: String? = null,
    /** A passphrase slot's key derivation. */
    val kdf: KdfMetadata? = null
) {
    companion object {
        const val TYPE_PASSKEY = "passkey"
        const val TYPE_PASSPHRASE = "passphrase"
    }
}

/** The key-slot scheme: content keys, wrapping them for each slot, and the passkey's wrapping key. */
object BackupKeySlots {

    /** Legacy key-slot envelope schema (v2, without authenticated header metadata). */
    const val SCHEMA_VERSION_V2 = 2
    /** Current envelope schema carrying authenticated header metadata (v3). Older app versions can't open it. */
    const val SCHEMA_VERSION = BackupCryptoEngine.SCHEMA_VERSION_V3
    private const val KEY_BYTES = 32
    private const val GCM_TAG_BITS = 128
    private const val PASSKEY_HKDF_INFO = "Intelligent Search backup passkey key v1"

    private val random = SecureRandom()

    /** A fresh random AES-256 key for one backup's settings. */
    fun newContentKey(): ByteArray = ByteArray(KEY_BYTES).also(random::nextBytes)

    /**
     * Wraps [contentKey] with [kek] as a slot of [type].
     * When [headerHash] is provided (Schema v3), authenticates both the slot type and the canonical envelope header hash
     * (`"INTELLIGENT_SEARCH_KEY_SLOT|3|<type>|<headerHash>"`); when null (legacy Schema v2), authenticates
     * `"INTELLIGENT_SEARCH_KEY_SLOT|<type>"`.
     */
    fun wrap(contentKey: ByteArray, kek: SecretKey, type: String, headerHash: String? = null): Pair<ByteArray, ByteArray> {
        val iv = BackupCryptoEngine.generateRandomIv()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, kek, GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(aad(type, headerHash))
        return iv to cipher.doFinal(contentKey)
    }

    /**
     * The content key from [slot], or an [javax.crypto.AEADBadTagException] when [kek] isn't the slot's key or when
     * the slot type or Schema v3 [headerHash] does not match.
     */
    fun unwrap(slot: KeySlot, kek: SecretKey, headerHash: String? = null): ByteArray {
        val iv = BackupCryptoEngine.decodeBase64(slot.wrapIvBase64)
        require(iv.size == 12) { "Invalid key slot IV length: ${iv.size}" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, kek, GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(aad(slot.type, headerHash))
        val key = cipher.doFinal(BackupCryptoEngine.decodeBase64(slot.wrappedKeyBase64))
        if (key.size != KEY_BYTES) {
            MemorySanitizer.wipe(key)
            throw IllegalArgumentException("Invalid content key length")
        }
        return key
    }

    /**
     * The key a passkey's PRF output ([prfOutput], 32 bytes from the authenticator) wraps backups with: HKDF-SHA256, so
     * the raw PRF output is never used as a key itself.
     */
    fun passkeyKek(prfOutput: ByteArray): SecretKey {
        require(prfOutput.size >= KEY_BYTES) { "PRF output too short" }
        val okm = hkdfSha256(ikm = prfOutput, salt = ByteArray(0), info = PASSKEY_HKDF_INFO.toByteArray(Charsets.UTF_8), length = KEY_BYTES)
        return try {
            SecretKeySpec(okm, "AES")
        } finally {
            MemorySanitizer.wipe(okm)
        }
    }

    /** HKDF (RFC 5869) with HMAC-SHA256. */
    internal fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(if (salt.isEmpty()) ByteArray(32) else salt, "HmacSHA256"))
        val prk = mac.doFinal(ikm)
        var previous = ByteArray(0)
        return try {
            mac.init(SecretKeySpec(prk, "HmacSHA256"))
            val out = ByteArray(length)
            var written = 0
            var counter = 1
            while (written < length) {
                mac.update(previous)
                mac.update(info)
                mac.update(counter.toByte())
                val next = mac.doFinal()
                MemorySanitizer.wipe(previous)
                previous = next
                val take = minOf(previous.size, length - written)
                System.arraycopy(previous, 0, out, written, take)
                written += take
                counter++
            }
            out
        } finally {
            MemorySanitizer.wipe(previous)
            MemorySanitizer.wipe(prk)
        }
    }

    /** GCM AAD for wrapping and unwrapping a key slot of [type], binding [headerHash] when non-null (Schema v3). */
    internal fun aad(type: String, headerHash: String? = null): ByteArray =
        if (headerHash != null) {
            "INTELLIGENT_SEARCH_KEY_SLOT|$SCHEMA_VERSION|$type|$headerHash".toByteArray(Charsets.UTF_8)
        } else {
            "INTELLIGENT_SEARCH_KEY_SLOT|$type".toByteArray(Charsets.UTF_8)
        }
}
