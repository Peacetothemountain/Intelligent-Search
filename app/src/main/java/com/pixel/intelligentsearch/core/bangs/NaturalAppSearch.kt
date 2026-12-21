package com.pixel.intelligentsearch.core.bangs

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.net.toUri
import com.pixel.intelligentsearch.core.security.CustomSearchUrl
import java.util.Locale

/**
 * Zero-syntax in-app search detection and Google Play fallback matching.
 *
 * Lets everyday users type natural phrases like `"youtube sourdough"`, `"amazon usb c"`,
 * `"google maps coffee"`, or `"spotify focus"` without memorizing `!` bang symbols, while
 * strictly avoiding false positives on common English words (`"a cat"`, `"play jazz"`, `"maps of europe"`)
 * and installed multi-word app names (`"YouTube Music"`, `"Amazon Prime"`).
 *
 * Engineered by NG Designs.
 */
object NaturalAppSearch {

    private data class BuiltInAlias(
        val phrase: String,
        val canonicalPrefix: String,
        val targetPackage: String? = null,
        /**
         * True only for unambiguous brand names where typing `"<brand> <query>"` and pressing Enter
         * clearly intends searching that app when installed. Everyday/ambiguous words (`amazon`,
         * `gemini`, `claude`, `copilot`, `perplexity`) still show the 1-tap row, but stay tap-only
         * on Enter so queries like `"amazon rainforest"` or `"claude monet"` still search the web.
         */
        val unambiguousBrand: Boolean = true
    )

    /**
     * Multi-word phrases come first so `"google maps coffee"` matches before any shorter token.
     * Every alias is an app/service name (never 1–2 letter prefixes or common verbs like `"play"`
     * or `"ask"` that belong to MediaPlay or AI Answers).
     */
    private val BUILT_IN_ALIASES: List<BuiltInAlias> = listOf(
        BuiltInAlias("google maps", "!m", "com.google.android.apps.maps", unambiguousBrand = true),
        BuiltInAlias("google drive", "!d", "com.google.android.apps.docs", unambiguousBrand = true),
        BuiltInAlias("google play store", "!play", "com.android.vending", unambiguousBrand = true),
        BuiltInAlias("play store", "!play", "com.android.vending", unambiguousBrand = true),
        BuiltInAlias("google play", "!play", "com.android.vending", unambiguousBrand = true),
        BuiltInAlias("stack overflow", "!so", null, unambiguousBrand = false),
        BuiltInAlias("youtube", "!yt", "com.google.android.youtube", unambiguousBrand = true),
        BuiltInAlias("spotify", "!spot", "com.spotify.music", unambiguousBrand = true),
        BuiltInAlias("amazon", "!a", "com.amazon.mShop.android.shopping", unambiguousBrand = false),
        BuiltInAlias("reddit", "!r", "com.reddit.frontpage", unambiguousBrand = true),
        BuiltInAlias("wikipedia", "!w", "org.wikipedia", unambiguousBrand = true),
        BuiltInAlias("github", "!gh", "com.github.android", unambiguousBrand = true),
        BuiltInAlias("duckduckgo", "!ddg", "com.duckduckgo.mobile.android", unambiguousBrand = true),
        BuiltInAlias("chatgpt", "!gpt", "com.openai.chatgpt", unambiguousBrand = true),
        BuiltInAlias("perplexity", "!pplx", "ai.perplexity.app.android", unambiguousBrand = false),
        BuiltInAlias("gemini", "!gemini", "com.google.android.apps.bard", unambiguousBrand = false),
        BuiltInAlias("claude", "!claude", "com.anthropic.claude", unambiguousBrand = false),
        BuiltInAlias("copilot", "!copilot", "com.microsoft.copilot", unambiguousBrand = false)
    )

    /** Maps a searchable app's package name to its preferred natural search prefix for Best Match chips. */
    private val PACKAGE_TO_ALIAS: Map<String, BuiltInAlias> = buildMap {
        for (alias in BUILT_IN_ALIASES) {
            val pkg = alias.targetPackage ?: continue
            putIfAbsent(pkg, alias)
        }
    }

