package com.pixel.intelligentsearch.core.security

import android.app.Application
import android.app.KeyguardManager
import android.content.AttributionSource
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.content.IntentCompat
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.App
import com.pixel.intelligentsearch.R
import com.pixel.intelligentsearch.core.data.AppItem
import com.pixel.intelligentsearch.core.data.FileItem
import com.pixel.intelligentsearch.core.data.IntelligentSearchSettings
import com.pixel.intelligentsearch.core.data.ProfileType
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.put
import com.pixel.intelligentsearch.feature.appfunctions.AppSearchResult
import com.pixel.intelligentsearch.feature.appfunctions.CalculationResult
import com.pixel.intelligentsearch.feature.appfunctions.appSearchResults
import com.pixel.intelligentsearch.feature.appfunctions.calculation
import com.pixel.intelligentsearch.feature.appfunctions.extractFileFolderName
import com.pixel.intelligentsearch.feature.appfunctions.isDeviceUnlockedForAssistant
import com.pixel.intelligentsearch.feature.appfunctions.isPersonalProfileApp
import com.pixel.intelligentsearch.feature.appfunctions.openAppResult
import com.pixel.intelligentsearch.feature.launch.FloatingSearchButtonView
import com.pixel.intelligentsearch.feature.launch.UnderdampedSpringInterpolator
import com.pixel.intelligentsearch.feature.voice.IntelligentRecognitionService
import com.pixel.intelligentsearch.feature.voice.IntelligentVoiceInteractionService
import com.pixel.intelligentsearch.feature.voice.IntelligentVoiceInteractionSession
import com.pixel.intelligentsearch.feature.voice.IntelligentVoiceInteractionSessionService
import com.pixel.intelligentsearch.feature.voice.MicFeed
import com.pixel.intelligentsearch.feature.voice.chooseRecognitionDelegate
import com.pixel.intelligentsearch.feature.voice.invalidateOtherRecognitionServiceCache
import com.pixel.intelligentsearch.feature.widget.WidgetActivity
import kotlinx.coroutines.runBlocking
import android.view.WindowManager
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import org.robolectric.annotation.Config
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowSpeechRecognizer
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.lang.reflect.Proxy
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.time.Duration
import javax.security.auth.x500.X500Principal

@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class)
class KeyAttestationAndSystemBlindSpotsTest {

    @get:Rule(order = 0)
    val hilt = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val tempFolder = TemporaryFolder()

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        hilt.inject()
        KeyAttestationVerifier.clearCache()
        SettingsManager.storedPrefs(app).edit(commit = true) { clear() }
        ShadowSpeechRecognizer.reset()
        invalidateOtherRecognitionServiceCache()
        shadowOf(app.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(false)
        shadowOf(app.getSystemService(UserManager::class.java)).setUserUnlocked(true)
    }

    @After
    fun tearDown() {
        KeyAttestationVerifier.clearCache()
        SettingsManager.storedPrefs(app).edit(commit = true) { clear() }
        ShadowSpeechRecognizer.reset()
        invalidateOtherRecognitionServiceCache()
    }

    // --- KeyAttestationVerifier: DER edge cases, X.509 chain, pubkey, security level, monotonic TTL & root pins ---

    @Test
    fun keyAttestationRejectsMalformedDerAndTruncatedTlvLengths() {
        val verifier = KeyAttestationVerifier(app)

        val invalidPayloads = listOf(
            ByteArray(0),
            byteArrayOf(0x30, 0x00), // Wrong outer tag (SEQUENCE instead of OCTET STRING)
            byteArrayOf(0x04, 0x02, 0x04, 0x00), // Wrong inner tag (OCTET STRING instead of SEQUENCE)
            byteArrayOf(0x04, 0x7F, 0x30), // Short-form length exceeds buffer
            byteArrayOf(0x04, 0x80.toByte(), 0x30), // Invalid indefinite length (numBytes = 0)
            byteArrayOf(0x04, 0x85.toByte(), 0x01, 0x02, 0x03, 0x04, 0x05), // Length byte count > 4
            byteArrayOf(0x04, 0x82.toByte(), 0x00, 0x50, 0x30), // Long-form length exceeds remaining bytes
            derTlv(0x04, derTlv(0x30, byteArrayOf(0x02, 0x01, 0x04))), // Truncated after version
            // High tag number exceeding 4 continuation bytes inside hwEnforced.
            buildMinimalAttestationExt(
                hwEnforcedBody = byteArrayOf(0xBF.toByte(), 0x81.toByte(), 0x81.toByte(), 0x81.toByte(), 0x81.toByte(), 0x01, 0x00)
            ),
            // Truncated high tag number inside hwEnforced.
            buildMinimalAttestationExt(
                hwEnforcedBody = byteArrayOf(0xBF.toByte(), 0x85.toByte())
            ),
            // Invalid boolean length (!= 1) inside RootOfTrust.
            buildMinimalAttestationExt(
                hwEnforcedBody = derContextConstructed(
                    704,
                    derTlv(
                        0x30,
                        concat(
                            derTlv(0x04, ByteArray(32)),
                            derTlv(0x01, byteArrayOf(0x01, 0x02))
                        )
                    )
                )
            )
        )

        for ((index, bytes) in invalidPayloads.withIndex()) {
            assertNull("Expected malformed payload #$index to return null", verifier.parseAttestationExtension(bytes))
        }
    }

