package com.pixel.intelligentsearch.core.files

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.os.SystemClock
import android.util.Log
import androidx.core.net.toUri
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.pixel.intelligentsearch.core.data.FileItem
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.get
import com.pixel.intelligentsearch.core.security.NetworkPolicy
import com.pixel.intelligentsearch.core.util.MlKitStart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Reads the text inside chosen screenshots and photos, for file search, by NG Designs.
 *
 * Google Play services does the reading on the phone, so the app carries no model of its own. It is off until the user
 * turns on "Search Text in Images" ([SettingsManager.FILES_IMAGE_TEXT]): ML Kit's start-up provider is removed in the
 * manifest, so no part of it runs before [prepare] or [open] is called with the switch on.
 *
 * [NetworkPolicy] is followed too: while Tor is the search engine nothing here starts ML Kit or asks Google Play
 * services anything ([Readiness.BLOCKED]), and with Web off the reader is used only if it is already on the phone,
 * never downloaded. Background indexing never asks for a download at all.
 */
object ImageTextReader {
    private const val TAG = "ImageTextReader"

    /** Bigger than a document's limit: a photo is scaled down as it is decoded, so its file size isn't held in memory. */
    const val MAX_IMAGE_BYTES: Long = 40L * 1024L * 1024L

    /** The longest side a picture is read at: a phone screenshot keeps its small print, a 50 MP photo fits in memory. */
    private const val MAX_READ_SIDE = 2400
    private const val DOWNLOAD_WAIT_MS = 120_000L
    private const val DOWNLOAD_CHECK_MS = 3_000L
    private const val MAX_CHARS = 20_000

    enum class Readiness { READY, DOWNLOADING, UNAVAILABLE, BLOCKED }

    /** What reading one picture came to. */
    sealed interface ReadResult {
        data class Text(val text: String) : ReadResult
        /** Read, with no text in it. */
        data object Empty : ReadResult
        /** Not a picture the decoder can read: not worth another try until the file changes. */
        data object Unsupported : ReadResult
        /** Out of memory, the provider failed or the recognizer failed: worth another try later. */
        data object TransientFailure : ReadResult
    }

    /** Whether Tor is the search engine, which keeps ML Kit and Google Play services from being asked anything. */
    private fun torBlocked(context: Context): Boolean = NetworkPolicy.torSelected(SettingsManager.storedPrefs(context))

    /** Whether Web is off in Search Sources, which allows only a reader already on the phone. */
    private fun webOff(context: Context): Boolean = !SettingsManager.storedPrefs(context)[SettingsManager.SEARCH_WEB]

    fun isEnabled(context: Context): Boolean = SettingsManager.storedPrefs(context)[SettingsManager.FILES_IMAGE_TEXT]

    fun isImage(file: FileItem): Boolean = file.mimeType.startsWith("image/", ignoreCase = true) &&
        !file.mimeType.equals("image/svg+xml", ignoreCase = true)

    /**
     * Asks Google Play services for its text reader, which downloads once if the phone doesn't have it yet. [Readiness.BLOCKED]
     * under Tor, and with Web off when it isn't on the phone already.
     */
    suspend fun prepare(context: Context): Readiness = checkModule(context, download = true)

    /** [prepare], then waits up to [DOWNLOAD_WAIT_MS] for a download it started. */
    suspend fun prepareAndWait(context: Context): Readiness {
        if (torBlocked(context)) return Readiness.BLOCKED
        var state = prepare(context)
        val deadline = SystemClock.elapsedRealtime() + DOWNLOAD_WAIT_MS
        while (state == Readiness.DOWNLOADING && isEnabled(context) && SystemClock.elapsedRealtime() < deadline) {
            delay(DOWNLOAD_CHECK_MS)
            // Only looks: Play services slows down an app that keeps asking for the same download.
            state = checkModule(context, download = false)
        }
        return state
    }

    /**
     * Whether the reader is on the phone, asking for it with [download]. Under Tor it isn't looked for at all; with Web
     * off a [download] becomes a look only, and a reader that isn't there is [Readiness.BLOCKED] rather than fetched.
     */
    private suspend fun checkModule(context: Context, download: Boolean): Readiness = withContext(Dispatchers.IO) {
        if (torBlocked(context)) return@withContext Readiness.BLOCKED
        val downloadBlocked = download && webOff(context)
        val mayDownload = download && !downloadBlocked
        guarded(Readiness.UNAVAILABLE) {
            val recognizer = createRecognizer(context)
            try {
                val modules = ModuleInstall.getClient(context.applicationContext)
                if (modules.areModulesAvailable(recognizer).await().areModulesAvailable()) return@guarded Readiness.READY
                if (downloadBlocked) return@guarded Readiness.BLOCKED
                if (!mayDownload) return@guarded Readiness.DOWNLOADING
                val request = ModuleInstallRequest.newBuilder().addApi(recognizer).build()
                if (modules.installModules(request).await().areModulesAlreadyInstalled()) Readiness.READY else Readiness.DOWNLOADING
            } finally {
                recognizer.close()
            }
        }
    }

