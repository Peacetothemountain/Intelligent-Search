package com.pixel.intelligentsearch.core.util

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.drawable.Drawable
import androidx.core.content.res.ResourcesCompat
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.FileNotFoundException
import java.io.InputStream
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

data class IconPackInfo(
    val packageName: String,
    val label: String,
    val icon: Drawable?
)

object IconPackManager {

    private data class PackResources(val resources: Resources, val theme: Resources.Theme?)

    // Drawables aren't cached here: AppIconLoader caches the downscaled bitmap, which is far smaller.
    private val cacheGeneration = AtomicLong(0L)
    private val appFilterMapCache = ConcurrentHashMap<String, Map<String, String>>()
    private val packParseLocks = ConcurrentHashMap<String, Any>()
    private val packResourcesCache = ConcurrentHashMap<String, PackResources>()
    /** Per-pack cache of targetPackage -> drawable resId (including 0 for misses) to avoid repeat AssetManager lookups. */
    private val resolvedResIdCache = ConcurrentHashMap<String, ConcurrentHashMap<String, Int>>()

    private val GENERIC_TOKENS = setOf("android", "app", "mobile", "mainactivity")

    private val ICON_PACK_ACTIONS = listOf(
        "com.novalauncher.THEME",
        "org.adw.launcher.THEMES",
        "com.gau.go.launcherex.theme",
        "com.solo.launcher.free.THEME",
        "com.dlto.atom.launcher.THEME",
        "com.teslacoilsw.launcher.THEME",
        "com.anddoes.launcher.THEME"
    )

    private val ICON_PACK_CATEGORIES = listOf(
        "com.novalauncher.THEME",
        "com.anddoes.launcher.THEME",
        "com.teslacoilsw.launcher.THEME",
        "com.gau.go.launcherex.theme"
    )

