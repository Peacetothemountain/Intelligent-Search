package com.pixel.intelligentsearch.core.util

import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process

/*
 * NG Designs
 */

/**
 * Single-threaded [HandlerThread] worker whose callers never block on [HandlerThread.getLooper] while the thread is
 * starting. Tasks posted before `onLooperPrepared()` queue in FIFO order and drain as soon as the looper is ready,
 * avoiding main-thread `Object.wait()` stalls during cold starts and transitions.
 */
internal class AsyncHandlerWorker(
    name: String,
    priority: Int = Process.THREAD_PRIORITY_DEFAULT,
    private val onPrepared: ((Looper) -> Unit)? = null
) {
    private val lock = Any()
    private var handler: Handler? = null
    private var pending: ArrayDeque<Runnable>? = ArrayDeque()
    private var quitRequested = false

    private val thread = object : HandlerThread(name, priority) {
        override fun onLooperPrepared() {
            val preparedLooper = Looper.myLooper() ?: return
            onPrepared?.invoke(preparedLooper)
            val ready = Handler(preparedLooper)
            val toDrain: ArrayDeque<Runnable>?
            val shouldQuit: Boolean
            synchronized(lock) {
                handler = ready
                toDrain = pending
                pending = null
                shouldQuit = quitRequested
            }
            if (toDrain != null) {
                while (toDrain.isNotEmpty()) {
                    ready.post(toDrain.removeFirst())
                }
            }
            if (shouldQuit) {
                quitSafely()
            }
        }
    }

    init {
        thread.start()
    }

    /** Returns the prepared [Handler] once ready (always non-null inside tasks executing on this worker). */
    fun readyHandlerOrNull(): Handler? = synchronized(lock) { handler }

    /** Posts [runnable] without blocking on thread startup. Returns false once [quitSafely] has been called. */
    fun post(runnable: Runnable): Boolean {
        val ready = synchronized(lock) {
            if (quitRequested) return false
            val h = handler
            if (h != null) {
                h
            } else {
                pending?.addLast(runnable)
                return true
            }
        }
        return ready.post(runnable)
    }

    fun post(block: () -> Unit): Boolean = post(Runnable(block))

    fun postDelayed(runnable: Runnable, delayMillis: Long): Boolean {
        val ready = synchronized(lock) {
            if (quitRequested) return false
            val h = handler
            if (h != null) {
                h
            } else {
                pending?.addLast(
                    Runnable {
                        val prepared = readyHandlerOrNull()
                        if (prepared != null && !quitRequested) prepared.postDelayed(runnable, delayMillis)
                    }
                )
                return true
            }
        }
        return ready.postDelayed(runnable, delayMillis)
    }

    fun postAtTime(runnable: Runnable, uptimeMillis: Long): Boolean {
        val ready = synchronized(lock) {
            if (quitRequested) return false
            val h = handler
            if (h != null) {
                h
            } else {
                pending?.addLast(
                    Runnable {
                        val prepared = readyHandlerOrNull()
                        if (prepared != null && !quitRequested) prepared.postAtTime(runnable, uptimeMillis)
                    }
                )
                return true
            }
        }
        return ready.postAtTime(runnable, uptimeMillis)
    }

    fun removeCallbacks(runnable: Runnable) {
        val ready = synchronized(lock) {
            pending?.removeAll { it === runnable }
            handler
        }
        ready?.removeCallbacks(runnable)
    }

    fun removeCallbacksAndMessages(token: Any?) {
        val ready = synchronized(lock) {
            if (token == null) pending?.clear()
            handler
        }
        ready?.removeCallbacksAndMessages(token)
    }

    fun quitSafely() {
        val ready = synchronized(lock) {
            quitRequested = true
            handler
        }
        if (ready != null) {
            thread.quitSafely()
        }
    }
}
