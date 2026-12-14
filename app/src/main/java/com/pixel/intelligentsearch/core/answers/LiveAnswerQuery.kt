package com.pixel.intelligentsearch.core.answers

import java.util.Locale

/** Which day a weather question is about. */
enum class ForecastDay { TODAY, TOMORROW }

/**
 * A question the overlay can answer inline, read from the query by [LiveAnswerParser]: a word to define, the
 * weather somewhere, text to translate, or today's screen time.
 */
sealed interface LiveAnswerQuery {
    /**
     * Define [word]. [explicit] when the query asked for a definition in so many words ("define x", "x meaning"); a
     * bare "word?" isn't, so it gets no tap-through card when no definition can be shown.
     */
    data class Define(val word: String, val explicit: Boolean) : LiveAnswerQuery

    /**
     * The forecast for [day] in [place], or at the user's home location when [place] is null, in the [unit] the query
     * named ("weather in celsius"); null uses the scale of the phone's region.
     */
    data class Weather(val place: String?, val day: ForecastDay, val unit: TemperatureUnit? = null) : LiveAnswerQuery

    /**
     * Translate [text] into [targetLanguage], one of [TranslationLanguages.CODES] (null: the phone's language), from
     * [sourceLanguage] (null: let Google Translate tell).
     */
    data class Translate(val text: String, val targetLanguage: String?, val sourceLanguage: String?) : LiveAnswerQuery

    /** Today's screen time and the apps that took it. */
    data object ScreenTime : LiveAnswerQuery

    /** A concise Wikipedia article summary for [topic]. */
    data class Wikipedia(val topic: String) : LiveAnswerQuery
}

/**
 * Reads instant-answer questions out of a query. Pure and cheap: it runs on every keystroke, so every pattern is
 * compiled once. Order matters where phrasings overlap: screen time, then "define ..." in so many words, then
 * translations ("weather in french" is a translation, not a place), then weather, then the looser definition forms.
 */
object LiveAnswerParser {

    /** Quotes people put around a word or phrase: straight and curly, single and double. */
    private val QUOTES = charArrayOf('"', '\'', '“', '”', '‘', '’')
    private const val ENGLISH = "en"

    /** Longest text a query offers to translate; anything longer is better pasted into a translator. */
    const val MAX_TRANSLATE_CHARS = 500
    private const val MAX_WIKI_TOPIC_CHARS = 80
    private const val MAX_WIKI_QUESTION_WORDS = 6
    private const val MAX_WIKI_EXPLICIT_WORDS = 8

    /** Deferred holder for whitespace regex so single-word queries never touch java.util.regex. */
    private object CommonPatterns {
        val WHITESPACE = Regex("\\s+")
    }

    private object ScreenTimeRules {
        val PATTERNS = listOf(
            Regex("^(?:what(?:'s| is) )?(?:my |today'?s |todays )?screen ?time(?: today)?$"),
            Regex("^how (?:long|much(?: time)?) (?:have i (?:been|spent) |did i spend |i spent )?(?:on|using|used) (?:my |the )?phone(?: today)?$"),
            Regex("^(?:my )?phone usage(?: today)?$")
        )
    }

    private object DefinitionRules {
        val PREFIXES = listOf(
            "define ", "definition of ", "meaning of ", "what is the meaning of ", "what's the meaning of ",
            "whats the meaning of "
        )
        val SUFFIX = Regex("^(.+?) (?:meaning|definition|define|defined)$")
        val WHAT_DOES_MEAN = Regex("^what (?:does|do) (.+?) mean$")
        val WHATS_MEAN = Regex("^what(?:'s| is) (.+?) mean$")
        val BARE_QUESTION_WORD = Regex("^([\\p{L}][\\p{L}'-]{1,29})\\?$")
        /** An English word or short phrase: letters, with inner apostrophes, hyphens and spaces. */
        val DEFINABLE = Regex("^[\\p{L}][\\p{L}'\\- ]{0,39}$")
        /** Words a "word?" query or "what does X mean" is far more often a question with than a word to look up. */
        val NOT_DEFINABLE = setOf(
            "who", "what", "why", "when", "where", "how", "which", "huh", "ok", "okay", "yes", "no", "hi", "hey", "hello",
            "it", "this", "that", "he", "she", "they", "you", "we", "me", "us", "them", "him", "her", "one", "anything"
        )
    }

