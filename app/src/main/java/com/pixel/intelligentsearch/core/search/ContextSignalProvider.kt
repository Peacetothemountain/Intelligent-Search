package com.pixel.intelligentsearch.core.search

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.BatteryManager
import java.time.Instant
import java.time.ZoneId

/*
 * Zero-permission on-device Context Signal Provider by NG Designs.
 *
 * Reads three strictly local, zero-permission signals used to gently personalize Quick App ranking
 * on the empty search overlay:
 * 1. Time-of-day bucket (Morning 5–11, Midday 11–17, Evening 17–22, Night 22–5)
 * 2. External audio output connected (wired/USB/Bluetooth headphones, earbuds, speakers, hearing aids)
 * 3. Charging state (BatteryManager.isCharging)
 */
object ContextSignalProvider {

    enum class TimeBucket { MORNING, MIDDAY, EVENING, NIGHT }

    data class DeviceContext(
        val timeBucket: TimeBucket,
        val audioConnected: Boolean,
        val charging: Boolean
    )

    fun timeBucketFor(nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): TimeBucket {
        val hour = Instant.ofEpochMilli(nowMs).atZone(zone).hour
        return when (hour) {
            in 5..10 -> TimeBucket.MORNING
            in 11..16 -> TimeBucket.MIDDAY
            in 17..21 -> TimeBucket.EVENING
            else -> TimeBucket.NIGHT
        }
    }

    fun snapshot(context: Context, nowMs: Long = System.currentTimeMillis()): DeviceContext {
        val bucket = timeBucketFor(nowMs)
        val audioConnected = runCatching {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return@runCatching false
            am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { dev ->
                when (dev.type) {
                    AudioDeviceInfo.TYPE_WIRED_HEADSET,
                    AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                    AudioDeviceInfo.TYPE_USB_HEADSET,
                    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                    AudioDeviceInfo.TYPE_BLE_HEADSET,
                    AudioDeviceInfo.TYPE_BLE_SPEAKER,
                    AudioDeviceInfo.TYPE_HEARING_AID -> true
                    else -> false
                }
            }
        }.getOrDefault(false)
        val charging = runCatching {
            val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager ?: return@runCatching false
            bm.isCharging
        }.getOrDefault(false)
        return DeviceContext(
            timeBucket = bucket,
            audioConnected = audioConnected,
            charging = charging
        )
    }
}
