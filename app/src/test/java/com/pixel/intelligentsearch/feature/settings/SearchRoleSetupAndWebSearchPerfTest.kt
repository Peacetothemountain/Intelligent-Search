package com.pixel.intelligentsearch.feature.settings

import android.animation.ValueAnimator
import android.content.Context
import android.os.Looper
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.theme.IntelligentSearchTheme
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import java.io.InputStream
import java.io.OutputStream
import java.security.Key
import java.security.KeyStoreSpi
import java.security.Provider
import java.security.Security
import java.security.cert.Certificate
import java.time.Duration
import java.util.Collections
import java.util.Date
import java.util.Enumeration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, qualifiers = "w412dp-h915dp-xhdpi")
class SearchRoleSetupAndWebSearchPerfTest {

    @get:Rule(order = 0) val hilt = HiltAndroidRule(this)
    @get:Rule(order = 1) val compose = createComposeRule()

    private class TestLifecycleOwner : LifecycleOwner {
        val registry = LifecycleRegistry.createUnsafe(this).apply {
            currentState = Lifecycle.State.RESUMED
        }
        override val lifecycle: Lifecycle get() = registry
    }

    class EmptyKeyStore : KeyStoreSpi() {
        override fun engineGetKey(alias: String?, password: CharArray?): Key? = null
        override fun engineGetCertificateChain(alias: String?): Array<Certificate>? = null
        override fun engineGetCertificate(alias: String?): Certificate? = null
        override fun engineGetCreationDate(alias: String?): Date? = null
        override fun engineSetKeyEntry(alias: String?, key: Key?, password: CharArray?, chain: Array<out Certificate>?) = Unit
        override fun engineSetKeyEntry(alias: String?, key: ByteArray?, chain: Array<out Certificate>?) = Unit
        override fun engineSetCertificateEntry(alias: String?, cert: Certificate?) = Unit
        override fun engineDeleteEntry(alias: String?) = Unit
        override fun engineAliases(): Enumeration<String> = Collections.emptyEnumeration()
        override fun engineContainsAlias(alias: String?) = false
        override fun engineSize() = 0
        override fun engineIsKeyEntry(alias: String?) = false
        override fun engineIsCertificateEntry(alias: String?) = false
        override fun engineGetCertificateAlias(cert: Certificate?): String? = null
        override fun engineStore(stream: OutputStream?, password: CharArray?) = Unit
        override fun engineLoad(stream: InputStream?, password: CharArray?) = Unit
    }

    private val provider = object : Provider("AndroidKeyStore", 1.0, "Empty Android Keystore for tests") {
        init { put("KeyStore.AndroidKeyStore", EmptyKeyStore::class.java.name) }
    }

    @Before
    fun setUp() {
        hilt.inject()
        Security.addProvider(provider)
    }

    @After
    fun tearDown() {
        setAnimatorDurationScale(1f)
        Security.removeProvider(provider.name)
    }

    @Test
    fun rememberPhoneSetupStateChecksOnOpenResumeAndRefreshWithoutPollingLoop() {
        val owner = TestLifecycleOwner()
        val reads = AtomicInteger(0)
        var latestHandle: PhoneSetupHandle? = null
        val reader: (Context) -> PhoneSetupState = { _ ->
            val n = reads.incrementAndGet()
            PhoneSetupState(usbDebugging = true, listed = n >= 2, roleHeld = n >= 2)
        }

        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(
                LocalLifecycleOwner provides owner,
                LocalPhoneSetupReader provides reader
            ) {
                latestHandle = rememberPhoneSetupState(LocalContext.current)
            }
        }
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()

        assertEquals("must read exactly once on initial open", 1, reads.get())
        assertFalse(requireNotNull(latestHandle).state.roleHeld)