    private const val MIN_CUSTOM_NAME_LENGTH = 4
    private const val PLAY_STORE_PACKAGE = "com.android.vending"
    private const val MIN_PLAY_QUERY_LENGTH = 2
    private const val MAX_PLAY_QUERY_LENGTH = 36
    private const val MAX_PLAY_QUERY_WORDS = 3

    /**
     * Matches a natural `"<app/service> <query>"` phrase against currently enabled [availableBangs],
     * returning a [ParsedBangQuery] when the prefix is followed by a non-blank query.
     * Sets [ParsedBangQuery.autoLaunchOnEnter] to true only when the phrase is an unambiguous brand
     * AND its target app is installed according to [isPackageInstalled]; everyday words (`amazon`,
     * `gemini`, `claude`, `copilot`, `perplexity`) and custom shortcut names remain tap-only on Enter.
     */
    fun match(
        query: String,
        availableBangs: List<SearchBang>,
        isPackageInstalled: (String) -> Boolean = { false }
    ): ParsedBangQuery? {
        val trimmed = query.trim()
        if (trimmed.length < 5 || !trimmed[0].isLetterOrDigit()) return null
        if (availableBangs.isEmpty()) return null

        val lower = trimmed.lowercase(Locale.ROOT)
        // Require at least one space separator so single-word queries pay near-zero cost.
        if (lower.indexOf(' ') < 0) return null

        val byCanonical = HashMap<String, SearchBang>(availableBangs.size * 2)
        for (bang in availableBangs) {
            if (bang.isBuiltIn) {
                byCanonical.putIfAbsent(SearchBangManager.canonicalBuiltInPrefix(bang.displayPrefix), bang)
            }
        }

        for (alias in BUILT_IN_ALIASES) {
            val remainder = remainderAfterPhrase(trimmed, lower, alias.phrase) ?: continue
            // Treat bare "google play store" as the app's name rather than searching Play Store for "store".
            if (alias.phrase == "google play" && remainder.equals("store", ignoreCase = true)) continue
            val bang = byCanonical[alias.canonicalPrefix] ?: continue
            val targetPkg = alias.targetPackage ?: bang.targetPackage
            val canAutoEnter = alias.unambiguousBrand && !targetPkg.isNullOrBlank() && isPackageInstalled(targetPkg)
            return ParsedBangQuery(
                bang = bang,
                rawQuery = trimmed,
                extractedQuery = remainder,
                isPrefix = true,
                autoLaunchOnEnter = canAutoEnter
            )
        }

        // User-defined custom bangs with names (>= 4 chars) show as a 1-tap row but stay tap-only on Enter
        // so common-word custom names (e.g. "News", "Mail") never hijack regular web searches.
        for (bang in availableBangs) {
            if (bang.isBuiltIn) continue
            val name = bang.name.trim().lowercase(Locale.ROOT)
            if (name.length < MIN_CUSTOM_NAME_LENGTH) continue
            val remainder = remainderAfterPhrase(trimmed, lower, name) ?: continue
            return ParsedBangQuery(
                bang = bang,
                rawQuery = trimmed,
                extractedQuery = remainder,
                isPrefix = true,
                autoLaunchOnEnter = false
            )
        }

        return null
    }

    /**
     * Returns the natural trigger phrase (e.g. `"youtube"`, `"google maps"`) for [packageName] when its
     * corresponding bang is enabled in [availableBangs], or null when [packageName] has no searchable bang.
     */
    fun triggerForPackage(packageName: String, availableBangs: List<SearchBang>): String? {
        if (packageName.isBlank() || availableBangs.isEmpty()) return null
        PACKAGE_TO_ALIAS[packageName]?.let { alias ->
            val enabled = availableBangs.any {
                it.isBuiltIn && SearchBangManager.canonicalBuiltInPrefix(it.displayPrefix) == alias.canonicalPrefix
            }
            if (enabled) return alias.phrase
        }
        val custom = availableBangs.firstOrNull {
            !it.isBuiltIn &&
                it.targetPackage.equals(packageName, ignoreCase = true) &&
                it.name.trim().length >= MIN_CUSTOM_NAME_LENGTH
        }
        return custom?.name?.trim()?.lowercase(Locale.ROOT)
    }

