package com.pixel.intelligentsearch.core.answers

import java.util.Locale

/**
 * The instant answer last on screen, which a short next search may be about: "weather austin", then "tomorrow".
 * Kept in memory only, and only for [LiveAnswerFollowUp.KEPT_MS].
 */
data class LiveAnswerSubject(val question: LiveAnswerQuery, val query: String, val shownAtMs: Long)

/**
 * The last local conversion or world-clock answer on screen, enabling zero-duplication follow-ups like
 * `"100 usd to eur"` -> `"in gbp"` / `"what about 250"` and `"time in tokyo"` -> `"what about london"`.
 */
sealed interface InstantFollowUpSubject {
    val query: String
    val shownAtMs: Long

    data class Conversion(
        val amount: String,
        val fromUnit: String,
        val toUnit: String,
        override val query: String,
        override val shownAtMs: Long
    ) : InstantFollowUpSubject

    data class WorldTime(
        override val query: String,
        override val shownAtMs: Long
    ) : InstantFollowUpSubject
}

/**
 * Reads a search as a follow-up to the answer before it, by NG Designs. The whole search has to be the follow-up
 * ("tomorrow", "what about dallas", "in celsius", "in french", "in gbp", "what about 250", "what about london"),
 * so an ordinary search never becomes one.
 */
object LiveAnswerFollowUp {
    const val KEPT_MS = 5 * 60 * 1000L

    private val LEAD = Regex("^(?:and|what about|how about|and what about|and how about) ")
    private val WHITESPACE = Regex("\\s+")
    private val NUMBER_ONLY = Regex("^-?\\d+(?:\\.\\d+)?$")
    private val TODAY = setOf("today", "tonight", "now")
    private val TOMORROW = setOf("tomorrow", "tmrw", "tmr", "tmw")
    private val SINGLE_LETTER_FOLLOW_UP_UNITS = setOf("c", "f", "k")
    private val ENGLISH_UNIT_COLLISIONS = setOf("in", "to", "try", "won", "real", "rand", "pen", "all")

    fun read(rawQuery: String, subject: LiveAnswerSubject?, nowMs: Long): LiveAnswerQuery? {
        if (subject == null || nowMs - subject.shownAtMs !in 0..KEPT_MS || rawQuery.length > 80) return null
        val sentence = rawQuery.trim().trimEnd('?', '.', '!').lowercase(Locale.ROOT).replace(WHITESPACE, " ").trim()
        if (sentence.isEmpty()) return null
        val words = sentence.replace(LEAD, "")
        val led = words.length != sentence.length
        return when (val question = subject.question) {
            is LiveAnswerQuery.Weather -> weather(question, words, led)
            is LiveAnswerQuery.Translate ->
                if (words.startsWith("in ") || words.startsWith("to ") || led) translation(question, words) else null
            else -> null
        }
    }

    /**
     * Rewrites a follow-up to a recent local conversion or world-clock answer into a full query that the existing
     * parsers already understand (zero duplicated unit, currency, or time-zone tables).
     */
    fun rewriteInstant(rawQuery: String, subject: InstantFollowUpSubject?, nowMs: Long): String? {
        if (subject == null || nowMs - subject.shownAtMs !in 0..KEPT_MS || rawQuery.length > 80) return null
        val sentence = rawQuery.trim().trimEnd('?', '.', '!').lowercase(Locale.ROOT).replace(WHITESPACE, " ").trim()
        if (sentence.isEmpty()) return null
        val words = sentence.replace(LEAD, "")
        val led = words.length != sentence.length
        return when (subject) {
            is InstantFollowUpSubject.Conversion -> {
                val targetPrefixed = words.startsWith("in ") || words.startsWith("to ")
                val body = when {
                    words.startsWith("in ") -> words.removePrefix("in ").trim()
                    words.startsWith("to ") -> words.removePrefix("to ").trim()
                    else -> words
                }
                if (body.isEmpty()) return null
                when {
                    // "what about 250", "and 12.5": change the amount while keeping the same unit pair.
                    led && NUMBER_ONLY.matches(body) -> "$body ${subject.fromUnit} to ${subject.toUnit}"
                    // "in gbp", "to km", "what about jpy": change the target unit while keeping amount + source unit.
                    // Block 1-letter non-temperature prefixes ("in m" while typing "in maps") and common English words
                    // ("to in", "to try", "in won", "in real") so ordinary phrases never flash or overwrite the subject.
                    (targetPrefixed || led) && !body.any { it.isDigit() } &&
                        (body.length >= 2 || body in SINGLE_LETTER_FOLLOW_UP_UNITS) &&
                        body !in ENGLISH_UNIT_COLLISIONS -> "${subject.amount} ${subject.fromUnit} to $body"
                    else -> null
                }
            }
            is InstantFollowUpSubject.WorldTime -> {
                val inPrefixed = words.startsWith("in ")
                if (!led && !inPrefixed) return null
                val place = (if (inPrefixed) words.removePrefix("in ") else words).trim()
                if (place.isEmpty() || place.any { it.isDigit() } || place in WorldClock.EVERYDAY_ZONE_WORDS) {
                    null
                } else {
                    "time in $place"
                }
            }
        }
    }

    /** Read by the weather parser itself, so a follow-up's place, day and unit mean what they mean in a full question. */
    private fun weather(before: LiveAnswerQuery.Weather, words: String, led: Boolean): LiveAnswerQuery.Weather? {
        if (words in TODAY) return before.copy(day = ForecastDay.TODAY)
        if (words in TOMORROW) return before.copy(day = ForecastDay.TOMORROW)
        val asPlace = words.startsWith("in ") || words.startsWith("for ")
        if (!asPlace && !led) return null
        val asked = LiveAnswerParser.parse(if (asPlace) "weather $words" else "weather in $words") as? LiveAnswerQuery.Weather ?: return null
        val namesDay = words.split(' ').any { it in TODAY || it in TOMORROW }
        if (asked.place == null) {
            if (!namesDay && asked.unit == null) return null
            return before.copy(
                day = if (namesDay) asked.day else before.day,
                unit = asked.unit ?: before.unit
            )
        }
        return asked.copy(day = if (namesDay) asked.day else before.day, unit = asked.unit ?: before.unit)
    }

    private fun translation(before: LiveAnswerQuery.Translate, words: String): LiveAnswerQuery.Translate? {
        val language = words.removePrefix("in ").removePrefix("to ")
        val asked = LiveAnswerParser.parse("translate hello to $language") as? LiveAnswerQuery.Translate ?: return null
        val target = asked.targetLanguage?.takeIf { asked.text.equals("hello", ignoreCase = true) } ?: return null
        return before.copy(targetLanguage = target)
    }
}
