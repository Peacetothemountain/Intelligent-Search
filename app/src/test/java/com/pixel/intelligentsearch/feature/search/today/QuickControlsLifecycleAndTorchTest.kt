package com.pixel.intelligentsearch.feature.search.today

import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.PowerManager
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.core.theme.IntelligentSearchTheme
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowCameraCharacteristics

/**
 * Verifies [QuickControls] gates broadcast receiver and torch-callback flow collection on `active` and
 * [Lifecycle.State.STARTED], and that flashlight camera selection prefers [CameraCharacteristics.LENS_FACING_BACK]
 * over front-facing flash units with fallback only when no back camera has flash.
 */
@HiltAndroidTest
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, qualifiers = "w412dp-h915dp-xhdpi")
class QuickControlsLifecycleAndTorchTest {

    @get:Rule(order = 0) val hilt = HiltAndroidRule(this)
    @get:Rule(order = 1) val compose = createComposeRule()

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    private class TestLifecycleOwner : LifecycleOwner {
        val registry = LifecycleRegistry.createUnsafe(this).apply {
            currentState = Lifecycle.State.RESUMED
        }
        override val lifecycle: Lifecycle get() = registry
    }

    @Before
    fun setUp() {
        hilt.inject()
    }

    @Test
    fun quickControlsUnregistersFlowCollectorsWhenInactiveOrStopped() {
        val dndCollectors = AtomicInteger(0)
        val torchCollectors = AtomicInteger(0)
        val saverCollectors = AtomicInteger(0)
        fun trackedFlow(counter: AtomicInteger): Flow<Boolean> = callbackFlow {
            counter.incrementAndGet()
            trySend(false)
            awaitClose { counter.decrementAndGet() }
        }
        val controls = object : TodayControls {
            override fun doNotDisturb(): Flow<Boolean> = trackedFlow(dndCollectors)
            override fun setDoNotDisturb(on: Boolean): Intent? = null
            override fun flashlight(): Flow<Boolean> = trackedFlow(torchCollectors)
            override fun setFlashlight(on: Boolean) {}
            override fun batterySaver(): Flow<Boolean> = trackedFlow(saverCollectors)
        }

        val owner = TestLifecycleOwner()
        var active by mutableStateOf(true)
        compose.setContent {
            IntelligentSearchTheme(darkTheme = false) {
                CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                    QuickControls(controls = controls, active = active)
                }
            }
        }
        compose.waitForIdle()
        assertEquals(1, dndCollectors.get())
        assertEquals(1, torchCollectors.get())
        assertEquals(1, saverCollectors.get())

        // Backgrounding / stopping the Discover window must unregister all collectors.
        compose.runOnUiThread { owner.registry.currentState = Lifecycle.State.CREATED }
        compose.waitForIdle()
        assertEquals(0, dndCollectors.get())
        assertEquals(0, torchCollectors.get())
        assertEquals(0, saverCollectors.get())

        // Returning to STARTED re-registers all collectors.
        compose.runOnUiThread { owner.registry.currentState = Lifecycle.State.STARTED }
        compose.waitForIdle()
        assertEquals(1, dndCollectors.get())
        assertEquals(1, torchCollectors.get())
        assertEquals(1, saverCollectors.get())

        // Closing Discover (!active) must also unregister while still STARTED.
        active = false
        compose.waitForIdle()
        assertEquals(0, dndCollectors.get())
        assertEquals(0, torchCollectors.get())
        assertEquals(0, saverCollectors.get())

