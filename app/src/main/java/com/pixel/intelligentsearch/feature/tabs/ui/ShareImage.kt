package com.pixel.intelligentsearch.feature.tabs.ui

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * Exports [bitmap] as a PNG and launches Android's share sheet off the main thread.
 *
 * Uses [FileProvider] when the host manifest registers `${packageName}.fileprovider`, otherwise writes directly to a
 * scoped `MediaStore` content URI (zero runtime storage permissions required on Android 12+). Falls back to sharing
 * [fallbackText] as plain text if image URI creation is unavailable.
 */
internal suspend fun shareRenderedCard(
    context: Context,
    bitmap: Bitmap,
    fileBaseName: String,
    fallbackText: String? = null,
    chooserTitle: String? = null
): Boolean {
    val safeName = fileBaseName
        .replace(Regex("[^A-Za-z0-9_-]"), "_")
        .trim('_')
        .ifEmpty { "card" }
        .take(40) + "_" + System.currentTimeMillis()
    val uri = withContext(Dispatchers.IO) {
        writeShareablePng(context, bitmap, safeName)
    }
    return withContext(Dispatchers.Main) {
        if (uri != null) {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                if (!fallbackText.isNullOrBlank()) {
                    putExtra(Intent.EXTRA_TEXT, fallbackText)
                }
                clipData = ClipData.newUri(context.contentResolver, safeName, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            runCatching {
                context.startActivity(Intent.createChooser(send, chooserTitle).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                true
            }.getOrDefault(false)
        } else if (!fallbackText.isNullOrBlank()) {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, fallbackText)
            }
            runCatching {
                context.startActivity(Intent.createChooser(send, chooserTitle).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                true
            }.getOrDefault(false)
        } else {
            false
        }
    }
}

private fun writeShareablePng(context: Context, bitmap: Bitmap, safeName: String): Uri? {
    val authority = "${context.packageName}.fileprovider"
    val hasFileProvider = runCatching {
        context.packageManager.resolveContentProvider(authority, 0) != null
    }.getOrDefault(false)
    if (hasFileProvider) {
        val fileUri = runCatching {
            val dir = File(context.cacheDir, "shared_cards").apply { mkdirs() }
            pruneSharedCardCache(dir)
            val file = File(dir, "$safeName.png")
            FileOutputStream(file).use { out ->
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) return@runCatching null
            }
            FileProvider.getUriForFile(context, authority, file)
        }.getOrNull()
        if (fileUri != null) return fileUri
    }
    return runCatching {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "$safeName.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Intelligent Search")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return@runCatching null
        try {
            val ok = resolver.openOutputStream(uri)?.use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            } ?: false
            if (!ok) {
                resolver.delete(uri, null, null)
                return@runCatching null
            }
            val ready = ContentValues().apply {
                put(MediaStore.Images.Media.IS_PENDING, 0)
            }
            resolver.update(uri, ready, null, null)
            uri
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw t
        }
    }.getOrNull()
}

private const val MAX_SHARED_CARDS = 5
private const val MAX_SHARED_CARD_AGE_MS = 24L * 60L * 60L * 1000L

private fun pruneSharedCardCache(dir: File) {
    val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".png", ignoreCase = true) } ?: return
    val cutoff = System.currentTimeMillis() - MAX_SHARED_CARD_AGE_MS
    val sorted = files.sortedByDescending { it.lastModified() }
    for (i in sorted.indices) {
        val file = sorted[i]
        if (i >= MAX_SHARED_CARDS || file.lastModified() < cutoff) {
            runCatching { file.delete() }
        }
    }
}
