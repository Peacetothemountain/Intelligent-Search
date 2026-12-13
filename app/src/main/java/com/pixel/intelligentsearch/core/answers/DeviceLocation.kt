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
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume

/** Thin seam over [LocationManager] so freshness, timeout, and cancellation logic can be unit tested deterministically. */
internal interface LocationSource {
    fun isProviderEnabled(provider: String): Boolean
    fun getLastKnownLocation(provider: String): Location?
    fun getCurrentLocation(
        provider: String,
        signal: CancellationSignal,
        executor: Executor,
        consumer: (Location?) -> Unit
    )
}

@android.annotation.SuppressLint("MissingPermission")
private class AndroidLocationSource(private val manager: LocationManager) : LocationSource {
    override fun isProviderEnabled(provider: String): Boolean = manager.isProviderEnabled(provider)
    override fun getLastKnownLocation(provider: String): Location? = manager.getLastKnownLocation(provider)
    override fun getCurrentLocation(
        provider: String,
        signal: CancellationSignal,
        executor: Executor,
        consumer: (Location?) -> Unit
    ) {
        manager.getCurrentLocation(provider, signal, executor, consumer)
    }
}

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
 * live providers are raced concurrently under a single 4s cap, falling back only to a recent last-known fix (< 30 min).
 */
class AndroidDeviceLocation internal constructor(
    private val isPermitted: () -> Boolean,
    private val locationSource: () -> LocationSource?,
    private val nowElapsedNanos: () -> Long = SystemClock::elapsedRealtimeNanos,
    private val nowWallMs: () -> Long = System::currentTimeMillis,
    private val fixTimeoutMs: Long = FIX_TIMEOUT_MS
) : DeviceLocation {
    constructor(context: Context) : this(
        isPermitted = permissionCheck(context.applicationContext),
        locationSource = sourceFactory(context.applicationContext)
    )

    override fun permitted(): Boolean = isPermitted()

    // permitted() is checked first; a permission revoked in between only makes the calls fail, which is caught.
    override suspend fun approximate(): Pair<Double, Double>? {
        if (!permitted()) return null
        val source = locationSource() ?: return null
        val enabledProviders = LIVE_PROVIDERS
            .filter { runCatching { source.isProviderEnabled(it) }.getOrDefault(false) }
        if (enabledProviders.isEmpty()) return null

        val lastKnown = bestLastKnown(source)
        if (lastKnown != null && isFresh(lastKnown)) {
            return lastKnown.latitude to lastKnown.longitude
        }

        val fresh = withTimeoutOrNull(fixTimeoutMs) {
            if (enabledProviders.size == 1) {
                currentLocation(source, enabledProviders[0])
            } else {
                raceProviders(source, enabledProviders)
            }
        }
        if (fresh != null) return fresh.latitude to fresh.longitude
        val fallback = bestLastKnown(source) ?: lastKnown
        if (fallback != null && isUsableFallback(fallback)) {
            return fallback.latitude to fallback.longitude
        }
        return null
    }

    override suspend fun quick(): Pair<Double, Double>? {
        if (!permitted()) return null
        val source = locationSource() ?: return null
        val known = bestLastKnown(source)
        if (known != null && isFresh(known)) {
            return known.latitude to known.longitude
        }
        return approximate()
    }

    private fun bestLastKnown(source: LocationSource): Location? {
        var best: Location? = null
        var bestAge = Long.MAX_VALUE
        for (provider in LAST_KNOWN_PROVIDERS) {
            val candidate = runCatching { source.getLastKnownLocation(provider) }.getOrNull() ?: continue
            val age = ageMs(candidate) ?: continue
            if (age < bestAge) {
                best = candidate
                bestAge = age
            }
        }
        return best
    }

    private fun ageMs(location: Location): Long? {
        val elapsedNanos = location.elapsedRealtimeNanos
        if (elapsedNanos > 0L) {
            val ageNanos = nowElapsedNanos() - elapsedNanos
            return if (ageNanos >= 0L) TimeUnit.NANOSECONDS.toMillis(ageNanos) else null
        }
        val timeMs = location.time
        if (timeMs > 0L) {
            val age = nowWallMs() - timeMs
            return if (age >= 0L) age else null
        }
        return null
    }

    private fun isFresh(location: Location): Boolean =
        ageMs(location)?.let { it <= FRESH_FIX_MAX_AGE_MS } == true

    private fun isUsableFallback(location: Location): Boolean =
        ageMs(location)?.let { it <= FALLBACK_MAX_AGE_MS } == true

    private suspend fun currentLocation(source: LocationSource, provider: String): Location? =
        suspendCancellableCoroutine { continuation ->
            val signal = CancellationSignal()
            continuation.invokeOnCancellation { signal.cancel() }
            try {
                source.getCurrentLocation(provider, signal, Dispatchers.IO.asExecutor()) { location ->
                    if (continuation.isActive) continuation.resume(location)
                }
            } catch (_: Exception) {
                if (continuation.isActive) continuation.resume(null)
            }
        }

    private suspend fun raceProviders(source: LocationSource, providers: List<String>): Location? =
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
                if (completed.get()) break
                try {
                    source.getCurrentLocation(providers[i], signals[i], executor) { location ->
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
        val FALLBACK_MAX_AGE_MS = TimeUnit.MINUTES.toMillis(30)
        val LIVE_PROVIDERS = listOf(LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER)
        val LAST_KNOWN_PROVIDERS = listOf(
            LocationManager.FUSED_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER
        )

        fun permissionCheck(appContext: Context): () -> Boolean = {
            appContext.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        }

        fun sourceFactory(appContext: Context): () -> LocationSource? = {
            appContext.getSystemService(LocationManager::class.java)?.let(::AndroidLocationSource)
        }
    }
}