        // Re-activating re-registers cleanly.
        active = true
        compose.waitForIdle()
        assertEquals(1, dndCollectors.get())
        assertEquals(1, torchCollectors.get())
        assertEquals(1, saverCollectors.get())
    }

    @Test
    fun quickControlsUnregistersAndroidBroadcastReceiversOnInactiveAndStop() {
        val sources = AndroidTodaySources(app)
        val owner = TestLifecycleOwner()
        var active by mutableStateOf(true)

        fun receiverCount(action: String): Int = shadowOf(app).registeredReceivers.count {
            it.intentFilter.hasAction(action)
        }

        compose.setContent {
            IntelligentSearchTheme(darkTheme = false) {
                CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                    QuickControls(controls = sources.controls, active = active)
                }
            }
        }
        compose.waitForIdle()
        assertEquals(1, receiverCount(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED))
        assertEquals(1, receiverCount(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))

        active = false
        compose.waitForIdle()
        assertEquals(0, receiverCount(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED))
        assertEquals(0, receiverCount(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))

        active = true
        compose.waitForIdle()
        assertEquals(1, receiverCount(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED))
        assertEquals(1, receiverCount(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))

        compose.runOnUiThread { owner.registry.currentState = Lifecycle.State.CREATED }
        compose.waitForIdle()
        assertEquals(0, receiverCount(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED))
        assertEquals(0, receiverCount(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
    }

    @Test
    fun selectFlashCameraPrefersBackFacingFlashOverFrontFacingFlash() {
        val cameraManager = requireNotNull(app.getSystemService(CameraManager::class.java))
        val shadowCamera = shadowOf(cameraManager)
        // Register front-facing flash first to prove ordering cannot trick selection into toggling selfie flash.
        shadowCamera.addCamera("0", cameraCharacteristics(CameraCharacteristics.LENS_FACING_FRONT, hasFlash = true))
        shadowCamera.addCamera("1", cameraCharacteristics(CameraCharacteristics.LENS_FACING_BACK, hasFlash = true))

        assertEquals("1", selectFlashCameraId(cameraManager))

        AndroidTodaySources(app).controls.setFlashlight(true)
        assertTrue("back-facing camera torch should be enabled", shadowCamera.getTorchMode("1"))
        assertFalse(
            "front-facing selfie flash must not be enabled",
            runCatching { shadowCamera.getTorchMode("0") }.getOrDefault(false)
        )
    }

    @Test
    fun selectFlashCameraFallsBackOnlyWhenNoBackCameraHasFlash() {
        val cameraManager = requireNotNull(app.getSystemService(CameraManager::class.java))
        val shadowCamera = shadowOf(cameraManager)
        shadowCamera.addCamera("0", cameraCharacteristics(CameraCharacteristics.LENS_FACING_FRONT, hasFlash = true))
        shadowCamera.addCamera("1", cameraCharacteristics(CameraCharacteristics.LENS_FACING_BACK, hasFlash = false))

        assertEquals("0", selectFlashCameraId(cameraManager))

        AndroidTodaySources(app).controls.setFlashlight(true)
        assertTrue("fallback flash camera should be enabled when no back flash exists", shadowCamera.getTorchMode("0"))

        shadowCamera.removeCamera("0")
        assertNull("no flash camera should be selected when none reports FLASH_INFO_AVAILABLE", selectFlashCameraId(cameraManager))
    }

    @Test
    fun flashlightFlowIgnoresFrontCameraUpdatesAndUnregistersTorchCallbackOnCancel() = runBlocking {
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_CAMERA_FLASH, true)
        val cameraManager = requireNotNull(app.getSystemService(CameraManager::class.java))
        val shadowCamera = shadowOf(cameraManager)
        shadowCamera.addCamera("0", cameraCharacteristics(CameraCharacteristics.LENS_FACING_FRONT, hasFlash = true))
        shadowCamera.addCamera("1", cameraCharacteristics(CameraCharacteristics.LENS_FACING_BACK, hasFlash = true))

        val flow = requireNotNull(AndroidTodaySources(app).controls.flashlight())
        val emissions = ArrayList<Boolean>()
        val job = launch {
            flow.collect { emissions.add(it) }
        }
        try {
            withTimeout(3_000L) {
                while (true) {
                    delay(10)
                    cameraManager.setTorchMode("1", true)
                    yield()
                    if (emissions.contains(true)) break
                }
            }
            emissions.clear()

            // Selfie flash updates must be ignored when a back-facing flash camera is selected.
            cameraManager.setTorchMode("0", true)
            cameraManager.setTorchMode("0", false)
            yield()
            assertTrue("front flash events must be ignored; got $emissions", emissions.isEmpty())

            cameraManager.setTorchMode("1", false)
            withTimeout(2_000L) {
                while (!emissions.contains(false)) delay(10)
            }

            job.cancelAndJoin()
            emissions.clear()
            cameraManager.setTorchMode("1", true)
            cameraManager.setTorchMode("1", false)
            assertTrue("cancelled flashlight flow must unregister TorchCallback; got $emissions", emissions.isEmpty())
        } finally {
            job.cancel()
        }
    }

    private fun cameraCharacteristics(lensFacing: Int, hasFlash: Boolean): CameraCharacteristics =
        ShadowCameraCharacteristics.newCameraCharacteristics().also { chars ->
            val shadow = shadowOf(chars)
            shadow.set(CameraCharacteristics.LENS_FACING, lensFacing)
            shadow.set(CameraCharacteristics.FLASH_INFO_AVAILABLE, hasFlash)
        }
}
