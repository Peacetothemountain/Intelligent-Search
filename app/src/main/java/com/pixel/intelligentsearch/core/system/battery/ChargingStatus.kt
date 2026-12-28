package com.pixel.intelligentsearch.core.system.battery

import android.os.BatteryManager

/**
 * What the phone is plugged into and what that connection is doing, as the battery card shows it. Pure, so every
 * combination of plug type, charging state and USB mode can be unit tested.
 *
 * It reads only what an ordinary app may: the battery broadcast (EXTRA_PLUGGED, EXTRA_STATUS and the charging state
 * extra), the sticky USB state broadcast (whether a computer is on the other end and which USB functions are on) and
 * the USB debugging setting. UsbManager's port status is a system API, so it is not used.
 */
internal object ChargingStatus {

    /** The sticky `android.hardware.usb.action.USB_STATE` broadcast; UsbManager keeps the name hidden. */
    const val ACTION_USB_STATE = "android.hardware.usb.action.USB_STATE"

    /**
     * The battery broadcast's charging state (android.hardware.health BatteryChargingState), present from Android 14.
     * The extra and its values are hidden in BatteryManager, so they are named here.
     */
    const val EXTRA_CHARGING_STATUS = "android.os.extra.CHARGING_STATUS"
    const val CHARGING_STATE_TOO_COLD = 2
    const val CHARGING_STATE_TOO_HOT = 3
    const val CHARGING_STATE_LONG_LIFE = 4
    const val CHARGING_STATE_ADAPTIVE = 5

    /**
     * The USB state broadcast's extras. [connected] means a USB host (a computer) is on the other end of the cable;
     * a wall charger never makes it true. The function flags say which USB modes the phone currently offers.
     */
    data class UsbLink(
        val connected: Boolean = false,
        val configured: Boolean = false,
        val hostConnected: Boolean = false,
        val adb: Boolean = false,
        val mtp: Boolean = false,
        val ptp: Boolean = false,
        val rndis: Boolean = false,
        val ncm: Boolean = false,
        val midi: Boolean = false,
        val uvc: Boolean = false,
        val accessory: Boolean = false,
        val audioSource: Boolean = false
    ) {
        companion object {
            /** Reads the broadcast's boolean extras through [flag], e.g. `intent::getBooleanExtra` with a false default. */
            fun from(flag: (String) -> Boolean) = UsbLink(
                connected = flag("connected"),
                configured = flag("configured"),
                hostConnected = flag("host_connected"),
                adb = flag("adb"),
                mtp = flag("mtp"),
                ptp = flag("ptp"),
                rndis = flag("rndis"),
                ncm = flag("ncm"),
                midi = flag("midi"),
                uvc = flag("uvc"),
                accessory = flag("accessory"),
                audioSource = flag("audio_source")
            )
        }
    }

    enum class Source { WallCharger, Computer, UsbCharger, Wireless, Dock, Unknown, UsbDevice }

    /**
     * [label] is the full description for the card's status line ("USB Debugging · Charging"); [shortLabel] fits the
     * header chip ("USB Debugging").
     */
    data class Status(val label: String, val shortLabel: String, val source: Source)

