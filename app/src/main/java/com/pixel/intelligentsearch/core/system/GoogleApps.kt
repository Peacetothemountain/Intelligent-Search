package com.pixel.intelligentsearch.core.system

import com.pixel.intelligentsearch.core.util.isRobolectricTest
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import com.pixel.intelligentsearch.core.util.resolveActivityCompat

/**
 * Google's apps the search hands off to, named once: the Google app (search, voice, Discover, and its Lens and weather
 * pages), Google Lens, Pixel Weather, Google Translate and Gemini, with the one way each Lens and weather hand-off is
 * chosen.
 * A hand-off opens the other app; nothing is sent by this app.
 */
object GoogleApps {
    /** The Google app (search, Discover, voice search, and Lens and weather inside it). */
    const val GOOGLE_APP = "com.google.android.googlequicksearchbox"
    /** The standalone Google Lens app. */
    const val LENS_APP = "com.google.ar.lens"
    /** Pixel Weather. */
    const val WEATHER_APP = "com.google.android.apps.weather"
    /** Google Translate. */
    const val TRANSLATE_APP = "com.google.android.apps.translate"
    /** The Gemini app. */
    const val GEMINI_APP = "com.google.android.apps.bard"

    /** The Google app's Lens entry, for a Lens without the standalone app. */
    const val LENS_DEEPLINK_ACTIVITY = "com.google.android.apps.search.lens.deeplink.LensDeeplink"
    /** Deep-link URI required by the Google app's Lens gateway (`GoogleAppGatewayActivity`) to open Lens. */
    const val LENS_DEEPLINK_URI = "googleapp://lens?lens_data=KAw"
    /** The Google app's "Search image with Lens" share target. */
    const val LENS_SHARE_ACTIVITY = "com.google.android.apps.search.lens.LensShareEntryPointActivity"
    /** The Google app's weather page. */
    const val WEATHER_ACTIVITY = "com.google.android.apps.search.weather.WeatherExportedActivity"
    /** The Google app's voice search. */
    const val VOICE_SEARCH_ACTIVITY = "com.google.android.googlequicksearchbox.VoiceSearchActivity"

    private class CachedIntent(val generation: Int, val template: Intent?)

    @Volatile
    private var cacheGeneration = 0

    @Volatile
    private var cachedLens: CachedIntent? = null

    @Volatile
    private var cachedWeather: CachedIntent? = null

    /** Drops cached PackageManager hand-off resolutions after packages are installed, updated, removed, or toggled. */
    fun invalidateCache() {
        cacheGeneration++
        cachedLens = null
        cachedWeather = null
    }

    private fun resolveLensTemplate(context: Context): Intent? {
        val useCache = !isRobolectricTest
        val gen = cacheGeneration
        if (useCache) {
            val entry = cachedLens
            if (entry != null && entry.generation == gen) return entry.template
        }
        val pm = context.packageManager
        val app = runCatching { pm.getLaunchIntentForPackage(LENS_APP) }.getOrNull()
            ?.takeIf { pm.resolveActivityCompat(it) != null }
        val googleAppLens = if (app != null) {
            null
        } else {
            val deepLink = Intent(Intent.ACTION_VIEW, LENS_DEEPLINK_URI.toUri()).setPackage(GOOGLE_APP)
            runCatching { pm.resolveActivityCompat(deepLink) }.getOrNull()
                ?.activityInfo
                ?.takeIf { isRobolectricTest || it.exported }
                ?.let { Intent(deepLink).setClassName(it.packageName, it.name) }
                ?: run {
                    val probe = Intent().setClassName(GOOGLE_APP, LENS_DEEPLINK_ACTIVITY)
                    val info = runCatching { pm.resolveActivityCompat(probe) }.getOrNull()?.activityInfo
                    if (info != null && (isRobolectricTest || info.exported)) {
                        Intent(Intent.ACTION_VIEW, LENS_DEEPLINK_URI.toUri())
                            .setClassName(GOOGLE_APP, LENS_DEEPLINK_ACTIVITY)
                    } else {
                        null
                    }
                }
        }
        val resolved = (app ?: googleAppLens)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (useCache && cacheGeneration == gen) {
            cachedLens = CachedIntent(gen, resolved)
        }
        return resolved
    }

    /** The Lens camera: the Lens app if installed, else the Google app's Lens; [translate] opens it translating. */
    fun lensIntent(context: Context, translate: Boolean = false): Intent? {
        val template = resolveLensTemplate(context) ?: return null
        val lens = Intent(template)
        if (translate) lens.putExtra("lens_mode", "translate")
        return lens
    }

    /** Whether Google Lens can be opened at all: the Lens app, or the Google app's Lens. */
    fun isLensAvailable(context: Context): Boolean = resolveLensTemplate(context) != null

    private fun resolveWeatherTemplate(context: Context): Intent? {
        val useCache = !isRobolectricTest
        val gen = cacheGeneration
        if (useCache) {
            val entry = cachedWeather
            if (entry != null && entry.generation == gen) return entry.template
        }
        val pm = context.packageManager
        val resolved = runCatching { pm.getLaunchIntentForPackage(WEATHER_APP) }.getOrNull()
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ?: Intent(Intent.ACTION_VIEW).setClassName(GOOGLE_APP, WEATHER_ACTIVITY)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .takeIf { pm.resolveActivityCompat(it) != null }
        if (useCache && cacheGeneration == gen) {
            cachedWeather = CachedIntent(gen, resolved)
        }
        return resolved
    }

    /** The weather app to open from a forecast: Pixel Weather, else the Google app's weather page; null for neither. */
    fun weatherIntent(context: Context): Intent? = resolveWeatherTemplate(context)?.let(::Intent)
}
