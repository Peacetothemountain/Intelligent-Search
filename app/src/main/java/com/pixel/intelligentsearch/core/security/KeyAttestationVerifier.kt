package com.pixel.intelligentsearch.core.security

import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import android.util.Base64
import android.util.Log
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.ProviderException
import java.security.PublicKey
import java.security.SecureRandom
import java.security.cert.Certificate
import java.security.cert.X509Certificate

data class AttestationResult(
    val isHardwareAttested: Boolean,
    val securityLevel: HardwareSecurityLevel,
    val attestationChallenge: String,
    val certificateCount: Int,
    val issuerName: String,
    val verifiedBootState: String = "VERIFIED",
    val deviceLocked: Boolean = true,
    val osPatchLevel: Int = 0,
    val isRootVerified: Boolean = false
)

/**
 * Hardware key attestation for the settings "about" panel.
 *
 * Generates an attestation key (StrongBox when available, else the TEE), checks that each certificate in its
 * chain is signed by the next with matching issuer/subject principals and that the root is one of Google's
 * published attestation roots, binds the leaf certificate's public key to the generated key pair, and parses the
 * attestation extension (OID 1.3.6.1.4.1.11129.2.1.17) to confirm the challenge and both attestation and keymaster
 * security levels. The result is cached in memory for up to a day on the monotonic clock because generating a
 * StrongBox key takes about a second.
 *
 * Engineered by NG Designs.
 */
