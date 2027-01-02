package com.pixel.intelligentsearch.feature.settings

import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import com.pixel.intelligentsearch.core.data.settings.put
import com.pixel.intelligentsearch.core.data.settings.rememberSetting
import com.pixel.intelligentsearch.core.data.SettingsManager
import android.content.SharedPreferences
import android.widget.Toast
import androidx.core.content.edit
import com.pixel.intelligentsearch.core.data.UserGrantedFiles
import com.pixel.intelligentsearch.core.files.ImageTextReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

@Composable
fun FileSearchScreen(prefs: SharedPreferences, onBack: () -> Unit) {
    val context = LocalContext.current
    var searchFiles by rememberSetting(SettingsManager.SEARCH_FILES)
    val snackbarHostState = remember { SnackbarHostState() }
    // File search only reads what the user picks with the system folder picker and photo picker, so it
    // needs no storage or media permission (see UserGrantedFiles for the Play policy background).
    var folderUris by remember { mutableStateOf(UserGrantedFiles.folderUris(prefs)) }
    var mediaCount by remember { mutableIntStateOf(UserGrantedFiles.mediaUris(prefs).size) }
    val folderNames = remember { mutableStateMapOf<String, String>() }
    val folderAccessLost = remember { mutableStateMapOf<String, Boolean>() }
    var folderPendingRemoval by remember { mutableStateOf<String?>(null) }
    var confirmClearMedia by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    // Subfolders of the chosen folders that search skips; removing a chosen folder drops its own.
    val excludedFolders by rememberSetting(SettingsManager.FILES_EXCLUDED_FOLDERS)
    val excludedNames = remember { mutableStateMapOf<String, String>() }
    var resumeTick by remember { mutableIntStateOf(0) }

    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
        folderUris = UserGrantedFiles.folderUris(prefs)
        mediaCount = UserGrantedFiles.mediaUris(prefs).size
        resumeTick++
    }

    LaunchedEffect(folderUris, resumeTick) {
        val details = withContext(Dispatchers.IO) {
            folderUris.associateWith { uri ->
                UserGrantedFiles.folderDisplayName(context, uri) to !UserGrantedFiles.hasReadGrant(context, uri)
            }
        }
        folderNames.clear()
        folderAccessLost.clear()
        details.forEach { (uri, detail) ->
            folderNames[uri] = detail.first
            folderAccessLost[uri] = detail.second
        }
    }

    LaunchedEffect(excludedFolders) {
        val names = withContext(Dispatchers.IO) {
            excludedFolders.associateWith { UserGrantedFiles.excludedFolderName(context, prefs, it) }
        }
        excludedNames.putAll(names)
    }

    // The same system folder picker, opened in a chosen folder; what is picked must lie inside one of them. Its
    // access isn't kept: indexing reaches it through the chosen folder's own.
    val excludePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            val result = UserGrantedFiles.addExcludedFolder(prefs, uri.toString())
            if (result == UserGrantedFiles.ExcludeResult.ADDED) {
                runCatching {
                    val app = context.applicationContext
                    val ep = dagger.hilt.android.EntryPointAccessors.fromApplication(
                        app,
                        com.pixel.intelligentsearch.di.AppEntryPoint::class.java
                    )
                    ep.applicationScope().launch { ep.fileContentIndex().syncWithSettings(app, pruneRevoked = true) }
                }
            }
            val message = when (result) {
                UserGrantedFiles.ExcludeResult.ADDED -> "Subfolder skipped in search."
                UserGrantedFiles.ExcludeResult.ALREADY_EXCLUDED -> "That folder is already skipped."
                UserGrantedFiles.ExcludeResult.NOT_INSIDE_A_CHOSEN_FOLDER -> "Pick a folder inside one of the folders you search."
            }
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            scope.launch {
                val added = withContext(Dispatchers.IO) { UserGrantedFiles.addFolder(context, prefs, uri) }
                if (added) {
                    folderUris = UserGrantedFiles.folderUris(prefs)
                    Toast.makeText(context, "Folder added to search.", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, "Android didn't allow lasting access to that folder.", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    // Taking or releasing a grant is a Binder call per photo (up to MAX_PICKED_MEDIA), so it runs off the main thread.
    val photoPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia()
    ) { uris ->
        if (uris.isNotEmpty()) {
            scope.launch {
                val added = withContext(Dispatchers.IO) { UserGrantedFiles.addMedia(context, prefs, uris) }
                mediaCount = UserGrantedFiles.mediaUris(prefs).size
                val message = when {
                    added == 0 && mediaCount >= UserGrantedFiles.MAX_PICKED_MEDIA ->
                        "You can choose up to ${UserGrantedFiles.MAX_PICKED_MEDIA} photos and videos."
                    added == 0 ->
                        "Those photos and videos are already chosen."
                    added < uris.size && mediaCount >= UserGrantedFiles.MAX_PICKED_MEDIA ->
                        "Added $added. You can choose up to ${UserGrantedFiles.MAX_PICKED_MEDIA} photos and videos."
                    added == 1 -> "1 photo or video added to search."
                    else -> "$added photos and videos added to search."
                }
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            }
        }
    }

    if (confirmClearMedia) {
        AlertDialog(
            onDismissRequest = { confirmClearMedia = false },
            properties = com.pixel.intelligentsearch.core.ui.rememberBlurredDialogProperties(),
            title = { Text("Stop Searching Chosen Photos and Videos?") },
            text = {
                Text(
                    if (mediaCount == 1) "The photo or video you chose will no longer appear in search results. Nothing in it is changed."
                    else "The $mediaCount photos and videos you chose will no longer appear in search results. Nothing in them is changed.",
                    modifier = Modifier.verticalScroll(rememberScrollState())
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmClearMedia = false
                    val app = context.applicationContext
                    runCatching {
                        val ep = dagger.hilt.android.EntryPointAccessors.fromApplication(
                            app,
                            com.pixel.intelligentsearch.di.AppEntryPoint::class.java
                        )
                        ep.applicationScope().launch(Dispatchers.IO) {
                            UserGrantedFiles.clearMedia(app, prefs)
                            val remainingMedia = UserGrantedFiles.mediaUris(prefs).size
                            withContext(Dispatchers.Main) { mediaCount = remainingMedia }
                            ep.fileContentIndex().syncWithSettings(app, pruneRevoked = true)
                        }
                    }.onFailure {
                        scope.launch {
                            withContext(Dispatchers.IO) { UserGrantedFiles.clearMedia(app, prefs) }
                            mediaCount = 0
                        }
                    }
                }) { Text("Clear") }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearMedia = false }) { Text("Cancel") }
            }
        )
    }

    folderPendingRemoval?.let { uri ->
        AlertDialog(
            onDismissRequest = { folderPendingRemoval = null },
            properties = com.pixel.intelligentsearch.core.ui.rememberBlurredDialogProperties(),
            title = { Text("Stop Searching This Folder?") },
            text = { Text("\"${folderNames[uri] ?: "This folder"}\" will no longer appear in search results. Nothing in the folder is changed.", modifier = Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = {
                TextButton(onClick = {
                    folderPendingRemoval = null
                    val app = context.applicationContext
                    runCatching {
                        val ep = dagger.hilt.android.EntryPointAccessors.fromApplication(
                            app,
                            com.pixel.intelligentsearch.di.AppEntryPoint::class.java
                        )
                        ep.applicationScope().launch(Dispatchers.IO) {
                            UserGrantedFiles.removeFolder(app, prefs, uri)
                            val remaining = UserGrantedFiles.folderUris(prefs)
                            withContext(Dispatchers.Main) { folderUris = remaining }
                            ep.fileContentIndex().syncWithSettings(app, pruneRevoked = true)
                        }
                    }.onFailure {
                        scope.launch {
                            withContext(Dispatchers.IO) { UserGrantedFiles.removeFolder(app, prefs, uri) }
                            folderUris = UserGrantedFiles.folderUris(prefs)
                        }
                    }
                }) { Text("Remove") }
            },
            dismissButton = {
                TextButton(onClick = { folderPendingRemoval = null }) { Text("Cancel") }
            }
        )
    }

    val sortedFolderUris by remember(folderUris) {
        derivedStateOf { folderUris.sortedBy { folderNames[it] ?: it } }
    }
    val sortedExcludedFolders by remember(excludedFolders) {
        derivedStateOf { excludedFolders.sortedBy { excludedNames[it] ?: it } }
    }

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            SettingsTopBar("File Search", onBack)
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            contentAlignment = Alignment.TopCenter
        ) {
        Column(
            modifier = Modifier
                .widthIn(max = com.pixel.intelligentsearch.core.ui.FoldablePosture.READING_MAX_WIDTH_DP)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            PausedSourceBanner(
                sourceName = "File",
                isChecked = searchFiles,
                onCheckedChange = { enabled ->
                    searchFiles = enabled
                    if (!enabled) {
                        runCatching {
                            val app = context.applicationContext
                            val ep = dagger.hilt.android.EntryPointAccessors.fromApplication(
                                app,
                                com.pixel.intelligentsearch.di.AppEntryPoint::class.java
                            )
                            ep.applicationScope().launch { ep.fileContentIndex().syncWithSettings(app, pruneRevoked = true) }
                        }
                    }
                }
            )
            SegmentedSettingsCard {
                item { FileSearchScopeNote() }
                sortedFolderUris.forEach { uri ->
                    item {
                        SettingsRow(
                            title = folderNames[uri] ?: "Folder",
                            subtitle = if (folderAccessLost[uri] == true) {
                                "Folder access expired. Tap to remove, then add it again."
                            } else {
                                "Included in search. Tap to remove."
                            },
                            icon = Symbols.Outlined.Folder,
                            onClick = { folderPendingRemoval = uri },
                            showDivider = false,
                            showChevron = false,
                            trailingIcon = Symbols.Outlined.Close,
                            trailingIconDescription = "Remove folder"
                        )
                    }
                }
                sortedExcludedFolders.forEach { uri ->
                    item {
                        SettingsRow(
                            title = excludedNames[uri] ?: "Subfolder",
                            subtitle = "Excluded from search. Tap to include again.",
                            icon = Symbols.Outlined.FolderOff,
                            onClick = {
                                UserGrantedFiles.removeExcludedFolder(prefs, uri)
                                scope.launch {
                                    snackbarHostState.currentSnackbarData?.dismiss()
                                    val result = snackbarHostState.showSnackbar(
                                        message = "Subfolder included in search again.",
                                        actionLabel = "Undo",
                                        duration = SnackbarDuration.Short
                                    )
                                    if (result == SnackbarResult.ActionPerformed) {
                                        UserGrantedFiles.addExcludedFolder(prefs, uri)
                                    }
                                }
                            },
                            showDivider = false,
                            showChevron = false,
                            trailingIcon = Symbols.Outlined.Add,
                            trailingIconDescription = "Search subfolder again"
                        )
                    }
                }
                item {
                    val capReached by androidx.compose.runtime.produceState(false, searchFiles, resumeTick) {
                        if (!searchFiles) {
                            value = false
                            return@produceState
                        }
                        val app = context.applicationContext
                        val ep = runCatching {
                            dagger.hilt.android.EntryPointAccessors.fromApplication(
                                app,
                                com.pixel.intelligentsearch.di.AppEntryPoint::class.java
                            )
                        }.getOrNull() ?: return@produceState
                        ep.corpusIndexManager().fileIndexCapReached.collect { value = it }
                    }
                    SettingsRow(
                        title = "Add Folder",
                        subtitle = if (capReached) {
                            "Some folders are too large to index completely. Older or deeply nested files may not appear in search."
                        } else {
                            "Choose a folder such as Documents. Subfolders inside Downloads can also be added."
                        },
                        icon = Symbols.Outlined.CreateNewFolder,
                        onClick = {
                            runCatching { folderPicker.launch(null) }
                                .onFailure { Toast.makeText(context, "Couldn't open the folder picker.", Toast.LENGTH_SHORT).show() }
                        },
                        showDivider = false
                    )
                }
                if (sortedFolderUris.isNotEmpty()) {
                    item {
                        SettingsRow(
                            title = "Skip a Subfolder",
                            subtitle = "Exclude a subfolder inside a chosen folder. Hidden folders and app data are always skipped.",
                            icon = Symbols.Outlined.FolderOff,
                            onClick = {
                                val start = sortedFolderUris.firstOrNull()
                                runCatching { excludePicker.launch(start?.let(UserGrantedFiles::folderRootDocumentUri)) }
                                    .onFailure { Toast.makeText(context, "Couldn't open the folder picker.", Toast.LENGTH_SHORT).show() }
                            },
                            showDivider = false
                        )
                    }
                }
                item {
                    SettingsRow(
                        title = "Choose Photos and Videos",
                        subtitle = if (mediaCount > 0) "$mediaCount selected. Tap to add more." else "Select specific photos and videos to include in search",
                        icon = Symbols.Outlined.Image,
                        onClick = {
                            runCatching {
                                photoPickerLauncher.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                                )
                            }.onFailure { Toast.makeText(context, "Couldn't open the photo picker.", Toast.LENGTH_SHORT).show() }
                        },
                        showDivider = false
                    )
                }
                if (mediaCount > 0) {
                    item {
                        SettingsRow(
                            title = "Clear Chosen Photos and Videos",
                            subtitle = if (mediaCount == 1) "Remove the selected photo or video from search"
                                else "Remove all $mediaCount selected photos and videos from search",
                            icon = Symbols.Outlined.DeleteSweep,
                            onClick = { confirmClearMedia = true },
                            showDivider = false,
                            showChevron = false
                        )
                    }
                }
                item {
                    var imageText by rememberSetting(SettingsManager.FILES_IMAGE_TEXT)
                    val indexProgress by androidx.compose.runtime.produceState<com.pixel.intelligentsearch.core.files.IndexProgress?>(
                        null,
                        searchFiles,
                        imageText,
                        resumeTick
                    ) {
                        if (!searchFiles || !imageText) {
                            value = null
                            return@produceState
                        }
                        val app = context.applicationContext
                        val ep = runCatching {
                            dagger.hilt.android.EntryPointAccessors.fromApplication(
                                app,
                                com.pixel.intelligentsearch.di.AppEntryPoint::class.java
                            )
                        }.getOrNull() ?: return@produceState
                        val corpus = ep.corpusIndexManager()
                        corpus.initialize()
                        corpus.reindexFilesIfStale()
                        val contentIndex = ep.fileContentIndex()
                        kotlinx.coroutines.flow.combine(
                            corpus.filesRevision,
                            corpus.fileContentRevision,
                            contentIndex.contentRevision
                        ) { a, b, c -> Triple(a, b, c) }
                            .collect {
                                value = runCatching {
                                    contentIndex.progressCounts(corpus.filesSnapshot)
                                }.getOrNull()
                            }
                    }
                    val progressPrefix = indexProgress?.let { p ->
                        when {
                            p.pausedByTor && p.totalImages > 0 ->
                                "${p.indexedImages} of ${p.totalImages} images indexed. Paused while Tor is your search engine. "
                            p.pausedByTor ->
                                "Paused while Tor is your search engine. "
                            p.totalImages > 0 && p.pendingImages > 0 ->
                                "${p.indexedImages} of ${p.totalImages} images indexed. Finishes while charging or idle. "
                            p.totalImages > 0 ->
                                "${p.indexedImages} of ${p.totalImages} images indexed. "
                            else -> ""
                        }
                    }.orEmpty()
                    SettingsRowToggle(
                        title = "Search Text in Images",
                        subtitle = if (searchFiles) {
                            "${progressPrefix}Search text inside screenshots and photos on your device. Images stay private; Google Play services collects usage statistics."
                        } else {
                            "Enable File Search above to search text in screenshots and photos"
                        },
                        icon = Symbols.Filled.ImageSearch,
                        isChecked = imageText && searchFiles,
                        enabled = searchFiles,
                        onCheckedChange = { enabled ->
                            if (!searchFiles) return@SettingsRowToggle
                            imageText = enabled
                            val app = context.applicationContext
                            val ep = dagger.hilt.android.EntryPointAccessors.fromApplication(
                                app,
                                com.pixel.intelligentsearch.di.AppEntryPoint::class.java
                            )
                            ep.applicationScope().launch {
                                if (!enabled) {
                                    ep.fileContentIndex().syncWithSettings(app, pruneRevoked = true)
                                } else when (ImageTextReader.prepareAndWait(app)) {
                                    ImageTextReader.Readiness.READY -> ep.fileContentIndex().runScheduledIndex(app)
                                    ImageTextReader.Readiness.DOWNLOADING -> withContext(Dispatchers.Main) {
                                        // The catch-up/idle job picks images up once the download finishes.
                                        if (ImageTextReader.isEnabled(app)) {
                                            Toast.makeText(app, "Google Play services is downloading the text reader. Images will be searchable later.", Toast.LENGTH_LONG).show()
                                        }
                                    }
                                    ImageTextReader.Readiness.BLOCKED -> withContext(Dispatchers.Main) {
                                        val isTor = com.pixel.intelligentsearch.core.security.NetworkPolicy.torSelected(
                                            SettingsManager.storedPrefs(app)
                                        )
                                        val message = if (isTor) {
                                            "Image text indexing is paused while Tor is your search engine."
                                        } else {
                                            "Turn on Web search once to download the image text reader."
                                        }
                                        Toast.makeText(app, message, Toast.LENGTH_LONG).show()
                                    }
                                    ImageTextReader.Readiness.UNAVAILABLE -> withContext(Dispatchers.Main) {
                                        SettingsManager.storedPrefs(app).edit { put(SettingsManager.FILES_IMAGE_TEXT, false) }
                                        Toast.makeText(app, "Can't read text in images. Google Play services is unavailable.", Toast.LENGTH_LONG).show()
                                    }
                                }
                            }
                        },
                        showDivider = false
                    )
                }
                item {
                    var hiddenFiles by rememberSetting(SettingsManager.FILES_HIDDEN_FILES)
                    SettingsRowToggle(
                        title = "Show Hidden Files",
                        subtitle = "Include files whose names begin with a dot",
                        icon = Symbols.Outlined.Visibility,
                        isChecked = hiddenFiles,
                        onCheckedChange = { enabled ->
                            hiddenFiles = enabled
                            if (!enabled) {
                                runCatching {
                                    val app = context.applicationContext
                                    val ep = dagger.hilt.android.EntryPointAccessors.fromApplication(
                                        app,
                                        com.pixel.intelligentsearch.di.AppEntryPoint::class.java
                                    )
                                    ep.applicationScope().launch { ep.fileContentIndex().syncWithSettings(app, pruneRevoked = true) }
                                }
                            }
                        },
                        showDivider = false
                    )
                }
                item {
                    var thumbnails by rememberSetting(SettingsManager.FILES_THUMBNAILS)
                    SettingsRowToggle(
                        title = "Show Thumbnails",
                        subtitle = "Show image and video previews in search results",
                        icon = Symbols.Outlined.Image,
                        isChecked = thumbnails,
                        onCheckedChange = { thumbnails = it },
                        showDivider = false
                    )
                }
                item {
                    // Explicit, off-by-default opt-in before on-device assistants may query indexed file metadata.
                    var shareWithAssistants by rememberSetting(SettingsManager.APP_FUNCTIONS_SHARE_FILES)
                    SettingsRowToggle(
                        title = "Share with Assistants",
                        subtitle = "Allow digital assistants on this device to search your indexed files",
                        icon = Symbols.Outlined.Assistant,
                        isChecked = shareWithAssistants,
                        onCheckedChange = { shareWithAssistants = it },
                        showDivider = false
                    )
                }
                item { OpenFilesWithRow(showDivider = false) }
                item { ResultsCountSetting(SettingsManager.FILE_RESULTS_COUNT, "File", defaultCount = 5) }
                item { PrioritySetting(SettingsManager.SEARCH_WEIGHT_FILES, "File") }
            }
        }
        }
    }
}

/** The note atop File Search: an info icon, then what it searches, in the subtext style every settings row uses. */
@Composable
private fun FileSearchScopeNote() {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(
            imageVector = Symbols.Outlined.Info,
            contentDescription = null, // decorative: the note beside it says it all
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(24.dp).testTag(FILE_SEARCH_NOTE_ICON_TAG)
        )
        Spacer(modifier = Modifier.width(16.dp))
        Text(
            text = FILE_SEARCH_SCOPE_NOTE,
            style = MaterialTheme.typography.bodyMedium,
            fontFamily = com.pixel.intelligentsearch.core.theme.GoogleSansFlex,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
    }
}

internal const val FILE_SEARCH_NOTE_ICON_TAG = "file_search_note_icon"

internal const val FILE_SEARCH_SCOPE_NOTE =
    "Intelligent Search only searches the folders and media you choose here, so no broad storage permission is needed. " +
        "Start a query with a file type, such as \"pdf invoice\", to filter results."
