package com.pixel.intelligentsearch.feature.search

import android.content.SharedPreferences
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.pixel.intelligentsearch.core.data.FileTypeGroup
import com.pixel.intelligentsearch.core.data.FileTypeQuery
import com.pixel.intelligentsearch.core.data.UserGrantedFiles
import com.pixel.intelligentsearch.core.search.SearchScope
import com.pixel.intelligentsearch.core.system.WaitsForPermissionGrant
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import com.pixel.intelligentsearch.core.util.findActivity
import com.pixel.intelligentsearch.di.appEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Whether a search for a file came up empty ("#invoice", "pdf invoice"): the app only sees the folders and photos the
 * user picked, so the file may simply be somewhere it can't look yet.
 */
internal fun SearchUiState.fileSearchCameUpEmpty(): Boolean {
    if (files.isNotEmpty()) return false
    val limited = scoped
    return if (limited != null) limited.scope == SearchScope.FILES && !scopedSourceOff && scopedFoundNothing() else fileTypeFilter != null
}

/**
 * Whether [query] names a document ("pdf invoice") while file search has never been set up: the row then offers to set
 * it up. Photos, videos and music are left out, as "music player" or "photo editor" more often means an app.
 */
internal fun namesDocumentBeforeSetup(query: String, prefs: SharedPreferences): Boolean {
    val named = FileTypeQuery.parse(query) ?: return false
    return named.rest.isNotEmpty() && named.group in DOCUMENT_TYPES && UserGrantedFiles.folderUris(prefs).isEmpty()
}

private val DOCUMENT_TYPES =
    setOf(FileTypeGroup.PDF, FileTypeGroup.DOCUMENTS, FileTypeGroup.SPREADSHEETS, FileTypeGroup.PRESENTATIONS)

/**
 * Hoisted Android folder picker launcher owned by [SearchOverlayScreen] so keyboard navigation, the 2-pane Detail Pane,
 * and lazy [ChooseFolderRow] taps all launch reliably even when [ChooseFolderRow] is scrolled off-screen or disposed.
 */
@Composable
internal fun rememberChooseFolderLauncher(prefs: SharedPreferences): () -> Unit {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val waiter = context.findActivity() as? WaitsForPermissionGrant
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        waiter?.waitWhileGranting(false)
        if (uri == null) return@rememberLauncherForActivityResult
        // Run on applicationScope: flipping SEARCH_FILES=true on first pick updates results immediately.
        appContext.appEntryPoint.applicationScope().launch(Dispatchers.IO) {
            val added = UserGrantedFiles.addFolder(appContext, prefs, uri)
            withContext(Dispatchers.Main) {
                Toast.makeText(
                    appContext,
                    if (added) "Folder added. Files will show up as they're read." else "Couldn't add that folder. Try another one.",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }
    return remember(picker, waiter) {
        {
            // The overlay waits behind the picker with what was typed, rather than closing as it goes out of sight.
            waiter?.waitWhileGranting(true)
            if (runCatching { picker.launch(null) }.isFailure) waiter?.waitWhileGranting(false)
        }
    }
}

/** "Choose a Folder to Search", under a file search that found nothing, by NG Designs: it opens Android's folder picker. */
@Composable
internal fun ChooseFolderRow(s: OverlayScope) {
    val hasFolders = UserGrantedFiles.folderUris(s.prefs).isNotEmpty()
    DirectActionRow(
        title = if (hasFolders) "Add Another Folder" else "Choose a Folder to Search",
        subtitle = if (hasFolders) "Search a folder you haven't added yet" else "File search only sees folders you pick",
        icon = Symbols.Outlined.FolderOpen,
        gestures = Modifier.keyboardHighlight(s, ResultListKeys.CHOOSE_FOLDER, DirectActionRowShape),
        onClick = { s.ui.launchChooseFolder?.invoke() ?: s.onOpenSettings("search_sources") }
    )
}
