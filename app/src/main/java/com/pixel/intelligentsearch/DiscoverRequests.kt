package com.pixel.intelligentsearch

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.lifecycle.lifecycleScope
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.get
import com.pixel.intelligentsearch.di.appEntryPoint
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * What Discover asks Android for from [activity]: runtime permissions, and binding and setting up the widgets it shows
 * as cards. A widget being added is kept here until its setup ends, and across the activity being made again.
 */
internal class DiscoverRequests(private val activity: MainActivity) {

    /** The activity isn't left while Android's own screen for one of these is open. */
    private var awayGrantingAccess by activity::awayGrantingAccess

    private var pendingDiscoverWidgetId = 0
    private var pendingDiscoverWidgetProvider: String? = null
    private var pendingDiscoverReplaceCardId: String? = null
    private var pendingDiscoverForceConfigure = false

    /** Whether a widget is still being added or set up. */
    val waiting: Boolean get() = pendingDiscoverWidgetId != 0

    fun save(outState: Bundle) {
        if (pendingDiscoverWidgetId != 0) {
            outState.putInt(STATE_PENDING_DISCOVER_WIDGET_ID, pendingDiscoverWidgetId)
            pendingDiscoverWidgetProvider?.let { outState.putString(STATE_PENDING_DISCOVER_WIDGET_PROVIDER, it) }
            pendingDiscoverReplaceCardId?.let { outState.putString(STATE_PENDING_DISCOVER_REPLACE_CARD_ID, it) }
            if (pendingDiscoverForceConfigure) outState.putBoolean(STATE_PENDING_DISCOVER_FORCE_CONFIGURE, true)
        }
        pendingNotifOrigin?.let { outState.putString(STATE_PENDING_NOTIF_ORIGIN, it) }
        pendingLeaveBy?.let { leaveBy ->
            outState.putString(STATE_PENDING_LEAVE_TITLE, leaveBy.eventTitle)
            outState.putString(STATE_PENDING_LEAVE_DETAIL, leaveBy.detail)
            outState.putInt(STATE_PENDING_LEAVE_PROGRESS, leaveBy.progressPermille)
            outState.putLong(STATE_PENDING_LEAVE_START_MS, leaveBy.eventStartMs)
            outState.putInt(STATE_PENDING_LEAVE_ACCENT, leaveBy.accentArgb)
        }
        if (pendingDiscoverPermissionRationale.isNotEmpty()) {
            val keys = pendingDiscoverPermissionRationale.keys.toTypedArray()
            val values = BooleanArray(keys.size) { pendingDiscoverPermissionRationale[keys[it]] == true }
            outState.putStringArray(STATE_PENDING_PERM_RATIONALE_KEYS, keys)
            outState.putBooleanArray(STATE_PENDING_PERM_RATIONALE_VALUES, values)
        }
    }

    fun restore(savedInstanceState: Bundle?, holdWidget: Boolean) {
        pendingDiscoverWidgetId = savedInstanceState?.getInt(STATE_PENDING_DISCOVER_WIDGET_ID, 0) ?: 0
        pendingDiscoverWidgetProvider = savedInstanceState?.getString(STATE_PENDING_DISCOVER_WIDGET_PROVIDER)
        pendingDiscoverReplaceCardId = savedInstanceState?.getString(STATE_PENDING_DISCOVER_REPLACE_CARD_ID)
        pendingDiscoverForceConfigure = savedInstanceState?.getBoolean(STATE_PENDING_DISCOVER_FORCE_CONFIGURE) == true
        pendingNotifOrigin = savedInstanceState?.getString(STATE_PENDING_NOTIF_ORIGIN)
        val leaveTitle = savedInstanceState?.getString(STATE_PENDING_LEAVE_TITLE)
        val leaveStart = savedInstanceState?.getLong(STATE_PENDING_LEAVE_START_MS, 0L) ?: 0L
        pendingLeaveBy = if (!leaveTitle.isNullOrBlank() && leaveStart > 0L) {
            com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.PendingOverlayLeaveBy(
                eventTitle = leaveTitle,
                detail = savedInstanceState.getString(STATE_PENDING_LEAVE_DETAIL).orEmpty(),
                progressPermille = savedInstanceState.getInt(STATE_PENDING_LEAVE_PROGRESS, 0),
                eventStartMs = leaveStart,
                accentArgb = savedInstanceState.getInt(STATE_PENDING_LEAVE_ACCENT, 0)
            )
        } else null
        val rKeys = savedInstanceState?.getStringArray(STATE_PENDING_PERM_RATIONALE_KEYS)
        val rVals = savedInstanceState?.getBooleanArray(STATE_PENDING_PERM_RATIONALE_VALUES)
        pendingDiscoverPermissionRationale = if (rKeys != null && rVals != null && rKeys.size == rVals.size) {
            rKeys.indices.associate { rKeys[it] to rVals[it] }
        } else emptyMap()
        if (holdWidget && pendingDiscoverWidgetId != 0) {
            com.pixel.intelligentsearch.feature.search.today.cards.widget.androidWidgetCards(activity)
                .holdForAdd(pendingDiscoverWidgetId)
        }
    }