    /**
     * The status for the battery card, or null while the phone runs on battery with nothing attached.
     *
     * The other end of the cable decides the source: when the USB state reports a connected host the phone is on a
     * computer, even if its USB-C port supplies power-delivery current the battery broadcast calls AC; otherwise AC is a
     * wall charger and USB a plain USB charger or power bank. Active USB modes (tethering, file transfer, debugging...)
     * lead the label, followed by what the charger is doing.
     *
     * @param usb the USB state broadcast, or null when it could not be read.
     * @param adbEnabled the USB debugging setting; only used to name debugging when [usb] is unavailable.
     * @param chargingState the broadcast's [EXTRA_CHARGING_STATUS], or 0 when absent.
     * @param fastCharging whether the charger is delivering fast-charging power.
     */
    fun status(
        plugged: Int,
        chargeState: BatteryReadings.ChargeState,
        usb: UsbLink?,
        adbEnabled: Boolean,
        chargingState: Int = 0,
        fastCharging: Boolean = false
    ): Status? {
        if (plugged == 0 || chargeState == BatteryReadings.ChargeState.Discharging) {
            // Running on battery; a USB device the phone powers (OTG) is still worth naming.
            return if (usb?.hostConnected == true) {
                Status("USB device connected (OTG)", "USB device", Source.UsbDevice)
            } else {
                null
            }
        }

        val computer = usb?.connected == true
        val source = when {
            (plugged and BatteryManager.BATTERY_PLUGGED_WIRELESS) != 0 -> Source.Wireless
            (plugged and BatteryManager.BATTERY_PLUGGED_DOCK) != 0 -> Source.Dock
            computer -> Source.Computer
            (plugged and BatteryManager.BATTERY_PLUGGED_AC) != 0 -> Source.WallCharger
            // Without the USB state, a USB plug with debugging on is a computer; otherwise a plain USB charger.
            (plugged and BatteryManager.BATTERY_PLUGGED_USB) != 0 ->
                if (usb == null && adbEnabled) Source.Computer else Source.UsbCharger
            else -> Source.Unknown
        }

        val charge = chargePhrase(chargeState, chargingState, fastCharging)
        if (source == Source.Computer) {
            formatComputerModesStatus(usb, adbEnabled, charge.short, source)?.let { return it }
        }

        val held = charge.short.replaceFirstChar(Char::lowercase)
        val label = when (source) {
            Source.WallCharger -> when (charge.kind) {
                ChargeKind.Adding -> "${charge.short} (wall charger)"
                ChargeKind.Full -> "Fully charged"
                ChargeKind.Held -> "Plugged in, $held"
                ChargeKind.Unknown -> "Plugged in"
            }
            Source.Computer -> when (charge.kind) {
                ChargeKind.Adding -> if (charge.short == "Charging") "Charging over USB (computer)" else "${charge.short} (computer)"
                ChargeKind.Full -> "Fully charged (computer)"
                ChargeKind.Held -> "Plugged into computer, $held"
                ChargeKind.Unknown -> "Plugged into computer"
            }
            Source.UsbCharger -> when (charge.kind) {
                ChargeKind.Adding -> if (charge.short == "Charging") "Charging over USB" else "${charge.short} (USB)"
                ChargeKind.Full -> "Fully charged"
                ChargeKind.Held -> "Plugged in, $held"
                ChargeKind.Unknown -> "Plugged in over USB"
            }
            Source.Wireless -> when (charge.kind) {
                ChargeKind.Adding -> if (charge.short == "Charging") "Wireless charging" else "${charge.short} (wireless)"
                ChargeKind.Full -> "Fully charged (wireless)"
                ChargeKind.Held -> "On wireless charger, $held"
                ChargeKind.Unknown -> "On wireless charger"
            }
            Source.Dock -> when (charge.kind) {
                ChargeKind.Unknown -> "Docked"
                ChargeKind.Held -> "Docked, $held"
                else -> "Docked · ${charge.short}"
            }
            Source.Unknown, Source.UsbDevice -> when (charge.kind) {
                ChargeKind.Held -> "Plugged in, $held"
                ChargeKind.Unknown -> "Plugged in"
                else -> charge.short
            }
        }
        val shortLabel = when (source) {
            Source.Wireless -> if (charge.kind == ChargeKind.Adding) "Wireless charging" else charge.short
            Source.Dock -> "Docked"
            else -> if (charge.kind == ChargeKind.Unknown) "Plugged in" else charge.short
        }
        return Status(label, shortLabel, source)
    }

