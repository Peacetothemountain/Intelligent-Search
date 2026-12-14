package com.pixel.intelligentsearch.core.util

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/**
 * Shares one in-flight suspend request across concurrent callers for the same key (NG Designs).
 * Cancelling one caller detaches only that caller; the underlying request is cancelled as soon as
 * the last waiting caller cancels, so keystroke cancellation terminates sockets immediately while
 * concurrent callers share one network request.
 */
internal class KeyedSingleFlight<K, V>(dispatcher: CoroutineDispatcher = Dispatchers.IO) {
    private class Flight<V>(
        val result: CompletableDeferred<V>,
        val job: Job,
        var waiters: Int = 0,
        var finished: Boolean = false
    )

    private val lock = Any()
    private val active = HashMap<K, Flight<V>>()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    suspend fun run(key: K, block: suspend () -> V): V {
        currentCoroutineContext().ensureActive()
        val flight: Flight<V>
        var startJob: Job? = null
        synchronized(lock) {
            val existing = active[key]
            if (existing != null && !existing.finished && !existing.job.isCancelled && !existing.job.isCompleted) {
                existing.waiters++
                flight = existing
            } else {
                val deferred = CompletableDeferred<V>()
                lateinit var created: Flight<V>
                val job = scope.launch(start = CoroutineStart.LAZY) {
                    try {
                        val value = block()
                        synchronized(lock) {
                            created.finished = true
                            if (active[key] === created) active.remove(key)
                        }
                        deferred.complete(value)
                    } catch (e: CancellationException) {
                        synchronized(lock) {
                            created.finished = true
                            if (active[key] === created) active.remove(key)
                        }
                        deferred.cancel(e)
                        throw e
                    } catch (t: Throwable) {
                        synchronized(lock) {
                            created.finished = true
                            if (active[key] === created) active.remove(key)
                        }
                        deferred.completeExceptionally(t)
                    }
                }
                created = Flight(deferred, job, waiters = 1)
                active[key] = created
                flight = created
                startJob = job
            }
        }
        startJob?.start()
        return try {
            flight.result.await()
        } catch (e: CancellationException) {
            var cancelFlight: Job? = null
            synchronized(lock) {
                flight.waiters--
                if (!flight.finished && flight.waiters <= 0) {
                    if (active[key] === flight) active.remove(key)
                    cancelFlight = flight.job
                }
            }
            cancelFlight?.cancel()
            throw e
        }
    }

    /** Cancels and detaches all active in-flight requests so privacy clears abort sockets immediately. */
    fun clear() {
        val toCancel = synchronized(lock) {
            val snapshot = active.values.toList()
            for (flight in snapshot) {
                flight.finished = true
            }
            active.clear()
            snapshot
        }
        val cause = CancellationException("Cleared")
        for (flight in toCancel) {
            flight.job.cancel(cause)
            flight.result.cancel(cause)
        }
    }
}
