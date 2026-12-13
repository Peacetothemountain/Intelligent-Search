package com.pixel.intelligentsearch.feature.widget

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.speech.RecognizerIntent
import androidx.core.net.toUri
import com.pixel.intelligentsearch.R
import com.pixel.intelligentsearch.core.answers.GoogleTranslate
import com.pixel.intelligentsearch.core.system.GoogleApps
import com.pixel.intelligentsearch.core.util.resolveActivityCompat

private const val ASSISTANT_STATE_CACHE_TTL_MS = 30_000L
private val IS_ROBOLECTRIC_INTENTS = android.os.Build.FINGERPRINT.equals("robolectric", ignoreCase = true)
private val widgetIntentCacheGeneration = java.util.concurrent.atomic.AtomicInteger(0)

private class CachedWidgetIntent(
    val generation: Int,
    val template: Intent?
)

private class CachedAssistantState(
    val generation: Int,
    val holdsAssistantRole: Boolean,
    val noAssistantChosen: Boolean,
    val timestampMs: Long
)

@Volatile
private var cachedVoiceSearch: CachedWidgetIntent? = null

@Volatile
private var cachedGoogleAppLaunch: CachedWidgetIntent? = null

@Volatile
private var cachedNowPlayingLocal: CachedWidgetIntent? = null

@Volatile
private var cachedNowPlayingNonTor: CachedWidgetIntent? = null

@Volatile
private var cachedAssistantState: CachedAssistantState? = null

/** Drops cached PackageManager-resolved widget intents after packages are installed, updated, removed, or toggled. */
fun invalidateWidgetIntentCaches() {
    widgetIntentCacheGeneration.incrementAndGet()
    cachedVoiceSearch = null
    cachedGoogleAppLaunch = null
    cachedNowPlayingLocal = null
    cachedNowPlayingNonTor = null
    cachedAssistantState = null
}

object WidgetIntents {
    fun invalidateCaches() = invalidateWidgetIntentCaches()
}

