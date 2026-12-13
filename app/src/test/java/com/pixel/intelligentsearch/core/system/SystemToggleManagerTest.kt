package com.pixel.intelligentsearch.core.system

import android.app.Application
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkInfo
import android.net.wifi.WifiManager
import android.os.Looper
import android.provider.Settings
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.core.theme.IntelligentSearchTheme
import com.pixel.intelligentsearch.core.ui.SystemToggleCard
import com.pixel.intelligentsearch.core.ui.SystemToggleUiState
import com.pixel.intelligentsearch.installActivityFor
import com.pixel.intelligentsearch.settingsPage
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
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
import org.robolectric.shadows.ShadowCameraCharacteristics
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.shadows.ShadowNetworkInfo

/**
 * Verifies live state reading and toggling for Auto-Rotate, back-camera Flashlight selection, Wi-Fi state/panel
 * handling, and [SystemToggleCard] live state reconciliation without stale cached UI.
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class)
class SystemToggleManagerTest {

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

    private fun cameraCharacteristics(lensFacing: Int, hasFlash: Boolean): CameraCharacteristics =
        ShadowCameraCharacteristics.newCameraCharacteristics().also { chars ->
            val shadow = shadowOf(chars)
            shadow.set(CameraCharacteristics.LENS_FACING, lensFacing)
            shadow.set(CameraCharacteristics.FLASH_INFO_AVAILABLE, hasFlash)
        }

    // --- Flashlight ---

    @Test
    fun flashlightPrefersBackFacingFlashOverFrontFacingFlash() {
        val cameraManager = requireNotNull(app.getSystemService(CameraManager::class.java))
        val shadowCamera = shadowOf(cameraManager)
        // Register front-facing flash first to prove enumeration order cannot trigger selfie flash.
        shadowCamera.addCamera("0", cameraCharacteristics(CameraCharacteristics.LENS_FACING_FRONT, hasFlash = true))
        shadowCamera.addCamera("1", cameraCharacteristics(CameraCharacteristics.LENS_FACING_BACK, hasFlash = true))

        val manager = SystemToggleManager(app)
        assertEquals("1", manager.resolvePrimaryCameraId())

        manager.toggleTorch(true)
        assertTrue(manager.isTorchEnabled())
        assertTrue("back-facing camera torch should be enabled", shadowCamera.getTorchMode("1"))
        assertFalse(
            "front-facing selfie flash must not be enabled",
            runCatching { shadowCamera.getTorchMode("0") }.getOrDefault(false)
        )

        manager.toggleTorch(false)
        assertFalse(manager.isTorchEnabled())
        assertFalse(shadowCamera.getTorchMode("1"))
    }

    @Test
    fun flashlightFallsBackOnlyWhenNoBackCameraHasFlash() {
        val cameraManager = requireNotNull(app.getSystemService(CameraManager::class.java))
        val shadowCamera = shadowOf(cameraManager)
        shadowCamera.addCamera("0", cameraCharacteristics(CameraCharacteristics.LENS_FACING_FRONT, hasFlash = true))
        shadowCamera.addCamera("1", cameraCharacteristics(CameraCharacteristics.LENS_FACING_BACK, hasFlash = false))

        val manager = SystemToggleManager(app)
        assertEquals("0", manager.resolvePrimaryCameraId())
    }

    @Test
    fun flashlightDoesNotPoisonCacheWhenCameraListIsInitiallyEmpty() {
        val cameraManager = requireNotNull(app.getSystemService(CameraManager::class.java))
        val shadowCamera = shadowOf(cameraManager)
        val manager = SystemToggleManager(app)

        assertNull(manager.resolvePrimaryCameraId())
        manager.toggleTorch(true)
        assertFalse(manager.isTorchEnabled())

        // Once a back flash camera appears, resolution succeeds without stuck cached null.
        shadowCamera.addCamera("1", cameraCharacteristics(CameraCharacteristics.LENS_FACING_BACK, hasFlash = true))
        assertEquals("1", manager.resolvePrimaryCameraId())
        manager.toggleTorch(true)
        assertTrue(manager.isTorchEnabled())
        assertTrue(shadowCamera.getTorchMode("1"))
    }

    // --- Auto-Rotate ---

    @Test
    fun autoRotateReflectsLiveSettingAndContentObserverUpdates() {
        Settings.System.putInt(app.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0)
        val uri = Settings.System.getUriFor(Settings.System.ACCELEROMETER_ROTATION)
        val manager = SystemToggleManager(app)

        assertFalse(manager.isAutoRotateEnabled())
        manager.startObserving()
        try {
            assertFalse(manager.isAutoRotateEnabled.value)
            assertTrue(shadowOf(app.contentResolver).getContentObservers(uri).isNotEmpty())

            Settings.System.putInt(app.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 1)
            app.contentResolver.notifyChange(uri, null)
            shadowOf(Looper.getMainLooper()).idle()

            assertTrue(manager.isAutoRotateEnabled.value)
            assertTrue(manager.isAutoRotateEnabled())
        } finally {
            manager.stopObserving()
        }
        assertTrue(shadowOf(app.contentResolver).getContentObservers(uri).isEmpty())
    }

    @Test
    fun toggleAutoRotateWritesSettingWhenPermittedAndOpensWriteSettingsWhenDenied() {
        Settings.System.putInt(app.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0)
        val manager = SystemToggleManager(app)

        manager.canWriteSystemSettings = { true }
        manager.toggleAutoRotate(true)
        assertEquals(1, Settings.System.getInt(app.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0))
        assertTrue(manager.isAutoRotateEnabled())
        assertTrue(manager.isAutoRotateEnabled.value)

        manager.toggleAutoRotate(false)
        assertEquals(0, Settings.System.getInt(app.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0))
        assertFalse(manager.isAutoRotateEnabled())
        assertFalse(manager.isAutoRotateEnabled.value)

        // When WRITE_SETTINGS is not granted, toggling opens the permission screen instead of failing silently.
        manager.canWriteSystemSettings = { false }
        installActivityFor(
            Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, "package:${app.packageName}".toUri()),
            settingsPage
        )
        manager.toggleAutoRotate(true)
        assertEquals(0, Settings.System.getInt(app.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0))
        assertEquals(Settings.ACTION_MANAGE_WRITE_SETTINGS, shadowOf(app).nextStartedActivity?.action)
    }

    // --- Wi-Fi ---

    @Suppress("DEPRECATION") // NetworkInfo and setWifiEnabled are how Robolectric configures live Wi-Fi state
    @Test
    fun refreshWifiStateReflectsLiveRadioAndConnectivityWithoutStaleState() {
        val wifi = requireNotNull(app.getSystemService(WifiManager::class.java))
        val connectivity = requireNotNull(app.getSystemService(ConnectivityManager::class.java))
        val manager = SystemToggleManager(app)

        wifi.isWifiEnabled = false
        shadowOf(connectivity).setActiveNetworkInfo(null)
        assertEquals(false to "Wi-Fi is off", manager.refreshWifiState())
        assertFalse(manager.isWifiEnabled.value)
        assertFalse(manager.isWifiConnected.value)

        wifi.isWifiEnabled = true
        assertEquals(true to "Wi-Fi is on · Not connected", manager.refreshWifiState())
        assertTrue(manager.isWifiEnabled.value)
        assertFalse(manager.isWifiConnected.value)

        shadowOf(connectivity).setActiveNetworkInfo(
            ShadowNetworkInfo.newInstance(
                NetworkInfo.DetailedState.CONNECTED,
                ConnectivityManager.TYPE_WIFI,
                0,
                true,
                NetworkInfo.State.CONNECTED
            )
        )
        val caps = ShadowNetworkCapabilities.newInstance()
        shadowOf(caps).addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
        shadowOf(connectivity).setNetworkCapabilities(connectivity.activeNetwork, caps)
        assertEquals(true to "Wi-Fi is on · Connected", manager.refreshWifiState())
        assertTrue(manager.isWifiConnected.value)

        // Turning Wi-Fi off must clear any cached connected state immediately.
        wifi.isWifiEnabled = false
        assertEquals(false to "Wi-Fi is off", manager.refreshWifiState())
        assertFalse(manager.isWifiEnabled.value)
        assertFalse(manager.isWifiConnected.value)
    }

    @Test
    fun toggleWifiDirectPrefersInternetConnectivityPanelThenWifiPanelThenSettings() {
        val manager = SystemToggleManager(app)

        installActivityFor(Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY), settingsPage)
        installActivityFor(Intent(Settings.Panel.ACTION_WIFI), settingsPage)
        installActivityFor(Intent(Settings.ACTION_WIFI_SETTINGS), settingsPage)

        manager.toggleWifiDirect(true)
        assertEquals(Settings.Panel.ACTION_INTERNET_CONNECTIVITY, shadowOf(app).nextStartedActivity?.action)
    }

    @Test
    fun toggleWifiDirectFallsBackToWifiPanelWhenInternetPanelUnavailable() {
        val manager = SystemToggleManager(app)
        installActivityFor(Intent(Settings.Panel.ACTION_WIFI), settingsPage)
        installActivityFor(Intent(Settings.ACTION_WIFI_SETTINGS), settingsPage)

        manager.toggleWifiDirect(true)
        assertEquals(Settings.Panel.ACTION_WIFI, shadowOf(app).nextStartedActivity?.action)
    }

    @Test
    fun toggleWifiDirectFallsBackToWifiSettingsWhenNoPanelResolves() {
        val manager = SystemToggleManager(app)
        installActivityFor(Intent(Settings.ACTION_WIFI_SETTINGS), settingsPage)

        manager.toggleWifiDirect(true)
        assertEquals(Settings.ACTION_WIFI_SETTINGS, shadowOf(app).nextStartedActivity?.action)
    }

    // --- SystemToggleCard Live Reconciliation ---

    @Test
    fun systemToggleCardRefreshesLiveWifiStateOnResumeWithoutOptimisticFlip() {
        val owner = TestLifecycleOwner()
        var liveEnabled = false
        var liveConnected = false
        var toggled = 0

        compose.setContent {
            IntelligentSearchTheme(darkTheme = false) {
                CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                    SystemToggleCard(
                        toggleState = SystemToggleUiState(
                            id = "wifi",
                            title = "Wi-Fi",
                            subtitle = "Wi-Fi is off",
                            iconType = "wifi",
                            isEnabled = false,
                            onToggle = { toggled++ },
                            readLiveState = { liveEnabled to SystemToggleManager.wifiStatusText(liveEnabled, liveConnected) }
                        )
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onNode(isToggleable()).assertIsOff()
        compose.onNodeWithText("Wi-Fi is off").assertExists()

        // Tapping Wi-Fi opens the system panel without optimistically flipping to On.
        compose.onNode(isToggleable()).performClick()
        compose.waitForIdle()
        assertEquals(1, toggled)
        compose.onNode(isToggleable()).assertIsOff()

        // Returning from the system panel after enabling Wi-Fi refreshes live UI immediately.
        compose.runOnUiThread { owner.registry.currentState = Lifecycle.State.STARTED }
        compose.waitForIdle()
        liveEnabled = true
        liveConnected = true
        compose.runOnUiThread { owner.registry.currentState = Lifecycle.State.RESUMED }
        compose.waitForIdle()

        compose.onNode(isToggleable()).assertIsOn()
        compose.onNodeWithText("Wi-Fi is on · Connected").assertExists()
    }

    @Test
    fun systemToggleCardReconcilesFailedDirectToggleImmediatelyViaReadLiveState() {
        var attempts = 0
        compose.setContent {
            IntelligentSearchTheme(darkTheme = false) {
                SystemToggleCard(
                    toggleState = SystemToggleUiState(
                        id = "flashlight",
                        title = "Flashlight",
                        subtitle = "Flashlight is off",
                        iconType = "flashlight",
                        isEnabled = false,
                        onToggle = { attempts++ },
                        readLiveState = { false to "Flashlight is off" }
                    )
                )
            }
        }
        compose.waitForIdle()
        compose.onNode(isToggleable()).assertIsOff()

        // Even though Flashlight is a direct toggle, a failed hardware call must not leave the card stuck On.
        compose.onNode(isToggleable()).performClick()
        compose.waitForIdle()
        assertEquals(1, attempts)
        compose.onNode(isToggleable()).assertIsOff()
        compose.onNodeWithText("Flashlight is off").assertExists()
    }
}
