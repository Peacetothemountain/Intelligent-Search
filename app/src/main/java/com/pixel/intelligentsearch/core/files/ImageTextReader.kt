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
import com.google.mlkit.common.MlKit
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.pixel.intelligentsearch.core.data.FileItem
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.get
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Reads the text inside chosen screenshots and photos, for file search, by NG Designs.
 *
 * Google Play services does the reading on the phone, so the app carries no model of its own. It is off until the user
 * turns on "Search Text in Images" ([SettingsManager.FILES_IMAGE_TEXT]): ML Kit's start-up provider is removed in the
 * manifest, so no part of it runs before [prepare] or [open] is called with the switch on.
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

    private var started = false

    enum class Readiness { READY, DOWNLOADING, UNAVAILABLE }

    fun isEnabled(context: Context): Boolean = SettingsManager.storedPrefs(context)[SettingsManager.FILES_IMAGE_TEXT]

    fun isImage(file: FileItem): Boolean = file.mimeType.startsWith("image/", ignoreCase = true) &&
        !file.mimeType.equals("image/svg+xml", ignoreCase = true)

    /** Asks Google Play services for its text reader, which downloads once if the phone doesn't have it yet. */
    suspend fun prepare(context: Context): Readiness = checkModule(context, download = true)

    /** [prepare], then waits up to [DOWNLOAD_WAIT_MS] for a download it started. */
    suspend fun prepareAndWait(context: Context): Readiness {
        var state = prepare(context)
        val deadline = SystemClock.elapsedRealtime() + DOWNLOAD_WAIT_MS
        while (state == Readiness.DOWNLOADING && isEnabled(context) && SystemClock.elapsedRealtime() < deadline) {
            delay(DOWNLOAD_CHECK_MS)
            // Only looks: Play services slows down an app that keeps asking for the same download.
            state = checkModule(context, download = false)
        }
        return state
    }

    private suspend fun checkModule(context: Context, download: Boolean): Readiness = withContext(Dispatchers.IO) {
        guarded(Readiness.UNAVAILABLE) {
            val recognizer = createRecognizer(context)
            try {
                val modules = ModuleInstall.getClient(context.applicationContext)
                if (modules.areModulesAvailable(recognizer).await().areModulesAvailable()) return@guarded Readiness.READY
                if (!download) return@guarded Readiness.DOWNLOADING
                val request = ModuleInstallRequest.newBuilder().addApi(recognizer).build()
                if (modules.installModules(request).await().areModulesAlreadyInstalled()) Readiness.READY else Readiness.DOWNLOADING
            } finally {
                recognizer.close()
            }
        }
    }

    /** A reader for one indexing run, or null when the switch is off or Google Play services isn't ready with it. */
    suspend fun open(context: Context): Session? {
        if (!isEnabled(context)) return null
        return if (prepare(context) == Readiness.READY) guarded(null) { Session(context.applicationContext, createRecognizer(context)) } else null
    }

    class Session internal constructor(private val context: Context, private val recognizer: TextRecognizer) : AutoCloseable {
        /** The text in [file], empty when it has none or can't be decoded; null when reading failed and is worth retrying. */
        suspend fun read(file: FileItem): String? = withContext(Dispatchers.IO) {
            val bitmap = decode(context, file) ?: return@withContext ""
            val text = guarded(null) { recognizer.process(InputImage.fromBitmap(bitmap, 0)).await().text.trim().take(MAX_CHARS) }
            // Not reached on cancellation: the recognizer may still be reading it, and it is collected once let go.
            bitmap.recycle()
            text
        }

        override fun close() = recognizer.close()
    }

    /** ImageDecoder turns the picture upright from its EXIF data, so the text is read the way it is seen. */
    private fun decode(context: Context, file: FileItem): Bitmap? = try {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, file.uri.toUri())) { decoder, info, _ ->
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
    } catch (e: Exception) {
        Log.w(TAG, "Image not decoded: ${e.javaClass.simpleName}") // messages can name files
        null
    }

    private fun createRecognizer(context: Context): TextRecognizer {
        // MlKit.initialize refuses a second call in the same process.
        synchronized(this) {
            if (!started) {
                MlKit.initialize(context.applicationContext)
                started = true
            }
        }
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
