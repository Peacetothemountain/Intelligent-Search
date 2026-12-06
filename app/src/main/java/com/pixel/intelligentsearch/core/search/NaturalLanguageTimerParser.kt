package com.pixel.intelligentsearch.core.search

import com.pixel.intelligentsearch.core.search.NaturalLanguageIntentParser.ParsedIntent
import com.pixel.intelligentsearch.core.util.Durations

/**
 * Timer phrase parser delegated to by [NaturalLanguageIntentParser].
 * Parses explicit durations, mixed units, fractions, spelled numbers (1–99), and clock-style fallbacks (`1:30`).
 */
internal object NaturalLanguageTimerParser {

    private const val MAX_TIMER_SECONDS = 24L * 60L * 60L

    private val TIMER_PREFIXES = listOf(
        "set a timer for ", "set a timer ", "start a timer for ", "start a timer ",
        "set timer for ", "set timer ", "start timer for ", "start timer ", "timer for ", "timer "
    )

    // One part of a timer's length: an amount and its unit, which must end there ("10ms" is no 10 minutes). The amount
    // is a number with a decimal point or comma ("1.5 hours", "2,5 min"), a half or a quarter written as a fraction,
    // with a whole number before it or not ("1/2 hour", "1 1/2 hours", "3/4 of an hour"), or words ("an hour", "one
    // minute", "half an hour", "a half hour", "a quarter of an hour"). Nothing may come right before it that would
    // make it part of a longer number ("1/2 hour" was read as "2 hour") or word; a unit may ("1h30m").
    private val TIMER_PART_REGEX = Regex(
        "(?:(?<![\\p{N}.,/])(?:(?:(\\d+)\\s+)?([13])/([24])(?:\\s+of)?(?:\\s+an?)?\\s*|(\\d+(?:[.,]\\d+)?)\\s*)|" +
            "(?<![\\p{L}\\p{N}])(half\\s+an?|an?\\s+half|an?\\s+quarter(?:\\s+of\\s+an?)?|quarter\\s+of\\s+an?|an?|one)\\s+)" +
            "(h|hrs?|hours?|m|mins?|minutes?|s|secs?|seconds?)(?!\\p{L})"
    )

    // What may join two parts: "1h30m", "1 hour 30 minutes", "1 hour, 30 minutes", "an hour and 15 minutes".
    private val TIMER_JOIN_REGEX = Regex("\\s*(?:,\\s*)?(?:(?:and|&)\\s*)?")
    private val TIMER_CLOCK_REGEX = Regex("(\\d{1,2}):(\\d{2})(?::(\\d{2}))?")
    // A bare number at the end, after the last unit: "2 hours 30" is 2 h 30 min, "1 m 30" is 1 min 30 s.
    private val TIMER_TRAILING_AMOUNT_REGEX = Regex("^\\s*(\\d+)\\s*$")
    private val TIMER_AND_A_HALF_REGEX = Regex("^\\s*and\\s+a\\s+half(?!\\p{L})")
    // "2 and a half minutes" is 2.5 minutes.
    private val TIMER_NUMBER_AND_A_HALF_REGEX = Regex(
        "(?<![\\d.,])(\\d+)\\s+and\\s+a\\s+half\\s+(?=(?:h|hrs?|hours?|m|min|mins|minutes?|s|sec|secs|seconds?)(?!\\p{L}))"
    )

    /**
     * Words left beside a timer's length that are part of a length the reader didn't read: a unit, "half", or an
     * amount in words it doesn't turn into digits ([spellNumbers]): "a hundred minutes", "a couple of minutes".
     */
    private val TIMER_LENGTH_WORDS = setOf(
        "h", "hr", "hrs", "hour", "hours", "m", "min", "mins", "minute", "minutes", "s", "sec", "secs", "second", "seconds",
        "half", "halves", "quarter", "quarters", "hundred", "thousand", "dozen", "couple", "few", "several", "zero"
    )

    /** The numbers people spell out, one to nineteen and the tens to ninety, which [spellNumbers] writes as digits. */
    private val UNITS_IN_WORDS = listOf(
        "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve", "thirteen",
        "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen"
    )
    private val TENS_IN_WORDS = listOf("twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety")

    // "twenty five", "twenty-five", "thirty", "fifteen": a number spelled out, read whole.
    private val NUMBER_IN_WORDS_REGEX = Regex(
        "(?<![\\p{L}\\p{N}])(?:(${TENS_IN_WORDS.joinToString("|")})(?:[\\s-](${UNITS_IN_WORDS.take(9).joinToString("|")}))?|" +
            "(${UNITS_IN_WORDS.joinToString("|")}))(?![\\p{L}\\p{N}])"
    )

