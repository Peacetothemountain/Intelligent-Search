package com.pixel.intelligentsearch.feature.search

import com.pixel.intelligentsearch.core.util.isRobolectricTest
import com.pixel.intelligentsearch.core.util.Durations
import androidx.compose.runtime.getValue
import com.pixel.intelligentsearch.core.ui.rememberAppIcon
import com.pixel.intelligentsearch.core.ui.AppIconImage
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.pixel.intelligentsearch.core.glance.IndexedNotification
import com.pixel.intelligentsearch.core.glance.NotificationAccess
import com.pixel.intelligentsearch.core.glance.NotificationIndex
import com.pixel.intelligentsearch.core.system.openPendingOrApp
import com.pixel.intelligentsearch.core.theme.GoogleSansFlex
import com.pixel.intelligentsearch.core.theme.raisedContainer
import com.pixel.intelligentsearch.di.appEntryPoint
import com.pixel.intelligentsearch.feature.settings.bouncyClickable
import com.pixel.intelligentsearch.feature.settings.expressiveRowClickable
import java.util.Locale
import kotlinx.coroutines.Dispatchers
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
    LaunchedEffect(index, lifecycle, notificationAccessGranted, hiddenApps, recallDismissed) {
        if (isRobolectricTest) {
            withContext(Dispatchers.Default) { NotificationAccess.syncIndex(context.applicationContext, index) }
        } else {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                withContext(Dispatchers.Default) { NotificationAccess.syncIndex(context.applicationContext, index) }
            }
        }
    }
    // Only subscribe to live notification arrivals while notification search is active and a query is typed,
    // so incoming notifications never recompose SearchOverlayScreen when the overlay sits idle.
    val active = notificationAccessGranted && query.isNotBlank()
    return produceState(emptyList(), query, index, active, hiddenApps, recallDismissed) {
        if (!active) {
            value = emptyList()
            return@produceState
        }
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
    Row(
        modifier = modifier
            .fillMaxWidth()
            .expressiveRowClickable {
                focusManager.clearFocus(force = true)
                keyboardController?.hide()
                onOpened()
                openPendingOrApp(context, entry.contentIntent, entry.packageName)
            }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        NotificationAppIcon(entry.packageName, iconPack, dimmed = entry.isDismissed)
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
private fun NotificationAppIcon(packageName: String, iconPack: String?, dimmed: Boolean = false) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .alpha(if (dimmed) 0.72f else 1f)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        AppIconImage(rememberAppIcon(packageName, iconPack), Modifier.size(40.dp)) {
            Icon(Symbols.Outlined.Notifications, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}


