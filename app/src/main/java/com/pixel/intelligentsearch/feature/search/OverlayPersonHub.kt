package com.pixel.intelligentsearch.feature.search

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.pixel.intelligentsearch.core.data.ContactItem
import com.pixel.intelligentsearch.core.glance.IndexedNotification
import com.pixel.intelligentsearch.core.search.CalendarSearchMatcher
import com.pixel.intelligentsearch.core.search.PersonHub
import com.pixel.intelligentsearch.core.search.PersonHubResolver
import com.pixel.intelligentsearch.core.search.PersonLiveBadge
import com.pixel.intelligentsearch.core.security.NetworkPolicy
import com.pixel.intelligentsearch.core.system.launchSafeIntent
import com.pixel.intelligentsearch.core.system.openPendingOrApp
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import com.pixel.intelligentsearch.core.util.Durations
import com.pixel.intelligentsearch.di.appEntryPoint
import com.pixel.intelligentsearch.feature.settings.bouncyClickable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/*
 * Unified Local Person Hub UI by NG Designs.
 *
 * Hoists one off-Main batch resolution per overlay screen (zero per-row Binder IPC, zero per-row
 * collectors, zero recompositions on ongoing progress notifications) and surfaces a single live
 * status badge ("In 18m · Design Review" or "2 unread · WhatsApp") with a 1-tap primary action
 * (Join Call / inline Reply) and an expandable Material 3 Expressive drawer.
 */

private const val PERSON_HUB_NOW_BUCKET_MS = 30_000L

/**
 * Resolves [PersonHub]s once for every currently displayed [contacts] on [Dispatchers.Default],
 * sharing the already-checked [notificationAccessGranted] flag and ignoring ongoing/progress ticks
 * so Contact rows stay O(1) during scrolling and keystrokes.
 */
