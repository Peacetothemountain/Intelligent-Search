package com.pixel.intelligentsearch.feature.search.today.cards.widget

import android.annotation.SuppressLint
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import com.pixel.intelligentsearch.core.util.AsyncHandlerWorker
import android.os.Message
import android.os.Messenger
import android.os.Process
import android.os.RemoteException
import android.os.SystemClock
import android.os.TransactionTooLargeException
import android.util.SizeF
import android.widget.RemoteViews
import androidx.compose.ui.graphics.asImageBitmap
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.get
import com.pixel.intelligentsearch.feature.search.today.cards.AppCardData
import com.pixel.intelligentsearch.feature.search.today.cards.AppCardState
import com.pixel.intelligentsearch.feature.search.today.cards.WidgetCards
import com.pixel.intelligentsearch.feature.search.today.cards.WidgetChoice
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/*
 * NG Designs
 */

/** The longest a read keeps the reader process alive. */
private const val READ_CAP_MS = 8_000L

/** How long the reader stays after every card has a trusted read, for a widget's quick second update. */
private const val GRACE_MS = 600L

/** Why a provider is left off the Add card list after reading one of its widgets. */
private const val STATIC = "static"
private const val PICTURE = "picture"

@SuppressLint("StaticFieldLeak") // the application context, which lives as long as the process
@Volatile
private var instance: AndroidWidgetCards? = null

/** Discover's app cards: one instance for the whole process. */
internal fun widgetCards(context: Context): WidgetCards = androidWidgetCards(context)

/** The same instance, with what the add and setup flows need beyond [WidgetCards]. */
internal fun androidWidgetCards(context: Context): AndroidWidgetCards =
    instance ?: synchronized(AndroidWidgetCards::class.java) {
        instance ?: AndroidWidgetCards(context.applicationContext).also { instance = it }
    }

/** Releases cached widget-picker app icons when Discover is hidden or under memory pressure. */
internal fun clearWidgetChoicesCache() {
    instance?.invalidateChoicesCache()
}

internal fun interface CaptureHandle {
    fun cancel()
}

internal open class DiscoverWidgetHost(context: Context, hostId: Int) : AppWidgetHost(context, hostId) {
    private var pendingCapture: ((RemoteViews?) -> Unit)? = null

    open fun releaseViews() {
        clearViews()
    }

    /**
     * Registers a lightweight capture view for [appWidgetId] on this listening host so raw [RemoteViews] updates can
     * be forwarded to `:reader` without inflating widget views in the app process or contending on [WIDGET_HOST_ID].
     * Call on the main thread.
     */
    open fun captureWidget(
        context: Context,
        appWidgetId: Int,
        info: AppWidgetProviderInfo,
        onRemoteViews: (RemoteViews?) -> Unit
    ): CaptureHandle? {
        pendingCapture = onRemoteViews
        return try {
            val view = createView(context, appWidgetId, info)
            runCatching {
                view.updateAppWidgetSize(
                    Bundle(),
                    listOf(SizeF(READ_SIZE_DP.toFloat(), READ_SIZE_DP.toFloat()))
                )
            }
            (view as? CaptureHostView)?.handle
        } finally {
            pendingCapture = null
        }
    }

    override fun onCreateView(
        context: Context,
        appWidgetId: Int,
        appWidget: AppWidgetProviderInfo?
    ): AppWidgetHostView {
        val capture = pendingCapture
        if (capture != null) {
            pendingCapture = null
            return CaptureHostView(context, capture)
        }
        return super.onCreateView(context, appWidgetId, appWidget)
    }

    private class CaptureHostView(
        context: Context,
        callback: (RemoteViews?) -> Unit
    ) : AppWidgetHostView(context) {
        private var onRemoteViews: ((RemoteViews?) -> Unit)? = callback

        val handle = CaptureHandle { onRemoteViews = null }

        override fun updateAppWidget(remoteViews: RemoteViews?) {
            onRemoteViews?.invoke(remoteViews)
        }
    }
}

/**
 * Discover's app cards on Android. Widgets are bound to [host] ([WIDGET_HOST_ID]), and shaped cards are read in the
 * isolated reader process ([WidgetReaderService]), bound only while a read is on (until every card has a trusted read,
 * or [READ_CAP_MS] at most). When no live widget is visible, `:reader` listens on [WIDGET_HOST_ID] directly; while live
 * widgets are visible ([startLive]), the app's already-listening [host] captures raw [RemoteViews] for shaped cards and
 * forwards them to `:reader` via [MSG_READ_VIEWS] so shaped cards refresh promptly without host contention. What comes
 * back is judged by [applyRead] and kept in a few KB of JSON in app-private, no-backup storage, so a card shows its
 * last good values at once. All state lives on one background thread, so nothing here touches the main thread but the
 * [cards] flow and [host] callbacks.
 */
