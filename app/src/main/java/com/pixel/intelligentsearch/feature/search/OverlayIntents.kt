package com.pixel.intelligentsearch.feature.search

import com.pixel.intelligentsearch.core.system.launchSafeIntent
import com.pixel.intelligentsearch.core.data.settings.get
import com.pixel.intelligentsearch.core.data.FileItem
import android.content.Intent
import android.net.Uri
import androidx.core.net.toUri
import android.os.Build
import android.content.Context
import com.pixel.intelligentsearch.core.data.*

@Suppress("DEPRECATION")
internal fun finishWithoutTransition(activity: android.app.Activity?) {
    if (activity != null && !activity.isFinishing) {
        activity.finishAndRemoveTask()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            activity.overrideActivityTransition(android.app.Activity.OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            activity.overridePendingTransition(0, 0)
        }
    }
}

internal fun isMediaStoreUri(uri: Uri): Boolean =
    uri.authority == android.provider.MediaStore.AUTHORITY && uri.pathSegments.firstOrNull() == "external"

/**
 * The intent that opens a file result as [choice] says: the system's "Open with" sheet, the phone's default app for
 * the type, or one app. Either way it carries read access to the file's content URI (the document or MediaStore URI
 * the index holds), so the app can open it without any storage permission of its own.
 */
internal fun buildOpenFileIntent(uri: String, mimeType: String, choice: OpenWithChoice): Intent {
    val parsed = uri.toUri()
    val view = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(parsed, mimeType)
        if (parsed.scheme == android.content.ContentResolver.SCHEME_CONTENT) {
            clipData = android.content.ClipData.newRawUri("", parsed)
        }
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    return when (choice) {
        OpenWithChoice.AskEveryTime -> openWithChooser(view)
        OpenWithChoice.DefaultApp -> view
        is OpenWithChoice.App -> view.setPackage(choice.packageName)
    }
}

