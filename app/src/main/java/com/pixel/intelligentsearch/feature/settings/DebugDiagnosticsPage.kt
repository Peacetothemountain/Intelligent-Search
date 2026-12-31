package com.pixel.intelligentsearch.feature.settings

import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import com.pixel.intelligentsearch.core.system.battery.ChargingStatus
import com.pixel.intelligentsearch.core.system.battery.BatteryReadings
import androidx.compose.ui.draw.clip
import android.content.Context
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.withContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.repeatOnLifecycle
import android.content.Intent
import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.animation.core.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.draw.*
import androidx.compose.ui.semantics.*

data class ProcessRamEntry(
    val name: String,
    val ramMb: Float
)

/** Process-wide so the learned current unit and sign survive reopening the page. */
private val batteryCurrentReader = BatteryReadings.CurrentReader()

/** Cached installed physical RAM (GB) keyed by app context so diagnostics avoids main-thread ActivityManager IPC. */
@Volatile
private var cachedPhysicalRamGb: Pair<java.lang.ref.WeakReference<Context>, Int>? = null

private const val STORAGE_BREAKDOWN_TTL_MS = 60_000L
private const val STORAGE_PARTITION_TTL_MS = 15_000L

private data class CachedStorageBreakdown(
    val sampledAtMs: Long,
    val appsBytes: Long,
    val mediaBytes: Long,
    val cacheBytes: Long
)

private data class CachedStorageSystemStats(
    val sampledAtMs: Long,
    val reportedTotalBytes: Long,
    val reportedFreeBytes: Long,
    val systemReclaimableBytes: Long,
    val appOwnCacheBytes: Long
)

/** Process-wide 60s cache for StorageStatsManager/StorageManager quota IPCs so initial telemetry never stalls. */
@Volatile
private var cachedStorageSystemStats: CachedStorageSystemStats? = null

/** Process-wide 60s cache for StorageStatsManager package scans so the 2.5s battery/RAM poll stays instant. */
@Volatile
private var cachedStorageBreakdown: CachedStorageBreakdown? = null

/** Process-wide latest full diagnostics sample keyed by app context so reopening or switching tabs renders real data on frame 0. */
@Volatile
private var cachedDiagnosticsSample: Pair<java.lang.ref.WeakReference<Context>, DiagnosticsSample>? = null

/** Process-wide latest storage reading keyed by app context so Device Health renders Internal Storage on frame 0. */
@Volatile
private var cachedStorageSnapshot: Pair<java.lang.ref.WeakReference<Context>, StorageSnapshot>? = null

@Volatile
private var cachedStorageSnapshotMs: Long = Long.MIN_VALUE

/** Monotonic revision bumped whenever async storage enrichment completes so live samplers refresh immediately. */
private val storageDataRevision = java.util.concurrent.atomic.AtomicLong(0L)

/** Deduplicates background storage enrichment (quota IPCs + per-UID breakdown) across concurrent polls/prewarms. */
private val storageEnrichmentInFlight = java.util.concurrent.atomic.AtomicBoolean(false)

/** Active Device Health page wake callback so an in-flight prewarm wakes the UI immediately upon completion. */
@Volatile
private var activeStorageWake: (() -> Unit)? = null

/**
 * Pre-populates [cachedStorageSnapshot], system quota stats, and per-UID breakdown off the main thread when
 * Settings opens so opening Device Health shows Internal Storage immediately alongside Battery and RAM.
 */
internal fun prewarmDiagnosticsStorage(context: Context) {
    val appContext = context.applicationContext ?: context
    val nowMs = android.os.SystemClock.elapsedRealtime()
    val existingSnap = cachedStorageSnapshot?.takeIf { it.first.get() === appContext }?.second
    val existingStats = cachedStorageSystemStats
    val existingBreakdown = cachedStorageBreakdown
    val allFresh = existingSnap != null &&
        cachedStorageSnapshotMs != Long.MIN_VALUE &&
        (nowMs - cachedStorageSnapshotMs) in 0L..STORAGE_PARTITION_TTL_MS &&
        existingStats != null && (nowMs - existingStats.sampledAtMs) in 0L..STORAGE_BREAKDOWN_TTL_MS &&
        existingBreakdown != null && (nowMs - existingBreakdown.sampledAtMs) in 0L..STORAGE_BREAKDOWN_TTL_MS
    if (allFresh) return

    val sampler = DeviceDiagnosticsSampler(appContext)
    sampler.readFastStorageSnapshot(appContext, nowMs)
    // Also warm one battery+memory+fast-storage sample so Battery & RAM gauges render with real readings on frame 0.
    runCatching {
        val warmSample = sampler.sample()
        cachedDiagnosticsSample = java.lang.ref.WeakReference(appContext) to warmSample
    }
    sampler.runStorageEnrichment(appContext, onReady = null)
}

@androidx.compose.runtime.Immutable
internal data class MemorySnapshot(
    val totalGb: Double,
    val usedGb: Double,
    val availGb: Double,
    val pct: Int,
    val zRamUsedGb: Double,
    val zRamTotalGb: Double,
    val cachedGb: Double,
    val isLowMem: Boolean,
    val thresholdMb: Int,
    val memPressure: String,
    val processes: List<ProcessRamEntry>,
    val breakdownAvailable: Boolean,
    val physicalGb: Int
)

@androidx.compose.runtime.Immutable
internal data class BatteryTelemetrySnapshot(
    val level: Int,
    val temp: Float,
    val volt: Float,
    val watts: Float?,
    val health: String,
    val healthSeverity: BatteryReadings.HealthSeverity,
    val cycles: Int,
    val technology: String,
    val thermalStatus: String,
    val isCharging: Boolean,
    val chargingRateStr: String,
    val timeEstimateStr: String,
    /** What the phone is plugged into and doing, or null on battery; [chargingRateStr] is its full label. */
    val power: ChargingStatus.Status? = null,
    /** Whether [watts] is going into the battery (true) or out of it (false); null when that isn't known. */
    val powerIn: Boolean? = null
)

/** Test tag of the battery card's header chip, which shows the charging status (or a health warning). */
internal const val BATTERY_STATUS_CHIP_TAG = "battery_status_chip"

/**
 * Fires when the phone is plugged in or unplugged, starts or stops charging, or changes USB mode, so the page can
 * read again at once instead of at its next poll. Registered only while collected.
 */
internal fun powerChangeEvents(context: Context): kotlinx.coroutines.flow.Flow<Unit> = kotlinx.coroutines.flow.callbackFlow {
    val appContext = context.applicationContext ?: context
    // The battery broadcast also fires for every level and voltage step; only plug and charging changes count.
    var lastPlugState: Pair<Int, Int>? = null
    val receiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(receiverContext: Context?, intent: Intent?) {
            intent ?: return
            if (intent.action == Intent.ACTION_BATTERY_CHANGED) {
                val plugState = intent.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0) to
                    intent.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1)
                val changed = lastPlugState != null && plugState != lastPlugState
                lastPlugState = plugState
                if (changed) trySend(Unit)
            } else if (!isInitialStickyBroadcast) {
                trySend(Unit)
            }
        }
    }
    val filter = android.content.IntentFilter().apply {
        addAction(Intent.ACTION_BATTERY_CHANGED)
        addAction(Intent.ACTION_POWER_CONNECTED)
        addAction(Intent.ACTION_POWER_DISCONNECTED)
        addAction(ChargingStatus.ACTION_USB_STATE)
    }
    androidx.core.content.ContextCompat.registerReceiver(appContext, receiver, filter, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
    awaitClose { appContext.unregisterReceiver(receiver) }
}

