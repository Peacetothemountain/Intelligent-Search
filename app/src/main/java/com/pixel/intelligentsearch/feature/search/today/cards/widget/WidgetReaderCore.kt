package com.pixel.intelligentsearch.feature.search.today.cards.widget

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import com.pixel.intelligentsearch.feature.search.today.cards.SnapLayout
import kotlin.math.abs
import kotlin.math.roundToInt

/*
 * NG Designs
 */

/**
 * The widget reader, in the reader process only. It listens on Discover's widget host when no live widget is showing
 * ([read]), or inflates raw [RemoteViews] forwarded from the app's live host ([readRemoteViews]) without contending on
 * [WIDGET_HOST_ID]. Every [RemoteViews.apply], layout pass, view-tree walk, and [android.widget.AdapterView] poll runs
 * on the reader process's main looper so Android view and adapter contracts are upheld, bounded by attempt and timeout
 * caps. Lists are applied with an [AppWidgetHostView] carrying the widget's id as their parent, which their adapter
 * needs to bind, and their rows are read once loaded, waiting up to about two seconds.
 */
internal class WidgetReaderCore(context: Context, private val sink: (widgetId: Int, read: SnapCandidate) -> Unit) {
    private val app = context.applicationContext
    private val density = app.resources.displayMetrics.density
    private val scaled = density * app.resources.configuration.fontScale
    private val sizePx = (READ_SIZE_DP * density).roundToInt()
    private val main = Handler(Looper.getMainLooper())
    private val cards = HashMap<Int, Card>()
    private var listening = false
    @Volatile
    private var stopped = false

    /** One widget being read: its info, which update is newest ([gen]), its placeholder text, and its last read. */
    private class Card(val id: Int, val info: AppWidgetProviderInfo) {
        var gen = 0
        var initialTexts: Set<String>? = null
        var last: SnapCandidate? = null
        var parent: AppWidgetHostView? = null
    }

    private val host = object : AppWidgetHost(app, WIDGET_HOST_ID) {
        override fun onCreateView(context: Context, appWidgetId: Int, appWidget: AppWidgetProviderInfo?): AppWidgetHostView =
            CaptureView(context)
    }

    /** Starts reading [ids] via this reader's own host; a widget already being read reports its last read again. */
    fun read(ids: IntArray) {
        runOnMain {
            if (!listening) {
                listening = runCatching { host.startListening() }.isSuccess
                if (!listening) {
                    ids.forEach { sink(it, SnapCandidate(ReadVerdict.WAITING)) }
                    return@runOnMain
                }
            }
            val manager = AppWidgetManager.getInstance(app)
            for (id in ids) {
                val known = cards[id]
                if (known != null) {
                    known.last?.let { sink(id, it) }
                    continue
                }
                val info = runCatching { manager.getAppWidgetInfo(id) }.getOrNull()
                if (info == null) {
                    sink(id, SnapCandidate(ReadVerdict.REMOVED))
                    continue
                }
                val card = Card(id, info)
                cards[id] = card
                try {
                    val view = host.createView(app, id, info)
                    view.updateAppWidgetSize(Bundle(), listOf(SizeF(READ_SIZE_DP.toFloat(), READ_SIZE_DP.toFloat())))
                } catch (_: RuntimeException) {
                    emit(card, SnapCandidate(ReadVerdict.WAITING))
                }
            }
        }
    }

    /**
     * Reads [remoteViews] captured by the app's live [AppWidgetHost] for widget [id] without starting this reader's
     * host listener, avoiding [WIDGET_HOST_ID] contention while live widgets are visible.
     */
    fun readRemoteViews(id: Int, remoteViews: RemoteViews?) {
        runOnMain {
            val manager = AppWidgetManager.getInstance(app)
            val card = cards[id] ?: run {
                val info = runCatching { manager.getAppWidgetInfo(id) }.getOrNull()
                if (info == null) {
                    sink(id, SnapCandidate(ReadVerdict.REMOVED))
                    return@runOnMain
                }
                Card(id, info).also { cards[id] = it }
            }
            val parent = card.parent ?: AppWidgetHostView(app).apply {
                setAppWidget(id, card.info)
            }.also { card.parent = it }
            main.post { if (!stopped) read(id, remoteViews, parent) }
        }
    }

    /** Stops listening and cancels any pending main-looper reads or adapter polls. */
    fun stop() {
        stopped = true
        main.removeCallbacksAndMessages(null)
        val teardown = Runnable {
            if (listening) runCatching { host.stopListening() }
            listening = false
            cards.clear()
        }
        if (Looper.myLooper() == Looper.getMainLooper()) teardown.run() else main.post(teardown)
    }

    private fun runOnMain(action: () -> Unit) {
        if (stopped) return
        if (Looper.myLooper() == Looper.getMainLooper()) {
            action()
        } else {
            main.post { if (!stopped) action() }
        }
    }

    /** The host view of a card: never shown; defers inflation onto the main looper queue so host setup completes first. */
    private inner class CaptureView(context: Context) : AppWidgetHostView(context) {
        override fun updateAppWidget(remoteViews: RemoteViews?) {
            val id = appWidgetId
            val parent = this
            main.post { if (!stopped) read(id, remoteViews, parent) }
        }
    }

