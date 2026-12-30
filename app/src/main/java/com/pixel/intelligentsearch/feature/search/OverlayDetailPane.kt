package com.pixel.intelligentsearch.feature.search

import com.pixel.intelligentsearch.core.ui.fileTypeIcon
import com.pixel.intelligentsearch.core.theme.raisedContainer
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import com.pixel.intelligentsearch.core.ui.rememberAppIcon
import com.pixel.intelligentsearch.core.ui.AppIconImage
import com.pixel.intelligentsearch.core.system.launchSafeIntent
import android.content.Context
import android.content.Intent
import android.provider.OpenableColumns
import android.text.format.DateFormat
import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pixel.intelligentsearch.core.bangs.AiAssistants
import com.pixel.intelligentsearch.core.data.AppItem
import com.pixel.intelligentsearch.core.data.ContactItem
import com.pixel.intelligentsearch.core.data.FileItem
import com.pixel.intelligentsearch.core.data.ProfileType
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.rememberSetting
import com.pixel.intelligentsearch.core.search.AndroidSettingResult
import com.pixel.intelligentsearch.core.search.CalendarSearchMatcher
import com.pixel.intelligentsearch.core.search.ResultKeys
import com.pixel.intelligentsearch.core.security.NetworkPolicy
import com.pixel.intelligentsearch.core.ui.expressive.ExpressiveCornerTokens
import com.pixel.intelligentsearch.core.ui.expressive.MatteShell
import com.pixel.intelligentsearch.core.util.findActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Date

/** The test tag of the detail pane beside the results on large screens. */
internal const val DETAIL_PANE_TAG = "overlay_detail_pane"

/**
 * The window dimensions at which the overlay shows the results beside a detail pane: Material's expanded width class
 * (840 dp and wider: an unfolded Pixel Fold or a tablet in landscape) with at least a medium height remaining above
 * the soft keyboard ([imeHeightDp]), so a landscape soft keyboard never squashes the detail pane.
 */
internal fun useListDetailLayout(windowWidthDp: Float, windowHeightDp: Float, imeHeightDp: Float = 0f): Boolean =
    windowWidthDp >= EXPANDED_WIDTH_DP && (windowHeightDp - imeHeightDp.coerceAtLeast(0f)) >= MEDIUM_HEIGHT_DP

/**
 * Foldable-aware list-detail selector: preserves [useListDetailLayout] verbatim on non-hinged screens
 * (phones, tablets, and Robolectric goldens), and additionally enables hinge-aligned two-pane search on
 * real vertical-hinge foldables (including half-open Book mode from 640 dp wide and unfolded inner displays
 * from 800 dp wide) without collapsing panes when the soft keyboard animates.
 */
internal fun useListDetailLayout(
    posture: com.pixel.intelligentsearch.core.ui.FoldablePosture,
    windowWidthDp: Float,
    windowHeightDp: Float,
    imeHeightDp: Float = 0f
): Boolean {
    if (posture.hasVerticalHinge && windowHeightDp >= MEDIUM_HEIGHT_DP) {
        if (posture.isBookPosture && windowWidthDp >= BOOK_LIST_DETAIL_MIN_WIDTH_DP) return true
        if (windowWidthDp >= FOLDABLE_FLAT_LIST_DETAIL_MIN_WIDTH_DP) return true
    }
    return useListDetailLayout(windowWidthDp, windowHeightDp, imeHeightDp)
}

private const val EXPANDED_WIDTH_DP = 840f
private const val FOLDABLE_FLAT_LIST_DETAIL_MIN_WIDTH_DP = 800f
private const val BOOK_LIST_DETAIL_MIN_WIDTH_DP = 640f
private const val MEDIUM_HEIGHT_DP = 480f

/**
 * The result the detail pane shows: the one the keyboard highlights (or touch-previewed), else (with something typed)
 * the top result, as Enter would open it. Stops for which [shownInFull] is true are skipped.
 */
internal fun detailStop(
    rows: List<List<NavStop>>,
    highlightedKey: String?,
    query: String,
    shownInFull: (NavStop) -> Boolean = { false }
): NavStop? =
    rows.flatten().firstOrNull { it.key == highlightedKey }?.takeUnless(shownInFull)
        // The chip and the line of a search limited to one kind of result lead the list, but aren't results.
        ?: rows.firstOrNull { it.first().target !is NavTarget.RemoveScope && it.first().target != NavTarget.OpenSearchSources && !shownInFull(it.first()) }
            ?.firstOrNull()?.takeIf { query.isNotEmpty() }

