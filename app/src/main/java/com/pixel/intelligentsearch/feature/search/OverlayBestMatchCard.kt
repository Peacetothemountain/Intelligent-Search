package com.pixel.intelligentsearch.feature.search

import com.pixel.intelligentsearch.core.ui.rememberAppIcon
import com.pixel.intelligentsearch.core.theme.raisedContainer
import com.pixel.intelligentsearch.core.ui.AppIconImage
import com.pixel.intelligentsearch.core.system.launchSafeIntent
import androidx.core.net.toUri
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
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
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .keyboardHighlight(s, ResultListKeys.BEST_MATCH, RoundedCornerShape(24.dp)),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.raisedContainer
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            // Compact header: show the Enter cue only when a hardware keyboard is attached (never on touch-only phones),
            // and keep it out of TalkBack so screen readers don't announce verbose keyboard boilerplate.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .background(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(8.dp)
                        )
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Icon(
                        imageVector = Symbols.Filled.AutoAwesome,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(12.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "BEST MATCH",
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        fontSize = 10.5.sp,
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
                            .padding(horizontal = 8.dp, vertical = 3.dp)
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

            Spacer(modifier = Modifier.height(8.dp))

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
                            BestMatchActionPill(
                                label = if (isDirectCall) "Call" else "Open",
                                icon = if (isDirectCall) Symbols.Filled.Call else Symbols.AutoMirrored.Filled.ArrowForward
                            )
                        }
                    }
                    val contactActions = remember(match, s.contactActionTargets) {
                        ContactActions.forContact(match, s.contactActionTargets)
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
                                        fontSize = 19.sp,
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
                                BestMatchActionPill(label = "Open", icon = Symbols.AutoMirrored.Filled.ArrowForward)
                            }
                        }
                        if (match.actions.isNotEmpty() && !otherProfile) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                match.actions.forEach { action ->
                                    AssistChip(
                                        onClick = {
                                            val intent = Intent(action.action)
                                            if (action.dataUri != null) intent.data = action.dataUri.toUri()
                                            intent.setPackage(match.packageName)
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
                is FileItem -> ResultMenuBox(s, ResultMenuTarget.File(match)) { openMenu ->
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
                            Text(
                                fileLocationLabel(match),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 12.sp,
                                fontFamily = GoogleSansFlex,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        BestMatchActionPill(label = "Open", icon = Symbols.AutoMirrored.Filled.ArrowForward)
                    }
                }
            }
        }
    }
}

@Composable
private fun BestMatchActionPill(label: String, icon: ImageVector) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier
            .clearAndSetSemantics {}
            .background(
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f),
                shape = RoundedCornerShape(14.dp)
            )
            .padding(horizontal = 10.dp, vertical = 5.dp)
    ) {
        Text(
            text = label,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = GoogleSansFlex
        )
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.size(15.dp)
        )
    }
}
