package com.pixel.intelligentsearch.core.search

import android.content.ClipDescription
import android.graphics.Color as AndroidColor
import android.view.textclassifier.TextClassifier
import androidx.compose.runtime.Immutable
import com.pixel.intelligentsearch.core.theme.mcu.Hct
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/*
 * Zero-Toast Smart Clipboard Intelligence by NG Designs.
 *
 * Classifies non-sensitive clipboard text strictly on-device with a 3-minute freshness window into
 * high-signal actionable offers:
 * - Package tracking (UPS, USPS, FedEx, DHL)
 * - Flight numbers (alphanumeric IATA carrier allowlist + Android TextClassifier flight confidence)
 * - Color codes (HEX #RGB/#RRGGBB, RGB/RGBA, HSL/HSLA with live swatch + Hue/Tone + lossless converted copy)
 * - Math expressions (evaluated via MathematicalExpressionEngine, guarded against international phones/dates/versions)
 * - Street addresses (Android TextClassifier address confidence or strict structured street-address fallback)
 *
 * Never reads sensitive clips (IS_SENSITIVE), never writes to disk, and respects Tor/web isolation.
 */
object ClipboardIntelligence {

    /** Clipboard suggestions auto-expire after 3 minutes so stale copies never linger on the empty overlay. */
    const val CLIP_TTL_MS = 3L * 60L * 1000L

    /** 2020-01-01T00:00:00Z — distinguishes real wall-clock epoch millis from uptime/synthetic test clocks. */
    private const val MIN_PLAUSIBLE_EPOCH_MS = 1_577_836_800_000L