    /** The activity is closing for good: a widget still being added is let go. */
    fun letGo() {
        if (pendingDiscoverWidgetId != 0) {
            val orphanId = pendingDiscoverWidgetId
            pendingDiscoverWidgetId = 0
            pendingDiscoverWidgetProvider = null
            pendingDiscoverReplaceCardId = null
            pendingDiscoverForceConfigure = false
            val cards = com.pixel.intelligentsearch.feature.search.today.cards.widget.androidWidgetCards(activity)
            val store = com.pixel.intelligentsearch.feature.search.today.cards.grid.cardLayoutStore(activity.applicationContext)
            if (store.isLoaded.value && !isDiscoverWidgetInLayout(orphanId)) {
                cards.remove(orphanId)
            } else {
                cards.releaseAddHold(orphanId)
            }
        }
    }

    private fun commitDiscoverWidget(
        cards: com.pixel.intelligentsearch.feature.search.today.cards.widget.AndroidWidgetCards,
        store: com.pixel.intelligentsearch.feature.search.today.cards.grid.CardLayoutStore,
        widgetId: Int,
        resolvedProvider: String,
        info: android.appwidget.AppWidgetProviderInfo?,
        density: Float,
        replaceCardId: String?
    ) {
        var removedOldWidgetId = 0
        var replacedOldSavedQuery: String? = null
        cards.added(widgetId, needsSetup = false)
        store.edit { now ->
            if (now.cards.any {
                    it.kind == com.pixel.intelligentsearch.feature.search.today.cards.CardKind.APP && it.widgetId == widgetId
                }
            ) {
                return@edit now
            }
            val newCard = com.pixel.intelligentsearch.feature.search.today.newAppCard(
                widgetId = widgetId,
                provider = resolvedProvider,
                info = info,
                density = density
            )
            val replaceIndex = replaceCardId?.let { target ->
                now.cards.indexOfFirst { it.id == target }
            } ?: -1
            if (replaceIndex >= 0) {
                val old = now.cards[replaceIndex]
                val targetForm = old.form
                val targetMode = if (targetForm == com.pixel.intelligentsearch.feature.search.today.cards.CardForm.SHAPE) {
                    com.pixel.intelligentsearch.feature.search.today.cards.CardMode.SHAPED
                } else {
                    com.pixel.intelligentsearch.feature.search.today.cards.CardMode.BOX
                }
                val minWidthDp = (info?.minResizeWidth?.takeIf { it > 0 } ?: info?.minWidth ?: 0) / density.coerceAtLeast(1f)
                val minHeightDp = (info?.minResizeHeight?.takeIf { it > 0 } ?: info?.minHeight ?: 0) / density.coerceAtLeast(1f)
                val pageDp = (activity.resources.displayMetrics.widthPixels / density.coerceAtLeast(1f) - 28f).coerceAtLeast(1f)
                val minWidthFrac = if (minWidthDp > 0f) ((minWidthDp + 10f) / (pageDp + 10f)).coerceIn(0f, 1f) else 0f
                val targetWidth = if (targetMode == com.pixel.intelligentsearch.feature.search.today.cards.CardMode.BOX) {
                    kotlin.math.max(old.frame.width, minWidthFrac).coerceIn(0f, 1f)
                } else {
                    old.frame.width
                }
                val targetX = old.frame.x.coerceIn(0f, (1f - targetWidth).coerceAtLeast(0f))
                val targetHeight = if (targetMode == com.pixel.intelligentsearch.feature.search.today.cards.CardMode.BOX) {
                    kotlin.math.max(old.frame.height.takeIf { it > 0f } ?: newCard.frame.height, minHeightDp)
                } else {
                    0f
                }
                val replaced = old.copy(
                    id = newCard.id,
                    kind = com.pixel.intelligentsearch.feature.search.today.cards.CardKind.APP,
                    widgetId = newCard.widgetId,
                    provider = newCard.provider,
                    url = null,
                    query = null,
                    form = targetForm,
                    frame = old.frame.copy(x = targetX, width = targetWidth, height = targetHeight)
                )
                val updated = now.cards.toMutableList().apply { this[replaceIndex] = replaced }
                if (old.kind == com.pixel.intelligentsearch.feature.search.today.cards.CardKind.SEARCH && !old.query.isNullOrBlank()) {
                    replacedOldSavedQuery = old.query
                }
                if (old.kind == com.pixel.intelligentsearch.feature.search.today.cards.CardKind.APP &&
                    old.widgetId != 0 &&
                    updated.none { it.widgetId == old.widgetId }
                ) {
                    removedOldWidgetId = old.widgetId
                }
                val nextHidden = if (old.kind.builtIn) now.hidden + old.kind else now.hidden
                now.copy(cards = updated, hidden = nextHidden)
            } else {
                now.copy(cards = now.cards + newCard)
            }
        }
        if (removedOldWidgetId != 0 && !isDiscoverWidgetInLayout(removedOldWidgetId)) {
            cards.remove(removedOldWidgetId)
        }
        val replacedSavedQuery = replacedOldSavedQuery
        if (replacedSavedQuery != null) {
            com.pixel.intelligentsearch.feature.search.today.forgetSavedSearch(
                activity.applicationContext,
                replacedSavedQuery,
                store.allReferencedSavedQueries()
            )
        }
    }

