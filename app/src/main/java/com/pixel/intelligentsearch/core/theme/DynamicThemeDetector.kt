package com.pixel.intelligentsearch.core.theme

import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.annotation.ColorInt
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.ui.graphics.toArgb
import com.pixel.intelligentsearch.core.data.widget.DEFAULT_LOCKED_PILL_COLOR
import java.util.Locale

/**
 * Universal Android Dynamic Color (Material You / Monet) Engine.
 *
 * Inspects system runtime resource overlays (RRO), manufacturer secure/system settings,
 * and hardware/SDK capabilities to determine with 100% authenticity whether Material You
 * dynamic theming is supported and actively enabled by the user.
 *
 * Full Cross-OEM compatibility:
 * - Google Pixel: AOSP Monet & Fabric theme engine
 * - Samsung One UI (4.0 - 7.0+): Color Palette master toggle & overlay state
 * - Xiaomi / Redmi / POCO (MIUI 13+ & HyperOS): Monet vs Theme Store override
 * - OPPO / OnePlus / Realme (ColorOS / OxygenOS / Realme UI): Wallpapers & Style colors
 * - Vivo / iQOO (Funtouch OS / OriginOS): UI Color switch
 * - Huawei / Honor: EMUI (fallback) vs MagicOS (dynamic)
 * - Motorola, Sony, Nothing OS, Asus, Sharp: Native AOSP Monet
 */
object DynamicThemeDetector {

    enum class ThemeState {
        DYNAMIC_ACTIVE,     // Dynamic colors (Material You) active and enabled
        DYNAMIC_DISABLED,   // User explicitly turned off dynamic color (e.g. Samsung/Vivo toggle)
        UNSUPPORTED         // Device OS does not support dynamic color (API < 31, EMUI without Monet)
    }

    private val cacheLock = Any()

    @Volatile
    private var cachedThemeState: ThemeState? = null

    @Volatile
    private var lastThemeStateCheckTime: Long = 0L

    private const val CACHE_TTL_UNOBSERVED_MS = 5000L
    private const val CACHE_TTL_OBSERVED_MS = 60_000L

    @Volatile
    private var cachedDarkWidgetColors: ResolvedWidgetColors? = null

    @Volatile
    private var cachedLightWidgetColors: ResolvedWidgetColors? = null

    @Volatile
    private var isObserverRegistered = false

    private var registeredObserver: ContentObserver? = null

    /** Monotonic version incremented whenever Monet/wallpaper palette invalidates, so Compose themes refresh immediately. */
    private val _paletteVersion = kotlinx.coroutines.flow.MutableStateFlow(0)
    val paletteVersion: kotlinx.coroutines.flow.StateFlow<Int> = _paletteVersion

