package com.pixel.intelligentsearch.core.security

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.Signature
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import javax.security.auth.x500.X500Principal

/**
 * Unit tests for [KeyAttestationVerifier]: ASN.1/DER KeyDescription parsing, security-level consistency,
 * leaf public-key binding, X.509 issuer/subject chain validation, and monotonic cache TTL handling.
 */
@RunWith(RobolectricTestRunner::class)
class KeyAttestationVerifierTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        KeyAttestationVerifier.clearCache()
    }

    @After
    fun tearDown() {
        KeyAttestationVerifier.clearCache()
    }

    // -------------------------------------------------------------------------
    // ASN.1 / DER KeyDescription parsing
    // -------------------------------------------------------------------------

    @Test
    fun parseValidStrongBoxAttestationExtension() {
        val challenge = "challenge-strongbox-0123456789ab".toByteArray(Charsets.UTF_8)
        val ext = buildAttestationExtension(
            attestationVersion = 4,
            attestationSecurityLevel = 2, // STRONGBOX
            keymasterVersion = 41,
            keymasterSecurityLevel = 2, // STRONGBOX
            challenge = challenge,
            deviceLocked = true,
            verifiedBootState = 0, // VERIFIED
            osVersion = 160000,
            osPatchLevel = 202612
        )

        val verifier = KeyAttestationVerifier(context)
        val parsed = verifier.parseAttestationExtension(ext)

        assertNotNull(parsed)
        assertEquals(4, parsed!!.attestationVersion)
        assertEquals(HardwareSecurityLevel.STRONGBOX, parsed.attestationSecurityLevel)
        assertEquals(41, parsed.keymasterVersion)
        assertEquals(HardwareSecurityLevel.STRONGBOX, parsed.keymasterSecurityLevel)
        assertArrayEquals(challenge, parsed.attestationChallenge)
        assertTrue(parsed.deviceLocked)
        assertEquals("VERIFIED", parsed.verifiedBootState)
        assertEquals(160000, parsed.osVersion)
        assertEquals(202612, parsed.osPatchLevel)
    }

    @Test
    fun parseValidTeeAndBootStates() {
        val verifier = KeyAttestationVerifier(context)
        val challenge = byteArrayOf(1, 2, 3, 4)

        val selfSigned = verifier.parseAttestationExtension(
            buildAttestationExtension(
                attestationSecurityLevel = 1,
                keymasterSecurityLevel = 1,
                challenge = challenge,
                deviceLocked = false,
                verifiedBootState = 1
            )
        )
        assertNotNull(selfSigned)
        assertEquals(HardwareSecurityLevel.TEE, selfSigned!!.attestationSecurityLevel)
        assertEquals(HardwareSecurityLevel.TEE, selfSigned.keymasterSecurityLevel)
        assertFalse(selfSigned.deviceLocked)
        assertEquals("SELF_SIGNED", selfSigned.verifiedBootState)

        val unverified = verifier.parseAttestationExtension(
            buildAttestationExtension(
                attestationSecurityLevel = 0,
                keymasterSecurityLevel = 0,
                challenge = challenge,
                deviceLocked = false,
                verifiedBootState = 2
            )
        )
        assertNotNull(unverified)
        assertEquals(HardwareSecurityLevel.SOFTWARE, unverified!!.attestationSecurityLevel)
        assertEquals(HardwareSecurityLevel.SOFTWARE, unverified.keymasterSecurityLevel)
        assertEquals("UNVERIFIED", unverified.verifiedBootState)

        val failed = verifier.parseAttestationExtension(
            buildAttestationExtension(
                attestationSecurityLevel = 1,
                keymasterSecurityLevel = 1,
                challenge = challenge,
                deviceLocked = false,
                verifiedBootState = 3
            )
        )
        assertNotNull(failed)
        assertEquals("FAILED", failed!!.verifiedBootState)
    }

    @Test
    fun parseRejectsEmptyTruncatedAndMalformedDerInputs() {
        val verifier = KeyAttestationVerifier(context)
        val valid = buildAttestationExtension(
            attestationSecurityLevel = 2,
            keymasterSecurityLevel = 2,
            challenge = byteArrayOf(9, 8, 7, 6)
        )

        // Empty input
        assertNull(verifier.parseAttestationExtension(ByteArray(0)))

        // Truncated at every prefix length of a valid extension
        for (len in 1 until valid.size) {
            val truncated = valid.copyOf(len)
            assertNull("Expected null for truncated prefix len=$len", verifier.parseAttestationExtension(truncated))
        }

        // Wrong outer tag (SEQUENCE instead of OCTET STRING)
        assertNull(verifier.parseAttestationExtension(derTlv(0x30, byteArrayOf(0x02, 0x01, 0x01))))

        // Wrong inner tag (INTEGER instead of SEQUENCE)
        assertNull(verifier.parseAttestationExtension(derTlv(0x04, derTlv(0x02, byteArrayOf(0x01)))))

        // Indefinite DER length (0x80)
        assertNull(verifier.parseAttestationExtension(byteArrayOf(0x04, 0x80.toByte(), 0x30, 0x00)))

        // Multi-byte length count > 4 (0x85)
        assertNull(verifier.parseAttestationExtension(byteArrayOf(0x04, 0x85.toByte(), 0, 0, 0, 0, 1, 0)))

        // Length exceeding remaining bytes
        assertNull(verifier.parseAttestationExtension(byteArrayOf(0x04, 0x40, 0x30, 0x01, 0x00)))

        // Negative 4-byte length overflow (0x84 0xFF 0xFF 0xFF 0xFF)
        assertNull(
            verifier.parseAttestationExtension(
                byteArrayOf(0x04, 0x84.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte())
            )
        )

        // Truncated high-tag number inside teeEnforced (0xBF 0x85 with no terminating byte)
        val badHwAuth = derTlv(0x30, byteArrayOf(0xBF.toByte(), 0x85.toByte()))
        val seqWithBadHighTag = derTlv(
            0x30,
            concat(
                derInt(4),
                derEnum(2),
                derInt(41),
                derEnum(2),
                derTlv(0x04, byteArrayOf(1, 2)),
                derTlv(0x04, ByteArray(0)),
                derTlv(0x30, ByteArray(0)),
                badHwAuth
            )
        )
        assertNull(verifier.parseAttestationExtension(derTlv(0x04, seqWithBadHighTag)))

        // Zero-length INTEGER in attestationVersion (invalid DER)
        val zeroLenIntSeq = derTlv(
            0x30,
            concat(
                derTlv(0x02, ByteArray(0)),
                derEnum(2),
                derInt(41),
                derEnum(2),
                derTlv(0x04, byteArrayOf(1)),
                derTlv(0x04, ByteArray(0)),
                derTlv(0x30, ByteArray(0)),
                derTlv(0x30, ByteArray(0))
            )
        )
        assertNull(verifier.parseAttestationExtension(derTlv(0x04, zeroLenIntSeq)))
    }

    // -------------------------------------------------------------------------
    // Full chain + keymaster level + leaf key binding + issuer/subject checks
    // -------------------------------------------------------------------------

    @Test
    fun validHardwareAttestationChainSucceeds() {
        val rootKp = generateEcKeyPair()
        val interKp = generateEcKeyPair()
        val leafKp = generateEcKeyPair()
        val challenge = "fresh-challenge-32-bytes-0123456".toByteArray(Charsets.UTF_8)

        val rootDn = X500Principal("CN=Test Hardware Root CA")
        val interDn = X500Principal("CN=Test Attestation Intermediate CA")
        val leafDn = X500Principal("CN=Android Keystore Key")

        val rootCert = buildX509Cert(
            subject = rootDn,
            issuer = rootDn,
            subjectKey = rootKp.public,
            signingKey = rootKp.private,
            serial = 1,
            isCa = true
        )
        val interCert = buildX509Cert(
            subject = interDn,
            issuer = rootDn,
            subjectKey = interKp.public,
            signingKey = rootKp.private,
            serial = 2,
            isCa = true
        )
        val leafCert = buildX509Cert(
            subject = leafDn,
            issuer = interDn,
            subjectKey = leafKp.public,
            signingKey = interKp.private,
            serial = 3,
            isCa = false,
            attestationExt = buildAttestationExtension(
                attestationSecurityLevel = 2,
                keymasterSecurityLevel = 2,
                challenge = challenge,
                deviceLocked = true,
                verifiedBootState = 0,
                osPatchLevel = 202612
            )
        )

        val rootFp = sha256Hex(rootCert.encoded)
        val verifier = KeyAttestationVerifier(
            context = context,
            elapsedRealtime = { 1000L },
            trustedHardwareRoots = setOf(rootFp),
            trustedRoots = setOf(rootFp)
        )

        val result = verifier.evaluateCertificateChain(
            certChain = arrayOf(leafCert, interCert, rootCert),
            expectedPublicKey = leafKp.public,
            actualChallenge = challenge,
            keyInfoSecurityLevel = HardwareSecurityLevel.STRONGBOX
        )

        assertTrue(result.isHardwareAttested)
        assertTrue(result.isRootVerified)
        assertEquals(HardwareSecurityLevel.STRONGBOX, result.securityLevel)
        assertEquals(3, result.certificateCount)
        assertEquals("VERIFIED", result.verifiedBootState)
        assertTrue(result.deviceLocked)
        assertEquals(202612, result.osPatchLevel)
    }

    @Test
    fun rejectsSoftwareKeymasterLevelEvenWhenAttestationLevelIsStrongBox() {
        val rootKp = generateEcKeyPair()
        val leafKp = generateEcKeyPair()
        val challenge = "challenge-km-mismatch".toByteArray(Charsets.UTF_8)
        val rootDn = X500Principal("CN=Test Hardware Root CA")
        val leafDn = X500Principal("CN=Android Keystore Key")

        val rootCert = buildX509Cert(rootDn, rootDn, rootKp.public, rootKp.private, serial = 1, isCa = true)
        val leafCert = buildX509Cert(
            subject = leafDn,
            issuer = rootDn,
            subjectKey = leafKp.public,
            signingKey = rootKp.private,
            serial = 2,
            isCa = false,
            attestationExt = buildAttestationExtension(
                attestationSecurityLevel = 2, // STRONGBOX
                keymasterSecurityLevel = 0, // SOFTWARE -> must fail!
                challenge = challenge
            )
        )

        val rootFp = sha256Hex(rootCert.encoded)
        val verifier = KeyAttestationVerifier(
            context = context,
            elapsedRealtime = { 1000L },
            trustedHardwareRoots = setOf(rootFp),
            trustedRoots = setOf(rootFp)
        )

        val result = verifier.evaluateCertificateChain(
            certChain = arrayOf(leafCert, rootCert),
            expectedPublicKey = leafKp.public,
            actualChallenge = challenge,
            keyInfoSecurityLevel = HardwareSecurityLevel.STRONGBOX
        )

        assertFalse("Software keymasterSecurityLevel must not be hardware-attested", result.isHardwareAttested)
        assertTrue(result.isRootVerified)
    }

    @Test
    fun rejectsSoftwareAttestationLevelEvenWhenKeymasterLevelIsTee() {
        val rootKp = generateEcKeyPair()
        val leafKp = generateEcKeyPair()
        val challenge = "challenge-att-mismatch".toByteArray(Charsets.UTF_8)
        val rootDn = X500Principal("CN=Test Hardware Root CA")
        val leafDn = X500Principal("CN=Android Keystore Key")

        val rootCert = buildX509Cert(rootDn, rootDn, rootKp.public, rootKp.private, serial = 1, isCa = true)
        val leafCert = buildX509Cert(
            subject = leafDn,
            issuer = rootDn,
            subjectKey = leafKp.public,
            signingKey = rootKp.private,
            serial = 2,
            isCa = false,
            attestationExt = buildAttestationExtension(
                attestationSecurityLevel = 0, // SOFTWARE -> must fail!
                keymasterSecurityLevel = 1, // TEE
                challenge = challenge
            )
        )

        val rootFp = sha256Hex(rootCert.encoded)
        val verifier = KeyAttestationVerifier(
            context = context,
            elapsedRealtime = { 1000L },
            trustedHardwareRoots = setOf(rootFp),
            trustedRoots = setOf(rootFp)
        )

        val result = verifier.evaluateCertificateChain(
            certChain = arrayOf(leafCert, rootCert),
            expectedPublicKey = leafKp.public,
            actualChallenge = challenge,
            keyInfoSecurityLevel = HardwareSecurityLevel.TEE
        )

        assertFalse("Software attestationSecurityLevel must not be hardware-attested", result.isHardwareAttested)
    }

    @Test
    fun rejectsMismatchedLeafPublicKey() {
        val rootKp = generateEcKeyPair()
        val attestedLeafKp = generateEcKeyPair()
        val generatedKeyPair = generateEcKeyPair() // distinct key pair!
        val challenge = "challenge-key-binding".toByteArray(Charsets.UTF_8)
        val rootDn = X500Principal("CN=Test Hardware Root CA")
        val leafDn = X500Principal("CN=Android Keystore Key")

        val rootCert = buildX509Cert(rootDn, rootDn, rootKp.public, rootKp.private, serial = 1, isCa = true)
        val leafCert = buildX509Cert(
            subject = leafDn,
            issuer = rootDn,
            subjectKey = attestedLeafKp.public,
            signingKey = rootKp.private,
            serial = 2,
            isCa = false,
            attestationExt = buildAttestationExtension(
                attestationSecurityLevel = 2,
                keymasterSecurityLevel = 2,
                challenge = challenge
            )
        )

        val rootFp = sha256Hex(rootCert.encoded)
        val verifier = KeyAttestationVerifier(
            context = context,
            elapsedRealtime = { 1000L },
            trustedHardwareRoots = setOf(rootFp),
            trustedRoots = setOf(rootFp)
        )

        val result = verifier.evaluateCertificateChain(
            certChain = arrayOf(leafCert, rootCert),
            expectedPublicKey = generatedKeyPair.public,
            actualChallenge = challenge,
            keyInfoSecurityLevel = HardwareSecurityLevel.STRONGBOX
        )

        assertFalse("Leaf certificate bound to a different public key must fail attestation", result.isHardwareAttested)
    }

    @Test
    fun rejectsMismatchedIssuerAndParentSubjectEvenWhenCryptographicallySigned() {
        val rootKp = generateEcKeyPair()
        val leafKp = generateEcKeyPair()
        val challenge = "challenge-dn-mismatch".toByteArray(Charsets.UTF_8)
        val rootSubjectDn = X500Principal("CN=Actual Root CA")
        val wrongIssuerDn = X500Principal("CN=Different Issuer CA")
        val leafDn = X500Principal("CN=Android Keystore Key")

        val rootCert = buildX509Cert(rootSubjectDn, rootSubjectDn, rootKp.public, rootKp.private, serial = 1, isCa = true)
        // Signed with rootKp.private, so signature verification alone would pass,
        // but issuerX500Principal != rootCert.subjectX500Principal!
        val leafCert = buildX509Cert(
            subject = leafDn,
            issuer = wrongIssuerDn,
            subjectKey = leafKp.public,
            signingKey = rootKp.private,
            serial = 2,
            isCa = false,
            attestationExt = buildAttestationExtension(
                attestationSecurityLevel = 1,
                keymasterSecurityLevel = 1,
                challenge = challenge
            )
        )

        val rootFp = sha256Hex(rootCert.encoded)
        val verifier = KeyAttestationVerifier(
            context = context,
            elapsedRealtime = { 1000L },
            trustedHardwareRoots = setOf(rootFp),
            trustedRoots = setOf(rootFp)
        )

        assertFalse(verifier.verifyCertificateChain(arrayOf<Certificate>(leafCert, rootCert)))
        val result = verifier.evaluateCertificateChain(
            certChain = arrayOf(leafCert, rootCert),
            expectedPublicKey = leafKp.public,
            actualChallenge = challenge,
            keyInfoSecurityLevel = HardwareSecurityLevel.TEE
        )
        assertFalse("Mismatched issuer/subject must fail attestation", result.isHardwareAttested)
    }

    @Test
    fun rejectsNonCaParentAndUntrustedRoot() {
        val rootKp = generateEcKeyPair()
        val leafKp = generateEcKeyPair()
        val challenge = "challenge-ca-check".toByteArray(Charsets.UTF_8)
        val rootDn = X500Principal("CN=Non-CA Cert")
        val leafDn = X500Principal("CN=Android Keystore Key")

        val nonCaParent = buildX509Cert(rootDn, rootDn, rootKp.public, rootKp.private, serial = 1, isCa = false)
        val leafCert = buildX509Cert(
            subject = leafDn,
            issuer = rootDn,
            subjectKey = leafKp.public,
            signingKey = rootKp.private,
            serial = 2,
            isCa = false,
            attestationExt = buildAttestationExtension(
                attestationSecurityLevel = 1,
                keymasterSecurityLevel = 1,
                challenge = challenge
            )
        )

        val rootFp = sha256Hex(nonCaParent.encoded)
        val verifier = KeyAttestationVerifier(
            context = context,
            elapsedRealtime = { 1000L },
            trustedHardwareRoots = setOf(rootFp),
            trustedRoots = setOf(rootFp)
        )
        assertFalse(verifier.verifyCertificateChain(arrayOf<Certificate>(leafCert, nonCaParent)))

        // Valid CA chain, but root fingerprint is NOT in trustedHardwareRoots
        val realRoot = buildX509Cert(rootDn, rootDn, rootKp.public, rootKp.private, serial = 3, isCa = true)
        val untrustedVerifier = KeyAttestationVerifier(
            context = context,
            elapsedRealtime = { 1000L },
            trustedHardwareRoots = emptySet(),
            trustedRoots = emptySet()
        )
        val result = untrustedVerifier.evaluateCertificateChain(
            certChain = arrayOf(leafCert, realRoot),
            expectedPublicKey = leafKp.public,
            actualChallenge = challenge,
            keyInfoSecurityLevel = HardwareSecurityLevel.TEE
        )
        assertFalse(result.isHardwareAttested)
        assertFalse(result.isRootVerified)
    }

    // -------------------------------------------------------------------------
    // Monotonic cache TTL & clock reset behavior
    // -------------------------------------------------------------------------

    @Test
    fun monotonicCacheReusesWithinTtlExpiresAfter24hAndHandlesClockReset() {
        var elapsedMs = 10_000L
        var attestationsRun = 0
        val verifier = KeyAttestationVerifier(
            context = context,
            elapsedRealtime = { elapsedMs },
            customAttester = {
                attestationsRun++
                AttestationResult(
                    isHardwareAttested = true,
                    securityLevel = HardwareSecurityLevel.STRONGBOX,
                    attestationChallenge = "run-$attestationsRun",
                    certificateCount = 3,
                    issuerName = "CN=Test CA",
                    isRootVerified = true
                )
            }
        )

        val first = verifier.generateAndVerifyAttestation()
        assertEquals(1, attestationsRun)
        assertEquals("run-1", first.attestationChallenge)

        // Just before 24-hour TTL: returns cached result without re-running
        elapsedMs += KeyAttestationVerifier.CACHE_TTL_MS - 1L
        val cached = verifier.generateAndVerifyAttestation()
        assertEquals(1, attestationsRun)
        assertEquals("run-1", cached.attestationChallenge)

        // At exact 24-hour TTL: expires and re-attests
        elapsedMs += 1L
        val refreshed = verifier.generateAndVerifyAttestation()
        assertEquals(2, attestationsRun)
        assertEquals("run-2", refreshed.attestationChallenge)

        // Monotonic clock reset (elapsedMs moves backward below cached timestamp): must invalidate, not treat negative age as fresh
        elapsedMs = 500L
        val afterReset = verifier.generateAndVerifyAttestation()
        assertEquals(3, attestationsRun)
        assertEquals("run-3", afterReset.attestationChallenge)
    }

    @Test
    fun isCacheValidBoundaries() {
        val ttl = KeyAttestationVerifier.CACHE_TTL_MS
        assertFalse(KeyAttestationVerifier.isCacheValid(nowElapsedMs = 0L, cachedAtElapsedMs = -1L, ttlMs = ttl))
        assertTrue(KeyAttestationVerifier.isCacheValid(nowElapsedMs = 0L, cachedAtElapsedMs = 0L, ttlMs = ttl))
        assertTrue(KeyAttestationVerifier.isCacheValid(nowElapsedMs = ttl - 1L, cachedAtElapsedMs = 0L, ttlMs = ttl))
        assertFalse(KeyAttestationVerifier.isCacheValid(nowElapsedMs = ttl, cachedAtElapsedMs = 0L, ttlMs = ttl))
        assertFalse(KeyAttestationVerifier.isCacheValid(nowElapsedMs = 100L, cachedAtElapsedMs = 200L, ttlMs = ttl))
    }

    // -------------------------------------------------------------------------
    // Pure JCA DER + X.509 v3 test helpers (zero external dependencies)
    // -------------------------------------------------------------------------

    private fun generateEcKeyPair(): KeyPair =
        KeyPairGenerator.getInstance("EC").apply {
            initialize(ECGenParameterSpec("secp256r1"))
        }.generateKeyPair()

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02X".format(it) }

    private fun buildAttestationExtension(
        attestationVersion: Int = 4,
        attestationSecurityLevel: Int,
        keymasterVersion: Int = 41,
        keymasterSecurityLevel: Int,
        challenge: ByteArray,
        deviceLocked: Boolean = true,
        verifiedBootState: Int = 0,
        osVersion: Int = 160000,
        osPatchLevel: Int = 202612
    ): ByteArray {
        val rotSeq = derTlv(
            0x30,
            concat(
                derTlv(0x04, ByteArray(32) { 0x5A }), // verifiedBootKey
                derTlv(0x01, byteArrayOf(if (deviceLocked) 0xFF.toByte() else 0x00)), // deviceLocked
                derEnum(verifiedBootState) // verifiedBootState
            )
        )
        val hwEnforced = derTlv(
            0x30,
            concat(
                derContextConstructed(704, rotSeq),
                derContextConstructed(705, derInt(osVersion)),
                derContextConstructed(706, derInt(osPatchLevel))
            )
        )
        val keyDescription = derTlv(
            0x30,
            concat(
                derInt(attestationVersion),
                derEnum(attestationSecurityLevel),
                derInt(keymasterVersion),
                derEnum(keymasterSecurityLevel),
                derTlv(0x04, challenge),
                derTlv(0x04, ByteArray(0)), // uniqueId
                derTlv(0x30, ByteArray(0)), // softwareEnforced
                hwEnforced // teeEnforced
            )
        )
        // X509Certificate.getExtensionValue returns the OCTET STRING wrapping the KeyDescription DER sequence.
        return derTlv(0x04, keyDescription)
    }

    private fun buildX509Cert(
        subject: X500Principal,
        issuer: X500Principal,
        subjectKey: PublicKey,
        signingKey: PrivateKey,
        serial: Int,
        isCa: Boolean,
        attestationExt: ByteArray? = null
    ): X509Certificate {
        val sigAlgId = derTlv(0x30, derOid("1.2.840.10045.4.3.2")) // ecdsa-with-SHA256
        val validity = derTlv(
            0x30,
            concat(
                derTlv(0x17, "200101000000Z".toByteArray(Charsets.US_ASCII)),
                derTlv(0x17, "491231235959Z".toByteArray(Charsets.US_ASCII))
            )
        )

        val extensions = mutableListOf<ByteArray>()
        val basicConstraintsValue = if (isCa) {
            derTlv(0x30, derTlv(0x01, byteArrayOf(0xFF.toByte())))
        } else {
            derTlv(0x30, ByteArray(0))
        }
        extensions += derExtension(oid = "2.5.29.19", critical = isCa, valueOctetString = derTlv(0x04, basicConstraintsValue))
        if (isCa) {
            // keyCertSign = bit 5 (0x04 with 2 unused bits)
            extensions += derExtension(oid = "2.5.29.15", critical = true, valueOctetString = derTlv(0x04, derTlv(0x03, byteArrayOf(0x02, 0x04))))
        }
        if (attestationExt != null) {
            // attestationExt is already the OCTET STRING wrapping KeyDescription.
            extensions += derExtension(oid = KeyAttestationVerifier.ATTESTATION_OID, critical = false, valueOctetString = attestationExt)
        }

        val extField = derTlv(0xA3, derTlv(0x30, concat(*extensions.toTypedArray())))
        val tbs = derTlv(
            0x30,
            concat(
                derTlv(0xA0, derInt(2)), // v3
                derInt(serial),
                sigAlgId,
                issuer.encoded,
                validity,
                subject.encoded,
                subjectKey.encoded,
                extField
            )
        )

        val signature = Signature.getInstance("SHA256withECDSA").apply {
            initSign(signingKey)
            update(tbs)
        }.sign()

        val certBytes = derTlv(
            0x30,
            concat(
                tbs,
                sigAlgId,
                derTlv(0x03, concat(byteArrayOf(0x00), signature))
            )
        )
        return CertificateFactory.getInstance("X.509")
            .generateCertificate(ByteArrayInputStream(certBytes)) as X509Certificate
    }

    private fun derExtension(oid: String, critical: Boolean, valueOctetString: ByteArray): ByteArray =
        if (critical) {
            derTlv(0x30, concat(derOid(oid), derTlv(0x01, byteArrayOf(0xFF.toByte())), valueOctetString))
        } else {
            derTlv(0x30, concat(derOid(oid), valueOctetString))
        }

    private fun derContextConstructed(tagNumber: Int, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(0xBF)
        val chunks = mutableListOf<Int>()
        var n = tagNumber
        chunks.add(n and 0x7F)
        n = n ushr 7
        while (n > 0) {
            chunks.add((n and 0x7F) or 0x80)
            n = n ushr 7
        }
        for (i in chunks.lastIndex downTo 0) out.write(chunks[i])
        out.write(derLength(content.size))
        out.write(content)
        return out.toByteArray()
    }

    private fun derInt(value: Int): ByteArray = derTlv(0x02, encodePositiveIntBytes(value))

    private fun derEnum(value: Int): ByteArray = derTlv(0x0A, encodePositiveIntBytes(value))

    private fun encodePositiveIntBytes(value: Int): ByteArray {
        require(value >= 0)
        if (value == 0) return byteArrayOf(0x00)
        val bytes = mutableListOf<Byte>()
        var v = value
        while (v > 0) {
            bytes.add((v and 0xFF).toByte())
            v = v ushr 8
        }
        bytes.reverse()
        if ((bytes[0].toInt() and 0x80) != 0) {
            bytes.add(0, 0x00)
        }
        return bytes.toByteArray()
    }

    private fun derOid(oid: String): ByteArray {
        val arcs = oid.split('.').map { it.toLong() }
        val out = ByteArrayOutputStream()
        out.write((arcs[0] * 40 + arcs[1]).toInt())
        for (i in 2 until arcs.size) {
            var v = arcs[i]
            if (v < 128L) {
                out.write(v.toInt())
            } else {
                val chunks = mutableListOf<Int>()
                chunks.add((v and 0x7FL).toInt())
                v = v ushr 7
                while (v > 0L) {
                    chunks.add(((v and 0x7FL) or 0x80L).toInt())
                    v = v ushr 7
                }
                for (j in chunks.lastIndex downTo 0) out.write(chunks[j])
            }
        }
        return derTlv(0x06, out.toByteArray())
    }

    private fun derTlv(tag: Int, content: ByteArray): ByteArray =
        concat(byteArrayOf(tag.toByte()), derLength(content.size), content)

    private fun derLength(length: Int): ByteArray = when {
        length < 0x80 -> byteArrayOf(length.toByte())
        length <= 0xFF -> byteArrayOf(0x81.toByte(), length.toByte())
        length <= 0xFFFF -> byteArrayOf(0x82.toByte(), (length ushr 8).toByte(), length.toByte())
        else -> byteArrayOf(
            0x84.toByte(),
            (length ushr 24).toByte(),
            (length ushr 16).toByte(),
            (length ushr 8).toByte(),
            length.toByte()
        )
    }

    private fun concat(vararg arrays: ByteArray): ByteArray {
        val total = arrays.sumOf { it.size }
        val out = ByteArray(total)
        var pos = 0
        for (arr in arrays) {
            System.arraycopy(arr, 0, out, pos, arr.size)
            pos += arr.size
        }
        return out
    }
}