@Composable
internal fun rememberHoistedPersonHubs(
    contacts: List<ContactItem>,
    viewModel: SearchViewModel,
    hiddenApps: Set<String>,
    searchFiles: Boolean,
    notificationAccessGranted: Boolean
): Map<String, PersonHub> {
    if (contacts.isEmpty()) return emptyMap()
    val context = LocalContext.current
    val notifIndex = remember(context) { context.appEntryPoint.notificationIndex() }
    val corpusRevision by viewModel.personHubCorpusRevision.collectAsStateWithLifecycle()

    // Filter out ongoing/progress/dismissed/hidden/non-communication notifications BEFORE Compose collection so
    // download progress bars, chronometer ticks, or calendar reminders never trigger Contact-row recompositions.
    val eligibleNotifsFlow = remember(notifIndex, notificationAccessGranted, hiddenApps) {
        notifIndex.entries
            .map { entries ->
                if (!notificationAccessGranted || entries.isEmpty()) emptyList()
                else entries.filter { PersonHubResolver.isEligibleNotification(it, hiddenApps) }
            }
            .distinctUntilChanged()
    }
    val eligibleNotifs by eligibleNotifsFlow.collectAsStateWithLifecycle(initialValue = emptyList())

    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val nowBucket by produceState(
        initialValue = (System.currentTimeMillis() / PERSON_HUB_NOW_BUCKET_MS) * PERSON_HUB_NOW_BUCKET_MS,
        lifecycle
    ) {
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            value = (System.currentTimeMillis() / PERSON_HUB_NOW_BUCKET_MS) * PERSON_HUB_NOW_BUCKET_MS
            while (true) {
                delay(PERSON_HUB_NOW_BUCKET_MS)
                value = (System.currentTimeMillis() / PERSON_HUB_NOW_BUCKET_MS) * PERSON_HUB_NOW_BUCKET_MS
            }
        }
    }

    val hubs by produceState<Map<String, PersonHub>>(
        initialValue = emptyMap(),
        contacts,
        eligibleNotifs,
        hiddenApps,
        searchFiles,
        corpusRevision,
        nowBucket
    ) {
        value = withContext(Dispatchers.Default) {
            viewModel.resolvePersonHubsBatch(
                contacts = contacts,
                activeNotifications = eligibleNotifs,
                nowMs = nowBucket
            )
        }
    }
    return hubs
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PersonHubSection(
    hub: PersonHub,
    s: OverlayScope,
    defaultExpanded: Boolean = false,
    modifier: Modifier = Modifier,
    onLaunched: () -> Unit = {}
) {
    if (!hub.hasSignals) return
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val locale = LocalConfiguration.current.locales[0]
    val is24 = remember(s.viewModel) { s.viewModel.is24HourClock() }
    val needsLiveClock = hub.nextEvent != null || hub.unreadNotifications.isNotEmpty()
    val sectionLifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val nowBucket by produceState(
        initialValue = (System.currentTimeMillis() / PERSON_HUB_NOW_BUCKET_MS) * PERSON_HUB_NOW_BUCKET_MS,
        needsLiveClock,
        sectionLifecycle
    ) {
        if (!needsLiveClock) return@produceState
        sectionLifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            value = (System.currentTimeMillis() / PERSON_HUB_NOW_BUCKET_MS) * PERSON_HUB_NOW_BUCKET_MS
            while (true) {
                delay(PERSON_HUB_NOW_BUCKET_MS)
                value = (System.currentTimeMillis() / PERSON_HUB_NOW_BUCKET_MS) * PERSON_HUB_NOW_BUCKET_MS
            }
        }
    }
    val badge = remember(hub, nowBucket, is24, locale) { hub.liveBadge(nowBucket, is24, locale) }
    val allowExternalUrls = !NetworkPolicy.isTorEngine(s.settingsState.searchEngine)
    val contactKey = remember(hub.contact) { PersonHubResolver.contactKey(hub.contact) }

    var expanded by remember(contactKey, defaultExpanded) { mutableStateOf(defaultExpanded) }
    var replyTriggerTick by remember(contactKey) { mutableIntStateOf(0) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize(),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (badge != null) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                itemVerticalAlignment = Alignment.CenterVertically
            ) {
                val expandActionLabel = if (expanded) "Hide ${hub.contact.name} details" else "Show ${hub.contact.name} details"
                Box(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .bouncyClickable(shape = RoundedCornerShape(14.dp), role = Role.Button) {
                            expanded = !expanded
                        }
                        .semantics {
                            stateDescription = if (expanded) "Expanded" else "Collapsed"
                            onClick(label = expandActionLabel, action = null)
                        },
                    contentAlignment = Alignment.CenterStart
                ) {
                    Row(
                        modifier = Modifier
                            .heightIn(min = 32.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(scheme.secondaryContainer.copy(alpha = 0.78f))
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        val badgeIcon = when (badge.primaryActionKind) {
                            PersonLiveBadge.PrimaryActionKind.JOIN_CALL,
                            PersonLiveBadge.PrimaryActionKind.OPEN_EVENT -> Symbols.Filled.Event
                            PersonLiveBadge.PrimaryActionKind.REPLY -> Symbols.AutoMirrored.Filled.Message
                            PersonLiveBadge.PrimaryActionKind.NONE ->
                                if (hub.unreadNotifications.isNotEmpty()) Symbols.Outlined.Notifications
                                else Symbols.AutoMirrored.Outlined.InsertDriveFile
                        }
                        Icon(
                            imageVector = badgeIcon,
                            contentDescription = null,
                            tint = scheme.onSecondaryContainer,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = badge.text,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            color = scheme.onSecondaryContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Icon(
                            imageVector = if (expanded) Symbols.Filled.ExpandLess else Symbols.Filled.ExpandMore,
                            contentDescription = null,
                            tint = scheme.onSecondaryContainer.copy(alpha = 0.75f),
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }

                // 1-tap primary contextual chip right beside the live status pill (Join Call or inline Reply)
                if (badge.primaryActionKind == PersonLiveBadge.PrimaryActionKind.JOIN_CALL &&
                    hub.meetingUrl != null &&
                    allowExternalUrls
                ) {
                    val eventTitle = hub.nextEvent?.title?.takeIf { it.isNotBlank() } ?: hub.contact.name
                    Box(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .bouncyClickable(shape = RoundedCornerShape(14.dp), role = Role.Button) {
                                focusManager.clearFocus(force = true)
                                keyboardController?.hide()
                                onLaunched()
                                openCalendarExternalUrl(context, s, hub.meetingUrl)
                            }
                            .semantics { contentDescription = "Join call for $eventTitle" },
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            modifier = Modifier
                                .heightIn(min = 32.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(scheme.primaryContainer)
                                .clearAndSetSemantics {}
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Symbols.AutoMirrored.Outlined.OpenInNew,
                                contentDescription = null,
                                tint = scheme.onPrimaryContainer,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = "Join Call",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = scheme.onPrimaryContainer,
                                maxLines = 1
                            )
                        }
                    }
                } else if (badge.primaryActionKind == PersonLiveBadge.PrimaryActionKind.REPLY &&
                    hub.unreadNotifications.firstOrNull()?.replyAction != null
                ) {
                    Box(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .bouncyClickable(shape = RoundedCornerShape(14.dp), role = Role.Button) {
                                expanded = true
                                replyTriggerTick++
                            }
                            .semantics { contentDescription = "Reply to ${hub.contact.name}" },
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            modifier = Modifier
                                .heightIn(min = 32.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(scheme.primaryContainer)
                                .clearAndSetSemantics {}
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Symbols.AutoMirrored.Filled.Message,
                                contentDescription = null,
                                tint = scheme.onPrimaryContainer,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = "Reply",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = scheme.onPrimaryContainer,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }

        AnimatedVisibility(visible = expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(scheme.surfaceContainerHigh.copy(alpha = 0.72f))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // 1. Live messages with inline Quick-Reply & triage
                hub.unreadNotifications.forEachIndexed { idx, entry ->
                    androidx.compose.runtime.key(entry.key) {
                        PersonHubNotificationItem(
                            entry = entry,
                            nowMs = nowBucket,
                            replyTriggerTick = if (idx == 0) replyTriggerTick else 0,
                            onReplyTriggerConsumed = if (idx == 0) ({ replyTriggerTick = 0 }) else ({}),
                            onOpen = {
                                focusManager.clearFocus(force = true)
                                keyboardController?.hide()
                                onLaunched()
                                openPendingOrApp(context, entry.contentIntent, entry.packageName, userHandle = entry.userHandle)
                            },
                            onOpenedExternal = onLaunched
                        )
                    }
                }

                // 2. Next shared calendar event (UTC-safe all-day decoding matching liveBadge)
                hub.nextEvent?.let { event ->
                    val zone = ZoneId.systemDefault()
                    val timedFmt = remember(is24, locale) {
                        DateTimeFormatter.ofPattern(if (is24) "EEE, MMM d · HH:mm" else "EEE, MMM d · h:mm a", locale)
                    }
                    val allDayFmt = remember(locale) {
                        DateTimeFormatter.ofPattern("EEE, MMM d", locale)
                    }
                    val effBegin = remember(event, zone) {
                        CalendarSearchMatcher.effectiveBeginMillis(event, zone)
                    }
                    val whenLabel = if (event.allDay) {
                        "${Instant.ofEpochMilli(effBegin).atZone(zone).format(allDayFmt)} · All day"
                    } else {
                        Instant.ofEpochMilli(effBegin).atZone(zone).format(timedFmt)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(scheme.surfaceContainerLowest.copy(alpha = 0.75f))
                            .bouncyClickable(shape = RoundedCornerShape(12.dp)) {
                                focusManager.clearFocus(force = true)
                                keyboardController?.hide()
                                onLaunched()
                                launchSafeIntent(context, CalendarSearchMatcher.openEventIntent(event))
                            }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Symbols.Filled.Event,
                            contentDescription = null,
                            tint = scheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = event.title,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = scheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = whenLabel,
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                // 3. Shared / matching files
                hub.relatedFiles.forEach { file ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(scheme.surfaceContainerLowest.copy(alpha = 0.75f))
                            .bouncyClickable(shape = RoundedCornerShape(12.dp)) {
                                focusManager.clearFocus(force = true)
                                keyboardController?.hide()
                                onLaunched()
                                openFileResult(context, s.prefs, file)
                            }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Symbols.AutoMirrored.Outlined.InsertDriveFile,
                            contentDescription = null,
                            tint = scheme.secondary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = file.name,
                            style = MaterialTheme.typography.bodyMedium,
                            color = scheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PersonHubNotificationItem(
    entry: IndexedNotification,
    nowMs: Long,
    replyTriggerTick: Int,
    onReplyTriggerConsumed: () -> Unit,
    onOpen: () -> Unit,
    onOpenedExternal: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(scheme.surfaceContainerLowest.copy(alpha = 0.75f))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .bouncyClickable(shape = RoundedCornerShape(8.dp), onClick = onOpen),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Symbols.AutoMirrored.Filled.Message,
                contentDescription = null,
                tint = scheme.primary,
                modifier = Modifier.size(16.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${entry.appLabel} · ${Durations.ago(nowMs - entry.postedAt)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1
                )
                Text(
                    text = entry.newest.ifBlank { entry.text },
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (entry.replyAction != null || entry.triageActions.isNotEmpty()) {
            NotificationInlineTriageRow(
                entry = entry,
                allowDismiss = false,
                replyTriggerTick = replyTriggerTick,
                onReplyTriggerConsumed = onReplyTriggerConsumed,
                onOpenedExternal = onOpenedExternal
            )
        }
    }
}