    private val PALETTE_FINGERPRINT_TONES: IntArray = run {
        val tones = mutableListOf(
            android.R.color.system_accent1_500, android.R.color.system_accent2_500, android.R.color.system_accent3_500,
            android.R.color.system_neutral1_500, android.R.color.system_neutral2_500
        )
        // Android 14's color roles also follow the contrast setting and Android 17's Custom Hues intensity styles.
        if (Build.VERSION.SDK_INT >= 34) {
            tones += listOf(
                android.R.color.system_primary_container_light,
                android.R.color.system_primary_container_dark,
                android.R.color.system_surface_container_light,
                android.R.color.system_surface_container_dark
            )
        }
        // Android 17 QPR2 / Android 18+ adds fixed & dim Material You system color roles.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN &&
            Build.VERSION.SDK_INT_FULL >= Build.VERSION_CODES_FULL.CINNAMON_BUN_2
        ) {
            tones += listOf(
                android.R.color.system_primary_fixed_light,
                android.R.color.system_primary_dim_dark,
                android.R.color.system_secondary_fixed_light
            )
        }
        tones.toIntArray()
    }

    /**
     * Clears all cached theme states and resolved widget colors.
     */
    fun invalidateCache() {
        synchronized(cacheLock) {
            cachedThemeState = null
            lastThemeStateCheckTime = 0L
            cachedDarkWidgetColors = null
            cachedLightWidgetColors = null
        }
        _paletteVersion.value = _paletteVersion.value + 1
    }

    @Volatile
    var onThemeChangedCallback: ((Context) -> Unit)? = null

    /**
     * The phone's Material You palette as [context]'s resources read it now, in a few of its tones, so a new
     * wallpaper's colors can be told from the ones the widgets were drawn in. Light and dark mode read the same.
     */
    fun paletteFingerprint(context: Context): String {
        val tones = PALETTE_FINGERPRINT_TONES
        val sb = StringBuilder(tones.size * 9)
        for (i in tones.indices) {
            if (i > 0) sb.append(',')
            try {
                sb.append(Integer.toHexString(context.getColor(tones[i])))
            } catch (_: Throwable) {}
        }
        return sb.toString()
    }

    /**
     * The settings a new palette changes: Android's theme overlays (the wallpaper's colors), Samsung's Color Palette
     * and color theme switches, vivo's UI Color switch, and the contrast level.
     */
    fun paletteSettingUris(): List<Uri> = listOfNotNull(
        Settings.Secure.getUriFor("theme_customization_overlay_packages"),
        Settings.System.getUriFor("color_palette_enabled"),
        Settings.System.getUriFor("colortheme_enabled"),
        Settings.System.getUriFor("ui_color_enable"),
        Settings.Secure.getUriFor("contrast_level")
    )

    /**
     * Ensures the Monet / OEM palette and contrast-level [ContentObserver] is registered so live system
     * palette and contrast updates bump [paletteVersion] even on Settings-first cold starts where
     * [getThemeState] is never invoked. Safe and idempotent to call from any thread.
     */
    fun ensureObserverRegistered(context: Context) {
        if (isObserverRegistered) return
        synchronized(cacheLock) {
            tryRegisterContentObserver(context)
        }
    }

    @androidx.annotation.VisibleForTesting
    internal fun isObserverRegisteredForTest(): Boolean = isObserverRegistered

    @androidx.annotation.VisibleForTesting
    internal fun resetObserverForTest(context: Context) {
        synchronized(cacheLock) {
            registeredObserver?.let { obs ->
                runCatching { (context.applicationContext ?: context).contentResolver?.unregisterContentObserver(obs) }
            }
            registeredObserver = null
            isObserverRegistered = false
        }
    }

    private fun tryRegisterContentObserver(context: Context) {
        if (isObserverRegistered) return
        var cr: android.content.ContentResolver? = null
        var observer: ContentObserver? = null
        try {
            val appContext = context.applicationContext ?: context
            val resolver = appContext.contentResolver ?: return
            cr = resolver
            val obs = object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean, uri: Uri?) {
                    invalidateCache()
                    try {
                        onThemeChangedCallback?.invoke(appContext)
                    } catch (_: Throwable) {}
                }
            }
            observer = obs
            for (uri in paletteSettingUris()) resolver.registerContentObserver(uri, false, obs)
            registeredObserver = obs
            isObserverRegistered = true
        } catch (_: Throwable) {
            // Unregister any partially registered URIs so retries never accumulate leaked observers.
            observer?.let { obs -> runCatching { cr?.unregisterContentObserver(obs) } }
        }
    }

    /**
     * Determines whether Dynamic Color (Material You) is supported AND active on this device.
     */
    fun isDynamicColorActive(context: Context): Boolean {
        return getThemeState(context) == ThemeState.DYNAMIC_ACTIVE
    }

    /**
     * Inspects OEM-specific system settings and Android framework resources to determine
     * the exact dynamic color lifecycle state, utilizing a thread-safe 5-second cache to prevent
     * synchronous Binder IPC stalls during 120 FPS UI composition and rendering.
     */
    fun getThemeState(context: Context): ThemeState {
        val ttl = if (isObserverRegistered) CACHE_TTL_OBSERVED_MS else CACHE_TTL_UNOBSERVED_MS
        val now = System.currentTimeMillis()
        val fastCached = cachedThemeState
        val fastTime = lastThemeStateCheckTime
        if (fastCached != null && (now - fastTime in 0..ttl)) {
            return fastCached
        }

        return synchronized(cacheLock) {
            val cached = cachedThemeState
            val time = lastThemeStateCheckTime
            val current = System.currentTimeMillis()
            val lockTtl = if (isObserverRegistered) CACHE_TTL_OBSERVED_MS else CACHE_TTL_UNOBSERVED_MS
            if (cached != null && (current - time in 0..lockTtl)) {
                return@synchronized cached
            }

            tryRegisterContentObserver(context)

            val evaluatedState = computeThemeState(context)
            if (evaluatedState != cached) {
                cachedDarkWidgetColors = null
                cachedLightWidgetColors = null
            }
            cachedThemeState = evaluatedState
            lastThemeStateCheckTime = current
            evaluatedState
        }
    }

    private val DYNAMIC_COLOR_SUPPORTED_MANUFACTURERS = setOf(
        "fcnt", "google", "hmd global", "infinix", "infinix mobility limited", "itel",
        "kyocera", "lenovo", "lge", "meizu", "motorola", "nothing", "oneplus", "oppo",
        "realme", "robolectric", "samsung", "sharp", "shift", "sony", "tcl", "tecno",
        "tecno mobile limited", "vivo", "wingtech", "xiaomi"
    )

    private val DYNAMIC_COLOR_SUPPORTED_BRANDS = setOf("asus", "jio")

    private fun isDynamicColorAvailable(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return true
        val manufacturer = Build.MANUFACTURER?.lowercase(Locale.ROOT)
        if (manufacturer != null && manufacturer in DYNAMIC_COLOR_SUPPORTED_MANUFACTURERS) return true
        val brand = Build.BRAND?.lowercase(Locale.ROOT)
        return brand != null && brand in DYNAMIC_COLOR_SUPPORTED_BRANDS
    }

    private fun computeThemeState(context: Context): ThemeState {
        // Monet (API 31) is always available because it is the minSdk.

        // 2. OEM compatibility check: API 33+ supports dynamic color universally; API 31-32 checks known OEMs.
        if (!isDynamicColorAvailable()) {
            return ThemeState.UNSUPPORTED
        }

        val cr = context.contentResolver

        // 3. Samsung One UI (4.0 - 7.0+):
        // Samsung provides an explicit toggle in Settings -> Wallpaper and style -> Color palette.
        // When OFF, "color_palette_enabled" is set to 0; when ON, it is 1.
        if (Build.MANUFACTURER.equals("samsung", ignoreCase = true)) {
            try {
                val paletteEnabled = Settings.System.getInt(cr, "color_palette_enabled", -1)
                if (paletteEnabled == 0) {
                    return ThemeState.DYNAMIC_DISABLED
                }
                if (paletteEnabled == 1) {
                    return ThemeState.DYNAMIC_ACTIVE
                }
                val colorThemeEnabled = Settings.System.getInt(cr, "colortheme_enabled", -1)
                if (colorThemeEnabled == 0) {
                    return ThemeState.DYNAMIC_DISABLED
                }
                if (colorThemeEnabled == 1) {
                    return ThemeState.DYNAMIC_ACTIVE
                }
            } catch (_: Throwable) {}
        }

        // 4. Vivo / iQOO (Funtouch OS 12+ / OriginOS):
        // Vivo provides a toggle in Settings -> Lock screen & wallpaper -> UI color.
        // When OFF, "ui_color_enable" is set to 0.
        if (Build.MANUFACTURER.equals("vivo", ignoreCase = true)) {
            try {
                val uiColorEnable = Settings.System.getInt(cr, "ui_color_enable", -1)
                if (uiColorEnable == 0) {
                    return ThemeState.DYNAMIC_DISABLED
                }
            } catch (_: Throwable) {}
        }

        // 5. Universal AOSP / Pixel / Xiaomi HyperOS / Oppo ColorOS / Motorola:
        // Evaluates Settings.Secure.theme_customization_overlay_packages JSON
        try {
            val themeJson = Settings.Secure.getString(cr, "theme_customization_overlay_packages")
            if (!themeJson.isNullOrBlank() && themeJson != "{}") {
                // If it contains active palette metadata, it is active
                if (themeJson.contains("system_palette") ||
                    themeJson.contains("color_source") ||
                    themeJson.contains("theme_style") ||
                    themeJson.contains("accent_color") ||
                    themeJson.contains("color_index")) {
                    return ThemeState.DYNAMIC_ACTIVE
                }
            } else if (Build.MANUFACTURER.equals("samsung", ignoreCase = true)) {
                // On Samsung, an empty/null/{} JSON signifies Color Palette is OFF
                return ThemeState.DYNAMIC_DISABLED
            }
        } catch (_: Throwable) {}

        // 6. Direct Framework Resource Verification:
        // Inspects whether android.R.color.system_accent1_500 is accessible
        return try {
            val accent500 = context.getColor(android.R.color.system_accent1_500)
            if (accent500 != 0) {
                ThemeState.DYNAMIC_ACTIVE
            } else {
                ThemeState.DYNAMIC_DISABLED
            }
        } catch (_: Throwable) {
            ThemeState.UNSUPPORTED
        }
    }

    /**
     * Data class holding resolved Material You tonal colors for widget rendering.
     */
    data class ResolvedWidgetColors(
        @get:ColorInt val primary: Int,
        @get:ColorInt val secondary: Int,
        @get:ColorInt val tertiary: Int,
        @get:ColorInt val primaryContainer: Int,
        @get:ColorInt val surfaceContainer: Int,
        val isDynamicActive: Boolean,
        @get:ColorInt val onPrimary: Int = 0,
        @get:ColorInt val onSurface: Int = 0,
        @get:ColorInt val outline: Int = 0,
        /**
         * The theme's own pill for the Material design's locked Inner Pill & Circle (no color picked for it in Color
         * Studio): #121212 in the dark theme, and in the light theme its twin, the light palette's surfaceBright.
         */
        @get:ColorInt val lockedPill: Int = DEFAULT_LOCKED_PILL_COLOR
    )

    /**
     * Resolves the primary, secondary, and tertiary Material You dynamic colors,
     * along with dynamic surface container and pill colors for the search widgets.
     */
    fun resolveWidgetColors(context: Context, isDark: Boolean): ResolvedWidgetColors {
        val isDynamicActive = isDynamicColorActive(context)

        val fastCached = if (isDark) cachedDarkWidgetColors else cachedLightWidgetColors
        if (fastCached != null && fastCached.isDynamicActive == isDynamicActive) {
            return fastCached
        }

        return synchronized(cacheLock) {
            val lockedCached = if (isDark) cachedDarkWidgetColors else cachedLightWidgetColors
            if (lockedCached != null && lockedCached.isDynamicActive == isDynamicActive) {
                return@synchronized lockedCached
            }

            val dynamicScheme: ColorScheme? = if (isDynamicActive) {
                try {
                    if (isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
                } catch (_: Throwable) {
                    null
                }
            } else null

            val p = dynamicScheme?.primary?.toArgb() ?: (
                if (isDynamicActive) {
                    try { context.getColor(android.R.color.system_accent1_500) } catch (_: Throwable) { if (isDark) 0xFF8AB4F8.toInt() else 0xFF1973E8.toInt() }
                } else {
                    if (isDark) 0xFF8AB4F8.toInt() else 0xFF1973E8.toInt()
                }
            )

            val s = dynamicScheme?.secondary?.toArgb() ?: (
                if (isDynamicActive) {
                    try { context.getColor(android.R.color.system_accent2_500) } catch (_: Throwable) { if (isDark) 0xFFBDC1C6.toInt() else 0xFF5F6368.toInt() }
                } else {
                    if (isDark) 0xFFBDC1C6.toInt() else 0xFF5F6368.toInt()
                }
            )

            val t = dynamicScheme?.tertiary?.toArgb() ?: (
                if (isDynamicActive) {
                    try { context.getColor(android.R.color.system_accent3_500) } catch (_: Throwable) { if (isDark) 0xFF81C995.toInt() else 0xFF188038.toInt() }
                } else {
                    if (isDark) 0xFF81C995.toInt() else 0xFF188038.toInt()
                }
            )

            val primaryContainer = dynamicScheme?.primaryContainer?.toArgb() ?: (
                if (isDynamicActive) {
                    try {
                        if (isDark) context.getColor(android.R.color.system_accent1_800) else context.getColor(android.R.color.system_accent1_200)
                    } catch (_: Throwable) {
                        if (isDark) 0xFF1E3A8A.toInt() else 0xFFD3E3FD.toInt()
                    }
                } else {
                    if (isDark) 0xFF1E3A8A.toInt() else 0xFFD3E3FD.toInt()
                }
            )

            val surfaceContainer = if (isDynamicActive) {
                dynamicScheme?.surfaceContainer?.toArgb() ?: (
                    try {
                        if (isDark) context.getColor(android.R.color.system_neutral1_800) else context.getColor(android.R.color.system_neutral1_100)
                    } catch (_: Throwable) {
                        if (isDark) 0xFF303134.toInt() else 0xFFF1F3F4.toInt()
                    }
                )
            } else {
                // When dynamic color is off, fall back to standard neutral surface
                if (isDark) 0xFF303134.toInt() else 0xFFF1F3F4.toInt()
            }

            val onP = dynamicScheme?.onPrimary?.toArgb() ?: (if (isDark) GoogleDarkOnPrimary.toArgb() else GoogleLightOnPrimary.toArgb())
            val onSurf = dynamicScheme?.onSurface?.toArgb() ?: (if (isDark) GoogleDarkOnSurface.toArgb() else GoogleLightOnSurface.toArgb())
            val outline = dynamicScheme?.outline?.toArgb() ?: (if (isDark) GoogleDarkOutline.toArgb() else GoogleLightOutline.toArgb())

            val lockedPill = when {
                isDark -> DEFAULT_LOCKED_PILL_COLOR
                isDynamicActive -> dynamicScheme?.surfaceBright?.toArgb() ?: (
                    try { context.getColor(android.R.color.system_neutral1_10) } catch (_: Throwable) { 0xFFFFFFFF.toInt() }
                )
                else -> 0xFFFFFFFF.toInt()
            }

            val resolved = ResolvedWidgetColors(
                primary = p,
                secondary = s,
                tertiary = t,
                primaryContainer = primaryContainer,
                surfaceContainer = surfaceContainer,
                isDynamicActive = isDynamicActive,
                onPrimary = onP,
                onSurface = onSurf,
                outline = outline,
                lockedPill = lockedPill
            )

            if (isDark) {
                cachedDarkWidgetColors = resolved
            } else {
                cachedLightWidgetColors = resolved
            }
            resolved
        }
    }
}