    /**
     * Formats the USB modes the computer can use (most specific first; debugging last as it runs alongside the others)
     * plus [chargeShort] directly into a [StringBuilder], returning null when no mode is active.
     */
    private fun formatComputerModesStatus(
        usb: UsbLink?,
        adbEnabled: Boolean,
        chargeShort: String,
        source: Source
    ): Status? {
        val tethering = usb != null && (usb.rndis || usb.ncm)
        val mtp = usb?.mtp == true
        val ptp = usb?.ptp == true
        val midi = usb?.midi == true
        val uvc = usb?.uvc == true
        val accessory = usb?.accessory == true
        val audioSource = usb?.audioSource == true
        val debugging = usb?.adb ?: adbEnabled
        val firstMode = when {
            tethering -> "USB tethering"
            mtp -> "File transfer"
            ptp -> "Photo transfer"
            midi -> "MIDI"
            uvc -> "Webcam"
            accessory -> "USB accessory"
            audioSource -> "USB audio"
            debugging -> "USB debugging"
            else -> return null
        }
        val sb = StringBuilder(48)
        if (tethering) appendPart(sb, "USB tethering")
        if (mtp) appendPart(sb, "File transfer")
        if (ptp) appendPart(sb, "Photo transfer")
        if (midi) appendPart(sb, "MIDI")
        if (uvc) appendPart(sb, "Webcam")
        if (accessory) appendPart(sb, "USB accessory")
        if (audioSource) appendPart(sb, "USB audio")
        if (debugging) appendPart(sb, "USB debugging")
        sb.append(" · ").append(chargeShort)
        return Status(sb.toString(), firstMode, source)
    }

    private fun appendPart(sb: StringBuilder, part: String) {
        if (sb.isNotEmpty()) sb.append(" · ")
        sb.append(part)
    }

    private enum class ChargeKind { Adding, Full, Held, Unknown }

    private enum class ChargePhrase(val short: String, val kind: ChargeKind) {
        ChargingTooHot("Charging slowly, too warm", ChargeKind.Adding),
        ChargingTooCold("Charging slowly, too cold", ChargeKind.Adding),
        AdaptiveCharging("Adaptive charging", ChargeKind.Adding),
        ChargingOptimized("Charging optimized", ChargeKind.Adding),
        FastCharging("Fast charging", ChargeKind.Adding),
        Charging("Charging", ChargeKind.Adding),
        Full("Fully charged", ChargeKind.Full),
        PausedLongLife("Paused to protect battery", ChargeKind.Held),
        PausedAdaptive("Paused by adaptive charging", ChargeKind.Held),
        PausedTooHot("Paused, too warm", ChargeKind.Held),
        PausedTooCold("Paused, too cold", ChargeKind.Held),
        NotCharging("Not charging", ChargeKind.Held),
        PluggedIn("Plugged in", ChargeKind.Unknown)
    }

    private fun chargePhrase(state: BatteryReadings.ChargeState, chargingState: Int, fast: Boolean): ChargePhrase = when (state) {
        BatteryReadings.ChargeState.Charging -> when (chargingState) {
            CHARGING_STATE_TOO_HOT -> ChargePhrase.ChargingTooHot
            CHARGING_STATE_TOO_COLD -> ChargePhrase.ChargingTooCold
            CHARGING_STATE_ADAPTIVE -> ChargePhrase.AdaptiveCharging
            CHARGING_STATE_LONG_LIFE -> ChargePhrase.ChargingOptimized
            else -> if (fast) ChargePhrase.FastCharging else ChargePhrase.Charging
        }
        BatteryReadings.ChargeState.Full -> ChargePhrase.Full
        BatteryReadings.ChargeState.PluggedNotCharging -> when (chargingState) {
            CHARGING_STATE_LONG_LIFE -> ChargePhrase.PausedLongLife
            CHARGING_STATE_ADAPTIVE -> ChargePhrase.PausedAdaptive
            CHARGING_STATE_TOO_HOT -> ChargePhrase.PausedTooHot
            CHARGING_STATE_TOO_COLD -> ChargePhrase.PausedTooCold
            else -> ChargePhrase.NotCharging
        }
        BatteryReadings.ChargeState.PluggedUnknown, BatteryReadings.ChargeState.Discharging -> ChargePhrase.PluggedIn
    }

    /**
     * The header chip of the battery card: a health problem always shows, so an overheating phone on a charger is not
     * hidden behind "Charging"; otherwise a plugged-in phone shows its charging status, and a phone on battery its
     * health. Returns the label and whether it is the health rating.
     */
    fun headerChip(health: String, severity: BatteryReadings.HealthSeverity, status: Status?): Pair<String, Boolean> = when {
        severity != BatteryReadings.HealthSeverity.Ok -> health to true
        status != null -> status.shortLabel to false
        else -> health to true
    }
}
