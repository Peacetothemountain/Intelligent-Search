package com.pixel.intelligentsearch.core.backup

import com.pixel.intelligentsearch.core.security.MemorySanitizer
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

object BackupCryptoEngine {

    const val SCHEMA_VERSION_V3 = 3
    private const val GCM_IV_LENGTH_BYTES = 12
    private const val GCM_TAG_LENGTH_BITS = 128
    const val LEGACY_PBKDF2_ITERATIONS = 65536
    const val PBKDF2_ITERATIONS = 600_000
    internal const val MIN_ACCEPTED_ITERATIONS = 10_000
    private const val MAX_ACCEPTED_ITERATIONS = 5_000_000
    private const val PBKDF2_KEY_LENGTH_BITS = 256
    private const val SALT_LENGTH_BYTES = 16

    private val secureRandom = SecureRandom()

    fun deriveKeyFromPassphrase(passphrase: CharArray, salt: ByteArray, iterations: Int = PBKDF2_ITERATIONS): SecretKey {
        require(iterations in MIN_ACCEPTED_ITERATIONS..MAX_ACCEPTED_ITERATIONS) { "Unsupported KDF iteration count" }
        val spec = PBEKeySpec(passphrase, salt, iterations, PBKDF2_KEY_LENGTH_BITS)
        var keyBytes: ByteArray? = null
        try {
            keyBytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            return SecretKeySpec(keyBytes, "AES")
        } finally {
            // PBEKeySpec keeps its own copy of the passphrase; wipe it and intermediate keyBytes as soon as the key is derived.
            spec.clearPassword()
            MemorySanitizer.wipe(keyBytes)
        }
    }

    fun generateRandomSalt(): ByteArray {
        val salt = ByteArray(SALT_LENGTH_BYTES)
        secureRandom.nextBytes(salt)
        return salt
    }

    fun generateRandomIv(): ByteArray {
        val iv = ByteArray(GCM_IV_LENGTH_BYTES)
        secureRandom.nextBytes(iv)
        return iv
    }

    fun encryptPayload(
        plainTextJson: String,
        secretKey: SecretKey,
        iv: ByteArray,
        aad: ByteArray? = null
    ): ByteArray {
        require(iv.size == GCM_IV_LENGTH_BYTES) { "Invalid GCM IV length: ${iv.size}" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        val gcmSpec = GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey, gcmSpec)
        if (aad != null) cipher.updateAAD(aad)
        return cipher.doFinal(plainTextJson.toByteArray(Charsets.UTF_8))
    }

    /**
     * Encrypts with a cipher-generated IV, as required for Android Keystore keys created with
     * randomized encryption. Returns the IV and the ciphertext.
     */
    fun encryptPayloadWithGeneratedIv(
        plainTextJson: String,
        secretKey: SecretKey,
        aad: ByteArray? = null
    ): Pair<ByteArray, ByteArray> {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        if (aad != null) cipher.updateAAD(aad)
        val cipherBytes = cipher.doFinal(plainTextJson.toByteArray(Charsets.UTF_8))
        return cipher.iv to cipherBytes
    }

    fun decryptPayload(
        cipherBytes: ByteArray,
        secretKey: SecretKey,
        iv: ByteArray,
        aad: ByteArray? = null
    ): String {
        require(iv.size == GCM_IV_LENGTH_BYTES) { "Invalid GCM IV length: ${iv.size}" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        val gcmSpec = GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv)
        cipher.init(Cipher.DECRYPT_MODE, secretKey, gcmSpec)
        if (aad != null) cipher.updateAAD(aad)
        val decryptedBytes = cipher.doFinal(cipherBytes)
        return String(decryptedBytes, Charsets.UTF_8)
    }

    private val HEX_CHARS = "0123456789abcdef".toCharArray()

    fun calculateSha256(data: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val hash = digest.digest(data)
        val out = CharArray(hash.size * 2)
        for (i in hash.indices) {
            val v = hash[i].toInt() and 0xFF
            out[i * 2] = HEX_CHARS[v ushr 4]
            out[i * 2 + 1] = HEX_CHARS[v and 0x0F]
        }
        return String(out)
    }

