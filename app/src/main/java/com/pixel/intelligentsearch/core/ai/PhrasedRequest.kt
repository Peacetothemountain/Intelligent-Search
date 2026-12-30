package com.pixel.intelligentsearch.core.ai

import java.util.Locale

/**
 * Requests said in the user's own words ("don't let me forget the dentist tomorrow at 3"), which the app's reader has
 * no phrase for, by NG Designs. The phone's AI only rewrites one into a phrase that reader knows; the reader still
 * decides what it means, and the row it makes always waits for a tap.
 */
object PhrasedRequest {
    private const val MIN_WORDS = 4
    private const val MAX_LENGTH = 160

    const val INSTRUCTIONS = "Rewrite the request as one command, in exactly one of these forms:\n" +
        "remind me to TASK DAY at TIME\n" +
        "set alarm for TIME DAY\n" +
        "set timer for LENGTH\n" +
        "call NAME\n" +
        "text NAME MESSAGE\n" +
        "navigate to PLACE\n" +
        "Use only the request's own words, names and times. Never add a time, a day, AM or PM it doesn't say. " +
        "Reply NONE if it is a question, a web search, or asks for anything else. Reply with the command only.\n" +
        "Request: don't let me forget the dentist tomorrow at 3pm\nCommand: remind me to dentist tomorrow at 3pm\n" +
        "Request: let sarah know i'm running late\nCommand: text sarah i'm running late\n" +
        "Request: how to wake up early in winter\nCommand: NONE"

    /** Words a request for one of [INSTRUCTIONS]'s actions has; anything else never reaches the phone's AI. */
    private val ASKS = Regex(
        "\\b(?:remind|reminder|forget|remember|alarm|wake|timer|countdown|call|ring|phone|dial|text|message|tell|" +
            "let .+ know|directions|navigate|take me|get me to|drive me|nudge|ping|buzz)\\b"
    )
    private val ASKS_A_QUESTION = Regex("^(?:how|what|whats|what's|why|who|when|where|which|is|are|was|were|does|did|do|should|best|cheap|buy)\\b")

    fun mayBeOne(query: String): Boolean {
        val text = query.trim().lowercase(Locale.ROOT)
        return text.length <= MAX_LENGTH && !text.endsWith('?') && !text.startsWith("ask ") &&
            text.split(SPACES).size >= MIN_WORDS && !ASKS_A_QUESTION.containsMatchIn(text) && ASKS.containsMatchIn(text)
    }

    private val SPACES = Regex("\\s+")
    private val WORDS = Regex("[\\p{L}\\p{N}']+")

    /** The commands' own words, which the request needn't have said. */
    private val COMMAND_WORDS = setOf(
        "remind", "me", "to", "set", "alarm", "timer", "for", "call", "text", "navigate", "at", "on", "the", "a", "an", "in", "and"
    )
    private val NUMBER_WORDS = mapOf(
        "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6, "seven" to 7, "eight" to 8,
        "nine" to 9, "ten" to 10, "eleven" to 11, "twelve" to 12, "fifteen" to 15, "twenty" to 20, "thirty" to 30,
        "forty" to 40, "fifty" to 50, "sixty" to 60, "noon" to 12, "midday" to 12, "midnight" to 12, "half" to 30,
        "quarter" to 15
    )
    private val ONE_OF = Regex("\\ban? (?:hour|minute)\\b")
    private val SAYS_PM = Regex("\\b(?:afternoon|evening|tonight|night|noon|midday)\\b|(?:\\b|(?<=\\d))p\\.?m\\b")
    private val SAYS_AM = Regex("\\b(?:morning|midnight|tonight|night)\\b|(?<!\\bi )(?:\\b|(?<=\\d))a\\.?m\\b")
    private val SAYS_MINUTES = Regex("\\b\\d*\\s?(?:m|mins?|minutes?)\\b|half|quarter")
    private val SAYS_HOURS = Regex("\\b\\d*\\s?(?:h|hrs?|hours?)\\b")
    private val SAYS_SECONDS = Regex("\\b\\d*\\s?(?:s|secs?|seconds?)\\b")
    private val FORGET_NOT = Regex("\\b(?:don'?t|do not|never|not) (?:let me |to )?forget\\b")
    private val UNDOES = Regex(
        "\\b(?:don'?t|do not|never|not)\\s+(?:ever\\s+)?(?:call|ring|phone|dial|text|message|sms|email|mail|tell|let|" +
            "remind|set|start|create|make|add|schedule|send|wake|alarm|timer|navigate|drive|take|get|directions?|play|listen|ping|buzz|nudge)\\b|" +
            "\\b(?:cancel|stop|delete|remove|turn off|dismiss)\\s+(?:(?:my|the|this|that|an?|all|every)\\s+)*(?:[\\p{L}\\p{N}:'-]+\\s+){0,3}" +
            "(?:alarms?|timers?|reminders?|countdowns?|calls?|calling)\\b"
    )
    private val CLOCK = Regex("(\\d+)(am|pm|h|m|min|mins|hr|hrs|s)?")

    private val COMMAND_PREFIX = Regex("^command\\s*:\\s*", RegexOption.IGNORE_CASE)

    /**
     * [said] when it only repeats what [request] said, else null: every name, word, number, and AM or PM in it has to
     * come from the request, so the model can't invent a time or a person.
     */
    fun checked(request: String, said: String): String? {
        val rawLine = said.trim().lineSequence().firstOrNull()?.trim().orEmpty()
        val command = COMMAND_PREFIX.replace(rawLine, "").trim().trim('"', '.', '`')
        if (command.isEmpty() || command.equals("none", ignoreCase = true)) return null
        val asked = request.lowercase(Locale.ROOT).replace('’', '\'')
        val askedWords = WORDS.findAll(asked).map { it.value }.toSet()
        val askedNumbers = Regex("\\d+").findAll(asked).map { it.value.trimStart('0') }.toSet() +
            askedWords.mapNotNull { NUMBER_WORDS[it]?.toString() } + (if (ONE_OF.containsMatchIn(asked)) setOf("1") else emptySet())
        // "Don't call Sarah", "cancel my alarm": the opposite of the command it would become.
        if (UNDOES.containsMatchIn(FORGET_NOT.replace(asked, ""))) return null
        val sayable = WORDS.findAll(command.lowercase(Locale.ROOT).replace('’', '\'')).map { it.value }.all { word ->
            val clock = CLOCK.matchEntire(word)
            when {
                word == "am" -> SAYS_AM.containsMatchIn(asked)
                word == "pm" -> SAYS_PM.containsMatchIn(asked)
                clock != null -> {
                    val (number, unit) = clock.destructured
                    (number.trimStart('0').isEmpty() || number.trimStart('0') in askedNumbers) &&
                        (unit != "am" || SAYS_AM.containsMatchIn(asked)) && (unit != "pm" || SAYS_PM.containsMatchIn(asked))
                }
                word in COMMAND_WORDS || word in askedWords -> true
                word.startsWith("minute") -> SAYS_MINUTES.containsMatchIn(asked)
                word.startsWith("hour") -> SAYS_HOURS.containsMatchIn(asked)
                word.startsWith("second") -> SAYS_SECONDS.containsMatchIn(asked)
                // "call" for "calling": the same word in another form.
                else -> askedWords.any { sameWord(it, word) }
            }
        }
        return command.takeIf { sayable }
    }

    private fun sameWord(one: String, other: String): Boolean {
        val (short, long) = if (one.length <= other.length) one to other else other to one
        return short.length >= 3 && long.length - short.length <= 3 && long.startsWith(short)
    }
}
