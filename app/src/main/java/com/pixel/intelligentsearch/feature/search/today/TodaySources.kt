package com.pixel.intelligentsearch.feature.search.today

import com.pixel.intelligentsearch.core.util.isRobolectricTest
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.core.content.ContextCompat
import com.pixel.intelligentsearch.core.answers.ScreenTimeReport
import com.pixel.intelligentsearch.core.answers.ScreenTimeRepository
import com.pixel.intelligentsearch.core.answers.WeatherReport
import com.pixel.intelligentsearch.core.glance.IndexedNotification
import com.pixel.intelligentsearch.core.occasion.Occasion
import com.pixel.intelligentsearch.core.occasion.OccasionCalendar
import com.pixel.intelligentsearch.core.system.DoNotDisturb
import com.pixel.intelligentsearch.core.system.battery.BatteryReadings
import com.pixel.intelligentsearch.di.appEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * The battery now: its level, whether it is charging, whether it is full (Android calls a battery at 100% charged,
 * plugged in or not), whether it is on a charger that isn't charging it, and how long until full when Android can tell.
 */
@Immutable
data class TodayBattery(
    val level: Int,
    val charging: Boolean,
    val minutesToFull: Long? = null,
    val saver: Boolean = false,
    val full: Boolean = false,
    val pluggedNotCharging: Boolean = false
)

/** When to leave for an event: at [leaveAt] (wall clock), for a trip of about [minutes]. */
@Immutable
data class TodayTrip(val leaveAt: Long, val minutes: Int)

/** The next big holiday, [days] from today. */
@Immutable
data class TodayCountdown(val name: String, val days: Int, val date: LocalDate)

/**
 * Where Today reads what At a Glance doesn't: the weather, the battery, screen time, the notifications to catch up
 * on, and the phone's quick controls. The app reads the phone ([AndroidTodaySources]); screenshot tests hand in fixed
 * data.
 */
interface TodaySources {
    /** Today's and tomorrow's weather where the user set it (or roughly where the phone is, if allowed); null with Web Suggestions off. */
    suspend fun weather(): Pair<WeatherReport, WeatherReport?>?
    /** The battery now, and again whenever its level, charging or Battery Saver changes; null when Android won't say. */
    fun battery(): Flow<TodayBattery?>
    /** Today's screen time, or null without Usage Access. */
    fun screenTime(): ScreenTimeReport?
    /** Whether Usage Access is granted: a quick check, ahead of the slower [screenTime]. Blocking: off the main thread. */
    fun screenTimeAllowed(): Boolean = true
    /** Whether live Notification Access must be verified before showing [notifications] (false for fake test sources). */
    val requiresSystemNotificationGrant: Boolean get() = false
    /** What the notification index holds now; empty without notification access. */
    fun notifications(): Flow<List<IndexedNotification>>
    fun countdown(today: LocalDate): TodayCountdown?
    val controls: TodayControls
    /** When to leave for [event], from the phone's approximate location to its place; null when either is unknown. */
    suspend fun trip(event: com.pixel.intelligentsearch.core.data.CalendarEvent): TodayTrip? = null
    /** What the saved search [query] finds on the phone, and again as that changes; null until the files are read. */
    fun savedSearch(query: String): Flow<SavedSearchFiles?> = kotlinx.coroutines.flow.emptyFlow()
}

/**
 * About how long a drive of [straightKm] as the crow flies takes, in whole minutes: roads run about 1.3 times the
 * straight line, at city speed for short trips and highway speed for long ones, plus five minutes to park. Null past
 * [MAX_DRIVE_MINUTES]: a place that far is a journey to plan (or another city's namesake), not a drive to leave for.
 */
internal fun driveMinutes(straightKm: Double): Int? {
    val roadKm = straightKm * 1.3
    val kmPerHour = when {
        roadKm < 3 -> 25.0
        roadKm < 25 -> 40.0
        else -> 70.0
    }
    return ((kmPerHour.let { roadKm / it * 60 }).let { kotlin.math.ceil(it).toInt() } + 5).takeIf { it <= MAX_DRIVE_MINUTES }
}