    @Test
    fun keyAttestationVerifiesChainOidPubkeySecurityLevelRootPinsAndMonotonicTtl() {
        val rootKp = generateEcKeyPair()
        val leafKp = generateEcKeyPair()
        val otherKp = generateEcKeyPair()
        val challenge = "attest-challenge-7b".toByteArray(Charsets.UTF_8)

        val rootPrincipal = X500Principal("CN=Test Hardware Root CA")
        val leafPrincipal = X500Principal("CN=Test Attested Key")

        val rootCert = buildX509Cert(
            subject = rootPrincipal,
            issuer = rootPrincipal,
            subjectKey = rootKp.public,
            signingKey = rootKp.private,
            serial = 1,
            isCa = true
        )
        val rootSha256 = sha256Hex(rootCert.encoded)

        val validStrongBoxExt = buildAttestationExt(
            attLevel = 2,
            kmLevel = 2,
            challenge = challenge,
            deviceLocked = true,
            verifiedBootState = 0,
            osPatchLevel = 202612
        )
        val validLeaf = buildX509Cert(
            subject = leafPrincipal,
            issuer = rootPrincipal,
            subjectKey = leafKp.public,
            signingKey = rootKp.private,
            serial = 2,
            isCa = false,
            extOid = KeyAttestationVerifier.ATTESTATION_OID,
            extOctetString = validStrongBoxExt
        )

        val hwVerifier = KeyAttestationVerifier(
            context = app,
            elapsedRealtime = { 10_000L },
            trustedHardwareRoots = setOf(rootSha256),
            trustedRoots = setOf(rootSha256)
        )

        // Valid chain + trusted hardware root + matching key & challenge -> hardware attested.
        val validResult = hwVerifier.evaluateCertificateChain(
            certChain = arrayOf(validLeaf, rootCert),
            expectedPublicKey = leafKp.public,
            actualChallenge = challenge
        )
        assertTrue(validResult.isHardwareAttested)
        assertTrue(validResult.isRootVerified)
        assertEquals(HardwareSecurityLevel.STRONGBOX, validResult.securityLevel)
        assertEquals("VERIFIED", validResult.verifiedBootState)
        assertTrue(validResult.deviceLocked)
        assertEquals(202612, validResult.osPatchLevel)
        assertArrayEquals(challenge, hwVerifier.parseAttestationExtension(validStrongBoxExt)?.attestationChallenge)

        // Public key mismatch fails attestation.
        val wrongKeyResult = hwVerifier.evaluateCertificateChain(
            certChain = arrayOf(validLeaf, rootCert),
            expectedPublicKey = otherKp.public,
            actualChallenge = challenge
        )
        assertFalse(wrongKeyResult.isHardwareAttested)

        // Missing attestation OID fails attestation.
        val noOidLeaf = buildX509Cert(
            subject = leafPrincipal,
            issuer = rootPrincipal,
            subjectKey = leafKp.public,
            signingKey = rootKp.private,
            serial = 3,
            isCa = false
        )
        assertFalse(
            hwVerifier.evaluateCertificateChain(arrayOf(noOidLeaf, rootCert), leafKp.public, challenge).isHardwareAttested
        )

        // Wrong OID fails attestation.
        val wrongOidLeaf = buildX509Cert(
            subject = leafPrincipal,
            issuer = rootPrincipal,
            subjectKey = leafKp.public,
            signingKey = rootKp.private,
            serial = 4,
            isCa = false,
            extOid = "1.2.3.4.5.6",
            extOctetString = validStrongBoxExt
        )
        assertFalse(
            hwVerifier.evaluateCertificateChain(arrayOf(wrongOidLeaf, rootCert), leafKp.public, challenge).isHardwareAttested
        )

        // Software security level fails hardware attestation even with trusted hardware root.
        val swLevelLeaf = buildX509Cert(
            subject = leafPrincipal,
            issuer = rootPrincipal,
            subjectKey = leafKp.public,
            signingKey = rootKp.private,
            serial = 5,
            isCa = false,
            extOid = KeyAttestationVerifier.ATTESTATION_OID,
            extOctetString = buildAttestationExt(attLevel = 0, kmLevel = 1, challenge = challenge)
        )
        assertFalse(
            hwVerifier.evaluateCertificateChain(arrayOf(swLevelLeaf, rootCert), leafKp.public, challenge).isHardwareAttested
        )

        // Non-CA parent or broken signature fails chain verification.
        val nonCaParent = buildX509Cert(
            subject = rootPrincipal,
            issuer = rootPrincipal,
            subjectKey = rootKp.public,
            signingKey = rootKp.private,
            serial = 6,
            isCa = false
        )
        assertFalse(hwVerifier.verifyCertificateChain(arrayOf(validLeaf, nonCaParent)))
        val badSigLeaf = buildX509Cert(
            subject = leafPrincipal,
            issuer = rootPrincipal,
            subjectKey = leafKp.public,
            signingKey = otherKp.private,
            serial = 7,
            isCa = false,
            extOid = KeyAttestationVerifier.ATTESTATION_OID,
            extOctetString = validStrongBoxExt
        )
        assertFalse(hwVerifier.verifyCertificateChain(arrayOf(badSigLeaf, rootCert)))

        // Software-only root pin marks isRootVerified=true but isHardwareAttested=false.
        val swRootOnlyVerifier = KeyAttestationVerifier(
            context = app,
            elapsedRealtime = { 10_000L },
            trustedHardwareRoots = emptySet(),
            trustedRoots = setOf(rootSha256)
        )
        val swRootResult = swRootOnlyVerifier.evaluateCertificateChain(
            certChain = arrayOf(validLeaf, rootCert),
            expectedPublicKey = leafKp.public,
            actualChallenge = challenge
        )
        assertTrue(swRootResult.isRootVerified)
        assertFalse(swRootResult.isHardwareAttested)

        // Monotonic TTL checks & caching across elapsedRealtime jumps.
        assertFalse(KeyAttestationVerifier.isCacheValid(nowElapsedMs = 1_000L, cachedAtElapsedMs = -1L))
        assertTrue(KeyAttestationVerifier.isCacheValid(nowElapsedMs = 1_000L, cachedAtElapsedMs = 1_000L))
        assertFalse(KeyAttestationVerifier.isCacheValid(nowElapsedMs = 999L, cachedAtElapsedMs = 1_000L))
        assertFalse(
            KeyAttestationVerifier.isCacheValid(
                nowElapsedMs = 1_000L + KeyAttestationVerifier.CACHE_TTL_MS,
                cachedAtElapsedMs = 1_000L
            )
        )

        var clockMs = 5_000L
        var calls = 0
        val cachedVerifier = KeyAttestationVerifier(
            context = app,
            elapsedRealtime = { clockMs },
            customAttester = {
                calls++
                AttestationResult(
                    isHardwareAttested = true,
                    securityLevel = HardwareSecurityLevel.TEE,
                    attestationChallenge = "call-$calls",
                    certificateCount = 2,
                    issuerName = "CN=Test",
                    isRootVerified = true
                )
            }
        )
        assertEquals("call-1", cachedVerifier.generateAndVerifyAttestation().attestationChallenge)
        clockMs += KeyAttestationVerifier.CACHE_TTL_MS - 1_000L
        assertEquals("call-1", cachedVerifier.generateAndVerifyAttestation().attestationChallenge)
        assertEquals(1, calls)
        // Advancing past TTL triggers fresh attestation.
        clockMs += 2_000L
        assertEquals("call-2", cachedVerifier.generateAndVerifyAttestation().attestationChallenge)
        assertEquals(2, calls)
        // Backward monotonic reset invalidates cache.
        clockMs = 100L
        assertEquals("call-3", cachedVerifier.generateAndVerifyAttestation().attestationChallenge)
        assertEquals(3, calls)
    }

