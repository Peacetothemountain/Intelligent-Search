package com.pixel.intelligentsearch.core.bangs

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import androidx.core.net.toUri

@Immutable
@Serializable
data class SearchBang(
    val prefix: String,
    val name: String,
    val urlTemplate: String,
    val targetPackage: String? = null,
    val appIntentUriTemplate: String? = null,
    val isBuiltIn: Boolean = false,
    val description: String = ""
) {
    init {
        require(prefix.isNotBlank()) { "Bang prefix cannot be blank" }
        require(prefix.length >= 2) { "Bang prefix must have at least 2 characters" }
    }

    @Transient
    val displayPrefix: String = prefix.lowercase(java.util.Locale.ROOT)

    fun buildAppUri(query: String): android.net.Uri? {
        val template = appIntentUriTemplate ?: return null
        val encodedQuery = android.net.Uri.encode(query.trim())
        val uriStr = if (template.contains("%s")) {
            template.replace("%s", encodedQuery)
        } else {
            "$template$encodedQuery"
        }
        return uriStr.toUri()
    }
}

@Immutable
data class ParsedBangQuery(
    val bang: SearchBang,
    val rawQuery: String,
    val extractedQuery: String,
    val isPrefix: Boolean,
    /**
     * Whether pressing Enter or submitting via voice should auto-dispatch this match.
     * Explicit `!` bangs always auto-dispatch (default true); zero-syntax natural matches only
     * auto-dispatch for unambiguous brands whose app is installed (or after tapping a Best Match
     * "Search in …" chip), keeping everyday words like "amazon", "gemini", "claude", "copilot",
     * "perplexity", and custom names tap-only so Enter preserves web search.
     */
    val autoLaunchOnEnter: Boolean = true
)
