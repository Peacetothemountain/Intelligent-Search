package com.pixel.intelligentsearch.feature.gemini

import com.pixel.intelligentsearch.core.util.isRobolectricTest
import android.app.SearchManager
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import androidx.annotation.VisibleForTesting
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import com.pixel.intelligentsearch.core.ai.AiProvider
import com.pixel.intelligentsearch.core.bangs.AiAssistants
import com.pixel.intelligentsearch.core.security.CustomSearchUrl
import com.pixel.intelligentsearch.core.system.GoogleApps
import com.pixel.intelligentsearch.core.system.SystemAssistantBridge
import com.pixel.intelligentsearch.core.system.launchSafeIntent
import com.pixel.intelligentsearch.core.util.queryIntentActivitiesCompat
import java.lang.reflect.Method

/**
 * Intent builders and strictly external hand-offs for every Gemini function exposed by the floating
 * pill overlay, official Gemini Voice / Ask bars, and official Gemini `+` attachment & tools bottom sheet.
 */
internal object GeminiOverlayHandoff {

    private const val TAG = "GeminiOverlayHandoff"
    private const val GOOGLE_DRIVE_PACKAGE = "com.google.android.apps.docs"
    private const val GOOGLE_MAPS_PACKAGE = "com.google.android.apps.maps"
    private const val GEMINI_ENTRY_ACTIVITY = "com.google.android.apps.bard.shellapp.BardEntryPointActivity"
    private const val GOOGLE_LENS_URI = "googleapp://lens"
    private const val GEMINI_WEB_URL = "https://gemini.google.com/app"
    private const val LAUNCH_INTENT_CACHE_TTL_MS = 15_000L
    private val IS_ROBOLECTRIC: Boolean = isRobolectricTest

    internal const val EXTRA_INVOCATION_TYPE = "invocation_type"
    internal const val EXTRA_INVOCATION_TIME_MS = "invocation_time_ms"

    /**
     * `AssistUtils.INVOCATION_TYPE_GESTURE` (`1`).
     * Inside AGSA's `VoiceInteractionSession.onShow(Bundle, int)`, `invocation_type = 1` opens
     * Google's floating Ask Gemini voice overlay over the current screen, immediately listening and
     * executing the spoken query directly inside Gemini.
     */
    internal const val INVOCATION_TYPE_GESTURE = 1

    /**
     * `AssistUtils.INVOCATION_TYPE_POWER_BUTTON_LONG_PRESS` (`6`).
     * Inside AGSA's `VoiceInteractionSession.onShow(Bundle, int)`, `invocation_type = 6` routes to
     * `FloatyActivity` in `ConversationMode` directly when the power button is configured for Live,
     * and otherwise opens Google's floating Ask Gemini bar.
     */
    internal const val INVOCATION_TYPE_POWER_BUTTON_LONG_PRESS = 6

    private class LaunchIntentCacheEntry(
        val appContextRef: java.lang.ref.WeakReference<Context>,
        val intent: Intent?,
        val timestampMs: Long
    )

    private val cachedLaunchIntents = java.util.concurrent.ConcurrentHashMap<String, LaunchIntentCacheEntry>()

    @VisibleForTesting
    internal var launchAssistOverride: ((Bundle) -> Boolean)? = null

    @VisibleForTesting
    internal var launchAssistAvailableOverride: Boolean? = null

    internal val CREATION_TOOL_PREFIXES = listOf(
        "Create an image of ",
        "Create a video of ",
        "Create music: ",
        "Canvas: "
    )

    /** True when [prompt] targets a Gemini creation tool that requires the full Gemini app rather than text REST. */
    fun requiresGeminiApp(prompt: String): Boolean {
        val trimmed = prompt.trimStart()
        return CREATION_TOOL_PREFIXES.any { trimmed.startsWith(it, ignoreCase = true) }
    }

