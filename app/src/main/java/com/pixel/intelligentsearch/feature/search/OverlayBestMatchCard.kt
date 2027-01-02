package com.pixel.intelligentsearch.feature.search

import com.pixel.intelligentsearch.core.bangs.AiAssistants
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.rememberSetting
import com.pixel.intelligentsearch.core.ui.rememberAppIcon
import com.pixel.intelligentsearch.core.theme.raisedContainer
import com.pixel.intelligentsearch.core.ui.AppIconImage
import com.pixel.intelligentsearch.core.system.launchSafeIntent
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pixel.intelligentsearch.feature.settings.bouncyClickable
import com.pixel.intelligentsearch.core.data.FileItem
import com.pixel.intelligentsearch.core.data.ContactItem
import com.pixel.intelligentsearch.core.data.AppItem
import android.content.Intent
import android.content.res.Configuration
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pixel.intelligentsearch.core.theme.GoogleSansFlex
import com.pixel.intelligentsearch.core.search.ResultKeys

/** Action verb matching what tapping or pressing Enter on [bestMatch] actually does. */
internal fun bestMatchActionLabel(bestMatch: Any, contactDirectCall: Boolean): String = when {
    bestMatch is ContactItem && contactDirectCall && bestMatch.phoneNumber.isNotBlank() -> "Call"
    else -> "Open"
}

