package com.pixel.intelligentsearch.core.ui

import android.content.ComponentName
import android.content.Context
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Process
import android.os.UserHandle
import androidx.compose.foundation.Image
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.scale
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.get
import com.pixel.intelligentsearch.core.util.IconPackManager
import com.pixel.intelligentsearch.core.util.MaterialOutlineManager
import com.pixel.intelligentsearch.di.appEntryPoint
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toDrawable

/** Largest icon edge kept in memory; icons are shown far smaller than this. */
private const val MAX_ICON_PX = 192

/** Rasterizes an icon to at most [MAX_ICON_PX] per side, including bitmap icons from icon packs. */
private fun drawableToBitmap(drawable: Drawable): Bitmap {
    if (drawable is BitmapDrawable) {
        val bitmap = drawable.bitmap
        if (bitmap != null) {
            val largest = maxOf(bitmap.width, bitmap.height)
            if (largest <= MAX_ICON_PX) return bitmap
            val ratio = MAX_ICON_PX.toFloat() / largest
            return bitmap.scale((bitmap.width * ratio).toInt().coerceAtLeast(1), (bitmap.height * ratio).toInt().coerceAtLeast(1))
        }
    }
    val rawW = if (drawable.intrinsicWidth > 0) drawable.intrinsicWidth else 100
    val rawH = if (drawable.intrinsicHeight > 0) drawable.intrinsicHeight else 100
    val largest = maxOf(rawW, rawH)
    val (width, height) = if (largest <= MAX_ICON_PX) {
        rawW to rawH
    } else {
        val ratio = MAX_ICON_PX.toFloat() / largest
        (rawW * ratio).toInt().coerceAtLeast(1) to (rawH * ratio).toInt().coerceAtLeast(1)
    }
    val bitmap = createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    drawable.setBounds(0, 0, canvas.width, canvas.height)
    drawable.draw(canvas)
    return bitmap
}

/**
 * [icon] as one bitmap of at most [MAX_ICON_PX] per side, the size themed icons are kept at, for an app list that is
 * held while the process lives. A loaded adaptive icon keeps every layer decoded at full size (about 640 KB an app on
 * a 480 dpi screen) even in a process that never shows a screen; this keeps about 150 KB.
 */
fun compactAppIcon(icon: Drawable, resources: android.content.res.Resources): Drawable =
    runCatching { drawableToBitmap(icon).toDrawable(resources) }.getOrDefault(icon)

/** An app icon ready to draw; monochrome icons are tinted to the theme. */
@Immutable
data class AppIconResult(val bitmap: ImageBitmap, val isMonochrome: Boolean)

private const val PROFILE_ICON_PREFIX = "profile_badged"

private val themedIconCache = memoryLruCache<String, AppIconResult>(heapDivisor = 16) { it.bitmap.asAndroidBitmap().allocationByteCount }
private val cachedIconPacks = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
private val cachedProfileIconKeys = java.util.concurrent.ConcurrentHashMap<String, MutableSet<String>>()
@Volatile
private var cachedActivePack: String? = null

fun clearThemedIconCache() {
    cachedActivePack = null
    cachedIconPacks.clear()
    cachedProfileIconKeys.clear()
    themedIconCache.evictAll()
}

/**
 * Forgets [packageName]'s cached icon under every icon pack, so an app that was updated, reinstalled or came back
 * is drawn with its current icon. When [packageName] is an icon pack that drew cached icons, all of those (and its
 * parsed appfilter) go instead.
 */
fun evictThemedAppIcon(packageName: String) {
    IconPackManager.evictPack(packageName)
    if (themedIconCache.size() == 0) return
    if (packageName in cachedIconPacks) {
        IconPackManager.clearCache()
        clearThemedIconCache()
        return
    }
    for (pack in cachedIconPacks) {
        themedIconCache.remove("$pack:$packageName")
    }
    cachedProfileIconKeys.remove(packageName)?.forEach { themedIconCache.remove(it) }
}

private fun putThemedIcon(activePack: String, cacheKey: String, result: AppIconResult) {
    cachedIconPacks.add(activePack)
    themedIconCache.put(cacheKey, result)
}

fun peekThemedAppIcon(packageName: String, activePackOverride: String? = null): AppIconResult? {
    val activePack = activePackOverride ?: cachedActivePack ?: "system_default"
    return themedIconCache.get("$activePack:$packageName")
}

private fun profileBadgedCacheKey(
    packageName: String,
    activityName: String?,
    userHandle: UserHandle?,
    otherProfile: Boolean = false
): String = "$PROFILE_ICON_PREFIX:$packageName:${activityName.orEmpty()}:${userHandle?.hashCode() ?: if (otherProfile) "other" else "me"}"

internal fun peekProfileBadgedIcon(
    packageName: String,
    activityName: String? = null,
    userHandle: UserHandle? = null,
    otherProfile: Boolean = false
): AppIconResult? = themedIconCache.get(profileBadgedCacheKey(packageName, activityName, userHandle, otherProfile))

