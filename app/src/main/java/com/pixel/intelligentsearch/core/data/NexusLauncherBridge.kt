package com.pixel.intelligentsearch.core.data

import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Singleton
import javax.inject.Inject
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.util.Log
import androidx.core.net.toUri

data class NexusPredictionApp(
    val packageName: String,
    val className: String,
    val displayName: String
)

/** Reads app predictions published by Pixel Launcher (when installed and permitted). */
@Singleton
class NexusLauncherBridge @Inject constructor(@param:ApplicationContext private val context: Context) {

    companion object {
        private const val TAG = "NexusLauncherBridge"
        private const val LAUNCHER_PKG = "com.google.android.apps.nexuslauncher"
        private val PREDICTION_URI: Uri = "content://com.google.android.apps.nexuslauncher.prediction/predictions".toUri()
    }

    @Volatile
    private var cachedInstalled: Boolean? = null

    @Volatile
    private var predictionAccessDenied: Boolean = false

    fun invalidateCache() {
        cachedInstalled = null
    }

    fun isNexusLauncherInstalled(): Boolean {
        cachedInstalled?.let { return it }
        val installed = try {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(LAUNCHER_PKG, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(LAUNCHER_PKG, 0)
            }
            true
        } catch (e: PackageManager.NameNotFoundException) {
            false
        }
        cachedInstalled = installed
        return installed
    }

    fun getPredictedApps(): List<NexusPredictionApp> {
        if (predictionAccessDenied || !isNexusLauncherInstalled()) return emptyList()

        val list = mutableListOf<NexusPredictionApp>()
        try {
            val cursor = context.contentResolver.query(PREDICTION_URI, null, null, null, null)
            cursor?.use { c ->
                val pkgIndex = c.getColumnIndex("package")
                val classIndex = c.getColumnIndex("class")
                val titleIndex = c.getColumnIndex("title")

                while (c.moveToNext()) {
                    val pkg = (if (pkgIndex >= 0) c.getString(pkgIndex) else null) ?: continue
                    val cls = (if (classIndex >= 0) c.getString(classIndex) else null) ?: ""
                    val title = (if (titleIndex >= 0) c.getString(titleIndex) else null) ?: pkg

                    list.add(NexusPredictionApp(packageName = pkg, className = cls, displayName = title))
                }
            }
        } catch (e: SecurityException) {
            predictionAccessDenied = true
            Log.w(TAG, "Nexus launcher prediction query denied; disabling for process lifetime: ${e.message}")
        } catch (e: Exception) {
            Log.w(TAG, "Nexus launcher prediction query fallback: ${e.message}")
        }
        return list
    }
}