        // Advance well past the old 2-second polling interval: zero additional reads should happen while idle.
        compose.mainClock.advanceTimeBy(10_000L)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(10))
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
        assertEquals("idle dialog must not run a 2-second polling loop", 1, reads.get())

        // Returning from Android's Default Apps settings fires ON_PAUSE -> ON_RESUME and refreshes once.
        compose.runOnUiThread {
            owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        flushFrames()

        assertEquals("ON_RESUME must trigger a fresh role check", 2, reads.get())
        assertTrue(requireNotNull(latestHandle).state.roleHeld)

        // Immediate refresh callback (such as after an activity result) refreshes once more.
        compose.runOnUiThread { requireNotNull(latestHandle).refresh() }
        flushFrames()
        assertEquals("explicit refresh must trigger an immediate check", 3, reads.get())
    }

    @Test
    fun rememberPhoneSetupStateRunsReaderOffMainThreadOnIoDispatcher() {
        val owner = TestLifecycleOwner()
        val ranOffMain = AtomicBoolean(false)
        val latch = CountDownLatch(1)
        val reader: (Context) -> PhoneSetupState = { _ ->
            ranOffMain.set(Thread.currentThread() !== Looper.getMainLooper().thread)
            latch.countDown()
            PhoneSetupState(roleHeld = true)
        }

        compose.setContent {
            CompositionLocalProvider(
                LocalLifecycleOwner provides owner,
                LocalPhoneSetupDispatcher provides Dispatchers.IO,
                LocalPhoneSetupReader provides reader
            ) {
                rememberPhoneSetupState(LocalContext.current)
            }
        }
        compose.waitForIdle()
        assertTrue("IO reader should execute promptly", latch.await(5, TimeUnit.SECONDS))
        assertTrue("setup/role IPC reader must execute off the main thread", ranOffMain.get())
    }

    @Test
    fun searchRoleInfoDialogConsolidatesChecksToSingleOpenAndResumePassWithoutPolling() {
        setAnimatorDurationScale(0f)
        val owner = TestLifecycleOwner()
        val reads = AtomicInteger(0)
        val reader: (Context) -> PhoneSetupState = { _ ->
            val n = reads.incrementAndGet()
            PhoneSetupState(usbDebugging = true, listed = n >= 2, roleHeld = n >= 2)
        }

        compose.mainClock.autoAdvance = false
        compose.setContent {
            IntelligentSearchTheme(darkTheme = false) {
                CompositionLocalProvider(
                    LocalLifecycleOwner provides owner,
                    LocalPhoneSetupReader provides reader
                ) {
                    SearchRoleInfoDialog(LocalContext.current) {}
                }
            }
        }
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()

        assertEquals("dialog, cards, and setup path must share a single initial read", 1, reads.get())
        compose.onNodeWithText("Copy Commands").assertExists()

        // No 2-second polling loop while the dialog sits open.
        compose.mainClock.advanceTimeBy(8_000L)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(8))
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
        assertEquals("SearchRoleInfoDialog must not poll every 2 seconds", 1, reads.get())

        // Returning from Default Apps settings updates the whole dialog via one ON_RESUME check.
        compose.runOnUiThread {
            owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        flushFrames()

        assertEquals("ON_RESUME must trigger exactly one consolidated refresh", 2, reads.get())
        compose.onNodeWithText("Intelligent Search is your default search engine.").assertExists()
    }

    private fun flushFrames() {
        compose.waitForIdle()
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
    }

    @Test
    fun webSearchScreenComposesCleanlyWithDeferredBottomBlur() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences(SettingsManager.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().clear().commit()

        compose.setContent {
            IntelligentSearchTheme(darkTheme = false) {
                WebSearchScreen(prefs = prefs, onBack = {})
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Search Engine").assertExists()
        compose.onNodeWithText("Quick Web Shortcuts").assertExists()
    }

    private fun setAnimatorDurationScale(scale: Float) {
        ValueAnimator::class.java
            .getMethod("setDurationScale", Float::class.javaPrimitiveType)
            .invoke(null, scale)
    }
}