    /**
     * Numbers spelled out that a task may not hold ([NaturalLanguageIntentParser.isPlainTask]), as it may hold no
     * digit: "in fifteen", "an hour thirty", "half five", "ten past five" are times the reader doesn't read. "One" is
     * left out, as it is as often a word ("pick one up").
     */
    internal val NUMBER_WORDS: Set<String> = (UNITS_IN_WORDS.drop(1) + TENS_IN_WORDS + listOf("hundred")).toSet()

    /** Words after a number that make it part of a length, not a count of things ("3 to 4 minutes", "45 min then 10"). */
    private val NOT_COUNTED_AFTER = setOf(
        "to", "or", "and", "then", "plus", "minus", "times", "x", "of", "for", "at", "in", "on", "by", "with", "from", "more", "less"
    )

    // A timer can't run backward: "timer -5 minutes" is no timer rather than a 5 minute one.
    private val NEGATIVE_AMOUNT_REGEX = Regex("-\\s*\\d")
    private val TIMER_LABEL_EDGE_REGEX = Regex(
        "^(?:for|named|called|labeled|labelled)\\s+|\\s+(?:for|named|called|labeled|labelled)$",
        RegexOption.IGNORE_CASE
    )

    private data class ParsedLength(val seconds: Long, val label: String)

    /**
     * Reads a timer from [lower]: one length, read whole, with words around it only if they say what it is for
     * ("timer 10 min pasta", "timer 10 min 2 eggs").
     */
    fun parseTimer(lower: String): ParsedIntent.Timer? {
        val matchedPrefix = TIMER_PREFIXES.firstOrNull { lower.startsWith(it) } ?: return null
        val remainder = spellNumbers(lower.removePrefix(matchedPrefix).trim()).replace(TIMER_NUMBER_AND_A_HALF_REGEX, "$1.5 ")
        if (NEGATIVE_AMOUNT_REGEX.containsMatchIn(remainder)) return null

        val parsed = timerLength(remainder) ?: timerFallback(remainder)?.let { ParsedLength(it, "") } ?: return null
        // AlarmClock.EXTRA_LENGTH only accepts 1..86400 seconds. Anything larger is rejected rather than
        // clamped so a typo never silently becomes a different duration.
        if (parsed.seconds <= 0L || parsed.seconds > MAX_TIMER_SECONDS) return null
        val durationSeconds = parsed.seconds.toInt()

        return ParsedIntent.Timer(
            durationSeconds = durationSeconds,
            label = "Timer ${Durations.short(durationSeconds.toLong())}",
            intent = NaturalLanguageIntentParser.timerIntent(durationSeconds, parsed.label)
        )
    }

    /**
     * The seconds and optional label of the one length [text] holds, read whole, or null when it holds none, exceeds
     * [MAX_TIMER_SECONDS], or leaves unreadable words behind ([parseTimer]).
     */
    private fun timerLength(text: String): ParsedLength? {
        val first = TIMER_PART_REGEX.find(text) ?: return null
        var total = 0.0
        val units = HashSet<Char>()
        var part: MatchResult = first
        while (true) {
            val unit = part.groupValues[6][0]
            if (!units.add(unit)) return null
            val amount = timerAmount(part)
            if (!amount.isFinite()) return null
            val partSeconds = amount * unitSecondsOf(unit)
            if (!partSeconds.isFinite() || partSeconds > MAX_TIMER_SECONDS) return null
            total += partSeconds
            if (total > MAX_TIMER_SECONDS) return null
            val next = TIMER_PART_REGEX.find(text, part.range.last + 1) ?: break
            if (!TIMER_JOIN_REGEX.matches(text.substring(part.range.last + 1, next.range.first))) break
            part = next
        }
        var end = part.range.last + 1
        val lastUnit = part.groupValues[6][0]
        val rest = text.substring(end)
        val half = TIMER_AND_A_HALF_REGEX.find(rest)
        val trailing = TIMER_TRAILING_AMOUNT_REGEX.find(rest)
        when {
            // "1 hour and a half" is half the last unit more.
            half != null && lastUnit != 's' -> {
                total += unitSecondsOf(lastUnit) / 2.0
                end += half.range.last + 1
            }
            // More than 59 of the next smaller unit is a typo, not a longer timer.
            trailing != null && lastUnit != 's' -> {
                val amount = trailing.groupValues[1].toLongOrNull()?.takeIf { it < 60L } ?: return null
                total += amount * unitSecondsOf(lastUnit) / 60.0
                end = text.length
            }
        }
        val beforeText = text.substring(0, first.range.first)
        val afterText = text.substring(end)
        if (!isTimerLabel(beforeText) || !isTimerLabel(afterText)) {
            return null
        }
        return ParsedLength(Math.round(total), extractTimerLabel(beforeText, afterText))
    }

