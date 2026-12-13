package com.pixel.intelligentsearch.feature.search.today.cards.widget

/*
 * What the app and the widget reader process say to each other. Both sides bind to the same widget host, and every
 * message carries only plain values (ids, short strings, a tiny JSON model), so nothing a widget made ever crosses into
 * the app's process.
 *
 * NG Designs
 */

/** The one widget host Discover's app cards are bound to, shared by the app (adding, removing) and the reader. */
internal const val WIDGET_HOST_ID = 0x15D1

/** The size widgets are laid out at for reading, in dp: the size the reader was proven at. */
internal const val READ_SIZE_DP = 180

/** App to reader: read the widgets in [KEY_IDS] using the reader's own host listener. */
internal const val MSG_READ = 1

/** App to reader: read a [android.widget.RemoteViews] captured by the app's live host, without listening on [WIDGET_HOST_ID]. */
internal const val MSG_READ_VIEWS = 2

/** Reader to app: one read of widget [KEY_ID]. */
internal const val MSG_CARD = 3

internal const val KEY_IDS = "ids"
internal const val KEY_ID = "id"
internal const val KEY_REMOTE_VIEWS = "rv"
internal const val KEY_VERDICT = "verdict"
internal const val KEY_MODEL = "model"
internal const val KEY_FP = "fp"