fun getVoiceSearchIntent(context: Context): Intent {
    if (com.pixel.intelligentsearch.core.security.NetworkPolicy.torSelected(
            com.pixel.intelligentsearch.core.data.SettingsManager.storedPrefs(context)
        )
    ) {
        return Intent(context, VoiceNebulaActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    val useCache = !IS_ROBOLECTRIC_INTENTS
    val gen = widgetIntentCacheGeneration.get()
    if (useCache) {
        val entry = cachedVoiceSearch
        if (entry != null && entry.generation == gen && entry.template != null) {
            return Intent(entry.template)
        }
    }
    val resolved = resolveVoiceSearchIntent(context)
    if (useCache && widgetIntentCacheGeneration.get() == gen) {
        cachedVoiceSearch = CachedWidgetIntent(gen, Intent(resolved))
    }
    return resolved
}

private fun resolveVoiceSearchIntent(context: Context): Intent {
    val googleVoice = Intent(Intent.ACTION_MAIN).apply {
        setClassName(GoogleApps.GOOGLE_APP, GoogleApps.VOICE_SEARCH_ACTIVITY)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    if (context.packageManager.resolveActivityCompat(googleVoice) != null) {
        return googleVoice
    }
    val webSearch = Intent(RecognizerIntent.ACTION_WEB_SEARCH).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    if (context.packageManager.resolveActivityCompat(webSearch) != null) {
        return webSearch
    }
    return ownVoiceSearchIntent(context)
}

/**
 * This app's own voice search. A plain recognizer hands the words back only to whoever started it: the search starts
 * it and searches them. No recognizer at all: the search opens so the user can type instead.
 */
private fun ownVoiceSearchIntent(context: Context): Intent {
    return Intent(context, WidgetActivity::class.java).apply {
        if (speechRecognizerIntent(context) != null) {
            action = ACTION_RECOGNIZE_SPEECH_IN_SEARCH
            putExtra(EXTRA_RECOGNIZE_SPEECH, true)
        }
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION)
    }
}

/** Asks the search to start [speechRecognizerIntent] and search what is said. */
const val EXTRA_RECOGNIZE_SPEECH = "com.pixel.intelligentsearch.extra.RECOGNIZE_SPEECH"

private const val ACTION_RECOGNIZE_SPEECH_IN_SEARCH = "com.pixel.intelligentsearch.RECOGNIZE_SPEECH"

/**
 * Asks the private [WidgetActivity] to search the web for [query] in another app the moment it's tapped, saying so if
 * none can, and show nothing itself: for a doodle drawn while no other app could search the web.
 */
fun webSearchFromWidgetIntent(context: Context, query: String): Intent =
    Intent(context, WidgetActivity::class.java).apply {
        action = ACTION_SEARCH_WEB
        putExtra(android.app.SearchManager.QUERY, query)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
    }

/** [webSearchFromWidgetIntent]'s action. */
const val ACTION_SEARCH_WEB = "com.pixel.intelligentsearch.SEARCH_WEB"

/** The phone's plain speech recognizer, to start for a result, or null when none is installed. */
fun speechRecognizerIntent(context: Context): Intent? {
    val speech = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
    return speech.takeIf { context.packageManager.resolveActivityCompat(it) != null }
}

fun getShortcutIconRes(shortcut: String, isMaterialYou: Boolean = true): Int {
    return when (shortcut) {
        "Voice Search" -> if (isMaterialYou) R.drawable.ic_mic else R.drawable.ic_mic_original
        "Google Lens" -> R.drawable.ic_camera
        "Assistant", "Gemini" -> R.drawable.ic_lens_action
        "Search", "Live" -> R.drawable.ic_search_lens_expressive
        "Song Search", "Now Playing" -> R.drawable.ic_music
        "Translate (text)" -> R.drawable.ic_translate
        "Translate (camera)" -> R.drawable.ic_document_scanner
        "Weather" -> R.drawable.ic_weather
        "Sports" -> R.drawable.ic_sports
        "Dictionary" -> R.drawable.ic_dictionary
        "Homework" -> R.drawable.ic_homework
        "Finance" -> R.drawable.ic_finance
        "Saved" -> R.drawable.ic_saved
        "News" -> R.drawable.ic_news
        "Calculator" -> R.drawable.ic_calculator
        "Discover" -> R.drawable.ic_discover
        "Discover Page" -> R.drawable.ic_discover_page
        "Voice Nebula" -> R.drawable.ic_voice_nebula
        else -> R.drawable.ic_camera
    }
}

/** The widget's Lens shortcut: Google Lens ([GoogleApps.lensIntent]), else Lens on the web, else the search overlay. */
fun getLensSearchIntent(context: Context): Intent {
    torUrlIntent(context, "https://lens.google.com")?.let { return it }
    GoogleApps.lensIntent(context)?.let { return it }
    val webLens = com.pixel.intelligentsearch.core.security.CustomSearchUrl.browsableViewIntent("https://lens.google.com".toUri())
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    if (context.packageManager.resolveActivityCompat(webLens) != null) {
        return webLens
    }
    return Intent(context, WidgetActivity::class.java).apply {
        action = "com.pixel.intelligentsearch.LAUNCH_LENS"
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
    }
}

/** The widget's camera translate shortcut: Google Lens translating, else the search overlay's hand-off to it. */
fun getLensTranslateIntent(context: Context): Intent {
    torUrlIntent(context, GoogleTranslate.WEB_HOME)?.let { return it }
    return GoogleApps.lensIntent(context, translate = true) ?: Intent(context, WidgetActivity::class.java).apply {
        action = "com.pixel.intelligentsearch.LAUNCH_LENS_TRANSLATE"
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
    }
}

/** Extra telling [WidgetActivity] to open Google's official Gemini Live experience directly. */
const val EXTRA_LAUNCH_GEMINI_LIVE = "launch_gemini_live"

/**
 * Opens Google's corner-swipe Gemini overlay via `SearchManager.launchAssist` (`invocation_type = 1`,
 * `INVOCATION_TYPE_GESTURE`). `ACTION_ASSIST` is avoided so Intelligent Search never loops back into itself.
 */
fun launchGeminiCornerOverlay(context: Context): Boolean {
    // launchAssist shows whichever app holds the assistant role. When that is Intelligent Search itself, it would only
    // open this app's own search, so Gemini is reached through the fallbacks below instead. With no assistant chosen
    // (Digital assistant app: None) it opens nothing at all, so the fallbacks take over then too.
    val assistantState = resolveAssistantState(context)
    val isTheAssistant = assistantState.holdsAssistantRole
    val noAssistant = assistantState.noAssistantChosen
    try {
        val searchManager = context.getSystemService(Context.SEARCH_SERVICE) as? android.app.SearchManager
        val launchAssist = launchAssistMethod(searchManager)
        if (launchAssist != null && !isTheAssistant && !noAssistant) {
            val args = android.os.Bundle().apply {
                putInt("invocation_type", 1)
                putBoolean("launch_gemini_overlay", true)
            }
            launchAssist.invoke(searchManager, args)
            return true
        }
    } catch (e: Throwable) {
        android.util.Log.w("SearchWidgetProvider", "SearchManager.launchAssist failed", e)
    }
    for (fallback in assistantFallbacks(context, isTheAssistant || noAssistant)) {
        try {
            if (context.packageManager.resolveActivityCompat(fallback) == null) continue
            context.startActivity(fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return true
        } catch (e: Exception) {
            android.util.Log.w("SearchWidgetProvider", "Assistant fallback ${fallback.action} failed", e)
        }
    }
    return false
}

private fun resolveAssistantState(context: Context): CachedAssistantState {
    val useCache = !IS_ROBOLECTRIC_INTENTS
    val gen = widgetIntentCacheGeneration.get()
    val now = android.os.SystemClock.elapsedRealtime()
    if (useCache) {
        val entry = cachedAssistantState
        if (entry != null && entry.generation == gen && (now - entry.timestampMs) in 0..ASSISTANT_STATE_CACHE_TTL_MS) {
            return entry
        }
    }
    val holds = holdsAssistantRole(context)
    val none = !holds && noAssistantChosen(context)
    val resolved = CachedAssistantState(
        generation = gen,
        holdsAssistantRole = holds,
        noAssistantChosen = none,
        timestampMs = now
    )
    if (useCache && widgetIntentCacheGeneration.get() == gen) {
        cachedAssistantState = resolved
    }
    return resolved
}

private fun holdsAssistantRole(context: Context): Boolean = runCatching {
    context.getSystemService(android.app.role.RoleManager::class.java)?.isRoleHeld(android.app.role.RoleManager.ROLE_ASSISTANT) == true
}.getOrDefault(false)

/**
 * Whether the phone has no assistant (Settings, Default apps, Digital assistant app: None), which Android records as an
 * empty "assistant" setting. Unreadable or never written counts as one being there, as before.
 */
private fun noAssistantChosen(context: Context): Boolean = runCatching {
    android.provider.Settings.Secure.getString(context.contentResolver, "assistant") == ""
}.getOrDefault(false)

private class CachedLaunchAssistMethod(
    val ownerClass: Class<*>,
    val method: java.lang.reflect.Method?
)

@Volatile
private var cachedLaunchAssistMethod: CachedLaunchAssistMethod? = null

/** SearchManager's hidden launchAssist(Bundle), or null where Android doesn't offer it. */
private fun launchAssistMethod(searchManager: android.app.SearchManager?): java.lang.reflect.Method? {
    if (searchManager == null) return null
    val cls = searchManager.javaClass
    cachedLaunchAssistMethod?.let { if (it.ownerClass === cls) return it.method }
    val resolved = runCatching {
        cls.methods.find {
            it.name == "launchAssist" &&
                it.parameterTypes.size == 1 &&
                it.parameterTypes[0] == android.os.Bundle::class.java
        }
    }.getOrNull()
    cachedLaunchAssistMethod = CachedLaunchAssistMethod(cls, resolved)
    return resolved
}

/**
 * This app's own voice search when that is where [launchGeminiCornerOverlay] would open the assistant (this app is the
 * assistant, or none is chosen, and neither Gemini nor the Google app is there), else null. The search that handles the button runs it in
 * place instead: started from there, that search would close right after, and a recognizer gives its words back only
 * to a search still open to search them.
 */
fun ownVoiceSearchForAssistant(context: Context): Intent? {
    val assistantState = resolveAssistantState(context)
    val isTheAssistant = assistantState.holdsAssistantRole
    val noAssistant = assistantState.noAssistantChosen
    val searchManager = context.getSystemService(Context.SEARCH_SERVICE) as? android.app.SearchManager
    if (!isTheAssistant && !noAssistant && launchAssistMethod(searchManager) != null) return null
    return assistantFallbacks(context, isTheAssistant || noAssistant)
        .firstOrNull { context.packageManager.resolveActivityCompat(it) != null }
        ?.takeIf { it.component?.packageName == context.packageName }
}

/**
 * Where [launchGeminiCornerOverlay] opens the assistant without launchAssist, in order; the first that is installed
 * opens. While Intelligent Search [isTheAssistant] (or no assistant is chosen), the Google app's voice command only
 * forwards to Android's "Default digital assistant app" page, as Google isn't the assistant, so then the button opens
 * Gemini itself, else the Google app's voice search, else this app's own.
 */
internal fun assistantFallbacks(context: Context, isTheAssistant: Boolean): List<Intent> {
    val gemini = context.packageManager.getLaunchIntentForPackage(GoogleApps.GEMINI_APP)
    if (!isTheAssistant) {
        return listOfNotNull(Intent(Intent.ACTION_VOICE_COMMAND).setPackage(GoogleApps.GOOGLE_APP), gemini, getVoiceSearchIntent(context))
    }
    val googleVoice = Intent(Intent.ACTION_MAIN).setClassName(GoogleApps.GOOGLE_APP, GoogleApps.VOICE_SEARCH_ACTIVITY)
    return listOfNotNull(gemini, googleVoice, ownVoiceSearchIntent(context))
}

fun getVoiceActionIntent(context: Context): Intent {
    return Intent(context, WidgetActivity::class.java).apply {
        action = "com.pixel.intelligentsearch.LAUNCH_GEMINI_OVERLAY"
        putExtra("launch_gemini_overlay", true)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION)
    }
}

/**
 * Opens Google's official floating Gemini Live overlay (`Floaty$ConversationMode`) when available,
 * or falls back cleanly to the Gemini app (or Intelligent Search's own Gemini Voice overlay) when
 * Intelligent Search holds `ROLE_ASSISTANT`, no assistant is chosen, or `SearchManager.launchAssist`
 * is unavailable.
 */
fun getGeminiLiveActionIntent(context: Context): Intent {
    if (!com.pixel.intelligentsearch.feature.gemini.GeminiOverlayHandoff.canLaunchFloatingLive(context)) {
        return geminiLiveFallbackIntent(context)
    }
    return Intent(context, WidgetActivity::class.java).apply {
        action = "com.pixel.intelligentsearch.LAUNCH_GEMINI_OVERLAY"
        putExtra("launch_gemini_overlay", true)
        putExtra(EXTRA_LAUNCH_GEMINI_LIVE, true)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION)
    }
}

private fun geminiLiveFallbackIntent(context: Context): Intent {
    val prefs = com.pixel.intelligentsearch.core.data.SettingsManager.storedPrefs(context)
    if (com.pixel.intelligentsearch.core.security.NetworkPolicy.torSelected(prefs)) {
        return torUrlIntent(context, "https://gemini.google.com/app") ?: getGeminiSearchIntent(context)
    }
    val geminiApp = runCatching {
        context.packageManager.getLaunchIntentForPackage(GoogleApps.GEMINI_APP)
    }.getOrNull()
    if (geminiApp != null) {
        return geminiApp.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    return getGeminiSearchIntent(context).putExtra(
        com.pixel.intelligentsearch.feature.gemini.GeminiOverlayActivity.EXTRA_START_VOICE,
        true
    )
}

/** Opens the new Material You floating Gemini pill overlay anchored at the bottom of the screen. */
fun getGeminiSearchIntent(context: Context): Intent {
    return Intent(context, com.pixel.intelligentsearch.feature.gemini.GeminiOverlayActivity::class.java).apply {
        action = "com.pixel.intelligentsearch.OPEN_GEMINI_PILL_OVERLAY"
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION)
    }
}

fun getShortcutIntent(context: Context, shortcut: String): Intent {
    return when (shortcut) {
        "Voice Search" -> getVoiceSearchIntent(context)
        "Live" -> getGeminiLiveActionIntent(context)
        "Assistant", "Gemini" -> getVoiceActionIntent(context)
        "Search" -> getGeminiSearchIntent(context)
        "Song Search", "Now Playing" -> getNowPlayingIntent(context)
        "Google Lens" -> getLensSearchIntent(context)
        "Translate (text)" -> torUrlIntent(context, GoogleTranslate.WEB_HOME)
            ?: context.packageManager.getLaunchIntentForPackage(GoogleTranslate.PACKAGE)
            ?: com.pixel.intelligentsearch.core.security.CustomSearchUrl.browsableViewIntent(GoogleTranslate.WEB_HOME.toUri())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        "Translate (camera)" -> getLensTranslateIntent(context)
        "Weather" -> getCustomIntentOrDefault(context, "Weather") {
            torTopicSearch(context, "Weather")?.let { return@getCustomIntentOrDefault it }
            val intentWeatherApp = context.packageManager.getLaunchIntentForPackage("com.google.android.apps.weather")
            if (intentWeatherApp != null) {
                intentWeatherApp.apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            } else {
                val intentSearchWeather = Intent(Intent.ACTION_VIEW).apply {
                    setClassName(GoogleApps.GOOGLE_APP, GoogleApps.WEATHER_ACTIVITY)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                if (context.packageManager.resolveActivityCompat(intentSearchWeather) != null) {
                    intentSearchWeather
                } else {
                    // Any browser: the Google app is already known to be missing by this point.
                    com.pixel.intelligentsearch.core.security.CustomSearchUrl.browsableViewIntent("https://google.com/search?q=weather".toUri())
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
        }
        "Sports" -> getCustomIntentOrDefault(context, "Sports") {
            torTopicSearch(context, "Sports")?.let { return@getCustomIntentOrDefault it }
            val intent = Intent(Intent.ACTION_WEB_SEARCH).apply {
                putExtra("query", "Sports")
                setPackage(GoogleApps.GOOGLE_APP)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (context.packageManager.resolveActivityCompat(intent) != null) {
                intent
            } else {
                com.pixel.intelligentsearch.core.security.CustomSearchUrl.browsableViewIntent("https://www.google.com/search?q=Sports".toUri())
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        "Dictionary" -> getCustomIntentOrDefault(context, "Dictionary") {
            torTopicSearch(context, "Dictionary")?.let { return@getCustomIntentOrDefault it }
            val intent = context.packageManager.getLaunchIntentForPackage("com.google.android.apps.books")
            if (intent != null) {
                intent.apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            } else {
                playStorePage(context, "com.google.android.apps.books")
            }
        }
        "Homework" -> {
            torTopicSearch(context, "Homework")?.let { return it }
            val pm = context.packageManager
            val intent = pm.getLaunchIntentForPackage("com.google.android.apps.labs.language.tailwind")
            intent?.apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                ?: playStorePage(context, "com.google.android.apps.labs.language.tailwind")
        }
        "Finance" -> torTopicSearch(context, "Finance")
            ?: com.pixel.intelligentsearch.core.security.CustomSearchUrl.browsableViewIntent("https://www.google.com/finance".toUri())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        "Saved" -> torUrlIntent(context, "https://google.com/save")
            ?: com.pixel.intelligentsearch.core.security.CustomSearchUrl.browsableViewIntent("https://google.com/save".toUri())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        "News" -> torTopicSearch(context, "News")
            ?: com.pixel.intelligentsearch.core.security.CustomSearchUrl.browsableViewIntent("https://news.google.com".toUri())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        "Calculator" -> getCalculatorIntent(context)
        "Discover" -> getDiscoverIntent(context)
        "Discover Page" -> getDiscoverPageIntent(context)
        "Voice Nebula" -> Intent(context, VoiceNebulaActivity::class.java)
        else -> getLensSearchIntent(context)
    }
}

/**
 * With Tor as the search engine, the shortcuts that would open Google's pages or apps (News, Sports, Finance, Weather)
 * search their [topic] through Tor Browser instead, as the bar's web searches do, so nothing goes around Tor; without
 * Tor Browser they open its Play Store page. Null when Tor isn't the engine.
 */
internal fun torTopicSearch(
    context: Context,
    topic: String,
    prefs: android.content.SharedPreferences = com.pixel.intelligentsearch.core.data.SettingsManager.storedPrefs(context)
): Intent? {
    if (!com.pixel.intelligentsearch.core.security.NetworkPolicy.torSelected(prefs)) return null
    return torSearchOrInstallIntent(context, topic)
}

/** Opens [topic] in Tor Browser, or offers Tor Browser's Play Store page when it isn't installed. */
internal fun torSearchOrInstallIntent(context: Context, topic: String): Intent =
    when (val launch = com.pixel.intelligentsearch.core.security.SafeWebLaunch.torSearch(context, topic)) {
        is com.pixel.intelligentsearch.core.security.SafeWebLaunch.Launch.Open -> launch.intent
        else -> Intent(
            Intent.ACTION_VIEW,
            "market://details?id=${com.pixel.intelligentsearch.core.security.SafeWebLaunch.TOR_BROWSER_PACKAGES.first()}".toUri()
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

/**
 * With Tor as the search engine, routes a web shortcut's [url] through Tor Browser only (or its Play Store page
 * when Tor Browser isn't installed). Null when Tor isn't the engine.
 */
internal fun torUrlIntent(context: Context, url: String): Intent? {
    val prefs = com.pixel.intelligentsearch.core.data.SettingsManager.storedPrefs(context)
    if (!com.pixel.intelligentsearch.core.security.NetworkPolicy.torSelected(prefs)) return null
    val engine = prefs.getString(
        com.pixel.intelligentsearch.core.data.SettingsManager.SEARCH_ENGINE.name,
        com.pixel.intelligentsearch.core.data.SettingsManager.SEARCH_ENGINE.default
    ).orEmpty()
    return when (val launch = com.pixel.intelligentsearch.core.security.SafeWebLaunch.forAddress(context, url, engine)) {
        is com.pixel.intelligentsearch.core.security.SafeWebLaunch.Launch.Open -> launch.intent
        is com.pixel.intelligentsearch.core.security.SafeWebLaunch.Launch.NeedsTorBrowser -> Intent(
            Intent.ACTION_VIEW,
            "market://details?id=${com.pixel.intelligentsearch.core.security.SafeWebLaunch.TOR_BROWSER_PACKAGES.first()}".toUri()
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        com.pixel.intelligentsearch.core.security.SafeWebLaunch.Launch.NotAWebAddress -> null
    }
}

/** The Calculator shortcut tells the search overlay to open with the number pad, ready to calculate as you type. */
const val EXTRA_CALCULATOR = "com.pixel.intelligentsearch.extra.CALCULATOR"

/**
 * The Calculator shortcut: the search overlay, which works sums out as they're typed (its math engine), opened with
 * the number pad (digits, + - * / and brackets) instead of the letters. The extra is honoured only through the
 * private WidgetActivity. With the overlay switched off it opens Google search like the bar does.
 */
fun getCalculatorIntent(context: Context): Intent =
    Intent(context, WidgetActivity::class.java).apply {
        action = ACTION_LAUNCH_CALCULATOR
        putExtra(EXTRA_CALCULATOR, true)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION)
    }

private const val ACTION_LAUNCH_CALCULATOR = "com.pixel.intelligentsearch.LAUNCH_CALCULATOR"

private fun resolveGoogleAppLaunchIntent(context: Context): Intent? {
    val useCache = !IS_ROBOLECTRIC_INTENTS
    val gen = widgetIntentCacheGeneration.get()
    if (useCache) {
        val entry = cachedGoogleAppLaunch
        if (entry != null && entry.generation == gen) {
            return entry.template?.let(::Intent)
        }
    }
    val resolved = context.packageManager.getLaunchIntentForPackage(GoogleApps.GOOGLE_APP)
        ?.apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
    if (useCache && widgetIntentCacheGeneration.get() == gen) {
        cachedGoogleAppLaunch = CachedWidgetIntent(gen, resolved?.let(::Intent))
    }
    return resolved
}

/** Whether the Discover shortcut can open Discover: the Google app is installed and can be opened. */
fun isDiscoverAvailable(context: Context): Boolean = resolveGoogleAppLaunchIntent(context) != null

/**
 * The Discover shortcut. Google publishes no intent for the Discover feed itself (launchers reach it through a
 * private overlay service only Google's launcher may bind), so this opens the Google app's main screen, whose home
 * tab is the Discover feed. Without the Google app it opens the app's Play Store page.
 */
fun getDiscoverIntent(context: Context): Intent =
    torTopicSearch(context, "News")
        ?: resolveGoogleAppLaunchIntent(context)
        ?: playStorePage(context, GoogleApps.GOOGLE_APP)

/**
 * Intelligent Search's own Discover page shortcut: opens [DiscoverActivity] directly without raising the keyboard,
 * working regardless of whether the Google app is installed or Tor is chosen as the search engine.
 */
fun getDiscoverPageIntent(context: Context): Intent =
    Intent(context, com.pixel.intelligentsearch.feature.search.DiscoverActivity::class.java).apply {
        action = com.pixel.intelligentsearch.feature.search.DiscoverActivity.ACTION_OPEN_DISCOVER
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION)
    }

/** The Play Store page of [packageName], for a shortcut whose app isn't installed. */
private fun playStorePage(context: Context, packageName: String): Intent {
    val url = "https://play.google.com/store/apps/details?id=$packageName"
    return torUrlIntent(context, url)
        ?: com.pixel.intelligentsearch.core.security.CustomSearchUrl.browsableViewIntent(url.toUri())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}

fun getCustomIntentOrDefault(context: Context, shortcut: String, defaultIntent: () -> Intent): Intent {
    val prefs = com.pixel.intelligentsearch.core.data.SettingsManager.storedPrefs(context)
    val customType = prefs.getString("${shortcut}_custom_type", "default")
    val customValue = prefs.getString("${shortcut}_custom_value", "")

    if (customType == "url" && !customValue.isNullOrEmpty()) {
        val trimmed = customValue.trim()
        if (com.pixel.intelligentsearch.core.security.CustomSearchUrl.isValidShortcutUrl(trimmed)) {
            val uri = customShortcutUri(trimmed)
            torUrlIntent(context, uri.toString())?.let { return it }
            return com.pixel.intelligentsearch.core.security.CustomSearchUrl.browsableViewIntent(uri)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    } else if (customType == "app" && !customValue.isNullOrEmpty() &&
        !com.pixel.intelligentsearch.core.security.NetworkPolicy.torSelected(prefs)
    ) {
        val launchIntent = context.packageManager.getLaunchIntentForPackage(customValue)
        if (launchIntent != null) {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return launchIntent
        }
    }

    return defaultIntent()
}

/**
 * The page a shortcut set to open a website opens. An address typed without a scheme opens over https. A scheme is
 * recognised however it was typed ("HTTPS://..."), and lower-cased, so it isn't taken for part of the address.
 */
internal fun customShortcutUri(address: String): Uri {
    val hasScheme = address.startsWith("http://", ignoreCase = true) || address.startsWith("https://", ignoreCase = true)
    return (if (hasScheme) address else "https://$address").toUri().normalizeScheme()
}

fun getNowPlayingIntent(context: Context): Intent {
    val torSelected = com.pixel.intelligentsearch.core.security.NetworkPolicy.torSelected(
        com.pixel.intelligentsearch.core.data.SettingsManager.storedPrefs(context)
    )
    if (torSelected) {
        resolveLocalNowPlayingIntent(context)?.let { return it }
        return torTopicSearch(context, "what song is this")
            ?: com.pixel.intelligentsearch.core.security.CustomSearchUrl.browsableViewIntent("https://www.google.com/search?q=what+song+is+this".toUri())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    val useCache = !IS_ROBOLECTRIC_INTENTS
    val gen = widgetIntentCacheGeneration.get()
    if (useCache) {
        val entry = cachedNowPlayingNonTor
        if (entry != null && entry.generation == gen && entry.template != null) {
            return Intent(entry.template)
        }
    }

    val resolved = resolveLocalNowPlayingIntent(context) ?: resolveCloudNowPlayingIntent(context)
    if (useCache && widgetIntentCacheGeneration.get() == gen) {
        cachedNowPlayingNonTor = CachedWidgetIntent(gen, Intent(resolved))
    }
    return resolved
}

private fun resolveLocalNowPlayingIntent(context: Context): Intent? {
    val useCache = !IS_ROBOLECTRIC_INTENTS
    val gen = widgetIntentCacheGeneration.get()
    if (useCache) {
        val entry = cachedNowPlayingLocal
        if (entry != null && entry.generation == gen) {
            return entry.template?.let(::Intent)
        }
    }

    val pm = context.packageManager
    val resolved: Intent? = run {
        // 1. Pixel Now Playing History via Android System Intelligence (ASI)
        try {
            val asHistoryWithPkg = Intent("com.google.android.as.NOW_PLAYING_HISTORY").apply {
                setPackage("com.google.android.as")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (pm.resolveActivityCompat(asHistoryWithPkg) != null) {
                return@run asHistoryWithPkg
            }

            val asHistoryGeneric = Intent("com.google.android.as.NOW_PLAYING_HISTORY").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (pm.resolveActivityCompat(asHistoryGeneric) != null) {
                return@run asHistoryGeneric
            }
        } catch (_: Throwable) {}

        // 2. Pixel Now Playing History via Settings Intelligence
        try {
            val settingsIntelligenceHistory = Intent("com.google.android.settings.intelligence.NOW_PLAYING_HISTORY").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (pm.resolveActivityCompat(settingsIntelligenceHistory) != null) {
                return@run settingsIntelligenceHistory
            }
        } catch (_: Throwable) {}

        // 3. Android System Settings: Now Playing Page
        try {
            val settingsNowPlaying = Intent("android.settings.NOW_PLAYING_SETTINGS").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (pm.resolveActivityCompat(settingsNowPlaying) != null) {
                return@run settingsNowPlaying
            }
        } catch (_: Throwable) {}

        // 4. Standalone Pixel Now Playing app
        try {
            val nowPlayingIntent = pm.getLaunchIntentForPackage("com.google.android.apps.pixel.nowplaying")?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (nowPlayingIntent != null) {
                return@run nowPlayingIntent
            }
        } catch (_: Throwable) {}

        null
    }

    if (useCache && widgetIntentCacheGeneration.get() == gen) {
        cachedNowPlayingLocal = CachedWidgetIntent(gen, resolved?.let(::Intent))
    }
    return resolved
}

private fun resolveCloudNowPlayingIntent(context: Context): Intent {
    val pm = context.packageManager

    // 5. Google Sound Search / Assistant Music Search
    try {
        val googleSoundSearchIntent = Intent("com.google.android.googlequicksearchbox.MUSIC_SEARCH").apply {
            setPackage(GoogleApps.GOOGLE_APP)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (pm.resolveActivityCompat(googleSoundSearchIntent) != null) {
            return googleSoundSearchIntent
        }

        val genericSoundSearchIntent = Intent("com.google.android.googlequicksearchbox.MUSIC_SEARCH").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (pm.resolveActivityCompat(genericSoundSearchIntent) != null) {
            return genericSoundSearchIntent
        }
    } catch (_: Throwable) {}

    // 6. External music recognition services (Shazam / SoundHound)
    try {
        val shazamIntent = pm.getLaunchIntentForPackage("com.shazam.android")?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (shazamIntent != null) {
            return shazamIntent
        }
    } catch (_: Throwable) {}

    try {
        val soundHoundIntent = pm.getLaunchIntentForPackage("com.melodis.midomiMusicIdentifier.freemium")?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (soundHoundIntent != null) {
            return soundHoundIntent
        }
    } catch (_: Throwable) {}

    // 7. Universal Google voice music search query
    return com.pixel.intelligentsearch.core.security.CustomSearchUrl.browsableViewIntent("https://www.google.com/search?q=what+song+is+this".toUri())
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}
