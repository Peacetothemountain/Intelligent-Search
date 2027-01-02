package com.pixel.intelligentsearch.feature.search

import com.pixel.intelligentsearch.core.util.isRobolectricTest
import kotlinx.coroutines.flow.first
import com.pixel.intelligentsearch.core.util.Durations
import androidx.compose.runtime.getValue
import com.pixel.intelligentsearch.core.ui.rememberAppIcon
import com.pixel.intelligentsearch.core.ui.AppIconImage
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.maxLengthTrim
import androidx.compose.foundation.text.input.rememberTextFieldState
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.pixel.intelligentsearch.core.glance.IndexedNotification
import com.pixel.intelligentsearch.core.glance.NotificationAccess
import com.pixel.intelligentsearch.core.glance.NotificationIndex
import com.pixel.intelligentsearch.core.glance.NotificationTriage
import com.pixel.intelligentsearch.core.system.openPendingOrApp
import com.pixel.intelligentsearch.core.theme.GoogleSansFlex
import com.pixel.intelligentsearch.core.theme.raisedContainer
import com.pixel.intelligentsearch.di.appEntryPoint
import com.pixel.intelligentsearch.feature.settings.bouncyClickable
import com.pixel.intelligentsearch.feature.settings.expressiveRowClickable
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext

/**
 * Whether Android grants this app notification access, refreshed off the main thread each time the screen resumes
 * (the user grants and takes it back on Android's own Notification Access screen).
 */
@Composable
internal fun rememberNotificationAccessGranted(): Boolean {
    val context = LocalContext.current
    val appContext = remember(context) { context.applicationContext ?: context }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    if (isRobolectricTest) {
        var granted by remember(appContext) { mutableStateOf(NotificationAccess.isGranted(appContext)) }
        DisposableEffect(lifecycle, appContext) {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) granted = NotificationAccess.isGranted(appContext)
            }
            lifecycle.addObserver(observer)
            onDispose { lifecycle.removeObserver(observer) }
        }
        return granted
    }
    return produceState(initialValue = NotificationAccess.lastKnownGranted ?: false, appContext, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            value = withContext(Dispatchers.IO) { NotificationAccess.isGranted(appContext) }
        }
    }.value
}

/**
 * The notifications matching [query] while notification access is granted, searched off the main thread; each
 * keystroke cancels the search for the one before. Opening the search first forgets everything read if notification
 * access has been revoked since.
 */
@Composable
internal fun rememberNotificationHits(
    query: String,
    hiddenApps: Set<String>,
    notificationAccessGranted: Boolean = rememberNotificationAccessGranted(),
    recallDismissed: Boolean = com.pixel.intelligentsearch.core.data.SettingsManager.RECALL_DISMISSED_NOTIFICATIONS.default
): List<IndexedNotification> {
    val context = LocalContext.current
    val index = remember(context) { context.appEntryPoint.notificationIndex() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // Re-sync on every ON_RESUME (as well as setting changes) so newly OS App-Locked, hidden, or
    // expired dismissed notifications are purged the moment the user returns from Android Settings.
    val syncReady = remember(index, lifecycle, notificationAccessGranted, hiddenApps, recallDismissed) {
        kotlinx.coroutines.flow.MutableStateFlow(false)
    }
    LaunchedEffect(index, lifecycle, notificationAccessGranted, hiddenApps, recallDismissed) {
        if (isRobolectricTest) {
            withContext(Dispatchers.Default) { NotificationAccess.syncIndex(context.applicationContext, index) }
            syncReady.value = true
        } else {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                syncReady.value = false
                try {
                    withContext(Dispatchers.Default) { NotificationAccess.syncIndex(context.applicationContext, index) }
                    syncReady.value = true
                    kotlinx.coroutines.awaitCancellation()
                } finally {
                    syncReady.value = false
                }
            }
        }
    }
    // Only subscribe to live notification arrivals while notification search is active and a query is typed,
    // so incoming notifications never recompose SearchOverlayScreen when the overlay sits idle.
    val active = notificationAccessGranted && query.isNotBlank()
    return produceState(emptyList(), query, index, active, hiddenApps, recallDismissed, syncReady) {
        if (!active) {
            value = emptyList()
            return@produceState
        }
        syncReady.first { it }
        combine(index.entries, index.dismissed) { activeEntries, dismissedEntries ->
            activeEntries to dismissedEntries
        }.collect { (activeEntries, dismissedEntries) ->
            value = withContext(Dispatchers.Default) {
                NotificationIndex.searchWithDismissed(
                    entries = activeEntries.filterNot { it.packageName in hiddenApps },
                    dismissed = dismissedEntries.filterNot { it.packageName in hiddenApps },
                    query = query,
                    includeDismissed = recallDismissed
                )
            }
        }
    }.value
}

