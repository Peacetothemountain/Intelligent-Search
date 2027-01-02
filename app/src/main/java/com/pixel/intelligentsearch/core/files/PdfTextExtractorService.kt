package com.pixel.intelligentsearch.core.files

import android.app.Service
import android.content.Intent
import android.graphics.pdf.PdfRenderer
import android.graphics.pdf.PdfRendererPreV
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.ext.SdkExtensions
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.annotation.RequiresExtension
import java.io.BufferedOutputStream
import java.io.DataOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets

/**
 * Reads the text of one PDF with Android's own PDF reader, by NG Designs.
 *
 * Runs in an isolated process (`android:isolatedProcess="true"`, not exported): no permissions, no network and no
 * access to the app's files or settings, so a hostile PDF that takes over the native reader gets nothing. The PDF and
 * the pipe the text goes back through are file descriptors handed over by [IsolatedPdfExtractor], which binds a new
 * instance for every PDF and unbinds it when done. A PDF that makes the reader hang is ended by killing this process,
 * which the app sees at once as the pipe closing.
 *
 * Deliberately a plain [Service] (no Hilt): nothing of the app's own start-up is wanted in here.
 *
 * Protocol, one transaction [TRANSACTION_EXTRACT] with [DESCRIPTOR]: the PDF's descriptor (read-only, seekable), the
 * pipe's write end, the page limit and the character limit. The reply is [REPLY_ACCEPTED] or [REPLY_REFUSED]; the
 * result is then written to the pipe: a status byte and, for [STATUS_OK], `truncated: Boolean`, `pageCount: Int` and
 * per page `pageNumber: Int`, `utf8ByteLength: Int`, the UTF-8 bytes.
 */
class PdfTextExtractorService : Service() {