    /** Pre-checks ClipDescription metadata BEFORE calling primaryClip so non-text clips never fire a paste toast. */
    fun hasReadableTextMime(description: ClipDescription?): Boolean {
        if (description == null) return false
        return description.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) ||
            description.hasMimeType(ClipDescription.MIMETYPE_TEXT_HTML)
    }

    /**
     * Returns true when [clipTimestamp] is older than [CLIP_TTL_MS].
     *
     * Android's ClipboardService stamps wall-clock epoch millis, while synthetic/uptime clocks
     * (such as Robolectric's ShadowClipboardManager) start near zero. When [nowMs] is a real
     * post-2020 wall clock and [clipTimestamp] is a tiny non-epoch value, treat timestamp as
     * unavailable instead of falsely expiring a fresh clip.
     */
    fun isExpired(clipTimestamp: Long, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (clipTimestamp <= 0L) return false
        if (clipTimestamp < MIN_PLAUSIBLE_EPOCH_MS && nowMs >= MIN_PLAUSIBLE_EPOCH_MS) return false
        return nowMs > clipTimestamp && (nowMs - clipTimestamp) > CLIP_TTL_MS
    }

    /** Reads Android 12+ on-device TextClassifier entity confidence strictly from ClipDescription (0 paste toasts!). */
    fun entityConfidence(description: ClipDescription?, entityType: String): Float {
        if (description == null) return 0f
        return runCatching {
            if (description.classificationStatus != ClipDescription.CLASSIFICATION_COMPLETE) 0f
            else description.getConfidenceScore(entityType)
        }.getOrDefault(0f)
    }

    @Immutable
    sealed interface SmartOffer {
        data class PackageTracking(
            val carrier: String,
            val trackingNumber: String,
            val trackingUrl: String
        ) : SmartOffer

        data class FlightStatus(
            val code: String,
            val searchQuery: String
        ) : SmartOffer

        data class ColorPreview(
            val argb: Int,
            val primaryLabel: String,
            val detailSummary: String,
            val copyValue: String
        ) : SmartOffer

        data class MathCopy(
            val expression: String,
            val formattedResult: String
        ) : SmartOffer

        data class StreetAddress(
            val address: String
        ) : SmartOffer
    }

    private val UPS_REGEX = Regex("^1Z[0-9A-Z]{16}$", RegexOption.IGNORE_CASE)
    private val USPS_INTL_REGEX = Regex("^[A-Z]{2}\\d{9}US$", RegexOption.IGNORE_CASE)
    private val USPS_DOM_REGEX = Regex("^(?:9400|9205|9405|9300|9270|9407|9261|9361)\\d{16,18}$")
    private val FEDEX_96_REGEX = Regex("^96\\d{18,20}$")
    private val FEDEX_02_REGEX = Regex("^02\\d{18}$")
    private val FEDEX_DOOR_REGEX = Regex("^6129\\d{16}$")
    private val DHL_JD_REGEX = Regex("^JD\\d{18}$", RegexOption.IGNORE_CASE)

    /** Matches standard 2-character IATA carrier prefixes including alphanumeric carriers (B6, F9, U2, 6E). */
    private val FLIGHT_REGEX = Regex("^([A-Z]{2}|[A-Z]\\d|\\d[A-Z])(\\s?)(-?)(\\d{1,4})$")
    private val KNOWN_AIRLINES = setOf(
        "AA", "DL", "UA", "WN", "B6", "AS", "NK", "F9", "AC", "WS",
        "BA", "VS", "LH", "LX", "OS", "AF", "KL", "IB", "AZ", "TP", "SK", "AY", "EI",
        "EK", "QR", "EY", "TK", "SQ", "QF", "NZ", "NH", "JL", "CX", "KE", "OZ", "CI", "BR",
        "AM", "AV", "LA", "CM", "HA", "U2", "6E"
    )
    /** Airline codes that overlap with UK outward postcodes (BA1, SK14, WS12) or common 2-letter acronyms. */
    private val AMBIGUOUS_AIRLINE_PREFIXES = setOf(
        "OS", "AM", "CM", "AS", "LA", "VS", "AV", "HA", "AC", "AA", "AZ", "CI",
        "BA", "BR", "SK", "WS", "WN", "DL", "AF", "IB", "KL", "TP", "OZ", "KE", "NK"
    )

    /** Accepts unambiguous #RGB and #RRGGBB hex codes (avoids ambiguous 8-digit CSS #RRGGBBAA vs Android #AARRGGBB). */
    private val HEX_COLOR_REGEX = Regex("^#([0-9A-Fa-f]{3}|[0-9A-Fa-f]{6})$")
    private val ALPHA_TOKEN = "(?:0|1|0?\\.\\d+|1\\.0+)"
    private val RGB_COLOR_REGEX = Regex(
        "^rgba?\\(\\s*(\\d{1,3})\\s*,\\s*(\\d{1,3})\\s*,\\s*(\\d{1,3})(?:\\s*,\\s*($ALPHA_TOKEN))?\\s*\\)$",
        RegexOption.IGNORE_CASE
    )
    private val HSL_COLOR_REGEX = Regex(
        "^hsla?\\(\\s*(\\d{1,3}(?:\\.\\d+)?)\\s*,\\s*(\\d{1,3}(?:\\.\\d+)?)%\\s*,\\s*(\\d{1,3}(?:\\.\\d+)?)%(?:\\s*,\\s*($ALPHA_TOKEN))?\\s*\\)$",
        RegexOption.IGNORE_CASE
    )

    private val MATH_OPERATOR_REGEX = Regex("[+\\-\u2212*/×÷^%]")
    private val DATE_OR_VERSION_REGEX = Regex("^\\d{1,4}[-/.]\\d{1,2}[-/.]\\d{1,4}$")
    private val SHORT_DATE_REGEX = Regex("^(0?[1-9]|1[0-2])/(0?[1-9]|[12]\\d|3[01])$")
    private val PHONE_LIKE_REGEX = Regex("^[+]?[\\d\\s().-]{7,18}$")

    /** Whether [text] matches a date or dotted version number (e.g. `2026-12-23`, `2026.12.23`, `12/25`). */
    fun isDateOrVersion(text: String): Boolean =
        DATE_OR_VERSION_REGEX.matches(text) || SHORT_DATE_REGEX.matches(text)

    /**
     * Strict fallback street-address pattern (used only when Android TextClassifier did not confirm TYPE_ADDRESS).
     * Requires capitalized street words and a capitalized street suffix so lowercase prose ("5 min drive from here",
     * "2 easy way to fix this") never triggers Directions.
     */
    private val STRICT_ADDRESS_REGEX = Regex(
        "^\\d{1,6}\\s+(?:[NSEW]\\.?\\s+)?[A-Z][A-Za-z0-9.'-]*(?:\\s+[A-Z0-9][A-Za-z0-9.'-]*){0,3}\\s+" +
            "(?:St|Street|Ave|Avenue|Rd|Road|Blvd|Boulevard|Dr|Drive|Ln|Lane|Way|Pkwy|Parkway|Ct|Court|Pl|Place|Cir|Circle|Ter|Terrace|Hwy|Highway)" +
            "\\.?(?:(?:,\\s*[A-Za-z0-9#.'\\s-]{2,42})|(?:\\s+(?:Apt|Suite|Ste|Unit|#)\\s*[A-Za-z0-9-]{1,10}(?:,\\s*[A-Za-z0-9.'\\s-]{2,32})?))?$"
    )
    private val NON_ADDRESS_WORDS = setOf(
        "min", "mins", "minute", "minutes", "hr", "hrs", "hour", "hours",
        "tb", "gb", "mb", "kb", "each", "best", "easy", "free", "google",
        "one", "flash", "hard", "usb", "ssd", "test", "long", "short",
        "wrong", "right", "only", "other", "new", "old", "backup", "cloud"
    )

    /**
     * Classifies [rawText] (paired with optional [description] confidence scores) into a structured
     * [SmartOffer], or null when normal URL/phone/search handling should apply.
     */
    fun classify(
        rawText: String,
        description: ClipDescription? = null,
        flightConfidenceOverride: Float? = null,
        addressConfidenceOverride: Float? = null
    ): SmartOffer? {
        val text = rawText.trim()
        if (text.isEmpty() || text.length > 160 || text.contains('\n')) return null

        // 1. Color code (100% offline, instant Hue/Tone + lossless RGB/HEX/HSL swatch)
        parseColor(text)?.let { return it }

        // 2. Package tracking number (validated carrier formats -> zero false positives on phone numbers)
        parseTracking(text)?.let { return it }

        // 3. Flight number (strict alphanumeric IATA allowlist or Android TextClassifier flight confidence)
        val flightScore = flightConfidenceOverride ?: entityConfidence(description, TextClassifier.TYPE_FLIGHT_NUMBER)
        parseFlight(text, flightScore)?.let { return it }

        // 4. Math expression (requires real operator, guarded against international phones, dates, and semver)
        parseMath(text)?.let { return it }

        // 5. Street address (Android TextClassifier address confidence or strict structured street syntax)
        val addressScore = addressConfidenceOverride ?: entityConfidence(description, TextClassifier.TYPE_ADDRESS)
        parseAddress(text, addressScore)?.let { return it }

        return null
    }

    private fun parseTracking(text: String): SmartOffer.PackageTracking? {
        val compact = text.replace(" ", "").replace("-", "").uppercase(Locale.ROOT)
        if (compact.length !in 12..26) return null
        return when {
            UPS_REGEX.matches(compact) -> SmartOffer.PackageTracking(
                carrier = "UPS",
                trackingNumber = compact,
                trackingUrl = "https://www.ups.com/track?tracknum=$compact"
            )
            USPS_DOM_REGEX.matches(compact) || USPS_INTL_REGEX.matches(compact) -> SmartOffer.PackageTracking(
                carrier = "USPS",
                trackingNumber = compact,
                trackingUrl = "https://tools.usps.com/go/TrackConfirmAction?tLabels=$compact"
            )
            FEDEX_96_REGEX.matches(compact) || FEDEX_02_REGEX.matches(compact) || FEDEX_DOOR_REGEX.matches(compact) ->
                SmartOffer.PackageTracking(
                    carrier = "FedEx",
                    trackingNumber = compact,
                    trackingUrl = "https://www.fedex.com/fedextrack/?trknbr=$compact"
                )
            DHL_JD_REGEX.matches(compact) -> SmartOffer.PackageTracking(
                carrier = "DHL",
                trackingNumber = compact,
                trackingUrl = "https://www.dhl.com/en/express/tracking.html?AWB=$compact"
            )
            else -> null
        }
    }

    private fun parseFlight(text: String, classifierScore: Float): SmartOffer.FlightStatus? {
        val classifierTrusted = classifierScore >= 0.75f
        val candidate = if (classifierTrusted) text.uppercase(Locale.ROOT) else text
        val match = FLIGHT_REGEX.matchEntire(candidate) ?: return null
        val airline = match.groupValues[1]
        val space = match.groupValues[2]
        val hyphen = match.groupValues[3]
        val rawDigits = match.groupValues[4]
        val number = rawDigits.trimStart('0').ifEmpty { return null }
        if (!classifierTrusted) {
            if (airline !in KNOWN_AIRLINES) return null
            // Reject hyphenated ticket/cert/model IDs ("AZ-900", "CI-4821", "OS-142") without TextClassifier confirmation.
            if (hyphen.isNotEmpty()) return null
            // Reject 1-digit strings ("AA 1", "BA1") and compact 2-digit UK postcode collisions ("BA12", "SK14").
            if (rawDigits.length < 2) return null
            if (airline in AMBIGUOUS_AIRLINE_PREFIXES && space.isEmpty() && rawDigits.length < 3) return null
        }
        val code = "$airline $number"
        return SmartOffer.FlightStatus(code = code, searchQuery = "flight $code status")
    }

    private fun parseColor(text: String): SmartOffer.ColorPreview? {
        val hexMatch = HEX_COLOR_REGEX.matchEntire(text)
        if (hexMatch != null) {
            val raw = hexMatch.groupValues[1].uppercase(Locale.ROOT)
            val argb = when (raw.length) {
                3 -> {
                    val r = raw[0].digitToInt(16) * 17
                    val g = raw[1].digitToInt(16) * 17
                    val b = raw[2].digitToInt(16) * 17
                    AndroidColor.rgb(r, g, b)
                }
                6 -> (0xFF000000L or raw.toLong(16)).toInt()
                else -> return null
            }
            return buildColorOffer(argb, alpha = 1f, sourceKind = ColorSourceKind.HEX)
        }
        val rgbMatch = RGB_COLOR_REGEX.matchEntire(text)
        if (rgbMatch != null) {
            val r = rgbMatch.groupValues[1].toIntOrNull() ?: return null
            val g = rgbMatch.groupValues[2].toIntOrNull() ?: return null
            val b = rgbMatch.groupValues[3].toIntOrNull() ?: return null
            if (r !in 0..255 || g !in 0..255 || b !in 0..255) return null
            val alphaStr = rgbMatch.groupValues[4]
            val alpha = if (alphaStr.isEmpty()) 1f else alphaStr.toFloatOrNull()?.takeIf { it in 0f..1f } ?: return null
            val alphaByte = (alpha * 255f).roundToInt().coerceIn(0, 255)
            return buildColorOffer(AndroidColor.argb(alphaByte, r, g, b), alpha = alpha, sourceKind = ColorSourceKind.RGB)
        }
        val hslMatch = HSL_COLOR_REGEX.matchEntire(text)
        if (hslMatch != null) {
            val h = hslMatch.groupValues[1].toFloatOrNull() ?: return null
            val s = hslMatch.groupValues[2].toFloatOrNull() ?: return null
            val l = hslMatch.groupValues[3].toFloatOrNull() ?: return null
            if (h !in 0f..360f || s !in 0f..100f || l !in 0f..100f) return null
            val alphaStr = hslMatch.groupValues[4]
            val alpha = if (alphaStr.isEmpty()) 1f else alphaStr.toFloatOrNull()?.takeIf { it in 0f..1f } ?: return null
            val rgb = hslToRgb(h, s / 100f, l / 100f)
            val alphaByte = (alpha * 255f).roundToInt().coerceIn(0, 255)
            val argb = AndroidColor.argb(alphaByte, AndroidColor.red(rgb), AndroidColor.green(rgb), AndroidColor.blue(rgb))
            return buildColorOffer(argb, alpha = alpha, sourceKind = ColorSourceKind.HSL)
        }
        return null
    }

    private enum class ColorSourceKind { HEX, RGB, HSL }

    private fun buildColorOffer(argb: Int, alpha: Float, sourceKind: ColorSourceKind): SmartOffer.ColorPreview {
        val opaque = argb or (0xFF shl 24)
        val r = AndroidColor.red(opaque)
        val g = AndroidColor.green(opaque)
        val b = AndroidColor.blue(opaque)
        val hex = String.format(Locale.US, "#%02X%02X%02X", r, g, b)
        val rgb = "rgb($r, $g, $b)"
        val hct = Hct.fromInt(opaque)
        val toneSummary = "Hue ${hct.hue.roundToInt()}° · Tone ${hct.tone.roundToInt()}"
        val isTranslucent = alpha < 0.999f
        if (isTranslucent) {
            val alphaClean = String.format(Locale.US, "%.2f", alpha).trimEnd('0').trimEnd('.')
            val rgba = "rgba($r, $g, $b, $alphaClean)"
            val alphaPct = "${(alpha * 100f).roundToInt()}%"
            return if (sourceKind == ColorSourceKind.RGB) {
                val hsla = rgbToHsla(r, g, b, alphaClean)
                SmartOffer.ColorPreview(
                    argb = argb,
                    primaryLabel = "Copy $hsla",
                    detailSummary = "$rgba · $alphaPct · $toneSummary",
                    copyValue = hsla
                )
            } else {
                SmartOffer.ColorPreview(
                    argb = argb,
                    primaryLabel = "Copy $rgba",
                    detailSummary = "$hex ($alphaPct) · $toneSummary",
                    copyValue = rgba
                )
            }
        }
        return if (sourceKind == ColorSourceKind.HEX) {
            SmartOffer.ColorPreview(
                argb = opaque,
                primaryLabel = "Copy $rgb",
                detailSummary = "$hex · $toneSummary",
                copyValue = rgb
            )
        } else {
            SmartOffer.ColorPreview(
                argb = opaque,
                primaryLabel = "Copy $hex",
                detailSummary = "$rgb · $toneSummary",
                copyValue = hex
            )
        }
    }

    private fun parseMath(text: String): SmartOffer.MathCopy? {
        if (text.length !in 3..64) return null
        if (!MATH_OPERATOR_REGEX.containsMatchIn(text)) return null
        if (DATE_OR_VERSION_REGEX.matches(text) || SHORT_DATE_REGEX.matches(text)) return null
        // Guard against domestic and international phone numbers ("555-0199", "+49 (171)-555-0199") being evaluated as math,
        // while allowing explicit arithmetic subtractions with spaced minus ("1000 - 250") or decimals ("123.45 - 67.89").
        val bodyWithoutLeadingPlus = if (text.startsWith('+')) text.substring(1) else text
        val looksLikeArithmeticMinus = " - " in text || '\u2212' in text || ('.' in text && '-' in text)
        if (!looksLikeArithmeticMinus &&
            PHONE_LIKE_REGEX.matches(text) &&
            !bodyWithoutLeadingPlus.any { it == '+' || it == '*' || it == '/' || it == '×' || it == '÷' || it == '^' || it == '%' }
        ) {
            return null
        }
        val formatted = when (val res = MathematicalExpressionEngine.evaluate(text)) {
            is MathematicalExpressionEngine.MathEvaluationResult.Computation -> res.formattedResult.trim()
            is MathematicalExpressionEngine.MathEvaluationResult.UnitConversion -> {
                val raw = res.formatted.trim()
                when {
                    " = " in raw -> raw.substringAfter(" = ").trim()
                    " ≈ " in raw -> raw.substringAfter(" ≈ ").trim()
                    else -> raw
                }
            }
            else -> return null
        }
        if (formatted.isEmpty() || formatted == text) return null
        return SmartOffer.MathCopy(expression = text, formattedResult = formatted)
    }

    private fun parseAddress(text: String, classifierScore: Float): SmartOffer.StreetAddress? {
        if (text.length !in 8..120) return null
        if (classifierScore >= 0.72f) {
            return SmartOffer.StreetAddress(text)
        }
        if (!STRICT_ADDRESS_REGEX.matches(text)) return null
        val words = text.substringBefore(',').split(' ').drop(1)
        if (words.any { it.trimEnd('.').lowercase(Locale.ROOT) in NON_ADDRESS_WORDS }) return null
        return SmartOffer.StreetAddress(text)
    }

    private fun rgbToHsla(r: Int, g: Int, b: Int, alphaClean: String): String {
        val rf = r / 255f
        val gf = g / 255f
        val bf = b / 255f
        val maxC = maxOf(rf, gf, bf)
        val minC = minOf(rf, gf, bf)
        val delta = maxC - minC
        val l = (maxC + minC) * 0.5f
        val s = if (delta == 0f) 0f else delta / (1f - abs(2f * l - 1f))
        val h = when {
            delta == 0f -> 0f
            maxC == rf -> 60f * (((gf - bf) / delta) % 6f)
            maxC == gf -> 60f * (((bf - rf) / delta) + 2f)
            else -> 60f * (((rf - gf) / delta) + 4f)
        }.let { if (it < 0f) it + 360f else it }
        return "hsla(${h.roundToInt()}, ${(s * 100f).roundToInt()}%, ${(l * 100f).roundToInt()}%, $alphaClean)"
    }

    private fun hslToRgb(h: Float, s: Float, l: Float): Int {
        val c = (1f - abs(2f * l - 1f)) * s
        val x = c * (1f - abs((h / 60f) % 2f - 1f))
        val m = l - c * 0.5f
        val (r1, g1, b1) = when {
            h < 60f -> Triple(c, x, 0f)
            h < 120f -> Triple(x, c, 0f)
            h < 180f -> Triple(0f, c, x)
            h < 240f -> Triple(0f, x, c)
            h < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        val r = ((r1 + m) * 255f).roundToInt().coerceIn(0, 255)
        val g = ((g1 + m) * 255f).roundToInt().coerceIn(0, 255)
        val b = ((b1 + m) * 255f).roundToInt().coerceIn(0, 255)
        return AndroidColor.rgb(r, g, b)
    }
}
