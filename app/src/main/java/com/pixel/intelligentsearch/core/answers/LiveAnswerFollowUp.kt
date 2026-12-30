package com.pixel.intelligentsearch.core.answers

import java.util.Locale

/**
 * The instant answer last on screen, which a short next search may be about: "weather austin", then "tomorrow".
 * Kept in memory only, and only for [LiveAnswerFollowUp.KEPT_MS].
 */
data class LiveAnswerSubject(val question: LiveAnswerQuery, val query: String, val shownAtMs: Long)

/**
 * Reads a search as a follow-up to the answer before it, by NG Designs. The whole search has to be the follow-up
 * ("tomorrow", "what about dallas", "in celsius", "in french"), so an ordinary search never becomes one.
 */
object LiveAnswerFollowUp {
    const val KEPT_MS = 5 * 60 * 1000L

    private val LEAD = Regex("^(?:and|what about|how about|and what about|and how about) ")
    private val WHITESPACE = Regex("\\s+")
    private val TODAY = setOf("today", "tonight", "now")
    private val TOMORROW = setOf("tomorrow", "tmrw", "tmr", "tmw")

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