/** The longest drive Up Next gives a leave-by time for. */
private const val MAX_DRIVE_MINUTES = 4 * 60

/** The distance between two points on the earth, in kilometers. */
internal fun distanceKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val dLat = Math.toRadians(lat2 - lat1)
    val dLon = Math.toRadians(lon2 - lon1)
    val a = kotlin.math.sin(dLat / 2).let { it * it } +
        kotlin.math.cos(Math.toRadians(lat1)) * kotlin.math.cos(Math.toRadians(lat2)) * kotlin.math.sin(dLon / 2).let { it * it }
    return 6371.0 * 2 * kotlin.math.atan2(kotlin.math.sqrt(a), kotlin.math.sqrt(1 - a))
}

/** Do Not Disturb, the flashlight, the hotspot and Battery Saver; each state is read now and again whenever it changes. */
interface TodayControls {
    fun doNotDisturb(): Flow<Boolean>
    /** Switches Do Not Disturb, when the app may; otherwise the Android page to send the user to ([DoNotDisturb.switch]). */
    fun setDoNotDisturb(on: Boolean): Intent?
    /** The flashlight's state, or null on a phone without one, which then has no Flashlight tile. */
    fun flashlight(): Flow<Boolean>?
    fun setFlashlight(on: Boolean)
    /** Maximum torch brightness level (> 1 on Android 13+ phones with dimmable flashlights). */
    fun flashlightMaxLevel(): Int = 1
    /** Current torch brightness level (1..[flashlightMaxLevel]). */
    fun flashlightLevel(): Int = 1
    /** Turns on or adjusts the flashlight to [level] (1..[flashlightMaxLevel]) on Android 13+. */
    fun setFlashlightLevel(level: Int) {}
    fun batterySaver(): Flow<Boolean>
}

internal val LocalTodaySources = staticCompositionLocalOf<TodaySources?> { null }

/** The holidays worth counting down to; the doodles' smaller days aren't. */
private val COUNTDOWN_OCCASIONS = setOf(
    Occasion.NEW_YEARS_DAY, Occasion.VALENTINES_DAY, Occasion.EASTER, Occasion.MOTHERS_DAY, Occasion.MEMORIAL_DAY,
    Occasion.FATHERS_DAY, Occasion.INDEPENDENCE_DAY, Occasion.LABOR_DAY, Occasion.HALLOWEEN, Occasion.THANKSGIVING,
    Occasion.HOLIDAYS, Occasion.NEW_YEARS_EVE, Occasion.CANADA_DAY, Occasion.DIWALI, Occasion.LUNAR_NEW_YEAR
)

/**
 * The next of [COUNTDOWN_OCCASIONS] after [today], in [zone] and [region], named by [name]. The holidays doodle runs
 * Christmas Eve and Christmas Day; the countdown is to Christmas Day ([OccasionCalendar.christmas], January 7 where
 * that's when it's kept) and says so.
 */
internal fun nextCountdown(today: LocalDate, zone: ZoneId, region: String, name: (Occasion) -> String): TodayCountdown? {
    var date = today.plusDays(1)
    repeat(400) {
        val occasion = OccasionCalendar.on(date, zone, region)
        val christmas = occasion == Occasion.HOLIDAYS
        if (occasion != null && occasion in COUNTDOWN_OCCASIONS && (!christmas || date == OccasionCalendar.christmas(date.year, region))) {
            return TodayCountdown(if (christmas) "Christmas" else name(occasion), ChronoUnit.DAYS.between(today, date).toInt(), date)
        }
        date = date.plusDays(1)
    }
    return null
}

/**
 * Selects the camera whose flash unit serves as the flashlight: prefers a back-facing camera
 * ([CameraCharacteristics.LENS_FACING_BACK]) with [CameraCharacteristics.FLASH_INFO_AVAILABLE], falling back to the
 * first flash-capable camera only when no back-facing camera has a flash unit.
 */
internal fun selectFlashCameraId(manager: CameraManager): String? = selectFlashCamera(manager)?.first

