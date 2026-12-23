package com.pixel.intelligentsearch.core.search

import androidx.compose.runtime.Immutable
import com.pixel.intelligentsearch.core.theme.mcu.Hct
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/*
 * Pure-Kotlin parsers & color/contrast/tip math for Phase 3 Interactive Search Mini-Instruments
 * by NG Designs:
 * 1. Live Tip / Split-Bill Stepper ("tip on 84.50", "20% tip on 65", "split 128 4 ways")
 * 2. Material You Color & Contrast Studio ("#6750A4", "rgb(103, 80, 164)", "rgba(103, 80, 164, 0.5)", "hsl(256, 34%, 48%)", "color teal")
 * 3. Currency Stepper & World-Clock Overlap metadata models
 */

@Immutable
sealed interface SearchMiniInstrument {
    data class TipSplit(
        val billAmount: Double,
        val initialTipPercent: Int = 20,
        val initialSplitWays: Int = 1,
        val currencySymbol: String = "$"
    ) : SearchMiniInstrument

    data class ColorStudio(
        val argb: Int,
        val originalLabel: String
    ) : SearchMiniInstrument
}

@Immutable
data class CurrencyInstrumentData(
    val amount: Double,
    val fromCode: String,
    val toCode: String,
    val convertedAmount: Double,
    val unitRate: Double,
    val ratesLabel: String
)

@Immutable
data class WorldClockInstrumentData(
    val targetZoneId: String,
    val targetLabel: String,
    val sourceZoneId: String? = null,
    val sourceLabel: String? = null,
    val initialEpochMillis: Long? = null,
    val isLiveClock: Boolean = true
)

object SearchMiniInstrumentParser {

    private const val AMOUNT_PATTERN = "(?:\\d{1,3}(?:,\\d{3})+(?:\\.\\d{1,2})?|\\d+(?:[.,]\\d{1,2})?)"

    // Tip / Split-Bill patterns: require explicit cues and mandatory separators between bill & split ways
    // so queries like "split 128", "bill 2026", or "tip50" can never mis-split single numbers.
    private val TIP_WITH_PCT_REGEX = Regex(
        "^(?:(\\d{1,3})\\s*%\\s+tip(?:\\s+(?:on|for|of))?|tip\\s+(\\d{1,3})\\s*%(?:\\s+(?:on|for|of))?)\\s+([\$€£¥₹]?)\\s*($AMOUNT_PATTERN)(?:(?:\\s+(?:split|by|for)\\s+|\\s*/\\s*)(\\d{1,3})(?:\\s*(?:ways?|people|persons?))?)?$"
    )
    private val TIP_PLAIN_REGEX = Regex(
        "^tip(?:\\s+(?:on|for|of))?(?:\\s+|(?<=tip)\\s*([\$€£¥₹]))([\$€£¥₹]?)\\s*($AMOUNT_PATTERN)(?:\\s+(?:at\\s+)?(\\d{1,3})\\s*%)?(?:(?:\\s+(?:split|by|for)\\s+|\\s*/\\s*)(\\d{1,3})(?:\\s*(?:ways?|people|persons?))?)?$"
    )
    private val SPLIT_BILL_REGEX = Regex(
        "^split(?:\\s+(?:bill|check|tab))?\\s+([\$€£¥₹]?)\\s*($AMOUNT_PATTERN)(?:\\s+(?:(?:by|between|among|for)\\s+)?|\\s*/\\s*)(\\d{1,3})(?:\\s*(?:ways?|people|persons?))?(?:\\s*(?:with|\\+)\\s*(\\d{1,3})\\s*%\\s*(?:tip)?)?$"
    )
    private val BILL_SPLIT_EXPLICIT_REGEX = Regex(
        "^bill\\s+([\$€£¥₹]?)\\s*($AMOUNT_PATTERN)(?:\\s+(?:(?:split\\s+)?(?:by|between|among|for)\\s+|split\\s+)|\\s*/\\s*)(\\d{1,3})(?:\\s*(?:ways?|people|persons?))?(?:\\s*(?:with|\\+)\\s*(\\d{1,3})\\s*%\\s*(?:tip)?)?$"
    )
    private val BILL_WAYS_EXPLICIT_REGEX = Regex(
        "^bill\\s+([\$€£¥₹]?)\\s*($AMOUNT_PATTERN)\\s+(\\d{1,3})\\s+(?:ways?|people|persons?)(?:\\s*(?:with|\\+)\\s*(\\d{1,3})\\s*%\\s*(?:tip)?)?$"
    )