    /** Replaces any existing creation-tool prefix on [existing] with [prefix], preserving user-typed text. */
    fun applyToolPrefix(existing: String, prefix: String): String {
        var stripped = existing.trimStart()
        for (known in CREATION_TOOL_PREFIXES) {
            if (stripped.startsWith(known, ignoreCase = true)) {
                stripped = stripped.substring(known.length).trimStart()
                break
            }
        }
        return if (stripped.isEmpty()) prefix else "$prefix$stripped"
    }

    /** Appends [spoken] words onto [existing] prompt text (e.g. a selected creation tool prefix) cleanly. */
    fun mergeVoiceTranscript(existing: String, spoken: String): String {
        val cleanSpoken = spoken.trim()
        if (cleanSpoken.isEmpty()) return existing
        val cleanExisting = existing.trimEnd()
        if (cleanExisting.isEmpty()) return cleanSpoken
        return "$cleanExisting $cleanSpoken"
    }

    /**
     * Builds an intent to ask Gemini [prompt] (opens the Gemini app with the prompt shared when installed,
     * else Gemini on the web).
     */
    fun textIntent(context: Context, prompt: String): Intent =
        AiAssistants.launchIntent(context, AiAssistants.GEMINI, prompt.trim())

    /**
     * Builds an intent that shares an attached photo, video or document [uri] (with optional [prompt] text)
     * directly to the Gemini app when it accepts the MIME type, falling back to Android's share chooser.
     * Sets [ClipData] alongside [Intent.FLAG_GRANT_READ_URI_PERMISSION] so Android 11–17 reliably forwards
     * temporary read access for `PickVisualMedia` and `OpenDocument` URIs.
     */
    fun attachmentIntent(context: Context, uri: Uri, mimeType: String?, prompt: String = ""): Intent {
        val resolvedMime = mimeType?.takeIf { it.isNotBlank() } ?: "*/*"
        val direct = Intent(Intent.ACTION_SEND).apply {
            type = resolvedMime
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri("", uri)
            if (prompt.isNotBlank()) putExtra(Intent.EXTRA_TEXT, prompt.trim())
            setPackage(GoogleApps.GEMINI_APP)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val directMatches = runCatching { context.packageManager.queryIntentActivitiesCompat(direct) }
            .getOrDefault(emptyList())
            .filter { isLaunchableExternal(context, it.activityInfo) }
        if (directMatches.isNotEmpty()) {
            if (directMatches.size > 1 && directMatches.any { it.activityInfo?.name == GEMINI_ENTRY_ACTIVITY }) {
                direct.setClassName(GoogleApps.GEMINI_APP, GEMINI_ENTRY_ACTIVITY)
            }
            return direct
        }

        val generic = Intent(Intent.ACTION_SEND).apply {
            type = resolvedMime
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri("", uri)
            if (prompt.isNotBlank()) putExtra(Intent.EXTRA_TEXT, prompt.trim())
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(generic, "Ask Gemini with attachment").apply {
            clipData = ClipData.newRawUri("", uri)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    /** Opens Google Gemini with [prompt] (or opens Gemini itself if blank). */
    fun openText(context: Context, prompt: String): Boolean {
        val trimmed = prompt.trim()
        val prefs = com.pixel.intelligentsearch.core.data.SettingsManager.storedPrefs(context)
        if (com.pixel.intelligentsearch.core.security.NetworkPolicy.torSelected(prefs)) {
            return openWebViaTor(context, AiAssistants.webUri(AiAssistants.GEMINI, trimmed).toString(), prefs)
        }
        if (trimmed.isEmpty()) {
            val launch = cachedLaunchIntentForPackage(context, GoogleApps.GEMINI_APP)
                ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (launch != null) {
                if (launchSafeIntent(context, launch)) return true
                cachedLaunchIntents.remove(GoogleApps.GEMINI_APP)
            }
            val agsaApp = agsaGeminiAppIntent()
            if (resolvesExternalExported(context, agsaApp) && launchSafeIntent(context, agsaApp)) return true
            return launchSafeIntent(context, textIntent(context, ""))
        }
        val geminiInstalled = cachedLaunchIntentForPackage(context, GoogleApps.GEMINI_APP) != null
        if (!geminiInstalled) {
            // Fallback to AGSA's exported ProcessTextGatewayActivity when standalone Bard shell isn't installed.
            val processText = Intent(Intent.ACTION_PROCESS_TEXT).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_PROCESS_TEXT, trimmed)
                putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true)
                setPackage(GoogleApps.GOOGLE_APP)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (resolvesExternalExported(context, processText) && launchSafeIntent(context, processText)) return true
            val agsaApp = agsaGeminiAppIntent()
            if (resolvesExternalExported(context, agsaApp) && launchSafeIntent(context, agsaApp)) return true
        }
        return launchSafeIntent(context, textIntent(context, trimmed))
    }

    /** Opens [provider]'s assistant app (or web page, routed through Tor Browser under Tor) with [prompt]. */
    fun openProviderText(context: Context, provider: AiProvider, prompt: String): Boolean {
        if (provider == AiProvider.GEMINI) return openText(context, prompt)
        return launchSafeIntent(context, AiAssistants.launchIntent(context, provider.assistant, prompt.trim()))
    }

    /** Opens an http(s) [url] safely through [SafeWebLaunch.forAddress], strictly isolating Tor Browser under Tor. */
    fun openSafeWebUrl(context: Context, url: String): Boolean {
        val trimmed = url.trim()
        if (!trimmed.startsWith("https://", ignoreCase = true) && !trimmed.startsWith("http://", ignoreCase = true)) {
            return false
        }
        val prefs = com.pixel.intelligentsearch.core.data.SettingsManager.storedPrefs(context)
        val engine = prefs.getString(
            com.pixel.intelligentsearch.core.data.SettingsManager.SEARCH_ENGINE.name,
            com.pixel.intelligentsearch.core.data.SettingsManager.SEARCH_ENGINE.default
        ).orEmpty()
        val launch = com.pixel.intelligentsearch.core.security.SafeWebLaunch.forAddress(context, trimmed, engine)
        return launch is com.pixel.intelligentsearch.core.security.SafeWebLaunch.Launch.Open &&
            launchSafeIntent(context, launch.intent)
    }

    /** Shares [uri] (+ optional [prompt]) into Gemini (blocked when Tor is the search engine). */
    fun openAttachment(context: Context, uri: Uri, mimeType: String?, prompt: String = ""): Boolean {
        if (com.pixel.intelligentsearch.core.security.NetworkPolicy.torSelected(
                com.pixel.intelligentsearch.core.data.SettingsManager.storedPrefs(context)
            )
        ) return false
        return launchSafeIntent(context, attachmentIntent(context, uri, mimeType, prompt))
    }

    /** Opens Google Lens / camera search if installed (local camera only under Tor), else system still camera. */
    fun openCameraOrLens(context: Context): Boolean {
        val tor = com.pixel.intelligentsearch.core.security.NetworkPolicy.torSelected(
            com.pixel.intelligentsearch.core.data.SettingsManager.storedPrefs(context)
        )
        if (!tor) {
            GoogleApps.lensIntent(context)?.let { intent ->
                if (launchSafeIntent(context, intent)) return true
            }
            val lensDeepLink = Intent(Intent.ACTION_VIEW, GOOGLE_LENS_URI.toUri())
                .setPackage(GoogleApps.GOOGLE_APP)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (resolvesExternalExported(context, lensDeepLink) && launchSafeIntent(context, lensDeepLink)) return true
        }
        val camera = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (resolvesExternalExported(context, camera) && launchSafeIntent(context, camera)) return true
        return false
    }

    /** Opens Google Drive app if installed, else Drive on the web (Tor Browser only when Tor is selected). */
    fun openDrive(context: Context): Boolean {
        val prefs = com.pixel.intelligentsearch.core.data.SettingsManager.storedPrefs(context)
        if (com.pixel.intelligentsearch.core.security.NetworkPolicy.torSelected(prefs)) {
            return openWebViaTor(context, "https://drive.google.com", prefs)
        }
        val driveApp = cachedLaunchIntentForPackage(context, GOOGLE_DRIVE_PACKAGE)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (driveApp != null) {
            if (launchSafeIntent(context, driveApp)) return true
            cachedLaunchIntents.remove(GOOGLE_DRIVE_PACKAGE)
        }
        val web = CustomSearchUrl.browsableViewIntent("https://drive.google.com".toUri())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return launchSafeIntent(context, web)
    }

    /** Opens Google Maps if installed, else Maps on the web (Tor Browser only when Tor is selected). */
    fun openMaps(context: Context): Boolean {
        val prefs = com.pixel.intelligentsearch.core.data.SettingsManager.storedPrefs(context)
        if (com.pixel.intelligentsearch.core.security.NetworkPolicy.torSelected(prefs)) {
            return openWebViaTor(context, "https://maps.google.com", prefs)
        }
        val mapsApp = cachedLaunchIntentForPackage(context, GOOGLE_MAPS_PACKAGE)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (mapsApp != null) {
            if (launchSafeIntent(context, mapsApp)) return true
            cachedLaunchIntents.remove(GOOGLE_MAPS_PACKAGE)
        }
        val web = CustomSearchUrl.browsableViewIntent("https://maps.google.com".toUri())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return launchSafeIntent(context, web)
    }

    private fun openWebViaTor(context: Context, url: String, prefs: android.content.SharedPreferences): Boolean {
        val engine = prefs.getString(
            com.pixel.intelligentsearch.core.data.SettingsManager.SEARCH_ENGINE.name,
            com.pixel.intelligentsearch.core.data.SettingsManager.SEARCH_ENGINE.default
        ).orEmpty()
        val launch = com.pixel.intelligentsearch.core.security.SafeWebLaunch.forAddress(context, url, engine)
        return launch is com.pixel.intelligentsearch.core.security.SafeWebLaunch.Launch.Open &&
            launchSafeIntent(context, launch.intent)
    }

    /**
     * Builds the `SearchManager.launchAssist` arguments that instruct AGSA's `VoiceInteractionSession`
     * to open Google's floating Ask Gemini voice overlay over the current screen (`invocation_type = 1`),
     * listening immediately and executing the spoken Gemini search directly.
     */
    internal fun buildGeminiVoiceAssistBundle(
        invocationTimeMs: Long = SystemClock.elapsedRealtime()
    ): Bundle = Bundle().apply {
        putInt(EXTRA_INVOCATION_TYPE, INVOCATION_TYPE_GESTURE)
        putLong(EXTRA_INVOCATION_TIME_MS, invocationTimeMs)
    }

    /**
     * Builds the `SearchManager.launchAssist` arguments that instruct AGSA's `VoiceInteractionSession`
     * to open `FloatyActivity` directly in `RobinRouterArgs$Floaty$ConversationMode` (the official
     * floating blue-and-black Gemini Live capsule overlay).
     */
    internal fun buildGeminiLiveAssistBundle(
        invocationTimeMs: Long = SystemClock.elapsedRealtime()
    ): Bundle = Bundle().apply {
        putInt(EXTRA_INVOCATION_TYPE, INVOCATION_TYPE_POWER_BUTTON_LONG_PRESS)
        putLong(EXTRA_INVOCATION_TIME_MS, invocationTimeMs)
    }

    /**
     * Whether Google's floating Gemini voice overlay (`SearchManager.launchAssist` with
     * `invocation_type = 1`) can be invoked right now: requires another app (neither
     * Intelligent Search nor "None") to hold `ROLE_ASSISTANT` and `SearchManager.launchAssist(Bundle)`
     * to be available.
     */
    fun canLaunchFloatingVoice(context: Context): Boolean = canLaunchFloatingLive(context)

    /**
     * Whether Google's floating Gemini Live overlay (`SearchManager.launchAssist` with
     * `invocation_type = 6`) can be invoked right now: requires another app (neither
     * Intelligent Search nor "None") to hold `ROLE_ASSISTANT` and `SearchManager.launchAssist(Bundle)`
     * to be available.
     */
    fun canLaunchFloatingLive(context: Context): Boolean {
        if (assistantBlocked(context)) return false
        launchAssistAvailableOverride?.let { return it }
        if (launchAssistOverride != null) return true
        val searchManager = context.getSystemService(Context.SEARCH_SERVICE) as? SearchManager
        return launchAssistMethod(searchManager) != null
    }

    /**
     * Launches Google's official floating Gemini voice overlay (`SearchManager.launchAssist` with
     * `invocation_type = 1`) over the current screen so Google's Gemini listens and executes the
     * spoken query directly without dropping into an unsubmitted full-screen Gemini draft.
     */
    fun openGeminiVoice(context: Context): Boolean =
        invokeFloatingAssist(context, buildGeminiVoiceAssistBundle(), "floating Gemini voice")

    /**
     * Launches Google's official floating Gemini Live overlay (`FloatyActivity` in `ConversationMode`,
     * with the floating blue-and-black Live capsule over the current screen) via
     * `SearchManager.launchAssist` (`invocation_type = 6`).
     *
     * Never falls back to any exported Gemini or AGSA Activity/deep link (`VisualInterpreterShortcutActivity`,
     * `BardEntryPointActivity`, `?target=live`, `MainActivity`, or web), because every exported Activity
     * opens the full-screen Gemini app (`preferFloaty = false`), and never uses `invocation_type = 1`
     * (which reopens the corner-swipe `Ask Gemini` bar).
     */
    fun openGeminiLive(context: Context): Boolean =
        invokeFloatingAssist(context, buildGeminiLiveAssistBundle(), "floating Gemini Live")

    private fun invokeFloatingAssist(context: Context, args: Bundle, label: String): Boolean {
        if (com.pixel.intelligentsearch.core.security.NetworkPolicy.torSelected(
                com.pixel.intelligentsearch.core.data.SettingsManager.storedPrefs(context)
            )
        ) return false
        if (assistantBlocked(context)) {
            return false
        }
        if (launchAssistAvailableOverride == false) {
            return false
        }
        launchAssistOverride?.let { override ->
            return override(args)
        }
        return try {
            val searchManager = context.getSystemService(Context.SEARCH_SERVICE) as? SearchManager
            val launchAssist = launchAssistMethod(searchManager) ?: return false
            launchAssist.invoke(searchManager, args)
            true
        } catch (e: Throwable) {
            Log.w(TAG, "SearchManager.launchAssist for $label failed", e)
            false
        }
    }

    /**
     * Launches Google's floating Gemini Live overlay when available ([canLaunchFloatingLive]),
     * falling back cleanly to opening the Gemini app (or Gemini on the web) whenever Intelligent
     * Search holds `ROLE_ASSISTANT`, no assistant is configured, or `SearchManager.launchAssist`
     * is unavailable or fails. Still blocked when Tor is selected as the search engine.
     */
    fun openGeminiLiveOrFallback(context: Context): Boolean {
        if (com.pixel.intelligentsearch.core.security.NetworkPolicy.torSelected(
                com.pixel.intelligentsearch.core.data.SettingsManager.storedPrefs(context)
            )
        ) return false
        if (canLaunchFloatingLive(context) && openGeminiLive(context)) {
            return true
        }
        return openText(context, "")
    }

    /** Launches Google's official floating Gemini Live overlay over the current screen. */
    fun openScreenContext(context: Context): Boolean = openGeminiLive(context)

    private fun launchAssistMethod(searchManager: SearchManager?): Method? =
        SystemAssistantBridge.launchAssistMethod(searchManager)

    private fun cachedLaunchIntentForPackage(context: Context, packageName: String): Intent? {
        val appCtx = context.applicationContext ?: context
        if (!IS_ROBOLECTRIC) {
            val now = SystemClock.elapsedRealtime()
            cachedLaunchIntents[packageName]?.let { entry ->
                if (entry.appContextRef.get() === appCtx && (now - entry.timestampMs) in 0..LAUNCH_INTENT_CACHE_TTL_MS) {
                    return entry.intent?.let { Intent(it) }
                }
            }
        }
        val resolved = runCatching { context.packageManager.getLaunchIntentForPackage(packageName) }.getOrNull()
        if (!IS_ROBOLECTRIC) {
            cachedLaunchIntents[packageName] = LaunchIntentCacheEntry(
                appContextRef = java.lang.ref.WeakReference(appCtx),
                intent = resolved?.let { Intent(it) },
                timestampMs = SystemClock.elapsedRealtime()
            )
        }
        return resolved
    }

    private fun agsaGeminiAppIntent(): Intent =
        Intent(Intent.ACTION_VIEW, GEMINI_WEB_URL.toUri())
            .addCategory(Intent.CATEGORY_BROWSABLE)
            .setPackage(GoogleApps.GOOGLE_APP)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun resolvesExternalExported(context: Context, intent: Intent): Boolean = runCatching {
        if (intent.`package` == context.packageName || intent.component?.packageName == context.packageName) {
            return false
        }
        val component = intent.component
        if (component != null) {
            val directInfo = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    context.packageManager.getActivityInfo(component, PackageManager.ComponentInfoFlags.of(0L))
                } else {
                    @Suppress("DEPRECATION")
                    context.packageManager.getActivityInfo(component, 0)
                }
            }.getOrNull()
            if (directInfo != null) return isLaunchableExternal(context, directInfo)
        }
        context.packageManager.queryIntentActivitiesCompat(intent).any { info ->
            isLaunchableExternal(context, info.activityInfo)
        }
    }.getOrDefault(false)