    private fun extractTimerLabel(before: String, after: String): String {
        val parts = listOf(before, after).mapNotNull { part ->
            part.trim(*NaturalLanguageIntentParser.TASK_WORD_TRIM)
                .replace(NaturalLanguageIntentParser.WHITESPACE_REGEX, " ")
                .replace(TIMER_LABEL_EDGE_REGEX, "")
                .trim(*NaturalLanguageIntentParser.TASK_WORD_TRIM)
                .takeIf { it.isNotEmpty() }
        }
        return parts.joinToString(" ")
    }

    /** The amount of one [TIMER_PART_REGEX] part: "1.5", "1 1/2", "3/4 of an", "half an", "a quarter of an", "one". */
    private fun timerAmount(part: MatchResult): Double {
        val g = part.groupValues
        return when {
            g[3].isNotEmpty() -> (g[1].toDoubleOrNull() ?: 0.0) + g[2].toDouble() / g[3].toDouble()
            g[4].isNotEmpty() -> g[4].replace(',', '.').toDoubleOrNull() ?: 0.0
            "half" in g[5] -> 0.5
            "quarter" in g[5] -> 0.25
            else -> 1.0
        }
    }

    /** [text] with each number spelled out from one to ninety-nine written in digits: "twenty five minutes" is "25 minutes". */
    private fun spellNumbers(text: String): String = text.replace(NUMBER_IN_WORDS_REGEX) { match ->
        val tens = match.groupValues[1]
        if (tens.isNotEmpty()) {
            val units = match.groupValues[2].takeIf { it.isNotEmpty() }?.let { UNITS_IN_WORDS.indexOf(it) + 1 } ?: 0
            ((TENS_IN_WORDS.indexOf(tens) + 2) * 10 + units).toString()
        } else {
            (UNITS_IN_WORDS.indexOf(match.groupValues[3]) + 1).toString()
        }
    }

    private fun unitSecondsOf(unit: Char): Long = when (unit) {
        'h' -> 3600L
        'm' -> 60L
        else -> 1L
    }

    /**
     * Whether [words], what is before or after a timer's length, only say what the timer is for: no unit or "half"
     * left over, and a number only where it counts a following noun ("2 eggs", "timer 10 min 2 eggs").
     */
    private fun isTimerLabel(words: String): Boolean {
        val tokens = words.split(NaturalLanguageIntentParser.WHITESPACE_REGEX)
            .map { it.trim(*NaturalLanguageIntentParser.TASK_WORD_TRIM) }
            .filter { it.isNotEmpty() }
        for ((index, token) in tokens.withIndex()) {
            if (token in TIMER_LENGTH_WORDS) return false
            if (token.none { it.isDigit() || Character.getType(it) == Character.OTHER_NUMBER.toInt() }) continue
            val counted = tokens.getOrNull(index + 1)
            if (!token.all { it.isDigit() } || counted == null || counted.none { it.isLetter() } ||
                counted in NOT_COUNTED_AFTER || counted in TIMER_LENGTH_WORDS
            ) return false
        }
        return true
    }

    /**
     * A length with no unit: "timer 15" is 15 minutes, "timer 1:30" 1 min 30 s, "timer 1:05:00" 1 h 5 min. Only the
     * whole of [text] counts; concatenating every digit turned "timer 1:30" into 130 minutes.
     */
    private fun timerFallback(text: String): Long? {
        TIMER_CLOCK_REGEX.matchEntire(text)?.let { clock ->
            val parts = clock.groupValues.drop(1).filter { it.isNotEmpty() }.map { it.toLong() }
            if (parts.drop(1).any { it >= 60L }) return null
            return if (parts.size == 3) parts[0] * 3600L + parts[1] * 60L + parts[2] else parts[0] * 60L + parts[1]
        }
        val minutes = text.toLongOrNull()?.takeIf { it in 1L..(MAX_TIMER_SECONDS / 60L) } ?: return null
        return minutes * 60L
    }
}