internal class AndroidWidgetCards(
    private val app: Context,
    private val hostFactory: (Context, Int) -> DiscoverWidgetHost = ::DiscoverWidgetHost
) : WidgetCards {
    private enum class ReaderMode { NONE, HOST, VIEWS }

    // Replies Messenger is initialized in onPrepared on the worker looper before any queued task runs.
    private var replies: Messenger? = null
    private val worker = AsyncHandlerWorker("discover-widgets", Process.THREAD_PRIORITY_BACKGROUND) { looper ->
        replies = Messenger(Handler(looper) { msg -> onReply(msg); true })
    }
    private val workerExecutor = Executor { worker.post(it) }
    private val cacheFile by lazy { File(app.noBackupFilesDir, "discover_app_cards.json") }

    private val hostLazy = lazy { hostFactory(app, WIDGET_HOST_ID) }

    /**
     * Discover's widget host in this process: for adding and removing cards, and for showing full app cards as their live
     * widgets ([startLive]) while Discover is open.
     */
    val host: AppWidgetHost get() = hostLazy.value

    private val main = Handler(Looper.getMainLooper())

    /** How many live widgets are showing; main thread only. */
    private var liveUsers = 0
    @Volatile
    private var liveGen = 0
    @Volatile
    private var hostListening = false

    /** Live widget ids currently mounted on [host], main thread only, so capture views never overwrite a live view. */
    private val liveWidgetCounts = HashMap<Int, Int>()

    /** Active shaped-card capture views registered on the live [host]; main thread only. */
    private val activeCaptures = HashMap<Int, CaptureHandle>()

    /** Incremented when [stopLive] clears host views so a still-composed [LiveWidget] rebinds on resume. Main thread. */
    var clearGeneration: Int = 0
        private set

    /** Whether live widgets are showing: shaped reads route through [host] capture instead of `:reader` listening. */
    @Volatile
    private var liveOn = false

    /** Reads waiting briefly during a host-listening handoff; drained once listening starts or stops. Worker only. */
    private val deferred = LinkedHashSet<Int>()
    private var readerDeathRetries = 0
    private var deferredRetryScheduled = false
    private var viewsRebindScheduled = false
    private var readerWasConnected = false
    private var lastConnectedUnbindElapsedMs = 0L
    private var pendingBindMode: ReaderMode = ReaderMode.NONE

    private val retryDeferred = Runnable {
        deferredRetryScheduled = false
        if ((liveOn && !hostListening) || deferred.isEmpty()) return@Runnable
        val ids = deferred.toList()
        deferred.clear()
        refreshNow(ids)
    }

    private val delayedViewsBind = Runnable {
        viewsRebindScheduled = false
        val targetMode = pendingBindMode
        pendingBindMode = ReaderMode.NONE
        if (readerMode != ReaderMode.NONE) return@Runnable
        when (targetMode) {
            ReaderMode.VIEWS -> if (liveOn && pendingRemoteViews.isNotEmpty()) bindNow(ReaderMode.VIEWS)
            ReaderMode.HOST -> if (!liveOn && awaiting.isNotEmpty()) bindNow(ReaderMode.HOST)
            ReaderMode.NONE -> if (liveOn && pendingRemoteViews.isNotEmpty()) bindNow(ReaderMode.VIEWS)
        }
    }

    private fun scheduleDeferredRetry() {
        if ((liveOn && !hostListening) || deferred.isEmpty() || deferredRetryScheduled) return
        if (readerDeathRetries >= 2) return
        readerDeathRetries++
        deferredRetryScheduled = true
        worker.postDelayed(retryDeferred, 450L)
    }

    /**
     * A live widget starts showing. The first starts the host listening, so every live widget gets its app's updates
     * and its buttons work. Any host-listening reader is unbound first so [host.startListening] takes ownership of
     * [WIDGET_HOST_ID], and once listening is active, pending shaped-card refreshes immediately capture through [host].
     * Main thread.
     */
    fun startLive(widgetId: Int = 0) {
        if (widgetId != 0) {
            liveWidgetCounts[widgetId] = (liveWidgetCounts[widgetId] ?: 0) + 1
            activeCaptures.remove(widgetId)?.cancel()
        }
        if (liveUsers++ > 0) return
        liveOn = true
        val gen = ++liveGen
        worker.post {
            val wasHostListening = unbind(deferAwaiting = true)
            val start = Runnable {
                if (liveUsers > 0 && liveGen == gen && !hostListening) {
                    hostListening = runCatching { hostLazy.value.startListening() }.isSuccess
                    if (hostListening) {
                        worker.post { onLiveHostListening(gen) }
                    }
                }
            }
            // A reader let go just now stops listening from its own process; listen after it has.
            if (wasHostListening) main.postDelayed(start, 450) else main.post(start)
        }
    }

    /** A live widget stops showing; the last stops the host listening, clears retained views, and resumes any unfinished reads in `:reader`. Main thread. */
    fun stopLive(widgetId: Int = 0) {
        if (widgetId != 0) {
            val next = (liveWidgetCounts[widgetId] ?: 0) - 1
            if (next <= 0) liveWidgetCounts.remove(widgetId) else liveWidgetCounts[widgetId] = next
        }
        if (liveUsers == 0 || --liveUsers > 0) return
        liveOn = false
        liveGen++
        cancelAllCapturesOnMain()
        if (hostListening) {
            hostListening = false
            runCatching { hostLazy.value.stopListening() }
        }
        if (hostLazy.isInitialized()) {
            runCatching { hostLazy.value.releaseViews() }
            clearGeneration++
        }
        worker.post {
            if (liveOn) return@post
            val pending = LinkedHashSet<Int>()
            pending.addAll(deferred)
            deferred.clear()
            if (readerMode == ReaderMode.VIEWS || liveCapturing.isNotEmpty()) {
                pending.addAll(awaiting)
                unbind(deferAwaiting = false)
            }
            if (pending.isNotEmpty()) {
                refreshNow(pending.toList())
            }
        }
    }

    private val manager: AppWidgetManager get() = AppWidgetManager.getInstance(app)

    private val state = MutableStateFlow<Map<Int, AppCardData>>(emptyMap())
    override val cards: StateFlow<Map<Int, AppCardData>> = state.asStateFlow()

    // Cached widget picker choices, invalidated automatically when installed packages or learned verdicts change.
    private val packageEpoch = AtomicInteger(0)
    private val packageWatcherRegistered = AtomicBoolean(false)
    @Volatile
    private var packageWatcher: BroadcastReceiver? = null
    private val choicesCacheLock = Any()
    private var cachedChoicesEpoch = -1
    private var cachedChoicesVerdicts: Set<String> = emptySet()
    private var cachedChoices: List<WidgetChoice>? = null

    // Everything below is touched on the worker thread only.
    private val records = HashMap<Int, CardRecord>()
    private val verdicts = HashMap<String, String>()
    @Volatile
    private var connection: ServiceConnection? = null
    private var reader: Messenger? = null
    private var readerMode = ReaderMode.NONE
    private val awaiting = LinkedHashSet<Int>()
    private val liveCapturing = LinkedHashSet<Int>()
    private val pendingRemoteViews = LinkedHashMap<Int, RemoteViews?>()
    private val cap = Runnable { unbind(deferAwaiting = false) }
    private val grace = Runnable { unbind(deferAwaiting = false) }
    private val save = Runnable { writeCache() }

    init {
        worker.post { readCache() }
    }

    override fun refresh(widgetIds: Collection<Int>) {
        val ids = widgetIds.toList()
        if (ids.isNotEmpty()) worker.post { refreshNow(ids) }
    }

    private suspend fun snapshotVerdicts(): Set<String> {
        val snapshot = CompletableDeferred<Set<String>>()
        if (!worker.post { snapshot.complete(verdicts.keys.toHashSet()) }) return emptySet()
        return withTimeoutOrNull(2_000L) { snapshot.await() }.orEmpty()
    }

    private fun ensurePackageWatcherRegistered() {
        if (!packageWatcherRegistered.compareAndSet(false, true)) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                invalidateChoicesCache()
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }
        val registered = runCatching {
            ContextCompat.registerReceiver(app, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            true
        }.getOrDefault(false)
        if (registered) {
            packageWatcher = receiver
        } else {
            packageWatcherRegistered.set(false)
        }
    }

    /** Clears cached [choices] so the next call re-queries installed widget providers. */
    internal fun invalidateChoicesCache() {
        packageEpoch.incrementAndGet()
        synchronized(choicesCacheLock) {
            cachedChoices = null
            cachedChoicesEpoch = -1
            cachedChoicesVerdicts = emptySet()
        }
    }

    override suspend fun choices(): List<WidgetChoice> {
        ensurePackageWatcherRegistered()
        val excluded = snapshotVerdicts()
        val hiddenApps = SettingsManager.storedPrefs(app)[SettingsManager.HIDDEN_APPS]
        val epoch = packageEpoch.get()
        synchronized(choicesCacheLock) {
            val existing = cachedChoices
            if (existing != null && cachedChoicesEpoch == epoch && cachedChoicesVerdicts == excluded) {
                return if (hiddenApps.isEmpty()) existing else existing.filterNot { it.packageName in hiddenApps }
            }
        }
        val computed = withContext(Dispatchers.IO) {
            val pm = app.packageManager
            val launchable = HashMap<String, Boolean>()
            val appLabels = HashMap<String, String>()
            val icons = HashMap<String, androidx.compose.ui.graphics.ImageBitmap?>()
            val providers = runCatching { manager.getInstalledProvidersForProfile(Process.myUserHandle()) }.getOrDefault(emptyList())
            if (providers.isNotEmpty()) com.pixel.intelligentsearch.App.markExternalAppResourcesLoaded()
            val out = ArrayList<WidgetChoice>(providers.size)
            for (info in providers) {
                val pkg = info.provider.packageName
                if (pkg == app.packageName) continue
                if (info.provider.flattenToString() in excluded) continue
                if (info.widgetCategory and AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN == 0) continue
                if (info.widgetCategory and AppWidgetProviderInfo.WIDGET_CATEGORY_SEARCHBOX != 0) continue
                val simpleName = info.provider.className.substringAfterLast('.')
                if (SEARCH_OR_SHORTCUT_CLASS.containsMatchIn(simpleName)) continue
                if (!launchable.getOrPut(pkg) { pm.getLaunchIntentForPackage(pkg) != null }) continue
                val rawLabel = runCatching { info.loadLabel(pm) }.getOrNull().orEmpty()
                if (SEARCH_OR_SHORTCUT_LABEL.containsMatchIn(rawLabel)) continue
                // Render directly at AppIcon's 36 dp size and skip per-app HSV accent extraction (AppIcon fills the circle).
                val icon = icons.getOrPut(pkg) { iconBitmap(app, pkg, dp = 36)?.asImageBitmap() }
                val appName = appLabels.getOrPut(pkg) { appLabel(pm, pkg) }
                out += WidgetChoice(
                    provider = info.provider,
                    packageName = pkg,
                    appLabel = appName,
                    widgetLabel = cleanText(rawLabel),
                    accent = NEUTRAL_ACCENT,
                    icon = icon,
                    providerInfo = info
                )
            }
            out.sortWith(compareBy(String.CASE_INSENSITIVE_ORDER, WidgetChoice::appLabel).thenBy(String.CASE_INSENSITIVE_ORDER, WidgetChoice::widgetLabel))
            out.toList()
        }
        synchronized(choicesCacheLock) {
            if (packageEpoch.get() == epoch) {
                cachedChoices = computed
                cachedChoicesEpoch = epoch
                cachedChoicesVerdicts = excluded
            }
        }
        return if (hiddenApps.isEmpty()) computed else computed.filterNot { it.packageName in hiddenApps }
    }

    /** Widget ids allocated for an add that hasn't finished: [keepOnly] leaves them be. */
    private val adding = java.util.Collections.synchronizedSet(HashSet<Int>())

    /** Ref-counted widget ids held during an active Edit Mode session so Undo/Reset can never unbind them. */
    private val sessionHeld = HashMap<Int, Int>()

    /** Allocates a widget id for an add, held from [keepOnly] until [added] or [remove]. Blocking. */
    fun allocateForAdd(): Int = host.allocateAppWidgetId().also { adding += it }

    /** Holds [widgetId], an add's that a recreated screen is finishing, from [keepOnly]. */
    fun holdForAdd(widgetId: Int) {
        adding += widgetId
    }

    /** Releases a pending add/configure hold on [widgetId] when the widget is already tracked in layout. */
    fun releaseAddHold(widgetId: Int) {
        adding -= widgetId
    }

    /** Protects [widgetId] from cross-host [keepOnly] cleanup while an Edit Mode session can still Undo/Reset it. */
    fun holdForEditSession(widgetId: Int) {
        if (widgetId == 0) return
        synchronized(sessionHeld) {
            sessionHeld[widgetId] = (sessionHeld[widgetId] ?: 0) + 1
        }
    }

    /** Releases one Edit Mode session hold on [widgetId]. */
    fun releaseEditSessionHold(widgetId: Int) {
        if (widgetId == 0) return
        synchronized(sessionHeld) {
            val next = (sessionHeld[widgetId] ?: 0) - 1
            if (next <= 0) sessionHeld.remove(widgetId) else sessionHeld[widgetId] = next
        }
    }

    override fun keepOnly(widgetIds: Set<Int>) {
        worker.post {
            val held = HashSet<Int>()
            synchronized(adding) { held.addAll(adding) }
            synchronized(sessionHeld) { held.addAll(sessionHeld.keys) }
            val bound = runCatching { host.appWidgetIds.toList() }.getOrDefault(emptyList())
            for (id in bound) {
                if (id !in widgetIds && id !in held) runCatching { host.deleteAppWidgetId(id) }
            }
            deferred.removeAll { it !in widgetIds && it !in held }
            awaiting.removeAll { it !in widgetIds && it !in held }
            val droppedCaptures = liveCapturing.filter { it !in widgetIds && it !in held }
            if (droppedCaptures.isNotEmpty()) {
                liveCapturing.removeAll(droppedCaptures.toSet())
                droppedCaptures.forEach(pendingRemoteViews::remove)
                main.post { droppedCaptures.forEach { activeCaptures.remove(it)?.cancel() } }
            }
            if (records.keys.removeAll { it !in widgetIds && it !in held }) publish()
        }
    }

    override fun remove(widgetId: Int) {
        adding -= widgetId
        val heldElsewhere = synchronized(sessionHeld) { (sessionHeld[widgetId] ?: 0) > 0 }
        if (heldElsewhere) return
        worker.post {
            val stillHeld = synchronized(sessionHeld) { (sessionHeld[widgetId] ?: 0) > 0 }
            if (stillHeld) return@post
            records.remove(widgetId)
            awaiting.remove(widgetId)
            deferred.remove(widgetId)
            if (liveCapturing.remove(widgetId)) {
                pendingRemoteViews.remove(widgetId)
                main.post { activeCaptures.remove(widgetId)?.cancel() }
            }
            publish()
            runCatching { host.deleteAppWidgetId(widgetId) }
        }
    }

    /**
     * A card was just added for [widgetId]: seeds an immediate placeholder into [cards] so shaped replacements never
     * transiently disappear from the grid before the background worker reads the widget, then reads it off-main.
     */
    fun added(widgetId: Int, needsSetup: Boolean) {
        val placeholder = AppCardData(
            widgetId = widgetId,
            packageName = "",
            appLabel = "",
            widgetLabel = "",
            accent = NEUTRAL_ACCENT,
            state = if (needsSetup) AppCardState.SETUP else AppCardState.UPDATING,
            model = null,
            updatedAt = 0L
        )
        state.update { current -> if (widgetId in current) current else current + (widgetId to placeholder) }
        worker.post {
            runCatching { manager.getAppWidgetInfo(widgetId) }.getOrNull()?.let { info ->
                records[widgetId] = newRecord(widgetId, info).let { r ->
                    if (needsSetup) r.copy(needsSetup = true, data = r.data.copy(state = AppCardState.SETUP)) else r
                }
                publish()
            }
            adding -= widgetId
            refreshNow(listOf(widgetId))
        }
    }

    /** The widget's setup was finished in its app: no longer waiting for it, and read again. */
    fun setupDone(widgetId: Int) {
        worker.post {
            records[widgetId]?.let { r ->
                val state = if (r.data.model != null) AppCardState.STALE else AppCardState.UPDATING
                records[widgetId] = r.copy(needsSetup = false, data = r.data.copy(state = state))
                publish()
            }
            refreshNow(listOf(widgetId))
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Reading

    private fun onLiveHostListening(gen: Int) {
        if (!liveOn || !hostListening || liveGen != gen) return
        if (deferred.isEmpty()) return
        val ids = deferred.toList()
        deferred.clear()
        refreshNow(ids)
    }

    private fun refreshNow(ids: List<Int>) {
        val pm = app.packageManager
        val hiddenApps = SettingsManager.storedPrefs(app)[SettingsManager.HIDDEN_APPS]
        val toRead = ArrayList<Pair<Int, AppWidgetProviderInfo>>()
        for (id in ids) {
            val info = runCatching { manager.getAppWidgetInfo(id) }.getOrNull()
            if (info != null && info.provider.packageName in hiddenApps) {
                // Keep hidden apps' persisted widget records untouched without refreshing or marking removed.
                continue
            }
            val installed = info != null && runCatching { pm.getApplicationInfo(info.provider.packageName, 0) }.isSuccess
            val record = records[id]
            if (info == null || !installed) {
                // The app is gone (or the widget with it): forget what was read, and let the card offer to remove itself.
                val gone = record ?: CardRecord(
                    AppCardData(id, info?.provider?.packageName.orEmpty(), "", "", NEUTRAL_ACCENT, AppCardState.REMOVED, null, 0),
                    info?.provider?.flattenToString().orEmpty()
                )
                records[id] = applyRead(gone, SnapCandidate(ReadVerdict.REMOVED), System.currentTimeMillis()) ?: gone
                continue
            }
            if (record == null) records[id] = newRecord(id, info)
            toRead += id to info
        }
        publish()
        if (toRead.isEmpty()) return
        val readIds = toRead.map { it.first }
        if (liveOn) {
            if (!hostListening) {
                deferred += readIds
                return
            }
            val gen = liveGen
            awaiting += readIds
            liveCapturing += readIds
            worker.removeCallbacks(grace)
            restartCap()
            main.post { captureWidgetsOnMain(gen, toRead) }
            return
        }
        if (readerMode == ReaderMode.VIEWS) {
            val prev = awaiting.toList()
            unbind(deferAwaiting = false)
            awaiting += prev
        }
        awaiting += readIds
        worker.removeCallbacks(grace)
        restartCap()
        val r = reader
        if (r != null && readerMode == ReaderMode.HOST) sendRead(r, readIds) else bind(ReaderMode.HOST)
    }

    private fun captureWidgetsOnMain(gen: Int, widgets: List<Pair<Int, AppWidgetProviderInfo>>) {
        if (!liveOn || !hostListening || liveGen != gen) return
        for ((id, info) in widgets) {
            if (liveWidgetCounts.containsKey(id)) continue
            activeCaptures.remove(id)?.cancel()
            val handle = runCatching {
                hostLazy.value.captureWidget(app, id, info) { rv ->
                    onCapturedRemoteViews(gen, id, rv)
                }
            }.getOrNull()
            if (handle != null) {
                activeCaptures[id] = handle
            }
        }
    }

    private fun cancelAllCapturesOnMain() {
        activeCaptures.values.forEach { it.cancel() }
        activeCaptures.clear()
    }

    private fun onCapturedRemoteViews(gen: Int, id: Int, rv: RemoteViews?) {
        worker.post {
            if (!liveOn || liveGen != gen || id !in liveCapturing) return@post
            val r = reader
            if (r != null && readerMode == ReaderMode.VIEWS) {
                sendReadViews(r, id, rv)
            } else {
                pendingRemoteViews[id] = rv
                val wasHostMode = readerMode == ReaderMode.HOST
                if (wasHostMode) {
                    val savedAwaiting = awaiting.toList()
                    val savedCapturing = liveCapturing.toList()
                    val savedRv = LinkedHashMap(pendingRemoteViews)
                    unbind(deferAwaiting = false, cancelCaptures = false)
                    awaiting += savedAwaiting
                    liveCapturing += savedCapturing
                    pendingRemoteViews.putAll(savedRv)
                    restartCap()
                    // Wait past WidgetReaderService.onDestroy()'s Process.killProcess so the fresh bind isn't torn down.
                    if (!viewsRebindScheduled) {
                        viewsRebindScheduled = true
                        pendingBindMode = ReaderMode.VIEWS
                        worker.postDelayed(delayedViewsBind, 450L)
                    }
                } else if (!viewsRebindScheduled) {
                    bind(ReaderMode.VIEWS)
                }
            }
        }
    }

    private fun newRecord(id: Int, info: AppWidgetProviderInfo): CardRecord {
        val pm = app.packageManager
        val pkg = info.provider.packageName
        return CardRecord(
            AppCardData(
                widgetId = id,
                packageName = pkg,
                appLabel = appLabel(pm, pkg),
                widgetLabel = cleanText(runCatching { info.loadLabel(pm) }.getOrNull()),
                accent = appAccent(app, pkg),
                state = AppCardState.UPDATING,
                model = null,
                updatedAt = 0
            ),
            provider = info.provider.flattenToString()
        )
    }

    private fun onReply(msg: Message) {
        val data: Bundle = msg.data
        when (msg.what) {
            MSG_CARD -> {
                val id = data.getInt(KEY_ID)
                val verdict = runCatching { ReadVerdict.valueOf(data.getString(KEY_VERDICT).orEmpty()) }.getOrNull() ?: return
                val read = SnapCandidate(verdict, SnapCodec.decode(data.getString(KEY_MODEL)), data.getString(KEY_FP).orEmpty().take(16))
                val record = records[id] ?: return
                learn(record, read)
                applyRead(record, read, System.currentTimeMillis())?.let {
                    records[id] = it
                    publish()
                }
                // A trusted answer (or a final one) ends the wait for this card; anything else waits for a better read.
                if (verdict == ReadVerdict.GOOD || verdict == ReadVerdict.SETUP || verdict == ReadVerdict.REMOVED) awaiting.remove(id)
            }
        }
        maybeDone()
    }

    /** Learns from [read] which providers to leave off the Add card list: those that never show more than a picture or their placeholder. */
    private fun learn(record: CardRecord, read: SnapCandidate) {
        val provider = record.provider
        val before = verdicts[provider]
        when {
            read.verdict == ReadVerdict.GOOD -> verdicts.remove(provider)
            record.data.model != null -> Unit
            read.verdict == ReadVerdict.INITIAL -> verdicts[provider] = STATIC
            read.verdict == ReadVerdict.PICTURE -> verdicts[provider] = PICTURE
        }
        if (verdicts[provider] != before) {
            invalidateChoicesCache()
            scheduleSave()
        }
    }

    private fun sendRead(to: Messenger, ids: Collection<Int>) {
        send(to, Message.obtain(null, MSG_READ).apply { data = Bundle().apply { putIntArray(KEY_IDS, ids.toIntArray()) } })
    }

    private fun sendReadViews(to: Messenger, id: Int, rv: RemoteViews?) {
        val msg = Message.obtain(null, MSG_READ_VIEWS).apply {
            data = Bundle().apply {
                putInt(KEY_ID, id)
                if (rv != null) putParcelable(KEY_REMOTE_VIEWS, rv)
            }
        }
        send(to, msg)
    }

    private fun send(to: Messenger, message: Message) {
        message.replyTo = replies
        try {
            to.send(message)
        } catch (_: TransactionTooLargeException) {
            // Drop an oversized single RemoteViews payload without disrupting other cards' reads.
        } catch (_: RemoteException) {
            val canRetryNow = !(liveOn && !hostListening)
            unbind(deferAwaiting = true)
            if (canRetryNow) scheduleDeferredRetry()
        }
    }

    private fun bind(mode: ReaderMode) {
        if (connection != null) return
        val lastKill = lastConnectedUnbindElapsedMs
        if (lastKill > 0L) {
            val elapsed = SystemClock.elapsedRealtime() - lastKill
            if (elapsed in 0L until 450L) {
                pendingBindMode = mode
                if (!viewsRebindScheduled) {
                    viewsRebindScheduled = true
                    worker.postDelayed(delayedViewsBind, 450L - elapsed)
                }
                return
            }
        }
        bindNow(mode)
    }

    private fun bindNow(mode: ReaderMode) {
        if (connection != null) return
        readerMode = mode
        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                if (connection !== this || service == null) return
                readerWasConnected = true
                readerDeathRetries = 0
                val r = Messenger(service)
                reader = r
                when (readerMode) {
                    ReaderMode.HOST -> if (awaiting.isNotEmpty()) sendRead(r, awaiting)
                    ReaderMode.VIEWS -> if (pendingRemoteViews.isNotEmpty()) {
                        val batch = pendingRemoteViews.entries.map { it.key to it.value }
                        pendingRemoteViews.clear()
                        for ((id, rv) in batch) {
                            if (reader !== r) break
                            sendReadViews(r, id, rv)
                        }
                    }
                    ReaderMode.NONE -> Unit
                }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                if (connection === this) {
                    reader = null
                    if (awaiting.isNotEmpty()) {
                        val canRetryNow = !(liveOn && !hostListening)
                        unbind(deferAwaiting = true)
                        if (canRetryNow) scheduleDeferredRetry()
                    }
                }
            }

            override fun onBindingDied(name: ComponentName?) {
                if (connection === this) {
                    val canRetryNow = !(liveOn && !hostListening)
                    unbind(deferAwaiting = true)
                    if (canRetryNow) scheduleDeferredRetry()
                }
            }

            override fun onNullBinding(name: ComponentName?) {
                if (connection === this) unbind(deferAwaiting = false)
            }
        }
        connection = conn
        val bound = runCatching {
            app.bindService(Intent(app, WidgetReaderService::class.java), Context.BIND_AUTO_CREATE, workerExecutor, conn)
        }.getOrDefault(false)
        if (!bound) unbind(deferAwaiting = false)
    }

    private fun restartCap() {
        worker.removeCallbacks(cap)
        worker.postDelayed(cap, READ_CAP_MS)
    }

    private fun maybeDone() {
        if ((connection != null || liveCapturing.isNotEmpty()) && awaiting.isEmpty()) {
            worker.removeCallbacks(grace)
            worker.postDelayed(grace, GRACE_MS)
        }
    }

    /**
     * Lets the reader go; its process ends with it. Returns true when a host-listening reader was unbound (so
     * [startLive] should wait briefly before calling [AppWidgetHost.startListening]). When [deferAwaiting] is true,
     * any widget ids still awaiting a trusted read are saved in [deferred] so they resume once the next host takes over.
     */
    private fun unbind(deferAwaiting: Boolean = true, cancelCaptures: Boolean = true): Boolean {
        worker.removeCallbacks(cap)
        worker.removeCallbacks(grace)
        worker.removeCallbacks(delayedViewsBind)
        viewsRebindScheduled = false
        pendingBindMode = ReaderMode.NONE
        val wasHostMode = connection != null && readerMode == ReaderMode.HOST
        val wasConnected = readerWasConnected
        readerWasConnected = false
        val conn = connection
        connection = null
        reader = null
        readerMode = ReaderMode.NONE
        pendingRemoteViews.clear()
        if (liveCapturing.isNotEmpty()) {
            liveCapturing.clear()
            if (cancelCaptures) main.post { cancelAllCapturesOnMain() }
        }
        if (deferAwaiting && awaiting.isNotEmpty()) deferred.addAll(awaiting)
        awaiting.clear()
        if (conn != null) {
            if (wasConnected) lastConnectedUnbindElapsedMs = SystemClock.elapsedRealtime()
            runCatching { app.unbindService(conn) }
        }
        return wasHostMode
    }

    /** Stops the worker thread; for isolated test instances only. */
    internal fun shutdownForTest() {
        packageWatcher?.let { br ->
            packageWatcher = null
            packageWatcherRegistered.set(false)
            runCatching { app.unregisterReceiver(br) }
        }
        worker.removeCallbacksAndMessages(null)
        main.removeCallbacksAndMessages(null)
        activeCaptures.values.forEach { it.cancel() }
        activeCaptures.clear()
        liveWidgetCounts.clear()
        worker.quitSafely()
    }

    // ---------------------------------------------------------------------------------------------------------------
    // The cache: app-private, no-backup storage, a few KB.

    private fun publish() {
        state.value = records.mapValues { it.value.data }
        scheduleSave()
    }

    private fun scheduleSave() {
        worker.removeCallbacks(save)
        worker.postDelayed(save, 300)
    }

    private fun readCache() {
        val json = runCatching { if (cacheFile.exists()) JSONObject(cacheFile.readText()) else null }.getOrNull() ?: return
        json.optJSONArray("cards")?.let { list ->
            for (i in 0 until list.length()) {
                val o = list.optJSONObject(i) ?: continue
                val record = decodeRecord(o) ?: continue
                records.putIfAbsent(record.data.widgetId, record)
            }
        }
        json.optJSONObject("verdicts")?.let { v -> v.keys().forEach { k -> v.optString(k).takeIf { it == STATIC || it == PICTURE }?.let { verdicts[k] = it } } }
        // What was read from an app uninstalled since goes now, not when Discover next opens.
        val pm = app.packageManager
        var dropped = false
        for ((id, r) in records.toList()) {
            val pkg = r.data.packageName
            if (r.data.model != null && pkg.isNotEmpty() && runCatching { pm.getApplicationInfo(pkg, 0) }.isFailure) {
                records[id] = applyRead(r, SnapCandidate(ReadVerdict.REMOVED), System.currentTimeMillis()) ?: r
                dropped = true
            }
        }
        state.value = records.mapValues { it.value.data }
        if (dropped) scheduleSave()
    }

    private fun writeCache() {
        val json = JSONObject()
            .put("v", 1)
            .put("cards", JSONArray().apply { records.values.forEach { put(encodeRecord(it)) } })
            .put("verdicts", JSONObject().apply { verdicts.forEach { (k, v) -> put(k, v) } })
        val tmp = File(cacheFile.parentFile, cacheFile.name + ".tmp")
        try {
            tmp.writeText(json.toString())
            if (!tmp.renameTo(cacheFile)) tmp.delete()
        } catch (_: Exception) {
            tmp.delete()
        }
    }

    private fun encodeRecord(r: CardRecord): JSONObject = JSONObject().apply {
        val d = r.data
        put("id", d.widgetId)
        put("provider", r.provider)
        put("package", d.packageName)
        put("app", d.appLabel)
        put("widget", d.widgetLabel)
        put("accent", d.accent)
        put("state", d.state.name)
        d.model?.let { put("model", SnapCodec.encode(it, withFrom = false)) }
        put("at", d.updatedAt)
        if (r.fingerprint.isNotEmpty()) put("fp", r.fingerprint)
        r.pendingKey?.let { put("pendingKey", it); put("pendingAt", r.pendingAt) }
        if (r.needsSetup) put("setup", true)
    }

    private fun decodeRecord(o: JSONObject): CardRecord? {
        val id = o.optInt("id", 0).takeIf { it != 0 } ?: return null
        val model = SnapCodec.decode(o.optJSONObject("model"))
        var state = runCatching { AppCardState.valueOf(o.optString("state")) }.getOrDefault(AppCardState.UPDATING)
        if (model == null && (state == AppCardState.READY || state == AppCardState.STALE)) state = AppCardState.UPDATING
        return CardRecord(
            data = AppCardData(
                widgetId = id,
                packageName = o.optString("package").take(255),
                appLabel = cleanText(o.optString("app")),
                widgetLabel = cleanText(o.optString("widget")),
                accent = o.optInt("accent", NEUTRAL_ACCENT),
                state = state,
                model = model,
                updatedAt = o.optLong("at")
            ),
            provider = o.optString("provider").take(512),
            fingerprint = o.optString("fp").take(16),
            pendingKey = if (o.has("pendingKey")) o.optString("pendingKey").take(256) else null,
            pendingAt = o.optLong("pendingAt"),
            needsSetup = o.optBoolean("setup")
        )
    }

    private companion object {
        fun appLabel(pm: PackageManager, pkg: String): String = cleanText(
            runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)) }.getOrNull() ?: pkg
        )

        val SEARCH_OR_SHORTCUT_LABEL = Regex("(?i)\\b(search|shortcuts?)\\b")
        val SEARCH_OR_SHORTCUT_CLASS = Regex("Search|Shortcut|QuickAction")
    }
}
