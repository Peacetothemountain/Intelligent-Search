package com.pixel.intelligentsearch.core.search

import android.content.Context
import android.media.AudioManager
import com.pixel.intelligentsearch.core.system.SystemToggleManager
import com.pixel.intelligentsearch.core.ui.SystemToggleUiState
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Deep System Action & Settings Toggle Router.
 * Resolves user query intents into actionable system toggles and live volume sliders.
 *
 * Supports:
 * - Wi-Fi, Bluetooth, Flashlight, Battery Saver, Do Not Disturb, Airplane Mode, Auto-Rotate, Hotspot, Dark Theme, NFC, Location
 * - Inline volume sliders for the Media, Ringtone and Alarm streams
 */
@Singleton
class SystemActionRouter @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val toggles: dagger.Lazy<SystemToggleManager>
) {
    /** For callers that already hold the toggle manager (tests building the search stack by hand). */
    constructor(context: Context, systemToggleManager: SystemToggleManager) : this(context, dagger.Lazy { systemToggleManager })

    /**
     * Built on first use: every keystroke passes through [matchAction], and the toggle manager registers camera,
     * network and broadcast listeners when built, so only a query naming a toggle pays for it.
     */
    private val systemToggleManager: SystemToggleManager get() = toggles.get()

    private val audioManager: AudioManager? by lazy(LazyThreadSafetyMode.PUBLICATION) {
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }

    @androidx.compose.runtime.Immutable
    sealed class ActionResult {
        data class Toggle(val toggleUiState: SystemToggleUiState) : ActionResult()
        data class VolumeSlider(
            val streamType: Int,
            val title: String,
            val currentLevel: Int,
            val maxLevel: Int,
            val minLevel: Int,
            /** Reads the stream's level now; [currentLevel] is the one when the query ran. */
            val readLevel: () -> Int,
            val onVolumeChange: (Int) -> Unit
        ) : ActionResult()
    }

    fun setStreamVolume(streamType: Int, level: Int) {
        try {
            audioManager?.setStreamVolume(streamType, level, 0)
        } catch (e: SecurityException) {
            android.util.Log.w("SystemActionRouter", "SecurityException setting volume (DND / policy restriction)", e)
        } catch (e: Throwable) {
            android.util.Log.w("SystemActionRouter", "Failed to set volume", e)
        }
    }

    /** A volume slider for [stream]; [fallbackMax] is used only if the audio service can't be read. */
    private fun volumeSlider(stream: Int, title: String, fallbackMax: Int): ActionResult.VolumeSlider {
        val current = try { audioManager?.getStreamVolume(stream) ?: 0 } catch (_: Throwable) { 0 }
        val max = try { audioManager?.getStreamMaxVolume(stream) ?: fallbackMax } catch (_: Throwable) { fallbackMax }
        val min = try { audioManager?.getStreamMinVolume(stream) ?: 0 } catch (_: Throwable) { 0 }
        return ActionResult.VolumeSlider(
            streamType = stream,
            title = title,
            currentLevel = current,
            maxLevel = max,
            minLevel = min,
            readLevel = { try { audioManager?.getStreamVolume(stream) ?: current } catch (_: Throwable) { current } },
            onVolumeChange = { setStreamVolume(stream, it) }
        )
    }

    private enum class ActionKind {
        MEDIA_VOLUME, RING_VOLUME, ALARM_VOLUME, TORCH, BLUETOOTH, WIFI, HOTSPOT,
        BATTERY, DND, AIRPLANE, ROTATE, DARK_MODE, NFC, LOCATION, CAST, BRIGHTNESS, PRIVACY
    }

    companion object {
        internal val KEYWORDS_MEDIA_VOLUME = setOf("volume", "media volume", "music volume", "sound slider", "audio")
        internal val KEYWORDS_RING_VOLUME = setOf("ring volume", "ringtone volume", "call volume", "ring")
        internal val KEYWORDS_ALARM_VOLUME = setOf("alarm volume", "alarm sound")
        internal val KEYWORDS_TORCH = setOf("flashlight", "torch", "flash light", "light", "flash")
        internal val KEYWORDS_BLUETOOTH = setOf("bluetooth", "bt", "blue tooth")
        internal val KEYWORDS_WIFI = setOf("wifi", "wi-fi", "internet", "wireless", "wlan")
        internal val KEYWORDS_HOTSPOT = setOf("hotspot", "tethering", "portable hotspot", "wifi hotspot", "personal hotspot")
        internal val KEYWORDS_BATTERY = setOf(
            "battery saver", "power saver", "low power mode", "battery", "saver",
            // The card's second line is the level, so these are answered by it too.
            "battery level", "battery percentage", "battery percent", "battery life", "how much battery",
            "how much battery do i have", "how much battery is left", "how much battery do i have left"
        )
        internal val KEYWORDS_DND = setOf("dnd", "do not disturb", "silence", "mute phone", "priority only")
        internal val KEYWORDS_AIRPLANE = setOf("airplane", "airplane mode", "aeroplane mode", "flight mode")
        internal val KEYWORDS_ROTATE = setOf("auto rotate", "autorotate", "rotation", "screen rotation", "rotate")
        internal val KEYWORDS_DARK_MODE = setOf("dark mode", "dark theme", "night mode", "light mode", "theme")
        internal val KEYWORDS_NFC = setOf("nfc", "contactless", "google pay")
        internal val KEYWORDS_LOCATION = setOf("location", "gps", "locate")
        internal val KEYWORDS_CAST = setOf("cast", "screen cast", "screen mirroring", "chromecast")
        internal val KEYWORDS_BRIGHTNESS = setOf("brightness", "auto brightness", "screen brightness")
        internal val KEYWORDS_PRIVACY = setOf("privacy", "camera access", "mic access", "sensor privacy")

        private val KEYWORD_DISPATCH: Map<String, ActionKind> = HashMap<String, ActionKind>(128).apply {
            fun register(words: Set<String>, kind: ActionKind) {
                for (w in words) put(w, kind)
            }
            register(KEYWORDS_MEDIA_VOLUME, ActionKind.MEDIA_VOLUME)
            register(KEYWORDS_RING_VOLUME, ActionKind.RING_VOLUME)
            register(KEYWORDS_ALARM_VOLUME, ActionKind.ALARM_VOLUME)
            register(KEYWORDS_TORCH, ActionKind.TORCH)
            register(KEYWORDS_BLUETOOTH, ActionKind.BLUETOOTH)
            register(KEYWORDS_WIFI, ActionKind.WIFI)
            register(KEYWORDS_HOTSPOT, ActionKind.HOTSPOT)
            register(KEYWORDS_BATTERY, ActionKind.BATTERY)
            register(KEYWORDS_DND, ActionKind.DND)
            register(KEYWORDS_AIRPLANE, ActionKind.AIRPLANE)
            register(KEYWORDS_ROTATE, ActionKind.ROTATE)
            register(KEYWORDS_DARK_MODE, ActionKind.DARK_MODE)
            register(KEYWORDS_NFC, ActionKind.NFC)
            register(KEYWORDS_LOCATION, ActionKind.LOCATION)
            register(KEYWORDS_CAST, ActionKind.CAST)
            register(KEYWORDS_BRIGHTNESS, ActionKind.BRIGHTNESS)
            register(KEYWORDS_PRIVACY, ActionKind.PRIVACY)
        }
    }

    /**
     * Matches a query string against known system toggles, settings, and volume slider actions in O(1).
     */
    fun matchAction(rawQuery: String): ActionResult? {
        val q = rawQuery.trim().lowercase(java.util.Locale.ROOT)
        if (q.isEmpty()) return null
        val kind = KEYWORD_DISPATCH[q] ?: return null

        return when (kind) {
            ActionKind.MEDIA_VOLUME -> volumeSlider(AudioManager.STREAM_MUSIC, "Media volume", fallbackMax = 15)
            ActionKind.RING_VOLUME -> volumeSlider(AudioManager.STREAM_RING, "Ringtone volume", fallbackMax = 7)
            ActionKind.ALARM_VOLUME -> volumeSlider(AudioManager.STREAM_ALARM, "Alarm volume", fallbackMax = 7)

            ActionKind.TORCH -> {
                val isTorch = systemToggleManager.isTorchEnabled()
                ActionResult.Toggle(
                    SystemToggleUiState(
                        id = "flashlight",
                        title = "Flashlight",
                        subtitle = systemToggleManager.getTorchStatusText(isTorch),
                        iconType = "flashlight",
                        isEnabled = isTorch,
                        onToggle = { systemToggleManager.toggleTorch(it) },
                        onOpenSettings = { systemToggleManager.openTorchSettings() },
                        readLiveState = {
                            val on = systemToggleManager.isTorchEnabled()
                            on to systemToggleManager.getTorchStatusText(on)
                        }
                    )
                )
            }

            ActionKind.BLUETOOTH -> {
                val isBt = systemToggleManager.isBluetoothEnabled()
                ActionResult.Toggle(
                    SystemToggleUiState(
                        id = "bluetooth",
                        title = "Bluetooth",
                        subtitle = systemToggleManager.getBluetoothStatusText(isBt),
                        iconType = "bluetooth",
                        isEnabled = isBt,
                        // Apps can't switch Bluetooth themselves ([SystemToggleManager.checkBluetoothEnabled]).
                        onToggle = { systemToggleManager.openBluetoothSettings() },
                        onOpenSettings = { systemToggleManager.openBluetoothSettings() },
                        readLiveState = {
                            val on = systemToggleManager.isBluetoothEnabled()
                            on to systemToggleManager.getBluetoothStatusText(on)
                        }
                    )
                )
            }

            ActionKind.WIFI -> {
                val (isWifi, statusText) = systemToggleManager.refreshWifiState()
                ActionResult.Toggle(
                    SystemToggleUiState(
                        id = "wifi",
                        title = "Wi-Fi",
                        subtitle = statusText,
                        iconType = "wifi",
                        isEnabled = isWifi,
                        onToggle = { systemToggleManager.toggleWifiDirect(it) },
                        onOpenSettings = { systemToggleManager.openWifiSettings() },
                        readLiveState = { systemToggleManager.refreshWifiState() }
                    )
                )
            }

            ActionKind.HOTSPOT -> {
                ActionResult.Toggle(
                    SystemToggleUiState(
                        id = "hotspot",
                        title = "Hotspot & tethering",
                        subtitle = systemToggleManager.getHotspotStatusText(),
                        iconType = "hotspot",
                        isEnabled = false,
                        isActionOnly = true,
                        onToggle = { systemToggleManager.openHotspotSettings() },
                        onOpenSettings = { systemToggleManager.openHotspotSettings() }
                    )
                )
            }

            ActionKind.BATTERY -> {
                val isBat = systemToggleManager.isBatterySaverEnabled()
                ActionResult.Toggle(
                    SystemToggleUiState(
                        id = "battery",
                        title = "Battery Saver",
                        subtitle = systemToggleManager.getBatterySaverStatusText(isBat),
                        iconType = "battery",
                        isEnabled = isBat,
                        isActionOnly = true,
                        onToggle = { systemToggleManager.openBatterySaverSettings() },
                        onOpenSettings = { systemToggleManager.openBatterySaverSettings() }
                    )
                )
            }

            ActionKind.DND -> {
                val isDnd = systemToggleManager.isDndEnabled()
                ActionResult.Toggle(
                    SystemToggleUiState(
                        id = "dnd",
                        title = "Do Not Disturb",
                        subtitle = systemToggleManager.getDndStatusText(isDnd),
                        iconType = "dnd",
                        isEnabled = isDnd,
                        onToggle = { systemToggleManager.toggleDnd(it) },
                        onOpenSettings = { systemToggleManager.openDndSettings() },
                        readLiveState = {
                            val on = systemToggleManager.isDndEnabled()
                            on to systemToggleManager.getDndStatusText(on)
                        }
                    )
                )
            }

            ActionKind.AIRPLANE -> {
                val isAir = systemToggleManager.isAirplaneModeEnabled()
                ActionResult.Toggle(
                    SystemToggleUiState(
                        id = "airplane",
                        title = "Airplane mode",
                        subtitle = systemToggleManager.getAirplaneModeStatusText(isAir),
                        iconType = "airplane",
                        isEnabled = isAir,
                        isActionOnly = true,
                        onToggle = { systemToggleManager.openAirplaneModeSettings() },
                        onOpenSettings = { systemToggleManager.openAirplaneModeSettings() },
                        readLiveState = {
                            val on = systemToggleManager.isAirplaneModeEnabled()
                            on to systemToggleManager.getAirplaneModeStatusText(on)
                        }
                    )
                )
            }

            ActionKind.ROTATE -> {
                val isRotate = systemToggleManager.isAutoRotateEnabled()
                ActionResult.Toggle(
                    SystemToggleUiState(
                        id = "autorotate",
                        title = "Auto-rotate",
                        subtitle = systemToggleManager.getAutoRotateStatusText(isRotate),
                        iconType = "autorotate",
                        isEnabled = isRotate,
                        onToggle = { systemToggleManager.toggleAutoRotate(it) },
                        onOpenSettings = { systemToggleManager.openAutoRotateSettings() },
                        readLiveState = {
                            val on = systemToggleManager.isAutoRotateEnabled()
                            on to systemToggleManager.getAutoRotateStatusText(on)
                        }
                    )
                )
            }

            ActionKind.DARK_MODE -> {
                val isDark = systemToggleManager.isDarkModeEnabled()
                ActionResult.Toggle(
                    SystemToggleUiState(
                        id = "darkmode",
                        title = "Dark theme",
                        subtitle = systemToggleManager.getDarkModeStatusText(isDark),
                        iconType = "darkmode",
                        isEnabled = isDark,
                        isActionOnly = true,
                        onToggle = { systemToggleManager.toggleDarkMode(it) },
                        onOpenSettings = { systemToggleManager.openDarkModeSettings() }
                    )
                )
            }

            ActionKind.NFC -> {
                val isNfc = systemToggleManager.isNfcEnabled()
                ActionResult.Toggle(
                    SystemToggleUiState(
                        id = "nfc",
                        title = "NFC",
                        subtitle = systemToggleManager.getNfcStatusText(isNfc),
                        iconType = "nfc",
                        isEnabled = isNfc,
                        isActionOnly = true,
                        onToggle = { systemToggleManager.openNfcSettings() },
                        onOpenSettings = { systemToggleManager.openNfcSettings() }
                    )
                )
            }

            ActionKind.LOCATION -> {
                val isLoc = systemToggleManager.isLocationEnabled()
                ActionResult.Toggle(
                    SystemToggleUiState(
                        id = "location",
                        title = "Location",
                        subtitle = systemToggleManager.getLocationStatusText(isLoc),
                        iconType = "location",
                        isEnabled = isLoc,
                        isActionOnly = true,
                        onToggle = { systemToggleManager.openLocationSettings() },
                        onOpenSettings = { systemToggleManager.openLocationSettings() }
                    )
                )
            }

            ActionKind.CAST -> {
                ActionResult.Toggle(
                    SystemToggleUiState(
                        id = "cast",
                        title = "Screen cast",
                        subtitle = "Show your screen on a TV or display",
                        iconType = "cast",
                        isEnabled = false,
                        isActionOnly = true,
                        onToggle = { systemToggleManager.openCastSettings() },
                        onOpenSettings = { systemToggleManager.openCastSettings() }
                    )
                )
            }

            ActionKind.BRIGHTNESS -> {
                ActionResult.Toggle(
                    SystemToggleUiState(
                        id = "brightness",
                        title = "Display brightness",
                        subtitle = "Screen & adaptive brightness",
                        iconType = "brightness",
                        isEnabled = false,
                        isActionOnly = true,
                        onToggle = { systemToggleManager.openDisplayBrightnessSettings() },
                        onOpenSettings = { systemToggleManager.openDisplayBrightnessSettings() }
                    )
                )
            }

            ActionKind.PRIVACY -> {
                ActionResult.Toggle(
                    SystemToggleUiState(
                        id = "privacy",
                        title = "Privacy & sensors",
                        subtitle = "Microphone and camera access",
                        iconType = "privacy",
                        isEnabled = true,
                        isActionOnly = true,
                        onToggle = { systemToggleManager.openPrivacySettings() },
                        onOpenSettings = { systemToggleManager.openPrivacySettings() }
                    )
                )
            }
        }
    }
}