/**
 * The memory pressure chip's background and label colours, as a pair: Material container roles with the text
 * colour made for each, so every level stays legible in both themes.
 */
internal fun pressureChipColors(pressure: String, scheme: ColorScheme): Pair<Color, Color> = when (pressure) {
    "Critical" -> scheme.error to scheme.onError
    "High Load" -> scheme.errorContainer to scheme.onErrorContainer
    "Moderate" -> scheme.tertiaryContainer to scheme.onTertiaryContainer
    else -> scheme.secondaryContainer to scheme.onSecondaryContainer
}

@androidx.compose.runtime.Immutable
internal data class StorageCategory(
    val name: String,
    val gb: Double,
    val role: Role
) {
    enum class Role { Apps, Media, SystemOs, Cache }
}

@androidx.compose.runtime.Immutable
internal data class StorageSnapshot(
    val totalGb: Double,
    val userPoolGb: Double,
    val usedGb: Double,
    val freeGb: Double,
    val usedPercent: Int,
    val reclaimableGb: Double,
    val categories: List<StorageCategory>,
    val status: String
)

/** One battery, memory and storage reading for the diagnostics page. */
@androidx.compose.runtime.Immutable
internal data class DiagnosticsSample(
    val battery: BatteryTelemetrySnapshot,
    val memory: MemorySnapshot,
    val storage: StorageSnapshot? = null
)

/**
 * Takes one reading per call, off the main thread. A sampler carries the battery current's smoothing from one
 * reading to the next, so the page starts a new one each time it comes back into view.
 */
internal fun interface DiagnosticsSampler {
    fun sample(): DiagnosticsSample
}