    private object TranslationRules {
        val FROM_TO = Regex("^translate(?:\\s*:\\s*|\\s+)(.+) from ([\\p{L} ]+?) (?:to|into) ([\\p{L} ]+)$")
        val TO = Regex("^translate(?:\\s*:\\s*|\\s+)(.+) (?:to|into|in) ([\\p{L} ]+)$")
        val FROM = Regex("^translate(?:\\s*:\\s*|\\s+)(.+) from ([\\p{L} ]+)$")
        val ONLY = Regex("^translate(?:\\s*:\\s*|\\s+)(.+)$")
        val LEADING_FROM_TO = Regex("^translate(?:\\s*:\\s*|\\s+)from ([\\p{L} ]+?) (?:to|into) (.+)$")
        val LEADING_TO = Regex("^translate(?:\\s*:\\s*|\\s+)(?:to|into) (.+)$")
        val LEADING_FROM = Regex("^translate(?:\\s*:\\s*|\\s+)from (.+)$")
        val HOW_DO_YOU_SAY = Regex("^how (?:(?:do|would|can|should) (?:you|u|i|we) |to )say (.+) in ([\\p{L} ]+)$")
        val MEANING_IN = Regex("^(.+) (?:meaning|translation) in ([\\p{L} ]+)$")
        val WHAT_IS_IN = Regex("^what(?:'s|s| is) (.+) in ([\\p{L} ]+)$")
        val BARE_IN = Regex("^(.+) in ([\\p{L} ]+)$")
        val NOT_TRANSLATABLE = setOf(
            "song", "songs", "music", "lyrics", "movie", "movies", "film", "films", "show", "shows", "series", "tv", "news",
            "video", "videos", "book", "books", "novel", "novels", "story", "stories", "poem", "poems", "podcast",
            "podcasts", "radio", "channel", "channels", "cartoon", "cartoons", "anime", "episode", "episodes", "dubbed",
            "subtitles", "learn", "learning", "course", "courses", "class", "classes", "lesson", "lessons", "tutorial",
            "tutorials", "typing", "keyboard", "app", "apps", "game", "games", "jobs", "website", "websites",
            "taught", "teach", "teaching", "written", "spoken", "sung", "fluent", "available", "explained", "published",
            "subtitled", "recorded", "filmed", "released", "printed", "proficient", "certified", "trained", "educated",
            "schooled", "lectures", "conducted", "offered", "presented", "delivered"
        )
        val PHRASE_WORDS = setOf(
            "i", "i'm", "me", "my", "you", "your", "he", "she", "it", "it's", "we", "they", "him", "her", "us", "them",
            "our", "their", "this", "that", "is", "are", "am", "was", "were", "be", "do", "does", "did", "don't", "can",
            "could", "would", "will", "have", "has", "not", "what", "what's", "where", "where's", "when", "why", "who",
            "how", "which", "let's", "please", "thank", "thanks", "sorry", "excuse", "hello", "hi", "goodbye", "bye",
            "good", "happy", "merry", "welcome", "love", "cheers", "congratulations", "yes", "no"
        )
        val PRONOUNS = setOf(
            "i", "me", "my", "you", "your", "he", "him", "his", "she", "her", "it", "we", "us", "our", "they", "them",
            "their", "this", "that"
        )
        val HOW_TO = Regex("^how (?:to|do i|do we|can i|can we|should i|does)\\b")
        val SAID_TO_SOMEONE = Regex("^how (?:can|may|could) (?:i|we) .*\\byou\\b")
        val EVERYDAY_WORDS = setOf(
            "mother", "mom", "mum", "mommy", "father", "dad", "daddy", "brother", "sister", "son", "daughter", "baby",
            "child", "children", "kid", "kids", "family", "friend", "friends", "boyfriend", "girlfriend", "husband", "wife",
            "grandma", "grandmother", "grandpa", "grandfather", "uncle", "aunt", "cousin", "man", "woman", "boy", "girl",
            "people", "person", "teacher", "doctor", "king", "queen", "god",
            "cat", "dog", "bird", "fish", "horse", "cow", "pig", "chicken", "duck", "rabbit", "mouse", "lion", "tiger",
            "bear", "elephant", "monkey", "snake", "butterfly", "bee", "sheep", "goat", "frog", "turtle", "wolf", "fox",
            "water", "food", "bread", "milk", "rice", "egg", "eggs", "meat", "fruit", "apple", "banana", "orange", "mango",
            "grape", "grapes", "strawberry", "lemon", "tomato", "potato", "onion", "garlic", "carrot", "vegetable",
            "vegetables", "cheese", "butter", "sugar", "salt", "pepper", "honey", "coffee", "tea", "juice", "beer", "wine",
            "cake", "chocolate", "soup", "breakfast", "lunch", "dinner",
            "house", "home", "room", "kitchen", "bathroom", "toilet", "bed", "door", "window", "table", "chair", "book",
            "pen", "paper", "phone", "computer", "car", "bus", "train", "plane", "bike", "bicycle", "money", "key", "bag",
            "shoes", "shirt", "dress", "hat", "clothes", "gift", "ball", "school", "hospital", "street", "city", "country",
            "shop", "store", "church", "beach", "island", "mountain", "river", "lake", "sea", "ocean", "forest", "garden",
            "sun", "moon", "star", "stars", "sky", "rain", "snow", "wind", "cloud", "fire", "earth", "world", "tree",
            "flower", "flowers", "rose", "grass", "weather", "time", "day", "night", "morning", "evening", "afternoon",
            "today", "tomorrow", "yesterday", "week", "month", "year", "birthday", "summer", "winter", "spring", "autumn",
            "fall", "christmas",
            "head", "hair", "eye", "eyes", "ear", "nose", "mouth", "hand", "hands", "foot", "feet", "heart", "face",
            "red", "blue", "green", "yellow", "black", "white", "pink", "purple", "brown", "gray", "grey", "color", "colour",
            "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "hundred", "thousand",
            "beautiful", "pretty", "cute", "ugly", "big", "small", "little", "hot", "cold", "new", "old", "young", "nice",
            "bad", "great", "best", "delicious", "sad", "angry", "tired", "hungry", "thirsty", "sick", "funny", "strong",
            "smart", "crazy", "friendship", "life", "death", "peace", "hope", "dream", "smile", "kiss", "hug", "beauty",
            "eat", "drink", "sleep", "go", "come", "run", "walk", "dance", "sing", "speak", "help", "stop", "wait", "miss",
            "like", "want", "need", "know", "understand", "see", "work", "play", "learn", "name", "word", "language",
            "freedom", "goodnight", "okay", "ok"
        )
    }

