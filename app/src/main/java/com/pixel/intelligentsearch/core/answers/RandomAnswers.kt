package com.pixel.intelligentsearch.core.answers

import java.text.NumberFormat
import java.util.Locale
import kotlin.random.Random

/**
 * Chance answers, drawn on the device:
 * - "flip a coin", "coin toss", "heads or tails": Heads or Tails
 * - "roll a die", "roll 2 dice", "roll a d20", "roll 2d6": each roll and their total
 * - "random number" (1 to 100), "random number 1-100", "random 1 to 10", "pick a number between 1 and 6": a whole number
 *
 * Only these whole shapes are answered, so a search such as "random" or "coin" is left alone. [random] draws (fixed in
 * tests) and numbers are written with [locale]'s digits, the phone's when not given.
 */
class RandomAnswers(private val random: Random = Random.Default, private val locale: Locale? = null) {

    /** An answer: [title] for the card's large line (the outcome), [subtitle] under it saying what was drawn. */
    data class RandomAnswer(val title: String, val subtitle: String)

    /** What kind of chance draw a query asks for, and the label for its inline re-roll action. */
    enum class Kind(val actionLabel: String) {
        COIN("Flip again"),
        DICE("Roll again"),
        NUMBER("Re-roll")
    }

    /** The kind of chance query [rawQuery] represents, or null when it doesn't ask for chance. */
    fun kindOf(rawQuery: String): Kind? {
        val query = normalize(rawQuery) ?: return null
        if (query in COIN_PHRASES) return Kind.COIN
        if (("roll" in query || "throw" in query) && parseDice(query) != null) return Kind.DICE
        if (("random" in query || "rng" in query || "number" in query) && parseNumberBounds(query) != null) return Kind.NUMBER
        return null
    }

    /** The answer to [rawQuery], or null when it doesn't ask for chance. */
    fun evaluate(rawQuery: String): RandomAnswer? {
        val query = normalize(rawQuery) ?: return null
        if (query in COIN_PHRASES) return RandomAnswer(if (random.nextBoolean()) "Heads" else "Tails", "Coin flip")
        if ("roll" in query || "throw" in query) {
            dice(query)?.let { return it }
        }
        if ("random" in query || "rng" in query || "number" in query) {
            number(query)?.let { return it }
        }
        return null
    }

    /** Draws a fresh outcome for the same chance query [rawQuery], or null if [rawQuery] is not a chance query. */
    fun reroll(rawQuery: String): RandomAnswer? = evaluate(rawQuery)

    private fun parseDice(query: String): Pair<Int, Int>? {
        val match = DICE_REGEX.matchEntire(query) ?: return null
        val count = match.groupValues[1].toIntOrNull() ?: 1
        val sides = match.groupValues[2].toIntOrNull() ?: DEFAULT_SIDES
        if (count !in 1..MAX_DICE || sides !in 2..MAX_SIDES) return null
        return count to sides
    }

    /** "roll a die", "roll 2 dice", "roll a d20", "roll 2d6": up to [MAX_DICE] dice of 2 to [MAX_SIDES] sides. */
    private fun dice(query: String): RandomAnswer? {
        val (count, sides) = parseDice(query) ?: return null
        val rolls = List(count) { random.nextInt(1, sides + 1) }
        val total = rolls.sum().toLong()
        val shown = rolls.take(SHOWN_ROLLS).joinToString(" + ") { format(it.toLong()) } + if (count > SHOWN_ROLLS) " + …" else ""
        // Dice notation is never grouped: "1d1000", not "1d1,000".
        val dice = "${format(count.toLong(), grouped = false)}d${format(sides.toLong(), grouped = false)}"
        return RandomAnswer(format(total), if (count == 1) "Dice roll · $dice" else "Dice roll · $dice: $shown")
    }