    private fun isLaunchableExternal(context: Context, activityInfo: android.content.pm.ActivityInfo?): Boolean {
        if (activityInfo == null || !activityInfo.exported || activityInfo.packageName == context.packageName) {
            return false
        }
        val requiredPerm = activityInfo.permission
        return requiredPerm.isNullOrEmpty() ||
            ContextCompat.checkSelfPermission(context, requiredPerm) == PackageManager.PERMISSION_GRANTED
    }

    private fun assistantBlocked(context: Context): Boolean {
        val state = SystemAssistantBridge.assistantRoleState(
            context = context,
            bypassCache = launchAssistOverride != null || launchAssistAvailableOverride != null
        )
        if (state.holdsAssistantRole || state.noAssistantChosen) return true
        if (state.activeAssistantPackage != null && state.activeAssistantPackage != GoogleApps.GOOGLE_APP) {
            return true
        }
        if (state.activeVoiceInteractionPackage != null && state.activeVoiceInteractionPackage != GoogleApps.GOOGLE_APP) {
            return true
        }
        if (!IS_ROBOLECTRIC) {
            if (state.activeAssistantPackage != GoogleApps.GOOGLE_APP) return true
            val googleEnabled = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    context.packageManager.getApplicationInfo(
                        GoogleApps.GOOGLE_APP,
                        PackageManager.ApplicationInfoFlags.of(0L)
                    ).enabled
                } else {
                    @Suppress("DEPRECATION")
                    context.packageManager.getApplicationInfo(GoogleApps.GOOGLE_APP, 0).enabled
                }
            }.getOrDefault(false)
            if (!googleEnabled) return true
        }
        return false
    }
}