    /**
     * Cleartext descriptor of one key slot for Schema v3 header authentication.
     * Excludes wrap IV and wrapped key bytes so the header hash can be bound into slot wrapping AAD.
     */
    data class HeaderSlotDescriptor(
        val type: String,
        val credentialId: String? = null,
        val rpId: String? = null,
        val prfSaltBase64: String? = null,
        val kdf: KdfMetadata? = null
    )

    /**
     * Canonical deterministic SHA-256 hex digest of all cleartext Schema v3 envelope metadata.
     * Every field is UTF-8 length-prefixed to prevent delimiter collisions, and slot descriptors are sorted
     * lexicographically so JSON key-slot ordering does not affect authentication.
     */
    fun computeHeaderHash(
        schemaVersion: Int,
        kdf: KdfMetadata?,
        isHardwareBacked: Boolean,
        hardwareChip: String?,
        deviceModel: String?,
        timestampMs: Long,
        slots: List<HeaderSlotDescriptor> = emptyList()
    ): String {
        val md = MessageDigest.getInstance("SHA-256")
        fun feed(value: String) {
            val bytes = value.toByteArray(Charsets.UTF_8)
            md.update((bytes.size ushr 24).toByte())
            md.update((bytes.size ushr 16).toByte())
            md.update((bytes.size ushr 8).toByte())
            md.update(bytes.size.toByte())
            md.update(bytes)
        }
        fun norm(value: String?): String = value?.takeIf { it.isNotBlank() } ?: ""

        feed(schemaVersion.toString())
        feed(norm(kdf?.algorithm))
        feed(kdf?.iterations?.toString() ?: "")
        feed(norm(kdf?.saltBase64))
        feed(kdf?.keyLengthBits?.toString() ?: "")
        feed(isHardwareBacked.toString())
        feed(norm(hardwareChip))
        feed(norm(deviceModel))
        feed(timestampMs.toString())

        val canonicalSlots = slots.map { slot ->
            listOf(
                norm(slot.type),
                norm(slot.credentialId),
                norm(slot.rpId),
                norm(slot.prfSaltBase64),
                norm(slot.kdf?.algorithm),
                slot.kdf?.iterations?.toString() ?: "",
                norm(slot.kdf?.saltBase64),
                slot.kdf?.keyLengthBits?.toString() ?: ""
            )
        }.sortedWith { a, b ->
            var cmp = 0
            for (i in a.indices) {
                cmp = a[i].compareTo(b[i])
                if (cmp != 0) break
            }
            cmp
        }
        feed(canonicalSlots.size.toString())
        for (fields in canonicalSlots) {
            for (field in fields) feed(field)
        }

        val hash = md.digest()
        val out = CharArray(hash.size * 2)
        for (i in hash.indices) {
            val v = hash[i].toInt() and 0xFF
            out[i * 2] = HEX_CHARS[v ushr 4]
            out[i * 2 + 1] = HEX_CHARS[v and 0x0F]
        }
        return String(out)
    }

    /** Recomputes the canonical Schema v3 header hash from a parsed [EncryptedBackupEnvelope]. */
    fun computeHeaderHash(envelope: EncryptedBackupEnvelope): String = computeHeaderHash(
        schemaVersion = envelope.schemaVersion,
        kdf = envelope.kdf,
        isHardwareBacked = envelope.isHardwareBacked,
        hardwareChip = envelope.hardwareChip,
        deviceModel = envelope.deviceModel,
        timestampMs = envelope.timestampMs,
        slots = envelope.keySlots.map { slot ->
            HeaderSlotDescriptor(
                type = slot.type,
                credentialId = slot.credentialId,
                rpId = slot.rpId,
                prfSaltBase64 = slot.prfSaltBase64,
                kdf = slot.kdf
            )
        }
    )

    /** GCM AAD for Schema v3 payload encryption and decryption. */
    fun v3PayloadAad(headerHash: String): ByteArray =
        "INTELLIGENT_SEARCH_ENCRYPTED_BACKUP|$SCHEMA_VERSION_V3|$headerHash".toByteArray(Charsets.UTF_8)

    /** Standard alphabet without line breaks, byte-identical to android.util.Base64.NO_WRAP. */
    fun encodeBase64(bytes: ByteArray): String = java.util.Base64.getEncoder().encodeToString(bytes)

    /** The MIME decoder tolerates line breaks or stray whitespace a text editor may add to a backup file. */
    fun decodeBase64(str: String): ByteArray = java.util.Base64.getMimeDecoder().decode(str)
}
