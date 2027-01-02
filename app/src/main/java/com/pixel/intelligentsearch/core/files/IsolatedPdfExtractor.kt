package com.pixel.intelligentsearch.core.files

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import android.os.SystemClock
import android.os.ext.SdkExtensions
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import android.util.Log
import com.pixel.intelligentsearch.core.util.isRobolectricTest
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Hands one PDF at a time to [PdfTextExtractorService] in an isolated process and reads its text back, by NG Designs.
 *
 * Android's own PDF reader is native code, so it never runs on untrusted PDFs in this app's own process: each PDF gets
 * a fresh isolated instance ("pdf_<n>"; instance names allow only letters, digits, `_` and `.`), which is unbound, and
 * so ended, once its text is in. Blocking: call off the main thread. An interrupt of the calling thread stops waiting.
 *
 * Where the phone has no PDF text reader (Android 12 to 14 without the S extension 13, tests), or the isolated process
 * can't be started or can't read the file, [Result.PlatformUnavailable] tells [FileTextExtractor] to use its own parser.
 */
internal object IsolatedPdfExtractor {
    private const val TAG = "IsolatedPdfExtractor"

    private const val CONNECT_TIMEOUT_MS = 5_000L
    /** A little longer than the service's own watchdog, which ends a hung reader sooner. */
    private const val READ_TIMEOUT_MS = 15_000L
    private const val POLL_SLICE_MS = 200
    private const val COPY_DIR = "pdf_text"
    private const val STALE_COPY_MS = 10 * 60 * 1000L

    sealed interface Result {
        data class Text(val document: ExtractedDocument) : Result
        data object Empty : Result
        /** Password-protected, corrupt or too large. */
        data object Unsupported : Result
        data object TransientFailure : Result
        /** No platform reader for this PDF here: the caller reads it another way. */
        data object PlatformUnavailable : Result
    }

    private val instanceSeq = AtomicInteger(0)

    /** Set once the isolated service can't be bound in this process (not declared, or refused): not tried again. */
    @Volatile
    private var serviceUnavailable = false

    /** Providers whose descriptors the isolated process may not read: their PDFs go over as a private copy. */
    private val copyAuthorities: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private val staleCopiesCleared = AtomicBoolean(false)

    /** Connection callbacks run on the binder thread that delivers them; the caller waits on its own thread. */
    private val directExecutor = Executor { it.run() }

    /** Whether this phone has Android's PDF text reader: Android 15, or Android 12 to 14 with the S extension 13. */
    fun isPlatformPdfSupported(): Boolean = !isRobolectricTest && (
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM ||
            SdkExtensions.getExtensionVersion(Build.VERSION_CODES.S) >= PdfTextExtractorService.PRE_V_EXTENSION
        )

    /** Whether PDFs are read by the platform reader here right now, so the larger platform size limit applies. */
    fun isAvailable(): Boolean = isPlatformPdfSupported() && !serviceUnavailable

    /** The text of the PDF at [uri], within [maxPages] pages and [maxChars] characters. */
    fun extract(context: Context, uri: Uri, maxPages: Int, maxChars: Int): Result {
        if (!isAvailable()) return Result.PlatformUnavailable
        val app = context.applicationContext
        val authority = uri.authority.orEmpty()
        if (authority !in copyAuthorities) {
            val direct = extractOnce(app, uri, maxPages, maxChars, copyFirst = false)
            if (direct != null) return direct
            // The isolated process may not read this provider's files: they go over as copies from now on.
            copyAuthorities.add(authority)
        }
        val copied = extractOnce(app, uri, maxPages, maxChars, copyFirst = true)
        if (copied != null) return copied
        Log.w(TAG, "Isolated PDF reader can't read files here; using the built-in parser")
        serviceUnavailable = true
        return Result.PlatformUnavailable
    }

    /** One try; null when the isolated process said it may not read the descriptor it was given. */
    private fun extractOnce(context: Context, uri: Uri, maxPages: Int, maxChars: Int, copyFirst: Boolean): Result? {
        var source: ParcelFileDescriptor? = null
        var copy: File? = null
        try {
            val opened = context.contentResolver.openFileDescriptor(uri, "r") ?: return Result.TransientFailure
            if (!copyFirst && isSeekable(opened)) {
                source = opened
            } else {
                copy = copyToCache(context, opened) ?: return Result.Unsupported // over the size limit
                source = ParcelFileDescriptor.open(copy, ParcelFileDescriptor.MODE_READ_ONLY)
            }
            return runInIsolatedProcess(context, source, maxPages, maxChars)
        } catch (_: InterruptedIOException) {
            return Result.TransientFailure
        } catch (_: IOException) {
            return Result.TransientFailure
        } catch (_: SecurityException) {
            return Result.TransientFailure
        } catch (_: IllegalArgumentException) {
            return Result.TransientFailure
        } finally {
            try {
                source?.close()
            } catch (_: IOException) {
            }
            copy?.delete()
        }
    }