    // --- IntelligentVoiceInteractionService & IntelligentVoiceInteractionSession ---

    @Test
    fun voiceInteractionServiceAndSessionHandleLifecycleAndLaunchFailureSafely() {
        val voiceService = Robolectric.buildService(IntelligentVoiceInteractionService::class.java).create().get()
        voiceService.onReady()
        voiceService.onLaunchVoiceAssistFromKeyguard()
        voiceService.onShutdown()
        voiceService.onDestroy()

        val sessionService = Robolectric.buildService(IntelligentVoiceInteractionSessionService::class.java).create().get()
        val createdSession = sessionService.onNewSession(null)
        assertTrue(createdSession is IntelligentVoiceInteractionSession)
        sessionService.onTrimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
        sessionService.onLowMemory()
        sessionService.onDestroy()

        // Test session onPrepareShow -> setUiEnabled(false), onShow -> launch + finish, including throwing launch.
        class TestSession(
            context: Context,
            private val failLaunch: Boolean = false
        ) : IntelligentVoiceInteractionSession(context) {
            val uiEnabled = mutableListOf<Boolean>()
            val launched = mutableListOf<Intent>()
            var finishes = 0

            override fun setUiEnabled(enabled: Boolean) {
                uiEnabled += enabled
            }

            override fun startAssistantActivity(intent: Intent) {
                if (failLaunch) throw SecurityException("Blocked launch")
                launched += intent
            }

            override fun finish() {
                finishes++
            }
        }

        SettingsManager.storedPrefs(app).edit(commit = true) {
            put(SettingsManager.ASSISTANT_STARTS_WITH_VOICE, true)
        }
        val normal = TestSession(app)
        normal.onPrepareShow(null, 0)
        assertEquals(listOf(false), normal.uiEnabled)
        normal.onShow(null, 0)
        assertEquals(1, normal.launched.size)
        assertEquals(WidgetActivity::class.java.name, normal.launched.single().component?.className)
        assertTrue(normal.launched.single().getBooleanExtra(IntelligentVoiceInteractionSession.EXTRA_START_VOICE, false))
        assertEquals(1, normal.finishes)
        normal.onHide()

        // Launch failure must be caught and still call finish() cleanly.
        val failing = TestSession(app, failLaunch = true)
        failing.onShow(null, 0)
        assertTrue(failing.launched.isEmpty())
        assertEquals(1, failing.finishes)
        failing.onHide()
    }

