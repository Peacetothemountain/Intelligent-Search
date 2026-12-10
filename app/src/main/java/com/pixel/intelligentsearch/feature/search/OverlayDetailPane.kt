package com.pixel.intelligentsearch.feature.search

import com.pixel.intelligentsearch.core.ui.fileTypeIcon
import com.pixel.intelligentsearch.core.theme.raisedContainer
import com.pixel.intelligentsearch.core.ui.icons.outlined.Notifications
import androidx.compose.runtime.getValue
import com.pixel.intelligentsearch.core.ui.rememberAppIcon
import com.pixel.intelligentsearch.core.ui.AppIconImage
import com.pixel.intelligentsearch.core.system.launchSafeIntent
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.verticalScroll
import com.pixel.intelligentsearch.core.ui.icons.Icons
import com.pixel.intelligentsearch.core.ui.icons.automirrored.outlined.ArrowForward
import com.pixel.intelligentsearch.core.ui.icons.automirrored.outlined.InsertDriveFile
import com.pixel.intelligentsearch.core.ui.icons.automirrored.outlined.ManageSearch
import com.pixel.intelligentsearch.core.ui.icons.outlined.AutoAwesome
import com.pixel.intelligentsearch.core.ui.icons.outlined.ContentCopy
import com.pixel.intelligentsearch.core.ui.icons.outlined.FilterListOff
import com.pixel.intelligentsearch.core.ui.icons.outlined.Info
import com.pixel.intelligentsearch.core.ui.icons.outlined.Person
import com.pixel.intelligentsearch.core.ui.icons.outlined.Search
import com.pixel.intelligentsearch.core.ui.icons.outlined.Settings
import com.pixel.intelligentsearch.core.ui.icons.outlined.Share
import com.pixel.intelligentsearch.core.ui.icons.outlined.Spellcheck
import com.pixel.intelligentsearch.core.ui.icons.outlined.VerticalSplit
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.pixel.intelligentsearch.core.data.AppItem
import com.pixel.intelligentsearch.core.data.ContactItem
import com.pixel.intelligentsearch.core.data.FileItem
import com.pixel.intelligentsearch.core.search.AndroidSettingResult
import com.pixel.intelligentsearch.core.ui.expressive.ExpressiveCornerTokens
import com.pixel.intelligentsearch.core.ui.expressive.MatteShell
import com.pixel.intelligentsearch.core.util.findActivity

/** The test tag of the detail pane beside the results on large screens. */
internal const val DETAIL_PANE_TAG = "overlay_detail_pane"

/**
 * The window widths at which the overlay shows the results beside a detail pane: Material's expanded width class
 * (840 dp and wider: an unfolded Pixel Fold or a tablet in landscape) with at least a medium height, so a phone on
 * its side, wide but short with the keyboard up, keeps its one column. Narrower windows (an unfolded foldable held
 * upright, a tablet in portrait, either half of a split screen) keep the single pane.
 */
internal fun useListDetailLayout(windowWidthDp: Float, windowHeightDp: Float): Boolean =
    windowWidthDp >= EXPANDED_WIDTH_DP && windowHeightDp >= MEDIUM_HEIGHT_DP

private const val EXPANDED_WIDTH_DP = 840f
private const val MEDIUM_HEIGHT_DP = 480f

/**
 * The result the detail pane shows: the one the keyboard highlights, else (with something typed) the top result, as
 * Enter would open it. Stops for which [shownInFull] is true are skipped: their whole card is already in the list, so
 * the pane shows the next result instead of the same card a second time.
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
 * Whether the list already shows all of [stop]: an answer's card (weather, a definition, a conversion, a live or AI
 * answer) and an At a Glance item are drawn whole in the list. A calculation is the exception while it has other forms
 * to show ([numberForms]), which its card doesn't.
 */
private fun shownInFullInList(stop: NavStop, mathHasOtherForms: Boolean): Boolean = when (stop.target) {
    is NavTarget.Answer -> !(stop.listKey == ResultListKeys.MATH && mathHasOtherForms)
    is NavTarget.Glance -> true
    else -> false
}

/**
 * The detail pane beside the results on an expanded screen, for the highlighted or top result ([detailStop]): an app
 * with its actions, a contact's card with photo and actions, a file's preview with Open and Share, a settings page, a
 * web suggestion with its picture, or an answer's card at full size. With nothing typed it says what will show here.
 * It reads the highlight itself, so moving it recomposes only this pane and the rows.
 */