    /** PdfRenderer needs a descriptor it can seek in; a pipe or socket from some providers can't. */
    private fun isSeekable(pfd: ParcelFileDescriptor): Boolean = try {
        Os.lseek(pfd.fileDescriptor, 0L, OsConstants.SEEK_CUR)
        true
    } catch (_: ErrnoException) {
        false
    }

    /**
     * Copies [pfd] (closing it) into the app's cache, up to [FileTextExtractor.MAX_PDF_PLATFORM_BYTES]; null when the
     * file is bigger. The caller deletes the copy.
     */
    private fun copyToCache(context: Context, pfd: ParcelFileDescriptor): File? =
        ParcelFileDescriptor.AutoCloseInputStream(pfd).use { input ->
            val dir = File(context.cacheDir, COPY_DIR)
            if (!dir.isDirectory && !dir.mkdirs()) throw IOException("No cache directory")
            if (staleCopiesCleared.compareAndSet(false, true)) {
                // Left behind by a process that ended mid-copy.
                val cutoff = System.currentTimeMillis() - STALE_COPY_MS
                dir.listFiles()?.forEach { if (it.lastModified() < cutoff) it.delete() }
            }
            val file = File.createTempFile("pdf_", ".tmp", dir)
            var complete = false
            try {
                FileOutputStream(file).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        if (Thread.currentThread().isInterrupted) throw InterruptedIOException()
                        val n = input.read(buffer)
                        if (n < 0) break
                        total += n
                        if (total > FileTextExtractor.MAX_PDF_PLATFORM_BYTES) return@use
                        output.write(buffer, 0, n)
                    }
                    complete = true
                }
                if (complete) file else null
            } finally {
                if (!complete) file.delete()
            }
        }

    /** Binds a fresh isolated instance, hands it [source] and a pipe, and reads the result; null when it was refused. */
    private fun runInIsolatedProcess(context: Context, source: ParcelFileDescriptor, maxPages: Int, maxChars: Int): Result? {
        val connected = CountDownLatch(1)
        val binderRef = AtomicReference<IBinder?>(null)
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                binderRef.set(service)
                connected.countDown()
            }

            // The process went away: the pipe closing tells the reader.
            override fun onServiceDisconnected(name: ComponentName?) = Unit

            override fun onBindingDied(name: ComponentName?) = connected.countDown()

            override fun onNullBinding(name: ComponentName?) = connected.countDown()
        }
        val intent = Intent(context, PdfTextExtractorService::class.java)
        val bound = try {
            context.bindIsolatedService(
                intent,
                Context.BIND_AUTO_CREATE,
                "pdf_${instanceSeq.incrementAndGet()}",
                directExecutor,
                connection
            )
        } catch (e: SecurityException) {
            Log.w(TAG, "Isolated PDF reader not allowed: ${e.javaClass.simpleName}")
            false
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "Isolated PDF reader not bound: ${e.javaClass.simpleName}")
            false
        }
        if (!bound) {
            runCatching { context.unbindService(connection) }
            serviceUnavailable = true
            return Result.PlatformUnavailable
        }
        val pipe = try {
            ParcelFileDescriptor.createPipe()
        } catch (_: IOException) {
            runCatching { context.unbindService(connection) }
            return Result.TransientFailure
        }
        val readEnd = pipe[0]
        val writeEnd = pipe[1]
        try {
            if (!await(connected, CONNECT_TIMEOUT_MS)) return Result.TransientFailure
            val binder = binderRef.get() ?: return Result.TransientFailure
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(PdfTextExtractorService.DESCRIPTOR)
                data.writeFileDescriptor(source.fileDescriptor)
                data.writeFileDescriptor(writeEnd.fileDescriptor)
                data.writeInt(maxPages)
                data.writeInt(maxChars)
                binder.transact(PdfTextExtractorService.TRANSACTION_EXTRACT, data, reply, 0)
                if (reply.readInt() != PdfTextExtractorService.REPLY_ACCEPTED) {
                    Log.w(TAG, "Isolated PDF reader refused the request")
                    serviceUnavailable = true
                    return Result.PlatformUnavailable
                }
            } catch (_: RemoteException) {
                return Result.TransientFailure
            } finally {
                data.recycle()
                reply.recycle()
            }
            // Only the isolated process holds the write end now, so the pipe ends when it is done or gone.
            writeEnd.close()
            return readResult(readEnd.fileDescriptor, maxPages, maxChars)
        } finally {
            try {
                writeEnd.close()
            } catch (_: IOException) {
            }
            try {
                readEnd.close()
            } catch (_: IOException) {
            }
            runCatching { context.unbindService(connection) }
        }
    }

    private fun await(latch: CountDownLatch, timeoutMs: Long): Boolean {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (true) {
            if (Thread.currentThread().isInterrupted) return false
            val left = deadline - SystemClock.elapsedRealtime()
            if (left <= 0L) return false
            try {
                if (latch.await(minOf(left, POLL_SLICE_MS.toLong()), TimeUnit.MILLISECONDS)) return true
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return false
            }
        }
    }

    /** Reads the service's answer; null when it may not read the descriptor it was given. */
    private fun readResult(fd: FileDescriptor, maxPages: Int, maxChars: Int): Result? {
        val input = DataInputStream(BufferedInputStream(DeadlineInputStream(fd, SystemClock.elapsedRealtime() + READ_TIMEOUT_MS)))
        return try {
            when (input.readUnsignedByte()) {
                PdfTextExtractorService.STATUS_OK -> readPages(input, maxPages, maxChars)
                PdfTextExtractorService.STATUS_EMPTY -> Result.Empty
                PdfTextExtractorService.STATUS_UNSUPPORTED_ENCRYPTED, PdfTextExtractorService.STATUS_UNSUPPORTED -> Result.Unsupported
                PdfTextExtractorService.STATUS_PLATFORM_UNAVAILABLE -> null
                else -> Result.TransientFailure
            }
        } catch (_: EOFException) {
            // Ended before answering: its watchdog stopped a hung reader, or it crashed.
            Result.TransientFailure
        } catch (_: IOException) {
            Result.TransientFailure
        }
    }

    private fun readPages(input: DataInputStream, maxPages: Int, maxChars: Int): Result {
        val truncated = input.readBoolean()
        val count = input.readInt()
        if (count < 0 || count > maxPages) return Result.TransientFailure
        // UTF-8 takes at most 3 bytes for each UTF-16 char (4 for a surrogate pair, which is 2 chars).
        var bytesLeft = maxChars.toLong() * 3L
        val pages = ArrayList<ExtractedPage>(count)
        var previousPage = 0
        repeat(count) {
            val pageNumber = input.readInt()
            val length = input.readInt()
            if (pageNumber <= previousPage || length < 0 || length > bytesLeft) return Result.TransientFailure
            previousPage = pageNumber
            bytesLeft -= length
            val bytes = ByteArray(length)
            input.readFully(bytes)
            val text = FileTextExtractor.normalizeSpaces(String(bytes, StandardCharsets.UTF_8))
            if (text.isNotEmpty()) pages.add(ExtractedPage(pageNumber, text))
        }
        return if (pages.isEmpty()) Result.Empty else Result.Text(ExtractedDocument(pages, truncated))
    }

    /** A pipe read that gives up at [deadlineMs] (uptime) or when the thread is interrupted, instead of blocking on. */
    private class DeadlineInputStream(private val fd: FileDescriptor, private val deadlineMs: Long) : InputStream() {
        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) <= 0) -1 else one[0].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            while (true) {
                if (Thread.currentThread().isInterrupted) throw InterruptedIOException()
                val left = deadlineMs - SystemClock.elapsedRealtime()
                if (left <= 0L) throw InterruptedIOException("PDF reader timed out")
                val poll = StructPollfd().apply {
                    this.fd = this@DeadlineInputStream.fd
                    events = OsConstants.POLLIN.toShort()
                }
                val ready = try {
                    Os.poll(arrayOf(poll), minOf(left, POLL_SLICE_MS.toLong()).toInt())
                } catch (e: ErrnoException) {
                    if (e.errno == OsConstants.EINTR) continue
                    throw IOException(e)
                }
                if (ready == 0) continue
                val n = try {
                    Os.read(fd, b, off, len)
                } catch (e: ErrnoException) {
                    if (e.errno == OsConstants.EINTR || e.errno == OsConstants.EAGAIN) continue
                    throw IOException(e)
                }
                return if (n == 0) -1 else n
            }
        }
    }
}
