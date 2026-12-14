package com.pixel.intelligentsearch.feature.settings

import android.content.Context
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Surface
import android.view.TextureView
import androidx.annotation.RawRes
import com.pixel.intelligentsearch.core.util.AsyncHandlerWorker
import java.util.ArrayDeque
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Plays one bugdroid clip, silent and looping, into a [TextureView], with the platform's own decoder.
 *
 * The clips are MP4 files in res/raw with one HEVC track, no sound and a single key frame. At the end of the file
 * the same samples are fed again from the start with their times moved on by exactly one loop, so the decoder never
 * stops and the loop is gapless, every frame kept as rendered. Each decoded frame is handed to the view at its own
 * time.
 *
 * No [HandlerThread], [MediaExtractor], or [MediaCodec] is allocated until the clip is both attached to a live surface
 * and playing. Pausing, detaching, or hiding the surface immediately falls back to the clip's first-frame poster,
 * closes the codec and extractor, and quits the decoder thread cleanly off the main thread. A decoder that fails
 * before its first frame is replaced by the next one the device has for the format, so a broken hardware decoder
 * leaves the clip to a software one rather than to the poster.
 */
class BugdroidVideo(context: Context, @param:RawRes private val rawRes: Int) {
    private val context = context.applicationContext

    // Owned by the main thread.
    private var view: TextureView? = null
    private var onFrameShown: (() -> Unit)? = null
    private var onFrameCleared: (() -> Unit)? = null
    private var frameShown = false
    private var wantedPlaying = false
    private var released = false
    private var session: DecoderSession? = null
    private var lastStoppedSession: DecoderSession? = null
    private var lastStopLatch: CountDownLatch? = null

    // Shared across pause/resume cycles so a working decoder is reused without re-querying MediaCodecList.
    @Volatile private var decoders: List<String> = emptyList()
    @Volatile private var decoderIndex = 0

    private val listener = object : TextureView.SurfaceTextureListener {
        override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
            if (wantedPlaying && !released) startSession(texture)
        }

        override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = Unit

