package com.pixel.intelligentsearch.core.system

import com.pixel.intelligentsearch.core.util.isRobolectricTest
import android.content.Context
import android.os.Looper
import android.util.Log
import androidx.annotation.VisibleForTesting
import androidx.core.content.edit
import com.pixel.intelligentsearch.core.data.AppItem
import com.pixel.intelligentsearch.core.data.NexusLauncherBridge
import com.pixel.intelligentsearch.core.data.ProfileType
import com.pixel.intelligentsearch.core.data.SystemDataProvider
import com.pixel.intelligentsearch.core.search.ContextSignalProvider
import com.pixel.intelligentsearch.core.search.CorpusIndexManager
import com.pixel.intelligentsearch.di.ApplicationScope
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.pow
import kotlin.math.round

/**
 * Suggested apps for the empty overlay: Pixel Launcher predictions when readable, else apps used in the last
 * day (Usage Access), else this app's own record of launches from search, else the first installed apps.
 */
@Singleton
class NativeAppPredictionProvider @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val nexusLauncherBridge: NexusLauncherBridge,
    private val corpusIndexManager: dagger.Lazy<CorpusIndexManager>,
    @param:ApplicationScope private val appScope: CoroutineScope
) {
    companion object {
        private const val TAG = "NativeAppPredictionProvider"
        internal const val PREFS_NAME = "NATIVE_APP_LAUNCH_PREDICTIONS"
        private const val RECENT_WINDOW_MS = 24L * 60L * 60L * 1000L
        /** Stored launch weight halves every 14 days so apps unused for months fade smoothly. */
        internal const val LAUNCH_HALF_LIFE_MS = 14.0 * 24.0 * 60.0 * 60.0 * 1000.0
        /** Short-term recency bonus halves every 48 hours to favor recently opened apps. */
        internal const val RECENCY_HALF_LIFE_MS = 48.0 * 60.0 * 60.0 * 1000.0
        private const val FREQUENCY_WEIGHT = 10.0f
        private const val RECENCY_BONUS_MAX = 100.0
        private const val MAX_CONTEXT_BOOST = 0.35f
        private const val CONTEXT_MIN_LAUNCHES = 1.2f
        private const val CONTEXT_PRUNE_FLOOR = 0.05f
        private const val MAX_TRACKED_PACKAGES = 120

        internal fun decayedLaunchWeight(weight: Float, lastTimeMs: Long, nowMs: Long): Float {
            if (!weight.isFinite() || weight <= 0f) return 0f
            if (lastTimeMs <= 0L) return 0f
            val elapsedMs = (nowMs - lastTimeMs).coerceAtLeast(0L).toDouble()
            return (weight.toDouble() * 2.0.pow(-elapsedMs / LAUNCH_HALF_LIFE_MS)).toFloat()
        }

        internal fun scoreLocalLaunchHistory(weight: Float, lastTimeMs: Long, nowMs: Long): Float {
            if (!weight.isFinite() || weight <= 0f) return 0f
            if (lastTimeMs <= 0L) return weight.coerceAtMost(1f) * 0.01f
            val elapsedMs = (nowMs - lastTimeMs).coerceAtLeast(0L).toDouble()
            val decayedWeight = (weight.toDouble() * 2.0.pow(-elapsedMs / LAUNCH_HALF_LIFE_MS)).toFloat()
            val recencyBonus = (RECENCY_BONUS_MAX * 2.0.pow(-elapsedMs / RECENCY_HALF_LIFE_MS)).toFloat()
            return decayedWeight * FREQUENCY_WEIGHT + recencyBonus
        }

        /** Bounded contextual affinity multiplier (`0f..MAX_CONTEXT_BOOST`) from time-of-day, audio output, and charging. */
        internal fun contextBoost(
            timeWeight: Float,
            audioWeight: Float,
            chargingWeight: Float,
            ctx: ContextSignalProvider.DeviceContext
        ): Float {
            var boost = 0f
            if (timeWeight >= CONTEXT_MIN_LAUNCHES) {
                boost += ((timeWeight - CONTEXT_MIN_LAUNCHES) / 5.0f).coerceIn(0.05f, 0.18f)
            }
            if (ctx.audioConnected && audioWeight >= CONTEXT_MIN_LAUNCHES) {
                boost += ((audioWeight - CONTEXT_MIN_LAUNCHES) / 3.5f).coerceIn(0.10f, 0.22f)
            }
            if (ctx.charging && chargingWeight >= CONTEXT_MIN_LAUNCHES) {
                boost += ((chargingWeight - CONTEXT_MIN_LAUNCHES) / 5.0f).coerceIn(0.04f, 0.10f)
            }
            return boost.coerceAtMost(MAX_CONTEXT_BOOST)
        }
    }

    @VisibleForTesting
    internal var clock: () -> Long = System::currentTimeMillis

    @VisibleForTesting
    internal var contextProvider: () -> ContextSignalProvider.DeviceContext = {
        ContextSignalProvider.snapshot(context, clock())
    }

    private val prefs by lazy(LazyThreadSafetyMode.PUBLICATION) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }
    /** Serializes all preference mutations so launches never race with hidden-app purges or history clears. */
    private val mutationLock = Any()
    private val mutationDispatcher = Dispatchers.IO.limitedParallelism(1)
    @Volatile
    private var cachedTrackedCount: Int = -1

    suspend fun getPredictedApps(
        allApps: List<AppItem>? = null,
        hiddenApps: Set<String> = emptySet(),
        limit: Int = 8
    ): List<AppItem> = getPredictions(allApps, hiddenApps, limit).apps

    /** The suggested [apps]; only the first [likely] rest on something the user did, the others just fill the list. */
    data class Predictions(val apps: List<AppItem>, val likely: Int)

    suspend fun getPredictions(allApps: List<AppItem>?, hiddenApps: Set<String>, limit: Int): Predictions = withContext(Dispatchers.IO) {
        val targetCount = limit.coerceAtLeast(1)
        val sourceApps = allApps ?: SystemDataProvider.getAllApps(context)
        val selfPkg = context.packageName
        val myUser = android.os.Process.myUserHandle()
        val visibleApps = sourceApps.filter {
            it.profileType == ProfileType.PERSONAL &&
                !it.isPrivateProfile &&
                (it.userHandle == null || it.userHandle == myUser) &&
                it.packageName !in hiddenApps &&
                it.packageName != selfPkg
        }
        if (visibleApps.isEmpty()) return@withContext Predictions(emptyList(), 0)

        var cachedAppsMap: Map<String, AppItem>? = null
        fun appsByPackage(): Map<String, AppItem> = cachedAppsMap ?: HashMap<String, AppItem>(visibleApps.size).apply {
            for (app in visibleApps) {
                val existing = this[app.packageName]
                if (existing == null || (existing.profileType != ProfileType.PERSONAL && app.profileType == ProfileType.PERSONAL)) {
                    this[app.packageName] = app
                }
            }
        }.also { cachedAppsMap = it }

        val poolLimit = targetCount + 6
        val combined = ArrayList<AppItem>(poolLimit)
        val seen = HashSet<String>(poolLimit * 2)
        fun addIfRoom(app: AppItem): Boolean {
            if (seen.add(app.packageName)) {
                combined.add(app)
            }
            return combined.size >= poolLimit
        }

        val allPrefs = runCatching { prefs.all }.getOrDefault(emptyMap())
        val nowMs = clock()

        // 1. Query Pixel Launcher's native prediction provider (Nexus Launcher bridge)
        var filled = false
        try {
            val nexusPredictions = nexusLauncherBridge.getPredictedApps()
            if (nexusPredictions.isNotEmpty()) {
                val map = appsByPackage()
                for (prediction in nexusPredictions) {
                    val matched = map[prediction.packageName] ?: continue
                    if (addIfRoom(matched)) { filled = true; break }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.d(TAG, "Nexus launcher predictions not available: ${e.message}")
        }

        // 2. High-fidelity dynamic recents from the shared CorpusIndexManager UsageStats snapshot (last 24h)
        if (!filled) {
            try {
                val usage = corpusIndexManager.get().getAppUsageSnapshot()
                if (usage.isNotEmpty()) {
                    val cutoffMs = nowMs - RECENT_WINDOW_MS
                    val recentEntries = usage.entries
                        .filter { (pkg, stats) -> stats.lastUsedMs >= cutoffMs && pkg !in hiddenApps && pkg != selfPkg }
                        .sortedByDescending { it.value.lastUsedMs }
                    if (recentEntries.isNotEmpty()) {
                        val map = appsByPackage()
                        for (entry in recentEntries) {
                            val app = map[entry.key] ?: continue
                            if (addIfRoom(app)) { filled = true; break }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.d(TAG, "UsageStatsManager recents fallback: ${e.message}")
            }
        }

        // 3. Local persistent on-device launch history (covers all non-Pixel devices without usage access)
        if (!filled) {
            try {
                if (allPrefs.isNotEmpty()) {
                    val map = appsByPackage()
                    val seenPackages = HashSet<String>()
                    val scored = ArrayList<Pair<AppItem, Float>>()
                    for (key in allPrefs.keys) {
                        val pkg = when {
                            key.startsWith("weight_") -> key.removePrefix("weight_")
                            key.startsWith("count_") -> key.removePrefix("count_")
                            else -> continue
                        }
                        if (!seenPackages.add(pkg)) continue
                        val app = map[pkg] ?: continue
                        val storedWeight = (allPrefs["weight_$pkg"] as? Number)?.toFloat()
                            ?: (allPrefs["count_$pkg"] as? Number)?.toFloat()
                            ?: 0f
                        val lastTime = (allPrefs["time_$pkg"] as? Number)?.toLong() ?: 0L
                        val totalScore = scoreLocalLaunchHistory(storedWeight, lastTime, nowMs)
                        if (totalScore > 0f) {
                            scored.add(app to totalScore)
                        }
                    }
                    if (scored.isNotEmpty()) {
                        scored.sortByDescending { it.second }
                        for ((app, _) in scored) {
                            if (addIfRoom(app)) { filled = true; break }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.d(TAG, "Local launch history fallback error: ${e.message}")
            }
        }

        // Backstop: purge any hidden-app launch/context keys that arrived via settings or backup restore.
        if (hiddenApps.isNotEmpty() && allPrefs.isNotEmpty()) {
            val staleHidden = hiddenApps.filterTo(HashSet()) { pkg ->
                allPrefs.containsKey("weight_$pkg") || allPrefs.containsKey("count_$pkg") ||
                    allPrefs.containsKey("time_$pkg") || allPrefs.containsKey("ctx_a_$pkg") ||
                    allPrefs.containsKey("ctx_c_$pkg")
            }
            if (staleHidden.isNotEmpty()) purgePackages(staleHidden)
        }

        // Apply gentle, bounded on-device contextual affinity (time-of-day, headphones/BT audio, charging)
        // across the candidate pool before cutting to [targetCount] so relevant apps naturally surface.
        if (combined.size > 1 && allPrefs.isNotEmpty()) {
            val deviceCtx = runCatching { contextProvider() }.getOrNull()
            if (deviceCtx != null) {
                val timeKeyPrefix = "ctx_t${deviceCtx.timeBucket.ordinal}_"
                val ranked = ArrayList<Pair<AppItem, Float>>(combined.size)
                var anyBoost = false
                for (i in combined.indices) {
                    val app = combined[i]
                    val pkg = app.packageName
                    val lastTime = (allPrefs["time_$pkg"] as? Number)?.toLong() ?: 0L
                    val tW = decayedLaunchWeight((allPrefs["$timeKeyPrefix$pkg"] as? Number)?.toFloat() ?: 0f, lastTime, nowMs)
                    val aW = decayedLaunchWeight((allPrefs["ctx_a_$pkg"] as? Number)?.toFloat() ?: 0f, lastTime, nowMs)
                    val cW = decayedLaunchWeight((allPrefs["ctx_c_$pkg"] as? Number)?.toFloat() ?: 0f, lastTime, nowMs)
                    val boost = contextBoost(tW, aW, cW, deviceCtx)
                    if (boost > 0f) anyBoost = true
                    // Preserve strong base ordering while allowing contextual match to lift up to ~2 slots smoothly.
                    val baseRankScore = (combined.size - i).toFloat() / combined.size.toFloat()
                    ranked.add(app to (baseRankScore + boost))
                }
                if (anyBoost) {
                    ranked.sortByDescending { it.second }
                    combined.clear()
                    for (pair in ranked) combined.add(pair.first)
                }
            }
        }

        if (combined.size >= targetCount) return@withContext Predictions(combined.take(targetCount), targetCount)
        val likely = combined.size

        // 4. Fallback: remaining visible installed apps
        for (app in visibleApps) {
            if (seen.add(app.packageName)) {
                combined.add(app)
                if (combined.size >= targetCount) break
            }
        }
        Predictions(combined.take(targetCount), likely)
    }

    /** Removes all stored launch and context weights for [packages] (e.g. newly hidden apps). */
    fun purgePackages(packages: Set<String>) {
        if (packages.isEmpty()) return
        val run = {
            synchronized(mutationLock) {
                runCatching {
                    val keysToRemove = prefs.all.keys.filter { key ->
                        packages.any { pkg ->
                            key == "weight_$pkg" || key == "count_$pkg" || key == "time_$pkg" ||
                                key == "ctx_a_$pkg" || key == "ctx_c_$pkg" ||
                                (key.startsWith("ctx_t") && key.endsWith("_$pkg"))
                        }
                    }
                    if (keysToRemove.isNotEmpty()) {
                        prefs.edit { for (k in keysToRemove) remove(k) }
                        cachedTrackedCount = -1
                    }
                }
            }
        }
        if (isRobolectricTest || Looper.myLooper() != Looper.getMainLooper()) run()
        else appScope.launch(mutationDispatcher) { run() }
    }

    /** Clears all stored contextual launch weights (called when user clears search history). */
    fun clearContextSignals() {
        val run = {
            synchronized(mutationLock) {
                runCatching {
                    val ctxKeys = prefs.all.keys.filter { it.startsWith("ctx_") }
                    if (ctxKeys.isNotEmpty()) {
                        prefs.edit { for (k in ctxKeys) remove(k) }
                    }
                }
            }
        }
        if (isRobolectricTest || Looper.myLooper() != Looper.getMainLooper()) run()
        else appScope.launch(mutationDispatcher) { run() }
    }

    fun notifyAppLaunch(packageName: String) {
        if (isRobolectricTest || Looper.myLooper() != Looper.getMainLooper()) {
            recordAppLaunch(packageName)
        } else {
            appScope.launch(mutationDispatcher) {
                recordAppLaunch(packageName)
            }
        }
    }

    private fun recordAppLaunch(packageName: String) {
        synchronized(mutationLock) {
            try {
                val nowMs = clock()
                val lastTime = prefs.getLong("time_$packageName", 0L)
                val isNewPkg = !prefs.contains("weight_$packageName") && !prefs.contains("count_$packageName")
                val previousWeight = if (prefs.contains("weight_$packageName")) {
                    prefs.getFloat("weight_$packageName", 0f)
                } else {
                    prefs.getInt("count_$packageName", 0).toFloat()
                }
                val updatedWeight = decayedLaunchWeight(previousWeight, lastTime, nowMs) + 1f
                val deviceCtx = runCatching { contextProvider() }.getOrNull()
                val activeTimeBucket = deviceCtx?.timeBucket

                // Decay ALL 6 context buckets against [lastTime] before advancing time_$packageName
                // so inactive routines fade naturally instead of freezing permanently at their peak.
                val timeWeights = FloatArray(ContextSignalProvider.TimeBucket.entries.size) { idx ->
                    val key = "ctx_t${idx}_$packageName"
                    val existing = prefs.getFloat(key, 0f)
                    val decayed = if (existing > 0f) decayedLaunchWeight(existing, lastTime, nowMs) else 0f
                    if (activeTimeBucket?.ordinal == idx) decayed + 1f else decayed
                }
                val existingAudio = prefs.getFloat("ctx_a_$packageName", 0f)
                val decayedAudio = if (existingAudio > 0f) decayedLaunchWeight(existingAudio, lastTime, nowMs) else 0f
                val nextAudioW = if (deviceCtx?.audioConnected == true) decayedAudio + 1f else decayedAudio

                val existingCharge = prefs.getFloat("ctx_c_$packageName", 0f)
                val decayedCharge = if (existingCharge > 0f) decayedLaunchWeight(existingCharge, lastTime, nowMs) else 0f
                val nextChargeW = if (deviceCtx?.charging == true) decayedCharge + 1f else decayedCharge

                prefs.edit {
                    putFloat("weight_$packageName", updatedWeight)
                    putInt("count_$packageName", round(updatedWeight).toInt().coerceAtLeast(1))
                    putLong("time_$packageName", nowMs)
                    for (idx in timeWeights.indices) {
                        val key = "ctx_t${idx}_$packageName"
                        val w = timeWeights[idx]
                        if (w >= CONTEXT_PRUNE_FLOOR) putFloat(key, w) else if (prefs.contains(key)) remove(key)
                    }
                    if (nextAudioW >= CONTEXT_PRUNE_FLOOR) putFloat("ctx_a_$packageName", nextAudioW)
                    else if (prefs.contains("ctx_a_$packageName")) remove("ctx_a_$packageName")
                    if (nextChargeW >= CONTEXT_PRUNE_FLOOR) putFloat("ctx_c_$packageName", nextChargeW)
                    else if (prefs.contains("ctx_c_$packageName")) remove("ctx_c_$packageName")
                }
                if (isNewPkg && cachedTrackedCount >= 0) cachedTrackedCount++
                pruneTrackedPackagesIfNeeded(nowMs)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to record local app launch prediction", e)
            }
        }
    }

    private fun pruneTrackedPackagesIfNeeded(nowMs: Long) {
        if (cachedTrackedCount in 0..MAX_TRACKED_PACKAGES) return
        val all = prefs.all
        val pkgs = HashSet<String>()
        for (k in all.keys) {
            when {
                k.startsWith("weight_") -> pkgs.add(k.removePrefix("weight_"))
                k.startsWith("count_") -> pkgs.add(k.removePrefix("count_"))
            }
        }
        if (pkgs.size <= MAX_TRACKED_PACKAGES) {
            cachedTrackedCount = pkgs.size
            return
        }
        val pkgScores = ArrayList<Pair<String, Float>>(pkgs.size)
        for (pkg in pkgs) {
            val w = (all["weight_$pkg"] as? Number)?.toFloat()
                ?: (all["count_$pkg"] as? Number)?.toFloat()
                ?: 0f
            val t = (all["time_$pkg"] as? Number)?.toLong() ?: 0L
            pkgScores.add(pkg to decayedLaunchWeight(w, t, nowMs))
        }
        pkgScores.sortBy { it.second }
        val toDrop = pkgScores.take(pkgScores.size - MAX_TRACKED_PACKAGES).mapTo(HashSet()) { it.first }
        prefs.edit {
            for (pkg in toDrop) {
                remove("weight_$pkg")
                remove("count_$pkg")
                remove("time_$pkg")
                remove("ctx_a_$pkg")
                remove("ctx_c_$pkg")
                for (b in ContextSignalProvider.TimeBucket.entries) {
                    remove("ctx_t${b.ordinal}_$pkg")
                }
            }
        }
        cachedTrackedCount = MAX_TRACKED_PACKAGES
    }
}