/** Bucket size for notification row timestamps (Durations.ago has 1-minute precision, so 15 s keeps rows skippable). */
private const val NOTIFICATION_NOW_BUCKET_MS = 15_000L

/** The Notifications section of a search's results in a segmented expressive card group. [onOpened] runs as a result opens. */
internal fun LazyListScope.notificationResultItems(
    hits: List<IndexedNotification>,
    iconPack: String?,
    highlight: @Composable @androidx.compose.ui.UiComposable (IndexedNotification, Shape) -> Modifier,
    trailingContent: (@Composable @androidx.compose.ui.UiComposable (IndexedNotification) -> Unit)? = null,
    onClearDismissed: (() -> Unit)? = null,
    onOpened: () -> Unit
) {
    if (hits.isEmpty()) return
    val nowBucket = (System.currentTimeMillis() / NOTIFICATION_NOW_BUCKET_MS) * NOTIFICATION_NOW_BUCKET_MS
    val distinctHits = if (hits.size <= 1) hits else hits.distinctBy { it.key }
    val hasDismissed = distinctHits.any { it.isDismissed }
    val count = distinctHits.size
    resultRow(key = "notifications_header", contentType = "recent_label") {
        NotificationsHeader(showClearDismissed = hasDismissed && onClearDismissed != null, onClearDismissed = onClearDismissed)
    }
    distinctHits.forEachIndexed { index, entry ->
        resultRow(key = "notification_${entry.key}", contentType = "notification") {
            val shape = segmentedCardShape(index, count)
            NotificationResultRow(
                entry,
                now = nowBucket,
                iconPack = iconPack,
                onOpened = onOpened,
                modifier = Modifier
                    .padding(horizontal = 16.dp)
                    .padding(top = if (index == 0) 2.dp else 1.dp, bottom = if (index == count - 1) 6.dp else 1.dp)
                    .background(MaterialTheme.colorScheme.raisedContainer, shape)
                    .clip(shape)
                    .then(highlight(entry, shape)),
                trailingContent = trailingContent?.let { render -> { render(entry) } }
            )
        }
    }
}