/**
 * Loads and caches the badged icon for a profile app (Personal, Work, Private Space, Clone) on demand into
 * [themedIconCache], falling back to direct LauncherApps/PackageManager lookups when Hilt is unavailable.
 */
fun getProfileBadgedIcon(
    context: Context,
    packageName: String,
    activityName: String? = null,
    userHandle: UserHandle? = null,
    otherProfile: Boolean = false
): AppIconResult? {
    val cacheKey = profileBadgedCacheKey(packageName, activityName, userHandle, otherProfile)
    themedIconCache.get(cacheKey)?.let { return it }
    return try {
        val appContext = context.applicationContext ?: context
        val manager = runCatching { appContext.appEntryPoint.multiProfileManager() }.getOrNull()
        val drawable = if (manager != null) {
            when {
                userHandle != null -> manager.loadActivityBadgedIcon(packageName, activityName, userHandle)
                otherProfile -> manager.loadOtherProfileBadgedIcon(packageName, activityName)
                else -> manager.loadActivityBadgedIcon(packageName, activityName, Process.myUserHandle())
            }
        } else {
            loadBadgedIconFallback(appContext, packageName, activityName, userHandle)
        } ?: return null
        val res = AppIconResult(drawableToBitmap(drawable).asImageBitmap(), isMonochrome = false)
        cachedProfileIconKeys
            .computeIfAbsent(packageName) { java.util.concurrent.ConcurrentHashMap.newKeySet() }
            .add(cacheKey)
        themedIconCache.put(cacheKey, res)
        res
    } catch (_: Exception) {
        null
    }
}

private fun loadBadgedIconFallback(
    appContext: Context,
    packageName: String,
    activityName: String?,
    userHandle: UserHandle?
): Drawable? {
    val me = Process.myUserHandle()
    val targetUser = userHandle ?: me
    val la = appContext.getSystemService(Context.LAUNCHER_APPS_SERVICE) as? LauncherApps
    val raw: Drawable? = if (la != null) {
        val activities = runCatching { la.getActivityList(packageName, targetUser) }.getOrNull().orEmpty()
        val matched = if (activityName != null) {
            activities.firstOrNull { it.componentName.className == activityName } ?: activities.firstOrNull()
        } else {
            activities.firstOrNull()
        }
        if (matched != null) {
            com.pixel.intelligentsearch.App.markExternalAppResourcesLoaded()
            runCatching { matched.getBadgedIcon(0) }.getOrNull()
                ?: runCatching { matched.getIcon(0) }.getOrNull()
        } else null
    } else null

    val resolved = raw ?: run {
        val pm = appContext.packageManager
        com.pixel.intelligentsearch.App.markExternalAppResourcesLoaded()
        val base: Drawable? = (if (activityName != null && targetUser == me) {
            runCatching { pm.getActivityIcon(ComponentName(packageName, activityName)) }.getOrNull()
        } else null)
            ?: runCatching { pm.getApplicationIcon(packageName) }.getOrNull()
            ?: runCatching { pm.defaultActivityIcon }.getOrNull()
        if (base != null && targetUser != me) {
            runCatching { pm.getUserBadgedIcon(base, targetUser) }.getOrDefault(base)
        } else {
            base
        }
    }
    return resolved?.let { compactAppIcon(it, appContext.resources) }
}

/** The themed icon for [packageName]: icon pack, then monochrome, then Material outline, then the app icon. */
fun getThemedAppIcon(
    context: Context,
    packageName: String,
    activePackOverride: String? = null,
    appLabel: String? = null
): AppIconResult? {
    try {
        val activePack = activePackOverride ?: cachedActivePack ?: run {
            context.getSharedPreferences(SettingsManager.PREFS_NAME, Context.MODE_PRIVATE)[SettingsManager.ACTIVE_ICON_PACK]
                .also { cachedActivePack = it }
        }
        val cacheKey = "$activePack:$packageName"
        val cached = themedIconCache.get(cacheKey)
        if (cached != null) {
            return cached
        }

        if (activePack != "system_default") {
            val packDrawable = IconPackManager.getIconForPackage(context, activePack, packageName)
            if (packDrawable != null) {
                val res = AppIconResult(drawableToBitmap(packDrawable).asImageBitmap(), isMonochrome = false)
                putThemedIcon(activePack, cacheKey, res)
                return res
            }
        }

        val pm = context.packageManager
        com.pixel.intelligentsearch.App.markExternalAppResourcesLoaded()
        val icon = pm.getApplicationIcon(packageName)
        
        if (icon is AdaptiveIconDrawable) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val monochrome = icon.monochrome
                if (monochrome != null) {
                    // An app that declared its full-color picture as its monochrome layer gets the logo cut out of it
                    // from the same rendered pixel buffer; tinted as it is, it would be a blank plate.
                    val bitmap = MaterialOutlineManager.resolveMonochromeLayer(monochrome, MAX_ICON_PX)
                    if (bitmap != null) {
                        val res = AppIconResult(bitmap.asImageBitmap(), isMonochrome = true)
                        putThemedIcon(activePack, cacheKey, res)
                        return res
                    }
                }
            }
        }

        if (activePack == "system_default") {
            val resolvedLabel = appLabel ?: try {
                val info = pm.getApplicationInfo(packageName, 0)
                pm.getApplicationLabel(info).toString()
            } catch (_: Exception) { null }

            val outlineBitmap = MaterialOutlineManager.getMaterialOutlineIcon(
                context, packageName, resolvedLabel, icon
            )
            if (outlineBitmap != null) {
                val res = AppIconResult(outlineBitmap.asImageBitmap(), isMonochrome = true)
                putThemedIcon(activePack, cacheKey, res)
                return res
            }
        }

        val res = AppIconResult(drawableToBitmap(icon).asImageBitmap(), isMonochrome = false)
        putThemedIcon(activePack, cacheKey, res)
        return res
    } catch (e: Exception) {
        return null
    }
}