    private object WeatherRules {
        val DAY_WORD = "((?:today|tomorrow|tmrw|tmr|tmw)(?: (?:morning|afternoon|evening|night))?|tonight|now|right now|" +
            "this (?:morning|afternoon|evening)|in the (?:morning|afternoon|evening)|at night|later(?: today)?)"
        val LEAD = Regex("^(?:what(?:'s| is|s) the |how(?:'s| is|s) the |the )")
        val WORD = Regex("\\b(?:weather|forecast)\\b")
        val HERE = Regex(
            "\\b(?:(?:near|around|at|in|for|close to) (?:me|here|my (?:current )?(?:area|location))|(?:my )?current location|" +
                "my (?:area|location)|right here|here|outside|nearby|near by|close by|where i am|where i live|" +
                "(?:at|near|around) (?:my )?home|(?:in|near|around|for) my (?:city|town|village|neighborhood|neighbourhood))\\b"
        )
        val CLOCK_TIME = Regex(
            "(?:\\b(?:at|around|by)|@)\\s*(?:\\d{1,2}(?:[:.]\\d{2})?(?:\\s?[ap]\\.?m\\b\\.?)?|noon|midday|midnight)(?![\\p{L}\\p{N}])|" +
                "(?<![\\p{L}\\p{N}])\\d{1,2}(?::\\d{2})?\\s?[ap]\\.?m\\b\\.?"
        )
        val UNIT = Regex(
            "(?:\\bin\\s+(?:deg(?:rees?)?\\s+)?°?(celsius|centigrade|fahrenheit|c|f)(?=$|[\\s,])|" +
                "\\b(?:deg(?:rees?)?\\s+)?(celsius|centigrade|fahrenheit)\\b|" +
                "(?:\\bin\\s+)?°(c|f)(?=$|[\\s,]))"
        )
        val SPAN = Regex(
            "\\b(?:(?:\\d+|three|five|seven|ten|fourteen)[ -]?days?|next (?:few |couple of )?days|weeks?|weekends?|weekly)\\b"
        )
        val FOR_DAY = Regex("\\b(?:for|on) (?=$DAY_WORD(?: |$))")
        val LIKE = Regex("\\bweather like\\b")
        val ALONE = Regex("^(?:weather|forecast|weather forecast)(?: $DAY_WORD)?$")
        val OWNED = Regex("^(today'?s|todays|tonight'?s|tomorrow'?s|tomorrows|current|local|my) (?:weather|forecast|weather forecast)$")
        val IN = Regex("^(?:weather|forecast|weather forecast) (?:in|for|at|near) (.+?)(?: $DAY_WORD)?$")
        val DAY_IN = Regex("^(?:weather|forecast|weather forecast) $DAY_WORD (?:in|for|at|near) (.+)$")
        val PLACE_FIRST = Regex("^(.+?) (?:weather|forecast|weather forecast)(?: $DAY_WORD)?$")
        val BARE_PLACE = Regex("^(?:weather|forecast) (.+?)(?: $DAY_WORD)?$")
        val PLACE = Regex("^[\\p{L}\\p{N}][\\p{L}\\p{N} .,'\\-]{0,59}$")
        val NOT_A_PLACE = setOf(
            "radar", "channel", "app", "apps", "map", "maps", "alert", "alerts", "warning", "warnings", "report", "news",
            "underground", "network", "station", "widget", "forecast", "today", "tomorrow", "tmrw", "tmr", "tmw",
            "tonight", "now", "live",
            "update", "updates", "hourly", "weekly", "10 day", "10-day", "7 day", "7-day", "this week", "next week",
            "weekend", "this weekend", "the", "a", "bad", "good", "nice", "cold", "hot", "the weather channel"
        )
        val TOWNS_AFTER_IN = setOf("nice", "bad", "good", "cold", "hot")
        val NOT_A_PLACE_WORDS = setOf(
            "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday", "yesterday", "home", "work",
            "office", "school", "vs", "versus"
        )
        val SHORT_DAYS = setOf("mon", "tue", "tues", "wed", "weds", "thu", "thur", "thurs", "fri", "sat")
        val PLACE_LEADS = setOf("in", "at", "for", "near")
        val TOMORROW_SHORT = setOf("tmrw", "tmr", "tmw")
        val THINGS = setOf(
            "man", "men", "woman", "women", "girl", "girls", "boy", "guy", "lady", "presenter", "anchor", "balloon",
            "balloons", "vane", "vanes", "stripping", "strip", "proof", "proofing", "resistant", "storm", "climate", "change",
            "pattern", "patterns"
        )
        val MONTHS = setOf(
            "january", "february", "march", "april", "may", "june", "july", "august", "september", "october", "november",
            "december"
        )
        val MONTH_LEADS = setOf("in", "this", "next", "last", "during", "for", "of", "early", "late", "mid")
        val MONTH_INS = setOf("in", "during")
        val PLACE_FEATURES = setOf(
            "harbor", "harbour", "lake", "lakes", "river", "island", "islands", "isle", "bay", "beach", "falls", "springs",
            "valley", "creek", "point", "mountain", "mountains", "hills", "heights", "park", "port", "cove", "peak", "city",
            "town", "village", "county"
        )
    }

