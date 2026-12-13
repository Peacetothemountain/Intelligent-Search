package com.pixel.intelligentsearch.core.answers

import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Collections
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class DeviceLocationTest {

    private class FakeLocationSource : LocationSource {
        val enabledProviders = mutableSetOf(LocationManager.FUSED_PROVIDER)
        val lastKnown = mutableMapOf<String, Location>()
        val currentRequests: MutableList<String> = Collections.synchronizedList(mutableListOf())
        val signals: MutableList<Pair<String, CancellationSignal>> = Collections.synchronizedList(mutableListOf())
        var onCurrentLocation: (String, CancellationSignal, (Location?) -> Unit) -> Unit = { _, _, consumer ->
            consumer(null)
        }

        override fun isProviderEnabled(provider: String): Boolean = provider in enabledProviders

        override fun getLastKnownLocation(provider: String): Location? = lastKnown[provider]

        override fun getCurrentLocation(
            provider: String,
            signal: CancellationSignal,
            executor: Executor,
            consumer: (Location?) -> Unit
        ) {
            currentRequests += provider
            signals += provider to signal
            onCurrentLocation(provider, signal, consumer)
        }
    }

    private fun location(
        provider: String,
        lat: Double,
        lon: Double,
        elapsedNanos: Long = 0L,
        timeMs: Long = 0L
    ): Location = Location(provider).apply {
        latitude = lat
        longitude = lon
        elapsedRealtimeNanos = elapsedNanos
        time = timeMs
    }

    @Test
    fun freshLastKnownFixReturnsImmediatelyWithoutWakingLiveProviders() = runBlocking {
        val nowNanos = TimeUnit.MINUTES.toNanos(100)
        val source = FakeLocationSource().apply {
            lastKnown[LocationManager.FUSED_PROVIDER] = location(
                LocationManager.FUSED_PROVIDER, 40.71, -74.01,
                elapsedNanos = nowNanos - TimeUnit.MINUTES.toNanos(5)
            )
        }
        val device = AndroidDeviceLocation(
            isPermitted = { true },
            locationSource = { source },
            nowElapsedNanos = { nowNanos },
            nowWallMs = { 1_000_000L }
        )

        assertEquals(40.71 to -74.01, device.approximate())
        assertEquals(40.71 to -74.01, device.quick())
        assertTrue(source.currentRequests.isEmpty())
    }

    @Test
    fun staleLastKnownByElapsedRealtimeTriggersFreshFixInApproximateAndQuick() = runBlocking {
        val nowNanos = TimeUnit.MINUTES.toNanos(100)
        val fresh = location(LocationManager.FUSED_PROVIDER, 35.68, 139.69, elapsedNanos = nowNanos)
        val source = FakeLocationSource().apply {
            lastKnown[LocationManager.FUSED_PROVIDER] = location(
                LocationManager.FUSED_PROVIDER, 40.71, -74.01,
                elapsedNanos = nowNanos - TimeUnit.MINUTES.toNanos(25)
            )
            onCurrentLocation = { _, _, consumer -> consumer(fresh) }
        }
        val device = AndroidDeviceLocation(
            isPermitted = { true },
            locationSource = { source },
            nowElapsedNanos = { nowNanos },
            nowWallMs = { 1_000_000L }
        )

        assertEquals(35.68 to 139.69, device.quick())
        assertEquals(35.68 to 139.69, device.approximate())
        assertEquals(2, source.currentRequests.size)
    }

    @Test
    fun staleLastKnownByWallClockTriggersFreshFixWhenElapsedIsZero() = runBlocking {
        val nowMs = TimeUnit.HOURS.toMillis(10)
        val fresh = location(LocationManager.NETWORK_PROVIDER, 51.50, -0.12, timeMs = nowMs)
        val source = FakeLocationSource().apply {
            enabledProviders.clear()
            enabledProviders += LocationManager.NETWORK_PROVIDER
            lastKnown[LocationManager.NETWORK_PROVIDER] = location(
                LocationManager.NETWORK_PROVIDER, 48.85, 2.35,
                elapsedNanos = 0L,
                timeMs = nowMs - TimeUnit.MINUTES.toMillis(20)
            )
            onCurrentLocation = { _, _, consumer -> consumer(fresh) }
        }
        val device = AndroidDeviceLocation(
            isPermitted = { true },
            locationSource = { source },
            nowElapsedNanos = { TimeUnit.HOURS.toNanos(10) },
            nowWallMs = { nowMs }
        )

        assertEquals(51.50 to -0.12, device.approximate())
        assertEquals(listOf(LocationManager.NETWORK_PROVIDER), source.currentRequests)
    }

    @Test
    fun bestLastKnownPicksFreshestProviderOverStaleFusedFix() = runBlocking {
        val nowNanos = TimeUnit.MINUTES.toNanos(200)
        val source = FakeLocationSource().apply {
            lastKnown[LocationManager.FUSED_PROVIDER] = location(
                LocationManager.FUSED_PROVIDER, 10.0, 10.0,
                elapsedNanos = nowNanos - TimeUnit.HOURS.toNanos(2)
            )
            lastKnown[LocationManager.NETWORK_PROVIDER] = location(
                LocationManager.NETWORK_PROVIDER, 51.50, -0.12,
                elapsedNanos = nowNanos - TimeUnit.MINUTES.toNanos(2)
            )
        }
        val device = AndroidDeviceLocation(
            isPermitted = { true },
            locationSource = { source },
            nowElapsedNanos = { nowNanos },
            nowWallMs = { 1_000_000L }
        )

        assertEquals(51.50 to -0.12, device.quick())
        assertTrue(source.currentRequests.isEmpty())
    }

    @Test
    fun timedOutFreshFixCancelsSignalAndRejectsAncientLastKnown() = runBlocking {
        val nowNanos = TimeUnit.MINUTES.toNanos(120)
        val source = FakeLocationSource().apply {
            lastKnown[LocationManager.FUSED_PROVIDER] = location(
                LocationManager.FUSED_PROVIDER, 40.71, -74.01,
                elapsedNanos = nowNanos - TimeUnit.MINUTES.toNanos(45)
            )
            // Never invokes consumer to force timeout.
            onCurrentLocation = { _, _, _ -> }
        }
        val device = AndroidDeviceLocation(
            isPermitted = { true },
            locationSource = { source },
            nowElapsedNanos = { nowNanos },
            nowWallMs = { 1_000_000L },
            fixTimeoutMs = 50L
        )

        assertNull(device.approximate())
        assertEquals(1, source.signals.size)
        assertTrue("timeout must cancel CancellationSignal", source.signals.single().second.isCanceled)
    }

    @Test
    fun moderatelyStaleLastKnownActsAsFallbackWhenLiveFixReturnsNull() = runBlocking {
        val nowNanos = TimeUnit.MINUTES.toNanos(120)
        val source = FakeLocationSource().apply {
            lastKnown[LocationManager.FUSED_PROVIDER] = location(
                LocationManager.FUSED_PROVIDER, 48.85, 2.35,
                elapsedNanos = nowNanos - TimeUnit.MINUTES.toNanos(20)
            )
            onCurrentLocation = { _, _, consumer -> consumer(null) }
        }
        val device = AndroidDeviceLocation(
            isPermitted = { true },
            locationSource = { source },
            nowElapsedNanos = { nowNanos },
            nowWallMs = { 1_000_000L }
        )

        assertEquals(48.85 to 2.35, device.approximate())
        assertEquals(1, source.currentRequests.size)
    }

    @Test
    fun racingProvidersCancelsLosingProviderOnceWinnerResponds() = runBlocking {
        val nowNanos = TimeUnit.MINUTES.toNanos(60)
        val winner = location(LocationManager.NETWORK_PROVIDER, 37.77, -122.42, elapsedNanos = nowNanos)
        val source = FakeLocationSource().apply {
            enabledProviders += LocationManager.NETWORK_PROVIDER
            onCurrentLocation = { provider, _, consumer ->
                if (provider == LocationManager.NETWORK_PROVIDER) {
                    consumer(winner)
                }
            }
        }
        val device = AndroidDeviceLocation(
            isPermitted = { true },
            locationSource = { source },
            nowElapsedNanos = { nowNanos },
            nowWallMs = { 1_000_000L }
        )

        assertEquals(37.77 to -122.42, device.approximate())
        val fusedSignal = source.signals.first { it.first == LocationManager.FUSED_PROVIDER }.second
        assertTrue("losing provider signal must be cancelled", fusedSignal.isCanceled)
    }

    @Test
    fun unpermittedReturnsNullWithoutAccessingLocationSource() = runBlocking {
        var accessed = false
        val device = AndroidDeviceLocation(
            isPermitted = { false },
            locationSource = {
                accessed = true
                FakeLocationSource()
            }
        )

        assertNull(device.approximate())
        assertNull(device.quick())
        assertTrue(!accessed)
    }
}
