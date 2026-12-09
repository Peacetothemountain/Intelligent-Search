package com.pixel.intelligentsearch.feature.search

import com.pixel.intelligentsearch.core.util.IconPackManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import com.pixel.intelligentsearch.core.ui.icons.Icons
import com.pixel.intelligentsearch.core.ui.icons.automirrored.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.pixel.intelligentsearch.core.data.FileItem

/** Frees the in-memory icon, icon-pack resource, and thumbnail caches (called when hidden or under memory pressure). */
fun clearAllUiMemoryCaches() {
    IconPackManager.clearCache()
    ResultThumbnails.clear()
}

/** What a file row shows a picture of: images and videos; other files keep their file icon. */
internal fun fileThumbnailSource(uri: String, mimeType: String): ThumbnailSource? =
    if (mimeType.startsWith("image/") || mimeType.startsWith("video/")) ThumbnailSource.MediaFile(uri, mimeType) else null

/**
 * A file's picture in the overlay. File Search's Show Thumbnails switch is read here and nowhere else in the overlay, and
 * only for a [FileItem], so it can't reach the pictures of people, songs or web suggestions. [whenOff] is what each place
 * shows with the switch off.
 */
@Composable
internal fun FileResultPicture(s: OverlayScope, file: FileItem, size: Dp = 40.dp, whenOff: @Composable () -> Unit) {
    if (s.settingsState.filesThumbnails) FileIconThumbnail(file.uri, file.mimeType, size) else whenOff()
}

/** A file result's picture: the image or a video frame in a matte circle, else the file icon. */
@Composable
private fun FileIconThumbnail(uri: String, mimeType: String, size: Dp = 40.dp) {
    ResultThumbnail(fileThumbnailSource(uri, mimeType), size) {
        Box(modifier = Modifier.size(size).background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(16.dp)), contentAlignment = Alignment.Center) {
            Icon(imageVector = Icons.AutoMirrored.Filled.InsertDriveFile, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