    private fun parseNumberBounds(query: String): Pair<Long, Long>? {
        val match = NUMBER_REGEX.matchEntire(query) ?: BARE_RANGE_REGEX.matchEntire(query) ?: return null
        // Each pattern's range is both bounds or neither.
        val bounds = match.groupValues.drop(1).filter { it.isNotEmpty() }.map { it.toLongOrNull() ?: return null }
        val low = bounds.getOrElse(0) { DEFAULT_LOW }
        val high = bounds.getOrElse(1) { DEFAULT_HIGH }
        return if (low <= high) low to high else high to low
    }

    /** "random number", "random number 1-100", "random 1 to 10", "pick a number between 1 and 6". */
    private fun number(query: String): RandomAnswer? {
        val (from, to) = parseNumberBounds(query) ?: return null
        val drawn = random.nextLong(from, to + 1)
        return RandomAnswer(format(drawn), "Random number from ${format(from)} to ${format(to)}")
    }

    private fun format(value: Long, grouped: Boolean = true): String =
        NumberFormat.getIntegerInstance(locale ?: Locale.getDefault()).apply { isGroupingUsed = grouped }.format(value)

    private fun normalize(raw: String): String? {
        val text = raw.trim().trimEnd('?', '.', '!').trim()
        if (text.isEmpty() || text.length > MAX_QUERY_LENGTH) return null
        if (!mayBeRandom(text)) return null
        var needsWsCollapse = false
        var prevWasSpace = false
        for (i in 0 until text.length) {
            val c = text[i]
            if (c.isWhitespace()) {
                if (c != ' ' || prevWasSpace) {
                    needsWsCollapse = true
                    break
                }
                prevWasSpace = true
            } else {
                prevWasSpace = false
            }
        }
        val lower = text.lowercase(Locale.ROOT)
        return if (needsWsCollapse) lower.replace(WHITESPACE, " ") else lower
    }

    private fun mayBeRandom(text: String): Boolean =
        text.contains("coin", ignoreCase = true) ||
            text.contains("heads", ignoreCase = true) ||
            text.contains("roll", ignoreCase = true) ||
            text.contains("throw", ignoreCase = true) ||
            text.contains("random", ignoreCase = true) ||
            text.contains("rng", ignoreCase = true) ||
            text.contains("number", ignoreCase = true)

    companion object {
        /** Infers the chance [Kind] from a formatted subtitle when the raw query is not available. */
        fun kindFromSubtitle(subtitle: String): Kind = when {
            subtitle.startsWith("Coin", ignoreCase = true) -> Kind.COIN
            subtitle.startsWith("Dice", ignoreCase = true) -> Kind.DICE
            else -> Kind.NUMBER
        }

        private const val MAX_QUERY_LENGTH = 60
        private const val DEFAULT_SIDES = 6
        private const val MAX_DICE = 100
        private const val MAX_SIDES = 1000
        private const val SHOWN_ROLLS = 10
        private const val DEFAULT_LOW = 1L
        private const val DEFAULT_HIGH = 100L
        private val WHITESPACE = Regex("\\s+")

        private val COIN_PHRASES = setOf(
            "flip a coin", "flip coin", "flip the coin", "coin flip", "coin toss", "toss a coin", "toss coin",
            "toss the coin", "heads or tails"
        )

        private val DICE_REGEX = Regex("^(?:roll|throw)(?: (?:a|an|one|the))?(?: (\\d{1,3}))? ?(?:d(\\d{1,4})|dice|die)$|^dice roll$")

        /** Up to 12 digits a side, so the range and the draw stay well inside a Long. */
        private const val BOUND = "(-?\\d{1,12})"
        private const val RANGE = "(?: (?:between|from))? $BOUND ?(?:-|–|to|and|through|thru) ?$BOUND"
        private val NUMBER_REGEX = Regex(
            "^(?:(?:pick|choose|generate|give me|get) )?(?:a )?(?:random number|random integer|random int|random num|rng)(?:$RANGE)?$"
        )
        private val BARE_RANGE_REGEX = Regex(
            "^(?:(?:pick|choose|generate|give me) )?(?:a )?random$RANGE$|^(?:pick|choose) (?:a )?number$RANGE$"
        )
    }
}
