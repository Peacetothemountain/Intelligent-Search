package com.pixel.intelligentsearch.core.ui

import com.pixel.intelligentsearch.core.util.isRobolectricTest
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.Window
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.createBitmap
import com.pixel.intelligentsearch.core.util.AsyncHandlerWorker

/**
 * Takes a picture of a page as another page opens over it (the back animation shows it underneath): a copy of the
 * window as it was last drawn, made by Android's own [PixelCopy], as the system takes its screenshots.
 *
 * Nothing here ever waits on the main thread. A renderer of the app's own, drawing the page again into a buffer of its
 * own, froze the app on the owner's phone: waiting for it held the main thread until Android called the app not
 * responding, and not waiting, its first draw into a fresh buffer timed out after four seconds, in which no frame was
 * drawn. The copy is asked for from a thread of its own, which waits the few milliseconds the render thread takes to
 * make it, keeps it in graphics memory and hands it over on the main thread.
 */
internal class PageSnapshotter(private val window: () -> Window?) {
    private class PendingRequest(val window: Window, val bounds: Rect, val onPicture: (ImageBitmap?) -> Unit)

    private val threadLock = Any()
    private var worker: AsyncHandlerWorker? = null
    private val main = Handler(Looper.getMainLooper())
    // The copy's destination, kept across back-to-back pictures (16 MB at the owner's phone's size) and recycled
    // after a short idle period so native heap isn't pinned after visiting one subpage; the worker's only.
    private var scratch: Bitmap? = null
    // Serialized on `worker`: PixelCopy reads/writes `scratch` asynchronously until its callback runs, so overlapping
    // requests and release() must wait for any in-flight copy to finish before reusing or recycling `scratch`.
    private var inFlight = false
    private var pending: PendingRequest? = null
    private var releasePending = false
    @Volatile private var released = false
    // Robolectric's PixelCopy draws the views itself, on the thread that asks, which Compose can't have off the main
    // thread: no pictures there, as there were none from the renderer before it.
    private val pictureless = isRobolectricTest

    private val trimScratchRunnable = Runnable {
        if (!inFlight) {
            scratch?.recycle()
            scratch = null
        }
    }

    private fun ensureWorker(): AsyncHandlerWorker? = synchronized(threadLock) {
        if (released) return null
        worker?.let { return it }
        AsyncHandlerWorker("PagePicture").also { worker = it }
    }

    /**
     * Takes a picture of [bounds] (in window coordinates) of the window as it was last drawn, handed to [onPicture] on
     * the main thread a few milliseconds later (null when none could be made).
     */
    fun take(bounds: Rect, onPicture: (ImageBitmap?) -> Unit) {
        val window = window()
        if (window == null || bounds.isEmpty || released || pictureless) return onPicture(null)
        val w = ensureWorker() ?: return onPicture(null)
        val copyOf = Rect(bounds)
        val posted = w.post {
            val handler = w.readyHandlerOrNull()
            if (handler == null || released || releasePending) {
                deliver(null, onPicture)
                return@post
            }
            handler.removeCallbacks(trimScratchRunnable)
            if (inFlight) {
                pending?.let { deliver(null, it.onPicture) }
                pending = PendingRequest(window, copyOf, onPicture)
            } else {
                copy(handler, window, copyOf, onPicture)
            }
        }
        if (!posted) onPicture(null)
    }

    /** Recycles the idle scratch bitmap immediately when no copy is in flight. */
    fun trim() {
        val w = synchronized(threadLock) { worker } ?: return
        w.post {
            w.removeCallbacks(trimScratchRunnable)
            if (!inFlight) {
                scratch?.recycle()
                scratch = null
            }
        }
    }

    private fun copy(w: Handler, window: Window, bounds: Rect, onPicture: (ImageBitmap?) -> Unit) {
        if (released || releasePending) {
            deliver(null, onPicture)
            finishReleaseIfPending()
            return
        }
        val dest = runCatching {
            scratch?.takeIf { !it.isRecycled && it.width == bounds.width() && it.height == bounds.height() }
                ?: createBitmap(bounds.width(), bounds.height()).also {
                    scratch?.recycle()
                    scratch = it
                }
        }.getOrNull() ?: run {
            deliver(null, onPicture)
            drainOrRelease(w)
            return
        }
        inFlight = true
        val started = runCatching {
            PixelCopy.request(window, bounds, dest, { result ->
                // Back on the worker once the render thread has made the copy.
                inFlight = false
                val picture = if (result == PixelCopy.SUCCESS && !released && !releasePending) {
                    // A copy of its own, in graphics memory: the next picture is made in the same bitmap.
                    runCatching { dest.copy(Bitmap.Config.HARDWARE, false)?.asImageBitmap() }.getOrNull()
                } else {
                    null
                }
                deliver(picture, onPicture)
                drainOrRelease(w)
            }, w)
        }.isSuccess
        if (!started) {
            inFlight = false
            deliver(null, onPicture)
            drainOrRelease(w)
        }
    }

    private fun drainOrRelease(w: Handler) {
        if (released || releasePending) {
            pending?.let { deliver(null, it.onPicture) }
            pending = null
            finishReleaseIfPending()
            return
        }
        val next = pending
        if (next != null) {
            pending = null
            copy(w, next.window, next.bounds, next.onPicture)
        } else {
            w.removeCallbacks(trimScratchRunnable)
            w.postDelayed(trimScratchRunnable, SCRATCH_IDLE_TIMEOUT_MS)
        }
    }

    private fun finishReleaseIfPending() {
        if (!releasePending || inFlight) return
        releasePending = false
        scratch?.recycle()
        scratch = null
        synchronized(threadLock) {
            worker?.quitSafely()
            worker = null
        }
    }

    private fun deliver(picture: ImageBitmap?, onPicture: (ImageBitmap?) -> Unit) {
        if (!released) main.post { if (!released) onPicture(picture) }
    }

    fun release() {
        val w: AsyncHandlerWorker?
        synchronized(threadLock) {
            released = true
            w = worker
        }
        main.removeCallbacksAndMessages(null)
        w?.post {
            w.removeCallbacks(trimScratchRunnable)
            releasePending = true
            pending = null
            finishReleaseIfPending()
        }
    }

    companion object {
        private const val SCRATCH_IDLE_TIMEOUT_MS = 3_000L
    }
}