    private object WikiRules {
        val EXPLICIT = Regex("^(?:wiki|wikipedia)(?:\\s*:\\s*|\\s+)(.+)$")
        val QUESTION = Regex("^(?:who(?:'s|s| is| was| were)|what(?:'s|s| is| are| was| were)) (.+)$")
        val LEADING_ARTICLE = Regex("^(?:a|an|the) ")
        val SPOKEN_MATH = Regex("\\b(?:times|plus|minus|divided by|multiplied by|squared|cubed|percent of|mod|modulo)\\b")
        val BLOCKED_TOPICS = setOf(
            "up", "new", "wrong", "happening", "going on", "next", "calling", "online", "playing", "open", "closed",
            "left", "right", "good", "bad", "best", "better", "worse", "it", "this", "that", "there", "here", "he",
            "she", "they", "we", "you", "me", "him", "her", "them", "today", "tomorrow", "yesterday", "now"
        )
        val BLOCKED_PREFIXES = listOf("my ", "your ", "our ", "this ", "that ", "today's ", "todays ")
        val NON_ENCYCLOPEDIC = Regex("\\b(?:weather|forecast|screen ?time|ip(?: address)?|time ?zone|time|date)\\b")
        val CONVERSION_PAIR = Regex("^[a-z]{2,4} (?:to|in|into) [a-z]{2,4}$")
    }

    /** What [rawQuery] asks to be answered inline, or null for an ordinary search. */
    fun parse(rawQuery: String): LiveAnswerQuery? {
        val trimmed = rawQuery.trim()
        if (trimmed.isEmpty() || trimmed.length > MAX_TRANSLATE_CHARS + 40) return null

        var hasWhitespace = false
        var hasColon = false
        var needsWsCollapse = false
        var hasCurlyQuote = false
        var prevWasSpace = false
        for (i in 0 until trimmed.length) {
            val c = trimmed[i]
            if (c.isWhitespace()) {
                hasWhitespace = true
                if (c != ' ' || prevWasSpace) needsWsCollapse = true
                prevWasSpace = true
            } else {
                prevWasSpace = false
                if (c == ':') hasColon = true
                else if (c == '’' || c == '‘') hasCurlyQuote = true
            }
        }

        // Single-word fast-path: only "weather", "forecast", "screentime", or a bare "word?" can match;
        // colon-prefixed single tokens ("wiki:mars", "translate:hola") fall through to the prefix rules.
        if (!hasWhitespace && !hasColon) {
            val endsQuestion = trimmed[trimmed.length - 1] == '?'
            val lowerSingle = if (hasCurlyQuote) {
                trimmed.lowercase(Locale.ROOT).replace('’', '\'').replace('‘', '\'')
            } else {
                trimmed.lowercase(Locale.ROOT)
            }
            val sentenceSingle = lowerSingle.trimEnd('?', '.', '!').trim()
            if (sentenceSingle.isEmpty()) return null
            if (sentenceSingle == "screentime") return LiveAnswerQuery.ScreenTime
            if (sentenceSingle == "weather" || sentenceSingle == "forecast") {
                return LiveAnswerQuery.Weather(null, ForecastDay.TODAY, null)
            }
            if (endsQuestion) {
                DefinitionRules.BARE_QUESTION_WORD.matchEntire(lowerSingle)?.let { match ->
                    return definition(match.groupValues[1], explicit = false, strict = true)
                }
            }
            return null
        }

        // "What’s the weather", as voice search and some keyboards write it, is "what's the weather".
        var lower = trimmed.lowercase(Locale.ROOT)
        if (hasCurlyQuote) lower = lower.replace('’', '\'').replace('‘', '\'')
        if (needsWsCollapse) lower = lower.replace(CommonPatterns.WHITESPACE, " ")
        // A trailing question mark or full stop is punctuation, except on a bare "word?", which it marks.
        val sentence = lower.trimEnd('?', '.', '!').trim()
        if (sentence.isEmpty()) return null

        if (("screen" in sentence || "phone" in sentence) && ScreenTimeRules.PATTERNS.any { it.matches(sentence) }) {
            return LiveAnswerQuery.ScreenTime
        }

        val first = sentence[0]
        if (first == 'd' || first == 'm' || first == 'w') {
            DefinitionRules.PREFIXES.firstOrNull { sentence.startsWith(it) }?.let { prefix ->
                return definition(sentence.removePrefix(prefix), explicit = true, strict = false)
            }
        }
        // "weather meaning" asks what a word means, so these come before the weather forms.
        if (sentence.endsWith("meaning") || sentence.endsWith("definition") ||
            sentence.endsWith("define") || sentence.endsWith("defined")
        ) {
            DefinitionRules.SUFFIX.matchEntire(sentence)?.let { return definition(it.groupValues[1], explicit = true, strict = false) }
        }
        if (first == 'w' && sentence.endsWith(" mean")) {
            (DefinitionRules.WHAT_DOES_MEAN.matchEntire(sentence) ?: DefinitionRules.WHATS_MEAN.matchEntire(sentence))?.let { match ->
                definition(match.groupValues[1], explicit = true, strict = true)?.let { return it }
            }
        }

        if (sentence.startsWith("translate ") || sentence.startsWith("translate:") || " in " in sentence) {
            parseTranslation(trimmed, sentence)?.let { return it }
        }
        if ("weather" in sentence || "forecast" in sentence) {
            parseWeather(sentence)?.let { return it }
        }
        if (first == 'w') {
            parseWikipedia(trimmed, sentence)?.let { return it }
        }

        return null
    }

    /** [raw] as a word to define. [strict] leaves out words that more likely start a question ("what does it mean"). */
    private fun definition(raw: String, explicit: Boolean, strict: Boolean): LiveAnswerQuery.Define? {
        val word = raw.trim().trim(*QUOTES).trim()
        if (word.isEmpty() || !DefinitionRules.DEFINABLE.matches(word) || word.split(' ').size > 3) return null
        if (strict && word in DefinitionRules.NOT_DEFINABLE) return null
        return LiveAnswerQuery.Define(word, explicit)
    }