    private val binder = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code == INTERFACE_TRANSACTION) {
                reply?.writeString(DESCRIPTOR)
                return true
            }
            if (code != TRANSACTION_EXTRACT) return super.onTransact(code, data, reply, flags)
            data.enforceInterface(DESCRIPTOR)
            val input = data.readFileDescriptor()
            val output = data.readFileDescriptor()
            val maxPages = data.readInt()
            val maxChars = data.readInt()
            // Only the app itself may hand work in; anything else is turned away and its descriptors closed.
            if (input == null || output == null || Binder.getCallingUid() != applicationInfo.uid) {
                closeQuietly(input)
                closeQuietly(output)
                reply?.writeInt(REPLY_REFUSED)
                return true
            }
            start(input, output, maxPages.coerceIn(1, MAX_PAGES_CEILING), maxChars.coerceIn(1, MAX_CHARS_CEILING))
            reply?.writeInt(REPLY_ACCEPTED)
            return true
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    /** Reads on a worker thread of its own, never the main thread, watched by a second one that ends a hang. */
    private fun start(input: ParcelFileDescriptor, output: ParcelFileDescriptor, maxPages: Int, maxChars: Int) {
        val worker = Thread({ extractTo(input, output, maxPages, maxChars) }, "PdfTextWorker")
        val watchdog = Thread({
            try {
                worker.join(WATCHDOG_MS)
            } catch (_: InterruptedException) {
            }
            if (worker.isAlive) {
                Log.w(TAG, "PDF reader hung; ending the isolated process")
                Process.killProcess(Process.myPid())
            }
        }, "PdfTextWatchdog")
        worker.isDaemon = true
        watchdog.isDaemon = true
        worker.start()
        watchdog.start()
    }

    private fun extractTo(input: ParcelFileDescriptor, output: ParcelFileDescriptor, maxPages: Int, maxChars: Int) {
        try {
            val result = read(input, maxPages, maxChars)
            DataOutputStream(BufferedOutputStream(ParcelFileDescriptor.AutoCloseOutputStream(output), 16 * 1024)).use { out ->
                out.writeByte(result.status)
                if (result.status == STATUS_OK) {
                    out.writeBoolean(result.truncated)
                    out.writeInt(result.pages.size)
                    for ((pageNumber, text) in result.pages) {
                        val bytes = text.toByteArray(StandardCharsets.UTF_8)
                        out.writeInt(pageNumber)
                        out.writeInt(bytes.size)
                        out.write(bytes)
                    }
                }
            }
        } catch (e: Exception) {
            // The app reads a closed pipe without a status as a failure worth retrying.
            Log.w(TAG, "PDF result not sent: ${e.javaClass.simpleName}")
        } finally {
            closeQuietly(input)
            closeQuietly(output)
        }
    }

    private class Extracted(
        val status: Int,
        val pages: List<Pair<Int, String>> = emptyList(),
        val truncated: Boolean = false
    )

    private fun read(input: ParcelFileDescriptor, maxPages: Int, maxChars: Int): Extracted {
        // A descriptor this process isn't allowed to read (SELinux refuses some providers' files here) is the
        // platform being unavailable for it, not a fault of the PDF: the app then copies it, or reads it itself.
        try {
            Os.pread(input.fileDescriptor, ByteArray(8), 0, 8, 0L)
        } catch (e: ErrnoException) {
            return Extracted(
                if (e.errno == OsConstants.EACCES || e.errno == OsConstants.EPERM) STATUS_PLATFORM_UNAVAILABLE
                else STATUS_TRANSIENT_FAILURE
            )
        }
        return try {
            when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM -> readWithRenderer(input, maxPages, maxChars)
                SdkExtensions.getExtensionVersion(Build.VERSION_CODES.S) >= PRE_V_EXTENSION ->
                    readWithRendererPreV(input, maxPages, maxChars)
                else -> Extracted(STATUS_PLATFORM_UNAVAILABLE)
            }
        } catch (_: SecurityException) {
            Extracted(STATUS_UNSUPPORTED_ENCRYPTED) // needs a password to open
        } catch (_: IOException) {
            Extracted(STATUS_UNSUPPORTED) // not a PDF the reader can open
        } catch (_: OutOfMemoryError) {
            Extracted(STATUS_TRANSIENT_FAILURE)
        } catch (e: Exception) {
            Log.w(TAG, "PDF not read: ${e.javaClass.simpleName}")
            Extracted(STATUS_UNSUPPORTED)
        }
    }

    @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
    private fun readWithRenderer(input: ParcelFileDescriptor, maxPages: Int, maxChars: Int): Extracted =
        PdfRenderer(input).use { renderer ->
            collect(renderer.pageCount, maxPages, maxChars) { index ->
                renderer.openPage(index).use { page -> page.textContents.joinToString("\n") { it.text } }
            }
        }

    @RequiresExtension(extension = Build.VERSION_CODES.S, version = PRE_V_EXTENSION)
    private fun readWithRendererPreV(input: ParcelFileDescriptor, maxPages: Int, maxChars: Int): Extracted =
        PdfRendererPreV(input).use { renderer ->
            collect(renderer.pageCount, maxPages, maxChars) { index ->
                renderer.openPage(index).use { page -> page.textContents.joinToString("\n") { it.text } }
            }
        }

    /** Each page's text in order, skipping pages without any, within [maxPages] pages and [maxChars] characters. */
    private inline fun collect(pageCount: Int, maxPages: Int, maxChars: Int, pageText: (Int) -> String): Extracted {
        val pages = ArrayList<Pair<Int, String>>()
        var total = 0
        var truncated = pageCount > maxPages
        for (index in 0 until minOf(pageCount, maxPages)) {
            if (total >= maxChars) {
                truncated = true
                break
            }
            val text = pageText(index).trim()
            if (text.isEmpty()) continue
            val room = maxChars - total
            val kept = if (text.length > room) text.substring(0, room).also { truncated = true } else text
            pages.add(index + 1 to kept)
            total += kept.length
        }
        return if (pages.isEmpty()) Extracted(STATUS_EMPTY) else Extracted(STATUS_OK, pages, truncated)
    }

    companion object {
        private const val TAG = "PdfTextExtractor"

        internal const val DESCRIPTOR = "com.pixel.intelligentsearch.core.files.PdfTextExtractor"
        internal const val TRANSACTION_EXTRACT = IBinder.FIRST_CALL_TRANSACTION
        internal const val REPLY_ACCEPTED = 1
        internal const val REPLY_REFUSED = 0

        internal const val STATUS_OK = 0
        internal const val STATUS_EMPTY = 1
        internal const val STATUS_UNSUPPORTED_ENCRYPTED = 2
        internal const val STATUS_PLATFORM_UNAVAILABLE = 3
        internal const val STATUS_TRANSIENT_FAILURE = 4
        /** Corrupt, or not a PDF the reader opens. */
        internal const val STATUS_UNSUPPORTED = 5

        /** The S extension version that brought [PdfRendererPreV]'s text to Android 12 to 14. */
        internal const val PRE_V_EXTENSION = 13

        /** How long one PDF may take before this process is ended; the app gives up a little later. */
        internal const val WATCHDOG_MS = 12_000L

        private const val MAX_PAGES_CEILING = 512
        private const val MAX_CHARS_CEILING = 1_000_000

        private fun closeQuietly(pfd: ParcelFileDescriptor?) {
            try {
                pfd?.close()
            } catch (_: IOException) {
            }
        }
    }
}