    private fun isDiscoverWidgetInLayout(widgetId: Int): Boolean =
        widgetId in com.pixel.intelligentsearch.feature.search.today.cards.grid.cardLayoutStore(activity.applicationContext)
            .allReferencedWidgetIds()

    private var pendingDiscoverPermissionRationale: Map<String, Boolean> = emptyMap()
    private var pendingNotifOrigin: String? = null
    private var pendingLeaveBy: com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.PendingOverlayLeaveBy? = null

    private val discoverPermissionLauncher = activity.registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        awayGrantingAccess = false
        val rationaleBefore = pendingDiscoverPermissionRationale
        val notifOrigin = pendingNotifOrigin
        val leaveBy = pendingLeaveBy
        pendingDiscoverPermissionRationale = emptyMap()
        pendingNotifOrigin = null
        pendingLeaveBy = null
        if (results[android.Manifest.permission.READ_CALENDAR] == true) {
            activity.settingsManager.set(SettingsManager.TODAY_UP_NEXT, true)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            results[android.Manifest.permission.POST_NOTIFICATIONS] == true
        ) {
            when (notifOrigin) {
                com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.NOTIF_ORIGIN_DAY_ARC -> {
                    if (leaveBy != null) {
                        activity.applicationContext.appEntryPoint.liveUpdateNotifier().postLeaveBy(
                            eventTitle = leaveBy.eventTitle,
                            detail = leaveBy.detail,
                            progressPermille = leaveBy.progressPermille,
                            eventStartMs = leaveBy.eventStartMs,
                            accentArgb = leaveBy.accentArgb
                        )
                    }
                }
                com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.NOTIF_ORIGIN_FOCUS -> {
                    activity.applicationContext.appEntryPoint.compoundModeManager()
                        .updateOptions(com.pixel.intelligentsearch.core.system.CompoundModeKind.FOCUS) {
                            it.copy(showLiveUpdate = true)
                        }
                }
                else -> Unit
            }
        }
        val permanentlyDenied = results.entries.firstOrNull { (perm, granted) ->
            !granted && com.pixel.intelligentsearch.feature.settings.declinedForGood(
                activity,
                perm,
                rationaleBefore[perm] == true
            )
        }?.key
        if (permanentlyDenied != null) {
            val settingsIntent = if (permanentlyDenied == android.Manifest.permission.POST_NOTIFICATIONS) {
                Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, activity.packageName)
            } else {
                Intent(
                    android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.fromParts("package", activity.packageName, null)
                )
            }
            com.pixel.intelligentsearch.core.system.openSettingsPageToGrant(activity, settingsIntent)
        }
    }

    private val discoverWidgetBindLauncher = activity.registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        awayGrantingAccess = false
        val widgetId = pendingDiscoverWidgetId
        val provider = pendingDiscoverWidgetProvider
        val replaceCardId = pendingDiscoverReplaceCardId
        val forceConfigure = pendingDiscoverForceConfigure
        if (widgetId == 0) return@registerForActivityResult
        if (result.resultCode == Activity.RESULT_OK) {
            completeBoundDiscoverWidget(widgetId, provider, replaceCardId, forceConfigure)
        } else {
            pendingDiscoverWidgetId = 0
            pendingDiscoverWidgetProvider = null
            pendingDiscoverReplaceCardId = null
            pendingDiscoverForceConfigure = false
            removeDiscoverWidgetIfUnused(widgetId)
        }
    }

    private val discoverWidgetConfigureLauncher = activity.registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        widgetSetupEnded(result.resultCode)
    }

    private fun removeDiscoverWidgetIfUnused(widgetId: Int) {
        if (widgetId == 0) return
        val cards = com.pixel.intelligentsearch.feature.search.today.cards.widget.androidWidgetCards(activity)
        val store = com.pixel.intelligentsearch.feature.search.today.cards.grid.cardLayoutStore(activity.applicationContext)
        if (store.isLoaded.value) {
            if (isDiscoverWidgetInLayout(widgetId)) cards.releaseAddHold(widgetId) else cards.remove(widgetId)
            return
        }
        activity.lifecycleScope.launch {
            store.isLoaded.first { it }
            if (isDiscoverWidgetInLayout(widgetId)) cards.releaseAddHold(widgetId) else cards.remove(widgetId)
        }
    }

    fun widgetSetupEnded(resultCode: Int) {
        awayGrantingAccess = false
        val widgetId = pendingDiscoverWidgetId
        val provider = pendingDiscoverWidgetProvider
        val replaceCardId = pendingDiscoverReplaceCardId
        pendingDiscoverWidgetId = 0
        pendingDiscoverWidgetProvider = null
        pendingDiscoverReplaceCardId = null
        pendingDiscoverForceConfigure = false
        if (widgetId == 0) return
        val cards = com.pixel.intelligentsearch.feature.search.today.cards.widget.androidWidgetCards(activity)
        val store = com.pixel.intelligentsearch.feature.search.today.cards.grid.cardLayoutStore(activity.applicationContext)
        val density = activity.resources.displayMetrics.density
        val finish: () -> Unit = {
            val alreadyInLayout = isDiscoverWidgetInLayout(widgetId)
            if (resultCode == Activity.RESULT_OK) {
                if (alreadyInLayout) {
                    cards.releaseAddHold(widgetId)
                    cards.setupDone(widgetId)
                } else {
                    val info = runCatching {
                        android.appwidget.AppWidgetManager.getInstance(activity).getAppWidgetInfo(widgetId)
                    }.getOrNull()
                    val resolvedProvider = provider?.takeIf { it.isNotBlank() }
                        ?: info?.provider?.flattenToString().orEmpty()
                    commitDiscoverWidget(cards, store, widgetId, resolvedProvider, info, density, replaceCardId)
                }
            } else {
                if (alreadyInLayout) {
                    cards.releaseAddHold(widgetId)
                    cards.refresh(listOf(widgetId))
                } else {
                    cards.remove(widgetId)
                }
            }
        }
        if (store.isLoaded.value) {
            finish()
        } else {
            activity.lifecycleScope.launch {
                store.isLoaded.first { it }
                finish()
            }
        }
    }

    private fun completeBoundDiscoverWidget(widgetId: Int, provider: String?, replaceCardId: String?, forceConfigure: Boolean) {
        val cards = com.pixel.intelligentsearch.feature.search.today.cards.widget.androidWidgetCards(activity)
        val info = runCatching {
            android.appwidget.AppWidgetManager.getInstance(activity).getAppWidgetInfo(widgetId)
        }.getOrNull()
        if (info == null) {
            pendingDiscoverWidgetId = 0
            pendingDiscoverWidgetProvider = null
            pendingDiscoverReplaceCardId = null
            pendingDiscoverForceConfigure = false
            removeDiscoverWidgetIfUnused(widgetId)
            return
        }
        val configure = info.configure
        val optional = (info.widgetFeatures and android.appwidget.AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL) != 0
        if (configure != null && (!optional || forceConfigure)) {
            val configIntent = Intent(android.appwidget.AppWidgetManager.ACTION_APPWIDGET_CONFIGURE)
                .setComponent(configure)
                .putExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
            awayGrantingAccess = true
            if (runCatching { discoverWidgetConfigureLauncher.launch(configIntent) }.isSuccess) return
            val hostStarted = runCatching {
                cards.host.startAppWidgetConfigureActivityForResult(
                    activity,
                    widgetId,
                    0,
                    REQUEST_HOST_WIDGET_SETUP,
                    com.pixel.intelligentsearch.feature.search.today.cards.widget.hostConfigureOptions()
                )
            }.isSuccess
            if (hostStarted) {
                pendingDiscoverWidgetId = widgetId
                pendingDiscoverWidgetProvider = provider?.takeIf { it.isNotBlank() } ?: info.provider.flattenToString()
                pendingDiscoverReplaceCardId = replaceCardId
                pendingDiscoverForceConfigure = forceConfigure
                return
            }
            awayGrantingAccess = false
            pendingDiscoverWidgetId = 0
            pendingDiscoverWidgetProvider = null
            pendingDiscoverReplaceCardId = null
            pendingDiscoverForceConfigure = false
            removeDiscoverWidgetIfUnused(widgetId)
            return
        }
        pendingDiscoverWidgetId = 0
        pendingDiscoverWidgetProvider = null
        pendingDiscoverReplaceCardId = null
        pendingDiscoverForceConfigure = false
        val resolvedProvider = provider?.takeIf { it.isNotBlank() } ?: info.provider.flattenToString()
        val store = com.pixel.intelligentsearch.feature.search.today.cards.grid.cardLayoutStore(activity.applicationContext)
        commitDiscoverWidget(cards, store, widgetId, resolvedProvider, info, activity.resources.displayMetrics.density, replaceCardId)
    }

    /**
     * Resumes Activity-only requests handed off from [com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService]
     * (runtime permission dialogs, AppWidget bind prompts, and AppWidget configuration activities) inside [DiscoverActivity].
     */
    fun take(intent: Intent) {
        val action = runCatching {
            intent.getStringExtra(
                com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.EXTRA_PENDING_ACTION
            )
        }.onFailure { clearDiscoverPendingActionExtras() }.getOrNull() ?: return
        if (!com.pixel.intelligentsearch.core.security.InternalLaunchToken.isInternal(intent)) {
            clearDiscoverPendingActionExtras()
            return
        }
        val perms = runCatching {
            intent.getStringArrayExtra(
                com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.EXTRA_PENDING_PERMISSIONS
            )
        }.getOrNull()
        val widgetId = runCatching {
            intent.getIntExtra(
                com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.EXTRA_PENDING_WIDGET_ID,
                0
            )
        }.getOrDefault(0)
        val providerStr = runCatching {
            intent.getStringExtra(
                com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.EXTRA_PENDING_WIDGET_PROVIDER
            )
        }.getOrNull()
        val configureStr = runCatching {
            intent.getStringExtra(
                com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.EXTRA_PENDING_WIDGET_CONFIGURE
            )
        }.getOrNull()
        val replaceCardId = runCatching {
            intent.getStringExtra(
                com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.EXTRA_PENDING_REPLACE_CARD_ID
            )
        }.getOrNull()?.takeIf { it.isNotBlank() }
        val forceConfigure = runCatching {
            intent.getBooleanExtra(
                com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.EXTRA_PENDING_FORCE_CONFIGURE,
                false
            )
        }.getOrDefault(false)
        val notifOrigin = runCatching {
            intent.getStringExtra(com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.EXTRA_PENDING_NOTIF_ORIGIN)
        }.getOrNull()
        val leaveByPayload = if (notifOrigin == com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.NOTIF_ORIGIN_DAY_ARC) {
            runCatching {
                val title = intent.getStringExtra(com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.EXTRA_PENDING_LEAVE_TITLE)
                val detail = intent.getStringExtra(com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.EXTRA_PENDING_LEAVE_DETAIL)
                val startMs = intent.getLongExtra(com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.EXTRA_PENDING_LEAVE_START_MS, 0L)
                val progress = intent.getIntExtra(com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.EXTRA_PENDING_LEAVE_PROGRESS, 0)
                val accent = intent.getIntExtra(com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.EXTRA_PENDING_LEAVE_ACCENT, 0)
                if (!title.isNullOrBlank() && startMs > 0L) {
                    com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.PendingOverlayLeaveBy(
                        eventTitle = title,
                        detail = detail.orEmpty(),
                        progressPermille = progress,
                        eventStartMs = startMs,
                        accentArgb = accent
                    )
                } else null
            }.getOrNull()
        } else null
        clearDiscoverPendingActionExtras()
        when (action) {
            com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.ACTION_PENDING_PERMISSION -> {
                val allowedPerms = perms.orEmpty()
                    .filter { it in ALLOWED_DISCOVER_PERMISSIONS }
                    .distinct()
                    .toTypedArray()
                if (allowedPerms.isNotEmpty()) {
                    pendingDiscoverPermissionRationale = allowedPerms.associateWith {
                        activity.shouldShowRequestPermissionRationale(it)
                    }
                    pendingNotifOrigin = notifOrigin
                    pendingLeaveBy = leaveByPayload
                    awayGrantingAccess = true
                    if (runCatching { discoverPermissionLauncher.launch(allowedPerms) }.isFailure) {
                        awayGrantingAccess = false
                        pendingDiscoverPermissionRationale = emptyMap()
                        pendingNotifOrigin = null
                        pendingLeaveBy = null
                    }
                }
            }
            com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.ACTION_PENDING_ADD_WIDGET -> {
                val provider = providerStr?.let(android.content.ComponentName::unflattenFromString)
                if (widgetId != 0 && provider != null) {
                    if (pendingDiscoverWidgetId != 0 && pendingDiscoverWidgetId != widgetId) {
                        removeDiscoverWidgetIfUnused(pendingDiscoverWidgetId)
                    }
                    com.pixel.intelligentsearch.feature.search.today.cards.widget.androidWidgetCards(activity).holdForAdd(widgetId)
                    pendingDiscoverWidgetId = widgetId
                    pendingDiscoverWidgetProvider = provider.flattenToString()
                    pendingDiscoverReplaceCardId = replaceCardId
                    pendingDiscoverForceConfigure = forceConfigure
                    val bindIntent = Intent(android.appwidget.AppWidgetManager.ACTION_APPWIDGET_BIND)
                        .putExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
                        .putExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, provider)
                        .putExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, android.os.Process.myUserHandle())
                    awayGrantingAccess = true
                    if (runCatching { discoverWidgetBindLauncher.launch(bindIntent) }.isFailure) {
                        awayGrantingAccess = false
                        pendingDiscoverWidgetId = 0
                        pendingDiscoverWidgetProvider = null
                        pendingDiscoverReplaceCardId = null
                        pendingDiscoverForceConfigure = false
                        removeDiscoverWidgetIfUnused(widgetId)
                    }
                }
            }
            com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.ACTION_PENDING_CONFIGURE_WIDGET -> {
                if (widgetId != 0) {
                    val cards = com.pixel.intelligentsearch.feature.search.today.cards.widget.androidWidgetCards(activity)
                    val info = runCatching {
                        android.appwidget.AppWidgetManager.getInstance(activity).getAppWidgetInfo(widgetId)
                    }.getOrNull()
                    // Only launch the configure activity registered on a widget actually bound to this host.
                    val registeredConfigure = info?.configure
                    val requestedConfigure = configureStr?.let(android.content.ComponentName::unflattenFromString)
                    val targetConfigure = registeredConfigure?.takeIf {
                        requestedConfigure == null || requestedConfigure == it
                    }
                    if (targetConfigure != null) {
                        if (pendingDiscoverWidgetId != 0 && pendingDiscoverWidgetId != widgetId) {
                            removeDiscoverWidgetIfUnused(pendingDiscoverWidgetId)
                        }
                        cards.holdForAdd(widgetId)
                        pendingDiscoverWidgetId = widgetId
                        pendingDiscoverWidgetProvider = info.provider?.flattenToString()
                        pendingDiscoverReplaceCardId = replaceCardId
                        pendingDiscoverForceConfigure = false
                        val configIntent = Intent(android.appwidget.AppWidgetManager.ACTION_APPWIDGET_CONFIGURE)
                            .setComponent(targetConfigure)
                            .putExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
                        awayGrantingAccess = true
                        if (runCatching { discoverWidgetConfigureLauncher.launch(configIntent) }.isFailure) {
                            val hostStarted = runCatching {
                                cards.host.startAppWidgetConfigureActivityForResult(
                                    activity,
                                    widgetId,
                                    0,
                                    REQUEST_HOST_WIDGET_SETUP,
                                    com.pixel.intelligentsearch.feature.search.today.cards.widget.hostConfigureOptions()
                                )
                            }.isSuccess
                            if (!hostStarted) {
                                awayGrantingAccess = false
                                pendingDiscoverWidgetId = 0
                                pendingDiscoverWidgetProvider = null
                                pendingDiscoverReplaceCardId = null
                                pendingDiscoverForceConfigure = false
                                removeDiscoverWidgetIfUnused(widgetId)
                            }
                        }
                    } else {
                        if (pendingDiscoverWidgetId == widgetId) {
                            pendingDiscoverWidgetId = 0
                            pendingDiscoverWidgetProvider = null
                            pendingDiscoverReplaceCardId = null
                            pendingDiscoverForceConfigure = false
                        }
                        removeDiscoverWidgetIfUnused(widgetId)
                    }
                }
            }
        }
    }

    private fun clearDiscoverPendingActionExtras() = activity.stripExtrasSafely(DISCOVER_PENDING_ACTION_EXTRAS)

    companion object {
        const val REQUEST_HOST_WIDGET_SETUP = 0x15D2

        private val ALLOWED_DISCOVER_PERMISSIONS = buildSet {
            add(android.Manifest.permission.READ_CALENDAR)
            add(android.Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(android.Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        private val DISCOVER_PENDING_ACTION_EXTRAS = listOf(
            com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.EXTRA_PENDING_ACTION,
            com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.EXTRA_PENDING_PERMISSIONS,
            com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.EXTRA_PENDING_WIDGET_ID,
            com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.EXTRA_PENDING_WIDGET_PROVIDER,
            com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.EXTRA_PENDING_WIDGET_CONFIGURE,
            com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.EXTRA_PENDING_REPLACE_CARD_ID,
            com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.EXTRA_PENDING_FORCE_CONFIGURE,
            com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.EXTRA_PENDING_NOTIF_ORIGIN,
            com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.EXTRA_PENDING_LEAVE_TITLE,
            com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.EXTRA_PENDING_LEAVE_DETAIL,
            com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.EXTRA_PENDING_LEAVE_PROGRESS,
            com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.EXTRA_PENDING_LEAVE_START_MS,
            com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.EXTRA_PENDING_LEAVE_ACCENT
        )

        private const val STATE_PENDING_DISCOVER_WIDGET_ID = "pending_discover_widget_id"
        private const val STATE_PENDING_DISCOVER_WIDGET_PROVIDER = "pending_discover_widget_provider"
        private const val STATE_PENDING_DISCOVER_REPLACE_CARD_ID = "pending_discover_replace_card_id"
        private const val STATE_PENDING_DISCOVER_FORCE_CONFIGURE = "pending_discover_force_configure"
        private const val STATE_PENDING_NOTIF_ORIGIN = "pending_discover_notif_origin"
        private const val STATE_PENDING_LEAVE_TITLE = "pending_discover_leave_title"
        private const val STATE_PENDING_LEAVE_DETAIL = "pending_discover_leave_detail"
        private const val STATE_PENDING_LEAVE_PROGRESS = "pending_discover_leave_progress"
        private const val STATE_PENDING_LEAVE_START_MS = "pending_discover_leave_start_ms"
        private const val STATE_PENDING_LEAVE_ACCENT = "pending_discover_leave_accent"
        private const val STATE_PENDING_PERM_RATIONALE_KEYS = "pending_discover_perm_rationale_keys"
        private const val STATE_PENDING_PERM_RATIONALE_VALUES = "pending_discover_perm_rationale_values"
    }
}
