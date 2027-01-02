package com.pixel.intelligentsearch.core.currency

import com.pixel.intelligentsearch.core.util.isRobolectricTest
import android.app.job.JobInfo
import android.content.Context
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Looper
import android.util.Log
import com.pixel.intelligentsearch.AppJob
import com.pixel.intelligentsearch.core.answers.SingleFlight
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.get
import com.pixel.intelligentsearch.core.net.HttpsClient
import com.pixel.intelligentsearch.core.net.HttpsGet
import com.pixel.intelligentsearch.core.net.fetch
import com.pixel.intelligentsearch.core.security.NetworkPolicy
import com.pixel.intelligentsearch.di.appEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Clock
import java.time.LocalDate
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Exchange rates for currency answers: the European Central Bank's daily reference rates once they have been
 * fetched, the built-in table until then or whenever the saved copy can't be read.
 *
 * Nothing is fetched until the first currency conversion; after that the rates are refreshed once a day. Nothing is
 * fetched at all, and the daily refresh is cancelled, while the Calculator (which gives currency answers) or Live
 * Currency Rates is off, or Tor is the search engine (the request would leave Tor). The request is the same for
 * everyone and carries nothing about the user.
 *
 * [clock] says what today is, so that a table dated too far ahead is refused. A saved table first wanted on the main
 * thread ([onMainThread]) is read on [loader]; the built-in rates stand in until it has been.
 */