/** The phone's own battery and memory readings. */
internal class DeviceDiagnosticsSampler(
    context: Context,
    private val asyncScope: kotlinx.coroutines.CoroutineScope? = null,
    private val onStorageBreakdownReady: (() -> Unit)? = null
) : DiagnosticsSampler {
    private val appContext = context.applicationContext ?: context
    private val actMgr = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
    private val bm = appContext.getSystemService(Context.BATTERY_SERVICE) as? android.os.BatteryManager

    // Carried across polls: the smoothed net current behind the time estimates, reset whenever the charging
    // state changes. The current unit and sign are learned process-wide by batteryCurrentReader.
    private var smoothedNetMa: Float? = null
    private var lastChargeState: BatteryReadings.ChargeState? = null
    @Volatile private var lastStorageSampleMs: Long = Long.MIN_VALUE
    @Volatile private var lastStorageRevision: Long = -1L
    @Volatile private var lastStorageSnapshot: StorageSnapshot? = null

    override fun sample(): DiagnosticsSample {
        val ifilter = android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        val batteryStatus = appContext.registerReceiver(null, ifilter)
        val lvl = batteryStatus?.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryStatus?.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, -1) ?: -1
        val bLevel = if (lvl >= 0 && scale > 0) (lvl * 100 / scale) else 0

        val t = batteryStatus?.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
        val bTemp = t / 10f

        val v = batteryStatus?.getIntExtra(android.os.BatteryManager.EXTRA_VOLTAGE, 0) ?: 0
        val bVolt = v / 1000f

        val status = batteryStatus?.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1) ?: -1
        val plugged = batteryStatus?.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val chargeState = BatteryReadings.chargeState(status, plugged)
        if (chargeState != lastChargeState) {
            // Also covers the page opening: plug changes made while it was closed were not seen.
            smoothedNetMa = null
            lastChargeState = chargeState
            synchronized(batteryCurrentReader) {
                batteryCurrentReader.restartSettleWindow()
            }
        }

        val h = batteryStatus?.getIntExtra(android.os.BatteryManager.EXTRA_HEALTH, android.os.BatteryManager.BATTERY_HEALTH_UNKNOWN)
            ?: android.os.BatteryManager.BATTERY_HEALTH_UNKNOWN
        val bHealth = BatteryReadings.healthLabel(h)
        val bHealthSeverity = BatteryReadings.healthSeverity(h)

        // Cycle count is part of the battery broadcast from Android 14 (API 34); 0 is valid on a new battery.
        val cycles = if (Build.VERSION.SDK_INT >= 34) {
            batteryStatus?.getIntExtra(android.os.BatteryManager.EXTRA_CYCLE_COUNT, -1) ?: -1
        } else {
            -1
        }

        // Only what the phone reports: a guessed "Li-ion" would read as a fact.
        val bTechnology = batteryStatus?.getStringExtra(android.os.BatteryManager.EXTRA_TECHNOLOGY)?.takeIf { it.isNotBlank() }.orEmpty()

        // Device-wide thermal throttling state (not battery temperature).
        val pmPower = appContext.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
        val bThermalStatus = DiagnosticsReadings.thermalLabel(
            try { pmPower?.currentThermalStatus } catch (_: Exception) { null }
        ) ?: "N/A"

        // Net current into the battery (negative while draining): CURRENT_NOW for live power and for
        // learning the unit and sign; CURRENT_AVERAGE (smoothed further) for time estimates once the plug
        // state has settled and it agrees with CURRENT_NOW, so a stale or differently scaled average
        // can't drive them.
        val unplugged = chargeState == BatteryReadings.ChargeState.Discharging
        val nowMs = android.os.SystemClock.elapsedRealtime()
        val rawCurrentNow = try { bm?.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) } catch (_: Throwable) { null } ?: Int.MIN_VALUE
        val rawCurrentAvg = try { bm?.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE) } catch (_: Throwable) { null } ?: Int.MIN_VALUE
        val netNowMa: Float?
        val netAvgMa: Float?
        val currentSettled: Boolean
        val signLocked: Boolean
        synchronized(batteryCurrentReader) {
            netNowMa = batteryCurrentReader.readNow(rawCurrentNow, unplugged, nowMs)
            netAvgMa = batteryCurrentReader.convert(rawCurrentAvg)
            currentSettled = batteryCurrentReader.isSettled(nowMs)
            signLocked = batteryCurrentReader.signLocked
        }
        val netForEstimate = if (currentSettled && BatteryReadings.averageAgrees(netNowMa, netAvgMa)) netAvgMa else netNowMa
        if (netForEstimate != null) smoothedNetMa = BatteryReadings.smooth(smoothedNetMa, netForEstimate)
        val bWatts = if (bVolt > 0f && netNowMa != null) bVolt * kotlin.math.abs(netNowMa) / 1000f else null
        // Which way the power is going. On battery it can only be going out. Plugged in, the current's sign says
        // once an unplugged reading has confirmed it; until then a charging phone is taken to be gaining.
        val bPowerIn: Boolean? = when {
            netNowMa == null -> null
            unplugged -> false
            signLocked -> netNowMa > 0f
            chargeState == BatteryReadings.ChargeState.Charging -> true
            else -> null
        }

        // CHARGE_COUNTER is µAh; dropped when it implies an implausible full capacity.
        val chargeMah = try {
            val cc = bm?.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER) ?: Int.MIN_VALUE
            if (cc != Int.MIN_VALUE && cc > 0) cc / 1000f else null
        } catch (_: Throwable) { null }?.takeIf { mah ->
            bLevel < 10 || (mah / (bLevel / 100f)) in 1000f..20000f
        }

        fun untilEmpty(otherwise: String): String {
            val minutes = BatteryReadings.minutesUntilEmpty(chargeMah, smoothedNetMa)
            return when {
                minutes == null -> otherwise
                minutes > 7 * 24 * 60 -> "Over a week left"
                else -> "${DiagnosticsReadings.formatMinutes(minutes)} until empty"
            }
        }

        // What the phone is plugged into: the sticky USB state says whether a computer is on the other end and which
        // USB modes are on; the debugging setting stands in when that broadcast can't be read.
        val usbState = try {
            androidx.core.content.ContextCompat.registerReceiver(
                appContext, null, android.content.IntentFilter(ChargingStatus.ACTION_USB_STATE),
                androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED
            )
        } catch (_: Throwable) { null }
        val usbLink = usbState?.let { usb -> ChargingStatus.UsbLink.from { usb.getBooleanExtra(it, false) } }
        val adbEnabled = try {
            android.provider.Settings.Global.getInt(appContext.contentResolver, android.provider.Settings.Global.ADB_ENABLED, 0) == 1
        } catch (_: Throwable) { false }
        val power = ChargingStatus.status(
            plugged = plugged,
            chargeState = chargeState,
            usb = usbLink,
            adbEnabled = adbEnabled,
            chargingState = batteryStatus?.getIntExtra(ChargingStatus.EXTRA_CHARGING_STATUS, 0) ?: 0,
            fastCharging = (bWatts ?: 0f) >= 15f
        )

        val bChargingRateStr = power?.label ?: "Discharging"
        val bTimeEstimateStr: String
        when (chargeState) {
            BatteryReadings.ChargeState.Charging -> {
                val systemMs = try { bm?.computeChargeTimeRemaining() ?: -1L } catch (_: Throwable) { -1L }
                // Until an unplugged reading has confirmed the vendor's sign, the direction is unproven:
                // trust the CHARGING status for the estimate and never claim the phone is losing charge.
                val signKnown = signLocked
                val chargeInMa = if (signKnown) smoothedNetMa else smoothedNetMa?.let { kotlin.math.abs(it) }
                val minutes = if (systemMs > 0L) (systemMs / 60_000L).toInt().coerceAtLeast(1)
                    else BatteryReadings.minutesUntilFull(chargeMah, bLevel, chargeInMa)
                // Both the live and the smoothed current must show a drain, so a lagging average right
                // after plugging in can't claim the phone is losing charge.
                val draining = signKnown && (netNowMa ?: 0f) < -20f && (smoothedNetMa ?: 0f) < -20f
                bTimeEstimateStr = when {
                    bLevel >= 100 -> "Fully charged"
                    systemMs > 0L && minutes != null && minutes <= 48 * 60 ->
                        "${DiagnosticsReadings.formatMinutes(minutes)} until full"
                    draining -> "Not gaining charge"
                    minutes == null -> "Estimating…"
                    minutes > 48 * 60 -> "Charging slowly"
                    else -> "${DiagnosticsReadings.formatMinutes(minutes)} until full"
                }
            }
            BatteryReadings.ChargeState.Full -> {
                bTimeEstimateStr = "Fully charged"
            }
            BatteryReadings.ChargeState.PluggedNotCharging -> {
                // The charger is not adding charge; the phone may still be running down slowly.
                bTimeEstimateStr = untilEmpty(otherwise = "Charging paused")
            }
            BatteryReadings.ChargeState.PluggedUnknown, BatteryReadings.ChargeState.Discharging -> {
                bTimeEstimateStr = untilEmpty(otherwise = "Estimating…")
            }
        }

        val batterySnap = BatteryTelemetrySnapshot(
            level = bLevel,
            temp = bTemp,
            volt = bVolt,
            watts = bWatts,
            powerIn = bPowerIn,
            health = bHealth,
            healthSeverity = bHealthSeverity,
            cycles = cycles,
            technology = bTechnology,
            thermalStatus = bThermalStatus,
            isCharging = chargeState == BatteryReadings.ChargeState.Charging ||
                chargeState == BatteryReadings.ChargeState.Full,
            chargingRateStr = bChargingRateStr,
            timeEstimateStr = bTimeEstimateStr,
            power = power
        )

        // Memory: the kernel's own MemAvailable, the same figure ActivityManager reports as availMem.
        val memInfo = android.app.ActivityManager.MemoryInfo()
        actMgr?.getMemoryInfo(memInfo)
        val procMem = try {
            DiagnosticsReadings.parseMemInfo(java.io.File("/proc/meminfo").readText())
        } catch (_: Throwable) { null }
        val figures = DiagnosticsReadings.memoryFigures(procMem, memInfo.totalMem, memInfo.availMem)

        // Decimal gigabytes, as Android Settings displays memory.
        val totGb = figures.totalBytes / 1_000_000_000.0
        val usdGb = figures.usedBytes / 1_000_000_000.0
        val avlGb = figures.availableBytes / 1_000_000_000.0
        val advertised = if (Build.VERSION.SDK_INT >= 34) memInfo.advertisedMem else -1L
        val physGb = DiagnosticsReadings.retailRamGb(advertised, figures.totalBytes)
        if (physGb > 0) cachedPhysicalRamGb = java.lang.ref.WeakReference(appContext) to physGb

        // /proc/meminfo reports KiB; convert to bytes before scaling to decimal units.
        fun kbToGb(kb: Long) = kb * 1024.0 / 1_000_000_000.0
        fun bytesToMb(bytes: Long) = bytes / 1_000_000f
        val swapTotalKb = procMem?.swapTotalKb ?: 0L
        val swapUsedKb = (swapTotalKb - (procMem?.swapFreeKb ?: swapTotalKb)).coerceAtLeast(0L)
        val fileCacheKb = (procMem?.cachedKb ?: 0L) + (procMem?.buffersKb ?: 0L)

        val isLow = memInfo.lowMemory
        val threshMb = (memInfo.threshold / (1024L * 1024L)).toInt()
        val pressure = DiagnosticsReadings.memoryPressure(isLow, figures.availablePercent)

        // Used memory split into parts that add up to it; file cache the kernel can reclaim is in Available.
        val breakdown = DiagnosticsReadings.usedBreakdown(procMem, figures.usedBytes)
        val hasBreakdown = breakdown != null
        val topProcessesList = if (breakdown != null) listOf(
            ProcessRamEntry(name = "Apps", ramMb = bytesToMb(breakdown.appsBytes)),
            ProcessRamEntry(name = "Kernel", ramMb = bytesToMb(breakdown.kernelBytes)),
            ProcessRamEntry(name = "Other", ramMb = bytesToMb(breakdown.otherBytes))
        ) else emptyList()

        val memSnap = MemorySnapshot(
            totalGb = totGb,
            usedGb = usdGb,
            availGb = avlGb,
            pct = figures.usedPercent,
            zRamUsedGb = kbToGb(swapUsedKb),
            zRamTotalGb = kbToGb(swapTotalKb),
            cachedGb = kbToGb(fileCacheKb),
            isLowMem = isLow,
            thresholdMb = threshMb,
            memPressure = pressure,
            processes = topProcessesList,
            breakdownAvailable = hasBreakdown,
            physicalGb = physGb
        )

        val storageSnap = readStorageSnapshot(appContext, nowMs)

        return DiagnosticsSample(batterySnap, memSnap, storageSnap)
    }

    private fun readStorageSnapshot(ctx: Context, nowMs: Long): StorageSnapshot? {
        val currentRev = storageDataRevision.get()
        val cachedSnap = lastStorageSnapshot
        if (
            cachedSnap != null &&
            lastStorageRevision == currentRev &&
            lastStorageSampleMs != Long.MIN_VALUE &&
            (nowMs - lastStorageSampleMs) in 0L..STORAGE_PARTITION_TTL_MS
        ) {
            return cachedSnap
        }
        val scope = asyncScope
        if (scope != null) {
            val freshStats = cachedStorageSystemStats?.takeIf { (nowMs - it.sampledAtMs) in 0L..STORAGE_BREAKDOWN_TTL_MS }
            val freshBreakdown = cachedStorageBreakdown?.takeIf { (nowMs - it.sampledAtMs) in 0L..STORAGE_BREAKDOWN_TTL_MS }
            if (freshStats == null || freshBreakdown == null) {
                scheduleStorageEnrichment(ctx, scope)
            }
            return buildStorageSnapshot(
                ctx = ctx,
                nowMs = nowMs,
                systemStats = freshStats ?: cachedStorageSystemStats,
                breakdown = freshBreakdown ?: cachedStorageBreakdown,
                revision = currentRev
            )
        }
        // Synchronous path (used by unit tests with asyncScope == null).
        val storageStats = ctx.getSystemService(Context.STORAGE_STATS_SERVICE) as? android.app.usage.StorageStatsManager
        val storageManager = ctx.getSystemService(Context.STORAGE_SERVICE) as? android.os.storage.StorageManager
        val uuid = android.os.storage.StorageManager.UUID_DEFAULT
        val stats = readStorageSystemStats(ctx, storageStats, storageManager, uuid, nowMs)
        val breakdown = cachedStorageBreakdown?.takeIf { (nowMs - it.sampledAtMs) in 0L..STORAGE_BREAKDOWN_TTL_MS }
            ?: storageStats?.let { scanStorageBreakdown(ctx, it, uuid, nowMs) }
        return buildStorageSnapshot(ctx, nowMs, stats, breakdown, currentRev)
    }

    /** Fast StatFs-only snapshot (~0.05 ms, no installd IPC) used to seed process cache immediately. */
    internal fun readFastStorageSnapshot(ctx: Context, nowMs: Long): StorageSnapshot? {
        val stats = cachedStorageSystemStats?.takeIf { (nowMs - it.sampledAtMs) in 0L..STORAGE_BREAKDOWN_TTL_MS }
            ?: cachedStorageSystemStats
        val breakdown = cachedStorageBreakdown?.takeIf { (nowMs - it.sampledAtMs) in 0L..STORAGE_BREAKDOWN_TTL_MS }
            ?: cachedStorageBreakdown
        return buildStorageSnapshot(ctx, nowMs, stats, breakdown, storageDataRevision.get())
    }

    private fun buildStorageSnapshot(
        ctx: Context,
        nowMs: Long,
        systemStats: CachedStorageSystemStats?,
        breakdown: CachedStorageBreakdown?,
        revision: Long
    ): StorageSnapshot? = runCatching {
        val dataStat = android.os.StatFs(android.os.Environment.getDataDirectory().path)
        val stat = if (dataStat.totalBytes > 0L) {
            dataStat
        } else {
            android.os.StatFs(ctx.filesDir.path)
        }
        val userPoolBytes = stat.totalBytes.coerceAtLeast(0L)
        if (userPoolBytes <= 0L) return null

        val reportedTotalBytes = systemStats?.reportedTotalBytes ?: 0L
        val totalBytes = if (reportedTotalBytes >= userPoolBytes) reportedTotalBytes else userPoolBytes
        val reportedFreeBytes = systemStats?.reportedFreeBytes ?: -1L
        val freeBytes = (if (reportedFreeBytes in 0L..totalBytes) reportedFreeBytes else stat.availableBytes)
            .coerceIn(0L, totalBytes)
        val usedBytes = (totalBytes - freeBytes).coerceAtLeast(0L)

        val systemReclaimableBytes = systemStats?.systemReclaimableBytes ?: 0L
        val appOwnCacheBytes = systemStats?.appOwnCacheBytes ?: 0L
        val osPartitionBytes = (totalBytes - userPoolBytes).coerceAtLeast(0L)

        val reclaimableBytes: Long
        val categories = buildList {
            if (breakdown != null) {
                val appsBytes = breakdown.appsBytes.coerceIn(0L, usedBytes)
                val mediaBytes = breakdown.mediaBytes.coerceIn(0L, (usedBytes - appsBytes).coerceAtLeast(0L))
                val cacheBytes = maxOf(breakdown.cacheBytes, systemReclaimableBytes, appOwnCacheBytes)
                    .coerceIn(0L, (usedBytes - appsBytes - mediaBytes).coerceAtLeast(0L))
                val systemBytes = (usedBytes - appsBytes - mediaBytes - cacheBytes).coerceAtLeast(0L)
                reclaimableBytes = cacheBytes

                if (appsBytes > 0L) add(StorageCategory("Apps", appsBytes / 1_000_000_000.0, StorageCategory.Role.Apps))
                if (mediaBytes > 0L) add(StorageCategory("Media", mediaBytes / 1_000_000_000.0, StorageCategory.Role.Media))
                if (systemBytes > 0L) add(StorageCategory("System OS", systemBytes / 1_000_000_000.0, StorageCategory.Role.SystemOs))
                if (cacheBytes > 0L) add(StorageCategory("Cache", cacheBytes / 1_000_000_000.0, StorageCategory.Role.Cache))
            } else {
                // Honest partition-level telemetry when Usage Access is not granted or breakdown is warming.
                val cacheBytes = maxOf(systemReclaimableBytes, appOwnCacheBytes).coerceIn(0L, usedBytes)
                val systemBytes = osPartitionBytes.coerceIn(0L, (usedBytes - cacheBytes).coerceAtLeast(0L))
                val appsAndFilesBytes = (usedBytes - systemBytes - cacheBytes).coerceAtLeast(0L)
                reclaimableBytes = cacheBytes

                if (appsAndFilesBytes > 0L) {
                    add(StorageCategory("Apps and Files", appsAndFilesBytes / 1_000_000_000.0, StorageCategory.Role.Apps))
                }
                if (systemBytes > 0L) {
                    add(StorageCategory("System OS", systemBytes / 1_000_000_000.0, StorageCategory.Role.SystemOs))
                }
                if (cacheBytes > 0L) {
                    add(StorageCategory("Cache", cacheBytes / 1_000_000_000.0, StorageCategory.Role.Cache))
                }
            }
        }

        val totalGb = totalBytes / 1_000_000_000.0
        val userPoolGb = userPoolBytes / 1_000_000_000.0
        val freeGb = freeBytes / 1_000_000_000.0
        val usedGb = usedBytes / 1_000_000_000.0
        val reclaimableGb = reclaimableBytes / 1_000_000_000.0
        val usedPct = kotlin.math.round((usedBytes * 100.0) / totalBytes).toInt().coerceIn(0, 100)
        StorageSnapshot(
            totalGb = totalGb,
            userPoolGb = userPoolGb,
            usedGb = usedGb,
            freeGb = freeGb,
            usedPercent = usedPct,
            reclaimableGb = reclaimableGb,
            categories = categories,
            status = storageStatusLabel(usedPct)
        ).also { snap ->
            lastStorageSnapshot = snap
            lastStorageSampleMs = nowMs
            lastStorageRevision = revision
            cachedStorageSnapshot = java.lang.ref.WeakReference(appContext) to snap
            cachedStorageSnapshotMs = nowMs
        }
    }.getOrNull()

    private fun scheduleStorageEnrichment(ctx: Context, scope: kotlinx.coroutines.CoroutineScope) {
        if (!storageEnrichmentInFlight.compareAndSet(false, true)) return
        scope.launch(Dispatchers.IO) {
            try {
                executeStorageEnrichment(ctx, onStorageBreakdownReady)
            } finally {
                storageEnrichmentInFlight.set(false)
            }
        }
    }

    /** Runs deduplicated quota IPCs + per-UID breakdown off-main and wakes any active Diagnostics page. */
    internal fun runStorageEnrichment(ctx: Context, onReady: (() -> Unit)?) {
        if (!storageEnrichmentInFlight.compareAndSet(false, true)) return
        try {
            executeStorageEnrichment(ctx, onReady)
        } finally {
            storageEnrichmentInFlight.set(false)
        }
    }

    private fun executeStorageEnrichment(ctx: Context, onReady: (() -> Unit)?) {
        val storageStats = ctx.getSystemService(Context.STORAGE_STATS_SERVICE) as? android.app.usage.StorageStatsManager
        val storageManager = ctx.getSystemService(Context.STORAGE_SERVICE) as? android.os.storage.StorageManager
        val uuid = android.os.storage.StorageManager.UUID_DEFAULT

        // Stage 1: system quota / reclaimable cache IPCs (publishes immediately before the 200-UID scan).
        val statsNow = android.os.SystemClock.elapsedRealtime()
        val currentStats = cachedStorageSystemStats
        if (currentStats == null || (statsNow - currentStats.sampledAtMs) !in 0L..STORAGE_BREAKDOWN_TTL_MS) {
            val freshStats = readStorageSystemStats(ctx, storageStats, storageManager, uuid, statsNow)
            cachedStorageSystemStats = freshStats
            val rev = storageDataRevision.incrementAndGet()
            buildStorageSnapshot(ctx, statsNow, freshStats, cachedStorageBreakdown, rev)
            onReady?.invoke()
            activeStorageWake?.invoke()
        }

        // Stage 2: per-UID Apps / Media / Cache breakdown when Usage Access is granted.
        if (storageStats != null) {
            val bdNow = android.os.SystemClock.elapsedRealtime()
            val currentBd = cachedStorageBreakdown
            if (currentBd == null || (bdNow - currentBd.sampledAtMs) !in 0L..STORAGE_BREAKDOWN_TTL_MS) {
                val freshBreakdown = scanStorageBreakdown(ctx, storageStats, uuid, bdNow)
                if (freshBreakdown != null) {
                    val rev = storageDataRevision.incrementAndGet()
                    buildStorageSnapshot(ctx, bdNow, cachedStorageSystemStats, freshBreakdown, rev)
                    onReady?.invoke()
                    activeStorageWake?.invoke()
                }
            }
        }
    }

    private fun readStorageSystemStats(
        ctx: Context,
        storageStats: android.app.usage.StorageStatsManager?,
        storageManager: android.os.storage.StorageManager?,
        uuid: java.util.UUID,
        nowMs: Long
    ): CachedStorageSystemStats {
        val reportedTotalBytes = runCatching { storageStats?.getTotalBytes(uuid) ?: 0L }.getOrDefault(0L)
        val reportedFreeBytes = runCatching { storageStats?.getFreeBytes(uuid) ?: -1L }.getOrDefault(-1L)
        val allocatableBytes = runCatching { storageManager?.getAllocatableBytes(uuid) ?: 0L }.getOrDefault(0L)
        val freeForDelta = if (reportedFreeBytes >= 0L) reportedFreeBytes else {
            runCatching { android.os.StatFs(android.os.Environment.getDataDirectory().path).availableBytes }.getOrDefault(0L)
        }
        val systemReclaimableBytes = (allocatableBytes - freeForDelta).coerceAtLeast(0L)
        val appOwnCacheBytes = boundedDirectoryBytes(ctx.cacheDir) + boundedDirectoryBytes(ctx.codeCacheDir)
        return CachedStorageSystemStats(
            sampledAtMs = nowMs,
            reportedTotalBytes = reportedTotalBytes,
            reportedFreeBytes = reportedFreeBytes,
            systemReclaimableBytes = systemReclaimableBytes,
            appOwnCacheBytes = appOwnCacheBytes
        )
    }

    private fun scanStorageBreakdown(
        ctx: Context,
        storageStats: android.app.usage.StorageStatsManager,
        uuid: java.util.UUID,
        nowMs: Long
    ): CachedStorageBreakdown? {
        if (!runCatching { com.pixel.intelligentsearch.core.wellbeing.WellbeingRepository.hasAccess(ctx) }.getOrDefault(false)) {
            return null
        }

        return runCatching {
            val userHandle = android.os.Process.myUserHandle()
            val ext = storageStats.queryExternalStatsForUser(uuid, userHandle)
            val mediaBytes = (ext.totalBytes - ext.appBytes)
                .coerceAtLeast(ext.imageBytes + ext.videoBytes + ext.audioBytes)
                .coerceAtLeast(0L)

            val installed = ctx.packageManager.getInstalledApplications(0)
            val seenUids = HashSet<Int>(installed.size)
            var appsBytes = 0L
            var cacheBytes = 0L
            for (appInfo in installed) {
                if (!seenUids.add(appInfo.uid)) continue
                val stats = runCatching { storageStats.queryStatsForUid(uuid, appInfo.uid) }.getOrNull() ?: continue
                appsBytes += stats.appBytes + (stats.dataBytes - stats.cacheBytes).coerceAtLeast(0L)
                cacheBytes += stats.cacheBytes
            }
            if (appsBytes <= 0L && mediaBytes <= 0L && cacheBytes <= 0L) return null
            CachedStorageBreakdown(
                sampledAtMs = nowMs,
                appsBytes = appsBytes,
                mediaBytes = mediaBytes,
                cacheBytes = cacheBytes
            ).also { cachedStorageBreakdown = it }
        }.getOrNull()
    }

    /** Bounded recursive size walk so sampling cache directories never stalls even if large. */
    private fun boundedDirectoryBytes(root: java.io.File?, maxEntries: Int = 512): Long {
        if (root == null || !root.exists()) return 0L
        var total = 0L
        var seen = 0
        val stack = ArrayDeque<java.io.File>()
        stack.addLast(root)
        while (stack.isNotEmpty() && seen < maxEntries) {
            val dir = stack.removeLast()
            val children = dir.listFiles() ?: continue
            for (child in children) {
                if (++seen > maxEntries) break
                if (child.isDirectory) stack.addLast(child) else total += child.length()
            }
        }
        return total
    }
}