/** The Best Match card at the top of the results: the most likely app, contact or file, with its quick actions. */
@Composable
internal fun OverlayBestMatchCard(s: OverlayScope, bestMatch: Any) {
    val settingsState = s.settingsState
    val performAppLaunch = s.performAppLaunch
    val launchIcons = s.launchIcons
    var hasStartedTyping by s.ui::hasStartedTyping
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val hasHardwareKeyboard = configuration.keyboard != Configuration.KEYBOARD_NOKEYS
    val actionLabel = bestMatchActionLabel(bestMatch, settingsState.contactDirectCall)
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val place = remember { ResultPlace() }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .then(place.modifier)
            .keyboardHighlight(s, ResultListKeys.BEST_MATCH, RoundedCornerShape(24.dp)),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.raisedContainer
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.20f))
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            // Compact header: show the Enter cue only when a hardware keyboard is attached (never on touch-only phones),
            // and keep it out of TalkBack so screen readers don't announce verbose keyboard boilerplate.
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(6.dp),
                itemVerticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .background(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(8.dp)
                        )
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Icon(
                        imageVector = Symbols.Filled.AutoAwesome,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(13.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "BEST MATCH",
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = GoogleSansFlex,
                        letterSpacing = 0.5.sp
                    )
                }

                if (hasHardwareKeyboard) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clearAndSetSemantics {}
                            .background(
                                color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.70f),
                                shape = RoundedCornerShape(8.dp)
                            )
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = "↵ $actionLabel",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            fontFamily = GoogleSansFlex
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            when (val match = bestMatch) {
                is ContactItem -> Column {
                    ResultMenuBox(s, if (ResultKeys.contact(match) != null) ResultMenuTarget.Contact(match) else null) { openMenu ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .moreOptions(openMenu)
                                .bouncyClickable(onLongClick = openMenu) {
                                    hasStartedTyping = false
                                    focusManager.clearFocus(force = true)
                                    keyboardController?.hide()
                                    s.viewModel.recordOpened(match)
                                    ContactActions.open(context, match, settingsState.contactDirectCall)
                                }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            ContactAvatar(match, 48.dp) {
                                Box(
                                    modifier = Modifier
                                        .size(48.dp)
                                        .background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Symbols.Filled.Person,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.size(24.dp)
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    match.name,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    fontFamily = GoogleSansFlex,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    match.detail,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 13.sp,
                                    fontFamily = GoogleSansFlex,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            // A contact with only an email address opens its card, Direct Call or not.
                            val isDirectCall = settingsState.contactDirectCall && match.phoneNumber.isNotBlank()
                            Icon(
                                imageVector = if (isDirectCall) Symbols.Filled.Call else Symbols.AutoMirrored.Filled.ArrowForward,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    val contactActions = remember(match, s.contactActionTargets) {
                        ContactActions.forContact(match, s.contactActionTargets)
                    }
                    val personHub = s.personHubFor(match)
                    if (personHub != null) {
                        Spacer(modifier = Modifier.height(6.dp))
                        PersonHubSection(hub = personHub, s = s, defaultExpanded = false) {
                            hasStartedTyping = false
                            s.viewModel.recordOpened(match)
                        }
                    }
                    if (contactActions.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        ContactActionChips(contactActions, settingsState.activeIconPack) {
                            hasStartedTyping = false
                            focusManager.clearFocus(force = true)
                            keyboardController?.hide()
                            s.viewModel.recordOpened(match)
                        }
                    }
                }
                is AppItem -> {
                    // Another profile's copy keeps its own (badged) icon and has no quick actions: those would open
                    // the personal app, putting the event or alarm in the wrong profile.
                    val otherProfile = match.isOtherProfile()
                    val shortcutsRev by s.viewModel.shortcutsRevision.collectAsStateWithLifecycle()
                    val quickShortcutsEnabled by rememberSetting(SettingsManager.SEARCH_QUICK_SHORTCUTS)
                    val searchTrigger = remember(
                        match.packageName,
                        otherProfile,
                        quickShortcutsEnabled,
                        settingsState.searchWeb,
                        settingsState.searchEngine,
                        settingsState.disabledWebShortcuts,
                        settingsState.customBangsJson,
                        settingsState.hiddenApps
                    ) {
                        if (otherProfile || !quickShortcutsEnabled) null
                        else s.viewModel.naturalSearchTriggerFor(match.packageName)
                    }
                    val realShortcuts = remember(
                        match.packageName,
                        otherProfile,
                        shortcutsRev,
                        searchTrigger,
                        settingsState.searchApps,
                        settingsState.hiddenApps
                    ) {
                        if (otherProfile) emptyList()
                        else s.viewModel.shortcutsForPackage(match.packageName)
                            .filter { it.isSystemShortcut }
                            .let { list ->
                                if (searchTrigger != null) list.filterNot { it.displayLabel.equals("Search", ignoreCase = true) }
                                else list
                            }
                            .take(4)
                    }
                    val iconPx = with(LocalDensity.current) { 52.dp.roundToPx() }
                    val appIcon = rememberAppIcon(
                        match.packageName,
                        settingsState.activeIconPack,
                        otherProfile,
                        fallback = match.icon,
                        sizePx = iconPx,
                        userHandle = match.userHandle,
                        activityName = match.activityName
                    )

                    Column {
                        ResultMenuBox(s, ResultMenuTarget.App(match)) { openMenu ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .moreOptions(openMenu)
                                    .bouncyClickable(onLongClick = openMenu) { performAppLaunch(match, LaunchSource.tap(LaunchIconKeys.BEST_MATCH)) }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                AppIconImage(appIcon, Modifier.size(52.dp).launchIcon(launchIcons, LaunchIconKeys.BEST_MATCH))
                                Spacer(modifier = Modifier.width(14.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        match.name,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        fontSize = 20.sp,
                                        fontFamily = GoogleSansFlex,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        match.profileKindLabel(),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontSize = 13.sp,
                                        fontFamily = GoogleSansFlex
                                    )
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                Icon(
                                    imageVector = Symbols.AutoMirrored.Filled.ArrowForward,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        val hasChips = !otherProfile && (searchTrigger != null || realShortcuts.isNotEmpty() || match.actions.isNotEmpty())
                        if (hasChips) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (searchTrigger != null) {
                                    val isAiApp = AiAssistants.forPackage(match.packageName) != null
                                    AssistChip(
                                        onClick = {
                                            val prefix = "$searchTrigger "
                                            hasStartedTyping = true
                                            s.ui.isKeyboardDismissedByUser = false
                                            s.ui.textFieldValue = TextFieldValue(prefix, TextRange(prefix.length))
                                            s.viewModel.selectNaturalSearchChip(prefix)
                                            runCatching { s.focusRequester.requestFocus() }
                                            keyboardController?.show()
                                        },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = if (isAiApp) Symbols.Filled.AutoAwesome else Symbols.Filled.Search,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        },
                                        label = {
                                            Text(
                                                text = if (isAiApp) "Ask ${match.name}" else "Search in ${match.name}",
                                                fontFamily = GoogleSansFlex,
                                                fontWeight = FontWeight.Medium
                                            )
                                        },
                                        colors = AssistChipDefaults.assistChipColors(
                                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                            labelColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                            leadingIconContentColor = MaterialTheme.colorScheme.onSecondaryContainer
                                        ),
                                        border = null,
                                        shape = RoundedCornerShape(16.dp)
                                    )
                                }
                                if (realShortcuts.isNotEmpty()) {
                                    realShortcuts.forEach { shortcut ->
                                        AssistChip(
                                            onClick = {
                                                launchAppShortcut(context, s, shortcut, LaunchSource.tap(LaunchIconKeys.BEST_MATCH))
                                            },
                                            label = {
                                                Text(
                                                    shortcut.displayLabel,
                                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                    fontFamily = GoogleSansFlex,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            },
                                            colors = AssistChipDefaults.assistChipColors(
                                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                                labelColor = MaterialTheme.colorScheme.onPrimaryContainer
                                            ),
                                            border = null,
                                            shape = RoundedCornerShape(16.dp)
                                        )
                                    }
                                } else {
                                    val fallbackActions = if (searchTrigger != null) {
                                        match.actions.filterNot {
                                            it.action == Intent.ACTION_SEARCH || it.title.equals("Search", ignoreCase = true)
                                        }
                                    } else {
                                        match.actions
                                    }
                                    fallbackActions.forEach { action ->
                                        AssistChip(
                                            onClick = {
                                                val intent = action.toIntent(match.packageName)
                                                // Grows out of the app's icon, as the app itself does.
                                                s.openApp(match.packageName, null, null, LaunchSource.tap(LaunchIconKeys.BEST_MATCH)) { launch ->
                                                    intent.sourceBounds = launch.sourceBounds
                                                    intent.addFlags(launch.intentFlags)
                                                    launchSafeIntent(context, intent, launch.options) || run {
                                                        intent.setPackage(null)
                                                        launchSafeIntent(context, intent, launch.options)
                                                    }
                                                }
                                            },
                                            label = { Text(action.title, color = MaterialTheme.colorScheme.onPrimaryContainer, fontFamily = GoogleSansFlex) },
                                            colors = AssistChipDefaults.assistChipColors(containerColor = MaterialTheme.colorScheme.primaryContainer, labelColor = MaterialTheme.colorScheme.onPrimaryContainer),
                                            border = null,
                                            shape = RoundedCornerShape(16.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                is FileItem -> ResultMenuBox(s, ResultMenuTarget.File(match)) { openMenu ->
                    val canQuickLook = com.pixel.intelligentsearch.core.files.FileTextExtractor.isQuickLookSupported(match)
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .moreOptions(openMenu)
                                .bouncyClickable(onLongClick = openMenu) {
                                    hasStartedTyping = false
                                    focusManager.clearFocus(force = true)
                                    keyboardController?.hide()
                                    s.viewModel.recordOpened(match)
                                    openFileResult(context, s.prefs, match)
                                }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            FileResultPicture(s, match, size = 48.dp) {
                                Box(
                                    modifier = Modifier
                                        .size(48.dp)
                                        .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(16.dp)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Symbols.AutoMirrored.Filled.InsertDriveFile,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    match.name,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontSize = 16.sp,
                                    fontFamily = GoogleSansFlex,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val locLabel = buildString {
                                    append(fileLocationLabel(match))
                                    if (match.matchedPage > 0 && com.pixel.intelligentsearch.core.files.FileTextExtractor.isPdfFile(match)) {
                                        append(" · Page ${match.matchedPage}")
                                    }
                                }
                                Text(
                                    locLabel,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 12.sp,
                                    fontFamily = GoogleSansFlex,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (canQuickLook) {
                                com.pixel.intelligentsearch.feature.settings.IconButton(
                                    onClick = {
                                        focusManager.clearFocus(force = true)
                                        keyboardController?.hide()
                                        s.ui.openQuickLook(match, place)
                                    }
                                ) {
                                    Icon(
                                        imageVector = Symbols.Outlined.Visibility,
                                        contentDescription = "Quick Look ${match.name}",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            } else {
                                Spacer(modifier = Modifier.width(8.dp))
                                Icon(
                                    imageVector = Symbols.AutoMirrored.Filled.ArrowForward,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        val snippet = match.contentSnippet
                        if (!snippet.isNullOrBlank()) {
                            val scheme = MaterialTheme.colorScheme
                            val styledSnippet = remember(snippet, scheme.primaryContainer, scheme.onPrimaryContainer) {
                                formatFtsSnippet(snippet, scheme.primaryContainer, scheme.onPrimaryContainer)
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 6.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(scheme.surfaceContainerLow)
                                    .then(
                                        if (canQuickLook) {
                                            Modifier.bouncyClickable(shape = RoundedCornerShape(12.dp)) {
                                                focusManager.clearFocus(force = true)
                                                keyboardController?.hide()
                                                s.ui.openQuickLook(match, place)
                                            }
                                        } else Modifier
                                    )
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = styledSnippet,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = scheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