    // Color Studio patterns
    private val HEX_REGEX = Regex("^#([0-9a-fA-F]{3}|[0-9a-fA-F]{6}|[0-9a-fA-F]{8})$")
    private val RGB_REGEX = Regex(
        "^rgb\\(\\s*(\\d{1,3})\\s*,\\s*(\\d{1,3})\\s*,\\s*(\\d{1,3})\\s*\\)$"
    )
    private val RGBA_REGEX = Regex(
        "^rgba\\(\\s*(\\d{1,3})\\s*,\\s*(\\d{1,3})\\s*,\\s*(\\d{1,3})\\s*,\\s*(\\d+(?:\\.\\d+)?|\\.\\d+)(%?)\\s*\\)$"
    )
    private val HSL_REGEX = Regex("^hsl\\(\\s*(\\d{1,3})°?\\s*,\\s*(\\d{1,3})%?\\s*,\\s*(\\d{1,3})%?\\s*\\)$")
    private val NAMED_COLOR_REGEX = Regex("^(?:color|colour|hex|swatch|material color)\\s+([a-z][a-z ]{1,20})$")

    private val NAMED_COLORS: Map<String, Int> = mapOf(
        "red" to 0xFFD32F2F.toInt(),
        "crimson" to 0xFFDC143C.toInt(),
        "coral" to 0xFFFF6F61.toInt(),
        "terracotta" to 0xFFB85D43.toInt(),
        "orange" to 0xFFF57C00.toInt(),
        "amber" to 0xFFFFA000.toInt(),
        "gold" to 0xFFD4AF37.toInt(),
        "yellow" to 0xFFFBC02D.toInt(),
        "lime" to 0xFF827717.toInt(),
        "sage" to 0xFF3D8F68.toInt(),
        "green" to 0xFF2E7D32.toInt(),
        "emerald" to 0xFF10B981.toInt(),
        "forest" to 0xFF146C2E.toInt(),
        "teal" to 0xFF00796B.toInt(),
        "cyan" to 0xFF0097A7.toInt(),
        "sky" to 0xFF0288D1.toInt(),
        "blue" to 0xFF1976D2.toInt(),
        "pixel blue" to 0xFF0B57D0.toInt(),
        "periwinkle" to 0xFF567EF2.toInt(),
        "navy" to 0xFF1A237E.toInt(),
        "indigo" to 0xFF3F51B5.toInt(),
        "purple" to 0xFF6750A4.toInt(),
        "plum" to 0xFF7B5EA7.toInt(),
        "violet" to 0xFF7C4DFF.toInt(),
        "lavender" to 0xFF9575CD.toInt(),
        "magenta" to 0xFFC2185B.toInt(),
        "pink" to 0xFFD81B60.toInt(),
        "rose" to 0xFFE91E63.toInt(),
        "brown" to 0xFF6D4C41.toInt(),
        "slate" to 0xFF546E7A.toInt(),
        "gray" to 0xFF616161.toInt(),
        "grey" to 0xFF616161.toInt(),
        "charcoal" to 0xFF263238.toInt(),
        "black" to 0xFF121212.toInt(),
        "white" to 0xFFFFFFFF.toInt()
    )

    fun parse(rawQuery: String): SearchMiniInstrument? {
        val trimmed = rawQuery.trim()
        if (trimmed.length !in 4..64) return null
        parseColor(trimmed)?.let { return it }
        parseTipSplit(trimmed)?.let { return it }
        return null
    }

