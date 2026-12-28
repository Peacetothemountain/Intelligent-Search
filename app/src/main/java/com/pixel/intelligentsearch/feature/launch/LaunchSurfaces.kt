package com.pixel.intelligentsearch.feature.launch

import com.pixel.intelligentsearch.core.util.isRobolectricTest
import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.get
import java.lang.ref.WeakReference

/**
 * Widget and shortcuts' always-there ways to open search: the Notification Shortcut and the floating button.
 * [start] runs at every app start (StartupSync, so also after a reboot) and from the Widget and shortcuts page; from then on
 * the surfaces follow their settings, whoever changes them (the page, a backup restore).
 */
object LaunchSurfaces {

    private val NOTIFICATION_KEYS = SettingsManager.NOTIFICATION_SHORTCUT.allNames.toSet()
    private val WINDOW_KEYS = listOf(
        SettingsManager.FLOATING_SEARCH_BUTTON, SettingsManager.FLOATING_BUTTON_EDGE, SettingsManager.FLOATING_BUTTON_POSITION
    ).flatMap { it.allNames }.toSet()
    private val THEME_KEYS = listOf(
        SettingsManager.THEME, SettingsManager.DEBUG_INCLUDE_HOLIDAY_THEMES
    ).flatMap { it.allNames }.toSet()

    private val main = Handler(Looper.getMainLooper())
    private val listenerLock = Any()

    // Held strongly: SharedPreferences keeps its listeners weakly.
    private var listener: SharedPreferences.OnSharedPreferenceChangeListener? = null
    private var listenedPrefs: SharedPreferences? = null
    // Which application the listener was made for (a test, or a restarted process, brings a new one).
    private var listenedApp: WeakReference<Context>? = null

    internal fun prefs(context: Context): SharedPreferences =
        SettingsManager.storedPrefs(context)

    /** Shows what is switched on and allowed, and keeps following the settings. Safe from any thread, and to repeat. */
    fun start(context: Context) {
        val app = context.applicationContext
        val prefs = prefs(app)
        ensureListenerRegistered(app, prefs)
        sync(app, prefs)
    }

    private fun ensureListenerRegistered(app: Context, prefs: SharedPreferences) {
        synchronized(listenerLock) {
            if (listenedPrefs === prefs && listenedApp?.get() === app) return
            listenedPrefs?.let { old -> listener?.let(old::unregisterOnSharedPreferenceChangeListener) }
            // Each surface follows only its own settings: moving the button mustn't bring back a notification
            // the user swiped away.
            val follow = SharedPreferences.OnSharedPreferenceChangeListener { sp, key ->
                when (key) {
                    null -> sync(app, sp)
                    in NOTIFICATION_KEYS -> NotificationShortcut.sync(app, sp[SettingsManager.NOTIFICATION_SHORTCUT])
                    in WINDOW_KEYS -> onMain { FloatingSearchOverlays.sync(app) }
                    in THEME_KEYS -> if (FloatingSearchOverlays.isButtonShowing) {
                        onMain { FloatingSearchOverlays.refreshTheme(app) }
                    }
                }
            }
            prefs.registerOnSharedPreferenceChangeListener(follow)
            listener = follow
            listenedPrefs = prefs
            listenedApp = WeakReference(app)
        }
    }

    /** Brings every surface in line with its setting and permission now (after a permission was granted, say). */
    fun sync(context: Context) {
        val app = context.applicationContext
        sync(app, prefs(app))
    }

    private fun sync(app: Context, prefs: SharedPreferences) {
        val wantNotification = prefs[SettingsManager.NOTIFICATION_SHORTCUT]
        val wantButton = prefs[SettingsManager.FLOATING_SEARCH_BUTTON]
        val needsWindowSync = wantButton || FloatingSearchOverlays.isButtonShowing
        if (!isRobolectricTest) {
            NotificationShortcut.sync(app, wantNotification)
            if (needsWindowSync) {
                onMain { FloatingSearchOverlays.sync(app) }
            }
        } else {
            onMain {
                NotificationShortcut.sync(app, wantNotification)
                if (needsWindowSync) {
                    FloatingSearchOverlays.sync(app)
                }
            }
        }
    }

    private inline fun onMain(crossinline block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post { block() }
    }
}