    // ---------------------------------------------------------------------------------------------
    // TRANSLATION
    // ---------------------------------------------------------------------------------------------

    private fun parseTranslation(original: String, sentence: String): LiveAnswerQuery.Translate? {
        if (sentence.startsWith("translate ") || sentence.startsWith("translate:")) {
            TranslationRules.FROM_TO.matchEntire(sentence)?.let { match ->
                val source = TranslationLanguages.codeFor(match.groupValues[2])
                val target = TranslationLanguages.codeFor(match.groupValues[3])
                if (source != null && target != null) return translation(original, sentence, match.groups[1]!!.range, target, source)
            }
            TranslationRules.LEADING_FROM_TO.matchEntire(sentence)?.let { match ->
                val source = TranslationLanguages.codeFor(match.groupValues[1])
                if (source != null) {
                    val tailGroup = match.groups[2]!!
                    val split = splitLeadingLanguage(tailGroup.value, tailGroup.range.first)
                    if (split != null) {
                        val (target, textRange) = split
                        return textRange?.let { translation(original, sentence, it, target, source) }
                    }
                }
            }
            TranslationRules.TO.matchEntire(sentence)?.let { match ->
                val target = TranslationLanguages.codeFor(match.groupValues[2])
                if (target != null) return translation(original, sentence, match.groups[1]!!.range, target, null)
            }
            TranslationRules.LEADING_TO.matchEntire(sentence)?.let { match ->
                val tailGroup = match.groups[1]!!
                val split = splitLeadingLanguage(tailGroup.value, tailGroup.range.first)
                if (split != null) {
                    val (target, textRange) = split
                    return textRange?.let { translation(original, sentence, it, target, null) }
                }
            }
            TranslationRules.FROM.matchEntire(sentence)?.let { match ->
                val source = TranslationLanguages.codeFor(match.groupValues[2])
                if (source != null) return translation(original, sentence, match.groups[1]!!.range, null, source)
            }
            TranslationRules.LEADING_FROM.matchEntire(sentence)?.let { match ->
                val tailGroup = match.groups[1]!!
                val split = splitLeadingLanguage(tailGroup.value, tailGroup.range.first)
                if (split != null) {
                    val (source, textRange) = split
                    return textRange?.let { translation(original, sentence, it, null, source) }
                }
            }
            TranslationRules.ONLY.matchEntire(sentence)?.let { match ->
                return translation(original, sentence, match.groups[1]!!.range, null, null)
            }
        }
        if (" in " !in sentence) return null
        if (sentence.startsWith("how ") && " say " in sentence) {
            TranslationRules.HOW_DO_YOU_SAY.matchEntire(sentence)?.let { match ->
                val target = TranslationLanguages.codeFor(match.groupValues[2])
                if (target != null) return translation(original, sentence, match.groups[1]!!.range, target, null)
            }
        }
        if (" meaning in " in sentence || " translation in " in sentence) {
            TranslationRules.MEANING_IN.matchEntire(sentence)?.let { match ->
                val target = TranslationLanguages.codeFor(match.groupValues[2])
                if (target != null) return translation(original, sentence, match.groups[1]!!.range, target, null)
            }
        }
        if (sentence.startsWith("what")) {
            TranslationRules.WHAT_IS_IN.matchEntire(sentence)?.let { match ->
                val target = TranslationLanguages.codeFor(match.groupValues[2])
                if (target != null) {
                    val askedGroup = match.groups[1]!!
                    val askedText = askedGroup.value
                    val asked = askedGroup.range
                    val quoted = isWrappedInQuotes(askedText)
                    val wordForPrefix = "the word for "
                    val effectiveRange = when {
                        quoted -> asked
                        askedText.startsWith(wordForPrefix) && askedText.length > wordForPrefix.length ->
                            (asked.first + wordForPrefix.length)..asked.last
                        askedText.split(' ').any { it in TranslationRules.PRONOUNS } -> 0..asked.last
                        else -> asked
                    }
                    return translation(original, sentence, effectiveRange, target, null)
                }
            }
        }
        TranslationRules.BARE_IN.matchEntire(sentence)?.let { match ->
            val target = TranslationLanguages.codeFor(match.groupValues[2])
            if (target != null && readsAsPhrase(match.groupValues[1], target)) {
                return translation(original, sentence, match.groups[1]!!.range, target, null)
            }
        }
        return null
    }