    private fun read(id: Int, rv: RemoteViews?, parent: AppWidgetHostView) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { if (!stopped) read(id, rv, parent) }
            return
        }
        if (stopped) return
        val card = cards[id] ?: return
        val gen = ++card.gen
        try {
            if (rv == null) {
                emit(card, SnapCandidate(ReadVerdict.EMPTY))
                return
            }
            if (card.initialTexts == null) card.initialTexts = initialTexts(card, parent)
            val v = rv.apply(app, parent)
            layout(v, sizePx, sizePx)
            val r = readSnap(v, scaled)
            if (r.adapters.isNotEmpty()) {
                val deadlineMs = SystemClock.uptimeMillis() + ADAPTER_TIMEOUT_MS
                main.postDelayed({ items(card, gen, r, 0, 0, deadlineMs) }, INITIAL_ITEMS_DELAY_MS)
                return
            }
            finish(card, r)
        } catch (_: Throwable) {
            emit(card, SnapCandidate(ReadVerdict.WAITING))
        }
    }

    /** Text the widget's own initial (placeholder) layout carries; an update showing only this is not data yet. */
    private fun initialTexts(card: Card, parent: AppWidgetHostView): Set<String> {
        if (card.info.initialLayout == 0) return emptySet()
        return try {
            val v = RemoteViews(card.info.provider.packageName, card.info.initialLayout).apply(app, parent)
            layout(v, sizePx, sizePx)
            readSnap(v, scaled).texts.filter { !it.clock }.map { it.text }.toSet()
        } catch (_: Throwable) {
            emptySet()
        }
    }

    /** Reads up to [MAX_ROWS] rows of a widget's lists once their adapters have them, bounded by attempts and timeout. */
    private fun items(card: Card, gen: Int, r: SnapRead, attempt: Int, emptyPolls: Int, deadlineMs: Long) {
        if (stopped || gen != card.gen) return // stopped or a newer update replaced this one
        try {
            val items = ArrayList<List<String>>()
            var done = true
            var count = 0
            for (av in r.adapters) {
                val adapter = av.adapter
                if (adapter == null) {
                    done = false
                    continue
                }
                val n = adapter.count
                count += n
                val scanLimit = minOf(n, MAX_ROWS * 4)
                for (i in 0 until scanLimit) {
                    if (items.size >= MAX_ROWS) break
                    val iv = adapter.getView(i, null, av)
                    layout(iv, if (av.width > 0) av.width else sizePx, 0)
                    val pieces = rowPieces(readSnap(iv, scaled).texts)
                    if (pieces.any { LOADING.containsMatchIn(it) }) {
                        done = false
                        break
                    }
                    if (pieces.isNotEmpty()) items += pieces
                }
            }
            // RemoteViewsAdapter binds asynchronously and reports count == 0 until its RemoteViewsService answers;
            // require several consecutive zero-count polls before trusting an empty list.
            val nextEmpty = if (done && count == 0) emptyPolls + 1 else 0
            if (done && count == 0 && nextEmpty < EMPTY_SETTLE_POLLS) {
                done = false
            }
            if (!done && attempt < MAX_ITEM_ATTEMPTS && SystemClock.uptimeMillis() < deadlineMs) {
                main.postDelayed({ items(card, gen, r, attempt + 1, nextEmpty, deadlineMs) }, ITEMS_POLL_DELAY_MS)
                return
            }
            r.items = items
            r.itemsComplete = done
            finish(card, r)
        } catch (_: Throwable) {
            emit(card, SnapCandidate(ReadVerdict.WAITING))
        }
    }

    /** A row's text pieces, pieces set side by side on one line ("51,285" + ".73") joined into one value. */
    private fun rowPieces(texts: List<SnapText>): List<String> {
        val out = ArrayList<String>()
        var prev: SnapText? = null
        for (t in texts) {
            val p = prev
            val joined = p != null && abs(t.y + t.h / 2 - (p.y + p.h / 2)) < p.h / 2 &&
                t.x - (p.x + p.w) < 2 * density && t.x >= p.x
            if (joined && out.isNotEmpty()) out[out.lastIndex] = cleanText(out.last() + t.text) else out += t.text
            prev = t
        }
        return out
    }

    private fun finish(card: Card, r: SnapRead) {
        var c = snapCandidate(r)
        val initial = card.initialTexts.orEmpty()
        if (c.verdict == ReadVerdict.GOOD && c.model?.layout != SnapLayout.CLOCK && r.items == null &&
            initial.isNotEmpty() && r.texts.isNotEmpty()
        ) {
            // Clock text is worked out live, so it says nothing about whether this is the placeholder.
            val anyClock = r.texts.any { it.clock }
            if (!anyClock && r.texts.all { it.text in initial }) c = SnapCandidate(ReadVerdict.INITIAL)
        }
        emit(card, c)
    }

    private fun emit(card: Card, c: SnapCandidate) {
        card.last = c
        sink(card.id, c)
    }

    private companion object {
        /** Consecutive 0-count polls (~0.9 s) required before resolving an async list widget as empty. */
        const val EMPTY_SETTLE_POLLS = 12

        /** Upper bound on adapter polling iterations and total elapsed uptime before resolving. */
        const val MAX_ITEM_ATTEMPTS = 30
        const val INITIAL_ITEMS_DELAY_MS = 60L
        const val ITEMS_POLL_DELAY_MS = 70L
        const val ADAPTER_TIMEOUT_MS = 2_500L

        fun layout(v: View, w: Int, h: Int) {
            v.measure(
                View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                if (h > 0) View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)
                else View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            )
            v.layout(0, 0, v.measuredWidth, v.measuredHeight)
        }
    }
}
