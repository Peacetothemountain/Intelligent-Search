package com.pixel.intelligentsearch.core.system

import android.content.Context
import android.os.Build
import android.os.Looper
import android.util.Log
import androidx.core.content.edit
import com.pixel.intelligentsearch.core.data.AppItem
import com.pixel.intelligentsearch.core.data.NexusLauncherBridge
import com.pixel.intelligentsearch.core.data.SystemDataProvider
import com.pixel.intelligentsearch.di.ApplicationScope
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Suggested apps for the empty overlay: Pixel Launcher predictions when readable, else apps used in the last
 * day (Usage Access), else this app's own record of launches from search, else the first installed apps.
 */
@Singleton
class NativeAppPredictionProvider @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val nexusLauncherBridge: NexusLauncherBridge,
    @param:ApplicationScope private val appScope: CoroutineScope
) {
    companion object {
        private const val TAG = "NativeAppPredictionProvider"
        private const val PREFS_NAME = "NATIVE_APP_LAUNCH_PREDICTIONS"
    }

    private val prefs by lazy(LazyThreadSafetyMode.PUBLICATION) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    suspend fun getPredictedApps(): List<AppItem> = withContext(Dispatchers.IO) {
        val allApps = SystemDataProvider.getAllApps(context).filter { !it.isPrivateProfile }
        var cachedAppsMap: Map<String, AppItem>? = null

        // 1. Query Pixel Launcher's native prediction provider (Nexus Launcher bridge)
        try {
            val nexusPredictions = nexusLauncherBridge.getPredictedApps()
            if (nexusPredictions.isNotEmpty()) {
                val allAppsMap = cachedAppsMap ?: allApps.associateBy { it.packageName }.also { cachedAppsMap = it }
                val matched = nexusPredictions.mapNotNull { allAppsMap[it.packageName] }
                if (matched.isNotEmpty()) {
                    return@withContext matched.take(8)
                }
            }
        } catch (e: Throwable) {
            Log.d(TAG, "Nexus launcher predictions not available: ${e.message}")
        }

        // 2. High-fidelity dynamic recents from UsageStatsManager
        try {
            val recents = SystemDataProvider.getRecentApps(context, fallbackToAll = false)
                .filter { !it.isPrivateProfile }
            if (recents.isNotEmpty()) {
                return@withContext recents.take(8)
            }
        } catch (e: Throwable) {
            Log.d(TAG, "UsageStatsManager recents fallback: ${e.message}")
        }

        // 3. Local persistent on-device launch history (covers all non-Pixel devices without usage access)
        try {
            val allPrefs = prefs.all
            if (allPrefs.isNotEmpty()) {
                val nowMs = System.currentTimeMillis()
                val scored = ArrayList<Pair<AppItem, Float>>()
                for ((key, value) in allPrefs.entries) {
                    if (!key.startsWith("count_")) continue
                    val pkg = key.removePrefix("count_")
                    val allAppsMap = cachedAppsMap ?: allApps.associateBy { it.packageName }.also { cachedAppsMap = it }
                    val app = allAppsMap[pkg] ?: continue
                    val count = (value as? Number)?.toInt() ?: 0
                    val lastTime = (allPrefs["time_$pkg"] as? Number)?.toLong() ?: 0L
                    val recencyHours = (nowMs - lastTime).coerceAtLeast(0L) / (1000L * 60L * 60L)
                    val recencyScore = 100f / (recencyHours + 1f)
                    val totalScore = count * 10f + recencyScore
                    scored.add(app to totalScore)
                }
                if (scored.isNotEmpty()) {
                    scored.sortByDescending { it.second }
                    val combined = ArrayList<AppItem>(8)
                    val seen = HashSet<String>(16)
                    for ((app, _) in scored) {
                        if (seen.add(app.packageName)) {
                            combined.add(app)
                            if (combined.size == 8) break
                        }
                    }
                    if (combined.size < 8) {
                        for (app in allApps) {
                            if (seen.add(app.packageName)) {
                                combined.add(app)
                                if (combined.size == 8) break
                            }
                        }
                    }
                    return@withContext combined
                }
            }
        } catch (e: Throwable) {
            Log.d(TAG, "Local launch history fallback error: ${e.message}")
        }

        // 4. Fallback: all installed apps
        allApps.take(8)
    }

    fun notifyAppLaunch(packageName: String) {
        if (Build.FINGERPRINT == "robolectric" || Looper.myLooper() != Looper.getMainLooper()) {
            recordAppLaunch(packageName)
        } else {
            appScope.launch(Dispatchers.IO) {
                recordAppLaunch(packageName)
            }
        }
    }

    private fun recordAppLaunch(packageName: String) {
        try {
            val currentCount = prefs.getInt("count_$packageName", 0)
            prefs.edit {
                putInt("count_$packageName", currentCount + 1)
                putLong("time_$packageName", System.currentTimeMillis())
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to record local app launch prediction", e)
        }
    }
}
