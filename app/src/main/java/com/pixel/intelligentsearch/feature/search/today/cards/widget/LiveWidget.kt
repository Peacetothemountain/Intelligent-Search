package com.pixel.intelligentsearch.feature.search.today.cards.widget

import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.res.Configuration
import android.os.Bundle
import android.util.SizeF
import android.view.ContextThemeWrapper
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.pixel.intelligentsearch.R
import com.pixel.intelligentsearch.core.util.findActivity
import com.pixel.intelligentsearch.feature.search.today.CARD_ALPHA
import com.pixel.intelligentsearch.feature.search.today.cards.shape.CoveredBox
import java.lang.ref.WeakReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/*
 * An app card as its full card: the app's own widget, live, as a launcher shows it. It updates as the app updates it
 * and its buttons work (a music widget plays and skips). Told its size as the user resizes it, so widgets that change
 * their layout with their size do.
 *
 * NG Designs
 */

/** A full card's corners, as the page's other cards have. */
private val LiveShape = RoundedCornerShape(24.dp)

/**
 * Application-scoped themed context for [android.appwidget.AppWidgetHost.createView] so the singleton host never
 * retains an [android.app.Activity] or [android.app.Service]. While the host view is attached, launches delegate
 * weakly to the live host context (preserving [com.pixel.intelligentsearch.core.system.ComesBackContext] and
 * Activity task behavior) and fall back to the application context with [Intent.FLAG_ACTIVITY_NEW_TASK].
 */