        override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
            val current = session
            if (current != null && current.texture === texture) {
                clearFrameShown()
                stopActiveSession(releaseTexture = texture)
                if (lastStoppedSession === current) lastStoppedSession = null
                return false
            }
            val stopping = lastStoppedSession
            if (stopping != null && stopping.texture === texture) {
                lastStoppedSession = null
                return stopping.claimTextureReleaseOnStop(texture)
            }
            return true
        }

        override fun onSurfaceTextureUpdated(texture: SurfaceTexture) {
            if (frameShown || !wantedPlaying || session?.texture !== texture) return
            frameShown = true
            onFrameShown?.invoke()
        }
    }

    /**
     * Shows the clip in [view]; [onFrameShown] runs on the main thread once the view has drawn its first frame,
     * and [onFrameCleared] runs on the main thread when decoding stops so the poster can stand in again.
     */
    fun attach(view: TextureView, onFrameShown: () -> Unit, onFrameCleared: () -> Unit = {}) {
        this.onFrameShown = onFrameShown
        this.onFrameCleared = onFrameCleared
        if (released || this.view === view) return
        this.view?.let { detach(it) }
        this.view = view
        frameShown = false
        view.surfaceTextureListener = listener
        if (wantedPlaying) {
            view.surfaceTexture?.takeIf { view.isAvailable }?.let { startSession(it) }
        }
    }

    fun detach(view: TextureView) {
        if (this.view !== view) return
        this.view = null
        clearFrameShown()
        val expectedTexture = view.surfaceTexture
        stopActiveSession()
        val trackedSession = lastStoppedSession
        if (view.isAvailable && expectedTexture != null && trackedSession != null && trackedSession.texture === expectedTexture) {
            lastStoppedSession = null
            // Keep ownership of the SurfaceTexture teardown if the view detaches right after detach(view),
            // so the SurfaceTexture is released on the decoder thread strictly after stopDecoder().
            view.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(t: SurfaceTexture, w: Int, hPx: Int) = Unit
                override fun onSurfaceTextureSizeChanged(t: SurfaceTexture, w: Int, hPx: Int) = Unit
                override fun onSurfaceTextureUpdated(t: SurfaceTexture) = Unit
                override fun onSurfaceTextureDestroyed(t: SurfaceTexture): Boolean {
                    if (t !== expectedTexture) return true
                    return trackedSession.claimTextureReleaseOnStop(t)
                }
            }
        } else {
            view.surfaceTextureListener = null
        }
    }

    fun play() {
        if (released) return
        wantedPlaying = true
        val v = view ?: return
        if (session != null) return
        val texture = v.surfaceTexture?.takeIf { v.isAvailable } ?: return
        startSession(texture)
    }

    fun pause() {
        if (released) return
        wantedPlaying = false
        clearFrameShown()
        stopActiveSession()
    }

    fun release() {
        if (released) return
        wantedPlaying = false
        view?.let { detach(it) }
        stopActiveSession()
        lastStoppedSession = null
        released = true
        onFrameShown = null
        onFrameCleared = null
    }

    private fun clearFrameShown() {
        frameShown = false
        onFrameCleared?.invoke()
    }

    private fun startSession(texture: SurfaceTexture) {
        if (released || !wantedPlaying) return
        if (session?.texture === texture) return
        stopActiveSession()
        frameShown = false
        val next = DecoderSession(texture, lastStopLatch)
        session = next
        next.start()
    }

    private fun stopActiveSession(releaseTexture: SurfaceTexture? = null) {
        val current = session ?: return
        session = null
        lastStoppedSession = current
        lastStopLatch = current.stopped
        current.stop(releaseTexture)
    }

    /**
     * One active playback session owning its dedicated worker thread, [MediaExtractor], [MediaCodec], and [Surface].
     * Stopping tears down the codec and extractor and quits the thread cleanly without blocking the main thread.
     */
    private inner class DecoderSession(
        val texture: SurfaceTexture,
        private val waitFor: CountDownLatch?
    ) {
        private val worker = AsyncHandlerWorker("BugdroidVideo")
        private val pendingReleaseTexture = AtomicReference<SurfaceTexture?>(null)
        private val stopPosted = AtomicBoolean(false)
        val stopped = CountDownLatch(1)
        @Volatile var finished = false
            private set
        @Volatile private var stopRequested = false

        // Owned exclusively by [worker].
        private var surface: Surface? = null
        private var extractor: MediaExtractor? = null
        private var codec: MediaCodec? = null
        private var decoded = false
        // Decoded frames not yet handed to the surface: their presentation times (us) and output buffer indexes.
        private val ready = ArrayDeque<Long>()
        private val readyIndex = ArrayDeque<Int>()
        private var anchorUs = 0L // clip position (us) at anchorNanos
        private var anchorNanos = 0L
        private var loopOffsetUs = 0L
        private var firstUs = Long.MAX_VALUE
        private var lastUs = Long.MIN_VALUE
        private var firstPassSamples = 0
        private var loopUs = 0L
        private val drain = Runnable { releaseDueFrames() }

        fun start() {
            worker.post {
                if (waitFor != null) {
                    try {
                        waitFor.await()
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        return@post
                    }
                }
                if (stopRequested) return@post
                startDecoder(Surface(texture))
            }
        }

        fun stop(releaseTexture: SurfaceTexture? = null) {
            stopRequested = true
            if (releaseTexture != null) pendingReleaseTexture.set(releaseTexture)
            if (!stopPosted.compareAndSet(false, true)) {
                if (releaseTexture != null && finished) {
                    pendingReleaseTexture.getAndSet(null)?.let { runCatching { it.release() } }
                }
                return
            }
            val posted = worker.post {
                stopDecoder()
                finished = true
                pendingReleaseTexture.getAndSet(null)?.let { runCatching { it.release() } }
                stopped.countDown()
                worker.quitSafely()
            }
            if (!posted) {
                finished = true
                pendingReleaseTexture.getAndSet(null)?.let { runCatching { it.release() } }
                stopped.countDown()
                worker.quitSafely()
            }
        }

        /**
         * Claims teardown of [target] if this session is still closing its codec.
         * Returns true when the caller may release [target] immediately; false when this session will release it.
         */
        fun claimTextureReleaseOnStop(target: SurfaceTexture): Boolean {
            if (target !== texture) return true
            pendingReleaseTexture.set(target)
            if (finished) {
                return pendingReleaseTexture.getAndSet(null) != null
            }
            return false
        }

        private fun startDecoder(surface: Surface) {
            this.surface = surface
            openCodec()
        }

        /** Opens the clip with the decoder in use, moving on to the next one while one can't even start. */
        private fun openCodec() {
            val surface = surface ?: return
            while (!stopRequested) {
                val started = runCatching { openCodec(surface) }
                if (started.isSuccess) return
                closeCodec()
                val next = decoderIndex + 1
                if (next >= decoders.size) {
                    stop()
                    return
                }
                decoderIndex = next
            }
        }

        private fun openCodec(surface: Surface) {
            val extractor = MediaExtractor().also { this.extractor = it }
            context.resources.openRawResourceFd(rawRes).use {
                extractor.setDataSource(it.fileDescriptor, it.startOffset, it.length)
            }
            val track = (0 until extractor.trackCount).first {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
            }
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val mime = format.getString(MediaFormat.KEY_MIME)!!
            if (decoders.isEmpty()) decoders = decodersFor(mime)
            loopOffsetUs = 0L
            firstUs = Long.MAX_VALUE
            lastUs = Long.MIN_VALUE
            firstPassSamples = 0
            loopUs = 0L
            decoded = false
            // The clock starts at the first frame; it is set again when that frame is decoded (see the callback).
            anchorUs = extractor.sampleTime.coerceAtLeast(0L)
            anchorNanos = System.nanoTime()
            val codec = (decoders.getOrNull(decoderIndex)?.let { MediaCodec.createByCodecName(it) }
                ?: MediaCodec.createDecoderByType(mime)).also { this.codec = it }
            codec.setCallback(callback, worker.readyHandlerOrNull() ?: Handler(Looper.myLooper()!!))
            codec.configure(format, surface, null, 0)
            codec.start()
        }

        /** A decoder went wrong: try the next one if this one never decoded a frame, else stop where the clip is. */
        private fun fail() {
            closeCodec()
            if (stopRequested) return
            if (!decoded && decoderIndex + 1 < decoders.size) {
                decoderIndex++
                openCodec()
            } else {
                stop()
            }
        }

        private fun closeCodec() {
            worker.removeCallbacks(drain)
            readyIndex.clear()
            ready.clear()
            codec?.let { runCatching { it.stop() }; runCatching { it.release() } }
            codec = null
            extractor?.let { runCatching { it.release() } }
            extractor = null
        }

        private fun stopDecoder() {
            closeCodec()
            surface?.let { runCatching { it.release() } }
            surface = null
        }

        private val callback = object : MediaCodec.Callback() {
            override fun onInputBufferAvailable(codec: MediaCodec, index: Int) {
                if (stopRequested || codec !== this@DecoderSession.codec) return
                runCatching { queueSample(codec, index) }.onFailure { fail() }
            }

            override fun onOutputBufferAvailable(codec: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
                if (stopRequested || codec !== this@DecoderSession.codec) return
                if (!decoded) {
                    // The clock starts when the first frame is ready, not when the decoder was asked for it: the time the
                    // decoder took to start would otherwise make the first frames late, and they would all show at once.
                    anchorUs = info.presentationTimeUs
                    anchorNanos = System.nanoTime()
                }
                decoded = true
                readyIndex.addLast(index)
                ready.addLast(info.presentationTimeUs)
                releaseDueFrames()
            }

            override fun onError(codec: MediaCodec, e: MediaCodec.CodecException) {
                if (!stopRequested && codec === this@DecoderSession.codec) fail()
            }

            override fun onOutputFormatChanged(codec: MediaCodec, format: MediaFormat) = Unit
        }

        /** Feeds the next sample, going back to the start of the file, one loop later, at its end. */
        private fun queueSample(codec: MediaCodec, index: Int) {
            val extractor = extractor ?: return
            val buffer = codec.getInputBuffer(index) ?: return
            var size = extractor.readSampleData(buffer, 0)
            if (size < 0) {
                if (loopUs == 0L) {
                    // A constant frame rate: the loop is every frame's time, the last frame's included.
                    val frame = if (firstPassSamples > 1) (lastUs - firstUs) / (firstPassSamples - 1) else 0L
                    loopUs = (lastUs - firstUs + frame).coerceAtLeast(1L)
                }
                loopOffsetUs += loopUs
                extractor.seekTo(0L, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                size = extractor.readSampleData(buffer, 0)
                if (size < 0) return
            }
            val sampleUs = extractor.sampleTime
            if (loopUs == 0L) {
                firstUs = minOf(firstUs, sampleUs)
                lastUs = maxOf(lastUs, sampleUs)
                firstPassSamples++
            }
            codec.queueInputBuffer(index, 0, size, sampleUs + loopOffsetUs, 0)
            extractor.advance()
        }

        /** Hands each decoded frame to the surface at its time, and waits for the next one's. */
        private fun releaseDueFrames() {
            if (stopRequested) return
            worker.removeCallbacks(drain)
            val codec = codec ?: return
            while (ready.isNotEmpty()) {
                val frameUs = ready.peekFirst()!!
                val now = System.nanoTime()
                val dueNanos = anchorNanos + (frameUs - anchorUs) * 1_000L
                val early = dueNanos - now
                if (early > HAND_OVER_AHEAD_NANOS) {
                    // Rounded up: rounded down, the last millisecond's wait was 0 and the thread spun until the frame was due.
                    worker.postAtTime(drain, SystemClock.uptimeMillis() + (early - HAND_OVER_AHEAD_NANOS + 999_999L) / 1_000_000L)
                    return
                }
                releaseFrame(codec, maxOf(dueNanos, now))
            }
        }

        private fun releaseFrame(codec: MediaCodec, atNanos: Long) {
            ready.removeFirst()
            val index = readyIndex.removeFirst()
            runCatching { codec.releaseOutputBuffer(index, atNanos) }.onFailure { fail() }
        }
    }

    private companion object {
        /** Every decoder for [mime], in the device's order of preference: hardware ones first. */
        fun decodersFor(mime: String): List<String> = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { !it.isEncoder && it.supportedTypes.any { type -> type.equals(mime, ignoreCase = true) } }
            .map { it.name }

        /** Frames go to the surface this far ahead of their time; it shows each on the display frame nearest it. */
        const val HAND_OVER_AHEAD_NANOS = 20_000_000L
    }
}
