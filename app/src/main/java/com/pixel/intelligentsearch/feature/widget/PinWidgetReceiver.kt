package com.pixel.intelligentsearch.feature.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.TransactionTooLargeException
import android.util.Log
import android.widget.RemoteViews
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Pins a widget from the widget settings screen ([requestPinWidget]) and, through the launcher's success
 * callback, draws the newly pinned widget straight away. Only reachable through its own explicit PendingIntent.
 */
class PinWidgetReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_PIN_WIDGET_SUCCESS -> {
                val appWidgetId = intent.getIntExtra(
                    AppWidgetManager.EXTRA_APPWIDGET_ID,
                    AppWidgetManager.INVALID_APPWIDGET_ID
                )
                if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                    val isMaterial = if (intent.hasExtra(EXTRA_IS_MATERIAL)) {
                        intent.getBooleanExtra(EXTRA_IS_MATERIAL, false)
                    } else null
                    val pendingResult = goAsync()
                    try {
                        SearchWidgetProvider.updateWidgetsAsync(
                            context = context,
                            appWidgetIds = intArrayOf(appWidgetId),
                            forcedIsMaterial = isMaterial,
                            pendingResult = pendingResult
                        )
                    } catch (e: Throwable) {
                        Log.e(TAG, "Failed to update newly pinned widget $appWidgetId", e)
                        pendingResult.finish()
                    }
                }
            }
        }
    }

    companion object {
        private const val TAG = "PinWidgetReceiver"
        const val ACTION_PIN_WIDGET_SUCCESS = "com.pixel.intelligentsearch.PIN_WIDGET_SUCCESS"
        const val EXTRA_IS_MATERIAL = "extra_is_material"

        private const val REQUEST_CODE_SYSTEM = 1001
        private const val REQUEST_CODE_MATERIAL = 1002
        private const val PREVIEW_CACHE_TTL_MS = 15_000L

        @Volatile
        private var cachedPreview: Triple<Boolean, Long, RemoteViews>? = null

        /** Pre-renders the pin preview off-main (e.g., when opening Widget Customization's menu) so tapping Add to Home Screen is instant. */
        suspend fun prewarmPinPreview(context: Context, isMaterial: Boolean) {
            val appCtx = context.applicationContext ?: context
            withContext(Dispatchers.Default) {
                runCatching {
                    SearchWidgetProvider.buildPinPreview(appCtx, isMaterialYou = isMaterial)
                }.getOrNull()?.let { views ->
                    cachedPreview = Triple(isMaterial, android.os.SystemClock.elapsedRealtime(), views)
                }
            }
        }

        /** Clears any cached pin preview after widget settings are saved so the next pin reflects the latest design. */
        fun invalidatePinPreviewCache() {
            cachedPreview = null
        }

        /**
         * Requests the system launcher to pin an Intelligent Search widget to the home screen. The launcher's
         * add-widget dialog shows a single-width preview of the user's saved design ([SearchWidgetProvider.buildPinPreview]),
         * and the widget it places is drawn from that same design. Widget Customization saves the design in its preview
         * before asking, so all three match. If the preview exceeds the launcher's Binder transaction limit, the pin
         * request retries cleanly without extras so pinning still succeeds.
         * Returns true if pinning is supported by the current launcher and the request was dispatched.
         * [request] stands in for [AppWidgetManager.requestPinAppWidget] in tests.
         */
        suspend fun requestPinWidget(
            context: Context,
            isMaterial: Boolean,
            request: (AppWidgetManager, ComponentName, Bundle?, PendingIntent) -> Boolean = { manager, provider, extras, callback ->
                manager.requestPinAppWidget(provider, extras, callback)
            }
        ): Boolean = withContext(Dispatchers.Default) {
            val appWidgetManager = AppWidgetManager.getInstance(context) ?: return@withContext false
            if (!appWidgetManager.isRequestPinAppWidgetSupported) {
                return@withContext false
            }

            val targetClass = if (isMaterial) {
                SearchWidgetMaterialProvider::class.java
            } else {
                SearchWidgetProvider::class.java
            }
            val provider = ComponentName(context, targetClass)
            val requestCode = if (isMaterial) REQUEST_CODE_MATERIAL else REQUEST_CODE_SYSTEM

            // Android 14+ / 17: PendingIntent for requestPinAppWidget MUST be FLAG_MUTABLE
            // because the framework injects AppWidgetManager.EXTRA_APPWIDGET_ID upon completion.
            // Explicit component ensures complete compliance with strict Android 14+ mutable PendingIntent rules.
            val successIntent = PendingIntent.getBroadcast(
                context,
                requestCode,
                Intent(context, PinWidgetReceiver::class.java).apply {
                    action = ACTION_PIN_WIDGET_SUCCESS
                    identifier = "pin_widget_${if (isMaterial) "material" else "system"}_$requestCode"
                    putExtra(EXTRA_IS_MATERIAL, isMaterial)
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            )

            // Reuse a freshly prewarmed preview when available, otherwise draw off the main thread.
            val now = android.os.SystemClock.elapsedRealtime()
            val warm = cachedPreview?.takeIf { it.first == isMaterial && (now - it.second) in 0L..PREVIEW_CACHE_TTL_MS }?.third
            val preview = warm ?: try {
                SearchWidgetProvider.buildPinPreview(context.applicationContext, isMaterialYou = isMaterial)
            } catch (e: Throwable) {
                Log.w(TAG, "Couldn't draw the pin preview from the saved design", e)
                null
            }
            cachedPreview = null

            val extras = pinRequestExtras(preview)
            try {
                request(appWidgetManager, provider, extras, successIntent)
            } catch (e: TransactionTooLargeException) {
                Log.w(TAG, "Pin preview exceeded Binder limit, retrying without preview", e)
                retryPinWithoutPreview(appWidgetManager, provider, successIntent, extras != null, request)
            } catch (e: RuntimeException) {
                if (extras != null) {
                    Log.w(TAG, "Pin request with preview failed, retrying without preview", e)
                    retryPinWithoutPreview(appWidgetManager, provider, successIntent, hasExtras = true, request)
                } else {
                    Log.e(TAG, "Failed to request pin app widget", e)
                    false
                }
            } catch (e: Throwable) {
                Log.e(TAG, "Failed to request pin app widget", e)
                false
            }
        }

        private fun retryPinWithoutPreview(
            appWidgetManager: AppWidgetManager,
            provider: ComponentName,
            callback: PendingIntent,
            hasExtras: Boolean,
            request: (AppWidgetManager, ComponentName, Bundle?, PendingIntent) -> Boolean
        ): Boolean {
            if (!hasExtras) return false
            return try {
                request(appWidgetManager, provider, null, callback)
            } catch (e: Throwable) {
                Log.e(TAG, "Failed to request pin app widget without preview", e)
                false
            }
        }

        /** The extras of a pin request that has the launcher's dialog show [preview] rather than the default look. */
        internal fun pinRequestExtras(preview: RemoteViews?): Bundle? = preview?.let {
            Bundle().apply { putParcelable(AppWidgetManager.EXTRA_APPWIDGET_PREVIEW, it) }
        }
    }
}