@Composable
internal fun BatteryAndMemoryDiagnosticsPage(
    context: Context,
    newSampler: ((Context) -> DiagnosticsSampler)? = null,
    powerEvents: (Context) -> kotlinx.coroutines.flow.Flow<Unit> = ::powerChangeEvents
) {
    val appContext = context.applicationContext ?: context
    val initialSample = remember(appContext, newSampler) {
        if (newSampler == null) cachedDiagnosticsSample?.takeIf { it.first.get() === appContext }?.second else null
    }
    var batteryLevel by remember { mutableIntStateOf(initialSample?.battery?.level ?: 0) }
    var batteryTemp by remember { mutableFloatStateOf(initialSample?.battery?.temp ?: 0f) }
    var batteryVolt by remember { mutableFloatStateOf(initialSample?.battery?.volt ?: 0f) }
    var batteryWatts by remember { mutableStateOf(initialSample?.battery?.watts) }
    var batteryPowerIn by remember { mutableStateOf(initialSample?.battery?.powerIn) }
    var batteryHealth by remember { mutableStateOf(initialSample?.battery?.health ?: BatteryReadings.HEALTH_NOT_REPORTED) }
    var batteryHealthSeverity by remember { mutableStateOf(initialSample?.battery?.healthSeverity ?: BatteryReadings.HealthSeverity.Ok) }
    var batteryCycles by remember { mutableIntStateOf(initialSample?.battery?.cycles ?: -1) }
    var batteryTechnology by remember { mutableStateOf(initialSample?.battery?.technology ?: "") }
    var thermalStatus by remember { mutableStateOf(initialSample?.battery?.thermalStatus ?: "Normal") }
    var isCharging by remember { mutableStateOf(initialSample?.battery?.isCharging ?: false) }
    var chargingRateStr by remember { mutableStateOf(initialSample?.battery?.chargingRateStr ?: "Reading battery…") }
    var timeEstimateStr by remember { mutableStateOf(initialSample?.battery?.timeEstimateStr ?: "Estimating…") }
    var power by remember { mutableStateOf(initialSample?.battery?.power) }

    var totalRamGb by remember { mutableStateOf(initialSample?.memory?.let { String.format(java.util.Locale.US, "%.1f", it.totalGb) } ?: "0.0") }
    var usedRamGb by remember { mutableStateOf(initialSample?.memory?.let { String.format(java.util.Locale.US, "%.1f", it.usedGb) } ?: "0.0") }
    var usedRamPercent by remember { mutableIntStateOf(initialSample?.memory?.pct ?: 0) }
    var hasSampled by remember { mutableStateOf(initialSample != null) }
    var availableRamGb by remember { mutableStateOf(initialSample?.memory?.let { String.format(java.util.Locale.US, "%.1f", it.availGb) } ?: "0.0") }
    var availableRamMb by remember { mutableFloatStateOf(initialSample?.memory?.let { (it.availGb * 1000.0).toFloat() } ?: 0f) }
    var physicalRamGb by remember(appContext) {
        mutableIntStateOf(initialSample?.memory?.physicalGb ?: cachedPhysicalRamGb?.takeIf { it.first.get() === appContext }?.second ?: 0)
    }
    var zRamUsedGb by remember { mutableStateOf(initialSample?.memory?.let { String.format(java.util.Locale.US, "%.1f", it.zRamUsedGb) } ?: "0.0") }
    var zRamTotalGb by remember { mutableStateOf(initialSample?.memory?.let { String.format(java.util.Locale.US, "%.1f", it.zRamTotalGb) } ?: "0.0") }
    var cachedRamGb by remember { mutableStateOf(initialSample?.memory?.let { String.format(java.util.Locale.US, "%.1f", it.cachedGb) } ?: "0.0") }
    var memoryPressure by remember { mutableStateOf(initialSample?.memory?.memPressure ?: "Normal") }
    var lmkThresholdMb by remember { mutableIntStateOf(initialSample?.memory?.thresholdMb ?: 0) }
    var topProcesses by remember { mutableStateOf(initialSample?.memory?.processes ?: emptyList()) }
    var breakdownAvailable by remember { mutableStateOf(initialSample?.memory?.breakdownAvailable ?: true) }
    var storageSnap by remember(appContext, newSampler) {
        mutableStateOf(
            if (newSampler == null) cachedStorageSnapshot?.takeIf { it.first.get() === appContext }?.second ?: initialSample?.storage else null
        )
    }

    val currentNewSampler by rememberUpdatedState(newSampler)
    val currentPowerEvents by rememberUpdatedState(powerEvents)
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    // Reads only while the page is on screen; each time it comes back a new sampler starts the smoothing afresh.
    LaunchedEffect(lifecycle, context) {
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            // Plugging in, unplugging, switching USB mode, or async storage enrichment wakes polling immediately.
            val wake = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
            val wakeFn: () -> Unit = { wake.trySend(Unit) }
            val customSampler = currentNewSampler?.invoke(context)
            val sampler = customSampler ?: DeviceDiagnosticsSampler(context, asyncScope = this, onStorageBreakdownReady = wakeFn)
            if (customSampler == null) activeStorageWake = wakeFn
            launch { currentPowerEvents(context).collect { wake.trySend(Unit) } }
            try {
                while (true) {
                    try {
                        val sample = withContext(Dispatchers.IO) { sampler.sample() }
                        val (bSnap, mSnap, sSnap) = sample
                        if (customSampler == null) {
                            cachedDiagnosticsSample = java.lang.ref.WeakReference(appContext) to sample
                        }

                        // Update Compose state on Main thread
                        batteryLevel = bSnap.level
                        batteryTemp = bSnap.temp
                        batteryVolt = bSnap.volt
                        batteryWatts = bSnap.watts
                        batteryPowerIn = bSnap.powerIn
                        batteryHealth = bSnap.health
                        batteryHealthSeverity = bSnap.healthSeverity
                        batteryCycles = bSnap.cycles
                        batteryTechnology = bSnap.technology
                        thermalStatus = bSnap.thermalStatus
                        isCharging = bSnap.isCharging
                        chargingRateStr = bSnap.chargingRateStr
                        timeEstimateStr = bSnap.timeEstimateStr
                        power = bSnap.power

                        totalRamGb = String.format(java.util.Locale.US, "%.1f", mSnap.totalGb)
                        usedRamGb = String.format(java.util.Locale.US, "%.1f", mSnap.usedGb)
                        usedRamPercent = mSnap.pct
                        hasSampled = true
                        availableRamGb = String.format(java.util.Locale.US, "%.1f", mSnap.availGb)
                        availableRamMb = (mSnap.availGb * 1000.0).toFloat()
                        physicalRamGb = mSnap.physicalGb
                        zRamUsedGb = String.format(java.util.Locale.US, "%.1f", mSnap.zRamUsedGb)
                        zRamTotalGb = String.format(java.util.Locale.US, "%.1f", mSnap.zRamTotalGb)
                        cachedRamGb = String.format(java.util.Locale.US, "%.1f", mSnap.cachedGb)
                        memoryPressure = mSnap.memPressure
                        lmkThresholdMb = mSnap.thresholdMb
                        topProcesses = mSnap.processes
                        breakdownAvailable = mSnap.breakdownAvailable
                        storageSnap = sSnap
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (_: Throwable) {}

                    kotlinx.coroutines.withTimeoutOrNull(2500) { wake.receive() }
                }
            } finally {
                if (activeStorageWake === wakeFn) activeStorageWake = null
            }
        }
    }

    val animationsEnabled by com.pixel.intelligentsearch.core.ui.rememberAnimationsEnabled()
    // The memory graph and its bar read this where they draw, so each frame redraws them, not the page.
    val ramPeaks = rememberRamPeaks(topProcesses, availableRamMb, usedRamPercent, animationsEnabled)

    val scheme = MaterialTheme.colorScheme
    // The battery's temperature in the scale the rest of the app answers in (Settings' Temperature choice).
    val storedTemperatureUnit by com.pixel.intelligentsearch.core.data.settings.rememberSetting(com.pixel.intelligentsearch.core.data.SettingsManager.TEMPERATURE_UNIT)
    val temperatureUnit = com.pixel.intelligentsearch.core.answers.TemperatureUnit.chosen(
        storedTemperatureUnit, androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    )
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(DiagnosticsCardSpacing)
    ) {
        // --- TOP CARD: Battery Health ---
        val (statusChipText, statusChipIsHealth) = ChargingStatus.headerChip(batteryHealth, batteryHealthSeverity, power)
        DiagnosticsCard(
            icon = if (isCharging) Symbols.Filled.BatteryChargingFull else Symbols.Filled.BatteryFull,
            title = "Battery Health",
            accent = scheme.primary,
            trailing = {
                val (chipBg, chipFg) = if (statusChipIsHealth) {
                    healthChipColors(batteryHealthSeverity, scheme)
                } else {
                    scheme.primaryContainer.copy(alpha = 0.6f) to scheme.onPrimaryContainer
                }
                DiagnosticsStatusChip(
                    text = statusChipText,
                    container = chipBg,
                    content = chipFg,
                    modifier = Modifier
                        .semantics(mergeDescendants = true) {}
                        .testTag(BATTERY_STATUS_CHIP_TAG)
                )
            }
        ) {
            DiagnosticsHeroRow(
                graphWeight = 1.2f,
                detailsWeight = 1.1f,
                graph = { graphModifier ->
                    BatterySeaTank(
                        level = batteryLevel,
                        // Plugged in but still losing charge is not charging: no bubbles for it.
                        charging = isCharging && batteryPowerIn != false,
                        watts = batteryWatts,
                        animate = animationsEnabled,
                        modifier = graphModifier
                    )
                },
                details = { detailsModifier ->
                    Column(
                        modifier = detailsModifier,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = chargingRateStr,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = scheme.primary,
                            maxLines = 2,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                        )
                        Text(
                            text = timeEstimateStr,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = scheme.onSurface,
                            maxLines = 2,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                        )
                        Text(
                            text = batteryDetailLine(batteryTemp, temperatureUnit, batteryVolt, batteryTechnology),
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.onSurfaceVariant,
                            maxLines = 3,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                        )
                    }
                }
            )

            DiagnosticsMetricGrid(
                listOf(
                    DiagnosticsMetric("Cycles", if (batteryCycles >= 0) "$batteryCycles" else "N/A"),
                    DiagnosticsMetric(powerLabel(batteryPowerIn), batteryWatts?.let { "${String.format(java.util.Locale.US, "%.1f", it)} W" } ?: "N/A"),
                    DiagnosticsMetric(
                        "Thermals",
                        thermalStatus,
                        when (thermalStatus) {
                            "Severe", "Critical", "Emergency", "Shutdown" -> scheme.error
                            "Light", "Moderate" -> scheme.tertiary
                            else -> scheme.primary
                        }
                    ),
                    DiagnosticsMetric(
                        "Health",
                        batteryHealth,
                        when (batteryHealthSeverity) {
                            BatteryReadings.HealthSeverity.Bad -> scheme.error
                            BatteryReadings.HealthSeverity.Caution -> scheme.tertiary
                            BatteryReadings.HealthSeverity.Ok -> Color.Unspecified
                        }
                    )
                )
            )
        }

        // --- BOTTOM CARD: System RAM Usage (Live Graph on Left, RAM Usage Breakdown on Right) ---
        DiagnosticsCard(
            icon = Symbols.Outlined.Speed,
            title = "System RAM",
            accent = scheme.secondary,
            trailing = {
                val (pressureContainer, pressureContent) = pressureChipColors(memoryPressure, scheme)
                DiagnosticsStatusChip(text = memoryPressure, container = pressureContainer, content = pressureContent)
                Text(
                    text = ramHeaderLine(usedRamGb, totalRamGb, physicalRamGb),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = scheme.secondary
                )
            }
        ) {
            val materialAppColors = listOf(scheme.primary, scheme.secondary, scheme.tertiary, scheme.inversePrimary)

            DiagnosticsHeroRow(
                graphWeight = 1.25f,
                detailsWeight = 1f,
                // Extra vertical room at large text so the dedicated axis rows keep the curve tall.
                graphHeight = HeroGraphHeight + 22.dp * (androidx.compose.ui.platform.LocalDensity.current.fontScale - 1f).coerceAtLeast(0f),
                graph = { graphModifier ->
                    RamPeaksGraph(
                        state = ramPeaks,
                        parts = topProcesses,
                        colors = materialAppColors,
                        animate = animationsEnabled,
                        modifier = graphModifier
                    )
                },
                details = { detailsModifier ->
                    // RAM Usage Breakdown showing what apps/processes are using RAM
                    // The part whose peak was just tapped stands out here for a moment.
                    val pickedPart = ramPeaks.picked.intValue
                    Column(
                        modifier = detailsModifier,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "Used Memory",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = scheme.secondary
                        )

                        if (topProcesses.isEmpty()) {
                            Text(
                                text = if (breakdownAvailable) "Reading memory…" else "Breakdown unavailable",
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant
                            )
                        } else {
                            // All of memory at a glance: each used part at its true share, then what is available.
                            UsedMemoryBar(
                                state = ramPeaks,
                                colors = materialAppColors,
                                restColor = scheme.outlineVariant,
                                animate = animationsEnabled
                            )
                            topProcesses.forEachIndexed { i, entry ->
                                RamLegendRow(
                                    dotColor = materialAppColors[i % materialAppColors.size],
                                    name = entry.name,
                                    nameColor = scheme.onSurface,
                                    value = ramPartSize(entry.ramMb),
                                    valueColor = scheme.onSurfaceVariant,
                                    picked = pickedPart == i,
                                    dimmed = pickedPart >= 0 && pickedPart != i
                                )
                            }
                        }

                        RamLegendRow(
                            dotColor = scheme.outlineVariant,
                            name = "Available",
                            nameColor = scheme.onSurfaceVariant,
                            value = "$availableRamGb GB",
                            valueColor = scheme.secondary,
                            dimmed = pickedPart >= 0
                        )
                    }
                }
            )

            DiagnosticsMetricGrid(
                listOf(
                    DiagnosticsMetric("Swapped", "$zRamUsedGb / $zRamTotalGb GB"),
                    DiagnosticsMetric("Cache/Buffers", "$cachedRamGb GB"),
                    DiagnosticsMetric("Used", if (hasSampled) "$usedRamPercent%" else "—"),
                    DiagnosticsMetric("Low-Mem Level", "$lmkThresholdMb MB")
                )
            )
        }

        // --- CARD 3: Internal Storage (Sculpted 3D Neural Horizon Orb) ---
        val activeStorage = storageSnap
        if (activeStorage != null || newSampler == null) {
            val isDarkSurface = scheme.surface.luminance() < 0.5f
            val storagePalette = remember(scheme, isDarkSurface) { storageOrbPalette(scheme, isDarkSurface) }
            val (storageChipBg, storageChipFg) = if (activeStorage != null) {
                storageChipColors(activeStorage.status, scheme)
            } else {
                scheme.primaryContainer.copy(alpha = 0.6f) to scheme.onPrimaryContainer
            }
            DiagnosticsCard(
                icon = Symbols.Outlined.Storage,
                title = "Internal Storage",
                accent = scheme.primary,
                modifier = Modifier.testTag("diagnostics_storage_card"),
                trailing = {
                    DiagnosticsStatusChip(
                        text = activeStorage?.status ?: "Reading…",
                        container = storageChipBg,
                        content = storageChipFg
                    )
                    if (activeStorage != null) {
                        Text(
                            text = "${activeStorage.usedPercent}% used",
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.Bold,
                            color = if (activeStorage.usedPercent >= 90) scheme.error else scheme.primary
                        )
                    }
                }
            ) {
                if (activeStorage != null) {
                    InternalStorageHero(
                        storage = activeStorage,
                        animate = animationsEnabled
                    )

                    DiagnosticsMetricGrid(
                        listOf(
                            DiagnosticsMetric("Installed", formatStorageTierGb(activeStorage.totalGb)),
                            DiagnosticsMetric("User Pool", "${formatStorageGbPrecise(activeStorage.userPoolGb)} GB"),
                            DiagnosticsMetric("Available", "${formatStorageGbPrecise(activeStorage.freeGb)} GB"),
                            DiagnosticsMetric(
                                "Reclaimable",
                                formatStorageCategorySize(activeStorage.reclaimableGb),
                                if (isDarkSurface) storagePalette.cacheCrest else storagePalette.cache
                            )
                        )
                    )
                } else {
                    InternalStorageLoadingHero()

                    DiagnosticsMetricGrid(
                        listOf(
                            DiagnosticsMetric("Installed", "—"),
                            DiagnosticsMetric("User Pool", "—"),
                            DiagnosticsMetric("Available", "—"),
                            DiagnosticsMetric("Reclaimable", "—")
                        )
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
    }
}

internal fun storageStatusLabel(usedPercent: Int): String = when {
    usedPercent >= 90 -> "Low Space"
    usedPercent >= 78 -> "Getting Full"
    else -> "Healthy"
}

internal fun storageChipColors(status: String, scheme: ColorScheme): Pair<Color, Color> = when (status) {
    "Low Space" -> scheme.errorContainer to scheme.onErrorContainer
    "Getting Full" -> scheme.tertiaryContainer to scheme.onTertiaryContainer
    else -> scheme.primaryContainer.copy(alpha = 0.6f) to scheme.onPrimaryContainer
}

/**
 * The battery card's small print: its temperature in the user's own scale ([unit]), its voltage, and its chemistry
 * when the phone reports one.
 */
internal fun batteryDetailLine(
    tempCelsius: Float,
    unit: com.pixel.intelligentsearch.core.answers.TemperatureUnit,
    volts: Float,
    technology: String
): String {
    val temperature = if (unit == com.pixel.intelligentsearch.core.answers.TemperatureUnit.FAHRENHEIT) {
        String.format(java.util.Locale.US, "%.0f °F", tempCelsius * 1.8f + 32f)
    } else {
        String.format(java.util.Locale.US, "%.1f °C", tempCelsius)
    }
    return listOf(temperature, String.format(java.util.Locale.US, "%.2f V", volts), technology)
        .filter { it.isNotBlank() }
        .joinToString("  •  ")
}

/** The power reading's label: which way the watts are going, when the phone says. */
internal fun powerLabel(powerIn: Boolean?): String = when (powerIn) {
    true -> "Power In"
    false -> "Power Out"
    null -> "Power"
}

/** The memory card's header line: memory in use of what Android can use, and the size the phone is sold with. */
internal fun ramHeaderLine(usedGb: String, totalGb: String, installedGb: Int): String =
    "$usedGb / $totalGb GB" + if (installedGb > 0) "  •  $installedGb GB installed" else ""

/** The health chip's background and label colours for each rating. */
internal fun healthChipColors(severity: BatteryReadings.HealthSeverity, scheme: ColorScheme): Pair<Color, Color> = when (severity) {
    BatteryReadings.HealthSeverity.Bad -> scheme.errorContainer to scheme.onErrorContainer
    BatteryReadings.HealthSeverity.Caution -> scheme.tertiaryContainer to scheme.onTertiaryContainer
    BatteryReadings.HealthSeverity.Ok -> scheme.primaryContainer.copy(alpha = 0.6f) to scheme.onPrimaryContainer
}

/** Height of the battery tank and the RAM graph. */
private val HeroGraphHeight = 104.dp

/**
 * A card's graph beside its readings, or above them once the readings column would be too narrow for the text
 * size (large fonts, display zoom or a narrow window), so the text wraps over the full width instead of clipping.
 */
@Composable
private fun DiagnosticsHeroRow(
    graphWeight: Float,
    detailsWeight: Float,
    graphHeight: androidx.compose.ui.unit.Dp = HeroGraphHeight,
    graph: @Composable (Modifier) -> Unit,
    details: @Composable (Modifier) -> Unit
) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val gap = DiagnosticsCardSpacing
        val detailsWidth = (maxWidth - gap) * (detailsWeight / (graphWeight + detailsWeight))
        if (detailsWidth >= 104.dp * LocalDensity.current.fontScale) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(gap),
                verticalAlignment = Alignment.CenterVertically
            ) {
                graph(Modifier.weight(graphWeight).height(graphHeight))
                details(Modifier.weight(detailsWeight))
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(gap)
            ) {
                graph(Modifier.fillMaxWidth().height(graphHeight))
                details(Modifier.fillMaxWidth())
            }
        }
    }
}

/**
 * One line of the RAM breakdown: a color dot, the category and its size. [picked] makes it stand out and [dimmed]
 * steps it back, while another line is the picked one.
 */
@Composable
private fun RamLegendRow(
    dotColor: Color,
    name: String,
    nameColor: Color,
    value: String,
    valueColor: Color,
    picked: Boolean = false,
    dimmed: Boolean = false
) {
    val strength by animateFloatAsState(if (dimmed) 0.38f else 1f, label = "ramRowStrength")
    val dotScale by animateFloatAsState(if (picked) 1.5f else 1f, label = "ramRowDot")
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer { alpha = strength },
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .graphicsLayer {
                    scaleX = dotScale
                    scaleY = dotScale
                }
                .clip(androidx.compose.foundation.shape.CircleShape)
                .background(dotColor)
        )
        Text(
            text = name,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (picked) FontWeight.Bold else null,
            color = nameColor,
            maxLines = 1,
            modifier = Modifier.weight(1f),
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = valueColor,
            maxLines = 1
        )
    }
}
