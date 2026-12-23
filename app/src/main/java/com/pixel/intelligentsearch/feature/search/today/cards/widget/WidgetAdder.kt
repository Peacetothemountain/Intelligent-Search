package com.pixel.intelligentsearch.feature.search.today.cards.widget

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Process
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import com.pixel.intelligentsearch.core.system.ComesBackContext
import com.pixel.intelligentsearch.core.system.WaitsForPermissionGrant
import com.pixel.intelligentsearch.core.system.launchSafeIntent
import com.pixel.intelligentsearch.core.util.findActivity
import com.pixel.intelligentsearch.feature.search.today.cards.WidgetChoice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger

/*
 * Adding an app card, and setting one up again. Both open other apps' pages (Android's "allow to create widgets"
 * question, a widget's own setup page), so the Discover screen waits behind them instead of closing.
 *
 * NG Designs
 */

private const val BIND_REFUSED = "To add this card, tap Create when Android asks."
private const val SETUP_CANCELED = "To add this card, finish setting up the widget."
private const val CANT_ADD = "This widget can't be added right now."

/** Request codes for host-started widget configuration pages bridged via [HostWidgetConfigureBridge]. */
internal const val REQUEST_HOST_ADD_SETUP = 0x15D1
internal const val REQUEST_HOST_RECONFIG_SETUP = 0x15D3

/**
 * Activity bridge delivering [Activity.onActivityResult] outcomes for host-started non-exported widget
 * configure pages ([AppWidgetHost.startAppWidgetConfigureActivityForResult]), buffering results across
 * Activity recreation until Compose re-attaches.
 */
internal interface HostWidgetConfigureBridge {
    fun registerHostWidgetConfigureCallback(requestCode: Int, callback: (Boolean) -> Unit): () -> Unit
}

/** Explicit Android 14-17 BAL opt-in options for host-started widget configure activities. */
internal fun hostConfigureOptions(): android.os.Bundle? =
    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        val mode = if (android.os.Build.VERSION.SDK_INT >= 36) {
            android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_IF_VISIBLE
        } else {
            @Suppress("DEPRECATION")
            android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
        }
        android.app.ActivityOptions.makeBasic()
            .setPendingIntentBackgroundActivityStartMode(mode)
            .toBundle()
    } else {
        null
    }

/**
 * Adds an app card from a [WidgetChoice]: binds a new widget to Discover's host, asking Android's "allow to create
 * widgets" question when the app may not yet, then runs the widget's own setup page when it has one. On success
 * [onAdded] gets the new widget id and provider (flattened component name) and the card is read; when the user says no
 * or leaves setup, the widget is deleted again and [onFailed] gets a message to show. One add at a time; the flow
 * survives the screen being recreated while Android's pages are open.
 */
@Composable
internal fun rememberWidgetAdder(
    onAdded: (widgetId: Int, provider: String, replaceCardId: String?) -> Unit,
    onFailed: (message: String) -> Unit,
    onSetupLaunched: () -> Unit = {}
): (WidgetChoice, replaceCardId: String?, forceConfigure: Boolean) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val added = rememberUpdatedState(onAdded)
    val failed = rememberUpdatedState(onFailed)
    val setupLaunched = rememberUpdatedState(onSetupLaunched)
    val pendingId = rememberSaveable { mutableIntStateOf(0) }
    val pendingProvider = rememberSaveable { mutableStateOf<String?>(null) }
    val pendingReplaceCardId = rememberSaveable { mutableStateOf<String?>(null) }
    val pendingForceConfigure = rememberSaveable { mutableStateOf(false) }
    val flow = remember(context) {
        AdderFlow(context, scope, added, failed, setupLaunched, pendingId, pendingProvider, pendingReplaceCardId, pendingForceConfigure)
    }
    flow.bindLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        flow.onBound(it.resultCode == Activity.RESULT_OK)
    }
    flow.configureLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        flow.onConfigured(it.resultCode == Activity.RESULT_OK)
    }
    DisposableEffect(context, flow) {
        val bridge = context.findActivity() as? HostWidgetConfigureBridge
        val unregister = bridge?.registerHostWidgetConfigureCallback(REQUEST_HOST_ADD_SETUP) { ok ->
            flow.onConfigured(ok)
        }
        onDispose { unregister?.invoke() }
    }
    DisposableEffect(flow) {
        onDispose {
            // Keep pendingId across config-change and background Activity recreations while Android's bind/configure
            // screen is open; abandon only when finishing or explicitly closing an active surface.
            val activity = context.findActivity()
            val stoppedOrDestroyed = (activity as? LifecycleOwner)?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) == false
            val keepForRecreation = activity != null && !activity.isFinishing && (activity.isChangingConfigurations || stoppedOrDestroyed)
            if (!keepForRecreation) flow.abandon()
        }
    }
    return flow::add
}

/**
 * Runs a SETUP card's widget setup page again; when it is finished, the card stops waiting and is read again. A widget
 * with no setup page asks for setup in its app, so its app opens instead. [onLaunched] is called when setup opens
 * without an activity result callback (in-app launch or host-started configure), so the page can refresh on resume.
 */
