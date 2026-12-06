package com.pixel.intelligentsearch.core.answers

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume

/** The phone's approximate location, for weather answers about "here". Tests replace it. */
interface DeviceLocation {
    /** Whether approximate location may be read (the user allowed it). */
    fun permitted(): Boolean

    /** Latitude and longitude to about a kilometre, or null when the phone can't tell soon enough. */
    suspend fun approximate(): Pair<Double, Double>?

    /** Where the phone roughly is, at once when Android remembers a recent fix, else as [approximate]. */
    suspend fun quick(): Pair<Double, Double>? = approximate()
}

/**
 * [DeviceLocation] from Android's location service with approximate (coarse) location only, which is all a forecast
 * needs: the app never asks for precise location. A fresh last-known fix (< 15 min) is returned immediately; otherwise
 * live providers are raced concurrently under a single 4s cap, falling back to any last-known fix.
 */
class AndroidDeviceLocation(context: Context) : DeviceLocation {
    private val appContext = context.applicationContext

    override fun permitted(): Boolean =
        appContext.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    // permitted() is checked first; a permission revoked in between only makes the calls fail, which is caught.
    @android.annotation.SuppressLint("MissingPermission")
    override suspend fun approximate(): Pair<Double, Double>? {
        if (!permitted()) return null
        val manager = appContext.getSystemService(LocationManager::class.java) ?: return null
        val enabledProviders = LIVE_PROVIDERS
            .filter { runCatching { manager.isProviderEnabled(it) }.getOrDefault(false) }
        if (enabledProviders.isEmpty()) return null

        val lastKnown = bestLastKnown(manager)
        if (lastKnown != null && isFresh(lastKnown)) {
            return lastKnown.latitude to lastKnown.longitude
        }

        val fresh = withTimeoutOrNull(FIX_TIMEOUT_MS) {
            if (enabledProviders.size == 1) {
                currentLocation(manager, enabledProviders[0])
            } else {
                raceProviders(manager, enabledProviders)
            }
        }
        if (fresh != null) return fresh.latitude to fresh.longitude
        val fallback = lastKnown ?: bestLastKnown(manager) ?: return null
        return fallback.latitude to fallback.longitude
    }

    @android.annotation.SuppressLint("MissingPermission")
    override suspend fun quick(): Pair<Double, Double>? {
        if (!permitted()) return null
        val manager = appContext.getSystemService(LocationManager::class.java) ?: return null
        val known = bestLastKnown(manager)
        return known?.let { it.latitude to it.longitude } ?: approximate()
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun bestLastKnown(manager: LocationManager): Location? =
        LAST_KNOWN_PROVIDERS.firstNotNullOfOrNull { runCatching { manager.getLastKnownLocation(it) }.getOrNull() }

    private fun isFresh(location: Location): Boolean {
        val elapsedNanos = location.elapsedRealtimeNanos
        if (elapsedNanos > 0L) {
            val ageNanos = SystemClock.elapsedRealtimeNanos() - elapsedNanos
            return ageNanos in 0L..FRESH_FIX_MAX_AGE_NANOS
        }
        val timeMs = location.time
        return timeMs > 0L && (System.currentTimeMillis() - timeMs) in 0L..FRESH_FIX_MAX_AGE_MS
    }

    @android.annotation.SuppressLint("MissingPermission")
    private suspend fun currentLocation(manager: LocationManager, provider: String): Location? =
        suspendCancellableCoroutine { continuation ->
            val signal = CancellationSignal()
            continuation.invokeOnCancellation { signal.cancel() }
            try {
                manager.getCurrentLocation(provider, signal, Dispatchers.IO.asExecutor()) { location ->
                    if (continuation.isActive) continuation.resume(location)
                }
            } catch (_: Exception) {
                if (continuation.isActive) continuation.resume(null)
            }
        }

    @android.annotation.SuppressLint("MissingPermission")
    private suspend fun raceProviders(manager: LocationManager, providers: List<String>): Location? =
        suspendCancellableCoroutine { continuation ->
            val signals = List(providers.size) { CancellationSignal() }
            val completed = AtomicBoolean(false)
            val remaining = AtomicInteger(providers.size)
            val executor = Dispatchers.IO.asExecutor()
            fun cancelAll() {
                for (signal in signals) runCatching { signal.cancel() }
            }
            continuation.invokeOnCancellation { cancelAll() }
            for (i in providers.indices) {
                try {
                    manager.getCurrentLocation(providers[i], signals[i], executor) { location ->
                        if (location != null) {
                            if (completed.compareAndSet(false, true)) {
                                cancelAll()
                                if (continuation.isActive) continuation.resume(location)
                            }
                        } else if (remaining.decrementAndGet() == 0 && completed.compareAndSet(false, true)) {
                            if (continuation.isActive) continuation.resume(null)
                        }
                    }
                } catch (_: Exception) {
                    if (remaining.decrementAndGet() == 0 && completed.compareAndSet(false, true)) {
                        if (continuation.isActive) continuation.resume(null)
                    }
                }
            }
        }

    private companion object {
        const val FIX_TIMEOUT_MS = 4_000L
        val FRESH_FIX_MAX_AGE_MS = TimeUnit.MINUTES.toMillis(15)
        val FRESH_FIX_MAX_AGE_NANOS = TimeUnit.MINUTES.toNanos(15)
        val LIVE_PROVIDERS = listOf(LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER)
        val LAST_KNOWN_PROVIDERS = listOf(
            LocationManager.FUSED_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER
        )
    }
}
