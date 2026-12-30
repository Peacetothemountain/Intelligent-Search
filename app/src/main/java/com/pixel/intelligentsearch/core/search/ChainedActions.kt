package com.pixel.intelligentsearch.core.search

import com.pixel.intelligentsearch.core.search.NaturalLanguageIntentParser.ParsedIntent

/**
 * Two actions asked for in one breath, by NG Designs: "timer 10 min and text Sam I'm late", "set an alarm for 7am, then
 * play jazz". One tap runs both, in the order they were said.
 *
 * Split only where nothing is a guess: each half must read as a whole action by itself, in exactly one way. Only a timer,
 * or an alarm whose time was said, may come first: the words of a message, reminder or search run on past an "and"
 * ("text sam dinner at 7 and call me"), so what follows them is theirs. A call must name someone it can reach.
 */
internal object ChainedActions {
    data class Chain(val first: ParsedIntent, val second: ParsedIntent)

    private val JOINER = Regex("(?:\\s*,\\s*|\\s+)(?:and then|and|then)\\s+|\\s*,\\s+", RegexOption.IGNORE_CASE)

    /** A word or bare duration a lead timer or alarm begins with. Without one, "cats and dogs" isn't split at each "and". */
    private val LEAD_WORD = Regex(
        "timer|alarm|wake me|\\b\\d+\\s*(?:s|sec|secs|second|seconds|m|min|mins|minute|minutes|h|hr|hrs|hour|hours)\\b",
        RegexOption.IGNORE_CASE
    )

    fun parse(
        query: String,
        parse: (String) -> ParsedIntent?,
        parseShortTimer: (String) -> ParsedIntent.Timer? = { null }
    ): Chain? {
        if (!LEAD_WORD.containsMatchIn(query)) return null
        if (',' !in query && !query.contains(" and ", ignoreCase = true) && !query.contains(" then ", ignoreCase = true)) return null
        return JOINER.findAll(query).mapNotNull { joiner ->
            val firstText = query.substring(0, joiner.range.first)
            val first = (parse(firstText)?.takeIf(::mayLead) ?: parseShortTimer(firstText)) ?: return@mapNotNull null
            val second = parse(query.substring(joiner.range.last + 1))?.takeIf(::mayFollow) ?: return@mapNotNull null
            Chain(first, second)
        }.take(2).toList().singleOrNull()
    }

    private fun mayLead(action: ParsedIntent): Boolean = when (action) {
        is ParsedIntent.Timer -> true
        is ParsedIntent.Alarm -> action.certain
        else -> false
    }

    private fun mayFollow(action: ParsedIntent): Boolean = action !is ParsedIntent.PhoneCall || action.resolvedPhoneNumber != null
}