fun getAppName(context: Context, packageName: String): String {
    return try {
        val pm = context.packageManager
        val info = pm.getApplicationInfo(packageName, 0)
        pm.getApplicationLabel(info).toString()
    } catch (e: Exception) {
        "App"
    }
}

/**
 * What an app's icon slot draws: the [themed] icon once it has loaded (an icon pack's, the app's monochrome icon or a
 * Material outline), else [fallback], the app's own icon rasterised at the size shown, while it loads or for another
 * profile's (badged) copy.
 */
@Immutable
data class AppIcon(val themed: AppIconResult?, val fallback: ImageBitmap?)

/**
 * [packageName]'s icon as every result draws it: from memory at once when it is there, else read off the main thread.
 * [iconPack] is the Custom Icons choice (null: the one last read), and keys the icon, so changing packs redraws it.
 * Another profile's copy ([otherProfile]) keeps its own badged icon (using [fallback] when supplied, or loading lazily
 * into the bounded cache via [getProfileBadgedIcon]): themed icons are looked up by package, i.e. the personal app.
 * [fallback] is rasterised at [sizePx] only while there is no loaded icon.
 */
@Composable
fun rememberAppIcon(
    packageName: String,
    iconPack: String?,
    otherProfile: Boolean = false,
    fallback: Drawable? = null,
    sizePx: Int = 0,
    appLabel: String? = null,
    userHandle: UserHandle? = null,
    activityName: String? = null
): AppIcon {
    val context = LocalContext.current
    val hasFallback = fallback != null
    val themed = remember(packageName, iconPack, otherProfile, userHandle, activityName, hasFallback) {
        mutableStateOf(
            when {
                !otherProfile -> peekThemedAppIcon(packageName, iconPack)
                !hasFallback -> peekProfileBadgedIcon(packageName, activityName, userHandle, otherProfile = true)
                else -> null
            }
        )
    }
    LaunchedEffect(packageName, iconPack, otherProfile, userHandle, activityName, hasFallback) {
        if (themed.value == null) {
            if (!otherProfile) {
                themed.value = withContext(Dispatchers.IO) {
                    getThemedAppIcon(
                        context.applicationContext,
                        packageName,
                        activePackOverride = iconPack,
                        appLabel = appLabel
                    )
                }
            } else if (!hasFallback) {
                themed.value = withContext(Dispatchers.IO) {
                    getProfileBadgedIcon(
                        context.applicationContext,
                        packageName,
                        activityName = activityName,
                        userHandle = userHandle,
                        otherProfile = true
                    )
                }
            }
        }
    }
    val loaded = themed.value
    // Rasterised only while the themed icon loads, at the size shown, and on the main thread so a cold cache never
    // leaves the slot blank for a frame. Reuse already-compacted BitmapDrawables directly without a Canvas copy.
    val fallbackBitmap = if (loaded == null && fallback != null && sizePx > 0) {
        remember(packageName, fallback, sizePx) {
            runCatching {
                val existing = (fallback as? BitmapDrawable)?.bitmap
                if (existing != null && !existing.isRecycled && maxOf(existing.width, existing.height) <= MAX_ICON_PX) {
                    existing.asImageBitmap()
                } else {
                    fallback.toBitmap(sizePx, sizePx).asImageBitmap()
                }
            }.getOrNull()
        }
    } else null
    return AppIcon(loaded, fallbackBitmap)
}

/**
 * Draws [icon] in [modifier]'s bounds: the themed icon (a monochrome one in [tint], as on the home screen), else the
 * app's own icon, else [placeholder].
 */
@Composable
fun AppIconImage(
    icon: AppIcon,
    modifier: Modifier,
    contentDescription: String? = null,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    placeholder: @Composable () -> Unit = {}
) {
    val themed = icon.themed
    val fallback = icon.fallback
    val colorFilter = remember(tint, themed?.isMonochrome) {
        if (themed?.isMonochrome == true) ColorFilter.tint(tint) else null
    }
    when {
        themed != null -> Image(
            bitmap = themed.bitmap,
            contentDescription = contentDescription,
            modifier = modifier,
            colorFilter = colorFilter
        )
        fallback != null -> Image(bitmap = fallback, contentDescription = contentDescription, modifier = modifier)
        else -> placeholder()
    }
}