@Composable
internal fun rememberWidgetSetup(onLaunched: () -> Unit = {}): (widgetId: Int) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val launched = rememberUpdatedState(onLaunched)
    val pending = rememberSaveable { mutableIntStateOf(0) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val id = pending.intValue
        pending.intValue = 0
        if (id == 0) return@rememberLauncherForActivityResult
        val cards = androidWidgetCards(context)
        if (result.resultCode == Activity.RESULT_OK) cards.setupDone(id) else cards.refresh(listOf(id))
    }
    DisposableEffect(context, pending) {
        val bridge = context.findActivity() as? HostWidgetConfigureBridge
        val unregister = bridge?.registerHostWidgetConfigureCallback(REQUEST_HOST_RECONFIG_SETUP) { ok ->
            val id = pending.intValue
            pending.intValue = 0
            if (id != 0) {
                val cards = androidWidgetCards(context)
                if (ok) cards.setupDone(id) else cards.refresh(listOf(id))
            }
        }
        onDispose { unregister?.invoke() }
    }
    return remember(context, launcher) {
        { widgetId: Int ->
            scope.launch {
                val cards = androidWidgetCards(context)
                val info = withContext(Dispatchers.IO) {
                    runCatching { AppWidgetManager.getInstance(context).getAppWidgetInfo(widgetId) }.getOrNull()
                }
                val configure = info?.configure
                when {
                    info == null -> cards.refresh(listOf(widgetId)) // the app is gone; the card offers to remove itself
                    configure == null -> withContext(Dispatchers.IO) {
                        context.packageManager.getLaunchIntentForPackage(info.provider.packageName)
                    }?.let { if (launchSafeIntent(context, it)) launched.value() }
                    else -> {
                        pending.intValue = widgetId
                        if (!launchWaiting(context, launcher, configureIntent(widgetId, configure))) {
                            val hasBridge = context.findActivity() is HostWidgetConfigureBridge
                            if (startForHost(context, cards.host, widgetId, REQUEST_HOST_RECONFIG_SETUP)) {
                                if (!hasBridge) {
                                    pending.intValue = 0
                                    launched.value()
                                }
                            } else {
                                pending.intValue = 0
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The steps of one add, kept across recompositions; the pending widget is saved state so a recreated screen finishes it. */
private class AdderFlow(
    private val context: Context,
    private val scope: CoroutineScope,
    private val added: State<(Int, String, String?) -> Unit>,
    private val failed: State<(String) -> Unit>,
    private val setupLaunched: State<() -> Unit>,
    private val pendingId: MutableIntState,
    private val pendingProvider: MutableState<String?>,
    private val pendingReplaceCardId: MutableState<String?>,
    private val pendingForceConfigure: MutableState<Boolean>
) {
    lateinit var bindLauncher: ActivityResultLauncher<Intent>
    lateinit var configureLauncher: ActivityResultLauncher<Intent>
    private val cards = androidWidgetCards(context)
    private val manager get() = AppWidgetManager.getInstance(context)

    /** Whether an add is under way, from the tap on: a second tap while the first is allocating does nothing. */
    private var busy = false

    init {
        // A screen recreated in the middle of an add still owns its widget: the clean-up mustn't take it.
        if (pendingId.intValue != 0) cards.holdForAdd(pendingId.intValue)
    }

    fun add(choice: WidgetChoice, replaceCardId: String? = null, forceConfigure: Boolean = false) {
        if (busy || pendingId.intValue != 0) return
        busy = true
        scope.launch {
            val allocated = AtomicInteger(0)
            try {
                val id = withContext(Dispatchers.IO) {
                    runCatching { cards.allocateForAdd() }.getOrNull()?.also { allocated.set(it) }
                }
                if (id == null) {
                    busy = false
                    failed.value(CANT_ADD)
                    return@launch
                }
                pendingId.intValue = id
                pendingProvider.value = choice.provider.flattenToString()
                pendingReplaceCardId.value = replaceCardId
                pendingForceConfigure.value = forceConfigure
                val bound = withContext(Dispatchers.IO) {
                    runCatching { manager.bindAppWidgetIdIfAllowed(id, choice.provider) }.getOrDefault(false)
                }
                if (bound) {
                    configureOrFinish(id)
                    return@launch
                }
                // Android's own question: may this app create widgets (and read what they show)?
                val ask = Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, choice.provider)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, Process.myUserHandle())
                if (context.findActivity() == null) {
                    if (replaceCardId != null) {
                        ask.putExtra(
                            com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.EXTRA_PENDING_REPLACE_CARD_ID,
                            replaceCardId
                        )
                    }
                    if (forceConfigure) {
                        ask.putExtra(
                            com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.EXTRA_PENDING_FORCE_CONFIGURE,
                            true
                        )
                    }
                }
                if (!launchWaiting(context, bindLauncher, ask)) {
                    fail(id, CANT_ADD)
                } else if (context.findActivity() == null) {
                    // Handed off from the -1 overlay to DiscoverActivity; keep the widget id held without deleting on dispose.
                    clear()
                }
            } catch (e: CancellationException) {
                val leak = pendingId.intValue.takeIf { it != 0 } ?: allocated.get()
                if (leak != 0) {
                    clear()
                    cards.remove(leak)
                } else {
                    busy = false
                }
                throw e
            }
        }
    }

    fun onBound(ok: Boolean) {
        val id = pendingId.intValue
        if (id == 0) return
        if (ok) {
            scope.launch {
                try {
                    configureOrFinish(id)
                } catch (e: CancellationException) {
                    if (pendingId.intValue == id) {
                        clear()
                        cards.remove(id)
                    }
                    throw e
                }
            }
        } else {
            fail(id, BIND_REFUSED)
        }
    }

    fun onConfigured(ok: Boolean) {
        val id = pendingId.intValue
        if (id == 0) return
        if (ok) finish(id, needsSetup = false) else fail(id, SETUP_CANCELED)
    }

    /** Releases an uncompleted pending widget when the host screen is disposed without recreation. */
    fun abandon() {
        val id = pendingId.intValue
        if (id != 0) {
            clear()
            cards.remove(id)
        } else {
            busy = false
        }
    }

    /** Runs the widget's setup page when it has one it needs, else finishes the add. */
    private suspend fun configureOrFinish(id: Int) {
        val info = withContext(Dispatchers.IO) { runCatching { manager.getAppWidgetInfo(id) }.getOrNull() }
        if (info == null) {
            fail(id, CANT_ADD)
            return
        }
        val configure = info.configure
        val optional = info.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL != 0
        if (configure == null || (optional && !pendingForceConfigure.value)) {
            finish(id, needsSetup = false)
            return
        }
        val config = configureIntent(id, configure)
        if (context.findActivity() == null) {
            pendingReplaceCardId.value?.let {
                config.putExtra(
                    com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.EXTRA_PENDING_REPLACE_CARD_ID,
                    it
                )
            }
        }
        if (launchWaiting(context, configureLauncher, config)) {
            if (context.findActivity() == null) clear()
            return
        }
        // The setup page isn't exported to other apps: ask Android to open it for the host and await the
        // bridged onActivityResult callback so Cancel releases the widget id and preserves any replaced card.
        val hasBridge = context.findActivity() is HostWidgetConfigureBridge
        if (startForHost(context, cards.host, id, REQUEST_HOST_ADD_SETUP)) {
            if (!hasBridge) {
                setupLaunched.value()
                finish(id, needsSetup = true)
            }
        } else {
            fail(id, CANT_ADD)
        }
    }

    private fun finish(id: Int, needsSetup: Boolean) {
        val provider = pendingProvider.value.orEmpty()
        val replaceCardId = pendingReplaceCardId.value
        clear()
        cards.added(id, needsSetup)
        added.value(id, provider, replaceCardId)
    }

    private fun fail(id: Int, message: String) {
        clear()
        cards.remove(id)
        failed.value(message)
    }

    private fun clear() {
        busy = false
        pendingId.intValue = 0
        pendingProvider.value = null
        pendingReplaceCardId.value = null
        pendingForceConfigure.value = false
    }
}

private fun configureIntent(widgetId: Int, configure: android.content.ComponentName): Intent =
    Intent(AppWidgetManager.ACTION_APPWIDGET_CONFIGURE)
        .setComponent(configure)
        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)

/** Launches [intent] for a result, the Discover screen waiting behind it; false when it couldn't be opened. */
private fun launchWaiting(context: Context, launcher: ActivityResultLauncher<Intent>, intent: Intent): Boolean {
    val screen = context.waitingScreen()
    screen?.waitWhileGranting(true)
    return try {
        launcher.launch(intent)
        true
    } catch (_: RuntimeException) {
        screen?.waitWhileGranting(false)
        false
    }
}

/**
 * Has Android open widget [widgetId]'s non-exported setup page for [host]. Result is delivered back via
 * [HostWidgetConfigureBridge] when hosted by MainActivity/DiscoverActivity.
 */
private fun startForHost(context: Context, host: AppWidgetHost, widgetId: Int, requestCode: Int): Boolean {
    val activity = context.findActivity() ?: return false
    val screen = context.waitingScreen()
    screen?.waitWhileGranting(true)
    return try {
        host.startAppWidgetConfigureActivityForResult(activity, widgetId, 0, requestCode, hostConfigureOptions())
        true
    } catch (_: Exception) {
        screen?.waitWhileGranting(false)
        false
    }
}

/** The screen that closes once out of sight and can be asked to wait behind what it opens. */
private tailrec fun Context.waitingScreen(): WaitsForPermissionGrant? = when (this) {
    is ComesBackContext -> screen
    is WaitsForPermissionGrant -> this
    is ContextWrapper -> baseContext?.waitingScreen()
    else -> null
}
