package com.pixel.intelligentsearch.feature.search

import android.content.Context
import androidx.core.net.toUri
import com.pixel.intelligentsearch.core.data.*

/** What copied content offers: a link to open, a number to call, a parcel or flight to follow, an address, a color, a sum or a search. */
internal fun buildClipboardSuggestions(
    context: Context,
    snap: ClipboardSuggestionCache.CachedClipSnapshot,
    desc: android.content.ClipDescription,
    settings: IntelligentSearchSettings
): List<ClipboardSuggestionCache.ClipboardSuggestion> {
    val clipboardActions = mutableListOf<ClipboardSuggestionCache.ClipboardSuggestion>()
    val engine = settings.searchEngine
    val customUrl = settings.customSearchEngineUrl
    val webEnabled = settings.searchWeb
    val isTor = com.pixel.intelligentsearch.core.security.NetworkPolicy.isTorEngine(engine)

    if (snap.isImage) {
        // Google Lens uploads the shared image to Google's servers over clearnet; suppress while Tor is
        // selected or Web search is off so clipboard images never bypass network isolation.
        if (webEnabled && !isTor) {
            ClipboardLens.suggestionFor(context, desc)?.let {
                clipboardActions.add(ClipboardSuggestionCache.ClipboardSuggestion(it, snap.imageKey))
            }
        }
        return clipboardActions
    }

    val trimmed = snap.trimmedText
    if (trimmed.isBlank()) return clipboardActions
    val key = "text:$trimmed"
    val remoteDevice = snap.remoteDevice
    val subtitle = if (remoteDevice != null) "From $remoteDevice · $trimmed" else trimmed
    val smartOffer = if (!snap.truncated) {
        com.pixel.intelligentsearch.core.search.ClipboardIntelligence.classify(
            rawText = trimmed,
            description = desc,
            flightConfidenceOverride = snap.flightConfidence,
            addressConfidenceOverride = snap.addressConfidence
        )
    } else null
    var handledBySmart = false
    when (smartOffer) {
        is com.pixel.intelligentsearch.core.search.ClipboardIntelligence.SmartOffer.ColorPreview -> {
            val colorSub = if (remoteDevice != null) "From $remoteDevice · ${smartOffer.detailSummary}" else smartOffer.detailSummary
            clipboardActions.add(
                ClipboardSuggestionCache.ClipboardSuggestion(
                    DirectAction(
                        title = smartOffer.primaryLabel,
                        subtitle = colorSub,
                        iconType = "color",
                        intent = null,
                        copyText = smartOffer.copyValue,
                        swatchArgb = smartOffer.argb,
                        autoDismissOnClick = true
                    ),
                    key
                )
            )
            handledBySmart = true
        }
        is com.pixel.intelligentsearch.core.search.ClipboardIntelligence.SmartOffer.MathCopy -> {
            clipboardActions.add(
                ClipboardSuggestionCache.ClipboardSuggestion(
                    DirectAction(
                        title = "Copy = ${smartOffer.formattedResult}",
                        subtitle = subtitle,
                        iconType = "math",
                        intent = null,
                        copyText = smartOffer.formattedResult,
                        autoDismissOnClick = true
                    ),
                    key
                )
            )
            handledBySmart = true
        }
        is com.pixel.intelligentsearch.core.search.ClipboardIntelligence.SmartOffer.PackageTracking -> {
            // Always mark tracking numbers handled so 20-22 digit USPS/FedEx IDs never fall through to "Call Number".
            handledBySmart = true
            if (webEnabled) {
                val launch = com.pixel.intelligentsearch.core.security.SafeWebLaunch.forAddress(context, smartOffer.trackingUrl, engine)
                if (launch is com.pixel.intelligentsearch.core.security.SafeWebLaunch.Launch.Open) {
                    clipboardActions.add(
                        ClipboardSuggestionCache.ClipboardSuggestion(
                            DirectAction(
                                title = "Track ${smartOffer.carrier} Package",
                                subtitle = subtitle,
                                iconType = "package",
                                intent = launch.intent,
                                autoDismissOnClick = true
                            ),
                            key
                        )
                    )
                }
            }
        }
        is com.pixel.intelligentsearch.core.search.ClipboardIntelligence.SmartOffer.FlightStatus -> {
            if (webEnabled) {
                val launch = webSearchLaunch(context, engine, customUrl, smartOffer.searchQuery)
                if (launch is com.pixel.intelligentsearch.core.security.SafeWebLaunch.Launch.Open) {
                    clipboardActions.add(
                        ClipboardSuggestionCache.ClipboardSuggestion(
                            DirectAction(
                                title = "Check Flight ${smartOffer.code}",
                                subtitle = subtitle,
                                iconType = "flight",
                                intent = launch.intent,
                                autoDismissOnClick = true,
                                webSearchQuery = smartOffer.searchQuery
                            ),
                            key
                        )
                    )
                    handledBySmart = true
                }
            }
        }
        is com.pixel.intelligentsearch.core.search.ClipboardIntelligence.SmartOffer.StreetAddress -> {
            if (!isTor) {
                val geoIntent = android.content.Intent(
                    android.content.Intent.ACTION_VIEW,
                    "geo:0,0?q=${android.net.Uri.encode(smartOffer.address)}".toUri()
                ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                clipboardActions.add(
                    ClipboardSuggestionCache.ClipboardSuggestion(
                        DirectAction(
                            title = "Directions",
                            subtitle = subtitle,
                            iconType = "navigation",
                            intent = geoIntent,
                            autoDismissOnClick = true
                        ),
                        key
                    )
                )
                handledBySmart = true
            }
        }
        null -> Unit
    }
    if (!handledBySmart) {
        // A link cut short would open some other page.
        if (!snap.truncated && looksLikeWebAddress(trimmed)) {
            if (webEnabled) {
                // Same rules as a typed address: http(s) only, browsable apps only, Tor Browser under Tor.
                val launch = com.pixel.intelligentsearch.core.security.SafeWebLaunch.forAddress(context, trimmed, engine)
                if (launch is com.pixel.intelligentsearch.core.security.SafeWebLaunch.Launch.Open) {
                    clipboardActions.add(ClipboardSuggestionCache.ClipboardSuggestion(DirectAction("Open Link", subtitle, "link", launch.intent), key))
                }
            }
        } else if (android.util.Patterns.PHONE.matcher(trimmed).matches() &&
            trimmed.count(Char::isDigit) in 7..15 &&
            !com.pixel.intelligentsearch.core.search.ClipboardIntelligence.isDateOrVersion(trimmed) &&
            " - " !in trimmed &&
            !('.' in trimmed && '-' in trimmed)
        ) {
            clipboardActions.add(ClipboardSuggestionCache.ClipboardSuggestion(DirectAction("Call Number", subtitle, "phone", ContactActions.callIntent(trimmed)), key))
        } else if (webEnabled) {
            // The chosen engine, as for a typed search: the system web search would hand the copied text
            // to Google, and under Tor this opens Tor Browser or nothing.
            val launch = webSearchLaunch(context, engine, customUrl, trimmed)
            if (launch is com.pixel.intelligentsearch.core.security.SafeWebLaunch.Launch.Open) {
                clipboardActions.add(
                    ClipboardSuggestionCache.ClipboardSuggestion(
                        DirectAction("Search Copied Text", subtitle, "search", launch.intent, webSearchQuery = trimmed),
                        key
                    )
                )
            }
        }
    }
    return clipboardActions
}