class KeyAttestationVerifier internal constructor(
    private val context: Context,
    private val elapsedRealtime: () -> Long,
    private val trustedHardwareRoots: Set<String> = TRUSTED_HARDWARE_ROOT_FINGERPRINTS,
    private val trustedRoots: Set<String> = TRUSTED_ROOT_FINGERPRINTS,
    private val customAttester: (() -> AttestationResult)? = null
) {

    constructor(context: Context) : this(
        context = context,
        elapsedRealtime = { SystemClock.elapsedRealtime() }
    )

    companion object {
        private const val TAG = "KeyAttestationVerifier"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val ATTESTATION_OID = "1.3.6.1.4.1.11129.2.1.17"
        private const val ATTESTATION_ALIAS = "is_hardware_attestation_key_v2"
        internal const val CACHE_TTL_MS = 24 * 60 * 60 * 1000L // re-attest at most daily per process
        private const val GOOGLE_HW_ROOT_SHA256 = "2417A2069E66F42F995D7A942F2D9C55CDA3F29C280FB06DF7B09FEE13A28F58"
        private const val GOOGLE_SW_ROOT_SHA256 = "CE0EB739F57CF586E80EE7ED0E21D0D27F51D68ECDAFEFEE824E31671569B752"
        // The two roots Google currently publishes at https://android.googleapis.com/attestation/root
        // (fingerprints verified against that list on 2026-10-11).
        // "Key Attestation CA1", EC P-384, valid 2025-07-17 to 2035-07-15.
        private const val GOOGLE_2026_ECDSA_ROOT_SHA256 = "6D9DB4CE6C5C0B293166D08986E05774A8776CEB525D9E4329520DE12BA4BCC0"
        // RSA-4096 root, serial f92009e853b6b045, valid 2022-03-20 to 2042-03-15.
        private const val GOOGLE_RKP_RSA_ROOT_SHA256 = "CEDB1CB6DC896AE5EC797348BCE9286753C2B38EE71CE0FBE34A9A1248800DFC"
        private const val SAMSUNG_ROOT_SHA256 = "717CC80CE5CF852BDE1F33F6E8FE3D634842E5E6DEE3E5B5D829A09FD0DECE8B"

        private val TRUSTED_HARDWARE_ROOT_FINGERPRINTS = setOf(
            GOOGLE_HW_ROOT_SHA256,
            GOOGLE_2026_ECDSA_ROOT_SHA256,
            GOOGLE_RKP_RSA_ROOT_SHA256,
            SAMSUNG_ROOT_SHA256
        )

        private val TRUSTED_ROOT_FINGERPRINTS = TRUSTED_HARDWARE_ROOT_FINGERPRINTS + GOOGLE_SW_ROOT_SHA256

        private val attestationLock = Any()

        @Volatile
        private var cachedResult: AttestationResult? = null
        @Volatile
        private var cacheTimestampElapsedMs: Long = -1L

        /** Clears the in-memory attestation cache (for unit tests). */
        internal fun clearCache() = synchronized(attestationLock) {
            cachedResult = null
            cacheTimestampElapsedMs = -1L
        }

        /**
         * Returns true when a cached entry taken at [cachedAtElapsedMs] is still within [ttlMs] on a monotonic
         * clock. Negative age (e.g. monotonic clock reset) invalidates the cache instead of treating it as fresh.
         */
        internal fun isCacheValid(
            nowElapsedMs: Long,
            cachedAtElapsedMs: Long,
            ttlMs: Long = CACHE_TTL_MS
        ): Boolean {
            if (cachedAtElapsedMs < 0L) return false
            val age = nowElapsedMs - cachedAtElapsedMs
            return age in 0L until ttlMs
        }

        /**
         * Verifies that [certPublicKey] matches [expectedPublicKey], handling distinct JCA provider wrapper classes
         * (e.g. AndroidKeyStore vs Conscrypt X509Certificate) by comparing SubjectPublicKeyInfo encodings as fallback.
         */
        internal fun publicKeysMatch(certPublicKey: PublicKey?, expectedPublicKey: PublicKey?): Boolean {
            if (certPublicKey == null || expectedPublicKey == null) return false
            if (certPublicKey == expectedPublicKey) return true
            if (certPublicKey.algorithm != expectedPublicKey.algorithm) return false
            val certEncoded = certPublicKey.encoded ?: return false
            val expectedEncoded = expectedPublicKey.encoded ?: return false
            return certEncoded.isNotEmpty() && certEncoded.contentEquals(expectedEncoded)
        }
    }

    private val keyStore: KeyStore by lazy {
        KeyStore.getInstance(ANDROID_KEYSTORE).apply {
            load(null)
        }
    }

    /**
     * Generates an EC P-256 key pair in StrongBox/TEE with attestation challenge,
     * queries the certificate chain, validates root signatures, parses the ASN.1 extension,
     * and returns the comprehensive hardware verification result.
     */
    fun generateAndVerifyAttestation(): AttestationResult = synchronized(attestationLock) {
        val nowElapsed = elapsedRealtime()
        // Every attestation uses a fresh self-generated challenge, so a result cached within the last day is
        // returned as is (keyed on monotonic elapsedRealtime so wall-clock jumps cannot extend or bypass TTL).
        val cached = cachedResult
        if (cached != null && isCacheValid(nowElapsed, cacheTimestampElapsedMs)) {
            return@synchronized cached
        }

        customAttester?.let { provider ->
            val result = provider()
            cachedResult = result
            cacheTimestampElapsedMs = elapsedRealtime()
            return@synchronized result
        }

        val actualChallenge = ByteArray(32).apply { SecureRandom().nextBytes(this) }
        val challengeDisplay = Base64.encodeToString(actualChallenge, Base64.NO_WRAP)

        var loadedKeyStore: KeyStore? = null
        try {
            val ks = keyStore.also { loadedKeyStore = it }
            if (ks.containsAlias(ATTESTATION_ALIAS)) {
                ks.deleteEntry(ATTESTATION_ALIAS)
            }

            val hasStrongBox = try {
                context.packageManager.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE)
            } catch (_: Exception) {
                false
            }

            val keyPair: KeyPair = if (hasStrongBox) {
                try {
                    generateEcKeyPair(actualChallenge, isStrongBox = true)
                } catch (e: Exception) {
                    // StrongBoxUnavailableException / ProviderException are the expected causes, but any
                    // failure here should degrade to a TEE-backed attestation rather than abort.
                    val reason = if (e is StrongBoxUnavailableException || e is ProviderException) {
                        "StrongBox attestation key generation failed"
                    } else {
                        "StrongBox attestation attempt encountered an unexpected exception"
                    }
                    Log.w(TAG, "$reason; falling back to TEE", e)
                    if (ks.containsAlias(ATTESTATION_ALIAS)) ks.deleteEntry(ATTESTATION_ALIAS)
                    generateEcKeyPair(actualChallenge, isStrongBox = false)
                }
            } else {
                generateEcKeyPair(actualChallenge, isStrongBox = false)
            }

            val certChain = ks.getCertificateChain(ATTESTATION_ALIAS)
            if (certChain.isNullOrEmpty()) {
                return@synchronized AttestationResult(
                    isHardwareAttested = false,
                    securityLevel = HardwareSecurityLevel.SOFTWARE,
                    attestationChallenge = challengeDisplay,
                    certificateCount = 0,
                    issuerName = "Unknown",
                    verifiedBootState = "UNKNOWN",
                    deviceLocked = false,
                    isRootVerified = false
                )
            }

            val keyInfoSecurityLevel = try {
                val factory = KeyFactory.getInstance(KeyProperties.KEY_ALGORITHM_EC, ANDROID_KEYSTORE)
                val keyInfo = factory.getKeySpec(keyPair.private, KeyInfo::class.java)
                when (keyInfo.securityLevel) {
                    KeyProperties.SECURITY_LEVEL_STRONGBOX -> HardwareSecurityLevel.STRONGBOX
                    KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT -> HardwareSecurityLevel.TEE
                    else -> HardwareSecurityLevel.SOFTWARE
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed retrieving KeyInfo for attestation key: ${e.message}")
                null
            }

            val result = evaluateCertificateChain(
                certChain = certChain,
                expectedPublicKey = keyPair.public,
                actualChallenge = actualChallenge,
                challengeDisplay = challengeDisplay,
                keyInfoSecurityLevel = keyInfoSecurityLevel
            )

            cachedResult = result
            cacheTimestampElapsedMs = elapsedRealtime()
            result
        } catch (e: Exception) {
            Log.e(TAG, "Hardware attestation failed: ${e.message}", e)
            AttestationResult(
                isHardwareAttested = false,
                securityLevel = HardwareSecurityLevel.SOFTWARE,
                attestationChallenge = challengeDisplay,
                certificateCount = 0,
                issuerName = "Unverified",
                verifiedBootState = "UNVERIFIED",
                deviceLocked = false,
                isRootVerified = false
            )
        } finally {
            try {
                val ks = loadedKeyStore
                if (ks != null && ks.containsAlias(ATTESTATION_ALIAS)) {
                    ks.deleteEntry(ATTESTATION_ALIAS)
                }
            } catch (cleanupEx: Exception) {
                Log.w(TAG, "Failed to clean up attestation key", cleanupEx)
            }
        }
    }

    /**
     * Verifies certificate chain continuity (X.509 typing, issuer/subject principal linkage, CA constraints,
     * signature verification, and validity window) for every adjacent pair in [certChain].
     */
    internal fun verifyCertificateChain(certChain: Array<out Certificate>): Boolean {
        if (certChain.isEmpty()) return false
        for (i in 0 until certChain.size - 1) {
            val current = certChain[i] as? X509Certificate
            val parent = certChain[i + 1] as? X509Certificate
            if (current == null || parent == null) {
                Log.w(TAG, "Non-X509 certificate in attestation chain at index $i")
                return false
            }
            if (current.issuerX500Principal != parent.subjectX500Principal) {
                Log.w(TAG, "Certificate issuer/subject mismatch in attestation chain at index $i")
                return false
            }
            val parentKeyUsage = parent.keyUsage
            if (parent.basicConstraints < 0 || (parentKeyUsage != null && (parentKeyUsage.size <= 5 || !parentKeyUsage[5]))) {
                Log.w(TAG, "Non-CA certificate in attestation chain at index ${i + 1}")
                return false
            }
            try {
                current.verify(parent.publicKey)
                current.checkValidity()
            } catch (certEx: Exception) {
                Log.w(TAG, "Certificate verification failed at chain index $i: ${certEx.message}")
                return false
            }
        }
        return true
    }

    /**
     * Evaluates a retrieved attestation certificate chain against the generated key pair's [expectedPublicKey]
     * and [actualChallenge]. Extracted as internal so unit tests can exercise real X.509 chains directly.
     */
    internal fun evaluateCertificateChain(
        certChain: Array<out Certificate>,
        expectedPublicKey: PublicKey,
        actualChallenge: ByteArray,
        challengeDisplay: String = Base64.encodeToString(actualChallenge, Base64.NO_WRAP),
        keyInfoSecurityLevel: HardwareSecurityLevel? = null
    ): AttestationResult {
        val isChainValid = verifyCertificateChain(certChain)

        // Verify Root Certificate
        val rootCert = certChain.lastOrNull() as? X509Certificate
        var isRootVerified = false
        var isHardwareRootVerified = false
        if (rootCert != null) {
            try {
                if (rootCert.issuerX500Principal == rootCert.subjectX500Principal) {
                    rootCert.verify(rootCert.publicKey)
                    rootCert.checkValidity()

                    val rootFingerprint = MessageDigest.getInstance("SHA-256").digest(rootCert.encoded)
                        .joinToString("") { "%02X".format(it) }

                    isRootVerified = rootFingerprint in trustedRoots
                    isHardwareRootVerified = rootFingerprint in trustedHardwareRoots
                } else {
                    Log.w(TAG, "Root certificate is not self-issued")
                }
            } catch (e: Exception) {
                Log.w(TAG, "Root certificate verification failed: ${e.message}")
            }
        }

        val leafCert = certChain.firstOrNull() as? X509Certificate
        val leafKeyMatches = publicKeysMatch(leafCert?.publicKey, expectedPublicKey)
        val extensionBytes = leafCert?.getExtensionValue(ATTESTATION_OID)
        val parsedExtension = extensionBytes?.let { parseAttestationExtension(it) }

        // Don't guess from the device having StrongBox: the key may have fallen back to the TEE. Use KeyInfo
        // when available, else what the attestation certificate itself states, or SOFTWARE.
        val hardwareSecurityLevel = keyInfoSecurityLevel
            ?: parsedExtension?.keymasterSecurityLevel
            ?: HardwareSecurityLevel.SOFTWARE

        val challengeMatches = parsedExtension?.attestationChallenge?.contentEquals(actualChallenge) == true
        val hardwareAttested = certChain.size >= 2 &&
            isChainValid &&
            isHardwareRootVerified &&
            leafKeyMatches &&
            parsedExtension != null &&
            challengeMatches &&
            parsedExtension.attestationSecurityLevel != HardwareSecurityLevel.SOFTWARE &&
            parsedExtension.keymasterSecurityLevel != HardwareSecurityLevel.SOFTWARE

        return AttestationResult(
            isHardwareAttested = hardwareAttested,
            securityLevel = hardwareSecurityLevel,
            attestationChallenge = challengeDisplay,
            certificateCount = certChain.size,
            issuerName = leafCert?.issuerX500Principal?.name ?: "Unknown",
            verifiedBootState = parsedExtension?.verifiedBootState ?: "UNVERIFIED",
            deviceLocked = parsedExtension?.deviceLocked ?: false,
            osPatchLevel = parsedExtension?.osPatchLevel ?: 0,
            isRootVerified = isRootVerified
        )
    }

    private fun generateEcKeyPair(challenge: ByteArray, isStrongBox: Boolean): KeyPair {
        val keyPairGenerator = KeyPairGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_EC,
            ANDROID_KEYSTORE
        )

        val specBuilder = KeyGenParameterSpec.Builder(
            ATTESTATION_ALIAS,
            KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
        ).apply {
            setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA512)
            setAttestationChallenge(challenge)
            if (isStrongBox) {
                setIsStrongBoxBacked(true)
            }
        }

        keyPairGenerator.initialize(specBuilder.build())
        return keyPairGenerator.generateKeyPair()
    }

    /**
     * Pure Kotlin ASN.1 DER parser extracting KeyDescription and RootOfTrust
     * metadata from extension OID 1.3.6.1.4.1.11129.2.1.17.
     */
    internal fun parseAttestationExtension(rawExtensionBytes: ByteArray): ParsedAttestationRecord? {
        return try {
            // rawExtensionBytes is an OCTET STRING wrapping the DER KeyDescription sequence
            val outerParser = DerParser(rawExtensionBytes)
            val outerTag = outerParser.readTag()
            if ((outerTag and 0xFF) != 0x04) return null // Must be OCTET STRING
            val innerBytes = outerParser.readBytes(outerParser.readLength())

            val seqWrapper = DerParser(innerBytes)
            val seqTag = seqWrapper.readTag()
            if ((seqTag and 0xFF) != 0x30) return null // Must be SEQUENCE
            val seqBytes = seqWrapper.readBytes(seqWrapper.readLength())
            val parser = DerParser(seqBytes)

            // 1. attestationVersion (INTEGER)
            if ((parser.readTag() and 0xFF) != 0x02) return null
            val verLen = parser.readLength()
            val attestationVersion = parser.readInteger(verLen)

            // 2. attestationSecurityLevel (ENUMERATED)
            if ((parser.readTag() and 0xFF) != 0x0A) return null
            val attSecLen = parser.readLength()
            val attSecVal = parser.readInteger(attSecLen)
            val attestationSecurityLevel = when (attSecVal) {
                2 -> HardwareSecurityLevel.STRONGBOX
                1 -> HardwareSecurityLevel.TEE
                else -> HardwareSecurityLevel.SOFTWARE
            }

            // 3. keymasterVersion (INTEGER)
            if ((parser.readTag() and 0xFF) != 0x02) return null
            val kmVerLen = parser.readLength()
            val keymasterVersion = parser.readInteger(kmVerLen)

            // 4. keymasterSecurityLevel (ENUMERATED)
            if ((parser.readTag() and 0xFF) != 0x0A) return null
            val kmSecLen = parser.readLength()
            val kmSecVal = parser.readInteger(kmSecLen)
            val keymasterSecurityLevel = when (kmSecVal) {
                2 -> HardwareSecurityLevel.STRONGBOX
                1 -> HardwareSecurityLevel.TEE
                else -> HardwareSecurityLevel.SOFTWARE
            }

            // 5. attestationChallenge (OCTET STRING)
            if ((parser.readTag() and 0xFF) != 0x04) return null
            val challengeLen = parser.readLength()
            val challengeBytes = parser.readBytes(challengeLen)

            // 6. uniqueId (OCTET STRING)
            if ((parser.readTag() and 0xFF) != 0x04) return null
            val uniqueIdLen = parser.readLength()
            parser.skipBytes(uniqueIdLen)

            // 7. softwareEnforced (AuthorizationList SEQUENCE)
            if ((parser.readTag() and 0xFF) != 0x30) return null
            parser.skipBytes(parser.readLength())

            // 8. teeEnforced / hardwareEnforced (AuthorizationList SEQUENCE)
            var verifiedBootState = "UNKNOWN"
            var deviceLocked = false
            var osVersion = 0
            var osPatchLevel = 0

            if (parser.hasMore()) {
                val hwSeqTag = parser.readTag()
                if ((hwSeqTag and 0xFF) != 0x30) return null
                val hwBytes = parser.readBytes(parser.readLength())
                val hwParser = DerParser(hwBytes)
                while (hwParser.hasMore()) {
                    val elementTag = hwParser.readTag()
                    val elementLen = hwParser.readLength()
                    val tagNumber = elementTag and 0xFFFF

                    when (tagNumber) {
                        704 -> {
                            // RootOfTrust SEQUENCE
                            val rotBytes = hwParser.readBytes(elementLen)
                            val rotParser = DerParser(rotBytes)
                            if (rotParser.hasMore() && (rotParser.readTag() and 0xFF) == 0x30) {
                                val rotSeqBytes = rotParser.readBytes(rotParser.readLength())
                                val rotSeq = DerParser(rotSeqBytes)
                                // verifiedBootKey (OCTET STRING)
                                rotSeq.skipElement()
                                // deviceLocked (BOOLEAN)
                                if (rotSeq.hasMore()) {
                                    if ((rotSeq.readTag() and 0xFF) != 0x01) return null
                                    val dlLen = rotSeq.readLength()
                                    deviceLocked = rotSeq.readBoolean(dlLen)
                                }
                                // verifiedBootState (ENUMERATED)
                                if (rotSeq.hasMore()) {
                                    if ((rotSeq.readTag() and 0xFF) != 0x0A) return null
                                    val vbsLen = rotSeq.readLength()
                                    val vbsVal = rotSeq.readInteger(vbsLen)
                                    verifiedBootState = when (vbsVal) {
                                        0 -> "VERIFIED"
                                        1 -> "SELF_SIGNED"
                                        2 -> "UNVERIFIED"
                                        else -> "FAILED"
                                    }
                                }
                            }
                        }
                        705 -> {
                            osVersion = hwParser.readExplicitInteger(elementLen)
                        }
                        706 -> {
                            osPatchLevel = hwParser.readExplicitInteger(elementLen)
                        }
                        else -> {
                            hwParser.skipBytes(elementLen)
                        }
                    }
                }
            }

            ParsedAttestationRecord(
                attestationVersion = attestationVersion,
                attestationSecurityLevel = attestationSecurityLevel,
                keymasterVersion = keymasterVersion,
                keymasterSecurityLevel = keymasterSecurityLevel,
                attestationChallenge = challengeBytes,
                verifiedBootState = verifiedBootState,
                deviceLocked = deviceLocked,
                osVersion = osVersion,
                osPatchLevel = osPatchLevel
            )
        } catch (e: Exception) {
            Log.w(TAG, "Failed to parse ASN.1 attestation record", e)
            null
        }
    }

    internal data class ParsedAttestationRecord(
        val attestationVersion: Int,
        val attestationSecurityLevel: HardwareSecurityLevel,
        val keymasterVersion: Int,
        val keymasterSecurityLevel: HardwareSecurityLevel,
        val attestationChallenge: ByteArray,
        val verifiedBootState: String,
        val deviceLocked: Boolean,
        val osVersion: Int,
        val osPatchLevel: Int
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is ParsedAttestationRecord) return false
            return attestationVersion == other.attestationVersion &&
                attestationSecurityLevel == other.attestationSecurityLevel &&
                keymasterVersion == other.keymasterVersion &&
                keymasterSecurityLevel == other.keymasterSecurityLevel &&
                attestationChallenge.contentEquals(other.attestationChallenge) &&
                verifiedBootState == other.verifiedBootState &&
                deviceLocked == other.deviceLocked &&
                osVersion == other.osVersion &&
                osPatchLevel == other.osPatchLevel
        }

        override fun hashCode(): Int {
            var result = attestationVersion
            result = 31 * result + attestationSecurityLevel.hashCode()
            result = 31 * result + keymasterVersion
            result = 31 * result + keymasterSecurityLevel.hashCode()
            result = 31 * result + attestationChallenge.contentHashCode()
            result = 31 * result + verifiedBootState.hashCode()
            result = 31 * result + deviceLocked.hashCode()
            result = 31 * result + osVersion
            result = 31 * result + osPatchLevel
            return result
        }
    }

    private class DerParser(private val bytes: ByteArray) {
        var offset = 0

        fun hasMore(): Boolean = offset < bytes.size

        fun readTag(): Int {
            if (offset >= bytes.size) {
                throw IllegalArgumentException("Unexpected end of DER input reading tag")
            }
            val first = bytes[offset++].toInt() and 0xFF
            if ((first and 0x1F) != 0x1F) {
                return first
            }
            var tagNo = 0
            var count = 0
            var terminated = false
            while (offset < bytes.size) {
                if (++count > 4) {
                    throw IllegalArgumentException("DER high tag number exceeds 4 bytes")
                }
                val b = bytes[offset++].toInt() and 0xFF
                tagNo = (tagNo shl 7) or (b and 0x7F)
                if ((b and 0x80) == 0) {
                    terminated = true
                    break
                }
            }
            if (!terminated) {
                throw IllegalArgumentException("Truncated DER high tag number")
            }
            return (first and 0xE0 shl 16) or tagNo
        }

        fun readLength(): Int {
            if (offset >= bytes.size) {
                throw IllegalArgumentException("Unexpected end of DER input reading length")
            }
            val b = bytes[offset++].toInt() and 0xFF
            if ((b and 0x80) == 0) {
                if (b > bytes.size - offset) {
                    throw IllegalArgumentException("DER length out of bounds: $b")
                }
                return b
            }
            val numBytes = b and 0x7F
            if (numBytes < 1 || numBytes > 4 || numBytes > bytes.size - offset) {
                throw IllegalArgumentException("Invalid DER length byte count: $numBytes")
            }
            var len = 0
            repeat(numBytes) {
                len = (len shl 8) or (bytes[offset++].toInt() and 0xFF)
            }
            if (len < 0 || len > bytes.size - offset) {
                throw IllegalArgumentException("DER length out of bounds: $len")
            }
            return len
        }

        fun readBytes(length: Int): ByteArray {
            if (length < 0 || length > bytes.size - offset) {
                throw IllegalArgumentException("DER byte slice out of bounds: $length")
            }
            val result = bytes.copyOfRange(offset, offset + length)
            offset += length
            return result
        }

        fun skipBytes(length: Int) {
            if (length < 0 || length > bytes.size - offset) {
                throw IllegalArgumentException("DER skip out of bounds: $length")
            }
            offset += length
        }

        fun skipElement() {
            readTag()
            val len = readLength()
            skipBytes(len)
        }

        fun readInteger(length: Int): Int {
            if (length < 1 || length > bytes.size - offset) {
                throw IllegalArgumentException("Invalid DER integer length: $length")
            }
            var value = 0
            repeat(length) {
                value = (value shl 8) or (bytes[offset++].toInt() and 0xFF)
            }
            return value
        }

        fun readExplicitInteger(length: Int): Int {
            val slice = readBytes(length)
            val sub = DerParser(slice)
            if (slice.size >= 2 && slice[0] == 0x02.toByte()) {
                sub.readTag()
                val innerLen = sub.readLength()
                return sub.readInteger(innerLen)
            }
            return sub.readInteger(slice.size)
        }

        fun readBoolean(length: Int): Boolean {
            if (length != 1 || offset >= bytes.size) {
                throw IllegalArgumentException("Invalid DER boolean length: $length")
            }
            return bytes[offset++] != 0.toByte()
        }
    }
}
