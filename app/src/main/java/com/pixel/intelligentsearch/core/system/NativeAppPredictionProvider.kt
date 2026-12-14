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
    }

    @VisibleForTesting
    internal var clock: () -> Long = System::currentTimeMillis

    private val prefs by lazy(LazyThreadSafetyMode.PUBLICATION) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    suspend fun getPredictedApps(
        allApps: List<AppItem>? = null,
        hiddenApps: Set<String> = emptySet(),
        limit: Int = 8
    ): List<AppItem> = withContext(Dispatchers.IO) {
        val targetCount = limit.coerceAtLeast(1)
        val sourceApps = allApps ?: SystemDataProvider.getAllApps(context)
        val selfPkg = context.packageName
        val visibleApps = sourceApps.filter {
            !it.isPrivateProfile &&
                it.profileType != ProfileType.PRIVATE &&
                it.packageName !in hiddenApps &&
                it.packageName != selfPkg
        }
        if (visibleApps.isEmpty()) return@withContext emptyList()

        var cachedAppsMap: Map<String, AppItem>? = null
        fun appsByPackage(): Map<String, AppItem> = cachedAppsMap ?: HashMap<String, AppItem>(visibleApps.size).apply {
            for (app in visibleApps) {
                val existing = this[app.packageName]
                if (existing == null || (existing.profileType != ProfileType.PERSONAL && app.profileType == ProfileType.PERSONAL)) {
                    this[app.packageName] = app
                }
            }
        }.also { cachedAppsMap = it }

        val combined = ArrayList<AppItem>(targetCount)
        val seen = HashSet<String>(targetCount * 2)
        fun addIfRoom(app: AppItem): Boolean {
            if (seen.add(app.packageName)) {
                combined.add(app)
            }
            return combined.size >= targetCount
        }

        // 1. Query Pixel Launcher's native prediction provider (Nexus Launcher bridge)
        try {
            val nexusPredictions = nexusLauncherBridge.getPredictedApps()
            if (nexusPredictions.isNotEmpty()) {
                val map = appsByPackage()
                for (prediction in nexusPredictions) {
                    val matched = map[prediction.packageName] ?: continue
                    if (addIfRoom(matched)) return@withContext combined
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.d(TAG, "Nexus launcher predictions not available: ${e.message}")
        }

        // 2. High-fidelity dynamic recents from the shared CorpusIndexManager UsageStats snapshot (last 24h)
        try {
            val usage = corpusIndexManager.get().getAppUsageSnapshot()
            if (usage.isNotEmpty()) {
                val cutoffMs = clock() - RECENT_WINDOW_MS
                val recentEntries = usage.entries
                    .filter { (pkg, stats) -> stats.lastUsedMs >= cutoffMs && pkg !in hiddenApps && pkg != selfPkg }
                    .sortedByDescending { it.value.lastUsedMs }
                if (recentEntries.isNotEmpty()) {
                    val map = appsByPackage()
                    for (entry in recentEntries) {
                        val app = map[entry.key] ?: continue
                        if (addIfRoom(app)) return@withContext combined
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.d(TAG, "UsageStatsManager recents fallback: ${e.message}")
        }

        // 3. Local persistent on-device launch history (covers all non-Pixel devices without usage access)
        try {
            val allPrefs = prefs.all
            if (allPrefs.isNotEmpty()) {
                val nowMs = clock()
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
                        if (addIfRoom(app)) return@withContext combined
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.d(TAG, "Local launch history fallback error: ${e.message}")
        }

        // 4. Fallback: remaining visible installed apps
        for (app in visibleApps) {
            if (addIfRoom(app)) break
        }
        combined
    }

    fun notifyAppLaunch(packageName: String) {
        if (isRobolectricTest || Looper.myLooper() != Looper.getMainLooper()) {
            recordAppLaunch(packageName)
        } else {
            appScope.launch(Dispatchers.IO) {
                recordAppLaunch(packageName)
            }
        }
    }

    private fun recordAppLaunch(packageName: String) {
        try {
            val nowMs = clock()
            val lastTime = prefs.getLong("time_$packageName", 0L)
            val previousWeight = if (prefs.contains("weight_$packageName")) {
                prefs.getFloat("weight_$packageName", 0f)
            } else {
                prefs.getInt("count_$packageName", 0).toFloat()
            }
            val updatedWeight = decayedLaunchWeight(previousWeight, lastTime, nowMs) + 1f
            prefs.edit {
                putFloat("weight_$packageName", updatedWeight)
                putInt("count_$packageName", round(updatedWeight).toInt().coerceAtLeast(1))
                putLong("time_$packageName", nowMs)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to record local app launch prediction", e)
        }
    }
}