    /**
     * Splits a leading language name from trailing text, e.g. `"spanish good morning"` or `"simplified chinese: hello"`.
     * Returns `(languageCode, textRange)` where `textRange` is null when the input names only the language with no text,
     * or returns null when the prefix does not name a known language.
     */
    private fun splitLeadingLanguage(tail: String, baseOffset: Int): Pair<String, IntRange?>? {
        val trimmedTail = tail.trim()
        if (trimmedTail.isEmpty()) return null
        // Check whole tail as a language with no text ("translate to spanish" -> null textRange, reject).
        TranslationLanguages.codeFor(trimmedTail)?.let { return it to null }
        // Try colon or spaced-dash delimiter first ("spanish: hello world").
        val colonIndex = tail.indexOf(':')
        if (colonIndex > 0) {
            val lang = TranslationLanguages.codeFor(tail.substring(0, colonIndex))
            if (lang != null) {
                val start = nextNonSpace(tail, colonIndex + 1)
                return lang to (if (start < tail.length) (baseOffset + start)..(baseOffset + tail.lastIndex) else null)
            }
        }
        // Try longest multi-word language prefix (up to 3 words, e.g., "modern standard arabic", "simplified chinese").
        val tokenEnds = mutableListOf<Int>()
        var i = 0
        while (i < tail.length && tokenEnds.size < 3) {
            while (i < tail.length && tail[i] == ' ') i++
            if (i >= tail.length) break
            while (i < tail.length && tail[i] != ' ') i++
            tokenEnds += i
        }
        for (end in tokenEnds.asReversed()) {
            val candidate = tail.substring(0, end)
            val lang = TranslationLanguages.codeFor(candidate)
            if (lang != null) {
                var textStart = nextNonSpace(tail, end)
                if (textStart < tail.length && (tail[textStart] == ':' || tail[textStart] == '-')) {
                    textStart = nextNonSpace(tail, textStart + 1)
                }
                val range = if (textStart < tail.length) (baseOffset + textStart)..(baseOffset + tail.lastIndex) else null
                return lang to range
            }
        }
        return null
    }

    private fun nextNonSpace(text: String, from: Int): Int {
        var idx = from
        while (idx < text.length && text[idx] == ' ') idx++
        return idx
    }

    private fun isWrappedInQuotes(raw: String): Boolean {
        val s = raw.trim()
        if (s.length < 2) return false
        val first = s.first()
        val last = s.last()
        return (first == '"' && last == '"') ||
            (first == '\'' && last == '\'') ||
            (first == '“' && last == '”') ||
            (first == '‘' && last == '’')
    }

    /**
     * Whether [text], from a bare "X in <language>" with nothing else asking for a translation, reads as words to
     * translate into [target]: a phrase with a person, question or courtesy in it, explicitly quoted text, and never
     * a search for songs, films or lessons in that language. A single unquoted word is a title or a name as often as
     * a word ("avengers in hindi", "netflix in korean"), so it needs to be an everyday word ([EVERYDAY_WORDS]), or a
     * word being brought into English ("hola in english"), which a title rarely is.
     */
    private fun readsAsPhrase(text: String, target: String): Boolean {
        val trimmed = text.trim()
        val quoted = isWrappedInQuotes(trimmed)
        val unwrapped = trimmed.trim(*QUOTES).trim()
        if (unwrapped.isEmpty()) return false
        if (quoted) return true
        val words = unwrapped.split(' ').map { it.trim(*QUOTES, ',', '.', '!', '?') }.filter { it.isNotEmpty() }
        if (words.isEmpty()) return false
        if (words.any { it in TranslationRules.NOT_TRANSLATABLE }) return false
        if (TranslationRules.HOW_TO.containsMatchIn(unwrapped) && !TranslationRules.SAID_TO_SOMEONE.containsMatchIn(unwrapped)) return false
        if (words.size > 1) return words.any { it in TranslationRules.PHRASE_WORDS }
        val word = words.single()
        return target == ENGLISH || word in TranslationRules.PHRASE_WORDS || word in TranslationRules.EVERYDAY_WORDS
    }

    /**
     * The text to translate, cut from [original] at [range] of its lowercased form so the user's own capitals stay.
     * Lowercasing and collapsing spaces can move characters, so the cut is only trusted when it reads the same.
     */
    private fun translation(
        original: String,
        sentence: String,
        range: IntRange,
        target: String?,
        source: String?
    ): LiveAnswerQuery.Translate? {
        val rawSlice = extractOriginalSlice(original, sentence, range).trim()
        val quoted = isWrappedInQuotes(rawSlice)
        val text = rawSlice.trim(*QUOTES).trim()
        if (text.isEmpty() || text.length > MAX_TRANSLATE_CHARS) return null
        // "translate english" or "spanish in english" name languages, not text (unless explicitly quoted).
        if (!quoted && source == null && TranslationLanguages.codeFor(text) != null) return null
        return LiveAnswerQuery.Translate(text, target, source)
    }

    private fun extractOriginalSlice(original: String, sentence: String, range: IntRange): String {
        val collapsed = original.trim().replace(CommonPatterns.WHITESPACE, " ")
        val lowered = collapsed.lowercase(Locale.ROOT).replace('’', '\'').replace('‘', '\'')
        val fromOriginal = if (lowered.length == collapsed.length && range.last < collapsed.length) {
            collapsed.substring(range)
        } else null
        return fromOriginal?.takeIf {
            it.lowercase(Locale.ROOT).replace('’', '\'').replace('‘', '\'') == sentence.substring(range)
        } ?: sentence.substring(range)
    }

    // ---------------------------------------------------------------------------------------------
    // WEATHER
    // ---------------------------------------------------------------------------------------------