    private fun parseBillAmount(raw: String): Double? {
        val normalized = when {
            ',' in raw && '.' in raw -> raw.replace(",", "")
            ',' in raw -> {
                val afterLastComma = raw.substringAfterLast(',')
                if (afterLastComma.length == 3) raw.replace(",", "") else raw.replace(',', '.')
            }
            else -> raw
        }
        return normalized.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 && it <= 1_000_000.0 }
    }

    fun parseTipSplit(rawQuery: String): SearchMiniInstrument.TipSplit? {
        val q = rawQuery.trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")
        if ("tip" !in q && "split" !in q && !q.startsWith("bill ")) return null

        TIP_WITH_PCT_REGEX.matchEntire(q)?.let { m ->
            val pct = (m.groupValues[1].ifEmpty { m.groupValues[2] }).toIntOrNull()?.takeIf { it in 0..100 } ?: return null
            val sym = m.groupValues[3].ifEmpty { "$" }
            val bill = parseBillAmount(m.groupValues[4]) ?: return null
            val ways = if (m.groupValues[5].isEmpty()) 1 else (m.groupValues[5].toIntOrNull()?.takeIf { it in 1..20 } ?: return null)
            return SearchMiniInstrument.TipSplit(bill, pct, ways, sym)
        }
        TIP_PLAIN_REGEX.matchEntire(q)?.let { m ->
            val sym = m.groupValues[1].ifEmpty { m.groupValues[2] }.ifEmpty { "$" }
            val bill = parseBillAmount(m.groupValues[3]) ?: return null
            val pct = if (m.groupValues[4].isEmpty()) 20 else (m.groupValues[4].toIntOrNull()?.takeIf { it in 0..100 } ?: return null)
            val ways = if (m.groupValues[5].isEmpty()) 1 else (m.groupValues[5].toIntOrNull()?.takeIf { it in 1..20 } ?: return null)
            return SearchMiniInstrument.TipSplit(bill, pct, ways, sym)
        }
        val splitMatch = SPLIT_BILL_REGEX.matchEntire(q)
            ?: BILL_SPLIT_EXPLICIT_REGEX.matchEntire(q)
            ?: BILL_WAYS_EXPLICIT_REGEX.matchEntire(q)
        splitMatch?.let { m ->
            val sym = m.groupValues[1].ifEmpty { "$" }
            val bill = parseBillAmount(m.groupValues[2]) ?: return null
            val ways = m.groupValues[3].toIntOrNull()?.takeIf { it in 1..20 } ?: return null
            val pct = if (m.groupValues[4].isEmpty()) 0 else (m.groupValues[4].toIntOrNull()?.takeIf { it in 0..100 } ?: return null)
            return SearchMiniInstrument.TipSplit(bill, pct, ways, sym)
        }
        return null
    }

    fun parseColor(rawQuery: String): SearchMiniInstrument.ColorStudio? {
        val trimmed = rawQuery.trim()
        val lower = trimmed.lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")

        HEX_REGEX.matchEntire(trimmed)?.let { m ->
            val hex = m.groupValues[1].uppercase(Locale.ROOT)
            val argb = when (hex.length) {
                3 -> {
                    val r = hex[0].digitToInt(16) * 17
                    val g = hex[1].digitToInt(16) * 17
                    val b = hex[2].digitToInt(16) * 17
                    (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
                6 -> (0xFF shl 24) or hex.toInt(16)
                8 -> hex.toLong(16).toInt()
                else -> return null
            }
            return SearchMiniInstrument.ColorStudio(argb, "#$hex")
        }

        RGB_REGEX.matchEntire(lower)?.let { m ->
            val r = m.groupValues[1].toIntOrNull()?.takeIf { it in 0..255 } ?: return null
            val g = m.groupValues[2].toIntOrNull()?.takeIf { it in 0..255 } ?: return null
            val b = m.groupValues[3].toIntOrNull()?.takeIf { it in 0..255 } ?: return null
            val argb = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            return SearchMiniInstrument.ColorStudio(argb, "rgb($r, $g, $b)")
        }

        RGBA_REGEX.matchEntire(lower)?.let { m ->
            val r = m.groupValues[1].toIntOrNull()?.takeIf { it in 0..255 } ?: return null
            val g = m.groupValues[2].toIntOrNull()?.takeIf { it in 0..255 } ?: return null
            val b = m.groupValues[3].toIntOrNull()?.takeIf { it in 0..255 } ?: return null
            val rawAlpha = m.groupValues[4].toDoubleOrNull() ?: return null
            val isPct = m.groupValues[5] == "%"
            val alphaFrac = if (isPct) {
                if (rawAlpha !in 0.0..100.0) return null
                rawAlpha / 100.0
            } else {
                if (rawAlpha !in 0.0..1.0) return null
                rawAlpha
            }
            val a = (alphaFrac * 255.0).roundToInt().coerceIn(0, 255)
            val argb = (a shl 24) or (r shl 16) or (g shl 8) or b
            val label = if (a == 255) "rgb($r, $g, $b)" else String.format(Locale.US, "rgba(%d, %d, %d, %.2f)", r, g, b, alphaFrac)
            return SearchMiniInstrument.ColorStudio(argb, label)
        }

        HSL_REGEX.matchEntire(lower)?.let { m ->
            val h = m.groupValues[1].toIntOrNull()?.takeIf { it in 0..360 } ?: return null
            val s = m.groupValues[2].toIntOrNull()?.takeIf { it in 0..100 } ?: return null
            val l = m.groupValues[3].toIntOrNull()?.takeIf { it in 0..100 } ?: return null
            val argb = hslToArgb(h.toFloat(), s / 100f, l / 100f)
            return SearchMiniInstrument.ColorStudio(argb, "hsl($h°, $s%, $l%)")
        }

        NAMED_COLOR_REGEX.matchEntire(lower)?.let { m ->
            val name = m.groupValues[1].trim()
            val argb = NAMED_COLORS[name] ?: return null
            val pretty = name.split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
            return SearchMiniInstrument.ColorStudio(argb, pretty)
        }

        return null
    }

    private fun hslToArgb(hDeg: Float, s: Float, l: Float): Int {
        val c = (1f - abs(2f * l - 1f)) * s
        val x = c * (1f - abs((hDeg / 60f) % 2f - 1f))
        val m = l - c / 2f
        val (r1, g1, b1) = when {
            hDeg < 60f -> Triple(c, x, 0f)
            hDeg < 120f -> Triple(x, c, 0f)
            hDeg < 180f -> Triple(0f, c, x)
            hDeg < 240f -> Triple(0f, x, c)
            hDeg < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        val r = ((r1 + m) * 255f).roundToInt().coerceIn(0, 255)
        val g = ((g1 + m) * 255f).roundToInt().coerceIn(0, 255)
        val b = ((b1 + m) * 255f).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
}

object ColorContrastMath {

    fun formatHex(argb: Int): String {
        val a = (argb ushr 24) and 0xFF
        return if (a < 255) {
            String.format(Locale.US, "#%08X", argb)
        } else {
            String.format(Locale.US, "#%06X", argb and 0x00FFFFFF)
        }
    }

    fun formatRgb(argb: Int): String {
        val a = (argb ushr 24) and 0xFF
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        return if (a < 255) {
            String.format(Locale.US, "rgba(%d, %d, %d, %.2f)", r, g, b, a / 255.0)
        } else {
            "rgb($r, $g, $b)"
        }
    }

    fun formatHsl(argb: Int): String {
        val r = ((argb ushr 16) and 0xFF) / 255.0
        val g = ((argb ushr 8) and 0xFF) / 255.0
        val b = (argb and 0xFF) / 255.0
        val mx = max(r, max(g, b))
        val mn = min(r, min(g, b))
        val l = (mx + mn) / 2.0
        val d = mx - mn
        val s = if (d == 0.0) 0.0 else d / (1.0 - abs(2.0 * l - 1.0))
        val h = when {
            d == 0.0 -> 0.0
            mx == r -> (((g - b) / d) % 6.0) * 60.0
            mx == g -> (((b - r) / d) + 2.0) * 60.0
            else -> (((r - g) / d) + 4.0) * 60.0
        }.let { if (it < 0) it + 360.0 else it }
        return String.format(Locale.US, "hsl(%d°, %d%%, %d%%)", h.roundToInt(), (s * 100.0).roundToInt(), (l * 100.0).roundToInt())
    }

    /** Porter-Duff SRC_OVER compositing of [fgArgb] over an opaque [bgArgb] backdrop. */
    fun compositeOver(fgArgb: Int, bgArgb: Int): Int {
        val alpha = ((fgArgb ushr 24) and 0xFF) / 255.0
        if (alpha >= 1.0) return fgArgb
        if (alpha <= 0.0) return (0xFF shl 24) or (bgArgb and 0x00FFFFFF)
        val inv = 1.0 - alpha
        val fr = (fgArgb ushr 16) and 0xFF
        val fg = (fgArgb ushr 8) and 0xFF
        val fb = fgArgb and 0xFF
        val br = (bgArgb ushr 16) and 0xFF
        val bg = (bgArgb ushr 8) and 0xFF
        val bb = bgArgb and 0xFF
        val r = (fr * alpha + br * inv).roundToInt().coerceIn(0, 255)
        val g = (fg * alpha + bg * inv).roundToInt().coerceIn(0, 255)
        val b = (fb * alpha + bb * inv).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    fun relativeLuminance(argb: Int): Double {
        fun lin(ch: Int): Double {
            val s = (ch and 0xFF) / 255.0
            return if (s <= 0.04045) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * lin(argb ushr 16) + 0.7152 * lin(argb ushr 8) + 0.0722 * lin(argb)
    }

    /** WCAG 2.1 contrast ratio, compositing translucent [fgArgb] over opaque [bgArgb] before luminance evaluation. */
    fun contrastRatio(fgArgb: Int, bgArgb: Int): Double {
        val opaqueFg = compositeOver(fgArgb, bgArgb)
        val l1 = relativeLuminance(opaqueFg)
        val l2 = relativeLuminance(bgArgb)
        return (max(l1, l2) + 0.05) / (min(l1, l2) + 0.05)
    }

    fun wcagGrade(ratio: Double): String = when {
        ratio >= 7.0 -> "AAA"
        ratio >= 4.5 -> "AA"
        ratio >= 3.0 -> "AA Large"
        else -> "Fail"
    }

    /** Generates a tonal variant of [baseHct] at Material You HCT tone [tone] (0..100), preserving [alpha]. */
    fun atHctTone(baseHct: Hct, alpha: Int, tone: Double): Int {
        val rgb = Hct.from(baseHct.hue, baseHct.chroma, tone.coerceIn(0.0, 100.0)).toInt() and 0x00FFFFFF
        return ((alpha and 0xFF) shl 24) or rgb
    }

    /** Generates a tonal variant of [baseArgb] at Material You HCT tone [tone] (0..100), preserving alpha. */
    fun atHctTone(baseArgb: Int, tone: Double): Int =
        atHctTone(Hct.fromInt(baseArgb), (baseArgb ushr 24) and 0xFF, tone)
}