    fun getInstalledIconPacks(context: Context): List<IconPackInfo> {
        val pm = context.packageManager
        val iconPacksMap = mutableMapOf<String, IconPackInfo>()

        // 1. Query by actions
        for (action in ICON_PACK_ACTIONS) {
            val intent = Intent(action)
            val resolveInfos = pm.queryIntentActivities(intent, 0)
            for (ri in resolveInfos) {
                val pkgName = ri.activityInfo.packageName
                if (!iconPacksMap.containsKey(pkgName) && pkgName != context.packageName) {
                    com.pixel.intelligentsearch.App.markExternalAppResourcesLoaded()
                    val label = ri.loadLabel(pm).toString()
                    val icon = ri.loadIcon(pm)
                    iconPacksMap[pkgName] = IconPackInfo(pkgName, label, icon)
                }
            }
        }

        // 2. Query by categories
        for (cat in ICON_PACK_CATEGORIES) {
            val intent = Intent(Intent.ACTION_MAIN).apply { addCategory(cat) }
            val resolveInfos = pm.queryIntentActivities(intent, 0)
            for (ri in resolveInfos) {
                val pkgName = ri.activityInfo.packageName
                if (!iconPacksMap.containsKey(pkgName) && pkgName != context.packageName) {
                    com.pixel.intelligentsearch.App.markExternalAppResourcesLoaded()
                    val label = ri.loadLabel(pm).toString()
                    val icon = ri.loadIcon(pm)
                    iconPacksMap[pkgName] = IconPackInfo(pkgName, label, icon)
                }
            }
        }

        return iconPacksMap.values.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })
    }

    private fun getPackResources(context: Context, iconPackPackage: String): PackResources? {
        packResourcesCache[iconPackPackage]?.let { return it }
        val generation = cacheGeneration.get()
        val appContext = context.applicationContext ?: context
        val res = runCatching { appContext.packageManager.getResourcesForApplication(iconPackPackage) }.getOrNull() ?: return null
        com.pixel.intelligentsearch.App.markExternalAppResourcesLoaded()
        val theme = runCatching {
            appContext.createPackageContext(iconPackPackage, Context.CONTEXT_IGNORE_SECURITY).theme
        }.getOrNull()
        val loaded = PackResources(res, theme)
        if (cacheGeneration.get() != generation) return loaded
        return packResourcesCache.putIfAbsent(iconPackPackage, loaded) ?: loaded
    }

    fun getIconForPackage(context: Context, iconPackPackage: String?, targetPackage: String): Drawable? {
        if (iconPackPackage.isNullOrEmpty() || iconPackPackage == "system_default") {
            return null
        }

        try {
            val generation = cacheGeneration.get()
            val packRes = getPackResources(context, iconPackPackage) ?: return null
            val iconPackRes = packRes.resources

            val cachedResId = resolvedResIdCache[iconPackPackage]?.get(targetPackage)
            val resId = if (cachedResId != null) {
                cachedResId
            } else {
                val appFilter = getOrParseAppFilter(iconPackPackage, iconPackRes)
                val resolved = resolveDrawableResId(context.packageManager, iconPackPackage, iconPackRes, appFilter, targetPackage)
                if (cacheGeneration.get() == generation) {
                    resolvedResIdCache.computeIfAbsent(iconPackPackage) { ConcurrentHashMap() }[targetPackage] = resolved
                }
                resolved
            }

            if (resId != 0) {
                val drawable = ResourcesCompat.getDrawable(iconPackRes, resId, packRes.theme)
                if (drawable != null) return drawable
            }
        } catch (e: Exception) {
            android.util.Log.w("IntelligentSearch", "Unexpected error", e)
        }

        return null
    }

    private fun getOrParseAppFilter(iconPackPackage: String, iconPackRes: Resources): Map<String, String> {
        appFilterMapCache[iconPackPackage]?.let { return it }
        val lock = packParseLocks.computeIfAbsent(iconPackPackage) { Any() }
        return synchronized(lock) {
            appFilterMapCache[iconPackPackage] ?: run {
                val generation = cacheGeneration.get()
                val parsed = parseAppFilter(iconPackPackage, iconPackRes)
                if (parsed != null) {
                    if (cacheGeneration.get() == generation) {
                        appFilterMapCache[iconPackPackage] = parsed
                    }
                    parsed
                } else {
                    emptyMap()
                }
            }
        }
    }

    // Third-party icon pack APKs expose drawables dynamically by name rather than compile-time R ids.
    @SuppressLint("DiscouragedApi")
    private fun resolveDrawableResId(
        pm: PackageManager,
        iconPackPackage: String,
        iconPackRes: Resources,
        appFilter: Map<String, String>,
        targetPackage: String
    ): Int {
        var drawableName: String? = null

        // 1. Check exact component info match (ComponentInfo{pkg/activity})
        val launchIntent = pm.getLaunchIntentForPackage(targetPackage)
        val mainActivity = launchIntent?.component?.className
        if (mainActivity != null) {
            val compKey = "componentinfo{$targetPackage/$mainActivity}".lowercase(Locale.ROOT)
            drawableName = appFilter[compKey]
        }

        // 2. Check target package match
        if (drawableName.isNullOrEmpty()) {
            drawableName = appFilter[targetPackage.lowercase(Locale.ROOT)]
        }

        // 3. Check sanitized package match (com_google_android_youtube)
        if (drawableName.isNullOrEmpty()) {
            val sanitizedPkg = targetPackage.replace(".", "_").lowercase(Locale.ROOT)
            drawableName = appFilter[sanitizedPkg] ?: sanitizedPkg
        }

        var resId = 0
        if (!drawableName.isNullOrEmpty()) {
            resId = iconPackRes.getIdentifier(drawableName, "drawable", iconPackPackage)
        }

        // 4. Fallback attempt by component activity name (skip generic tokens like mainactivity/app)
        val actSimpleName = mainActivity?.substringAfterLast(".")?.lowercase(Locale.ROOT)
            ?.takeIf { it.isNotEmpty() && it !in GENERIC_TOKENS }
        if (resId == 0 && actSimpleName != null) {
            resId = iconPackRes.getIdentifier(actSimpleName, "drawable", iconPackPackage)
        }

        // 5. Fallback attempt by simple package suffix (skip generic tokens like android/app/mobile)
        val simplePkg = targetPackage.substringAfterLast(".").lowercase(Locale.ROOT)
            .takeIf { it.isNotEmpty() && it !in GENERIC_TOKENS }
        if (resId == 0 && simplePkg != null) {
            resId = iconPackRes.getIdentifier(simplePkg, "drawable", iconPackPackage)
            if (resId == 0) {
                resId = iconPackRes.getIdentifier("ic_$simplePkg", "drawable", iconPackPackage)
            }
        }
        return resId
    }

    // Third-party icon pack APKs expose res/xml/appfilter.xml dynamically by resource name.
    @SuppressLint("DiscouragedApi")
    private fun parseAppFilter(iconPackPackage: String, iconPackRes: Resources): Map<String, String>? {
        val map = HashMap<String, String>(2048)
        var parseFailed = false
        try {
            // Attempt 1: Parse res/xml/appfilter.xml
            val resId = iconPackRes.getIdentifier("appfilter", "xml", iconPackPackage)
            if (resId != 0) {
                try {
                    iconPackRes.getXml(resId).use { xpp -> parseXmlParser(xpp, map) }
                } catch (e: Exception) {
                    parseFailed = true
                    android.util.Log.w("IntelligentSearch", "Unexpected error", e)
                }
            }

            // Attempt 2: Parse assets/appfilter.xml directly via the pack's Resources assets
            if (map.isEmpty()) {
                try {
                    val assetStream: InputStream = iconPackRes.assets.open("appfilter.xml")
                    assetStream.use { stream ->
                        val factory = XmlPullParserFactory.newInstance()
                        factory.isNamespaceAware = true
                        val xpp = factory.newPullParser()
                        xpp.setInput(stream, "UTF-8")
                        parseXmlParser(xpp, map)
                    }
                    parseFailed = false
                } catch (_: FileNotFoundException) {
                    // Asset appfilter.xml not present
                } catch (e: Exception) {
                    parseFailed = true
                    android.util.Log.w("IntelligentSearch", "Unexpected error", e)
                }
            }
        } catch (e: Exception) {
            android.util.Log.w("IntelligentSearch", "Unexpected error", e)
            return null
        }
        return if (parseFailed && map.isEmpty()) null else map
    }

    private fun parseXmlParser(xpp: XmlPullParser, map: MutableMap<String, String>) {
        var eventType = xpp.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            if (eventType == XmlPullParser.START_TAG && xpp.name == "item") {
                var comp: String? = xpp.getAttributeValue(null, "component")
                var drawable: String? = xpp.getAttributeValue(null, "drawable")
                var pkg: String? = xpp.getAttributeValue(null, "package")
                if (drawable == null || (comp == null && pkg == null)) {
                    for (i in 0 until xpp.attributeCount) {
                        val attrName = xpp.getAttributeName(i)
                        when {
                            comp == null && attrName.equals("component", ignoreCase = true) -> comp = xpp.getAttributeValue(i)
                            drawable == null && attrName.equals("drawable", ignoreCase = true) -> drawable = xpp.getAttributeValue(i)
                            pkg == null && attrName.equals("package", ignoreCase = true) -> pkg = xpp.getAttributeValue(i)
                        }
                    }
                }

                if (!drawable.isNullOrEmpty()) {
                    if (!comp.isNullOrEmpty()) {
                        val lowerComp = comp.lowercase(Locale.ROOT)
                        map[lowerComp] = drawable
                        val braceIdx = lowerComp.indexOf('{')
                        val slashIdx = if (braceIdx >= 0) lowerComp.indexOf('/', braceIdx + 1) else -1
                        if (slashIdx > braceIdx + 1) {
                            map.putIfAbsent(lowerComp.substring(braceIdx + 1, slashIdx), drawable)
                        }
                    }
                    if (!pkg.isNullOrEmpty()) {
                        map.putIfAbsent(pkg.lowercase(Locale.ROOT), drawable)
                    }
                }
            }
            eventType = xpp.next()
        }
    }

    fun evictPack(packageName: String) {
        cacheGeneration.incrementAndGet()
        appFilterMapCache.remove(packageName)
        packResourcesCache.remove(packageName)
        resolvedResIdCache.remove(packageName)
        for (packMap in resolvedResIdCache.values) {
            packMap.remove(packageName)
        }
    }

    fun clearCache() {
        cacheGeneration.incrementAndGet()
        appFilterMapCache.clear()
        packResourcesCache.clear()
        resolvedResIdCache.clear()
        com.pixel.intelligentsearch.core.ui.clearThemedIconCache()
    }
}