@Singleton
class CurrencyRateRepository internal constructor(
    private val context: Context,
    private val settingsManager: SettingsManager,
    private val store: CurrencyRateStore,
    private val http: HttpsGet,
    private val clock: Clock = Clock.systemDefaultZone(),
    private val onMainThread: () -> Boolean = { false },
    private val loader: Executor = Dispatchers.IO.asExecutor(),
    private val scheduler: Executor = Executor { it.run() },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {

    @Inject
    constructor(@ApplicationContext context: Context, settingsManager: SettingsManager) : this(
        context,
        settingsManager,
        CurrencyRateStore(File(context.filesDir, FILE_NAME)),
        HttpsClient(
            reuseConnections = true,
            allowNetwork = { com.pixel.intelligentsearch.core.security.NetworkPolicy.networkTrafficAllowed(settingsManager.prefs) }
        ),
        onMainThread = { Looper.myLooper() == Looper.getMainLooper() },
        scheduler = Executor { task ->
            if (!isRobolectricTest && Looper.myLooper() == Looper.getMainLooper()) {
                Dispatchers.IO.asExecutor().execute(task)
            } else {
                task.run()
            }
        }
    )

    enum class RefreshResult { UPDATED, UNCHANGED, SKIPPED_OFF, SKIPPED_TOR, FAILED }

    @Volatile private var cached: CurrencyRates? = null
    /** True once saved rates (or the built-in fallback when none are saved) have been loaded into memory. */
    val isLoaded: Boolean get() = cached != null
    private val _rates = MutableStateFlow<CurrencyRates?>(null)
    /** Reactive stream of loaded and refreshed currency rates; null until loaded from disk or fetched. */
    val rates: StateFlow<CurrencyRates?> = _rates.asStateFlow()

    private val loadLock = Any()
    private val loadStarted = AtomicBoolean(false)
    @Volatile private var conversionObserved = false

    private val refreshFlights = SingleFlight<RefreshResult>(ioDispatcher)
    private val refreshScope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val staleRefreshLock = Any()
    @Volatile private var lastStaleRefreshAttemptMs: Long = Long.MIN_VALUE
    @Volatile private var lastFetchReturnedNoNewerDate = false

    // Once per process is enough: both requests are unique work, so asking again would change nothing. Cleared when
    // the work is cancelled, so that turning fetching back on arranges it again.
    @Volatile private var dailyScheduled = false
    @Volatile private var firstFetchRequested = false
    private val scheduleLock = Any()

    /**
     * The rates to convert with now: the saved live rates, else the built-in ones. On the main thread, before the
     * saved rates have been read, the built-in ones answer while the file is read in the background.
     */
    fun current(): CurrencyRates {
        cached?.let { return it }
        if (onMainThread()) {
            loadInBackground()
            return CurrencyRates.BUILT_IN
        }
        return load()
    }

    /** The saved rates, read from the file the first time they are wanted. */
    private fun load(): CurrencyRates {
        val loaded = loadInternal()
        if (conversionObserved && isStale(loaded)) {
            triggerStaleRefresh()
        }
        return loaded
    }

    private fun loadInternal(): CurrencyRates = synchronized(loadLock) {
        cached ?: (store.load() ?: CurrencyRates.BUILT_IN).also { loaded ->
            cached = loaded
            _rates.value = loaded
        }
    }

    private fun loadInBackground() {
        if (!loadStarted.compareAndSet(false, true)) return
        runCatching { loader.execute { load() } }.onFailure { loadStarted.set(false) }
    }

    /** Whether rates may be fetched ([NetworkPolicy.liveRatesAllowed]). */
    fun liveRatesAllowed(): Boolean = NetworkPolicy.liveRatesAllowed(settingsManager.prefs)

    /** Whether dated [rates] are older than [STALE_AFTER_DAYS] days (or dated implausibly far ahead). */
    fun isStale(rates: CurrencyRates): Boolean {
        val date = rates.date ?: return false
        val today = LocalDate.now(clock)
        return date.isBefore(today.minusDays(STALE_AFTER_DAYS)) ||
            date.isAfter(today.plusDays(EcbRatesParser.MAX_DAYS_AHEAD))
    }

    private fun backgroundRefreshAllowed(): Boolean =
        settingsManager.prefs[SettingsManager.SEARCH_WEB] && liveRatesAllowed()

    /**
     * Triggers an asynchronous non-blocking background refresh when cached rates are stale and network policy allows
     * (Web on, non-Tor, Calculator & Live Currency Rates enabled). Concurrent requests coalesce via [SingleFlight].
     */
    fun refreshStaleAsync(): Boolean {
        val saved = cached ?: return false
        if (!isStale(saved)) return false
        return triggerStaleRefresh()
    }

    private fun triggerStaleRefresh(): Boolean {
        if (!backgroundRefreshAllowed()) return false
        val nowMs = clock.millis()
        val cooldownMs = if (lastFetchReturnedNoNewerDate) STALE_UNCHANGED_COOLDOWN_MS else STALE_REFRESH_COOLDOWN_MS
        synchronized(staleRefreshLock) {
            if (!backgroundRefreshAllowed()) return false
            if (lastStaleRefreshAttemptMs != Long.MIN_VALUE &&
                nowMs - lastStaleRefreshAttemptMs in 0L until cooldownMs
            ) {
                return false
            }
            lastStaleRefreshAttemptMs = nowMs
        }
        refreshScope.launch {
            try {
                refresh()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Keep existing rates until the next refresh attempt.
            }
        }
        return true
    }

    /**
     * Called when a currency answer used [rates]. Starts the daily refresh, refreshes stale cached rates in the
     * background when network policy allows, and when no rates have ever been fetched (none are saved), asks for a
     * first fetch as soon as there is a network.
     */
    fun onCurrencyConverted(rates: CurrencyRates) {
        conversionObserved = true
        // Built-in rates may only mean the live table lacks a currency, so the saved table decides. On the main
        // thread it may not have been read yet; the first fetch is then left to a later answer.
        val saved = cached ?: if (onMainThread()) null else loadInternal()
        if (saved != null && isStale(saved)) {
            triggerStaleRefresh()
        }
        // Called on keystrokes; once both are arranged there's nothing left to check.
        if (dailyScheduled && (firstFetchRequested || !rates.isBuiltIn)) return
        if (!liveRatesAllowed()) return
        if (dailyScheduled && (firstFetchRequested || saved?.isBuiltIn != true)) return
        var needDaily = false
        var needFirstFetch = false
        synchronized(scheduleLock) {
            if (!liveRatesAllowed()) return
            if (!dailyScheduled) {
                dailyScheduled = true
                needDaily = true
            }
            if (saved?.isBuiltIn == true && !firstFetchRequested) {
                firstFetchRequested = true
                needFirstFetch = true
            }
        }
        if (!needDaily && !needFirstFetch) return
        val scheduleWork = Runnable {
            // Re-check under lock so a concurrent syncSchedule() cancel isn't undone after offloading.
            synchronized(scheduleLock) {
                if (needDaily && dailyScheduled) CurrencyRateWork.scheduleDaily(context)
                if (needFirstFetch && firstFetchRequested) CurrencyRateWork.fetchSoon(context)
            }
        }
        runCatching { scheduler.execute(scheduleWork) }.onFailure {
            synchronized(scheduleLock) {
                if (needDaily) dailyScheduled = false
                if (needFirstFetch) firstFetchRequested = false
            }
        }
    }

    /**
     * Brings the scheduled work in line with the settings: cancelled while fetching isn't allowed, kept daily once
     * rates have been fetched before. Runs at startup, when the Calculator, Live Currency Rates or search engine
     * setting is changed, and after a backup is restored.
     */
    fun syncSchedule() {
        if (!backgroundRefreshAllowed()) {
            refreshFlights.clear()
            synchronized(staleRefreshLock) { lastStaleRefreshAttemptMs = Long.MIN_VALUE }
        }
        synchronized(scheduleLock) {
            if (!liveRatesAllowed()) {
                dailyScheduled = false
                firstFetchRequested = false
                CurrencyRateWork.cancel(context)
            } else if (store.exists()) {
                dailyScheduled = true
                CurrencyRateWork.scheduleDaily(context)
            }
        }
    }

    /** Fetches, checks and saves today's rates, unless fetching isn't allowed. Coalesced across concurrent callers. */
    suspend fun refresh(): RefreshResult = withContext(ioDispatcher) {
        val prefs = settingsManager.prefs
        if (!prefs[SettingsManager.SEARCH_WEB] ||
            !prefs[SettingsManager.SEARCH_CALCULATOR] ||
            !prefs[SettingsManager.LIVE_CURRENCY_RATES]
        ) {
            return@withContext RefreshResult.SKIPPED_OFF
        }
        if (NetworkPolicy.torSelected(prefs)) return@withContext RefreshResult.SKIPPED_TOR
        refreshFlights.run(REFRESH_FLIGHT_KEY) {
            val currentPrefs = settingsManager.prefs
            if (!currentPrefs[SettingsManager.SEARCH_WEB] ||
                !currentPrefs[SettingsManager.SEARCH_CALCULATOR] ||
                !currentPrefs[SettingsManager.LIVE_CURRENCY_RATES]
            ) {
                return@run RefreshResult.SKIPPED_OFF
            }
            if (NetworkPolicy.torSelected(currentPrefs)) return@run RefreshResult.SKIPPED_TOR
            val body = http.fetch(ECB_DAILY_URL, EcbRatesParser.MAX_BYTES) ?: return@run RefreshResult.FAILED
            val afterFetchPrefs = settingsManager.prefs
            if (!afterFetchPrefs[SettingsManager.SEARCH_WEB] ||
                !afterFetchPrefs[SettingsManager.SEARCH_CALCULATOR] ||
                !afterFetchPrefs[SettingsManager.LIVE_CURRENCY_RATES]
            ) {
                return@run RefreshResult.SKIPPED_OFF
            }
            if (NetworkPolicy.torSelected(afterFetchPrefs)) return@run RefreshResult.SKIPPED_TOR
            val today = LocalDate.now(clock)
            val fetched = EcbRatesParser.parse(body, today) ?: return@run RefreshResult.FAILED
            val saved = loadInternal().date
            // A stale copy from a cache along the way never replaces newer rates. A saved table dated later than a real
            // one could be doesn't count as newer: it would hold off every update until that day.
            val stale = saved != null && saved <= today.plusDays(EcbRatesParser.MAX_DAYS_AHEAD) &&
                fetched.date != null && fetched.date < saved
            if (stale) {
                lastFetchReturnedNoNewerDate = true
                return@run RefreshResult.UNCHANGED
            }
            val sameDate = saved != null && fetched.date == saved
            lastFetchReturnedNoNewerDate = sameDate
            synchronized(loadLock) {
                if (!store.save(fetched)) Log.w(TAG, "Couldn't save currency rates; using them until the app restarts")
                cached = fetched
                _rates.value = fetched
            }
            RefreshResult.UPDATED
        }
    }

    companion object {
        private const val TAG = "CurrencyRates"
        private const val REFRESH_FLIGHT_KEY = "ecb-daily"
        private const val STALE_AFTER_DAYS = 1L
        private val STALE_REFRESH_COOLDOWN_MS = TimeUnit.MINUTES.toMillis(15)
        private val STALE_UNCHANGED_COOLDOWN_MS = TimeUnit.HOURS.toMillis(6)
        const val ECB_DAILY_URL = "https://www.ecb.europa.eu/stats/eurofxref/eurofxref-daily.xml"
        const val FILE_NAME = "currency_rates.properties"
    }
}

/**
 * The scheduled side of [CurrencyRateRepository]: a daily refresh and a one-off first fetch, both on a network. A
 * failed download is tried again up to [MAX_RETRIES] times, 30 seconds after the first failure and twice as long after
 * each next one.
 */
object CurrencyRateWork {
    const val ATTEMPT = "attempt"
    private const val MAX_RETRIES = 3
    private val FIRST_RETRY_MS = TimeUnit.SECONDS.toMillis(30)

    /** Avoids burning low-bandwidth satellite links on Android 17+ while staying unconstrained on earlier releases. */
    private fun JobInfo.Builder.requireUnconstrainedNetwork() {
        if (Build.VERSION.SDK_INT >= 37) {
            setRequiredNetwork(
                NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_BANDWIDTH_CONSTRAINED)
                    .build()
            )
        } else {
            setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
        }
    }

    /** Refreshes the rates once a day, the first time from half a day to a day from now (the first fetch is [fetchSoon]'s). */
    fun scheduleDaily(context: Context) {
        AppJob.CURRENCY_DAILY.schedule(context, keepExisting = true) {
            setPeriodic(TimeUnit.DAYS.toMillis(1), TimeUnit.HOURS.toMillis(12))
            requireUnconstrainedNetwork()
            setPersisted(true)
        }
    }

    /** Fetches the rates once, as soon as there is a network. */
    fun fetchSoon(context: Context) {
        AppJob.CURRENCY_FIRST_FETCH.schedule(context, keepExisting = true) {
            requireUnconstrainedNetwork()
            setPersisted(true)
        }
    }

    fun cancel(context: Context) {
        AppJob.CURRENCY_DAILY.cancel(context)
        AppJob.CURRENCY_FIRST_FETCH.cancel(context)
        AppJob.CURRENCY_RETRY.cancel(context)
    }

    /** Fetches the rates; [attempt] is 0 for a scheduled fetch and counts the retries after it. */
    suspend fun run(context: Context, attempt: Int) {
        val result = context.appEntryPoint.currencyRateRepository().refresh()
        if (result != CurrencyRateRepository.RefreshResult.FAILED || attempt >= MAX_RETRIES) return
        AppJob.CURRENCY_RETRY.schedule(context) {
            setMinimumLatency(FIRST_RETRY_MS shl attempt)
            requireUnconstrainedNetwork()
            setExtras(android.os.PersistableBundle().apply { putInt(ATTEMPT, attempt + 1) })
            setPersisted(true)
        }
    }
}