    private fun parseWeather(sentence: String): LiveAnswerQuery.Weather? {
        val asked = sentence.replace(WeatherRules.LEAD, "").replace(WeatherRules.LIKE, "weather")
        if (!WeatherRules.WORD.containsMatchIn(asked) || WeatherRules.SPAN.containsMatchIn(asked)) return null
        val unit = WeatherRules.UNIT.find(asked)?.let { match ->
            val token = match.groupValues[1].ifEmpty { match.groupValues[2].ifEmpty { match.groupValues[3] } }
            if (token == "fahrenheit" || token == "f") TemperatureUnit.FAHRENHEIT else TemperatureUnit.CELSIUS
        }
        // What's left once the scale, "near me" and a clock time are out is the plain question: "weather near me
        // tomorrow" is "weather tomorrow", here, and "weather tomorrow at 3" too. The card shows the day's hours, so the
        // time asks nothing more; it was the place, "Weather in 3".
        val q = asked.replace(WeatherRules.UNIT, " ").replace(WeatherRules.HERE, " ").replace(WeatherRules.CLOCK_TIME, " ")
            .replace(CommonPatterns.WHITESPACE, " ").trim()
            .replace(WeatherRules.FOR_DAY, "")
        WeatherRules.ALONE.matchEntire(q)?.let { return LiveAnswerQuery.Weather(null, dayOf(it.groupValues[1]), unit) }
        WeatherRules.OWNED.matchEntire(q)?.let { match ->
            return LiveAnswerQuery.Weather(null, dayOf(match.groupValues[1]), unit)
        }
        WeatherRules.DAY_IN.matchEntire(q)?.let { match ->
            return place(match.groupValues[2], afterIn = true)?.let { LiveAnswerQuery.Weather(it, dayOf(match.groupValues[1]), unit) }
        }
        WeatherRules.IN.matchEntire(q)?.let { match ->
            return place(match.groupValues[1], afterIn = true)?.let { LiveAnswerQuery.Weather(it, dayOf(match.groupValues[2]), unit) }
        }
        WeatherRules.PLACE_FIRST.matchEntire(q)?.let { match ->
            return place(match.groupValues[1])?.let { LiveAnswerQuery.Weather(it, dayOf(match.groupValues[2]), unit) }
        }
        WeatherRules.BARE_PLACE.matchEntire(q)?.let { match ->
            return place(match.groupValues[1])?.let { LiveAnswerQuery.Weather(it, dayOf(match.groupValues[2]), unit) }
        }
        return null
    }

    /** "tomorrow", "tomorrow morning", "tomorrow's", "tmr": tomorrow; every other day word is today. */
    private fun dayOf(word: String): ForecastDay =
        if (word.startsWith("tomorrow") || word.substringBefore(' ') in WeatherRules.TOMORROW_SHORT) ForecastDay.TOMORROW else ForecastDay.TODAY

    /** [raw] as a place to look up, or null when it names something else. [afterIn]: it came after "in", "for" or "at". */
    private fun place(raw: String, afterIn: Boolean = false): String? {
        val place = raw.trim().trim(',', '.').trim()
        if (place.isEmpty() || (place in WeatherRules.NOT_A_PLACE && !(afterIn && place in WeatherRules.TOWNS_AFTER_IN)) || !WeatherRules.PLACE.matches(place) ||
            place.split(' ').size > 5
        ) return null
        val words = place.split(' ', ',').filter { it.isNotEmpty() }
        // A word before "harbor", "lake" or "river" is part of a town's name: Friday Harbor, Storm Lake, Sunday River.
        fun named(i: Int) = words.getOrNull(i + 1) in WeatherRules.PLACE_FEATURES
        if (words.indices.any { words[it] in WeatherRules.NOT_A_PLACE_WORDS && !named(it) }) return null
        if (words.indices.any { words[it] in WeatherRules.SHORT_DAYS && (it == words.lastIndex || words[it + 1] in WeatherRules.PLACE_LEADS) }) {
            return null
        }
        if (words.size <= 2 && words.indices.any { words[it] in WeatherRules.THINGS && !named(it) }) return null
        // "weather in july", "weather this may": a month, not the towns called May or July. "May" in a longer name
        // ("weather mayfield", "isle of may") is still a place.
        if (words.last() in WeatherRules.MONTHS && words.dropLast(1).all { it in WeatherRules.MONTH_LEADS }) return null
        // "weather in july in rome", "weather in rome in may": a month's weather, which the card doesn't show.
        if (words.indices.any { words[it] in WeatherRules.MONTHS && !named(it) && (it == 0 || words[it - 1] in WeatherRules.MONTH_INS) }) {
            return null
        }
        return place
    }

    // ---------------------------------------------------------------------------------------------
    // WIKIPEDIA
    // ---------------------------------------------------------------------------------------------

    private fun parseWikipedia(original: String, sentence: String): LiveAnswerQuery.Wikipedia? {
        WikiRules.EXPLICIT.matchEntire(sentence)?.let { match ->
            val rawTopic = extractOriginalSlice(original, sentence, match.groups[1]!!.range).trim().trim(*QUOTES).trim()
            if (rawTopic.length < 2 || rawTopic.length > MAX_WIKI_TOPIC_CHARS) return null
            if (rawTopic.split(' ').size > MAX_WIKI_EXPLICIT_WORDS) return null
            return LiveAnswerQuery.Wikipedia(rawTopic)
        }
        WikiRules.QUESTION.matchEntire(sentence)?.let { match ->
            val group = match.groups[1]!!
            val lowerTopic = group.value.trim().trim(*QUOTES).trim()
            if (lowerTopic.length < 2 || lowerTopic.length > MAX_WIKI_TOPIC_CHARS) return null
            if (lowerTopic in WikiRules.BLOCKED_TOPICS) return null
            if (WikiRules.BLOCKED_PREFIXES.any { lowerTopic.startsWith(it) }) return null
            if (WikiRules.NON_ENCYCLOPEDIC.containsMatchIn(lowerTopic)) return null
            if (looksLikeMathOrConversion(lowerTopic)) return null

            var range = group.range
            val articleMatch = WikiRules.LEADING_ARTICLE.find(group.value)
            if (articleMatch != null && articleMatch.range.last + 1 < group.value.length) {
                range = (group.range.first + articleMatch.range.last + 1)..group.range.last
            }
            val rawTopic = extractOriginalSlice(original, sentence, range).trim().trim(*QUOTES).trim()
            val normalizedTopic = rawTopic.lowercase(Locale.ROOT)
            if (rawTopic.length < 2 || rawTopic.length > MAX_WIKI_TOPIC_CHARS) return null
            if (normalizedTopic in WikiRules.BLOCKED_TOPICS) return null
            if (WikiRules.NON_ENCYCLOPEDIC.containsMatchIn(normalizedTopic)) return null
            if (rawTopic.split(' ').size > MAX_WIKI_QUESTION_WORDS) return null
            return LiveAnswerQuery.Wikipedia(rawTopic)
        }
        return null
    }