private fun selectFlashCamera(manager: CameraManager): Pair<String, Boolean>? {
    val ids = runCatching { manager.cameraIdList }.getOrNull() ?: return null
    var fallback: String? = null
    for (id in ids) {
        val characteristics = runCatching { manager.getCameraCharacteristics(id) }.getOrNull() ?: continue
        if (characteristics.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) != true) continue
        if (characteristics.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK) {
            return id to true
        }
        if (fallback == null) fallback = id
    }
    return fallback?.let { it to false }
}

private fun isBackFlashCamera(manager: CameraManager, cameraId: String): Boolean = runCatching {
    val characteristics = manager.getCameraCharacteristics(cameraId)
    characteristics.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
        characteristics.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
}.getOrDefault(false)

/** Today's sources on the phone. */
class AndroidTodaySources(private val context: Context) : TodaySources {
    private val app = context.applicationContext

    override val requiresSystemNotificationGrant: Boolean get() = true

    override suspend fun weather(): Pair<WeatherReport, WeatherReport?>? = try {
        app.appEntryPoint.liveAnswerEngine().weatherHere()
    } catch (_: CancellationException) {
        // A caller that was cancelled stops here, so it never records a failed load. A caller still waiting got this
        // because the shared request was cancelled, and has no forecast.
        currentCoroutineContext().ensureActive()
        null
    } catch (_: Throwable) {
        null
    }

    override fun battery(): Flow<TodayBattery?> =
        broadcastState(Intent.ACTION_BATTERY_CHANGED, PowerManager.ACTION_POWER_SAVE_MODE_CHANGED) { readBattery() }

    private fun readBattery(): TodayBattery? {
        val status = app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
        val level = status.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = status.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        if (level < 0) return null
        // The same reading as the search's battery answer and Diagnostics, so a full battery on its charger is full here too.
        val state = BatteryReadings.chargeState(
            status.getIntExtra(BatteryManager.EXTRA_STATUS, -1),
            status.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
        )
        val charging = state == BatteryReadings.ChargeState.Charging
        val toFull = if (charging) {
            app.getSystemService(BatteryManager::class.java)?.computeChargeTimeRemaining()?.takeIf { it > 0 }?.let { (it + 59_999L) / 60_000L }
        } else null
        val saver = app.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
        val percent = level * 100 / scale
        return TodayBattery(
            percent, charging, toFull, saver,
            full = state == BatteryReadings.ChargeState.Full || percent >= 100,
            pluggedNotCharging = state == BatteryReadings.ChargeState.PluggedNotCharging
        )
    }

    override fun screenTime(): ScreenTimeReport? = runCatching { ScreenTimeRepository(app).today() }.getOrNull()
    override fun screenTimeAllowed(): Boolean = runCatching { ScreenTimeRepository(app).hasUsageAccess() }.getOrDefault(false)

    override fun notifications(): Flow<List<IndexedNotification>> = app.appEntryPoint.notificationIndex().entries

    override fun savedSearch(query: String): Flow<SavedSearchFiles?> = savedSearchFiles(app, app.appEntryPoint, query)