/**
 * Whether [stop] is already shown in full inside the results list: At a Glance items, AI answers, live answers,
 * instant answers, and calculations without alternate number forms all render completely in the list so the detail
 * pane never duplicates them side-by-side.
 */
private fun shownInFullInList(stop: NavStop, mathHasOtherForms: Boolean): Boolean = when (stop.target) {
    is NavTarget.Answer -> !(stop.listKey == ResultListKeys.MATH && mathHasOtherForms)
    is NavTarget.Glance -> true
    else -> false
}

/**
 * The detail pane beside the results on an expanded screen: in zero-state it hosts full-width At a Glance + Pinned;
 * during search it shows alternate number forms for calculations, rectangular File previews with metadata, and full
 * actions for the top or keyboard-highlighted result.
 */
@Composable
internal fun OverlayDetailPane(s: OverlayScope, modifier: Modifier = Modifier) {
    val resultsState = s.resultsUiState
    val mathResult = resultsState.mathResult.orEmpty()
    val query = resultsState.query
    val forms = remember(mathResult, query) { if (mathResult.isEmpty()) emptyList() else numberForms(mathResult, value = mathValue(query, mathResult)) }
    val activeKey = s.ui.highlightedKey ?: s.ui.previewedKey
    val stop = if (query.isEmpty()) null else detailStop(s.navRows, activeKey, query) { shownInFullInList(it, forms.isNotEmpty()) }
    val scroll = rememberScrollState()
    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .testTag(DETAIL_PANE_TAG)
            .semantics { paneTitle = "Result Details" }
    ) {
        // Scrolls when a large font makes it taller than the pane; otherwise sits by the search bar's edge.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(scroll)
                .heightIn(min = maxHeight)
                .padding(8.dp),
            verticalArrangement = if (s.settingsState.bottomSearch) Arrangement.Bottom else Arrangement.Top
        ) {
            when {
                stop == null -> if (query.isEmpty()) DetailZeroState(s)
                stop.target is NavTarget.Answer -> NumberFormsCard(forms)
                else -> DetailCard(s, stop.target)
            }
        }
    }
}

/** Zero-state Detail Pane: full-width At a Glance + Pinned, or a concise touch- and keyboard-friendly prompt when empty. */
@Composable
private fun DetailZeroState(s: OverlayScope) {
    val glanceItems = s.glanceItems
    val pinned = s.resultsUiState.pinned
    if (glanceItems.isEmpty() && pinned.isEmpty()) {
        DetailEmpty()
        return
    }
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (glanceItems.isNotEmpty()) {
            GlanceCard(
                items = glanceItems,
                onOpened = { s.ui.hasStartedTyping = false },
                fullWidth = true,
                horizontalPadding = 8.dp,
                highlight = { key -> Modifier.keyboardHighlight(s, key, GlanceRowShape) }
            )
        }
        if (pinned.isNotEmpty()) {
            MatteShell(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                shape = ExpressiveCornerTokens.ShapeExtraLarge,
                containerColor = MaterialTheme.colorScheme.raisedContainer
            ) {
                OverlayPinnedRow(s, modifier = Modifier.padding(vertical = 8.dp))
            }
        }
    }
}