@Composable
internal fun OverlayDetailPane(s: OverlayScope, modifier: Modifier = Modifier) {
    val resultsState = s.resultsUiState
    val mathResult = resultsState.mathResult.orEmpty()
    val query = resultsState.query
    val forms = remember(mathResult, query) { if (mathResult.isEmpty()) emptyList() else numberForms(mathResult, value = mathValue(query, mathResult)) }
    val stop = detailStop(s.navRows, s.ui.highlightedKey, query) { shownInFullInList(it, forms.isNotEmpty()) }
    val context = LocalContext.current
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
                // With something typed and only answers to show, the list holds all of it and the pane stays empty.
                stop == null -> if (query.isEmpty()) DetailEmpty()
                // The list already shows the answers' cards whole (shownInFullInList), so the only answer the pane
                // gets is a calculation's: what its card can't show, the number written the other ways (bases,
                // grouping, fraction), each copied with a tap.
                stop.target is NavTarget.Answer -> NumberFormsCard(forms)
                else -> DetailCard(s, stop.target)
            }
        }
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

/** What the pane says before anything is typed. */
@Composable
private fun DetailEmpty() {
    Column(
        modifier = Modifier.fillMaxWidth().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Outlined.ManageSearch,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(40.dp)
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = "Type to See the Top Result Here. Use the Arrow Keys to Move Through the Results.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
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
                DetailAppIcon(item, s.settingsState.activeIconPack, otherProfile, Modifier.launchIcon(s.launchIcons, LaunchIconKeys.DETAIL))
                DetailTitle(item.name, item.profileKindLabel())
                val configuration = LocalConfiguration.current
                val splitScreen = splitScreenOffered(isInMultiWindow(context), configuration.smallestScreenWidthDp, otherProfile)
                DetailActions {
                    // A tap, so the app grows out of the big icon above it.
                    DetailAction("Open", Icons.AutoMirrored.Outlined.ArrowForward, emphasized = true) {
                        s.ui.highlightedKey = null
                        openResult(context, s, item, LaunchSource.tap(LaunchIconKeys.DETAIL))
                    }
                    DetailAction("App Info", Icons.Outlined.Info) {
                        s.ui.hasStartedTyping = false
                        hideKeyboard()
                        openAppInfo(context, item)
                    }
                    if (splitScreen) DetailAction("Open in Split Screen", Icons.Outlined.VerticalSplit) {
                        val intent = splitScreenIntent(context, item)
                        if (intent == null || !launchSafeIntent(context, intent)) {
                            Toast.makeText(context, "Couldn't open ${item.name} in split screen.", Toast.LENGTH_SHORT).show()
                        } else {
                            s.ui.hasStartedTyping = false
                            hideKeyboard()
                            s.viewModel.recordOpened(item)
                        }
                    }
                }
            }
            is ContactItem -> {
                ContactAvatar(item, DETAIL_PICTURE_SIZE) { DetailSymbol(Icons.Outlined.Person) }
                DetailTitle(item.name.ifBlank { item.phoneNumber }, listOf(item.phoneNumber, item.email).filter { it.isNotBlank() }.joinToString("\n").ifBlank { null })
                val actions = remember(item, s.contactActionTargets) {
                    ContactActions.forContact(item, s.contactActionTargets)
                }
                DetailActions {
                    DetailAction("Open Contact", Icons.AutoMirrored.Outlined.ArrowForward, emphasized = true) {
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
            }
            is FileItem -> {
                FileResultPicture(s, item, size = DETAIL_PICTURE_SIZE) { DetailSymbol(Icons.AutoMirrored.Outlined.InsertDriveFile) }
                DetailTitle(item.name, fileLocationLabel(item))
                DetailActions {
                    DetailAction("Open", Icons.AutoMirrored.Outlined.ArrowForward, emphasized = true, onClick = open)
                    DetailAction("Share", Icons.Outlined.Share) {
                        s.ui.hasStartedTyping = false
                        hideKeyboard()
                        s.viewModel.recordOpened(item)
                        if (!launchSafeIntent(context, shareFileIntent(item))) {
                            Toast.makeText(context, "Couldn't share ${item.name}.", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
            is AndroidSettingResult -> {
                val app = item.app
                if (app != null) DetailAppIcon(app, s.settingsState.activeIconPack, otherProfile = app.isOtherProfile())
                else DetailSymbol(androidSettingIcon(item.iconType))
                DetailTitle(item.title, item.subtitle.ifBlank { null })
                DetailActions { DetailAction("Open Settings", Icons.AutoMirrored.Outlined.ArrowForward, emphasized = true, onClick = open) }
            }
        }
        is NavTarget.WebQuery -> {
            val suggestion = target.suggestion
            // The suggestion's picture shows whatever File Search's Show Thumbnails says: that switch is for files.
            val imageUrl = suggestion?.imageUrl?.takeIf { !target.isRecent }
            val symbol = @Composable { DetailSymbol(Icons.Outlined.Search) }
            if (imageUrl != null) ResultThumbnail(ThumbnailSource.Web(imageUrl), DETAIL_PICTURE_SIZE, fallback = symbol) else symbol()
            DetailTitle(
                suggestion?.title?.takeIf { it.isNotBlank() } ?: target.query,
                suggestion?.subtitle?.takeIf { it.isNotBlank() && !target.isRecent } ?: if (target.isRecent) "Recent Search" else null
            )
            DetailActions {
                DetailAction("Search ${s.searchProviderName}", Icons.Outlined.Search, emphasized = true, onClick = open)
            }
        }
        is NavTarget.Correction -> {
            DetailSymbol(Icons.Outlined.Spellcheck)
            DetailTitle(target.corrected, "Did You Mean?")
            DetailActions { DetailAction("Search for ${target.corrected}", Icons.Outlined.Search, emphasized = true, onClick = open) }
        }
        is NavTarget.Action -> {
            DetailSymbol(directActionIcon(target.action.iconType))
            DetailTitle(target.action.title, target.action.subtitle.ifBlank { null })
            DetailActions { DetailAction(target.action.title, Icons.AutoMirrored.Outlined.ArrowForward, emphasized = true, onClick = open) }
        }
        is NavTarget.AskAi -> {
            DetailSymbol(Icons.Outlined.AutoAwesome)
            DetailTitle(target.question, "Ask ${target.provider.displayName}")
            DetailActions { DetailAction("Ask ${target.provider.displayName}", Icons.AutoMirrored.Outlined.ArrowForward, emphasized = true, onClick = open) }
        }
        is NavTarget.RemoveFileTypeFilter -> {
            DetailSymbol(fileTypeIcon(target.group))
            DetailTitle("${target.group.label} Only", "Only Files of This Type Are Shown.")
            DetailActions { DetailAction("Show All Files", Icons.Outlined.FilterListOff, emphasized = true, onClick = open) }
        }
        is NavTarget.RemoveScope -> {
            DetailSymbol(searchScopeIcon(target.scope))
            DetailTitle(target.scope.chipLabel, "Nothing Else Is Searched.")
            DetailActions { DetailAction("Search Everything", Icons.Outlined.FilterListOff, emphasized = true, onClick = open) }
        }
        NavTarget.OpenSearchSources -> {
            DetailSymbol(Icons.Outlined.Settings)
            DetailTitle("Search Sources", "Choose What Is Searched.")
            DetailActions { DetailAction("Open Search Sources", Icons.AutoMirrored.Outlined.ArrowForward, emphasized = true, onClick = open) }
        }
        is NavTarget.Notification -> {
            val entry = target.entry
            AppIconImage(rememberAppIcon(entry.packageName, s.settingsState.activeIconPack), Modifier.size(DETAIL_PICTURE_SIZE)) {
                DetailSymbol(Icons.Outlined.Notifications)
            }
            DetailTitle(entry.title.ifBlank { entry.appLabel }, notificationDetail(entry, System.currentTimeMillis()))
            DetailActions { DetailAction("Open", Icons.AutoMirrored.Outlined.ArrowForward, emphasized = true, onClick = open) }
        }
        is NavTarget.Answer, is NavTarget.Glance -> Unit // shown whole in the list, or as their other forms (OverlayDetailPane)
    }
}

/** The size of the pane's picture: an app icon, a contact photo, a file preview or a suggestion's image. */
private val DETAIL_PICTURE_SIZE = 96.dp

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
    AppIconImage(icon, modifier.size(DETAIL_PICTURE_SIZE)) { DetailSymbol(Icons.AutoMirrored.Outlined.ArrowForward) }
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
    AssistChip(
        onClick = onClick,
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
        type = file.mimeType.ifBlank { "*/*" }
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
                            val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
                            clipboard?.setPrimaryClip(android.content.ClipData.newPlainText(form.label, form.copyValue))
                            // Android 13 and up confirm a copy themselves.
                            if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU) {
                                android.widget.Toast.makeText(context, "${form.label} copied", android.widget.Toast.LENGTH_SHORT).show()
                            }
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
                        imageVector = Icons.Outlined.ContentCopy,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}