    // --- IntelligentRecognitionService & MicFeed ---

    @Test
    fun recognitionServiceEnforcesCallerBindingTorGuardAndFailClosedAttribution() {
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(true)
        val service = Robolectric.buildService(IntelligentRecognitionService::class.java).create().get()
        try {
            // Delegate ranking prioritizes system Google > other system > third-party, never own package.
            fun svc(pkg: String, name: String, system: Boolean): ServiceInfo = ServiceInfo().apply {
                packageName = pkg
                this.name = name
                applicationInfo = ApplicationInfo().apply {
                    packageName = pkg
                    flags = if (system) ApplicationInfo.FLAG_SYSTEM else 0
                }
            }
            val ownPkg = app.packageName
            val picked = chooseRecognitionDelegate(
                listOf(
                    svc(ownPkg, "$ownPkg.Self", system = true),
                    svc("com.third.party", "com.third.party.Rec", system = false),
                    svc("com.vendor.sys", "com.vendor.sys.Rec", system = true),
                    svc("com.google.android.tts", "com.google.android.tts.Rec", system = true)
                ),
                ownPackage = ownPkg
            )
            assertEquals(ComponentName("com.google.android.tts", "com.google.android.tts.Rec"), picked)
            assertNull(chooseRecognitionDelegate(listOf(svc(ownPkg, "$ownPkg.Self", system = true)), ownPkg))

            // Fail-closed attribution when creating attributed context throws.
            assertSame(service, service.attributedContext(null))
            service.contextCreator = { throw SecurityException("Attribution denied") }
            val callerSource = AttributionSource.Builder(10_501).setPackageName("com.example.caller").build()
            assertNull(service.attributedContext(callerSource))

            val attrErrors = mutableListOf<Int>()
            val attrCallback = createRecognitionCallback(service, 10_501, "com.example.caller", attrErrors)
            service.dispatchStartListeningForTest(Intent(), attrCallback)
            assertEquals(listOf(SpeechRecognizer.ERROR_CLIENT), attrErrors)

            // Restore attribution and verify foreign UID receives ERROR_RECOGNIZER_BUSY.
            service.contextCreator = { service }
            val ownerErrors = mutableListOf<Int>()
            val foreignErrors = mutableListOf<Int>()
            val ownerCb = createRecognitionCallback(service, 10_600, "com.example.owner", ownerErrors)
            val foreignCb = createRecognitionCallback(service, 10_601, "com.example.foreign", foreignErrors)

            service.dispatchStartListeningForTest(Intent(), ownerCb)
            service.dispatchStartListeningForTest(Intent(), foreignCb)
            assertEquals(listOf(SpeechRecognizer.ERROR_RECOGNIZER_BUSY), foreignErrors)
            assertTrue(ownerErrors.isEmpty())
            service.dispatchCancelForTest(ownerCb)

            // Tor guard blocks non-on-device fallback and blocks model downloads.
            ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(false)
            SettingsManager.storedPrefs(app).edit(commit = true) {
                put(SettingsManager.SEARCH_ENGINE, "Tor Project")
            }
            val torErrors = mutableListOf<Int>()
            val torCb = createRecognitionCallback(service, 10_700, "com.example.tor", torErrors)
            service.dispatchStartListeningForTest(Intent(), torCb)
            assertEquals(listOf(SpeechRecognizer.ERROR_CLIENT), torErrors)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                service.onTriggerModelDownload(Intent())
            }
        } finally {
            service.onDestroy()
        }
    }

    @Test
    fun micFeedEnvelopeAndIntoAndSignalLossCallbackBehaveDeterministically() {
        // levelOf envelope: silence -> -2f, bounded within [-2f, 10f], monotonically non-decreasing.
        assertEquals(-2f, MicFeed.levelOf(0.0), 0.001f)
        assertEquals(-2f, MicFeed.levelOf(0.5), 0.001f)
        val quiet = MicFeed.levelOf(150.0)
        val medium = MicFeed.levelOf(1_500.0)
        val loud = MicFeed.levelOf(4_000.0)
        val max = MicFeed.levelOf(32_768.0)
        assertTrue(quiet in -2f..10f)
        assertTrue(medium > quiet)
        assertTrue(loud > medium && loud < 10f)
        assertEquals(10f, max, 0.001f)

        // Construct MicFeed with real file descriptors (no OS pipe thread) to test into(), finish() signal loss, and stop().
        val srcFile = tempFolder.newFile("mic_src.bin")
        val sinkFile = tempFolder.newFile("mic_sink.bin")
        val srcPfd = ParcelFileDescriptor.open(srcFile, ParcelFileDescriptor.MODE_READ_ONLY)
        val sinkPfd = ParcelFileDescriptor.open(sinkFile, ParcelFileDescriptor.MODE_READ_WRITE)
        var signalLostCount = 0
        val main = Handler(Looper.getMainLooper())
        val ctor = MicFeed::class.java.declaredConstructors.first { it.parameterCount == 7 }
        ctor.isAccessible = true
        val feed = ctor.newInstance(
            srcPfd,
            sinkPfd,
            main,
            { _: Float -> },
            null,
            null,
            { signalLostCount++ }
        ) as MicFeed

        try {
            assertTrue(feed.isRunning)
            assertTrue(feed.isDeliveringSignal)

            val intent = feed.into(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH), wholeSession = true)
            assertNotNull(IntentCompat.getParcelableExtra(intent, RecognizerIntent.EXTRA_AUDIO_SOURCE, ParcelFileDescriptor::class.java))
            assertEquals(1, intent.getIntExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 0))
            assertEquals(AudioFormat.ENCODING_PCM_16BIT, intent.getIntExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, 0))
            assertEquals(16_000, intent.getIntExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, 0))
            assertEquals(RecognizerIntent.EXTRA_AUDIO_SOURCE, intent.getStringExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION))

            // Unexpected finish before stop() notifies onSignalLost exactly once on main looper.
            val finishMethod = MicFeed::class.java.getDeclaredMethod("finish", android.media.AudioRecord::class.java)
            finishMethod.isAccessible = true
            finishMethod.invoke(feed, null)
            finishMethod.invoke(feed, null)
            ShadowLooper.idleMainLooper()
            assertFalse(feed.isRunning)
            assertFalse(feed.isDeliveringSignal)
            assertEquals(1, signalLostCount)

            // stop() is idempotent and prevents further into() handoff.
            feed.stop()
            feed.stop()
            val afterStopIntent = feed.into(Intent(), wholeSession = false)
            assertFalse(afterStopIntent.hasExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE))
        } finally {
            runCatching { srcPfd.close() }
            runCatching { sinkPfd.close() }
        }
    }

    // --- FloatingSearchButtonView & UnderdampedSpringInterpolator ---

    @Test
    fun floatingSearchButtonViewHandlesTapDragLongPressTalkBackAndSpringInterpolator() {
        var posX = 200
        var posY = 400
        var openCalls = 0
        var hideCalls = 0
        var dragCalls = 0
        var releaseCalls = 0
        var cancelCalls = 0
        var flickCalls = 0
        var a11yFocusCalls = 0
        var a11yClearCalls = 0
        val movedTo = mutableListOf<Pair<Int, Int>>()

        val host = object : FloatingSearchButtonView.Host {
            override fun posX(): Int = posX
            override fun posY(): Int = posY
            override fun onTouchDown() {}
            override fun onTouchFinished() {}
            override fun dragTo(x: Int, y: Int) {
                dragCalls++
                posX = x
                posY = y
            }
            override fun release() { releaseCalls++ }
            override fun cancelDrag() { cancelCalls++ }
            override fun accessibilityMoveTo(x: Int, y: Int) { movedTo += x to y }
            override fun isInwardQuickMenuFlick(dx: Float, dy: Float, velocityX: Float, durationMs: Long): Boolean = false
            override fun onInwardFlick() { flickCalls++ }
            override fun onAccessibilityFocus() { a11yFocusCalls++ }
            override fun onAccessibilityFocusCleared() { a11yClearCalls++ }
            override fun open() { openCalls++ }
            override fun hideUntilUnlock() { hideCalls++ }
        }

        val view = FloatingSearchButtonView(app, host)
        val slop = ViewConfiguration.get(app).scaledTouchSlop.toFloat()

        // Tap within touch slop triggers open(), not drag/release.
        val tapDown = MotionEvent.obtain(100L, 100L, MotionEvent.ACTION_DOWN, 200f, 400f, 0)
        val tapMove = MotionEvent.obtain(100L, 120L, MotionEvent.ACTION_MOVE, 200f + slop * 0.4f, 400f, 0)
        val tapUp = MotionEvent.obtain(100L, 140L, MotionEvent.ACTION_UP, 200f + slop * 0.4f, 400f, 0)
        try {
            view.onTouchEvent(tapDown)
            view.onTouchEvent(tapMove)
            view.onTouchEvent(tapUp)
        } finally {
            tapDown.recycle()
            tapMove.recycle()
            tapUp.recycle()
        }
        assertEquals(1, openCalls)
        assertEquals(0, dragCalls)
        assertEquals(0, releaseCalls)

        // Drag past touch slop triggers dragTo() + release(), not open().
        val dragDown = MotionEvent.obtain(300L, 300L, MotionEvent.ACTION_DOWN, 200f, 400f, 0)
        val dragMove = MotionEvent.obtain(300L, 320L, MotionEvent.ACTION_MOVE, 200f + slop + 20f, 430f, 0)
        val dragUp = MotionEvent.obtain(300L, 340L, MotionEvent.ACTION_UP, 200f + slop + 20f, 430f, 0)
        try {
            view.onTouchEvent(dragDown)
            view.onTouchEvent(dragMove)
            view.onTouchEvent(dragUp)
        } finally {
            dragDown.recycle()
            dragMove.recycle()
            dragUp.recycle()
        }
        assertEquals(1, openCalls)
        assertEquals(1, dragCalls)
        assertEquals(1, releaseCalls)
        assertEquals(0, flickCalls)

        // Long press triggers hideUntilUnlock(), and subsequent ACTION_UP does not trigger open().
        // Attach the view to WindowManager so View.postDelayed() schedules on the live main looper.
        val wm = app.getSystemService(WindowManager::class.java)
        wm.addView(view, WindowManager.LayoutParams())
        shadowOf(Looper.getMainLooper()).idle()
        val lpDown = MotionEvent.obtain(500L, 500L, MotionEvent.ACTION_DOWN, 200f, 400f, 0)
        val lpUp = MotionEvent.obtain(500L, 1200L, MotionEvent.ACTION_UP, 200f, 400f, 0)
        try {
            view.onTouchEvent(lpDown)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ViewConfiguration.getLongPressTimeout().toLong() + 50L))
            view.onTouchEvent(lpUp)
        } finally {
            lpDown.recycle()
            lpUp.recycle()
            runCatching { wm.removeViewImmediate(view) }
        }
        assertEquals(1, hideCalls)
        assertEquals(1, openCalls)

        // TalkBack custom actions & accessibility focus hooks.
        val info = view.createAccessibilityNodeInfo()
        val actionIds = info.actionList.map { it.id }.toSet()
        assertTrue(AccessibilityNodeInfo.ACTION_CLICK in actionIds)
        assertTrue(AccessibilityNodeInfo.ACTION_LONG_CLICK in actionIds)
        assertTrue(R.id.floating_button_move_left in actionIds)
        assertTrue(R.id.floating_button_move_right in actionIds)
        assertTrue(R.id.floating_button_move_up in actionIds)
        assertTrue(R.id.floating_button_move_down in actionIds)

        assertTrue(view.performAccessibilityAction(R.id.floating_button_move_left, null))
        assertTrue(view.performAccessibilityAction(R.id.floating_button_move_right, null))
        assertTrue(view.performAccessibilityAction(R.id.floating_button_move_up, null))
        assertTrue(view.performAccessibilityAction(R.id.floating_button_move_down, null))
        assertEquals(Int.MIN_VALUE, movedTo[0].first)
        assertEquals(Int.MAX_VALUE, movedTo[1].first)
        assertTrue(movedTo[2].second < posY)
        assertTrue(movedTo[3].second > posY)

        view.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
        view.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS, null)
        assertEquals(1, a11yFocusCalls)
        assertEquals(1, a11yClearCalls)
        assertEquals(0, cancelCalls)
        view.resetPressState()

        // UnderdampedSpringInterpolator endpoints and bounded overshoot.
        val spring = UnderdampedSpringInterpolator(dampingRatio = 0.65f, stiffness = 500f, durationMs = 300L)
        assertEquals(0f, spring.getInterpolation(-0.2f), 0.0001f)
        assertEquals(0f, spring.getInterpolation(0f), 0.0001f)
        assertEquals(1f, spring.getInterpolation(1f), 0.0001f)
        assertEquals(1f, spring.getInterpolation(1.5f), 0.0001f)
        var maxSample = 0f
        for (step in 1 until 100) {
            val v = spring.getInterpolation(step / 100f)
            assertTrue("Spring value must be finite and non-negative: $v", v.isFinite() && v >= 0f)
            assertTrue("Spring overshoot must stay bounded (< 1.25): $v", v < 1.25f)
            if (v > maxSample) maxSample = v
        }
        assertTrue("Underdamped spring must overshoot 1.0 slightly (max=$maxSample)", maxSample > 1.0f)
    }

    // --- IntelligentSearchAppFunctions guards, profile exclusion & fail-closed settings ---

    @Test
    fun appFunctionsEnforceColdHeadlessDefaultDirectBootProfileExclusionAndFailClosedSettings() = runBlocking {
        // Cold headless service process starts with full warmup not yet triggered.
        assertFalse(App.isFullWarmupStarted())

        val personalUser = Process.myUserHandle()
        val otherUser = UserHandle.getUserHandleForUid(10 * 100_000)
        val personalApp = AppItem("Clock", "com.example.clock", userHandle = personalUser, profileType = ProfileType.PERSONAL)
        val workApp = AppItem("Clock Work", "com.example.clock.work", userHandle = otherUser, profileType = ProfileType.WORK)
        val privateApp = AppItem("Clock Private", "com.example.clock.priv", userHandle = otherUser, profileType = ProfileType.PRIVATE, isPrivateProfile = true)
        val cloneApp = AppItem("Clock Clone", "com.example.clock.clone", userHandle = otherUser, profileType = ProfileType.CLONE)
        val allApps = listOf(personalApp, workApp, privateApp, cloneApp)

        assertTrue(isPersonalProfileApp(personalApp, personalUser))
        assertFalse(isPersonalProfileApp(workApp, personalUser))
        assertFalse(isPersonalProfileApp(privateApp, personalUser))
        assertFalse(isPersonalProfileApp(cloneApp, personalUser))

        // Direct Boot (isUserUnlocked == false) fails closed across app search & openApp.
        shadowOf(app.getSystemService(UserManager::class.java)).setUserUnlocked(false)
        assertFalse(isDeviceUnlockedForAssistant(app))
        val onSettings = IntelligentSearchSettings(searchApps = true, searchCalculator = true)
        assertEquals(emptyList<AppSearchResult>(), appSearchResults(app, onSettings, "clock", 10) { allApps })
        assertFalse(openAppResult(app, onSettings, "com.example.clock", { allApps }).opened)

        // Unlocked: excludes private/work/clone profiles and hidden apps; null settings fails closed.
        shadowOf(app.getSystemService(UserManager::class.java)).setUserUnlocked(true)
        assertTrue(isDeviceUnlockedForAssistant(app))
        assertEquals(
            listOf(AppSearchResult("Clock", "com.example.clock")),
            appSearchResults(app, onSettings, "clock", 10) { allApps }
        )
        assertEquals(emptyList<AppSearchResult>(), appSearchResults(app, settings = null, "clock", 10) { allApps })
        assertNull(calculation(settings = null, "2 + 2"))
        assertEquals(CalculationResult("2 + 2", "4"), calculation(onSettings, "2 + 2"))
        assertFalse(openAppResult(app, settings = null, "com.example.clock", { allApps }).opened)
        assertFalse(openAppResult(app, onSettings, "com.example.clock.priv", { allApps }).opened)

        // Acronym & folder name helpers.
        val acronymApps = listOf(AppItem("Google Keep Notes", "com.google.android.keep", userHandle = personalUser))
        assertEquals(
            listOf(AppSearchResult("Google Keep Notes", "com.google.android.keep")),
            appSearchResults(app, onSettings, "gkn", 5) { acronymApps }
        )
        assertEquals("Invoices", extractFileFolderName(FileItem("bill.pdf", "Docs/Invoices/bill.pdf", "application/pdf", "")))
    }

    // --- Helpers ---

    private fun createRecognitionCallback(
        service: IntelligentRecognitionService,
        uid: Int,
        packageName: String,
        errors: MutableList<Int>
    ): RecognitionService.Callback {
        val listenerInterface = Class.forName("android.speech.IRecognitionListener")
        val token = Binder()
        var proxyRef: Any? = null
        val proxy = Proxy.newProxyInstance(
            listenerInterface.classLoader,
            arrayOf(listenerInterface)
        ) { _, method, args ->
            when (method.name) {
                "asBinder" -> token
                "onError" -> {
                    errors += args?.get(0) as Int
                    null
                }
                "equals" -> args?.get(0) === proxyRef
                "hashCode" -> System.identityHashCode(token)
                else -> null
            }
        }
        proxyRef = proxy
        val attribution = AttributionSource.Builder(uid).setPackageName(packageName).build()
        val ctor = RecognitionService.Callback::class.java.getDeclaredConstructor(
            RecognitionService::class.java,
            listenerInterface,
            AttributionSource::class.java
        )
        ctor.isAccessible = true
        return ctor.newInstance(service, proxy, attribution)
    }

    private fun generateEcKeyPair(): KeyPair =
        KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02X".format(it) }

    private fun buildMinimalAttestationExt(hwEnforcedBody: ByteArray): ByteArray {
        val seq = derTlv(
            0x30,
            concat(
                derInt(4),
                derEnum(1),
                derInt(41),
                derEnum(1),
                derTlv(0x04, byteArrayOf(1, 2, 3)),
                derTlv(0x04, ByteArray(0)),
                derTlv(0x30, ByteArray(0)),
                derTlv(0x30, hwEnforcedBody)
            )
        )
        return derTlv(0x04, seq)
    }

    private fun buildAttestationExt(
        attLevel: Int,
        kmLevel: Int,
        challenge: ByteArray,
        deviceLocked: Boolean = true,
        verifiedBootState: Int = 0,
        osPatchLevel: Int = 202612
    ): ByteArray {
        val rot = derTlv(
            0x30,
            concat(
                derTlv(0x04, ByteArray(32)),
                derTlv(0x01, byteArrayOf(if (deviceLocked) 0xFF.toByte() else 0x00)),
                derEnum(verifiedBootState)
            )
        )
        val hwBody = concat(
            derContextConstructed(704, rot),
            derContextConstructed(706, derInt(osPatchLevel))
        )
        val keyDesc = derTlv(
            0x30,
            concat(
                derInt(4),
                derEnum(attLevel),
                derInt(41),
                derEnum(kmLevel),
                derTlv(0x04, challenge),
                derTlv(0x04, ByteArray(0)),
                derTlv(0x30, ByteArray(0)),
                derTlv(0x30, hwBody)
            )
        )
        return derTlv(0x04, keyDesc)
    }

    private fun buildX509Cert(
        subject: X500Principal,
        issuer: X500Principal,
        subjectKey: PublicKey,
        signingKey: PrivateKey,
        serial: Int,
        isCa: Boolean,
        extOid: String? = null,
        extOctetString: ByteArray? = null
    ): X509Certificate {
        val sigAlgId = derTlv(0x30, derOid("1.2.840.10045.4.3.2"))
        val validity = derTlv(
            0x30,
            concat(
                derTlv(0x17, "200101000000Z".toByteArray(Charsets.US_ASCII)),
                derTlv(0x17, "491231235959Z".toByteArray(Charsets.US_ASCII))
            )
        )
        val extensions = mutableListOf<ByteArray>()
        val bcVal = if (isCa) derTlv(0x30, derTlv(0x01, byteArrayOf(0xFF.toByte()))) else derTlv(0x30, ByteArray(0))
        extensions += derExtension("2.5.29.19", isCa, derTlv(0x04, bcVal))
        if (isCa) {
            extensions += derExtension("2.5.29.15", true, derTlv(0x04, derTlv(0x03, byteArrayOf(0x02, 0x04))))
        }
        if (extOid != null && extOctetString != null) {
            extensions += derExtension(extOid, false, extOctetString)
        }
        val tbs = derTlv(
            0x30,
            concat(
                derTlv(0xA0, derInt(2)),
                derInt(serial),
                sigAlgId,
                issuer.encoded,
                validity,
                subject.encoded,
                subjectKey.encoded,
                derTlv(0xA3, derTlv(0x30, concat(*extensions.toTypedArray())))
            )
        )
        val sig = Signature.getInstance("SHA256withECDSA").apply {
            initSign(signingKey)
            update(tbs)
        }.sign()
        val certBytes = derTlv(0x30, concat(tbs, sigAlgId, derTlv(0x03, concat(byteArrayOf(0x00), sig))))
        return CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(certBytes)) as X509Certificate
    }

    private fun derExtension(oid: String, critical: Boolean, valueOctetString: ByteArray): ByteArray =
        if (critical) derTlv(0x30, concat(derOid(oid), derTlv(0x01, byteArrayOf(0xFF.toByte())), valueOctetString))
        else derTlv(0x30, concat(derOid(oid), valueOctetString))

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

    private fun derInt(value: Int): ByteArray = derTlv(0x02, positiveIntBytes(value))
    private fun derEnum(value: Int): ByteArray = derTlv(0x0A, positiveIntBytes(value))

    private fun positiveIntBytes(value: Int): ByteArray {
        if (value == 0) return byteArrayOf(0x00)
        val bytes = mutableListOf<Byte>()
        var v = value
        while (v > 0) {
            bytes.add((v and 0xFF).toByte())
            v = v ushr 8
        }
        bytes.reverse()
        if ((bytes[0].toInt() and 0x80) != 0) bytes.add(0, 0x00)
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
        else -> byteArrayOf(0x82.toByte(), (length ushr 8).toByte(), length.toByte())
    }

    private fun concat(vararg arrays: ByteArray): ByteArray {
        val out = ByteArray(arrays.sumOf { it.size })
        var pos = 0
        for (arr in arrays) {
            System.arraycopy(arr, 0, out, pos, arr.size)
            pos += arr.size
        }
        return out
    }
}