    /**
     * A reader for one indexing run, or null when the switch is off, Tor is the search engine, or Google Play services
     * doesn't have the reader on the phone. Never asks for a download: an indexing run that did would be slowed down by
     * Play services for asking again and again.
     */
    suspend fun open(context: Context): Session? {
        if (!isEnabled(context) || torBlocked(context)) return null
        return if (checkModule(context, download = false) == Readiness.READY) {
            guarded(null) { Session(context.applicationContext, createRecognizer(context)) }
        } else {
            null
        }
    }

    class Session internal constructor(private val context: Context, private val recognizer: TextRecognizer) : AutoCloseable {
        /** The text in [file], empty when it has none or can't be decoded; null when reading failed and is worth retrying. */
        suspend fun read(file: FileItem): String? = when (val result = readResult(file)) {
            is ReadResult.Text -> result.text
            ReadResult.Empty, ReadResult.Unsupported -> ""
            ReadResult.TransientFailure -> null
        }

        /** What reading [file] came to, telling a picture that can't be decoded from a failure worth retrying. */
        suspend fun readResult(file: FileItem): ReadResult = withContext(Dispatchers.IO) {
            val bitmap = when (val decoded = decode(context, file)) {
                is Decoded.Picture -> decoded.bitmap
                Decoded.Unsupported -> return@withContext ReadResult.Unsupported
                Decoded.Failed -> return@withContext ReadResult.TransientFailure
            }
            val text = guarded(null) { recognizer.process(InputImage.fromBitmap(bitmap, 0)).await().text.trim().take(MAX_CHARS) }
            // Not reached on cancellation: the recognizer may still be reading it, and it is collected once let go.
            bitmap.recycle()
            when {
                text == null -> ReadResult.TransientFailure
                text.isEmpty() -> ReadResult.Empty
                else -> ReadResult.Text(text)
            }
        }

        override fun close() = recognizer.close()
    }

    private sealed interface Decoded {
        class Picture(val bitmap: Bitmap) : Decoded
        /** The file isn't a picture the decoder reads. */
        data object Unsupported : Decoded
        /** Out of memory or the provider failed: worth another try. */
        data object Failed : Decoded
    }

    /** ImageDecoder turns the picture upright from its EXIF data, so the text is read the way it is seen. */
    private fun decode(context: Context, file: FileItem): Decoded = try {
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, file.uri.toUri())) { decoder, info, _ ->
            // ML Kit InputImage.fromBitmap requires ARGB_8888; keep default memory policy (not LOW_RAM/RGB_565).
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val longest = maxOf(info.size.width, info.size.height)
            if (longest > MAX_READ_SIDE) {
                val scale = MAX_READ_SIDE.toFloat() / longest
                decoder.setTargetSize(
                    (info.size.width * scale).toInt().coerceAtLeast(1),
                    (info.size.height * scale).toInt().coerceAtLeast(1)
                )
            }
        }
        Decoded.Picture(bitmap)
    } catch (_: OutOfMemoryError) {
        Log.w(TAG, "Image skipped: out of memory")
        Decoded.Failed
    } catch (e: ImageDecoder.DecodeException) {
        // Before IOException, which it extends: the file itself can't be decoded.
        Log.w(TAG, "Image not decoded: ${e.javaClass.simpleName}") // messages can name files
        Decoded.Unsupported
    } catch (e: IOException) {
        Log.w(TAG, "Image not read: ${e.javaClass.simpleName}")
        Decoded.Failed
    } catch (e: SecurityException) {
        Log.w(TAG, "Image not read: ${e.javaClass.simpleName}")
        Decoded.Failed
    } catch (e: Exception) {
        Log.w(TAG, "Image not decoded: ${e.javaClass.simpleName}")
        Decoded.Failed
    }

    private fun createRecognizer(context: Context): TextRecognizer {
        MlKitStart.ensure(context)
        return TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    private suspend fun <T> guarded(fallback: T, block: suspend () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "Text reader unavailable: ${e.javaClass.simpleName}")
        fallback
    }

    private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { continuation ->
        addOnCompleteListener(Runnable::run) { task ->
            val error = task.exception
            when {
                !continuation.isActive -> Unit
                task.isCanceled -> continuation.cancel()
                error != null -> continuation.resumeWithException(error)
                else -> continuation.resume(task.result)
            }
        }
    }
}