/** Shown in the zero-state Detail Pane only when neither At a Glance nor Pinned has items. */
@Composable
private fun DetailEmpty() {
    Column(
        modifier = Modifier.fillMaxWidth().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = Symbols.AutoMirrored.Outlined.ManageSearch,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(40.dp)
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = "Start searching to preview top results, answers, and files here.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}

/** A result's details in the pane's matte card. */
@Composable
private fun DetailCard(s: OverlayScope, target: NavTarget) {
    MatteShell(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            // Announced as the highlight moves, so a TalkBack user with a keyboard hears what Enter will open. Only
            // then: the top result shown while typing would be read out again at every letter that changes it.
            .then(if (s.ui.highlightedKey != null) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier),
        shape = ExpressiveCornerTokens.ShapeExtraLarge,
        containerColor = MaterialTheme.colorScheme.raisedContainer
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            DetailContent(s, target)
        }
    }
}

@Composable
private fun ColumnScope.DetailContent(s: OverlayScope, target: NavTarget) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val hideKeyboard = {
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
    }
    val open = {
        val staysInSearch = target is NavTarget.AskAi || target is NavTarget.RemoveFileTypeFilter ||
            target is NavTarget.RemoveScope || target is NavTarget.Correction ||
            (target as? NavTarget.Answer)?.action.let { it is AnswerAction.Copy || it is AnswerAction.RetryAi }
        if (!staysInSearch) hideKeyboard()
        openNavTarget(context, s, target)
    }
    when (target) {
        is NavTarget.Result -> when (val item = target.item) {
            is AppItem -> {
                val otherProfile = item.isOtherProfile()
                val shortcutsRev by s.viewModel.shortcutsRevision.collectAsStateWithLifecycle()
                val quickShortcutsEnabled by rememberSetting(SettingsManager.SEARCH_QUICK_SHORTCUTS)
                val searchTrigger = remember(
                    item.packageName,
                    otherProfile,
                    quickShortcutsEnabled,
                    s.settingsState.searchWeb,
                    s.settingsState.searchEngine,
                    s.settingsState.disabledWebShortcuts,
                    s.settingsState.customBangsJson,
                    s.settingsState.hiddenApps
                ) {
                    if (otherProfile || !quickShortcutsEnabled) null
                    else s.viewModel.naturalSearchTriggerFor(item.packageName)
                }
                val realShortcuts = remember(
                    item.packageName,
                    otherProfile,
                    shortcutsRev,
                    searchTrigger,
                    s.settingsState.searchApps,
                    s.settingsState.hiddenApps
                ) {
                    if (otherProfile) emptyList()
                    else s.viewModel.shortcutsForPackage(item.packageName)
                        .filter { it.isSystemShortcut }
                        .let { list ->
                            if (searchTrigger != null) list.filterNot { it.displayLabel.equals("Search", ignoreCase = true) }
                            else list
                        }
                        .take(4)
                }
                DetailAppIcon(item, s.settingsState.activeIconPack, otherProfile, Modifier.launchIcon(s.launchIcons, LaunchIconKeys.DETAIL))
                DetailTitle(item.name, item.profileKindLabel())
                val configuration = LocalConfiguration.current
                val splitScreen = splitScreenOffered(isInMultiWindow(context), configuration.smallestScreenWidthDp, otherProfile)
                val pinKey = if (item.inPrivateSpace) null else ResultKeys.app(item)
                val isPinned = pinKey != null && s.resultsUiState.shortcuts.isPinned(pinKey)
                DetailActions {
                    // A tap, so the app grows out of the big icon above it.
                    DetailAction("Open", Symbols.AutoMirrored.Outlined.ArrowForward, emphasized = true) {
                        s.ui.highlightedKey = null
                        openResult(context, s, item, LaunchSource.tap(LaunchIconKeys.DETAIL))
                    }
                    if (!otherProfile && searchTrigger != null) {
                        val isAiApp = AiAssistants.forPackage(item.packageName) != null
                        DetailAction(
                            label = if (isAiApp) "Ask ${item.name}" else "Search in ${item.name}",
                            icon = if (isAiApp) Symbols.Outlined.AutoAwesome else Symbols.Outlined.Search
                        ) {
                            val prefix = "$searchTrigger "
                            s.ui.hasStartedTyping = true
                            s.ui.isKeyboardDismissedByUser = false
                            s.ui.textFieldValue = TextFieldValue(prefix, TextRange(prefix.length))
                            s.viewModel.selectNaturalSearchChip(prefix)
                            runCatching { s.focusRequester.requestFocus() }
                            keyboardController?.show()
                        }
                    }
                    if (!otherProfile) {
                        if (realShortcuts.isNotEmpty()) {
                            realShortcuts.forEach { shortcut ->
                                DetailAction(shortcut.displayLabel, Symbols.Filled.Bolt) {
                                    s.ui.highlightedKey = null
                                    launchAppShortcut(context, s, shortcut, LaunchSource.tap(LaunchIconKeys.DETAIL))
                                }
                            }
                        } else {
                            val fallbackActions = if (searchTrigger != null) {
                                item.actions.filterNot {
                                    it.action == Intent.ACTION_SEARCH || it.title.equals("Search", ignoreCase = true)
                                }
                            } else {
                                item.actions
                            }
                            fallbackActions.forEach { action ->
                                DetailAction(action.title, Symbols.Outlined.AutoAwesome) {
                                    val intent = action.toIntent(item.packageName)
                                    s.openApp(item.packageName, null, null, LaunchSource.tap(LaunchIconKeys.DETAIL)) { launch ->
                                        intent.sourceBounds = launch.sourceBounds
                                        intent.addFlags(launch.intentFlags)
                                        launchSafeIntent(context, intent, launch.options) || run {
                                            intent.setPackage(null)
                                            launchSafeIntent(context, intent, launch.options)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (pinKey != null) {
                        DetailAction(
                            label = if (isPinned) "Unpin" else "Pin to Top",
                            icon = if (isPinned) Symbols.Filled.PushPin else Symbols.Outlined.PushPin
                        ) {
                            s.viewModel.setPinned(pinKey, item.name, !isPinned)
                        }
                    }
                    if (splitScreen) DetailAction("Open in Split Screen", Symbols.Outlined.VerticalSplit) {
                        val intent = splitScreenIntent(context, item)
                        if (intent == null || !launchSafeIntent(context, intent)) {
                            Toast.makeText(context, "Couldn't open ${item.name} in split screen.", Toast.LENGTH_SHORT).show()
                        } else {
                            s.ui.hasStartedTyping = false
                            hideKeyboard()
                            s.viewModel.recordOpened(item)
                        }
                    }
                    DetailAction("App Info", Symbols.Outlined.Info) {
                        s.ui.hasStartedTyping = false
                        hideKeyboard()
                        openAppInfo(context, item)
                    }
                    if (!item.inPrivateSpace) {
                        DetailAction("Hide from Results", Symbols.Outlined.VisibilityOff) {
                            s.ui.takeRowAway { s.viewModel.hideApp(item.packageName) }
                        }
                    }
                }
            }
            is ContactItem -> {
                ContactAvatar(item, DETAIL_PICTURE_SIZE) { DetailSymbol(Symbols.Outlined.Person) }
                DetailTitle(item.name.ifBlank { item.phoneNumber }, listOf(item.phoneNumber, item.email).filter { it.isNotBlank() }.joinToString("\n").ifBlank { null })
                val actions = remember(item, s.contactActionTargets) {
                    ContactActions.forContact(item, s.contactActionTargets)
                }
                DetailActions {
                    DetailAction("Open Contact", Symbols.AutoMirrored.Outlined.ArrowForward, emphasized = true) {
                        s.ui.hasStartedTyping = false
                        hideKeyboard()
                        s.viewModel.recordOpened(item)
                        if (!launchSafeIntent(context, ContactActions.openIntent(item, directCall = false))) {
                            Toast.makeText(context, "Couldn't open ${item.name.ifBlank { item.phoneNumber }}.", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                if (actions.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    ContactActionChips(actions, s.settingsState.activeIconPack) {
                        s.ui.hasStartedTyping = false
                        hideKeyboard()
                        s.viewModel.recordOpened(item)
                    }
                }
                val personHub = s.personHubFor(item)
                if (personHub != null) {
                    Spacer(modifier = Modifier.height(10.dp))
                    PersonHubSection(hub = personHub, s = s, defaultExpanded = true) {
                        s.ui.hasStartedTyping = false
                        s.viewModel.recordOpened(item)
                    }
                }
            }
            is FileItem -> {
                val mediaSource = fileThumbnailSource(item.uri, item.mimeType).takeIf { s.settingsState.filesThumbnails }
                if (mediaSource != null) {
                    DetailMediaPreview(mediaSource) { DetailSymbol(Symbols.AutoMirrored.Outlined.InsertDriveFile) }
                } else {
                    DetailSymbol(Symbols.AutoMirrored.Outlined.InsertDriveFile)
                }
                val fileMeta by produceState<FileDetailMeta?>(null, item.uri, item.lastModifiedMs) {
                    value = withContext(Dispatchers.IO) { readFileDetailMeta(context, item) }
                }
                val subtitle = buildList {
                    fileLocationLabel(item).takeIf { it.isNotBlank() }?.let(::add)
                    formatFileMimeLabel(item.mimeType)?.let(::add)
                    fileMeta?.sizeBytes?.let { Formatter.formatShortFileSize(context, it) }?.let(::add)
                    val modified = fileMeta?.modifiedMs?.takeIf { it > 0L } ?: item.lastModifiedMs.takeIf { it > 0L }
                    modified?.let { DateFormat.getMediumDateFormat(context).format(Date(it)) }?.let { add("Modified $it") }
                }.joinToString(" · ")
                DetailTitle(item.name, subtitle.ifBlank { null })
                val canQuickLook = com.pixel.intelligentsearch.core.files.FileTextExtractor.isQuickLookSupported(item)
                val fileKey = ResultKeys.file(item)
                val isPinned = s.resultsUiState.shortcuts.isPinned(fileKey)
                DetailActions {
                    DetailAction("Open", Symbols.AutoMirrored.Outlined.ArrowForward, emphasized = true, onClick = open)
                    if (canQuickLook) {
                        DetailAction("Quick Look", Symbols.Outlined.Visibility) {
                            hideKeyboard()
                            s.ui.openQuickLook(item)
                        }
                    }
                    DetailAction("Share", Symbols.Outlined.Share) {
                        s.ui.hasStartedTyping = false
                        hideKeyboard()
                        s.viewModel.recordOpened(item)
                        if (!launchSafeIntent(context, shareFileIntent(item))) {
                            Toast.makeText(context, "Couldn't share ${item.name}.", Toast.LENGTH_SHORT).show()
                        }
                    }
                    DetailAction(
                        label = if (isPinned) "Unpin" else "Pin to Top",
                        icon = if (isPinned) Symbols.Filled.PushPin else Symbols.Outlined.PushPin
                    ) {
                        s.viewModel.setPinned(fileKey, item.name, !isPinned)
                    }
                }
            }
            is AndroidSettingResult -> {
                val app = item.app
                if (app != null) DetailAppIcon(app, s.settingsState.activeIconPack, otherProfile = app.isOtherProfile())
                else DetailSymbol(androidSettingIcon(item.iconType))
                DetailTitle(item.title, item.subtitle.ifBlank { null })
                DetailActions { DetailAction("Open Settings", Symbols.AutoMirrored.Outlined.ArrowForward, emphasized = true, onClick = open) }
            }
        }
        is NavTarget.WebQuery -> {
            val suggestion = target.suggestion
            // The suggestion's picture shows whatever File Search's Show Thumbnails says: that switch is for files.
            val imageUrl = suggestion?.imageUrl?.takeIf { !target.isRecent }
            val symbol = @Composable { DetailSymbol(Symbols.Outlined.Search) }
            if (imageUrl != null) ResultThumbnail(ThumbnailSource.Web(imageUrl), DETAIL_PICTURE_SIZE, fallback = symbol) else symbol()
            DetailTitle(
                suggestion?.title?.takeIf { it.isNotBlank() } ?: target.query,
                suggestion?.subtitle?.takeIf { it.isNotBlank() && !target.isRecent } ?: if (target.isRecent) "Recent Search" else null
            )
            DetailActions {
                DetailAction("Search ${s.searchProviderName}", Symbols.Outlined.Search, emphasized = true, onClick = open)
            }
        }
        is NavTarget.Correction -> {
            DetailSymbol(Symbols.Outlined.Spellcheck)
            DetailTitle(target.corrected, "Did You Mean?")
            DetailActions { DetailAction("Search for ${target.corrected}", Symbols.Outlined.Search, emphasized = true, onClick = open) }
        }
        is NavTarget.Action -> {
            DetailSymbol(directActionIcon(target.action.iconType))
            DetailTitle(target.action.title, target.action.subtitle.ifBlank { null })
            DetailActions { DetailAction(target.action.title, Symbols.AutoMirrored.Outlined.ArrowForward, emphasized = true, onClick = open) }
        }
        is NavTarget.AskAi -> {
            DetailSymbol(Symbols.Outlined.AutoAwesome)
            val ask = if (rememberAnswersOnPhone()) "Ask on This Phone" else "Ask ${target.provider.displayName}"
            DetailTitle(target.question, ask)
            DetailActions { DetailAction(ask, Symbols.AutoMirrored.Outlined.ArrowForward, emphasized = true, onClick = open) }
        }
        is NavTarget.RemoveFileTypeFilter -> {
            DetailSymbol(fileTypeIcon(target.group))
            DetailTitle("${target.group.label} Only", "Only Files of This Type Are Shown.")
            DetailActions { DetailAction("Show All Files", Symbols.Outlined.FilterListOff, emphasized = true, onClick = open) }
        }
        is NavTarget.RemoveScope -> {
            DetailSymbol(searchScopeIcon(target.scope))
            DetailTitle(target.scope.chipLabel, "Nothing Else Is Searched.")
            DetailActions { DetailAction("Search Everything", Symbols.Outlined.FilterListOff, emphasized = true, onClick = open) }
        }
        NavTarget.OpenSearchSources -> {
            DetailSymbol(Symbols.Outlined.Settings)
            DetailTitle("Search Sources", "Choose What Is Searched.")
            DetailActions { DetailAction("Open Search Sources", Symbols.AutoMirrored.Outlined.ArrowForward, emphasized = true, onClick = open) }
        }
        NavTarget.ChooseFolder -> {
            val hasFolders = com.pixel.intelligentsearch.core.data.UserGrantedFiles.folderUris(s.prefs).isNotEmpty()
            DetailSymbol(Symbols.Outlined.FolderOpen)
            DetailTitle(
                if (hasFolders) "Add Another Folder" else "Choose a Folder to Search",
                if (hasFolders) "Search a Folder You Haven't Added Yet." else "File Search Only Sees Folders You Pick."
            )
            DetailActions { DetailAction(if (hasFolders) "Add Folder" else "Choose Folder", Symbols.Outlined.FolderOpen, emphasized = true, onClick = open) }
        }
        is NavTarget.Notification -> {
            val entry = target.entry
            AppIconImage(
                rememberAppIcon(
                    entry.packageName,
                    s.settingsState.activeIconPack,
                    otherProfile = !entry.isPersonalProfile,
                    userHandle = entry.userHandle
                ),
                Modifier.size(DETAIL_PICTURE_SIZE).alpha(if (entry.isDismissed) 0.72f else 1f)
            ) {
                DetailSymbol(Symbols.Outlined.Notifications)
            }
            DetailTitle(entry.title.ifBlank { entry.appLabel }, notificationDetail(entry, System.currentTimeMillis()))
            DetailActions { DetailAction("Open", Symbols.AutoMirrored.Outlined.ArrowForward, emphasized = true, onClick = open) }
        }
        is NavTarget.NaturalAppSearch -> {
            val isAiApp = AiAssistants.forBang(target.parsed.bang) != null
            DetailSymbol(if (isAiApp) Symbols.Outlined.AutoAwesome else Symbols.Outlined.Search)
            DetailTitle(
                target.parsed.extractedQuery,
                if (isAiApp) "Ask ${target.parsed.bang.name}" else "Search in ${target.parsed.bang.name}"
            )
            DetailActions {
                DetailAction(
                    label = if (isAiApp) "Ask ${target.parsed.bang.name}" else "Search ${target.parsed.bang.name}",
                    icon = Symbols.AutoMirrored.Outlined.ArrowForward,
                    emphasized = true,
                    onClick = open
                )
            }
        }
        is NavTarget.PlayStoreSearch -> {
            DetailSymbol(Symbols.Outlined.InstallMobile)
            DetailTitle(target.query, "Search Google Play")
            DetailActions {
                DetailAction("Search Google Play", Symbols.AutoMirrored.Outlined.ArrowForward, emphasized = true, onClick = open)
            }
        }
        is NavTarget.CalendarEventTarget -> {
            val event = target.event
            val torSelected = NetworkPolicy.isTorEngine(s.settingsState.searchEngine)
            DetailSymbol(Symbols.Outlined.CalendarMonth)
            DetailTitle(event.title, calendarEventSubtitle(event, System.currentTimeMillis(), s.viewModel.is24HourClock()))
            DetailActions {
                DetailAction("Open Event", Symbols.AutoMirrored.Outlined.ArrowForward, emphasized = true, onClick = open)
                if (event.meetingUrl.isNotBlank()) {
                    DetailAction("Join Call", Symbols.Filled.Link) {
                        s.ui.hasStartedTyping = false
                        hideKeyboard()
                        openCalendarExternalUrl(context, s, event.meetingUrl)
                    }
                }
                if (CalendarSearchMatcher.hasPhysicalLocation(event.location)) {
                    val trimmedLocation = event.location.trim()
                    DetailAction("Directions", Symbols.Filled.Directions) {
                        s.ui.hasStartedTyping = false
                        hideKeyboard()
                        if (torSelected) {
                            openCalendarExternalUrl(context, s, CalendarSearchMatcher.directionsWebUrl(trimmedLocation))
                        } else {
                            val opened = launchSafeIntent(context, CalendarSearchMatcher.directionsIntent(trimmedLocation))
                            if (!opened) openCalendarExternalUrl(context, s, CalendarSearchMatcher.directionsWebUrl(trimmedLocation))
                        }
                    }
                }
            }
        }
        is NavTarget.AppShortcut -> {
            val shortcut = target.shortcut
            val otherProfile = shortcut.profileType != ProfileType.PERSONAL
            val iconPx = with(LocalDensity.current) { DETAIL_PICTURE_SIZE.roundToPx() }
            val appIcon = rememberAppIcon(
                packageName = shortcut.packageName,
                iconPack = s.settingsState.activeIconPack,
                otherProfile = otherProfile,
                sizePx = iconPx,
                userHandle = shortcut.userHandle
            )
            AppIconImage(
                appIcon,
                Modifier.size(DETAIL_PICTURE_SIZE).launchIcon(s.launchIcons, LaunchIconKeys.DETAIL)
            ) { DetailSymbol(Symbols.Filled.Bolt) }
            val subtitle = when (shortcut.profileType) {
                ProfileType.WORK -> "${shortcut.appLabel} · Work"
                ProfileType.CLONE -> "${shortcut.appLabel} · Clone"
                else -> shortcut.appLabel
            }
            DetailTitle(shortcut.displayLabel, subtitle)
            DetailActions {
                DetailAction("Open Shortcut", Symbols.AutoMirrored.Outlined.ArrowForward, emphasized = true) {
                    s.ui.highlightedKey = null
                    hideKeyboard()
                    launchAppShortcut(context, s, shortcut, LaunchSource.tap(LaunchIconKeys.DETAIL))
                }
            }
        }
        is NavTarget.Answer, is NavTarget.Glance -> Unit // shown whole in the list, or as their other forms (OverlayDetailPane)
    }
}

/** The size of the pane's picture: an app icon, a contact photo, a file preview or a suggestion's image. */
private val DETAIL_PICTURE_SIZE = 96.dp

/** Rectangular media preview size in the expanded Detail Pane for images and videos. */
private val DETAIL_MEDIA_PREVIEW_HEIGHT = 200.dp

private data class FileDetailMeta(val sizeBytes: Long?, val modifiedMs: Long?)

private fun readFileDetailMeta(context: Context, item: FileItem): FileDetailMeta? = runCatching {
    val uri = item.uri.toUri()
    var sizeBytes: Long? = null
    context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
            val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
            if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                sizeBytes = cursor.getLong(sizeIdx).takeIf { it >= 0L }
            }
        }
    }
    FileDetailMeta(sizeBytes = sizeBytes, modifiedMs = item.lastModifiedMs.takeIf { it > 0L })
}.getOrNull()

internal fun formatFileMimeLabel(mimeType: String): String? {
    val clean = mimeType.trim().lowercase(java.util.Locale.ROOT)
    if (clean.isEmpty() || clean == "*/*" || clean == "application/octet-stream") return null
    val subtype = clean.substringAfter('/', "").uppercase(java.util.Locale.ROOT)
    return when {
        clean.startsWith("image/") -> if (subtype.isNotEmpty()) "$subtype image" else "Image"
        clean.startsWith("video/") -> if (subtype.isNotEmpty()) "$subtype video" else "Video"
        clean.startsWith("audio/") -> if (subtype.isNotEmpty()) "$subtype audio" else "Audio"
        clean == "application/pdf" -> "PDF document"
        clean.startsWith("text/") -> if (subtype == "PLAIN") "Text file" else "$subtype file"
        else -> clean
    }
}

@Composable
private fun DetailMediaPreview(source: ThumbnailSource, fallback: @Composable () -> Unit) {
    val context = LocalContext.current
    val px = with(LocalDensity.current) { 360.dp.roundToPx() }.coerceAtLeast(1)
    val image by produceState<ImageBitmap?>(ResultThumbnails.peek(source, px), source.key, px) {
        if (value == null) value = ResultThumbnails.load(context, source, px)
    }
    val loaded = image
    if (loaded == null) {
        fallback()
    } else {
        Image(
            bitmap = loaded,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxWidth()
                .height(DETAIL_MEDIA_PREVIEW_HEIGHT)
                .clip(RoundedCornerShape(20.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(20.dp))
                .testTag(RESULT_THUMBNAIL_TAG)
        )
    }
}

/** The result's name and what it is, centred under its picture. */
@Composable
private fun DetailTitle(title: String, subtitle: String?) {
    Spacer(modifier = Modifier.height(16.dp))
    Text(
        text = title,
        style = MaterialTheme.typography.headlineSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
        textAlign = TextAlign.Center,
        modifier = Modifier.semantics { heading() }
    )
    if (subtitle != null) {
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}

/** A result's symbol in a matte circle, where it has no picture of its own. */
@Composable
private fun DetailSymbol(icon: ImageVector) {
    Box(
        modifier = Modifier
            .size(DETAIL_PICTURE_SIZE)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(40.dp))
    }
}

/** An app's icon at the pane's size, themed as the results draw it; another profile's copy keeps its badged icon. */
@Composable
private fun DetailAppIcon(app: AppItem, iconPack: String, otherProfile: Boolean, modifier: Modifier = Modifier) {
    val px = with(LocalDensity.current) { DETAIL_PICTURE_SIZE.roundToPx() }
    val icon = rememberAppIcon(
        app.packageName,
        iconPack,
        otherProfile,
        fallback = app.icon,
        sizePx = px,
        userHandle = app.userHandle,
        activityName = app.activityName
    )
    AppIconImage(icon, modifier.size(DETAIL_PICTURE_SIZE)) { DetailSymbol(Symbols.AutoMirrored.Outlined.ArrowForward) }
}

/** The pane's actions, flowing onto more lines at large text sizes. */
@Composable
private fun DetailActions(content: @Composable () -> Unit) {
    Spacer(modifier = Modifier.height(20.dp))
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        itemVerticalAlignment = Alignment.CenterVertically
    ) { content() }
}

/** One action, styled as the answer cards' chips; [emphasized] for the one Enter does. */
@Composable
private fun DetailAction(label: String, icon: ImageVector, emphasized: Boolean = false, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val view = androidx.compose.ui.platform.LocalView.current
    val sensoryEngine = com.pixel.intelligentsearch.core.haptics.rememberTactileSonicEngine()
    AssistChip(
        onClick = {
            sensoryEngine.click(view)
            onClick()
        },
        label = { Text(label, fontWeight = FontWeight.Medium, modifier = Modifier.padding(vertical = 6.dp)) },
        leadingIcon = { Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(16.dp)) },
        shape = ExpressiveCornerTokens.ShapeLarge,
        colors = AssistChipDefaults.assistChipColors(
            containerColor = if (emphasized) scheme.primaryContainer else scheme.surfaceContainerHighest,
            labelColor = if (emphasized) scheme.onPrimaryContainer else scheme.onSurface,
            leadingIconContentColor = if (emphasized) scheme.onPrimaryContainer else scheme.primary
        ),
        border = BorderStroke(1.dp, scheme.outlineVariant.copy(alpha = 0.35f))
    )
}

/** Shares [file] with read access to its address, through the system's share sheet. */
internal fun shareFileIntent(file: FileItem): Intent {
    val uri = file.uri.toUri()
    val send = Intent(Intent.ACTION_SEND).apply {
        type = com.pixel.intelligentsearch.core.data.FileTypes.mimeForOpening(file.name, file.mimeType)
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = android.content.ClipData.newRawUri(file.name, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    // Attach explicit ClipData on the chooser too so Android 18's removal of implicit URI grants keeps read access intact.
    return Intent.createChooser(send, file.name).apply {
        clipData = android.content.ClipData.newRawUri(file.name, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}

/** Whether this window shares the screen with another app. */
private fun isInMultiWindow(context: Context): Boolean = context.findActivity()?.isInMultiWindowMode == true

/** The calculator answer's [forms] in the pane's matte card, one row each; tapping a row copies its value. */
@Composable
private fun NumberFormsCard(forms: List<NumberForm>) {
    val context = LocalContext.current
    MatteShell(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        shape = ExpressiveCornerTokens.ShapeExtraLarge,
        containerColor = MaterialTheme.colorScheme.raisedContainer
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
            Text(
                text = "Other Forms",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp).semantics { heading() }
            )
            forms.forEach { form ->
                androidx.compose.foundation.layout.Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClickLabel = "Copy ${form.label}") {
                            com.pixel.intelligentsearch.core.ui.copyAnswerText(context, form.copyValue, form.label)
                        }
                        // A full 48dp touch target each, as the rows sit edge to edge.
                        .heightIn(min = 48.dp)
                        .padding(horizontal = 20.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = form.label,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = form.value,
                        // Figures of one width, so the digits of each form line up like a column.
                        style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.End
                    )
                    Spacer(modifier = Modifier.size(12.dp))
                    Icon(
                        imageVector = Symbols.Outlined.ContentCopy,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}