    override suspend fun trip(event: com.pixel.intelligentsearch.core.data.CalendarEvent): TodayTrip? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        if (event.location.isBlank()) return@withContext null
        // Gate before touching device location or cached coordinates: network location providers (Wi-Fi/cell) and
        // Android's geocoder both reach clearnet servers, so Leave-by stays completely silent while Web is off or Tor is active.
        if (com.pixel.intelligentsearch.core.security.NetworkPolicy.siteBlock(
                com.pixel.intelligentsearch.core.data.SettingsManager.storedPrefs(app)
            ) != null
        ) {
            places.clear()
            return@withContext null
        }
        val here = com.pixel.intelligentsearch.core.answers.AndroidDeviceLocation(app)
        if (!here.permitted()) return@withContext null
        val from = here.approximate() ?: return@withContext null
        // Re-check after suspending for location: user may have enabled Tor or turned Web off while waiting for a fix.
        if (com.pixel.intelligentsearch.core.security.NetworkPolicy.siteBlock(
                com.pixel.intelligentsearch.core.data.SettingsManager.storedPrefs(app)
            ) != null
        ) {
            places.clear()
            return@withContext null
        }
        val to = places[event.location]
            ?: geocode(event.location)?.also { places[event.location] = it }
            ?: return@withContext null
        val minutes = driveMinutes(distanceKm(from.first, from.second, to.first, to.second)) ?: return@withContext null
        TodayTrip(event.beginMillis - minutes * 60_000L, minutes)
    }

    /** Where [address] is, from Android's own geocoder; null when it has none or finds nothing. */
    private suspend fun geocode(address: String): Pair<Double, Double>? {
        if (!android.location.Geocoder.isPresent()) return null
        val geocoder = android.location.Geocoder(app)
        return runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                kotlinx.coroutines.withTimeoutOrNull(5_000L) {
                    kotlinx.coroutines.suspendCancellableCoroutine { done ->
                        geocoder.getFromLocationName(address, 1, object : android.location.Geocoder.GeocodeListener {
                            override fun onGeocode(addresses: MutableList<android.location.Address>) {
                                done.resumeWith(Result.success(addresses.firstOrNull()?.let { it.latitude to it.longitude }))
                            }
                            override fun onError(errorMessage: String?) {
                                done.resumeWith(Result.success(null))
                            }
                        })
                    }
                }
            } else {
                @Suppress("DEPRECATION")
                geocoder.getFromLocationName(address, 1)?.firstOrNull()?.let { it.latitude to it.longitude }
            }
        }.getOrNull()
    }

    override fun countdown(today: LocalDate): TodayCountdown? =
        nextCountdown(today, ZoneId.systemDefault(), Locale.getDefault().country.uppercase(Locale.ROOT)) { app.getString(it.title) }

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    // Serialized single-lane dispatcher so rapid flashlight slider scrubs never race out-of-order CameraManager IPCs.
    private val torchDispatcher = Dispatchers.IO.limitedParallelism(1)

    override val controls: TodayControls by lazy {
        object : TodayControls {
            private val notifications = app.getSystemService(NotificationManager::class.java)
            private val cameras = app.getSystemService(CameraManager::class.java)
            private val cameraFacingCache = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
            @Volatile
            private var flashCamera: String? = null
            @Volatile
            private var flashCameraIsBack: Boolean = false
            @Volatile
            private var flashCameraResolved = false

            private fun resolveFlashCamera(manager: CameraManager): Pair<String?, Boolean> {
                if (!flashCameraResolved) {
                    val found = selectFlashCamera(manager)
                    flashCamera = found?.first
                    flashCameraIsBack = found?.second == true
                    if (found != null) cameraFacingCache[found.first] = found.second
                    flashCameraResolved = true
                }
                return flashCamera to flashCameraIsBack
            }

            private fun isBackCached(manager: CameraManager, cameraId: String): Boolean =
                cameraFacingCache.getOrPut(cameraId) { isBackFlashCamera(manager, cameraId) }

            override fun doNotDisturb(): Flow<Boolean> = broadcastState(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED) {
                DoNotDisturb.isOn(notifications)
            }

            override fun setDoNotDisturb(on: Boolean): Intent? = DoNotDisturb.switch(app, on)

            override fun flashlight(): Flow<Boolean>? {
                val manager = cameras ?: return null
                if (!app.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_FLASH)) return null
                val flow = callbackFlow {
                    val (resolved, resolvedIsBack) = withContext(Dispatchers.IO) { resolveFlashCamera(manager) }
                    var selectedId = resolved
                    var selectedIsBack = resolvedIsBack
                    // Android calls this at once for each camera with a flash unit, then again whenever one switches.
                    val callback = object : CameraManager.TorchCallback() {
                        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
                            if (resolved == null) {
                                val back = isBackCached(manager, cameraId)
                                if (selectedId == null || (!selectedIsBack && back)) {
                                    selectedId = cameraId
                                    selectedIsBack = back
                                    flashCamera = cameraId
                                    flashCameraIsBack = back
                                }
                            }
                            if (cameraId == selectedId) trySend(enabled)
                        }

                        // A flash camera that another app holds is named here instead.
                        override fun onTorchModeUnavailable(cameraId: String) {
                            if (resolved == null) {
                                val back = isBackCached(manager, cameraId)
                                if (selectedId == null || (!selectedIsBack && back)) {
                                    selectedId = cameraId
                                    selectedIsBack = back
                                    flashCamera = cameraId
                                    flashCameraIsBack = back
                                }
                            }
                            if (cameraId == selectedId) trySend(false)
                        }
                    }
                    runCatching {
                        if (isRobolectricTest) {
                            manager.registerTorchCallback(callback, Handler(Looper.getMainLooper()))
                        } else {
                            manager.registerTorchCallback(Dispatchers.IO.asExecutor(), callback)
                        }
                    }
                    awaitClose { runCatching { manager.unregisterTorchCallback(callback) } }
                }.distinctUntilChanged()
                return if (isRobolectricTest) flow else flow.flowOn(Dispatchers.IO)
            }

            override fun setFlashlight(on: Boolean) {
                val manager = cameras ?: return
                val toggle = {
                    val id = resolveFlashCamera(manager).first
                    if (id != null) {
                        runCatching { manager.setTorchMode(id, on) }
                    }
                }
                if (isRobolectricTest) {
                    toggle()
                } else {
                    ioScope.launch(torchDispatcher) { toggle() }
                }
            }

            override fun flashlightMaxLevel(): Int {
                if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU) return 1
                val manager = cameras ?: return 1
                val id = resolveFlashCamera(manager).first ?: return 1
                return runCatching {
                    manager.getCameraCharacteristics(id)
                        .get(CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL) ?: 1
                }.getOrDefault(1).coerceAtLeast(1)
            }

            override fun flashlightLevel(): Int {
                if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU) return 1
                val manager = cameras ?: return 1
                val id = resolveFlashCamera(manager).first ?: return 1
                return runCatching { manager.getTorchStrengthLevel(id) }.getOrDefault(1).coerceAtLeast(1)
            }

            override fun setFlashlightLevel(level: Int) {
                if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU) {
                    setFlashlight(level > 0)
                    return
                }
                val manager = cameras ?: return
                val apply = {
                    val id = resolveFlashCamera(manager).first
                    if (id != null) {
                        val max = runCatching {
                            manager.getCameraCharacteristics(id)
                                .get(CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL) ?: 1
                        }.getOrDefault(1).coerceAtLeast(1)
                        runCatching {
                            if (level <= 0) {
                                manager.setTorchMode(id, false)
                            } else if (max > 1) {
                                manager.turnOnTorchWithStrengthLevel(id, level.coerceIn(1, max))
                            } else {
                                manager.setTorchMode(id, true)
                            }
                        }
                    }
                }
                if (isRobolectricTest) {
                    apply()
                } else {
                    ioScope.launch(torchDispatcher) { apply() }
                }
            }

            override fun batterySaver(): Flow<Boolean> = broadcastState(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED) {
                app.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
            }
        }
    }

    /** [read] now, and again each time Android broadcasts one of [actions], for as long as it is collected. */
    private fun <T> broadcastState(vararg actions: String, read: () -> T): Flow<T> {
        val flow = callbackFlow {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    if (isRobolectricTest) {
                        trySend(read())
                    } else {
                        ioScope.launch { trySend(read()) }
                    }
                }
            }
            val filter = IntentFilter().apply { actions.forEach(::addAction) }
            ContextCompat.registerReceiver(app, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            trySend(read())
            awaitClose { runCatching { app.unregisterReceiver(receiver) } }
        }.distinctUntilChanged()
        return if (isRobolectricTest) flow else flow.flowOn(Dispatchers.IO)
    }

    private companion object {
        /** Where each event address is, kept while the app runs (bounded): an address doesn't move between openings of the page. */
        val places: MutableMap<String, Pair<Double, Double>> = java.util.Collections.synchronizedMap(
            object : LinkedHashMap<String, Pair<Double, Double>>(16, 0.75f, true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Double, Double>>?): Boolean = size > 64
            }
        )
    }
}