    /**
     * Returns the trimmed query when offering a 1-tap `"Search Google Play"` row makes sense:
     * Apps & Web search are on, Tor is off, the query is unscoped and produced zero local matches
     * or answers, and looks like a concise app/game name (1–3 words, not a question or URL).
     */
    fun playStoreFallbackQuery(
        query: String,
        searchApps: Boolean,
        searchWeb: Boolean,
        torSelected: Boolean,
        isScoped: Boolean,
        hasLocalMatches: Boolean,
        hasSpecialResults: Boolean
    ): String? {
        if (!searchApps || !searchWeb || torSelected || isScoped || hasLocalMatches || hasSpecialResults) {
            return null
        }
        val trimmed = query.trim()
        if (trimmed.length !in MIN_PLAY_QUERY_LENGTH..MAX_PLAY_QUERY_LENGTH) return null
        if (!trimmed[0].isLetterOrDigit()) return null
        val last = trimmed[trimmed.length - 1]
        if (last == '?' || last == '？' || last == '؟') return null
        val lower = trimmed.lowercase(Locale.ROOT)
        if (lower.startsWith("ask ") || lower.startsWith("http://") || lower.startsWith("https://")) return null
        if ('.' in trimmed && ' ' !in trimmed) return null
        var words = 1
        var prevSpace = false
        for (i in trimmed.indices) {
            val ws = trimmed[i].isWhitespace()
            if (ws && !prevSpace) {
                words++
                if (words > MAX_PLAY_QUERY_WORDS) return null
            }
            prevSpace = ws
        }
        return trimmed
    }

    /**
     * Opens Google Play Store search for [query] in the Play Store app when installed and exported,
     * otherwise falls back to the HTTPS Google Play web search page.
     */
    fun playStoreSearchIntent(context: Context, query: String): Intent {
        val encoded = Uri.encode(query.trim())
        val pm = context.packageManager
        val marketIntent = Intent(Intent.ACTION_VIEW, "market://search?q=$encoded".toUri()).apply {
            setPackage(PLAY_STORE_PACKAGE)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val resolved = runCatching { marketIntent.resolveActivity(pm) }.getOrNull()
        if (resolved != null && isExported(pm, resolved)) {
            return marketIntent
        }
        return CustomSearchUrl.browsableViewIntent(
            "https://play.google.com/store/search?q=$encoded&c=apps".toUri()
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    }

    private fun remainderAfterPhrase(trimmed: String, lower: String, phrase: String): String? {
        if (lower.length <= phrase.length + 1) return null
        if (!lower.startsWith(phrase)) return null
        if (!lower[phrase.length].isWhitespace()) return null
        val sliceStart = if (trimmed.length == lower.length) {
            phrase.length
        } else {
            // Length-expanding Unicode case folds (e.g. Turkish 'İ' -> "i\u0307") shift indices between
            // lower and trimmed; map the exact boundary back onto trimmed code units.
            var lowerPos = 0
            var rawIdx = 0
            while (rawIdx < trimmed.length && lowerPos < phrase.length) {
                val cp = trimmed.codePointAt(rawIdx)
                val step = Character.charCount(cp)
                lowerPos += trimmed.substring(rawIdx, rawIdx + step).lowercase(Locale.ROOT).length
                rawIdx += step
            }
            if (lowerPos == phrase.length && rawIdx < trimmed.length && trimmed[rawIdx].isWhitespace()) {
                rawIdx
            } else {
                -1
            }
        }
        val remainder = if (sliceStart in 0..trimmed.length) {
            trimmed.substring(sliceStart).trim()
        } else {
            lower.substring(phrase.length).trim()
        }
        return remainder.takeIf { it.isNotEmpty() }
    }

    private fun isExported(pm: android.content.pm.PackageManager, component: android.content.ComponentName): Boolean =
        runCatching {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getActivityInfo(component, android.content.pm.PackageManager.ComponentInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getActivityInfo(component, 0)
            }
            info.exported
        }.getOrDefault(false)
}