    private fun looksLikeMathOrConversion(lowerTopic: String): Boolean {
        val first = lowerTopic[0]
        if (first.isDigit() || first in "$€£¥₹") return true
        if (WikiRules.SPOKEN_MATH.containsMatchIn(lowerTopic)) return true
        if (WikiRules.CONVERSION_PAIR.matches(lowerTopic)) return true
        val hasDigit = lowerTopic.any(Char::isDigit)
        if (hasDigit && lowerTopic.any { it in "+*/=^%×÷" }) return true
        return false
    }
}

/**
 * The languages a translation query can name, by the names people type for them ("spanish", "español"), and their
 * BCP-47 codes. Google Translate takes every one of them ([GoogleTranslate.googleCode] gives its own spelling).
 */
object TranslationLanguages {
    private val BY_NAME: Map<String, String> = buildMap {
        fun add(code: String, vararg names: String) = names.forEach { put(it, code) }
        add("af", "afrikaans"); add("ar", "arabic", "modern standard arabic"); add("be", "belarusian"); add("bg", "bulgarian")
        add("bn", "bengali", "bangla"); add("ca", "catalan", "català", "catala"); add("cs", "czech", "čeština", "cestina")
        add("cy", "welsh", "cymraeg")
        add("da", "danish", "dansk"); add("de", "german", "deutsch"); add("el", "greek", "ellinika")
        add("en", "english", "american english", "british english")
        add("eo", "esperanto"); add("es", "spanish", "español", "espanol", "castilian", "castellano"); add("et", "estonian")
        add("fa", "persian", "farsi", "dari"); add("fi", "finnish", "suomi"); add("fr", "french", "français", "francais")
        add("ga", "irish", "irish gaelic", "gaelic"); add("gl", "galician"); add("gu", "gujarati"); add("he", "hebrew", "ivrit")
        add("hi", "hindi", "hindustani"); add("hr", "croatian", "hrvatski"); add("ht", "haitian", "haitian creole")
        add("hu", "hungarian", "magyar")
        add("id", "indonesian", "bahasa indonesia", "bahasa"); add("is", "icelandic"); add("it", "italian", "italiano")
        add("ja", "japanese", "nihongo")
        add("ka", "georgian"); add("kn", "kannada"); add("ko", "korean", "hangul"); add("lt", "lithuanian")
        add("lv", "latvian"); add("mk", "macedonian"); add("mr", "marathi"); add("ms", "malay", "bahasa melayu")
        add("mt", "maltese"); add("nl", "dutch", "nederlands", "flemish"); add("no", "norwegian", "bokmal", "bokmål", "nynorsk")
        add("pl", "polish", "polski"); add("pt", "portuguese", "português", "portugues", "brazilian portuguese")
        add("ro", "romanian", "română", "romana")
        add("ru", "russian", "russkiy"); add("sk", "slovak"); add("sl", "slovenian", "slovene"); add("sq", "albanian", "shqip")
        add("sv", "swedish", "svenska"); add("sw", "swahili", "kiswahili"); add("ta", "tamil"); add("te", "telugu"); add("th", "thai")
        add("tl", "tagalog", "filipino", "pilipino"); add("tr", "turkish", "türkçe", "turkce"); add("uk", "ukrainian"); add("ur", "urdu")
        add("vi", "vietnamese", "tiếng việt", "tieng viet")
        add("zh", "chinese", "mandarin", "mandarin chinese", "simplified chinese", "traditional chinese")
    }

    /** Every language code a query can name. */
    val CODES: Set<String> = BY_NAME.values.toSet()

    /** The code for a typed language name ("Spanish", "spanish language"), or null if it isn't one of [CODES]. */
    fun codeFor(name: String): String? {
        val key = name.trim().trim('"', '\'', '“', '”', '‘', '’').trim().lowercase(Locale.ROOT).removeSuffix(" language").trim()
        return BY_NAME[key]
    }

    /**
     * The code for a [locale]'s language, or null when it isn't one of [CODES]. Java still reports Hebrew,
     * Indonesian and Yiddish under their old codes on some phones, and Norwegian Bokmål as "nb".
     */
    fun codeFor(locale: Locale): String? {
        val code = when (val language = locale.language) {
            "iw" -> "he"
            "in" -> "id"
            "nb", "nn" -> "no"
            "fil" -> "tl"
            else -> language
        }
        return code.takeIf { it in CODES }
    }

    /** [code]'s name in [displayLocale] with a capital letter: "Spanish", "Español". */
    fun displayName(code: String, displayLocale: Locale = Locale.getDefault()): String =
        Locale.forLanguageTag(code).getDisplayLanguage(displayLocale).replaceFirstChar { it.titlecase(displayLocale) }
            .ifEmpty { code }
}
