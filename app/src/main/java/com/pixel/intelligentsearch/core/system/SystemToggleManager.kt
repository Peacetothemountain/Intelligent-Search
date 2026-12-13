package com.pixel.intelligentsearch.core.system

import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.di.ApplicationScope
import android.app.NotificationManager
import android.app.UiModeManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.database.ContentObserver
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.nfc.NfcAdapter
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import androidx.core.net.toUri

@Singleton
class SystemToggleManager @Inject constructor(
    @param:ApplicationContext private val context: Context,
    @param:ApplicationScope private val observerScope: CoroutineScope
) {
    /** For unit tests that build the toggle manager without Hilt. */
    constructor(context: Context) : this(context, CoroutineScope(SupervisorJob() + Dispatchers.Default))

    companion object {
        private const val TAG = "SystemToggleManager"
        private const val KEY_APP_NIGHT_MODE_RESET = "app_night_mode_override_cleared_v1"

        /**
         * Clears a per-app night-mode override persisted by older builds' dark-theme toggle so the app follows the
         * system theme again. Runs at every start but does its work once; it needs no toggle manager, so a process
         * started only for a widget or the boot receiver never builds one (camera, NFC and network registration).
         */
        fun clearLegacyNightModeOverrideIfNeeded(context: Context) {
            val prefs = context.getSharedPreferences(SettingsManager.PREFS_NAME, Context.MODE_PRIVATE)
            if (prefs.getBoolean(KEY_APP_NIGHT_MODE_RESET, false)) return
            try {
                context.getSystemService(UiModeManager::class.java)?.setApplicationNightMode(UiModeManager.MODE_NIGHT_AUTO)
                prefs.edit { putBoolean(KEY_APP_NIGHT_MODE_RESET, true) }
            } catch (e: Exception) {
                Log.w(TAG, "Could not clear per-app night mode override", e)
            }
        }

        /**
         * The Wi-Fi toggle's status line. Android hides the network's name from apps without location access (it
         * reads "<unknown ssid>"), so this says whether Wi-Fi is connected, never to which network.
         */
        fun wifiStatusText(enabled: Boolean, connected: Boolean): String = when {
            connected -> "Wi-Fi is on · Connected"
            enabled -> "Wi-Fi is on · Not connected"
            else -> "Wi-Fi is off"
        }
    }

    private val cameraManager by lazy(LazyThreadSafetyMode.PUBLICATION) { context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager }
    private val wifiManager by lazy(LazyThreadSafetyMode.PUBLICATION) { context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager }
    private val notificationManager by lazy(LazyThreadSafetyMode.PUBLICATION) { context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager }
    private val bluetoothManager by lazy(LazyThreadSafetyMode.PUBLICATION) { context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager }
    private val bluetoothAdapter: BluetoothAdapter? by lazy(LazyThreadSafetyMode.PUBLICATION) { runCatching { bluetoothManager?.adapter }.getOrNull() }
    private val powerManager by lazy(LazyThreadSafetyMode.PUBLICATION) { context.getSystemService(Context.POWER_SERVICE) as? PowerManager }
    private val locationManager by lazy(LazyThreadSafetyMode.PUBLICATION) { context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager }
    private val connectivityManager by lazy(LazyThreadSafetyMode.PUBLICATION) { context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager }
    private val batteryManager by lazy(LazyThreadSafetyMode.PUBLICATION) { context.getSystemService(BatteryManager::class.java) }
    private val nfcAdapter: NfcAdapter? by lazy(LazyThreadSafetyMode.PUBLICATION) { try { NfcAdapter.getDefaultAdapter(context) } catch (_: Exception) { null } }
    private val mainHandler by lazy(LazyThreadSafetyMode.PUBLICATION) { Handler(Looper.getMainLooper()) }

    private val observerLock = Any()
    private val cameraLock = Any()
    private var torchObserverCount = 0
    private var wifiObserverCount = 0
    private var broadcastObserverCount = 0
    private var autoRotateObserverCount = 0
    private var explicitObservingCount = 0
    private val torchWatcherStarted = AtomicBoolean(false)
    private val wifiWatcherStarted = AtomicBoolean(false)
    private val broadcastWatcherStarted = AtomicBoolean(false)
    private val autoRotateWatcherStarted = AtomicBoolean(false)

    // 1. Live Flashlight State
    private val _isFlashlightOn = MutableStateFlow(false)
    private val isFlashlightOnView = _isFlashlightOn.asStateFlow()
    val isFlashlightOn: StateFlow<Boolean>
        get() {
            ensureTorchWatcher()
            return isFlashlightOnView
        }

    @Volatile
    private var primaryCameraId: String? = null
    @Volatile
    private var cameraIdResolved: Boolean = false

    // 2. Live Bluetooth State
    private val _isBluetoothEnabled = MutableStateFlow(false)
    private val isBluetoothEnabledView = _isBluetoothEnabled.asStateFlow()
    val isBluetoothEnabled: StateFlow<Boolean>
        get() {
            if (Build.FINGERPRINT == "robolectric" && toggleReceiver == null) {
                _isBluetoothEnabled.value = checkBluetoothEnabled()
            }
            ensureBroadcastWatcher()
            return isBluetoothEnabledView
        }

    // 3. Live Wi-Fi State
    private val _isWifiEnabled = MutableStateFlow(false)
    private val isWifiEnabledView = _isWifiEnabled.asStateFlow()
    val isWifiEnabled: StateFlow<Boolean>
        get() {
            if (Build.FINGERPRINT == "robolectric" && toggleReceiver == null) {
                _isWifiEnabled.value = checkWifiEnabled()
            }
            ensureBroadcastWatcher()
            return isWifiEnabledView
        }

    private val activeWifiNetworks = HashSet<Network>()
    private val _isWifiConnected = MutableStateFlow(false)
    private val isWifiConnectedView = _isWifiConnected.asStateFlow()
    val isWifiConnected: StateFlow<Boolean>
        get() {
            if (Build.FINGERPRINT == "robolectric" && networkCallback == null) {
                seedWifiConnection()
            }
            ensureWifiWatcher()
            return isWifiConnectedView
        }

    // 4. Live DND State
    private val _isDndEnabled = MutableStateFlow(false)
    private val isDndEnabledView = _isDndEnabled.asStateFlow()
    val isDndEnabled: StateFlow<Boolean>
        get() {
            if (Build.FINGERPRINT == "robolectric" && toggleReceiver == null) {
                _isDndEnabled.value = checkDndEnabled()
            }
            ensureBroadcastWatcher()
            return isDndEnabledView
        }

    // 6. Live Location State
    private val _isLocationEnabled = MutableStateFlow(false)
    private val isLocationEnabledView = _isLocationEnabled.asStateFlow()
    val isLocationEnabled: StateFlow<Boolean>
        get() {
            if (Build.FINGERPRINT == "robolectric" && toggleReceiver == null) {
                _isLocationEnabled.value = checkLocationEnabled()
            }
            ensureBroadcastWatcher()
            return isLocationEnabledView
        }

    // 7. Live Battery Saver State
    private val _isBatterySaverEnabled = MutableStateFlow(false)
    private val isBatterySaverEnabledView = _isBatterySaverEnabled.asStateFlow()
    val isBatterySaverEnabled: StateFlow<Boolean>
        get() {
            if (Build.FINGERPRINT == "robolectric" && toggleReceiver == null) {
                _isBatterySaverEnabled.value = isBatterySaverEnabled()
            }
            ensureBroadcastWatcher()
            return isBatterySaverEnabledView
        }

    // 8. Live Airplane Mode State
    private val _isAirplaneModeEnabled = MutableStateFlow(false)
    private val isAirplaneModeEnabledView = _isAirplaneModeEnabled.asStateFlow()
    val isAirplaneModeEnabled: StateFlow<Boolean>
        get() {
            if (Build.FINGERPRINT == "robolectric" && toggleReceiver == null) {
                _isAirplaneModeEnabled.value = isAirplaneModeEnabled()
            }
            ensureBroadcastWatcher()
            return isAirplaneModeEnabledView
        }

    // 9. Live Auto-Rotate State
    private val _isAutoRotateEnabled = MutableStateFlow(false)
    private val isAutoRotateEnabledView = _isAutoRotateEnabled.asStateFlow()
    val isAutoRotateEnabled: StateFlow<Boolean>
        get() {
            if (Build.FINGERPRINT == "robolectric" && autoRotateObserver == null) {
                _isAutoRotateEnabled.value = checkAutoRotateEnabled()
            }
            ensureAutoRotateWatcher()
            return isAutoRotateEnabledView
        }

    @Volatile
    private var torchCallback: CameraManager.TorchCallback? = null
    @Volatile
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    @Volatile
    private var toggleReceiver: BroadcastReceiver? = null
    @Volatile
    private var autoRotateObserver: ContentObserver? = null

    /**
     * Starts live camera torch, Wi-Fi network, broadcast, and auto-rotate observers (ref-counted; pair with [stopObserving]).
     * Safe to skip: query and toggle methods work on-demand even without active observers, and collecting any
     * exposed [StateFlow] starts/stops its corresponding observer automatically.
     */
    fun startObserving() {
        synchronized(observerLock) {
            explicitObservingCount++
            acquireTorchLocked()
            acquireWifiLocked()
            acquireBroadcastLocked()
            acquireAutoRotateLocked()
        }
    }

    /** Releases a prior [startObserving] reference, unregistering hardware/system listeners once no observers remain. */
    fun stopObserving() {
        synchronized(observerLock) {
            if (explicitObservingCount <= 0) return
            explicitObservingCount--
            releaseTorchLocked()
            releaseWifiLocked()
            releaseBroadcastLocked()
            releaseAutoRotateLocked()
        }
    }

    fun registerListenersSafely() {
        synchronized(observerLock) {
            if (explicitObservingCount == 0) {
                explicitObservingCount++
                acquireTorchLocked()
                acquireWifiLocked()
                acquireBroadcastLocked()
                acquireAutoRotateLocked()
            }
        }
    }

    private fun ensureTorchWatcher() {
        if (!torchWatcherStarted.compareAndSet(false, true)) return
        observerScope.launch(Dispatchers.IO) {
            var observing = false
            _isFlashlightOn.subscriptionCount
                .map { it > 0 }
                .distinctUntilChanged()
                .collect { active ->
                    if (active && !observing) {
                        observing = true
                        synchronized(observerLock) { acquireTorchLocked() }
                    } else if (!active && observing) {
                        observing = false
                        synchronized(observerLock) { releaseTorchLocked() }
                    }
                }
        }
    }

    private fun ensureWifiWatcher() {
        if (!wifiWatcherStarted.compareAndSet(false, true)) return
        observerScope.launch(Dispatchers.IO) {
            var observing = false
            var initialSeeded = false
            _isWifiConnected.subscriptionCount
                .map { it > 0 }
                .distinctUntilChanged()
                .collect { active ->
                    if (active && !observing) {
                        observing = true
                        initialSeeded = true
                        synchronized(observerLock) { acquireWifiLocked() }
                    } else if (!active && observing) {
                        observing = false
                        synchronized(observerLock) { releaseWifiLocked() }
                    } else if (!active && !initialSeeded && Build.FINGERPRINT != "robolectric") {
                        initialSeeded = true
                        if (networkCallback == null) seedWifiConnection()
                    }
                }
        }
    }

    private fun ensureBroadcastWatcher() {
        if (!broadcastWatcherStarted.compareAndSet(false, true)) return
        observerScope.launch(Dispatchers.IO) {
            var observing = false
            var initialSeeded = false
            combine(
                listOf(
                    _isBluetoothEnabled.subscriptionCount,
                    _isWifiEnabled.subscriptionCount,
                    _isDndEnabled.subscriptionCount,
                    _isLocationEnabled.subscriptionCount,
                    _isBatterySaverEnabled.subscriptionCount,
                    _isAirplaneModeEnabled.subscriptionCount
                )
            ) { counts -> counts.any { it > 0 } }
                .distinctUntilChanged()
                .collect { active ->
                    if (active && !observing) {
                        observing = true
                        initialSeeded = true
                        synchronized(observerLock) { acquireBroadcastLocked() }
                    } else if (!active && observing) {
                        observing = false
                        synchronized(observerLock) { releaseBroadcastLocked() }
                    } else if (!active && !initialSeeded && Build.FINGERPRINT != "robolectric") {
                        initialSeeded = true
                        if (toggleReceiver == null) seedBroadcastStates()
                    }
                }
        }
    }

    private fun ensureAutoRotateWatcher() {
        if (!autoRotateWatcherStarted.compareAndSet(false, true)) return
        observerScope.launch(Dispatchers.IO) {
            var observing = false
            var initialSeeded = false
            _isAutoRotateEnabled.subscriptionCount
                .map { it > 0 }
                .distinctUntilChanged()
                .collect { active ->
                    if (active && !observing) {
                        observing = true
                        initialSeeded = true
                        synchronized(observerLock) { acquireAutoRotateLocked() }
                    } else if (!active && observing) {
                        observing = false
                        synchronized(observerLock) { releaseAutoRotateLocked() }
                    } else if (!active && !initialSeeded && Build.FINGERPRINT != "robolectric") {
                        initialSeeded = true
                        if (autoRotateObserver == null) _isAutoRotateEnabled.value = checkAutoRotateEnabled()
                    }
                }
        }
    }

    private fun acquireTorchLocked() {
        if (++torchObserverCount == 1) setupCameraTorch()
    }

    private fun releaseTorchLocked() {
        if (torchObserverCount <= 0) return
        if (--torchObserverCount == 0) teardownCameraTorch()
    }

    private fun acquireWifiLocked() {
        if (++wifiObserverCount == 1) setupWifiCallback()
    }

    private fun releaseWifiLocked() {
        if (wifiObserverCount <= 0) return
        if (--wifiObserverCount == 0) teardownWifiCallback()
    }

    private fun acquireBroadcastLocked() {
        if (++broadcastObserverCount == 1) setupBroadcastReceivers()
    }

    private fun releaseBroadcastLocked() {
        if (broadcastObserverCount <= 0) return
        if (--broadcastObserverCount == 0) teardownBroadcastReceivers()
    }

    private fun acquireAutoRotateLocked() {
        if (++autoRotateObserverCount == 1) setupAutoRotateObserver()
    }

    private fun releaseAutoRotateLocked() {
        if (autoRotateObserverCount <= 0) return
        if (--autoRotateObserverCount == 0) teardownAutoRotateObserver()
    }

    private fun setupAutoRotateObserver() {
        if (autoRotateObserver != null) return
        _isAutoRotateEnabled.value = checkAutoRotateEnabled()
        val uri = Settings.System.getUriFor(Settings.System.ACCELEROMETER_ROTATION)
        val observer = object : ContentObserver(mainHandler) {
            override fun onChange(selfChange: Boolean) {
                _isAutoRotateEnabled.value = checkAutoRotateEnabled()
            }
        }
        try {
            context.contentResolver.registerContentObserver(uri, false, observer)
            autoRotateObserver = observer
        } catch (e: Exception) {
            Log.w(TAG, "Failed to register auto-rotate observer", e)
        }
    }

    private fun teardownAutoRotateObserver() {
        val observer = autoRotateObserver ?: return
        autoRotateObserver = null
        try {
            context.contentResolver.unregisterContentObserver(observer)
        } catch (_: Throwable) {}
    }

    /**
     * Resolves the flashlight camera id, strongly preferring a back-facing camera ([CameraCharacteristics.LENS_FACING_BACK])
     * with [CameraCharacteristics.FLASH_INFO_AVAILABLE]. Falls back to another flash-capable camera only when no
     * back-facing camera has a flash unit. Does not poison the cache when the camera list is temporarily empty or throws.
     */
    internal fun resolvePrimaryCameraId(): String? = synchronized(cameraLock) {
        if (cameraIdResolved) return@synchronized primaryCameraId
        try {
            val cm = cameraManager ?: return@synchronized null
            val ids = cm.cameraIdList
            if (ids.isEmpty()) return@synchronized null
            var fallbackFlashCameraId: String? = null
            for (id in ids) {
                val characteristics = try {
                    cm.getCameraCharacteristics(id)
                } catch (_: Exception) {
                    continue
                }
                val hasFlash = characteristics.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                if (!hasFlash) continue
                val facing = characteristics.get(CameraCharacteristics.LENS_FACING)
                if (facing == CameraCharacteristics.LENS_FACING_BACK) {
                    primaryCameraId = id
                    cameraIdResolved = true
                    return@synchronized id
                }
                if (fallbackFlashCameraId == null) {
                    fallbackFlashCameraId = id
                }
            }
            primaryCameraId = fallbackFlashCameraId
            cameraIdResolved = true
        } catch (e: Exception) {
            Log.w(TAG, "Failed to query camera flash capability", e)
        }
        primaryCameraId
    }

    private fun setupCameraTorch() {
        if (torchCallback != null) return
        try {
            val cm = cameraManager ?: return
            if (resolvePrimaryCameraId() == null) return

            val callback = object : CameraManager.TorchCallback() {
                override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
                    if (cameraId == primaryCameraId) {
                        _isFlashlightOn.value = enabled
                    }
                }

                override fun onTorchModeUnavailable(cameraId: String) {
                    if (cameraId == primaryCameraId) {
                        _isFlashlightOn.value = false
                    }
                }
            }
            cm.registerTorchCallback(callback, mainHandler)
            torchCallback = callback
        } catch (e: Exception) {
            Log.w(TAG, "Failed to initialize camera torch callback", e)
        }
    }

    private fun teardownCameraTorch() {
        val cb = torchCallback ?: return
        torchCallback = null
        try {
            cameraManager?.unregisterTorchCallback(cb)
        } catch (_: Throwable) {}
    }

    private fun setupWifiCallback() {
        if (networkCallback != null) return
        try {
            val cm = connectivityManager ?: return
            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .build()

            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    synchronized(activeWifiNetworks) {
                        activeWifiNetworks.add(network)
                        _isWifiConnected.value = true
                    }
                }

                override fun onLost(network: Network) {
                    synchronized(activeWifiNetworks) {
                        activeWifiNetworks.remove(network)
                        _isWifiConnected.value = activeWifiNetworks.isNotEmpty()
                    }
                }

                override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                    synchronized(activeWifiNetworks) {
                        if (networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                            activeWifiNetworks.add(network)
                        } else {
                            activeWifiNetworks.remove(network)
                        }
                        _isWifiConnected.value = activeWifiNetworks.isNotEmpty()
                    }
                }
            }
            cm.registerNetworkCallback(request, callback)
            networkCallback = callback
        } catch (e: Exception) {
            Log.w(TAG, "Failed to register network callback", e)
        }
        seedWifiConnection()
    }

    private fun teardownWifiCallback() {
        val cb = networkCallback ?: return
        networkCallback = null
        try {
            connectivityManager?.unregisterNetworkCallback(cb)
        } catch (_: Throwable) {}
        synchronized(activeWifiNetworks) {
            activeWifiNetworks.clear()
        }
    }

    private fun seedBroadcastStates() {
        _isBluetoothEnabled.value = checkBluetoothEnabled()
        _isWifiEnabled.value = checkWifiEnabled()
        _isDndEnabled.value = checkDndEnabled()
        _isLocationEnabled.value = checkLocationEnabled()
        _isBatterySaverEnabled.value = isBatterySaverEnabled()
        _isAirplaneModeEnabled.value = isAirplaneModeEnabled()
    }

    private fun setupBroadcastReceivers() {
        if (toggleReceiver != null) return
        // Seed live states upon activating broadcast observation.
        seedBroadcastStates()

        val filter = IntentFilter().apply {
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED)
            addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
            addAction(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)
            addAction(LocationManager.PROVIDERS_CHANGED_ACTION)
            addAction(LocationManager.MODE_CHANGED_ACTION)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            addAction(Intent.ACTION_AIRPLANE_MODE_CHANGED)
        }

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.action) {
                    BluetoothAdapter.ACTION_STATE_CHANGED, BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED -> {
                        _isBluetoothEnabled.value = checkBluetoothEnabled()
                    }
                    WifiManager.WIFI_STATE_CHANGED_ACTION -> {
                        val state = intent.getIntExtra(WifiManager.EXTRA_WIFI_STATE, WifiManager.WIFI_STATE_UNKNOWN)
                        _isWifiEnabled.value = when (state) {
                            WifiManager.WIFI_STATE_ENABLED -> true
                            WifiManager.WIFI_STATE_DISABLED -> false
                            else -> checkWifiEnabled()
                        }
                        if (state == WifiManager.WIFI_STATE_DISABLED) {
                            synchronized(activeWifiNetworks) {
                                activeWifiNetworks.clear()
                                _isWifiConnected.value = false
                            }
                        }
                    }
                    NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED -> {
                        _isDndEnabled.value = checkDndEnabled()
                    }
                    LocationManager.PROVIDERS_CHANGED_ACTION, LocationManager.MODE_CHANGED_ACTION -> {
                        _isLocationEnabled.value = checkLocationEnabled()
                    }
                    PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> {
                        _isBatterySaverEnabled.value = isBatterySaverEnabled()
                    }
                    Intent.ACTION_AIRPLANE_MODE_CHANGED -> {
                        _isAirplaneModeEnabled.value = isAirplaneModeEnabled()
                    }
                }
            }
        }

        try {
            androidx.core.content.ContextCompat.registerReceiver(
                context,
                receiver,
                filter,
                androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED
            )
            toggleReceiver = receiver
        } catch (e: Exception) {
            Log.w(TAG, "Failed to register system toggle broadcast receiver", e)
        }
    }

    private fun teardownBroadcastReceivers() {
        val r = toggleReceiver ?: return
        toggleReceiver = null
        try {
            context.unregisterReceiver(r)
        } catch (_: Throwable) {}
    }

    // ==========================================
    // 1. FLASHLIGHT / TORCH
    // ==========================================
    fun isTorchEnabled(): Boolean = _isFlashlightOn.value

    fun toggleTorch(enabled: Boolean) {
        try {
            val cm = cameraManager ?: run {
                _isFlashlightOn.value = false
                safeToast("Flashlight unavailable", Toast.LENGTH_SHORT)
                return
            }
            val camId = resolvePrimaryCameraId() ?: run {
                _isFlashlightOn.value = false
                safeToast("Flashlight unavailable", Toast.LENGTH_SHORT)
                return
            }
            cm.setTorchMode(camId, enabled)
            _isFlashlightOn.value = enabled
        } catch (se: SecurityException) {
            Log.w(TAG, "Camera flashlight access restricted", se)
            safeToast("The flashlight can’t be turned on from here.", Toast.LENGTH_SHORT)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to toggle torch", e)
            safeToast("Flashlight unavailable", Toast.LENGTH_SHORT)
        }
    }

    private fun safeToast(message: String, length: Int = Toast.LENGTH_SHORT) {
        mainHandler.post {
            try {
                Toast.makeText(context.applicationContext, message, length).show()
            } catch (_: Throwable) {}
        }
    }

    fun getTorchStatusText(enabled: Boolean): String {
        return if (enabled) "Flashlight is on" else "Flashlight is off"
    }

    fun openTorchSettings() {
        openSettingsIntent(Settings.ACTION_SETTINGS)
    }

    // ==========================================
    // 2. BLUETOOTH
    // ==========================================
    /**
     * Whether Bluetooth is on. Reading it needs no permission on Android 12 and later (the app's minimum); only
     * turning it on or off needs Nearby Devices, which the app never asks for, so the card read "off" whenever it was on.
     * The card's switch opens Bluetooth settings: apps can't turn Bluetooth on or off from Android 13, and on 12 it
     * would take Nearby Devices, which also lets an app find and connect to devices, to save one tap.
     */
    private fun checkBluetoothEnabled(): Boolean = try {
        bluetoothAdapter?.isEnabled == true
    } catch (_: SecurityException) {
        false
    } catch (_: Exception) {
        false
    }

    fun isBluetoothEnabled(): Boolean =
        if (toggleReceiver == null) checkBluetoothEnabled().also { _isBluetoothEnabled.value = it } else _isBluetoothEnabled.value

    fun getBluetoothStatusText(enabled: Boolean): String {
        return if (enabled) "Bluetooth is on" else "Bluetooth is off"
    }

    fun openBluetoothSettings() {
        openSettingsIntent(Settings.ACTION_BLUETOOTH_SETTINGS)
    }

    // ==========================================
    // 3. WI-FI
    // ==========================================
    private fun checkWifiEnabled(): Boolean =
        try { wifiManager?.isWifiEnabled == true } catch (_: SecurityException) { false } catch (_: Exception) { false }

    private fun checkWifiConnected(): Boolean = try {
        if (!checkWifiEnabled()) return false
        val cm = connectivityManager
        val activeNet = cm?.activeNetwork
        activeNet != null && cm.getNetworkCapabilities(activeNet)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
    } catch (_: Exception) { false }

    fun isWifiEnabled(): Boolean =
        if (toggleReceiver == null) checkWifiEnabled().also { _isWifiEnabled.value = it } else _isWifiEnabled.value

    fun isWifiConnected(): Boolean =
        if (networkCallback == null) {
            checkWifiConnected().also { connected ->
                synchronized(activeWifiNetworks) {
                    activeWifiNetworks.clear()
                    _isWifiConnected.value = connected
                }
            }
        } else {
            _isWifiConnected.value
        }

    /**
     * Reads fresh Wi-Fi radio and transport state directly from the OS and syncs the exposed flows so
     * toggle cards never display stale state on initial open or after returning from a system panel.
     */
    fun refreshWifiState(): Pair<Boolean, String> {
        val wifiOn = checkWifiEnabled()
        val connected = if (wifiOn) checkWifiConnected() else false
        _isWifiEnabled.value = wifiOn
        val effectiveConnected = synchronized(activeWifiNetworks) {
            if (!wifiOn) {
                activeWifiNetworks.clear()
                false
            } else {
                if (!connected && networkCallback == null) {
                    activeWifiNetworks.clear()
                }
                connected || (networkCallback != null && activeWifiNetworks.isNotEmpty())
            }.also { _isWifiConnected.value = it }
        }
        val effectiveEnabled = wifiOn || effectiveConnected
        return effectiveEnabled to wifiStatusText(effectiveEnabled, effectiveConnected)
    }

    fun toggleWifiDirect(@Suppress("UNUSED_PARAMETER") enabled: Boolean) {
        // On Android 12+ (API 31+), prefer the Internet Connectivity panel, falling back to the Wi-Fi panel and Settings.
        for (action in listOf(Settings.Panel.ACTION_INTERNET_CONNECTIVITY, Settings.Panel.ACTION_WIFI)) {
            try {
                val intent = Intent(action).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                if (intent.resolveActivity(context.packageManager) != null) {
                    context.startActivity(intent)
                    return
                }
            } catch (_: Exception) {}
        }
        openWifiSettings()
    }

    private fun seedWifiConnection() {
        try {
            val wifiOn = checkWifiEnabled()
            val cm = connectivityManager ?: return
            val activeNet = if (wifiOn) cm.activeNetwork else null
            val hasWifi = activeNet != null &&
                cm.getNetworkCapabilities(activeNet)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
            synchronized(activeWifiNetworks) {
                if (networkCallback == null) {
                    activeWifiNetworks.clear()
                }
                if (hasWifi) {
                    activeWifiNetworks.add(activeNet)
                }
                _isWifiConnected.value = activeWifiNetworks.isNotEmpty()
            }
        } catch (_: Exception) {
            synchronized(activeWifiNetworks) {
                _isWifiConnected.value = activeWifiNetworks.isNotEmpty()
            }
        }
    }

    fun openWifiSettings() {
        openSettingsIntent(Settings.ACTION_WIFI_SETTINGS)
    }

    // ==========================================
    // 5. AIRPLANE MODE
    // ==========================================
    fun isAirplaneModeEnabled(): Boolean {
        return try {
            Settings.Global.getInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1
        } catch (_: Exception) { false }
    }

    fun getAirplaneModeStatusText(enabled: Boolean): String {
        return if (enabled) "Airplane mode is on" else "Airplane mode is off"
    }

    fun openAirplaneModeSettings() {
        openSettingsIntent(Settings.ACTION_AIRPLANE_MODE_SETTINGS)
    }

    // ==========================================
    // 6. AUTO-ROTATE
    // ==========================================
    private fun checkAutoRotateEnabled(): Boolean {
        return try {
            Settings.System.getInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0) == 1
        } catch (_: Exception) { false }
    }

    fun isAutoRotateEnabled(): Boolean =
        checkAutoRotateEnabled().also { _isAutoRotateEnabled.value = it }

    @Volatile
    internal var canWriteSystemSettings: () -> Boolean = { Settings.System.canWrite(context) }

    fun toggleAutoRotate(enabled: Boolean) {
        try {
            if (canWriteSystemSettings()) {
                val wrote = Settings.System.putInt(
                    context.contentResolver,
                    Settings.System.ACCELEROMETER_ROTATION,
                    if (enabled) 1 else 0
                )
                if (!wrote) {
                    openAutoRotateSettings()
                }
            } else {
                openAutoRotateSettings()
            }
        } catch (_: SecurityException) {
            openAutoRotateSettings()
        } catch (_: Exception) {
            openAutoRotateSettings()
        } finally {
            _isAutoRotateEnabled.value = checkAutoRotateEnabled()
        }
    }

    fun getAutoRotateStatusText(enabled: Boolean): String {
        return if (enabled) "Auto-rotate is on" else "Auto-rotate is off"
    }

    fun openAutoRotateSettings() {
        if (!canWriteSystemSettings()) {
            try {
                val intent = Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS).apply {
                    data = "package:${context.packageName}".toUri()
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                if (intent.resolveActivity(context.packageManager) != null) {
                    context.startActivity(intent)
                    safeToast("Allow Intelligent Search to modify system settings, then tap Auto-Rotate again.", Toast.LENGTH_LONG)
                    return
                }
            } catch (_: Exception) {}
            try {
                val fallbackIntent = Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                if (fallbackIntent.resolveActivity(context.packageManager) != null) {
                    context.startActivity(fallbackIntent)
                    safeToast("Allow Intelligent Search to modify system settings, then tap Auto-Rotate again.", Toast.LENGTH_LONG)
                    return
                }
            } catch (_: Exception) {}
        }
        openSettingsIntent(Settings.ACTION_DISPLAY_SETTINGS)
    }

    // ==========================================
    // 7. DO NOT DISTURB (ZEN MODE)
    // ==========================================
    private fun checkDndEnabled(): Boolean = DoNotDisturb.isOn(notificationManager)

    fun isDndEnabled(): Boolean =
        if (toggleReceiver == null) checkDndEnabled().also { _isDndEnabled.value = it } else _isDndEnabled.value

    /** Switches Do Not Disturb, or opens the Android page that can when the app can't ([DoNotDisturb.switch]). */
    fun toggleDnd(enabled: Boolean) {
        val page = DoNotDisturb.switch(context, enabled)?.action
        if (page == Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS) openDndSettings() else if (page != null) openSettingsIntent(page)
        _isDndEnabled.value = checkDndEnabled()
    }

    fun getDndStatusText(enabled: Boolean): String {
        return if (enabled) "Do Not Disturb is on" else "Do Not Disturb is off"
    }

    fun openDndSettings() {
        if (notificationManager?.isNotificationPolicyAccessGranted != true) {
            try {
                val intent = Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                if (intent.resolveActivity(context.packageManager) != null) {
                    context.startActivity(intent)
                    safeToast("Allow Do Not Disturb access for Intelligent Search, then tap again.", Toast.LENGTH_LONG)
                    return
                }
            } catch (_: Exception) {}
            openSettingsIntent(Settings.ACTION_SOUND_SETTINGS)
        } else {
            openSettingsIntent(Settings.ACTION_SOUND_SETTINGS)
        }
    }

    // ==========================================
    // 8. BATTERY SAVER
    // ==========================================
    fun isBatterySaverEnabled(): Boolean {
        return try { powerManager?.isPowerSaveMode == true } catch (_: Exception) { false }
    }

    fun getBatterySaverStatusText(enabled: Boolean): String {
        val battery = batteryManager
        val level = runCatching { battery?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) }.getOrNull()
        val charging = runCatching { battery?.isCharging }.getOrNull() == true
        return batteryStatusText(level, charging, enabled)
    }

    fun openBatterySaverSettings() {
        openSettingsIntent(Settings.ACTION_BATTERY_SAVER_SETTINGS)
    }

    // ==========================================
    // 9. LOCATION / GPS
    // ==========================================
    private fun checkLocationEnabled(): Boolean {
        return try {
            locationManager?.isLocationEnabled == true
        } catch (_: Exception) { false }
    }

    fun isLocationEnabled(): Boolean =
        if (toggleReceiver == null) checkLocationEnabled().also { _isLocationEnabled.value = it } else _isLocationEnabled.value

    fun getLocationStatusText(enabled: Boolean): String {
        return if (enabled) "Location is on" else "Location is off"
    }

    fun openLocationSettings() {
        openSettingsIntent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
    }

    // ==========================================
    // 10. HOTSPOT / TETHERING
    // ==========================================
    fun getHotspotStatusText(): String = "Open hotspot and tethering settings"

    fun openHotspotSettings() {
        openSettingsIntent(Settings.ACTION_WIRELESS_SETTINGS)
    }

    // ==========================================
    // 11. DARK THEME
    // ==========================================
    fun isDarkModeEnabled(): Boolean {
        return try {
            val currentNightMode = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
            currentNightMode == Configuration.UI_MODE_NIGHT_YES
        } catch (_: Exception) { false }
    }

    /**
     * Third-party apps cannot change the system-wide dark theme (that needs MODIFY_DAY_NIGHT_MODE), so
     * the toggle opens the system page. UiModeManager.setApplicationNightMode only re-themes this app
     * and persists, which left the overlay stuck in one theme while reporting the system as switched.
     */
    fun toggleDarkMode(@Suppress("UNUSED_PARAMETER") enabled: Boolean) {
        openDarkModeSettings()
    }

    fun getDarkModeStatusText(enabled: Boolean): String {
        return if (enabled) "Dark theme is on" else "Dark theme is off"
    }

    fun openDarkModeSettings() {
        try {
            val darkIntent = Intent("android.settings.DARK_THEME_SETTINGS").apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            if (darkIntent.resolveActivity(context.packageManager) != null) {
                context.startActivity(darkIntent)
                return
            }
        } catch (_: Exception) {}
        openSettingsIntent(Settings.ACTION_DISPLAY_SETTINGS)
    }

    // ==========================================
    // 13. NFC
    // ==========================================
    fun isNfcEnabled(): Boolean = try { nfcAdapter?.isEnabled == true } catch (_: Exception) { false }

    fun getNfcStatusText(enabled: Boolean): String {
        return if (enabled) "NFC is on" else "NFC is off"
    }

    fun openNfcSettings() {
        openSettingsIntent(Settings.ACTION_NFC_SETTINGS)
    }

    // ==========================================
    // 15. SCREEN CAST
    // ==========================================
    fun openCastSettings() {
        openSettingsIntent(Settings.ACTION_CAST_SETTINGS)
    }

    // ==========================================
    // 16. BRIGHTNESS
    // ==========================================
    fun openDisplayBrightnessSettings() {
        openSettingsIntent(Settings.ACTION_DISPLAY_SETTINGS)
    }

    // ==========================================
    // 17. PRIVACY & SENSORS
    // ==========================================
    fun openPrivacySettings() {
        openSettingsIntent(Settings.ACTION_PRIVACY_SETTINGS)
    }

    private fun openSettingsIntent(action: String) {
        try {
            val intent = Intent(action).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            if (intent.resolveActivity(context.packageManager) != null) {
                context.startActivity(intent)
                return
            }
        } catch (_: Exception) {}
        try {
            val fallback = Intent(Settings.ACTION_SETTINGS).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            if (fallback.resolveActivity(context.packageManager) != null) {
                context.startActivity(fallback)
            }
        } catch (_: Exception) {}
    }
}

/** What a battery search answers: the level, whether it's charging, and Battery Saver when it's on. */
internal fun batteryStatusText(level: Int?, charging: Boolean, saverOn: Boolean): String {
    val parts = buildList {
        if (level != null && level in 0..100) add("$level%")
        if (charging) add("Charging")
        if (saverOn) add("Battery Saver is on")
    }
    return parts.joinToString(" · ").ifEmpty { "Battery Saver is off" }
}