internal class LiveWidgetContext(
    base: Context,
    themeResId: Int,
    hostContext: Context?
) : ContextThemeWrapper(base, themeResId) {
    @Volatile
    private var hostRef: WeakReference<Context>? = hostContext?.let(::WeakReference)

    fun updateHost(hostContext: Context?) {
        hostRef = hostContext?.let(::WeakReference)
    }

    fun clearHost() {
        hostRef = null
    }

    private fun activeHost(): Context? {
        val host = hostRef?.get() ?: return null
        val activity = host.findActivity()
        if (activity != null && (activity.isDestroyed || activity.isFinishing)) return null
        return host
    }

    private fun withTaskFlagIfNeeded(target: Context, intent: Intent?): Intent? {
        if (intent == null || target.findActivity() != null) return intent
        if (intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0) return intent
        return Intent(intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    override fun startActivity(intent: Intent?) {
        val host = activeHost()
        if (host != null) {
            host.startActivity(withTaskFlagIfNeeded(host, intent))
        } else {
            super.startActivity(withTaskFlagIfNeeded(baseContext, intent))
        }
    }

    override fun startActivity(intent: Intent?, options: Bundle?) {
        val host = activeHost()
        if (host != null) {
            host.startActivity(withTaskFlagIfNeeded(host, intent), options)
        } else {
            super.startActivity(withTaskFlagIfNeeded(baseContext, intent), options)
        }
    }

    override fun startIntentSender(
        intent: IntentSender?,
        fillInIntent: Intent?,
        flagsMask: Int,
        flagsValues: Int,
        extraFlags: Int
    ) {
        val host = activeHost()
        if (host != null) {
            host.startIntentSender(intent, fillInIntent, flagsMask, flagsValues, extraFlags)
        } else {
            super.startIntentSender(intent, fillInIntent, flagsMask, flagsValues, extraFlags)
        }
    }

    override fun startIntentSender(
        intent: IntentSender?,
        fillInIntent: Intent?,
        flagsMask: Int,
        flagsValues: Int,
        extraFlags: Int,
        options: Bundle?
    ) {
        val host = activeHost()
        if (host != null) {
            host.startIntentSender(intent, fillInIntent, flagsMask, flagsValues, extraFlags, options)
        } else {
            super.startIntentSender(intent, fillInIntent, flagsMask, flagsValues, extraFlags, options)
        }
    }
}

/** Builds an application-scoped themed context matching [source]'s configuration without capturing an Activity/Service. */
internal fun liveWidgetContext(source: Context): LiveWidgetContext {
    val app = source.applicationContext ?: source
    val sourceConfig = source.resources.configuration
    val base = if (sourceConfig != app.resources.configuration) {
        runCatching { app.createConfigurationContext(Configuration(sourceConfig)) }.getOrDefault(app)
    } else {
        app
    }
    return LiveWidgetContext(base, R.style.Theme_IntelligentSearch, source)
}

/**
 * The live widget [widgetId], filling [modifier]'s bounds as it draws itself on a home screen, cut to the card's
 * rounded corners. A [private] card is covered until [revealed]. Host listening is gated on [active] and
 * [Lifecycle.State.STARTED]. [onGone] draws instead when the widget no longer exists (its app was removed).
 */
@Composable
internal fun LiveWidget(
    widgetId: Int,
    modifier: Modifier = Modifier,
    private: Boolean = false,
    revealed: Boolean = false,
    active: Boolean = true,
    editTitle: String? = null,
    hiddenApps: Set<String> = emptySet(),
    onGone: @Composable (Modifier) -> Unit
) {
    val context = LocalContext.current
    val appContext = remember(context) { context.applicationContext ?: context }
    val cards = remember(appContext) { androidWidgetCards(appContext) }
    val info by produceState<AppWidgetProviderInfo?>(initialValue = UNLOOKED, widgetId, appContext) {
        value = withContext(Dispatchers.IO) {
            runCatching { AppWidgetManager.getInstance(appContext).getAppWidgetInfo(widgetId) }.getOrNull()
        }
    }
    val provider = info
    if (provider === UNLOOKED) {
        Box(modifier.clip(LiveShape).background(MaterialTheme.colorScheme.surfaceContainer.copy(alpha = CARD_ALPHA)))
        return
    }
    if (provider == null) {
        onGone(modifier)
        return
    }
    if (provider.provider.packageName in hiddenApps) {
        return
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    var started by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, _ ->
            started = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        started = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val liveActive = active && started
    val boundClearGen = remember(widgetId, cards) { intArrayOf(cards.clearGeneration) }
    var viewEpoch by remember(widgetId, cards) { mutableIntStateOf(0) }
    DisposableEffect(cards, liveActive, widgetId) {
        if (!liveActive) return@DisposableEffect onDispose {}
        if (boundClearGen[0] != cards.clearGeneration) {
            boundClearGen[0] = cards.clearGeneration
            viewEpoch++
        }
        cards.startLive(widgetId)
        onDispose { cards.stopLive(widgetId) }
    }
    val density = LocalDensity.current
    val placeholderColor = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = CARD_ALPHA).toArgb()
    var size by remember { mutableStateOf(IntSize.Zero) }
    var view by remember { mutableStateOf<AppWidgetHostView?>(null) }
    // Track per AppWidgetHostView instance so a re-revealed private widget gets told its size again.
    val told = remember(view) { arrayOf(IntSize.Zero) }
    // Told its size in dp, as a launcher tells it: at once the first time, and after that only once a resize has
    // settled. Each telling is a call to Android and wakes the widget's app to draw again, far too much per finger move.
    LaunchedEffect(size, view, liveActive) {
        if (!liveActive) return@LaunchedEffect
        val host = view ?: return@LaunchedEffect
        if (size == told[0] || size.width <= 0 || size.height <= 0) return@LaunchedEffect
        if (told[0] != IntSize.Zero) delay(SIZE_SETTLED_MS)
        told[0] = size
        runCatching { host.updateAppWidgetSize(Bundle(), listOf(SizeF(size.width / density.density, size.height / density.density))) }
    }
    // No backing of the page's own: a widget draws its own background and margins, as it does on the home screen.
    CoveredBox(private && !revealed, LiveShape, modifier.clip(LiveShape), editTitle = editTitle) {
        if (!liveActive) {
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainer.copy(alpha = CARD_ALPHA)))
        } else {
            // Another app's widget, laid out the way the phone reads, as on the home screen.
            com.pixel.intelligentsearch.core.theme.PhoneLayoutDirection {
                key(widgetId, viewEpoch) {
                    AndroidView(
                        factory = { ctx ->
                            val widgetContext = liveWidgetContext(ctx)
                            boundClearGen[0] = cards.clearGeneration
                            runCatching { cards.host.createView(widgetContext, widgetId, provider) }.getOrNull()?.apply {
                                setPadding(0, 0, 0, 0)
                                view = this
                            } ?: View(widgetContext).apply {
                                setBackgroundColor(placeholderColor)
                                view = null
                            }
                        },
                        update = { hostView ->
                            (hostView.context as? LiveWidgetContext)?.updateHost(context)
                        },
                        onRelease = { released ->
                            (released.context as? LiveWidgetContext)?.clearHost()
                            if (released is AppWidgetHostView) {
                                runCatching { released.removeAllViews() }
                            }
                            if (view === released) view = null
                        },
                        modifier = Modifier
                            .fillMaxSize()
                            .onSizeChanged { size = it }
                    )
                }
            }
        }
    }
}

/** How long a live widget's size holds still before the widget is told it. */
private const val SIZE_SETTLED_MS = 250L

/** The info a widget has before it is looked up: a marker, never a real widget. */
private val UNLOOKED = AppWidgetProviderInfo()