@Composable
internal fun NotificationsHeader(
    showClearDismissed: Boolean = false,
    onClearDismissed: (() -> Unit)? = null
) {
    if (!showClearDismissed || onClearDismissed == null) {
        OverlaySectionLabel("Notifications")
        return
    }
    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = Alignment.CenterVertically
    ) {
        OverlaySectionLabel("Notifications", inset = false)
        // bouncyClickable already handles tap debouncing and click haptics (never double-trigger).
        Box(
            modifier = Modifier
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(16.dp))
                .bouncyClickable(shape = RoundedCornerShape(16.dp)) {
                    onClearDismissed()
                },
            contentAlignment = Alignment.Center
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                modifier = Modifier
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f), RoundedCornerShape(14.dp))
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f), RoundedCornerShape(14.dp))
                    .padding(horizontal = 10.dp, vertical = 5.dp)
            ) {
                Icon(
                    imageVector = Symbols.Outlined.DeleteSweep,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(15.dp)
                )
                Text(
                    text = "Clear Dismissed",
                    color = MaterialTheme.colorScheme.error,
                    fontSize = 12.sp,
                    fontFamily = GoogleSansFlex,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * One matching notification as the file and contact rows are laid out: the app's icon, the title, then one smaller
 * line (at most two at large text sizes) with which app, how long ago and the text. A tap clears focus, hides the
 * keyboard, and does what tapping the notification does, or opens the app.
 */
@Composable
internal fun NotificationResultRow(
    entry: IndexedNotification,
    now: Long,
    iconPack: String?,
    onOpened: () -> Unit,
    modifier: Modifier = Modifier,
    trailingContent: (@Composable () -> Unit)? = null
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val hasInlineTriage = !entry.isDismissed && (
        entry.replyAction != null ||
            entry.triageActions.isNotEmpty() ||
            entry.isClearable
        )
    Column(
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .expressiveRowClickable {
                    focusManager.clearFocus(force = true)
                    keyboardController?.hide()
                    onOpened()
                    openPendingOrApp(context, entry.contentIntent, entry.packageName, userHandle = entry.userHandle)
                }
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            NotificationAppIcon(
                packageName = entry.packageName,
                iconPack = iconPack,
                dimmed = entry.isDismissed,
                otherProfile = !entry.isPersonalProfile,
                userHandle = entry.userHandle
            )
            Spacer(modifier = Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.title.ifBlank { entry.appLabel },
                    color = MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = notificationDetail(entry, now),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            trailingContent?.invoke()
        }
        if (hasInlineTriage) {
            NotificationInlineTriageRow(
                entry = entry,
                allowDismiss = true,
                modifier = Modifier.padding(start = 72.dp, end = 16.dp, bottom = 10.dp),
                onOpenedExternal = onOpened
            )
        }
    }
}

/**
 * Shared inline triage & quick-reply strip for live notifications across Search results,
 * Person Hub, and Discover Catch Up. Never rendered on dismissed recall entries.
 */
/** Ref-counted handle tracking active inline reply composers so multi-row mount/dispose never steals search focus. */
internal interface InlineComposerRegistry {
    fun acquire(token: Any)
    fun release(token: Any)
}

internal val LocalInlineComposerRegistry = staticCompositionLocalOf<InlineComposerRegistry?> { null }

private data class TriageFeedback(val label: String, val isError: Boolean)

@Composable
internal fun NotificationInlineTriageRow(
    entry: IndexedNotification,
    allowDismiss: Boolean,
    modifier: Modifier = Modifier,
    replyTriggerTick: Int = 0,
    onReplyTriggerConsumed: () -> Unit = {},
    onOpenedExternal: () -> Unit = {}
) {
    if (entry.isDismissed) return
    val replyAction = entry.replyAction
    val triageActions = entry.triageActions
    val canDismiss = allowDismiss && entry.isClearable
    if (replyAction == null && triageActions.isEmpty() && !canDismiss) return

    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val targetName = entry.title.ifBlank { entry.appLabel }

    var composing by remember(entry.key) { mutableStateOf(false) }
    val isComposingActive = composing && replyAction != null
    val draftState = rememberTextFieldState()
    LaunchedEffect(entry.key) { draftState.clearText() }
    LaunchedEffect(replyAction == null) {
        if (replyAction == null && composing) composing = false
    }
    var feedback by remember(entry.key) { mutableStateOf<TriageFeedback?>(null) }

    val replyFocusRequester = remember(entry.key) { FocusRequester() }
    val bringIntoViewRequester = remember(entry.key) { BringIntoViewRequester() }

    LaunchedEffect(replyTriggerTick, replyAction) {
        if (replyTriggerTick > 0 && replyAction != null) {
            composing = true
            onReplyTriggerConsumed()
        }
    }

    // Ref-counted acquisition strictly while THIS row's composer is open: non-composing rows never write or release.
    RememberInlineComposerEffect(active = isComposingActive)

    LaunchedEffect(feedback) {
        if (feedback != null) {
            delay(if (feedback?.isError == true) 2200L else 1500L)
            feedback = null
        }
    }

    fun closeComposerAndKeyboard() {
        composing = false
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
    }

    fun submitReply(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        when (NotificationTriage.sendReply(context, entry, trimmed)) {
            NotificationTriage.ReplyResult.Sent -> {
                draftState.clearText()
                closeComposerAndKeyboard()
                feedback = TriageFeedback("Sent", isError = false)
            }
            NotificationTriage.ReplyResult.FallbackOpened -> {
                draftState.clearText()
                closeComposerAndKeyboard()
                onOpenedExternal()
            }
            NotificationTriage.ReplyResult.Failed -> {
                feedback = TriageFeedback("Couldn't send reply", isError = true)
            }
        }
    }

    val chipsScrollState = rememberScrollState()
    val overlayLock = com.pixel.intelligentsearch.feature.search.today.LocalOverlayGestureLock.current
    val chipsCoords = remember { arrayOfNulls<androidx.compose.ui.layout.LayoutCoordinates>(1) }
    DisposableEffect(overlayLock, chipsScrollState) {
        if (overlayLock == null) return@DisposableEffect onDispose {}
        val region = com.pixel.intelligentsearch.feature.search.today.OverlayGestureLock.HorizontalScrollRegion(
            boundsInWindow = { chipsCoords[0]?.takeIf { it.isAttached }?.boundsInWindow() },
            canScrollTowardHome = { chipsScrollState.canScrollForward }
        )
        overlayLock.registerHorizontalRegion(region)
        onDispose { overlayLock.unregisterHorizontalRegion(region) }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .bringIntoViewRequester(bringIntoViewRequester),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .onGloballyPositioned { chipsCoords[0] = it }
                .horizontalScroll(chipsScrollState),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            feedback?.let { fb ->
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (fb.isError) scheme.errorContainer else scheme.primaryContainer)
                        .semantics { liveRegion = LiveRegionMode.Polite }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = if (fb.isError) Symbols.Filled.Close else Symbols.Filled.Check,
                        contentDescription = null,
                        tint = if (fb.isError) scheme.onErrorContainer else scheme.onPrimaryContainer,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = fb.label,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if (fb.isError) scheme.onErrorContainer else scheme.onPrimaryContainer
                    )
                }
            }
            if (replyAction != null) {
                TriagePillChip(
                    label = if (composing) "Cancel" else replyAction.label,
                    contentDesc = if (composing) "Cancel reply to $targetName" else "${replyAction.label} to $targetName",
                    icon = if (composing) Symbols.Filled.Close else Symbols.AutoMirrored.Filled.Message,
                    emphasized = !composing,
                    onClick = {
                        if (composing) closeComposerAndKeyboard()
                        else composing = true
                    }
                )
            }
            triageActions.forEach { action ->
                TriagePillChip(
                    label = action.label,
                    contentDesc = "${action.label}, $targetName",
                    icon = Symbols.Filled.Check,
                    emphasized = false,
                    onClick = {
                        when (NotificationTriage.runQuickAction(context, entry, action)) {
                            NotificationTriage.ActionResult.Executed -> {
                                if (composing) closeComposerAndKeyboard()
                                if (action.pendingIntent.isActivity) onOpenedExternal()
                                feedback = TriageFeedback(
                                    if (action.kind == IndexedNotification.QuickActionKind.ARCHIVE) "Archived" else "Marked read",
                                    isError = false
                                )
                            }
                            NotificationTriage.ActionResult.FallbackOpened -> {
                                closeComposerAndKeyboard()
                                onOpenedExternal()
                            }
                            NotificationTriage.ActionResult.Failed -> {
                                feedback = TriageFeedback("Couldn't run action", isError = true)
                            }
                        }
                    }
                )
            }
            if (canDismiss) {
                TriagePillChip(
                    label = "Dismiss",
                    contentDesc = "Dismiss notification from $targetName",
                    icon = Symbols.Filled.Close,
                    emphasized = false,
                    onClick = {
                        if (NotificationTriage.dismiss(entry)) {
                            if (composing) closeComposerAndKeyboard()
                        } else {
                            feedback = TriageFeedback("Couldn't dismiss", isError = true)
                            com.pixel.intelligentsearch.core.glance.NotificationAccess.start(context)
                        }
                    }
                )
            }
        }

        AnimatedVisibility(visible = isComposingActive) {
            val reply = replyAction ?: return@AnimatedVisibility
            // Request focus once BasicTextField enters composition, then bring it into view above the rising IME.
            LaunchedEffect(reply.allowFreeFormInput) {
                if (reply.allowFreeFormInput) {
                    runCatching { replyFocusRequester.requestFocus() }
                    keyboardController?.show()
                    runCatching { bringIntoViewRequester.bringIntoView() }
                }
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(scheme.surfaceContainerHigh)
                    // Consume container taps so off-target touches never bubble to parent IME-dismiss or contact-call gestures.
                    .pointerInput(replyFocusRequester, keyboardController, reply.allowFreeFormInput) {
                        detectTapGestures {
                            if (reply.allowFreeFormInput) {
                                runCatching { replyFocusRequester.requestFocus() }
                                keyboardController?.show()
                            }
                        }
                    }
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (reply.choices.isNotEmpty()) {
                    val choicesScrollState = rememberScrollState()
                    val choicesCoords = remember { arrayOfNulls<androidx.compose.ui.layout.LayoutCoordinates>(1) }
                    DisposableEffect(overlayLock, choicesScrollState) {
                        if (overlayLock == null) return@DisposableEffect onDispose {}
                        val region = com.pixel.intelligentsearch.feature.search.today.OverlayGestureLock.HorizontalScrollRegion(
                            boundsInWindow = { choicesCoords[0]?.takeIf { it.isAttached }?.boundsInWindow() },
                            canScrollTowardHome = { choicesScrollState.canScrollForward }
                        )
                        overlayLock.registerHorizontalRegion(region)
                        onDispose { overlayLock.unregisterHorizontalRegion(region) }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .onGloballyPositioned { choicesCoords[0] = it }
                            .horizontalScroll(choicesScrollState),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        reply.choices.forEach { choice ->
                            Box(
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .bouncyClickable(shape = RoundedCornerShape(14.dp), role = Role.Button) {
                                        submitReply(choice)
                                    }
                                    .semantics { contentDescription = "Send quick reply: $choice, to $targetName" },
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .heightIn(min = 32.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(scheme.secondaryContainer)
                                        .clearAndSetSemantics {}
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = choice,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = scheme.onSecondaryContainer,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
                if (reply.allowFreeFormInput) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 44.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(scheme.surfaceContainerLowest)
                                .pointerInput(replyFocusRequester, keyboardController) {
                                    detectTapGestures {
                                        runCatching { replyFocusRequester.requestFocus() }
                                        keyboardController?.show()
                                    }
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            if (draftState.text.isEmpty()) {
                                Text(
                                    text = "Reply to $targetName…",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = scheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.clearAndSetSemantics {}
                                )
                            }
                            BasicTextField(
                                state = draftState,
                                textStyle = MaterialTheme.typography.bodyMedium.copy(color = scheme.onSurface),
                                lineLimits = TextFieldLineLimits.SingleLine,
                                inputTransformation = InputTransformation.maxLengthTrim(500),
                                cursorBrush = SolidColor(scheme.primary),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                onKeyboardAction = { submitReply(draftState.text.toString()) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(replyFocusRequester)
                                    .semantics { contentDescription = "Reply to $targetName" }
                            )
                        }
                        val canSend = draftState.text.isNotBlank()
                        // Full 48dp interactive target wrapping the 38dp visual Send circle; always consumes taps & exposes disabled semantics.
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .then(
                                    if (canSend) {
                                        Modifier.bouncyClickable(shape = CircleShape, role = Role.Button) {
                                            submitReply(draftState.text.toString())
                                        }
                                    } else {
                                        Modifier.pointerInput(Unit) { detectTapGestures {} }
                                    }
                                )
                                .semantics {
                                    role = Role.Button
                                    contentDescription = "Send reply to $targetName"
                                    if (!canSend) disabled()
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(if (canSend) scheme.primary else scheme.surfaceContainerHighest),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Symbols.AutoMirrored.Filled.ArrowForward,
                                    contentDescription = null,
                                    tint = if (canSend) scheme.onPrimary else scheme.onSurfaceVariant.copy(alpha = 0.5f),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TriagePillChip(
    label: String,
    contentDesc: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    emphasized: Boolean,
    onClick: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    // Keep visual pill sleek at 32dp while preserving full 48dp interactive touch target outside background painting.
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .bouncyClickable(shape = RoundedCornerShape(14.dp), role = Role.Button, onClick = onClick)
            .semantics { contentDescription = contentDesc },
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 32.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(if (emphasized) scheme.primaryContainer else scheme.surfaceContainerHigh)
                .clearAndSetSemantics {}
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (emphasized) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (emphasized) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
                maxLines = 1
            )
        }
    }
}

/** A notification row's second line: "Chat · 5 min ago · Dinner at the café at 8?" (or "Dismissed 5 min ago" for recalled ones). */
internal fun notificationDetail(entry: IndexedNotification, now: Long): String {
    val ageLabel = if (entry.isDismissed) {
        val ago = Durations.ago(now - (entry.dismissedAt ?: entry.postedAt))
        if (ago == "Now") "Dismissed just now" else "Dismissed ${ago.replaceFirstChar { it.lowercase(Locale.ROOT) }}"
    } else {
        Durations.ago(now - entry.postedAt)
    }
    return listOf(entry.appLabel, ageLabel, entry.text.trim())
        .filter { it.isNotBlank() }
        .joinToString(" · ")
}

/** The app's themed icon in a 40 dp circle, as the quick apps show it; a bell until it has loaded. */
@Composable
private fun NotificationAppIcon(
    packageName: String,
    iconPack: String?,
    dimmed: Boolean = false,
    otherProfile: Boolean = false,
    userHandle: android.os.UserHandle? = null
) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .alpha(if (dimmed) 0.72f else 1f)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        AppIconImage(
            rememberAppIcon(packageName, iconPack, otherProfile = otherProfile, userHandle = userHandle),
            Modifier.size(40.dp)
        ) {
            Icon(Symbols.Outlined.Notifications, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}


