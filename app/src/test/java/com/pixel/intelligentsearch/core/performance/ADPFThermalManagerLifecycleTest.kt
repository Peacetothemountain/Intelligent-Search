package com.pixel.intelligentsearch.core.performance

import android.app.Application
import android.os.PowerManager
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.App
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class ADPFThermalManagerLifecycleTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        App.resetUiVisibilityCountsForTest()
    }

    @After
    fun tearDown() {
        App.resetUiVisibilityCountsForTest()
    }

    private fun powerSaveReceiverCount(): Int = shadowOf(app).registeredReceivers.count {
        it.intentFilter.hasAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
    }

    @Test
    fun repeatedForegroundBackgroundCyclesAndShutdownDoNotLeakReceiversOrSessions() {
        val baselineReceivers = powerSaveReceiverCount()
        val manager = ADPFThermalManager(app)
        try {
            assertTrue(manager.awaitMonitorIdleForTest())
            assertTrue(manager.isForegroundForTest())
            assertTrue(manager.hasRegisteredListenersForTest())
            assertEquals(baselineReceivers + 1, powerSaveReceiverCount())

            repeat(3) {
                manager.onAppBackground()
                assertTrue(manager.awaitMonitorIdleForTest())
                assertFalse(manager.isForegroundForTest())
                assertFalse(manager.hasRegisteredListenersForTest())
                assertFalse(manager.hasHintSessionForTest())
                assertEquals(baselineReceivers, powerSaveReceiverCount())

                manager.onAppForeground()
                assertTrue(manager.awaitMonitorIdleForTest())
                assertTrue(manager.isForegroundForTest())
                assertTrue(manager.hasRegisteredListenersForTest())
                assertEquals(baselineReceivers + 1, powerSaveReceiverCount())
            }
        } finally {
            manager.shutdown()
            // Duplicate shutdown must be idempotent.
            manager.shutdown()
        }

        assertFalse(manager.isForegroundForTest())
        assertFalse(manager.hasRegisteredListenersForTest())
        assertFalse(manager.hasHintSessionForTest())
        assertEquals(baselineReceivers, powerSaveReceiverCount())
        assertNull(ADPFThermalManager.getInstanceIfCreated())
    }

    @Test
    fun discoverOverlayVisibilityDrivesAdpfForegroundAndBackgroundRelease() {
        val baselineReceivers = powerSaveReceiverCount()
        val manager = ADPFThermalManager(app)
        try {
            assertTrue(manager.awaitMonitorIdleForTest())
            manager.onAppBackground()
            assertTrue(manager.awaitMonitorIdleForTest())
            assertFalse(manager.isForegroundForTest())
            assertEquals(baselineReceivers, powerSaveReceiverCount())

            // Opening Discover -1 overlay wakes ADPF monitoring.
            App.onDiscoverOverlayVisibilityChanged(true)
            assertTrue(manager.awaitMonitorIdleForTest())
            assertTrue(manager.isForegroundForTest())
            assertEquals(baselineReceivers + 1, powerSaveReceiverCount())

            // Closing or detaching Discover -1 overlay releases ADPF listeners and hint sessions.
            App.onDiscoverOverlayVisibilityChanged(false)
            assertTrue(manager.awaitMonitorIdleForTest())
            assertFalse(manager.isForegroundForTest())
            assertFalse(manager.hasRegisteredListenersForTest())
            assertFalse(manager.hasHintSessionForTest())
            assertEquals(baselineReceivers, powerSaveReceiverCount())
        } finally {
            manager.shutdown()
        }
    }
}