/** The system's "Open with" sheet for [view]; the sheet passes the read grant on to the app picked. */
internal fun openWithChooser(view: Intent): Intent =
    Intent.createChooser(Intent(view).setPackage(null), null).apply {
        val uri = view.data
        if (uri != null && uri.scheme == android.content.ContentResolver.SCHEME_CONTENT) {
            clipData = android.content.ClipData.newRawUri("", uri)
        }
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

/**
 * The intent to open [file] with the app chosen for its type under Open Files With ([SettingsManager.FILES_OPEN_WITH]
 * in [prefs]). A chosen app that was uninstalled or doesn't open this file's type gives way to the "Open with" sheet.
 */
internal fun openFileIntent(
    pm: android.content.pm.PackageManager,
    prefs: android.content.SharedPreferences,
    file: FileItem,
    ownPackage: String? = null
): Intent {
    val group = FileTypes.groupOf(file)
    val choice = OpenWithChoice.parse(prefs[SettingsManager.FILES_OPEN_WITH.getValue(group)])
    val intent = buildOpenFileIntent(file.uri, FileTypes.mimeForOpening(file.name, file.mimeType), choice)
    if (choice is OpenWithChoice.App &&
        ((ownPackage != null && choice.packageName == ownPackage) || pm.queryIntentActivities(intent, 0).isEmpty())
    ) {
        return openWithChooser(intent)
    }
    return intent
}

/** Opens a file result (see [openFileIntent]); if that can't start, offers the "Open with" sheet instead. */
internal fun openFileResult(context: Context, prefs: android.content.SharedPreferences, file: FileItem): Boolean {
    val intent = openFileIntent(context.packageManager, prefs, file, ownPackage = context.packageName)
    val opened = launchSafeIntent(context, intent) ||
        (intent.action != Intent.ACTION_CHOOSER && launchSafeIntent(context, openWithChooser(intent)))
    if (!opened) {
        android.widget.Toast.makeText(context, "Couldn't open ${file.name}.", android.widget.Toast.LENGTH_SHORT).show()
    }
    return opened
}

/** Where a file result lives, e.g. "Documents/Taxes", or the picker label for chosen photos. */
internal fun fileLocationLabel(file: FileItem): String {
    val parent = file.path.substringBeforeLast('/', missingDelimiterValue = file.path)
        .removePrefix("/storage/emulated/0/")
        .removePrefix("/storage/emulated/0")
    return parent.ifBlank { "File" }
}

/** The system's own web search for [query], answered by whichever app handles it. */
internal fun systemWebSearchIntent(query: String): Intent = Intent(Intent.ACTION_WEB_SEARCH).apply {
    putExtra(android.app.SearchManager.QUERY, query)
    putExtra("query", query)
    // CLEAR_TOP, not CLEAR_TASK: a search must not wipe the search app's own task (Discover, Lens, earlier pages).
    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
}

/**
 * The system web search for [query] in another app, never this one: this app answers it as the search engine, so it
 * would only reopen with the query. Null when no other app searches the web.
 */
internal fun externalWebSearchIntent(context: Context, query: String): Intent? {
    val intent = systemWebSearchIntent(query)
    val handlers = context.packageManager.queryIntentActivities(intent, 0)
    val others = handlers.filter { it.activityInfo.packageName != context.packageName }
    if (others.isEmpty()) return null
    // Left to Android (the default app, or a choice) unless that choice could be this app.
    if (others.size == handlers.size) return intent
    return intent.setClassName(others.first().activityInfo.packageName, others.first().activityInfo.name)
}

/** What the user is told when nothing but this app could search the web. */
internal const val NO_WEB_SEARCH_APP_MESSAGE = "No app available to search the web."

/** The system web search addressed to no app, which this app answers too: sent to another one by name instead. */
private fun isAnyAppWebSearch(intent: Intent): Boolean =
    intent.action == Intent.ACTION_WEB_SEARCH && intent.component == null && intent.`package` == null

/**
 * Opens [intent], a web search for [query] from [webSearchLaunch], else the system web search in another app
 * ([externalWebSearchIntent]). False when neither opens, so the caller can say so; an intent this app would answer
 * itself counts as not opening, as it would only bring the search back. Every web search [webSearchLaunch] makes
 * opens through here, as its last resort is that same system web search.
 */
internal fun launchWebSearch(context: Context, intent: Intent, query: String): Boolean {
    if (!isAnyAppWebSearch(intent)) {
        val target = context.packageManager.resolveActivity(intent, 0)?.activityInfo?.packageName
        if (target != context.packageName && launchSafeIntent(context, intent)) return true
        // A search meant for Tor Browser goes nowhere else: another app would see the query and the user's address.
        if (intent.`package` in com.pixel.intelligentsearch.core.security.SafeWebLaunch.TOR_BROWSER_PACKAGES) return false
    }
    return externalWebSearchIntent(context, query)?.let { launchSafeIntent(context, it) } == true
}

/**
 * What [launchWebSearch] would open for [intent], decided before the search is asked for (a widget's tap is set up
 * when the widget is drawn): [intent] itself when another app answers it, else the system web search in another
 * app. Null when only this app would answer.
 */
internal fun webSearchTarget(context: Context, intent: Intent, query: String): Intent? {
    if (!isAnyAppWebSearch(intent)) {
        val target = context.packageManager.resolveActivity(intent, 0)?.activityInfo?.packageName
        if (target != null && target != context.packageName) return intent
        // A search meant for Tor Browser goes nowhere else: never fall back to a clearnet web search app.
        if (intent.`package` in com.pixel.intelligentsearch.core.security.SafeWebLaunch.TOR_BROWSER_PACKAGES) return null
    }
    return externalWebSearchIntent(context, query)
}

/**
 * How to search the web for [query] with the chosen engine. Named engines open in an app that can show them and
 * fall back to the system web search; a custom address is re-validated on every search (https only, browsable
 * activities only); Tor never falls back to a normal browser, it asks for Tor Browser instead. Open it with
 * [launchWebSearch] (or [webSearchTarget] ahead of time): this app answers the system web search too, so started
 * as is, that fallback would only reopen the search with the query.
 */
internal fun webSearchLaunch(context: Context, engine: String, customUrl: String, query: String): com.pixel.intelligentsearch.core.security.SafeWebLaunch.Launch {
    val safe = com.pixel.intelligentsearch.core.security.SafeWebLaunch
    if (com.pixel.intelligentsearch.core.security.NetworkPolicy.isTorEngine(engine)) return safe.torSearch(context, query)
    fun viewOrFallback(url: String): Intent {
        val view = Intent(Intent.ACTION_VIEW, url.toUri()).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        if (context.packageManager.resolveActivity(view, 0) != null) return view
        return externalWebSearchIntent(context, query) ?: systemWebSearchIntent(query)
    }
    val encoded = Uri.encode(query)
    fun googleSearch(): Intent {
        val google = systemWebSearchIntent(query).setPackage(com.pixel.intelligentsearch.core.system.GoogleApps.GOOGLE_APP)
        // Without the Google app the system web search would come back to this app, which answers it as the
        // search engine; open Google's results page instead.
        return if (context.packageManager.resolveActivity(google, 0) != null) google
        else viewOrFallback("https://www.google.com/search?q=$encoded")
    }
    val intent = when (engine) {
        // No valid address yet (Custom was just picked, or the address was cleared): search Google, as global search
        // does, rather than the system web search, which this app answers itself.
        "Custom" -> com.pixel.intelligentsearch.core.security.CustomSearchUrl.build(customUrl, query)?.let { uri ->
            com.pixel.intelligentsearch.core.security.CustomSearchUrl.browsableViewIntent(uri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
        } ?: googleSearch()
        "DuckDuckGo" -> viewOrFallback("https://duckduckgo.com/?q=$encoded")
        "Bing" -> viewOrFallback("https://www.bing.com/search?q=$encoded")
        else -> googleSearch()
    }
    return com.pixel.intelligentsearch.core.security.SafeWebLaunch.Launch.Open(intent)
}

/**
 * Searches [packageName] for [query] from its quick-app pill: Chrome, Maps, YouTube and the Play Store get their own
 * search, Contacts and Files open (or pick) directly, and any other app gets its exported search activity if it has
 * one, else just opens. Null when the app can't be opened at all.
 */
internal fun quickAppSearchIntent(context: Context, packageName: String, query: String): Intent? {
    val pm = context.packageManager
    val flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
    val encoded = Uri.encode(query)
    // An AI assistant's pill asks it the query: in its app through its own address (or Gemini's shared text).
    com.pixel.intelligentsearch.core.bangs.AiAssistants.forPackage(packageName)?.let { assistant ->
        return com.pixel.intelligentsearch.core.bangs.AiAssistants.launchIntent(context, assistant, query).addFlags(flags)
    }
    return when (packageName) {
        "com.android.chrome" -> if (com.pixel.intelligentsearch.core.security.NetworkPolicy.torSelected(SettingsManager.storedPrefs(context))) {
            // With Tor as the engine the query goes only through Tor Browser, as every web search does; without it
            // Chrome just opens, and the query isn't sent anywhere.
            (com.pixel.intelligentsearch.core.security.SafeWebLaunch.torSearch(context, query)
                as? com.pixel.intelligentsearch.core.security.SafeWebLaunch.Launch.Open)?.intent
                ?: pm.getLaunchIntentForPackage(packageName)
        } else {
            // The chosen engine's results page, as every other web search opens; when its search isn't a web address
            // Chrome can show (Google's goes to the Google app), Chrome shows Google's results page.
            val prefs = SettingsManager.storedPrefs(context)
            val engineUrl = (webSearchLaunch(context, prefs[SettingsManager.SEARCH_ENGINE], prefs[SettingsManager.CUSTOM_SEARCH_ENGINE_URL], query)
                as? com.pixel.intelligentsearch.core.security.SafeWebLaunch.Launch.Open)?.intent
                ?.takeIf { it.action == Intent.ACTION_VIEW }?.data?.takeIf { it.scheme == "https" }
            Intent(Intent.ACTION_VIEW, engineUrl ?: "https://google.com/search?q=$encoded".toUri()).setPackage(packageName)
        }
        "com.google.android.apps.maps" -> Intent(Intent.ACTION_VIEW, "geo:0,0?q=$encoded".toUri()).setPackage(packageName)
        "com.google.android.youtube" -> Intent(Intent.ACTION_SEARCH).setPackage(packageName).putExtra("query", query)
        // Other stores answer market:// links too; the pill is the Play Store's.
        "com.android.vending" -> Intent(Intent.ACTION_VIEW, "market://search?q=$encoded".toUri()).setPackage(packageName)
        "com.google.android.contacts" -> pm.getLaunchIntentForPackage(packageName)
            ?: Intent(Intent.ACTION_PICK).apply { type = android.provider.ContactsContract.Contacts.CONTENT_TYPE }
        "com.google.android.apps.nbu.files" -> pm.getLaunchIntentForPackage(packageName)
            ?: Intent(Intent.ACTION_GET_CONTENT).apply { type = "*/*" }
        else -> {
            val search = Intent(Intent.ACTION_SEARCH).setPackage(packageName).putExtra("query", query)
            if (pm.queryIntentActivities(search, 0).any { it.activityInfo.exported }) search
            else pm.getLaunchIntentForPackage(packageName)
        }
    }?.addFlags(flags)
}
