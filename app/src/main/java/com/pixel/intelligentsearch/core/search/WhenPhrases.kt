package com.pixel.intelligentsearch.core.search

import android.provider.AlarmClock
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.util.Calendar
import java.util.Locale

/**
 * Reads the words of when in a phrase: its day, its clock time, a time from now ("tomorrow at 5pm", "in 2 hours", "on
 * the 3rd"), whole or not at all. [NaturalLanguageIntentParser] and [ShortActionPhrasing] read theirs with it.
 */
internal object WhenPhrases {

    private val WORD_REGEX = Regex("\\S+")

    internal val ALARM_PREFIXES get() = TimeRules.ALARM_PREFIXES
    internal val CALENDAR_TRIGGERS get() = TimeRules.CALENDAR_TRIGGERS
    private const val RELATIVE_UNITS = "(minutes?|mins?|hours?|hrs?|h|days?|weeks?|wks?|m)(?!\\p{L})"
    private const val RELATIVE_PART = "(?<![\\d.,])\\d+(?:[.,]\\d+)?\\s*$RELATIVE_UNITS"
    private const val RELATIVE_HALF = "\\s+and\\s+a\\s+half(?!\\p{L})"
    private const val RELATIVE_TRAILING = "\\s*(?<![\\d.,])\\d{1,2}(?=\\s*$|\\s+to\\b)"
    private const val RELATIVE_AMOUNT = "$RELATIVE_PART(?:\\s*(?:,\\s*|and\\s+)?$RELATIVE_PART)*(?:$RELATIVE_HALF|$RELATIVE_TRAILING)?"
    private const val RELATIVE_WORDS =
        "(?:half\\s+an?\\s+hour|an?\\s+half\\s+hour|half\\s+hour|an?\\s+(?:minute|hour|day|week)(?:\\s+and\\s+a\\s+half)?)(?!\\p{L})"
    private const val SPOKEN_DURATION =
        "(?:(?:\\d+(?:[.,]\\d+)?(?!\\d)|(?:a|an|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|" +
            "thirteen|fourteen|fifteen|sixteen|seventeen|eighteen|nineteen|twenty|thirty|forty|fifty|sixty|seventy|" +
            "eighty|ninety|hundred|half|couple|few|several|and|of)\\b)[\\s-]*){1,4}" +
            "(?:seconds?|secs?|minutes?|mins?|hours?|hrs?|days?|weeks?|wks?|fortnights?|months?|years?|yrs?)\\b"
    private const val MERIDIEM = "\\s*([ap])\\.?\\s?m\\b\\.?"
    private const val DATE_LEAD = "(?:\\b(?:on|for|by)\\s+)?"
    private const val MONTHS =
        "(jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|june?|july?|aug(?:ust)?|sep(?:t(?:ember)?)?|" +
            "oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)\\b\\.?"
    private const val DATE_YEAR = "(?:,?\\s+(20\\d{2})\\b)?"
    private const val UNKNOWN_HOLIDAYS =
        "juneteenth|hanukk?ah|chanukk?ah|kwanzaa|diwali|eid|ramadan|passover|rosh\\s+hashanah?|yom\\s+kippur|purim|lent|" +
            "mardi\\s+gras|cinco\\s+de\\s+mayo|super\\s+bowl|payday|pay\\s+day|(?:lunar|chinese)\\s+new\\s+year|bank\\s+holiday"
    private const val FULL_MONTHS =
        "january|february|march|april|may|june|july|august|september|october|november|december"
    private const val CLOCK_WORDS = "one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve"
    private const val SPOKEN_NUMBERS = "(?:twenty|thirty|forty|fifty)(?:[\\s-](?:one|two|three|four|five|six|seven|eight|nine))?|" +
        "one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|thirteen|fourteen|fifteen|sixteen|seventeen|" +
        "eighteen|nineteen|a\\s+quarter"

    private val RELATIVE_HALF_REGEX get() = TimeRules.RELATIVE_HALF_REGEX
    private val RELATIVE_TRAILING_REGEX get() = TimeRules.RELATIVE_TRAILING_REGEX
    private val RELATIVE_PART_REGEX get() = TimeRules.RELATIVE_PART_REGEX
    private val RELATIVE_WORD_UNIT_REGEX get() = TimeRules.RELATIVE_WORD_UNIT_REGEX
    private val RELATIVE_TIME_REGEX get() = TimeRules.RELATIVE_TIME_REGEX
    internal val ALARM_DURATION_REGEX get() = TimeRules.ALARM_DURATION_REGEX
    internal val SPOKEN_CLOCK_REGEX get() = TimeRules.SPOKEN_CLOCK_REGEX
    private val UNREAD_RELATIVE_TIME_REGEX get() = TimeRules.UNREAD_RELATIVE_TIME_REGEX
    internal val UNREAD_ALARM_DURATION_REGEX get() = TimeRules.UNREAD_ALARM_DURATION_REGEX
    private val EXPLICIT_TIME_REGEX get() = TimeRules.EXPLICIT_TIME_REGEX
    internal val COMPACT_TIME_REGEX get() = TimeRules.COMPACT_TIME_REGEX
    private val TIME_RANGE_REGEX get() = TimeRules.TIME_RANGE_REGEX
    private val LEFTOVER_TIME_REGEX get() = TimeRules.LEFTOVER_TIME_REGEX
    private val MINUTES_AFTER_REGEX get() = TimeRules.MINUTES_AFTER_REGEX
    private val CLOCK_TIME_REGEX get() = TimeRules.CLOCK_TIME_REGEX
    private val NOON_OR_MIDNIGHT_REGEX get() = TimeRules.NOON_OR_MIDNIGHT_REGEX
    private val TOMORROW_REGEX get() = TimeRules.TOMORROW_REGEX
    private val TONIGHT_REGEX get() = TimeRules.TONIGHT_REGEX
    private val TODAY_REGEX get() = TimeRules.TODAY_REGEX
    private val RELATIVE_DAY_REGEXES get() = TimeRules.RELATIVE_DAY_REGEXES
    private val NAMED_DAY_PRIORITY get() = TimeRules.NAMED_DAY_PRIORITY
    private val NOON_OR_MIDNIGHT_TIME_REGEX get() = TimeRules.NOON_OR_MIDNIGHT_TIME_REGEX
    private val PART_OF_DAY_REGEX get() = TimeRules.PART_OF_DAY_REGEX
    private val PART_OF_DAY_HOURS get() = TimeRules.PART_OF_DAY_HOURS
    private val DAY_AFTER_TOMORROW_REGEX get() = TimeRules.DAY_AFTER_TOMORROW_REGEX
    private val NEXT_WEEK_REGEX get() = TimeRules.NEXT_WEEK_REGEX
    private val MONTH_DAY_REGEX get() = TimeRules.MONTH_DAY_REGEX
    private val DAY_MONTH_REGEX get() = TimeRules.DAY_MONTH_REGEX
    private val NUMERIC_DATE_REGEX get() = TimeRules.NUMERIC_DATE_REGEX
    private val SPELLED_ORDINALS get() = TimeRules.SPELLED_ORDINALS
    private val ORDINAL_DAY_REGEX get() = TimeRules.ORDINAL_DAY_REGEX
    private val BARE_ORDINAL_REGEX get() = TimeRules.BARE_ORDINAL_REGEX
    private val MONTH_ALONE_REGEX get() = TimeRules.MONTH_ALONE_REGEX
    private val OCCASIONS get() = TimeRules.OCCASIONS
    private val OCCASION_REGEX get() = TimeRules.OCCASION_REGEX
    private val UNREAD_OCCASION_REGEX get() = TimeRules.UNREAD_OCCASION_REGEX
    private val DATE_FOLLOWERS get() = TimeRules.DATE_FOLLOWERS
    private val UNTIMED_WHEN_REGEX get() = TimeRules.UNTIMED_WHEN_REGEX
    private val UNREAD_DATE_REGEX get() = TimeRules.UNREAD_DATE_REGEX
    private val MONTH_ABBREVIATIONS get() = TimeRules.MONTH_ABBREVIATIONS
    internal val WHITESPACE_REGEX get() = TimeRules.WHITESPACE_REGEX
    internal val LEADING_TO_REGEX get() = TimeRules.LEADING_TO_REGEX
    internal val STRAY_PUNCTUATION get() = TimeRules.STRAY_PUNCTUATION
    internal val MEETING_PREPOSITION_REGEX get() = TimeRules.MEETING_PREPOSITION_REGEX
    private val WEEKDAYS get() = TimeRules.WEEKDAYS
    private val SHORT_WEEKDAYS get() = TimeRules.SHORT_WEEKDAYS
    private val WEEKDAY_REGEX get() = TimeRules.WEEKDAY_REGEX
    private val WEEKDAY_DATE_REGEX get() = TimeRules.WEEKDAY_DATE_REGEX
    private val DETERMINERS get() = TimeRules.DETERMINERS
    private val TIME_FOLLOWS_REGEX get() = TimeRules.TIME_FOLLOWS_REGEX
    private val NEVER_READ_REGEX get() = TimeRules.NEVER_READ_REGEX
    private val ROUGH_TIME_REGEX get() = TimeRules.ROUGH_TIME_REGEX
    private val REPEAT_OR_ROUGH_PART_REGEX get() = TimeRules.REPEAT_OR_ROUGH_PART_REGEX
    private val MONTH_LEFT_REGEX get() = TimeRules.MONTH_LEFT_REGEX
    private val SHORT_WEEKDAY_LEFT_REGEX get() = TimeRules.SHORT_WEEKDAY_LEFT_REGEX
    private val NAMED_DAY_LEFT_REGEX get() = TimeRules.NAMED_DAY_LEFT_REGEX
    private val UNKNOWN_WEEKDAY_REGEX get() = TimeRules.UNKNOWN_WEEKDAY_REGEX
    private val KNOWN_DAY_WORDS get() = TimeRules.KNOWN_DAY_WORDS
    private val AT_SIGN_REGEX get() = TimeRules.AT_SIGN_REGEX
    internal val TRAILING_AT_BEFORE_TIME_REGEX get() = TimeRules.TRAILING_AT_BEFORE_TIME_REGEX
    internal val ALARM_LABEL_LEAD_REGEX get() = TimeRules.ALARM_LABEL_LEAD_REGEX
    internal val EXPLICIT_ALARM_LABEL_REGEX get() = TimeRules.EXPLICIT_ALARM_LABEL_REGEX
    private val IN_THE_MERIDIEM_REGEX get() = TimeRules.IN_THE_MERIDIEM_REGEX
    private val SHARP_REGEX get() = TimeRules.SHARP_REGEX
    private val SAME_TIME_REGEX get() = TimeRules.SAME_TIME_REGEX
    private val ZONE_AFTER_TIME_REGEX get() = TimeRules.ZONE_AFTER_TIME_REGEX
    private val PLACE_AFTER_TIME_REGEX get() = TimeRules.PLACE_AFTER_TIME_REGEX
    private val TOKEN_AFTER_TIME_REGEX get() = TimeRules.TOKEN_AFTER_TIME_REGEX
    private val WORDS_AFTER_TIME get() = TimeRules.WORDS_AFTER_TIME
    private val TIME_ZONES get() = TimeRules.TIME_ZONES
    private val WHEN_WORDS get() = TimeRules.WHEN_WORDS
    private val TYPO_TARGETS get() = TimeRules.TYPO_TARGETS
    private val TOMORROW_SHAPE_REGEX get() = TimeRules.TOMORROW_SHAPE_REGEX
    private val WHEN_PHRASE_REGEX get() = TimeRules.WHEN_PHRASE_REGEX
    internal val TASK_WORD_TRIM = charArrayOf(',', '.', ';', ':', '!', '?', '"', '“', '”', '\'', '‘', '’', '(', ')', '[', ']', '…')
    private val STANDALONE_MARKS get() = TimeRules.STANDALONE_MARKS
    private val CLOCK_FACES = 0x1F550..0x1F567
    private val PLAIN_WORD_REGEX get() = TimeRules.PLAIN_WORD_REGEX

    /** Deferred holder for all date/time/calendar/alarm regexes and DateMathEngine so keystroke 1 never compiles them. */
    private object TimeRules {
        val ALARM_PREFIXES = listOf(
            "set an alarm for ", "set an alarm at ", "set an alarm ", "set alarm for ", "set alarm at ", "set alarm ",
            "alarm for ", "alarm at ", "alarm ", "wake me up at ", "wake me up ", "wake me "
        )
        val CALENDAR_TRIGGERS = listOf("add meeting ", "new meeting ", "meeting ", "add event ", "schedule ", "new event ")
        val RELATIVE_HALF_REGEX = Regex("^\\s*and\\s+a\\s+half", RegexOption.IGNORE_CASE)
        val RELATIVE_TRAILING_REGEX = Regex("^\\s*(\\d{1,2})")
        val RELATIVE_PART_REGEX = Regex("(\\d+(?:[.,]\\d+)?)\\s*$RELATIVE_UNITS", RegexOption.IGNORE_CASE)
        val RELATIVE_WORD_UNIT_REGEX = Regex("minute|hour|day|week", RegexOption.IGNORE_CASE)
        val RELATIVE_TIME_REGEX = Regex("\\bin\\s+(?:$RELATIVE_AMOUNT|$RELATIVE_WORDS)", RegexOption.IGNORE_CASE)
        val ALARM_DURATION_REGEX = Regex("(?:\\bin\\s+)?$RELATIVE_AMOUNT|\\bin\\s+$RELATIVE_WORDS", RegexOption.IGNORE_CASE)
        val SPOKEN_CLOCK_REGEX = Regex("\\b(?:\\d{1,2}|quarter|half)\\s+(?:to|past|after|before)\\s+\\d", RegexOption.IGNORE_CASE)
        val UNREAD_RELATIVE_TIME_REGEX = Regex("\\bin\\s+$SPOKEN_DURATION", RegexOption.IGNORE_CASE)
        val UNREAD_ALARM_DURATION_REGEX = Regex("\\b$SPOKEN_DURATION", RegexOption.IGNORE_CASE)
        val EXPLICIT_TIME_REGEX = Regex(
            "\\b(?:(at)\\s+)?(\\d{1,2})(?:([:.])(\\d{2}))?(?:$MERIDIEM|\\s*o['’]?clock\\b|\\b)",
            RegexOption.IGNORE_CASE
        )
        val COMPACT_TIME_REGEX = Regex("\\b(\\d{1,2})(\\d{2})(?=$MERIDIEM)", RegexOption.IGNORE_CASE)
        val TIME_RANGE_REGEX = Regex(
            "(?:\\b(from|at)\\s+)?(?<![\\d/.:,-])\\b(\\d{1,2})(?:[:.](\\d{2}))?(?:$MERIDIEM)?\\s*(?:-|–|—|\\bto\\b|\\buntil\\b|\\btill\\b)" +
                "\\s*(\\d{1,2})(?:[:.](\\d{2}))?(?:$MERIDIEM)?(?![\\d/:])",
            RegexOption.IGNORE_CASE
        )
        val LEFTOVER_TIME_REGEX = Regex("\\bat\\s+\\d|\\b\\d{1,2}(?:[:.]\\d{2})?$MERIDIEM|\\b\\d{1,2}:\\d{2}\\b", RegexOption.IGNORE_CASE)
        val MINUTES_AFTER_REGEX = Regex("^\\s+\\d{2}\\b")
        val CLOCK_TIME_REGEX = Regex("\\b(\\d{1,2})(?:([:.\\s])(\\d{2}))?(?:$MERIDIEM|\\s*o['’]?clock\\b|\\b)", RegexOption.IGNORE_CASE)
        val NOON_OR_MIDNIGHT_REGEX = Regex("\\b(noon|midday|midnight)\\b", RegexOption.IGNORE_CASE)
        val TOMORROW_REGEX = Regex("\\b(?:tomorrow|tmrw|tmr|tmw)\\b(?!['’]\\w)", RegexOption.IGNORE_CASE)
        val TONIGHT_REGEX = Regex("\\btonight\\b(?!['’]\\w)", RegexOption.IGNORE_CASE)
        val TODAY_REGEX = Regex("\\btoday\\b(?!['’]\\w)", RegexOption.IGNORE_CASE)
        val RELATIVE_DAY_REGEXES = listOf(
            Triple(TOMORROW_REGEX, 1L, NamedDay.TOMORROW),
            Triple(TONIGHT_REGEX, 0L, NamedDay.TONIGHT),
            Triple(TODAY_REGEX, 0L, NamedDay.TODAY)
        )
        val NAMED_DAY_PRIORITY = listOf(
            NamedDay.TONIGHT, NamedDay.TOMORROW, NamedDay.TODAY, NamedDay.WEEKDAY, NamedDay.DATE
        )
        val NOON_OR_MIDNIGHT_TIME_REGEX = Regex("\\b(?:at\\s+)?(?:12\\s+)?(noon|midday|midnight)\\b", RegexOption.IGNORE_CASE)
        val PART_OF_DAY_REGEX = Regex(
            "(?:\\b(this|in\\s+the)\\s+|(?<=(?:tomorrow|tmrw|tmr|tmw|day|eve|christmas|xmas|halloween|thanksgiving|easter)\\s))" +
                "(morning|afternoon|evening|night)\\b",
            RegexOption.IGNORE_CASE
        )
        val PART_OF_DAY_HOURS = mapOf("morning" to 9, "afternoon" to 13, "evening" to 18, "night" to 20)
        val DAY_AFTER_TOMORROW_REGEX = Regex("\\b(?:the\\s+)?day\\s+after\\s+tomorrow\\b", RegexOption.IGNORE_CASE)
        val NEXT_WEEK_REGEX = Regex("\\bnext\\s+week\\b(?!['’])", RegexOption.IGNORE_CASE)
        val MONTH_DAY_REGEX = Regex(
            "$DATE_LEAD\\b$MONTHS\\s*(\\d{1,2})(?:st|nd|rd|th)?\\b(?!\\s*(?:[:.]\\d|[ap]\\.?\\s?m\\b))$DATE_YEAR",
            RegexOption.IGNORE_CASE
        )
        val DAY_MONTH_REGEX = Regex(
            "$DATE_LEAD(?:\\bthe\\s+)?\\b(\\d{1,2})(?:st|nd|rd|th)?\\s+(?:of\\s+)?$MONTHS$DATE_YEAR",
            RegexOption.IGNORE_CASE
        )
        val NUMERIC_DATE_REGEX = Regex(
            "(?:\\b(on|for|by)\\s+)?(?<![\\d/.:,])\\b(\\d{1,2})/(\\d{1,2})(?:/(\\d{4}|\\d{2}))?(?![/\\d])",
            RegexOption.IGNORE_CASE
        )
        val SPELLED_ORDINALS: Map<String, Int> = buildMap {
            val units = listOf("first", "second", "third", "fourth", "fifth", "sixth", "seventh", "eighth", "ninth")
            units.forEachIndexed { index, word -> put(word, index + 1); put("twenty-$word", index + 21) }
            listOf("tenth", "eleventh", "twelfth", "thirteenth", "fourteenth", "fifteenth", "sixteenth", "seventeenth",
                "eighteenth", "nineteenth", "twentieth").forEachIndexed { index, word -> put(word, index + 10) }
            put("thirtieth", 30)
            put("thirty-first", 31)
        }
        val SPELLED_ORDINAL = SPELLED_ORDINALS.keys.sortedByDescending { it.length }.joinToString("|") { it.replace("-", "[\\s-]") }
        val ORDINAL_DAY_REGEX = Regex(
            "\\b(on|for|by)\\s+(?:(?:the\\s+)?(\\d{1,2})(?:st|nd|rd|th)|the\\s+($SPELLED_ORDINAL))(?![\\p{L}\\p{N}])",
            RegexOption.IGNORE_CASE
        )
        val BARE_ORDINAL_REGEX = Regex(
            "(?<![\\p{L}\\p{N}])(?:the\\s+)?(\\d{1,2})(?:st|nd|rd|th)(?![\\p{L}\\p{N}])|\\bthe\\s+($SPELLED_ORDINAL)(?![\\p{L}\\p{N}])",
            RegexOption.IGNORE_CASE
        )
        val MONTH_ALONE_REGEX = Regex("\\bin\\s+$MONTHS$DATE_YEAR", RegexOption.IGNORE_CASE)
        val OCCASIONS = DateMathEngine()
        val OCCASION_NAMES = OCCASIONS.occasionNames.sortedByDescending { it.length }.joinToString("|") { name ->
            name.replace(".", "\\.").replace("'", "['’]").replace(" ", "\\s+")
        }
        val OCCASION_REGEX = Regex("\\b(on|for)\\s+(?:the\\s+)?($OCCASION_NAMES)(?!\\p{L})", RegexOption.IGNORE_CASE)
        val UNREAD_OCCASION_REGEX = Regex(
            "\\b(on|for|by)\\s+(?:the\\s+)?(?:mother['’]?s\\s+day|father['’]?s\\s+day|memorial\\s+day|labou?r\\s+day|" +
                "good\\s+friday|cyber\\s+monday|(?:my|his|her|their|your|our|\\p{L}+['’]s)\\s+(?:birthday|bday|anniversary))(?!\\p{L})",
            RegexOption.IGNORE_CASE
        )
        val DATE_FOLLOWERS = setOf(
            "at", "by", "on", "in", "to", "and", "or", "then", "from", "until", "till", "before", "after", "around", "about",
            "with", "for", "so", "but", "if", "when", "while", "every", "this", "next", "coming", "please", "today", "tonight",
            "tomorrow", "tmrw", "tmr", "tmw", "morning", "afternoon", "evening", "night", "noon", "midday", "midnight", "sunday", "monday",
            "tuesday", "wednesday", "thursday", "friday", "saturday", "because", "re", "regarding", "as", "since", "unless",
            "again", "too", "also", "instead"
        )
        val UNTIMED_WHEN_REGEX = Regex(
            "\\b(?:before|after)\\s+(?:bed|bedtime|work|school|class|lunch|dinner|breakfast|supper|brunch|church|mass)\\b|" +
                "\\b(?:at|by|around|during|over|with)\\s+(?:lunch|lunchtime|dinner|dinnertime|breakfast|brunch|supper|" +
                "bedtime|eod|cob|close\\s+of\\s+business)\\b|" +
                "\\bend\\s+of\\s+(?:the\\s+)?(?:day|business\\s+day|workday)\\b|\\beod\\b|\\blater(?:\\s+on)?\\s*$",
            RegexOption.IGNORE_CASE
        )
        val UNREAD_DATE_REGEX = Regex(
            "\\b(?:next|this|coming)\\s+(?:week|weekend|month|year)\\b(?!['’])|\\b(?:on|at|over)\\s+the\\s+weekend\\b|" +
                "\\b(?:end|beginning|start|middle)\\s+of\\s+(?:the\\s+)?(?:week|month|year|$FULL_MONTHS)\\b|" +
                "\\b(?:by|before|until|till|after|during|early|late|mid|in)\\s+(?:$FULL_MONTHS)\\b|" +
                "\\b(?:quarter|half)\\s+(?:past|to|after|before)\\b|\\b(?:this|in\\s+the)\\s+(?:morning|afternoon|evening|night)\\b",
            RegexOption.IGNORE_CASE
        )
        val MONTH_ABBREVIATIONS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
        val WHITESPACE_REGEX = Regex("\\s+")
        val LEADING_TO_REGEX = Regex("^to\\s+", RegexOption.IGNORE_CASE)
        val STRAY_PUNCTUATION = charArrayOf(',', ';', ':', '-', ' ')
        val MEETING_PREPOSITION_REGEX = Regex("^(?:with|w/|about|re|for|on|at|in)\\s", RegexOption.IGNORE_CASE)
        val WEEKDAYS = listOf("sunday", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday")
        val SHORT_WEEKDAYS = mapOf(
            "sun" to "sunday", "mon" to "monday", "tue" to "tuesday", "tues" to "tuesday", "wed" to "wednesday",
            "weds" to "wednesday", "thu" to "thursday", "thur" to "thursday", "thurs" to "thursday", "fri" to "friday",
            "sat" to "saturday"
        )
        val WEEKDAY_WORDS = (WEEKDAYS + SHORT_WEEKDAYS.keys).sortedByDescending { it.length }.joinToString("|")
        val WEEKDAY_REGEX = Regex(
            "(?:\\b(on|for|by)\\s+)?(?:\\b(next|this\\s+coming|this|coming)\\s+)?(?<!black\\s)(?<!good\\s)(?<!cyber\\s)(?<!['’])\\b($WEEKDAY_WORDS)\\b(?!['’])\\.?",
            RegexOption.IGNORE_CASE
        )
        val WEEKDAY_DATE_REGEX = Regex(
            "(?<!['’])\\b($WEEKDAY_WORDS)\\b\\.?,?\\s+(?:(?:the\\s+)?(\\d{1,2})(?:st|nd|rd|th)(?![\\p{L}\\p{N}])|" +
                "the\\s+($SPELLED_ORDINAL)(?![\\p{L}\\p{N}])|(\\d{1,2})/(\\d{1,2})(?:/(\\d{4}|\\d{2}))?(?![/\\d])|(?=$MONTHS))",
            RegexOption.IGNORE_CASE
        )
        val DETERMINERS = setOf(
            "the", "a", "an", "my", "your", "his", "her", "our", "their", "its", "some", "more", "any", "no", "much", "enough", "less"
        )
        val TIME_FOLLOWS_REGEX = Regex(
            "^\\s*,?\\s*(?:(?:at|@)\\s*\\d|\\d{1,2}(?:[:.]\\d{2})?$MERIDIEM|\\d{1,2}:\\d{2}|(?:at\\s+)?(?:noon|midday|midnight)\\b)",
            RegexOption.IGNORE_CASE
        )
        val NEVER_READ_REGEX = Regex(
            "\\d\\s*-?\\s*ish\\b|\\b(?:noon|midday|midnight|$CLOCK_WORDS)-?ish\\b|" +
                "\\bat\\s+\\d{1,2}\\s+(?:to|past|after|before)\\s+\\d|\\b\\d{1,2}\\s+(?:past|after)\\s+\\d|" +
                "(?<!\\bday\\s)\\b(?:from|after)\\s+(?:now|today|tomorrow|tonight|next)\\b|\\bweek\\s+after\\b|" +
                "\\b(?:after|within)\\s+$SPOKEN_DURATION|\\b$SPOKEN_DURATION\\s+(?:from|later|after|hence|ago)\\b|" +
                "\\b(?:early|late|mid|(?:end|beginning|start|middle|rest)\\s+of)[\\s-]+(?:the\\s+)?(?:next|this|coming)\\s+(?:week|month|year)\\b|" +
                "\\b(?:at|by|before|after|around|until|till|from|toward|towards)\\s+(?:dawn|dusk|sunrise|sunset|sundown|sunup|" +
                "daybreak|nightfall|first\\s+light|night)\\b|" +
                "\\b(?:every|each)\\s+(?:other\\s+|single\\s+|\\d+\\s*|few\\s+|couple\\s+of\\s+)?(?:day|week|month|year|hour|minute|" +
                "morning|afternoon|evening|night|weekday|weekend|time|$WEEKDAY_WORDS)s?\\b|\\bof\\s+(?:the|this|next|every|each|a)\\s+month\\b|" +
                "\\b(?:weekdays|weekends|weeknights|sundays|mondays|tuesdays|wednesdays|thursdays|fridays|saturdays)\\b|" +
                "\\b(?:yesterday|tomorow|tommorow|tommorrow|tomorrw|tmorrow|tomoro|tomorro|2morrow|2moro|2morow|tonite|2nite|" +
                "tonigt|tonght|tomoz|2day|asap|soon)\\b|\\bin\\s+a\\s+(?:bit|while|sec|moment|jiffy|few|little\\s+(?:bit|while))\\b|" +
                "(?<!\\bday\\s)\\b(?:before|after|until|till|til)\\s+(?:the\\s+)?(?:\\d|(?:$WEEKDAY_WORDS|today|tomorrow|tonight|next)\\b|$MONTHS)|" +
                "\\bfrom\\s+(?:(?:$WEEKDAY_WORDS)\\b|$MONTHS)|" +
                "\\b(?:before|after|until|till|til|by|since|around|from)\\s+(?:the\\s+)?(?:$OCCASION_NAMES)(?!\\p{L})|" +
                "\\b$SPOKEN_DURATION\\s+(?:before|prior\\s+to)\\b|\\b(?:day|night|morning|evening|weekend)\\s+(?:before|prior\\s+to)\\b|" +
                "\\b(?:first|second|third|fourth|fifth|last|[1-5](?:st|nd|rd|th))\\s+(?:$WEEKDAY_WORDS|weekday|weekend|day|week)\\s+(?:of|in)\\b|" +
                "\\b(?:a|one|1)\\s+week\\s+on\\s+(?:$WEEKDAY_WORDS)\\b|" +
                "\\b(?:on|for|by|before|after|until|till|til|since|from|over|during|around|through)\\s+(?:the\\s+)?(?:$UNKNOWN_HOLIDAYS)\\b|" +
                "\\b(?:$UNKNOWN_HOLIDAYS|ash|palm|holy|maundy|shrove|fat|giving)\\s+(?:$WEEKDAY_WORDS)\\b|" +
                "\\b(?:$SPOKEN_NUMBERS|quarter|half)[\\s-]+(?:past|to|after|before|til|till)\\s+(?:$CLOCK_WORDS|\\d)|" +
                "\\bhalf\\s+(?:$CLOCK_WORDS|\\d{1,2}(?![\\d/]))|" +
                "\\b(?:on|by|until|till)\\s+(?:$SPELLED_ORDINAL)(?![\\p{L}\\p{N}])|" +
                "\\b(?:once|twice|thrice|(?:\\d+|two|three|four|five|six|several|many)\\s+times)\\s+(?:a|an|per|each|every)\\s+" +
                "(?:day|week|month|year|hour|night|morning|evening)\\b|\\bper\\s+(?:day|week|month|year|hour|night)\\b|" +
                "\\b(?:this|next|coming|last|in\\s+the|by|until|till|over\\s+the|during\\s+the|for\\s+the|early|late|mid|" +
                "(?:end|start|beginning|middle)\\s+of(?:\\s+the)?)[\\s-]+(?:summer|winter|spring|fall|autumn)\\b|" +
                "\\b(?:wee|small)\\s+hours\\b|\\b(?:month|year|quarter)[\\s-]?end\\b|" +
                "\\b(?:today|tomorrow|tmrw|tmr|tmw|tonight|this|$WEEKDAY_WORDS)\\s+(?:eve|evo|aft|avo|arvo|arvos)\\b|" +
                "\\b(?:when|once|as\\s+soon\\s+as|whenever)\\s+(?:i|i'm|im|we|we're|you|he|she|they|it)\\b",
            RegexOption.IGNORE_CASE
        )
        val ROUGH_TIME_REGEX = Regex(
            "\\b(?:(?:around|about|approx\\.?|approximately|roughly|circa|by|before|after|until|till|til|between|" +
                "no\\s+later\\s+than)\\s+(?:\\d{1,2}(?:[:.]\\d{2})?|noon|midday|midnight|$CLOCK_WORDS)|" +
                "at\\s+(?:$CLOCK_WORDS))(?:$MERIDIEM|\\s*o['’]?clock\\b)?(?![\\p{L}\\p{N}/])",
            RegexOption.IGNORE_CASE
        )
        val REPEAT_OR_ROUGH_PART_REGEX = Regex(
            "\\b(?:daily|weekly|monthly|yearly|annually|nightly|hourly|biweekly|fortnightly|" +
                "(?:early|late|mid)[\\s-]+(?:morning|afternoon|evening|night)|mid(?:morning|afternoon|evening))\\b",
            RegexOption.IGNORE_CASE
        )
        val MONTH_LEFT_REGEX = Regex(
            "\\b$MONTHS\\s*(?:\\d(?!\\d?\\s*(?:[:.]\\d|[ap]\\.?\\s?m\\b))|(?:$SPELLED_ORDINAL)\\b)|(?:\\b\\d{1,2}(?:st|nd|rd|th)?|\\b(?:$SPELLED_ORDINAL))\\s+(?:of\\s+)?$MONTHS|" +
                "\\bof\\s+$MONTHS|\\bon\\s+(?:$FULL_MONTHS)\\b",
            RegexOption.IGNORE_CASE
        )
        val SHORT_WEEKDAY_LEFT_REGEX = Regex("(?<!['’])\\b(?:${SHORT_WEEKDAYS.keys.joinToString("|")})\\b", RegexOption.IGNORE_CASE)
        val NAMED_DAY_LEFT_REGEX = Regex(
            "\\b(?:on|for|by|before|after|until|till|til|since)\\s+(?:the\\s+)?" +
                "((?:(?!(?:the|a|an|this|that|each|every|one|per)\\s)\\p{L}+['’]?s?\\s+){1,3}day|\\p{L}+day)\\b",
            RegexOption.IGNORE_CASE
        )
        val UNKNOWN_WEEKDAY_REGEX = Regex("\\b(?:mo|tu|we|th|fr|sa|su)\\p{L}{0,7}day\\b", RegexOption.IGNORE_CASE)
        val KNOWN_DAY_WORDS = WEEKDAYS.toSet() + "weekday"
        val AT_SIGN_REGEX = Regex("(?<![\\p{L}\\p{N}])@\\s*(?=\\d)")
        val TRAILING_AT_BEFORE_TIME_REGEX = Regex("(?:^|\\s)at\\s*$", RegexOption.IGNORE_CASE)
        val ALARM_LABEL_LEAD_REGEX = Regex("^(?:(?:for|to|called|labeled|labelled|named)(?:\\s+|$))+", RegexOption.IGNORE_CASE)
        val EXPLICIT_ALARM_LABEL_REGEX = Regex("\\s+(?:called|labeled|labelled|named)\\s+(.+)$", RegexOption.IGNORE_CASE)
        val IN_THE_MERIDIEM_REGEX = Regex("(?<=\\d)\\s+in\\s+the\\s+([ap])\\.?\\s?m\\b\\.?", RegexOption.IGNORE_CASE)
        val SHARP_REGEX = Regex("(\\d|(?<!\\p{L})[ap]\\.?m\\b\\.?|o['’]?clock|\\bnoon|\\bmidnight)\\s+sharp\\b", RegexOption.IGNORE_CASE)
        val SAME_TIME_REGEX = Regex("\\b(?:this|same|the\\s+same)\\s+time\\b", RegexOption.IGNORE_CASE)
        val ZONE_AFTER_TIME_REGEX = Regex(
            "(?:\\d|(?<!\\p{L})[ap]\\.?m\\b\\.?)\\s*(?:(?:eastern|pacific|central|mountain|atlantic|alaska|hawaii)\\b|" +
                "(?!(?:minutes?|mins?|hours?|hrs?|days?|weeks?|wks?|months?|years?|to|for|and|or|then|the|a|an|this|that|" +
                "every|each|at|on|in|by|with|of|from|is|it|same|some|any|no|what)['’]?\\s)" +
                "(?:[\\p{L}'’]+\\s+){0,2}[\\p{L}'’]+\\s+time\\b)|" +
                "\\b(?:eastern|pacific|central|mountain|atlantic|alaska|hawaii)\\s+(?:standard\\s+|daylight\\s+)?time\\b",
            RegexOption.IGNORE_CASE
        )
        val PLACE_AFTER_TIME_REGEX = Regex(
            "(?:\\d|(?<!\\p{L})[ap]\\.?m\\b\\.?)\\s+(?:new\\s+york|nyc|ny|london|paris|berlin|madrid|rome|amsterdam|dublin|" +
                "lisbon|zurich|stockholm|moscow|istanbul|dubai|delhi|new\\s+delhi|mumbai|bangalore|bengaluru|india|singapore|" +
                "hong\\s+kong|hk|beijing|shanghai|tokyo|seoul|manila|jakarta|bangkok|sydney|melbourne|brisbane|perth|auckland|" +
                "los\\s+angeles|san\\s+francisco|sf|seattle|chicago|denver|dallas|houston|boston|miami|atlanta|phoenix|toronto|" +
                "vancouver|montreal|mexico\\s+city|sao\\s+paulo|são\\s+paulo|rio|buenos\\s+aires|johannesburg|cairo|lagos|" +
                "nairobi|uk|britain|england|europe|asia|australia|japan|china|germany|france|spain|italy|brazil|canada|mexico|" +
                "east\\s+coast|west\\s+coast|hawaii|alaska)(?!\\p{L})",
            RegexOption.IGNORE_CASE
        )
        val TOKEN_AFTER_TIME_REGEX = Regex(
            "(?:\\d{1,2}(?:[:.]\\d{2})?\\s*[ap]\\.?m\\b\\.?|\\b\\d{1,2}[:.]\\d{2}\\b|\\bat\\s+\\d{1,2}\\b)\\s+(\\p{L}{3,4})(?![\\p{L}'’.\\-])",
            RegexOption.IGNORE_CASE
        )
        val WORDS_AFTER_TIME = setOf(
            "and", "the", "for", "with", "then", "from", "till", "next", "this", "that", "each", "both", "also", "plus", "but",
            "not", "nor", "when", "once", "via", "per", "near", "over", "into", "onto", "upon", "just", "only", "too", "all",
            "any", "some", "more", "less", "our", "his", "her", "its", "your", "them", "they", "you", "him", "she", "who",
            "out", "off", "back", "down", "here", "sure", "pls", "plz", "now", "yes", "okay", "fyi", "ish",
            "tmrw", "tmr", "tmw", "tmro", "nite", "mon", "tue", "tues", "wed", "weds", "thu", "thur", "thurs", "fri", "sat",
            "sun", "noon", "jan", "feb", "mar", "apr", "may", "jun", "june", "jul", "july", "aug", "sep", "sept", "oct",
            "nov", "dec", "eod", "asap", "week", "hrs", "mins", "min", "secs", "sec", "hour", "days",
            "call", "text", "meet", "pick", "drop", "take", "get", "see", "eat", "buy", "pay", "run", "ring", "send", "book",
            "wake", "feed", "walk", "fix", "cook", "make", "bake", "play", "read", "sign", "pack", "wash", "mow", "help", "ask",
            "tell", "let", "stop", "open", "shut", "lock", "move", "join", "log", "post", "file", "sort", "fill", "park", "rest",
            "nap", "mom", "dad", "mum", "bro", "sis", "kid", "kids", "baby", "wife", "son", "team", "boss", "crew",
            "gym", "work", "home", "room", "desk", "car", "bus", "bank", "shop", "cafe", "club", "pool", "yoga", "golf", "test",
            "exam", "quiz", "chat", "demo", "sync", "prep", "meds", "pill", "pills", "dog", "vet", "doc", "appt", "mtg", "conf",
            "food", "tea", "date", "trip", "game", "show", "talk", "zoom", "bins", "mass", "swim", "jog", "hike", "ride",
            "bath", "pray", "dine", "pub", "bar", "lab", "gig", "hair", "spa"
        )
        val TIME_ZONES = listOf(
            "est", "edt", "pst", "pdt", "cst", "cdt", "mst", "mdt", "et", "pt", "ct", "mt", "gmt", "utc", "bst", "cet", "cest",
            "ist", "aest", "aedt", "jst", "kst", "hst", "akst", "akdt", "eet", "eest", "nzst", "nzdt", "aet", "acst", "acdt",
            "awst", "sgt", "hkt", "msk", "brt", "ast", "adt", "nst", "ndt", "pht", "wib", "sast", "pkt", "ict", "irst", "gst",
            "clt", "nzt"
        )
        val WHEN_WORDS: Set<String> = buildSet {
            addAll(WEEKDAYS)
            addAll(WEEKDAYS.map { it + "s" })
            addAll(listOf("mon", "tue", "tues", "thu", "thur", "thurs", "fri", "weds"))
            addAll(listOf("january", "february", "july", "august", "september", "october", "november", "december"))
            addAll(listOf("feb", "mar", "apr", "jun", "jul", "aug", "sep", "sept", "oct", "nov"))
            addAll(listOf(
                "today", "tonight", "tomorrow", "yesterday", "tmrw", "tmr", "tmw", "tmrow", "tmro", "tomm", "tomoz", "tonite", "nite",
                "morning", "mornings", "mornin", "morn", "afternoon", "afternoons", "arvo", "evening", "evenings", "night", "nights",
                "noon", "midday", "midnight", "am", "pm", "oclock", "o'clock", "weekend", "weekends", "wknd", "wkend", "wk", "wks",
                "weekday", "weekdays", "weeknight", "weeknights", "fortnight", "eod", "eow", "eom", "eoy", "cob", "eob", "asap",
                "soon", "later", "week", "weeks", "nxt", "midweek", "every", "everyday", "lunchtime", "dinnertime", "suppertime",
                "teatime", "breakfasttime", "mañana", "manana", "nye", "vday"
            ))
            addAll(TIME_ZONES)
        }
        val TYPO_TARGETS = WEEKDAYS + listOf(
            "january", "february", "august", "september", "october", "november", "december", "today", "tonight", "tomorrow",
            "yesterday", "tmrw", "morning", "afternoon", "evening", "midnight", "weekend"
        )
        val TOMORROW_SHAPE_REGEX = Regex("to{0,2}m+o{0,2}r+o{0,2}w*")
        val WHEN_PHRASE_REGEX = Regex(
            "\\bfirst\\s+thing\\b|\\b(?:$OCCASION_NAMES|juneteenth|hanukk?ah|chanukk?ah|kwanzaa|diwali|eid|ramadan|passover|" +
                "rosh\\s+hashanah?|yom\\s+kippur|purim|mardi\\s+gras|cinco\\s+de\\s+mayo|day\\s+of\\s+the\\s+dead|" +
                "st\\.?\\s+patrick['’]?s?|st\\.?\\s+paddy['’]?s?|paddy['’]?s\\s+day|v[\\s-]day)(?!\\p{L})|" +
                "\\bor\\s+(?:so|two|three|four|five|six|seven|eight|nine|ten|more|less|later|earlier)\\b",
            RegexOption.IGNORE_CASE
        )
        val STANDALONE_MARKS = setOf("-", "–", "—", "&", "w/", "w/o")
        val PLAIN_WORD_REGEX = Regex("[\\p{L}\\p{M}]+(?:['’.\\-][\\p{L}\\p{M}]+)*")
        val MEAL_REGEX = Regex("\\b(?:breakfast|brunch|lunch|dinner|supper)\\b", RegexOption.IGNORE_CASE)
        val BEDTIME_REGEX = Regex("\\b(?:before|at|by)\\s+bed\\b|\\bbedtime\\b", RegexOption.IGNORE_CASE)
        val AFTER_WORK_REGEX = Regex("\\b(?:after|from)\\s+(work|school|class)\\b", RegexOption.IGNORE_CASE)
        val BEFORE_WORK_REGEX = Regex("\\bbefore\\s+(?:work|school|class)\\b", RegexOption.IGNORE_CASE)
        val TO_BED_REGEX = Regex("\\b(?:go|going|get|getting|head|heading|off)\\s+to\\s+(?:bed|sleep)\\b|\\bsleep\\b", RegexOption.IGNORE_CASE)
        val WAKE_REGEX = Regex("\\b(?:wake|waking|wakes)\\b|\\bget(?:ting)?\\s+up\\b", RegexOption.IGNORE_CASE)
        val TO_WORK_REGEX = Regex(
            "\\b(?:leave|leaving|head|heading|go|going|drive|driving|walk|walking|commute|get|take|drop|bring|cycle|bike)\\b" +
                "(?:\\s+[\\p{L}'’]+){0,3}?\\s+(?:to|for)\\s+(?:work|school)\\b|\\bfor\\s+(?:work|school)\\b",
            RegexOption.IGNORE_CASE
        )
    }

    /** AlarmClock.EXTRA_LENGTH accepts 1..86400 seconds. */
    // Longest countdown a timer will accept: 24 hours.
    // (Moved to NaturalLanguageTimerParser.)

    internal const val MINUTES_PER_DAY = 24 * 60
    /** Beyond this length a query is pasted text, not a short command; guards against backtracking on long input. */

    /** [certain]: the day and time were said, not guessed (THE CERTAINTY RULE FOR ENTER). */
    internal data class TemporalResult(val timestampMs: Long, val cleanText: String, val endMs: Long?, val certain: Boolean)

    /** The day word a phrase named, which decides how a bare hour like "at 3" is read. */
    internal enum class NamedDay { NONE, TODAY, TONIGHT, TOMORROW, WEEKDAY, DATE }

    /**
     * What a phrase's words of when say about its day ([readDay]): the [date] (null when no day was named), how it was
     * named, the part of the day ("morning", "night"; [periodWithIn] when said "in the ..."), and [text], the phrase
     * with those words blanked out.
     */
    internal class DayReading(
        val date: LocalDate?,
        val namedDay: NamedDay,
        val period: String?,
        val periodWithIn: Boolean,
        val text: String,
        /** The day is only a "for <holiday>" ("book flights for christmas"): beside a clock time, too unclear to use. */
        val forOccasionOnly: Boolean,
        /** Words of when that say no hour ("before bed", an unread "on the 3rd ..."): only a clock time makes it clear. */
        val needsTime: Boolean
    )

    /** One reading of a day in a phrase: where its words are, the day ([date] null when it can't be read), and how. */
    private class DayWords(
        val ranges: List<IntRange>,
        val date: LocalDate?,
        val namedDay: NamedDay,
        /** False for words that may as well say what the task is for: "for christmas", "in may". */
        val strong: Boolean,
        val forOccasion: Boolean = false,
        /** "dec 4", "11/5", "the 3rd", "on christmas": a weekday said beside one only has to fall on it. */
        val calendarDate: Boolean = false,
        /** The weekday named, as Calendar.DAY_OF_WEEK, for a weekday's reading. */
        val weekday: Int? = null
    )

    /**
     * When [rawText] names, from [baseTimeMs]; null when it names a time from now, a date or a clock time that can't
     * be read, or one already past, so the phrase is not taken as one set at some other time. [locale] says how a
     * numeric date is written, and [is24Hour] whether "9:30" is 09:30 as written. A time range ("2-3pm") also gives its
     * end, [TemporalResult.endMs], and [TemporalResult.certain] says whether the day and time were said or guessed
     * (THE CERTAINTY RULE FOR ENTER).
     */
    internal fun extractTemporalInfo(rawText: String, baseTimeMs: Long, locale: Locale, is24Hour: Boolean): TemporalResult? {
        val cal = Calendar.getInstance().apply { timeInMillis = baseTimeMs }
        val day = readDay(spellClockTimes(rawText), cal, locale) ?: return null
        // "730pm" is 7:30 PM.
        var text = day.text.replace(COMPACT_TIME_REGEX) { "${it.groupValues[1]}:${it.groupValues[2]}" }
        val namedDay = day.namedDay
        val period = day.period
        val isTonight = namedDay == NamedDay.TONIGHT
        day.date?.let { cal.set(it.year, it.monthValue - 1, it.dayOfMonth) }
        if (isTonight) {
            cal.set(Calendar.HOUR_OF_DAY, 20)
            cal.set(Calendar.MINUTE, 0)
        }
        // "This evening at 7" names today as surely as "today" does: a time of it already past is no time.
        val today = namedDay == NamedDay.TODAY || (period != null && !day.periodWithIn && namedDay == NamedDay.NONE)

        // Relative duration "in X minutes / hours / days / weeks"
        val relativeMatch = RELATIVE_TIME_REGEX.find(text)
        if (relativeMatch != null) {
            val minutes = relativeMinutes(relativeMatch) ?: return null
            val days = minutes / MINUTES_PER_DAY
            // Whole days and weeks keep the clock time across a daylight saving change. Hours and minutes are exact:
            // "in 24 hours" is 24 real hours even on the night the clocks change.
            if (inDaysOnly(relativeMatch) && days >= 1.0 && days == kotlin.math.floor(days)) {
                cal.add(Calendar.DAY_OF_YEAR, days.toInt())
            } else {
                cal.add(Calendar.MINUTE, Math.round(minutes).toInt())
            }
            // Only the words matched: the same letters inside another word ("afternoon") stay.
            text = text.removeRange(relativeMatch.range)
        } else if (UNREAD_RELATIVE_TIME_REGEX.containsMatchIn(text)) {
            return null
        }

        // "2-3pm", "from 2 to 3pm": the range is read as its start ("at 2 pm", the end's am/pm when the start has none),
        // and its end kept for an event. A bare "9-10" or "2 to 3", with no "from", am/pm or minutes, may as well be
        // pages or people, and with no other time it is a time that can't be read.
        var rangeEnd: ClockTime? = null
        var bareRange = false
        for (range in TIME_RANGE_REGEX.findAll(text)) {
            if (describesNext(text, range.range.last + 1)) continue
            val g = range.groupValues
            if (g[1].isEmpty() && g[3].isEmpty() && g[4].isEmpty() && g[6].isEmpty() && g[7].isEmpty()) {
                bareRange = true
                continue
            }
            val startHour = g[2].toInt()
            var startMeridiem = g[4].lowercase(Locale.ROOT)
            if (startMeridiem.isEmpty() && g[7].isNotEmpty() && startHour in 1..12) {
                // "11-1pm" starts in the morning, "12-1pm" at noon, "2-3pm" in the afternoon.
                val end = g[5].toInt() % 12 + if (g[7].equals("p", ignoreCase = true)) 12 else 0
                val asEnd = startHour % 12 + if (g[7].equals("p", ignoreCase = true)) 12 else 0
                startMeridiem = if (asEnd <= end) g[7].lowercase(Locale.ROOT) else if (g[7].equals("p", ignoreCase = true)) "a" else "p"
            }
            val start = " at ${g[2]}${if (g[3].isNotEmpty()) ":${g[3]}" else ""}${if (startMeridiem.isNotEmpty()) " ${startMeridiem}m" else ""} "
            rangeEnd = ClockTime(g[5].toIntOrNull() ?: return null, g[6].toIntOrNull() ?: 0, g[7].lowercase(Locale.ROOT), g[5].startsWith("0"))
            text = text.replaceRange(range.range, start)
            break
        }

        // Whether the clock time says itself, as am/pm does, rather than being read by a rule (THE CERTAINTY RULE).
        var timeSaid = false

        // "at noon" is 12:00; "at midnight" the end of the day named, or of today. "A midnight snack" is no time.
        val noonOrMidnight = NOON_OR_MIDNIGHT_TIME_REGEX.findAll(text).firstOrNull { !describesNext(text, it.range.last + 1) }
        if (noonOrMidnight != null) {
            timeSaid = true
            val midnight = noonOrMidnight.groupValues[1].equals("midnight", ignoreCase = true)
            cal.set(Calendar.HOUR_OF_DAY, if (midnight) 0 else 12)
            cal.set(Calendar.MINUTE, 0)
            cal.set(Calendar.SECOND, 0)
            if (midnight) cal.add(Calendar.DAY_OF_YEAR, 1)
            text = text.replaceRange(noonOrMidnight.range, " ")
            if (namedDay == NamedDay.NONE && !today && relativeMatch == null && cal.timeInMillis < baseTimeMs) {
                cal.add(Calendar.DAY_OF_YEAR, 1)
            }
        }

        // Explicit time "at 3pm", "at 15:30", "at 10:00 am", "at 6.30pm", "at 3"
        val timeMatch = if (noonOrMidnight != null) null else EXPLICIT_TIME_REGEX.findAll(text).firstOrNull {
            it.groupValues[1].isNotEmpty() || it.groupValues[5].isNotEmpty() || it.groupValues[3] == ":"
        }
        if (timeMatch != null) {
            var hour = timeMatch.groupValues[2].toIntOrNull() ?: 9
            val minute = timeMatch.groupValues[4].toIntOrNull() ?: 0
            val amPm = timeMatch.groupValues[5].lowercase(Locale.ROOT)
            // "07:00" is 24-hour notation: the hour is meant exactly as written, whatever day is named or not. So is
            // "9:30" on a 24-hour phone, where people write 21:30 for the evening; "standup 9:30" was 9:30 PM there.
            val zeroPadded = timeMatch.groupValues[2].length == 2 && timeMatch.groupValues[2][0] == '0'
            val asWritten = zeroPadded || (is24Hour && amPm.isEmpty() && timeMatch.groupValues[3].isNotEmpty())

            // A time that doesn't exist ("at 25:00", "13pm") is no time: Calendar is lenient and would roll it into
            // another day, and clamping it would set the event at a time nobody asked for. "At 7 30" is a time with
            // minutes the reader doesn't take apart.
            if (minute !in 0..59 || (amPm.isEmpty() && hour !in 0..23) || (amPm.isNotEmpty() && hour !in 1..12)) return null
            if (MINUTES_AFTER_REGEX.containsMatchIn(text.substring(timeMatch.range.last + 1))) return null
            // "Dinner at 7:30" on a 24-hour phone is 07:30 as written, which the meal says it isn't: no time.
            if (asWritten && !zeroPadded && wordsDisagreeWithWrittenHour(text, hour)) return null
            if (amPm == "p" && hour < 12) hour += 12
            if (amPm == "a" && hour == 12) hour = 0
            timeSaid = amPm.isNotEmpty() || asWritten || hour !in 1..12
            val night = isTonight || period == "night"
            // A bare hour (no am/pm, no leading zero) is read by the first rule that says which half of the day it is:
            // - words that say so: a meal, bedtime, "after work", "wake up", "go to bed" ([hourForWords]): "dinner
            //   tonight at 5:30" is 5:30 PM, "go to bed at 11" 11 PM;
            // - "tonight" and a night run past midnight: "tonight at 9" is 21:00, "at 12" midnight, the end of the
            //   day, and 1 to 4 the small hours after it. "Tonight at 5" may be either, so it is no time;
            // - a part of the day: "tomorrow morning at 7" is 7 AM, "this evening at 7" 7 PM;
            // - else [bareHour], the rule the short phrasing shares: 1-7 the afternoon or evening ("in 2 days at 5" is 5
            //   PM too), 12 noon, and 8-11 the morning on a named day, or the next one still ahead today.
            // Only "tonight" at 6 to 11 and a part of the day say the half outright; every other rule is a guess.
            var said: Int? = null
            if (amPm.isEmpty() && !asWritten && hour in 1..12) {
                val half = halfOfDay(text, hour)
                // "Pack lunch at 7": the words say a half of the day the hour isn't in.
                if (half == UNFIT_HOUR) return null
                said = half
                when {
                    said != null -> hour = said
                    night -> hour = when (hour) {
                        12 -> 0
                        5 -> return null
                        in 6..11 -> { timeSaid = true; hour + 12 }
                        else -> hour
                    }
                    // "12:30 in the morning" is half past midnight; any other bare 12 is noon.
                    hour == 12 -> if (period == "morning") hour = 0
                    period != null -> {
                        timeSaid = true
                        if (period != "morning") hour += 12
                    }
                    else -> {
                        val dayNamed = (relativeMatch != null && inDaysOnly(relativeMatch)) ||
                            namedDay == NamedDay.TOMORROW || namedDay == NamedDay.WEEKDAY || namedDay == NamedDay.DATE
                        val nowMinutes = if (dayNamed) 0 else {
                            val now = Calendar.getInstance().apply { timeInMillis = baseTimeMs }
                            now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
                        }
                        hour = bareHour(hour, minute, dayNamed, nowMinutes)
                    }
                }
            }

            cal.set(Calendar.HOUR_OF_DAY, hour)
            cal.set(Calendar.MINUTE, minute)
            cal.set(Calendar.SECOND, 0)
            if (night && said == null && hour < 6) cal.add(Calendar.DAY_OF_YEAR, 1)
            text = text.removeRange(timeMatch.range)

            if (namedDay == NamedDay.NONE && !today && relativeMatch == null && cal.timeInMillis < baseTimeMs) {
                cal.add(Calendar.DAY_OF_YEAR, 1)
            }
        } else if (period != null && noonOrMidnight == null && relativeMatch == null) {
            // "this evening" with no time is 6 PM. Once that has passed, "in the morning" is tomorrow's; "this
            // evening" or "today" has no time left to mean, so it is no reminder rather than one already gone.
            cal.set(Calendar.HOUR_OF_DAY, PART_OF_DAY_HOURS.getValue(period))
            cal.set(Calendar.MINUTE, 0)
            cal.set(Calendar.SECOND, 0)
            if (cal.timeInMillis <= baseTimeMs) {
                if (namedDay != NamedDay.NONE || !day.periodWithIn) return null
                cal.add(Calendar.DAY_OF_YEAR, 1)
            }
        }

        val clockTime = noonOrMidnight != null || timeMatch != null
        // Another time left in the task ("at 1930", "at 5pm 6pm"), or a bare range with nothing else to say when: a
        // time that can't be read.
        if (LEFTOVER_TIME_REGEX.containsMatchIn(text) || (bareRange && !clockTime && relativeMatch == null)) return null
        // "This time tomorrow", "same time next week": the minute it is now, on the day named. They were left in the
        // task ("Call mom this time"). Said with no day, or beside another time, when is unclear.
        SAME_TIME_REGEX.find(text)?.let { same ->
            if (clockTime || relativeMatch != null || period != null || namedDay == NamedDay.NONE || isTonight) return null
            text = text.replaceRange(same.range, " ")
        }
        val timed = relativeMatch != null || clockTime || period != null || isTonight
        // "Before bed" or "the 3rd floor" with no time read: when is unclear. "Book flights for christmas at 5pm" may
        // be today at 5 or Christmas at 5.
        if (day.needsTime && !timed) return null
        if (day.forOccasionOnly && clockTime) return null
        // Never a reminder or event already gone ("tonight" said at 21:00, "on 1/2/25"); the minute now is still now.
        if (cal.timeInMillis < baseTimeMs - Math.floorMod(baseTimeMs, 60_000L)) return null
        val endMs = if (rangeEnd != null && timeMatch != null) {
            rangeEndMillis(cal, rangeEnd) ?: return null
        } else null
        val cleanTitle = text.replace(WHITESPACE_REGEX, " ").trim(*STRAY_PUNCTUATION)
        // The whole-phrase rule: what is left must be plain words of the task, or the phrase was only partly read.
        if (!isPlainTask(cleanTitle)) return null
        // THE CERTAINTY RULE: a time from now alone is certain ("in 10 minutes", "in 2 days"); a clock time is when it
        // says itself and the day is named, or is a number of days from now ("in 2 days at 5pm"). "This evening"
        // names today, "in the evening" only the next one. A time filled in ("tonight" alone, now's minute) is not.
        val dayNamed = namedDay != NamedDay.NONE || relativeMatch != null || (period != null && !day.periodWithIn)
        // No day at all, but a time that says itself ("at 5pm"): the next 5 PM, as an alarm is, which is what it means.
        val noDaySaid = namedDay == NamedDay.NONE && relativeMatch == null && period == null && !isTonight
        val certain = if (clockTime) timeSaid && (dayNamed || noDaySaid) else relativeMatch != null && period == null && !isTonight
        return TemporalResult(cal.timeInMillis, cleanTitle, endMs, certain)
    }

    /** A clock time as typed: the hour (1-12 with [meridiem] "a" or "p", else 0-23), minutes and a leading zero. */
    private class ClockTime(val hour: Int, val minute: Int, val meridiem: String, val zeroPadded: Boolean)

    /**
     * When a range that starts at [start] ends, at [end]: the first such time after the start, on its day or the next
     * ("10pm-1am"). Null when it is no time, or more than a day on.
     */
    private fun rangeEndMillis(start: Calendar, end: ClockTime): Long? {
        if (end.minute !in 0..59) return null
        val hours = when {
            end.meridiem.isNotEmpty() -> if (end.hour in 1..12) listOf(end.hour % 12 + if (end.meridiem == "p") 12 else 0) else return null
            end.zeroPadded || end.hour == 0 || end.hour in 13..23 -> listOf(end.hour)
            end.hour in 1..12 -> listOf(end.hour % 12, end.hour % 12 + 12)
            else -> return null
        }
        val startMinutes = start.get(Calendar.HOUR_OF_DAY) * 60 + start.get(Calendar.MINUTE)
        val minutesOn = (hours.map { it * 60 + end.minute } + hours.map { it * 60 + end.minute + MINUTES_PER_DAY })
            .filter { it > startMinutes }.minOrNull() ?: return null
        return start.timeInMillis + (minutesOn - startMinutes) * 60_000L
    }

    /**
     * The day [rawText] names, read from [now] (its date, in its zone). The reader has a closed grammar: it reads these
     * and nothing else.
     * - Day words: "today", "tonight", "tomorrow" (also written "tmrw", "tmr" or "tmw"), "the day after tomorrow",
     *   "next week".
     * - A weekday: "friday", "on friday", "this friday", "next friday", "friday next week". Its short name ("fri",
     *   "tues", "sat") only where a day goes: after "on", "by", "this", "next" or "coming", or right before a clock time
     *   with no "the", "some" or the like before it ("fri 2pm"), so "sat down", "the sun" and "get some sun at 2pm" are
     *   no days.
     * - A weekday with its date: "friday the 13th", "tuesday, 11/10", "monday nov 2". The weekday must fall on the date.
     * - A month and day, either way round: "dec 5", "december 5th, 2027", "the 5th of december".
     * - "on", "for" or "by" and a day of the month ("on the 3rd", "by the fifteenth") or a numeric date ("on 11/5"). A
     *   day of the month alone ("the 12th") is one only right before a clock time ("dentist the 12th at 10am"), and a
     *   numeric date only when it opens the phrase ("12/5 at 3pm"): "take 1/2" and "episode 4/5" are amounts.
     * - "On" or "for" and a holiday ("on thanksgiving", "for christmas"), and "in <month>".
     * - A part of the day: "this evening", "in the morning", "tomorrow night", "friday afternoon".
     * [extractTemporalInfo] then reads the clock time: "at 3", "3pm", "15:30", "07:00" (a leading zero is the hour as
     * written), "6.30pm", "730pm", "5 o'clock", "noon", "midnight", a range ("2-3pm", "from 2 to 3pm"), or a time from
     * now ("in 10 minutes", "in an hour"); words that say which half of the day a bare hour is ("dinner at 7", "before
     * bed") go before any other rule ([hourForWords]).
     *
     * A date, holiday, month or weekday followed by a word it describes is part of the task instead: "the 3rd floor",
     * "christmas presents", "the first time", "sunday school" ([DATE_FOLLOWERS] lists the words that may follow a day).
     * Such a weekday leaves the phrase with no day unless another is named ("call the sunday school teacher tomorrow"),
     * as "friday lunch" may as well be Friday's.
     *
     * When more than one reading is found they must agree. "For <holiday>" and "in <month>" may say what the task is
     * for ("buy candy for halloween tomorrow"), so any other reading wins over them and they stay in the task. A weekday
     * said with a date ("friday, dec 4") must fall on it.
     *
     * Anything else that reads as a when-word gives null: readings that disagree ("on the 3rd ... tomorrow"), a date
     * that doesn't exist, a day that can't be read ("on mother's day", "wensday", "a week from today", "early next
     * week", "2 days before christmas", "the second friday of november"), a time said roughly or as a bound ("at 7ish",
     * "around 7", "by 5", "by christmas", "at seven"), and a task that repeats ("every monday", "the 1st of every month",
     * "daily").
     *
     * Last, the words left once all of that is out, the task, are looked over ([hasUnreadDayLeft]): any that still look
     * like a day ("december first", "call mom on sat", "on election day") give null too. Once the clock time is read
     * as well, the whole-phrase rule ([isPlainTask]) refuses any digit or other word of when left ("dentist 11/15 at
     * 3pm", "on the 15", "call mom fri", "saturday's game", "in 5"). So the grammar is closed both ways: a when-word the
     * lists above don't know can't fall through to today or now. When in doubt the phrase is searched rather than set
     * on a guessed day or for now, as no action is better than a wrong one.
     *
     * [clockFollows] says a clock time comes right after [rawText] (the short phrasings read the time apart), which "the
     * 12th" and "fri" at its end are then right before.
     */
    internal fun readDay(rawText: String, now: Calendar, locale: Locale, clockFollows: Boolean = false): DayReading? {
        if (hasUnreadWhenWords(rawText)) return null
        val today = LocalDate.of(now.get(Calendar.YEAR), now.get(Calendar.MONTH) + 1, now.get(Calendar.DAY_OF_MONTH))
        // Words read are blanked with as many spaces, so every match keeps its place. [scan] loses each reading as it
        // is found, so no words are read twice; [text] only the ones taken.
        var scan = rawText
        var text = rawText
        fun blank(source: String, range: IntRange) = source.replaceRange(range, " ".repeat(range.last - range.first + 1))
        val readings = ArrayList<DayWords>()
        fun add(reading: DayWords) {
            readings += reading
            for (range in reading.ranges) scan = blank(scan, range)
        }
        // Whether a clock time comes right after [from]: "fri 2pm", "the 12th at 10am".
        fun timeFollows(from: Int): Boolean =
            TIME_FOLLOWS_REGEX.containsMatchIn(rawText.substring(from)) || (clockFollows && scan.substring(from).isBlank())
        var unreadDayOfMonth = false

        // The part of the day goes first, while the day word before it ("tomorrow morning") is still there to find it.
        val partOfDay = PART_OF_DAY_REGEX.find(scan)
        if (partOfDay != null) {
            scan = blank(scan, partOfDay.range)
            text = blank(text, partOfDay.range)
        }
        val period = partOfDay?.groupValues?.get(2)?.lowercase(Locale.ROOT)

        for (match in OCCASION_REGEX.findAll(scan).toList() + UNREAD_OCCASION_REGEX.findAll(scan)) {
            if (describesNext(scan, match.range.last + 1)) continue
            val forOccasion = match.groupValues[1].equals("for", ignoreCase = true)
            // An unread day ([UNREAD_OCCASION_REGEX]) has no name to read: its reading is one that can't be.
            val name = match.groupValues.getOrNull(2)?.lowercase(Locale.ROOT)?.replace('’', '\'')?.replace(WHITESPACE_REGEX, " ")
            add(DayWords(listOf(match.range), name?.let { OCCASIONS.occasionOnOrAfter(it, today) }, NamedDay.DATE,
                strong = !forOccasion, forOccasion = forOccasion, calendarDate = !forOccasion))
        }
        DAY_AFTER_TOMORROW_REGEX.find(scan)?.let { add(DayWords(listOf(it.range), today.plusDays(2), NamedDay.TOMORROW, strong = true)) }
        // A weekday's date ("friday the 13th", "tuesday 11/10") is read here, as no "on" comes before it; the weekday is
        // read below and must fall on it. A month and day after one ("monday nov 2") is read as any other.
        val datedWeekdays = HashSet<Int>()
        for (match in WEEKDAY_DATE_REGEX.findAll(scan)) {
            val weekday = match.groups[1]!!.range
            val date = when {
                match.groups[2] != null || match.groups[3] != null -> {
                    // "monday the 3rd floor": no date.
                    if (describesNext(scan, match.range.last + 1)) continue
                    val dayOfMonth = match.groups[2]?.value?.toInt()
                        ?: SPELLED_ORDINALS[match.groupValues[3].lowercase(Locale.ROOT).replace(WHITESPACE_REGEX, "-")] ?: return null
                    dayOfMonthOnOrAfter(today, dayOfMonth) ?: return null
                }
                match.groups[4] != null -> numericDate(match.groupValues[4], match.groupValues[5], match.groupValues[6], today, locale) ?: return null
                else -> null
            }
            datedWeekdays += weekday.first
            if (date != null) add(DayWords(listOf(weekday.last + 1..match.range.last), date, NamedDay.DATE, strong = true, calendarDate = true))
        }
        for (match in MONTH_DAY_REGEX.findAll(scan).toList() + DAY_MONTH_REGEX.findAll(scan)) {
            if (scan.substring(match.range).isBlank()) continue
            val monthFirst = match.groupValues[1].firstOrNull()?.isLetter() == true
            val (monthText, dayText) = if (monthFirst) match.groupValues[1] to match.groupValues[2] else match.groupValues[2] to match.groupValues[1]
            val month = MONTH_ABBREVIATIONS.indexOf(monthText.take(3).lowercase(Locale.ROOT)) + 1
            val date = dateOn(today, month, dayText.toInt(), match.groupValues[3].toIntOrNull()) ?: return null
            add(DayWords(listOf(match.range), date, NamedDay.DATE, strong = true, calendarDate = true))
        }
        for (match in NUMERIC_DATE_REGEX.findAll(scan)) {
            if (!readsAsDate(match, scan)) continue
            val date = numericDate(match.groupValues[2], match.groupValues[3], match.groupValues[4], today, locale) ?: return null
            add(DayWords(listOf(match.range), date, NamedDay.DATE, strong = true, calendarDate = true))
        }
        for (match in ORDINAL_DAY_REGEX.findAll(scan)) {
            if (describesNext(scan, match.range.last + 1)) {
                // "Meeting on the 3rd floor": no date, but with no time either it's unclear.
                if (!match.groupValues[1].equals("for", ignoreCase = true)) unreadDayOfMonth = true
                continue
            }
            val dayOfMonth = match.groupValues[2].toIntOrNull()
                ?: SPELLED_ORDINALS[match.groupValues[3].lowercase(Locale.ROOT).replace(WHITESPACE_REGEX, "-")] ?: return null
            val date = dayOfMonthOnOrAfter(today, dayOfMonth) ?: return null
            add(DayWords(listOf(match.range), date, NamedDay.DATE, strong = true, calendarDate = true))
        }
        for (match in BARE_ORDINAL_REGEX.findAll(scan)) {
            if (scan.substring(match.range).isBlank() || !timeFollows(match.range.last + 1)) continue
            // "Celebrate my 30th at 7pm" is a birthday, not the 30th of the month.
            if (wordBefore(scan, match.range.first) in DETERMINERS) continue
            val dayOfMonth = match.groupValues[1].toIntOrNull()
                ?: SPELLED_ORDINALS[match.groupValues[2].lowercase(Locale.ROOT).replace(WHITESPACE_REGEX, "-")] ?: return null
            val date = dayOfMonthOnOrAfter(today, dayOfMonth) ?: return null
            add(DayWords(listOf(match.range), date, NamedDay.DATE, strong = true, calendarDate = true))
        }
        for (match in MONTH_ALONE_REGEX.findAll(scan)) {
            if (describesNext(scan, match.range.last + 1)) continue
            val month = MONTH_ABBREVIATIONS.indexOf(match.groupValues[1].take(3).lowercase(Locale.ROOT)) + 1
            val year = match.groupValues[2].toIntOrNull()
            // "In october" said in October may be this month or next year's: no reading.
            val date = if (year == null && month == today.monthValue) null else dateOn(today, month, 1, year)
            add(DayWords(listOf(match.range), date, NamedDay.DATE, strong = false))
        }
        for ((regex, offset, named) in RELATIVE_DAY_REGEXES) {
            for (match in regex.findAll(scan).toList()) add(DayWords(listOf(match.range), today.plusDays(offset), named, strong = true))
        }
        val nextWeek = NEXT_WEEK_REGEX.find(scan)
        var weekdayRead = false
        var unreadWeekday = false
        for (match in WEEKDAY_REGEX.findAll(scan).toList()) {
            val word = match.groups[3]!!
            val typed = word.value.lowercase(Locale.ROOT)
            val short = typed in SHORT_WEEKDAYS
            val lead = match.groupValues[1].lowercase(Locale.ROOT)
            val modifier = match.groupValues[2].lowercase(Locale.ROOT)
            val after = match.range.last + 1
            // "The sun", "my sat score": a thing, not a day.
            if (short && lead.isEmpty() && modifier.isEmpty() && wordBefore(rawText, word.range.first) in DETERMINERS) continue
            if (word.range.first !in datedWeekdays && !timeFollows(after)) {
                // A short name is a day only where a day goes ("on sat", "next fri"), and "put on sun cream" is a thing.
                // A full one followed by a word it describes ("sunday school", "the friday standup") is part of the task.
                val describes = describesNext(rawText, after)
                if (short) {
                    if (describes || (modifier.isEmpty() && lead != "on" && lead != "by" && !(clockFollows && scan.substring(after).isBlank()))) continue
                } else if (describes) {
                    unreadWeekday = true
                    continue
                }
            }
            val target = WEEKDAYS.indexOf(SHORT_WEEKDAYS[typed] ?: typed) + Calendar.SUNDAY
            val ahead = weekdayAhead(now, target, modifier, nextWeek != null, locale)
            val named = if (ahead == 0) NamedDay.TODAY else NamedDay.WEEKDAY
            add(DayWords(listOfNotNull(match.range, nextWeek?.range?.takeIf { !weekdayRead }), today.plusDays(ahead.toLong()), named,
                strong = true, weekday = target))
            weekdayRead = true
        }
        // "next week" with no day is a week from now, as "in a week" is.
        if (!weekdayRead && nextWeek != null) add(DayWords(listOf(nextWeek.range), today.plusDays(7), NamedDay.WEEKDAY, strong = true))

        // A weekday said with a date only says which day of the week that is; one it isn't makes no reading.
        val dates = readings.filter { it.strong && it.calendarDate }
        val agreed = readings.map { reading ->
            if (reading.weekday == null || dates.isEmpty()) return@map reading
            val date = dates.first().date
            if (date == null || date.dayOfWeek.value % 7 + Calendar.SUNDAY != reading.weekday) return null
            DayWords(reading.ranges, date, NamedDay.DATE, strong = true, calendarDate = true)
        }
        val chosen = agreed.filter { it.strong }.ifEmpty { agreed }
        if (chosen.map { it.date }.distinct().size > 1 || chosen.any { it.date == null }) return null
        // "The sunday school teacher" is no Sunday, but "friday lunch" may well be Friday's: with no other day named,
        // which is meant can't be told.
        if (unreadWeekday && chosen.isEmpty()) return null
        for (reading in chosen) for (range in reading.ranges) text = blank(text, range)
        // A time from now is read later; its "an hour and a half to stretch" is no "half to 5".
        if (UNREAD_DATE_REGEX.containsMatchIn(RELATIVE_TIME_REGEX.replace(scan, " "))) return null
        // A day of the month left unread that describes nothing ("pay rent the 12th", "the 1st and the 15th").
        if (BARE_ORDINAL_REGEX.findAll(scan).any { scan.substring(it.range).isNotBlank() && !describesNext(scan, it.range.last + 1) }) {
            return null
        }
        if (hasUnreadDayLeft(scan)) return null

        val namedDay = NAMED_DAY_PRIORITY
            .firstOrNull { kind -> chosen.any { it.namedDay == kind } } ?: NamedDay.NONE
        return DayReading(
            date = chosen.firstOrNull()?.date,
            namedDay = namedDay,
            period = period,
            periodWithIn = partOfDay?.groupValues?.get(1)?.startsWith("in", ignoreCase = true) == true,
            text = text,
            forOccasionOnly = chosen.isNotEmpty() && chosen.all { it.forOccasion },
            needsTime = UNTIMED_WHEN_REGEX.containsMatchIn(scan) || (unreadDayOfMonth && chosen.isEmpty())
        )
    }

    /**
     * Whether [text] says a time zone after a clock time: the reader reads every time as the phone's own, so such a
     * phrase is no action rather than one at the wrong hour. A zone is a list and a pattern, as no list of zones is
     * whole:
     * - any words before "time" ([ZONE_AFTER_TIME_REGEX]): "3pm my time", "at 5 new york time", "9am east coast time";
     * - a place right after the time ([PLACE_AFTER_TIME_REGEX]): "3pm new york", "9am london";
     * - three or four letters right after the time that are no everyday word ([TOKEN_AFTER_TIME_REGEX]): "2pm sgt",
     *   "10am hkt", "3pm msk", where "at 5pm with mom" and "9am mtg" stay tasks;
     * - and the abbreviations in [TIME_ZONES] wherever they are ([isPlainTask]).
     */
    internal fun namesTimeZone(text: String): Boolean =
        ZONE_AFTER_TIME_REGEX.containsMatchIn(text) || PLACE_AFTER_TIME_REGEX.containsMatchIn(text) ||
            TOKEN_AFTER_TIME_REGEX.findAll(text).any { it.groupValues[1].lowercase(Locale.ROOT) !in WORDS_AFTER_TIME }

    /**
     * Whether [text] has when-words outside the reader's grammar ([NEVER_READ_REGEX], a time zone, [ROUGH_TIME_REGEX],
     * [REPEAT_OR_ROUGH_PART_REGEX], a misspelled weekday): a phrase with any is no event, reminder or alarm.
     */
    private fun hasUnreadWhenWords(text: String): Boolean =
        NEVER_READ_REGEX.containsMatchIn(text) || namesTimeZone(text) ||
            ROUGH_TIME_REGEX.findAll(text).any { !describesNext(text, it.range.last + 1) } ||
            REPEAT_OR_ROUGH_PART_REGEX.findAll(text).any { !describesNext(text, it.range.last + 1) } ||
            UNKNOWN_WEEKDAY_REGEX.findAll(text).any { it.value.lowercase(Locale.ROOT) !in KNOWN_DAY_WORDS }

    /**
     * Whether [left], a phrase's words with everything [readDay] read blanked out, still holds a date or a day: the
     * grammar is closed for what it reads, and this keeps it closed for what it leaves, so a when-word it doesn't know
     * makes no action rather than one set for today or now. It looks for the words of a day that [isPlainTask], which
     * every task passes once its time is read too, lets through as everyday words or names; any digit and any full
     * weekday name is already left to that. These count:
     * - a month beside a day ("december first", "the fifth of december"), "on december" or "of november", so "call
     *   june at 5pm" stays a task;
     * - a short weekday name that is also a word ("sun", "sat", "wed"), unless it plainly is the word ("the sun", "get
     *   some sun", "my sat score", "the wed planner");
     * - a day named for something ("on election day", "for veterans day") that isn't one of [OCCASIONS].
     * When in doubt, the phrase counts as having one: a search is better than a reminder on the wrong day.
     */
    private fun hasUnreadDayLeft(left: String): Boolean {
        if (MONTH_LEFT_REGEX.containsMatchIn(left)) return true
        if (SHORT_WEEKDAY_LEFT_REGEX.findAll(left).any {
                wordBefore(left, it.range.first) !in DETERMINERS && !describesNext(left, it.range.last + 1)
            }) return true
        for (match in NAMED_DAY_LEFT_REGEX.findAll(left)) {
            val name = match.groupValues[1].lowercase(Locale.ROOT).replace('’', '\'').replace(WHITESPACE_REGEX, " ")
            if (name in OCCASIONS.occasionNames || name in WEEKDAYS || name == "today" || describesNext(left, match.range.last + 1)) continue
            return true
        }
        return false
    }

    /**
     * Whether [task], the words of an event, reminder or alarm once its cue and every date and time read are out, is
     * plain words of a task: THE WHOLE-PHRASE RULE (see this object's KDoc). Every word must be letters ("mom's",
     * "follow-up" and "dr." are); a lone "-", "&" or "w/" between words and emoji ("🎂") are allowed, as they say
     * nothing of when. These make it no task, and so no action:
     * - a digit, '@', '#', a currency sign, a clock face or any other mark ("call mom 5", "dentist 15.11", "b4"), or a
     *   number spelled out ([NUMBER_WORDS]): "in an hour thirty" read "an hour" and left "thirty" in the task;
     * - a word of when ([WHEN_WORDS]): "tmrw nite", "in the am", "by eow", "at 3pm est", "sunday school";
     * - a typo of one ([nearWhenWord]): "tomorrrow", "firday", "novemeber", "mornign";
     * - a phrase of when ([WHEN_PHRASE_REGEX]): "first thing", "halloween party", "or so";
     * - an "at" at the end, a time not yet typed ("call mom at").
     * Holding one means the reader understood only part of the phrase, and a guess could set the wrong day or time,
     * so the query stays a search.
     */
    internal fun isPlainTask(task: String): Boolean {
        if (WHEN_PHRASE_REGEX.containsMatchIn(task)) return false
        val words = task.split(WHITESPACE_REGEX).map { it.trim(*TASK_WORD_TRIM) }.filter { it.isNotEmpty() }
        if (words.lastOrNull().equals("at", ignoreCase = true)) return false
        for ((index, word) in words.withIndex()) {
            if (word.lowercase(Locale.ROOT) in STANDALONE_MARKS || isEmoji(word)) continue
            if (!PLAIN_WORD_REGEX.matches(word)) return false
            val key = word.lowercase(Locale.ROOT).replace('’', '\'').removeSuffix("'s").replace(".", "")
            val possessive = word.replace('’', '\'').endsWith("'s", ignoreCase = true)
            for (part in key.split('-')) {
                // "I am" is no morning, and "next week's agenda" names a thing.
                if (part == "am" && words.getOrNull(index - 1).equals("i", ignoreCase = true)) continue
                if (part == "week" && possessive) continue
                if (part in WHEN_WORDS || part in NaturalLanguageTimerParser.NUMBER_WORDS || nearWhenWord(part)) return false
            }
        }
        return true
    }

    /**
     * Whether [word] is only emoji ("🎂", "👍🏽", "🙏"), which decorate a task and say nothing of when. A clock face
     * ("🕔") says an hour, so it isn't.
     */
    private fun isEmoji(word: String): Boolean = word.codePoints().allMatch { point ->
        point !in CLOCK_FACES && (Character.getType(point) == Character.OTHER_SYMBOL.toInt() ||
            Character.getType(point) == Character.MODIFIER_SYMBOL.toInt() || point == 0x200D || point in 0xFE00..0xFE0F)
    } && word.codePoints().anyMatch { Character.getType(it) == Character.OTHER_SYMBOL.toInt() }

    /**
     * Whether [word] is a typo of a word of when ([TYPO_TARGETS]): at most one letter off (added, dropped, changed or two
     * swapped) for a word of 4 to 6 letters, two for a longer one, with the first letter kept, as typos keep it, so
     * "light" and "warning" are no "night" or "morning". Tomorrow typed fast ("tommrow", "tomorrowww") counts too.
     */
    private fun nearWhenWord(word: String): Boolean {
        if (word.length < 4) return false
        if (TOMORROW_SHAPE_REGEX.matches(word)) return true
        val most = if (word.length <= 6) 1 else 2
        return TYPO_TARGETS.any { target ->
            target[0] == word[0] &&
                kotlin.math.abs(target.length - word.length) <= most &&
                LevenshteinDistance.computeDistanceLowercase(word, target, maxDistance = most) <= most
        }
    }

    /**
     * [text] with "@ 5" written "at 5", "6 in the am" written "6 am" and "at 5 sharp" "at 5", the clock times as the
     * reader reads them.
     */
    internal fun spellClockTimes(text: String): String {
        var out = text
        if ('@' in out) out = out.replace(AT_SIGN_REGEX, "at ")
        if (out.contains("in", ignoreCase = true)) out = out.replace(IN_THE_MERIDIEM_REGEX, " $1m")
        if (out.contains("sharp", ignoreCase = true)) out = out.replace(SHARP_REGEX, "$1")
        return out
    }

    /**
     * The hour a bare [hour] (1 to 12, no am/pm and no leading zero) of an event or reminder means, on 12- and 24-hour
     * phones alike, when no words have said which half of the day it is: 12 is noon; 1 to 7 is the afternoon or
     * evening, as people mean "call mom at 5" or "pick up the kids at 3"; 8 to 11 is the morning when [dayNamed] (a
     * day other than today, or a number of days from now: "tomorrow at 9", "in 2 days at 9"), else the next of 8-11 AM
     * and PM still ahead of [nowMinutes] (minutes into today), or the morning once both are gone. Both readers use it,
     * so the short "pick up kids at 3" and the full "remind me to pick up kids at 3" agree.
     */
    internal fun bareHour(hour: Int, minute: Int, dayNamed: Boolean, nowMinutes: Int): Int = when {
        hour == 12 -> 12
        hour <= 7 -> hour + 12
        dayNamed -> hour
        hour * 60 + minute > nowMinutes -> hour
        (hour + 12) * 60 + minute > nowMinutes -> hour + 12
        else -> hour
    }

    /** The word right before [index] in [text], lowercased ("the" in "the sun"), or "" at its start. */
    private fun wordBefore(text: String, index: Int): String =
        text.substring(0, index).trimEnd().substringAfterLast(' ').lowercase(Locale.ROOT)

    /** A numeric date ("11/10", "10/11/27"), the month or the day first as [locale]'s region writes dates. */
    private fun numericDate(first: String, second: String, year: String, today: LocalDate, locale: Locale): LocalDate? {
        val (month, dayOfMonth) = if (monthBeforeDay(locale)) first.toInt() to second.toInt() else second.toInt() to first.toInt()
        return dateOn(today, month, dayOfMonth, year.toIntOrNull()?.let { if (it < 100) 2000 + it else it })
    }

    /**
     * Days from [now] to the weekday [target] (Calendar.DAY_OF_WEEK). "Friday" and "on friday" are the next Friday,
     * and naming today's weekday means a week from today; "this friday" said on a Friday is today. "Next friday" and
     * "friday next week" are the Friday of next week, which starts on the region's first day of the week, but never
     * tomorrow, which would have been said so: "next sunday" said on a Saturday is the Sunday a week later.
     */
    private fun weekdayAhead(now: Calendar, target: Int, modifier: String, nextWeek: Boolean, locale: Locale): Int {
        val dayOfWeek = now.get(Calendar.DAY_OF_WEEK)
        val coming = (target - dayOfWeek + 7) % 7
        if (modifier == "next" || nextWeek) {
            val firstDay = Calendar.getInstance(locale).firstDayOfWeek
            val intoWeek = (dayOfWeek - firstDay + 7) % 7
            val inNextWeek = 7 - intoWeek + (target - firstDay + 7) % 7
            return if (inNextWeek == 1) 8 else inNextWeek
        }
        if (modifier == "this" && coming == 0) return 0
        return if (coming == 0) 7 else coming
    }

    /**
     * Whether the word at [from] in [text] is one a date or time before it describes ("the 3rd floor", "christmas
     * presents", "a midnight snack"), rather than one that may follow a date ([DATE_FOLLOWERS]).
     */
    private fun describesNext(text: String, from: Int): Boolean {
        val next = WORD_REGEX.find(text, from)?.value ?: return false
        if (!next.first().isLetter()) return false
        val word = next.lowercase(Locale.ROOT).replace('’', '\'').trimEnd(',', '.', ';', ':', '!').removeSuffix("'s")
        return word !in DATE_FOLLOWERS
    }

    /**
     * Whether [match], digits like "11/5", is a date: said with "on", "for" or "by", or opening [text] with nothing
     * after it but a time. "Take 1/2 at 9pm" and "buy 1/2 gallon milk" are amounts, and stay in the task.
     */
    private fun readsAsDate(match: MatchResult, text: String): Boolean {
        if (match.groupValues[1].isNotEmpty()) return true
        if (text.substring(0, match.range.first).isNotBlank()) return false
        val after = text.substring(match.range.last + 1).trimStart()
        return after.isEmpty() || !after.first().isLetter() || after.startsWith("at ", ignoreCase = true)
    }

    private val MEAL_REGEX get() = TimeRules.MEAL_REGEX
    private val BEDTIME_REGEX get() = TimeRules.BEDTIME_REGEX
    private val AFTER_WORK_REGEX get() = TimeRules.AFTER_WORK_REGEX
    private val BEFORE_WORK_REGEX get() = TimeRules.BEFORE_WORK_REGEX
    private val TO_BED_REGEX get() = TimeRules.TO_BED_REGEX
    private val WAKE_REGEX get() = TimeRules.WAKE_REGEX
    private val TO_WORK_REGEX get() = TimeRules.TO_WORK_REGEX

    /** [halfOfDay]'s answer for a word that says the half of the day an hour isn't in. */
    internal const val UNFIT_HOUR = -1

    /**
     * The 24-hour hour a bare [hour] (no am/pm) means beside the words of [words] that say which half of the day
     * (meal, bedtime, work/school, wake up), [UNFIT_HOUR] when a word says a half of the day [hour] isn't in,
     * or null with no such word.
     */
    internal fun halfOfDay(words: String, hour: Int): Int? {
        fun counts(word: MatchResult) = !describesNext(words, word.range.last + 1)
        fun fit(hour24: Int?) = hour24 ?: UNFIT_HOUR
        val meal = MEAL_REGEX.findAll(words).firstOrNull { counts(it) && wordBefore(words, it.range.first) != "for" }
        when (meal?.value?.lowercase(Locale.ROOT)) {
            "breakfast" -> return fit(hour.takeIf { it in 5..11 })
            "brunch" -> return fit(when (hour) { in 9..12 -> hour; in 1..2 -> hour + 12; else -> null })
            "lunch" -> return fit(when (hour) { 11, 12 -> hour; in 1..4 -> hour + 12; else -> null })
            "dinner", "supper" -> return fit(if (hour in 1..11) hour + 12 else null)
        }
        if (BEDTIME_REGEX.findAll(words).any { counts(it) } || TO_BED_REGEX.findAll(words).any { counts(it) }) {
            return fit(if (hour in 6..11) hour + 12 else null)
        }
        AFTER_WORK_REGEX.findAll(words).firstOrNull { counts(it) }?.let { after ->
            val latest = if (after.groupValues[1].equals("work", ignoreCase = true)) 11 else 7
            return fit(if (hour in 1..latest) hour + 12 else null)
        }
        if (BEFORE_WORK_REGEX.findAll(words).any { counts(it) }) return fit(hour.takeIf { it in 5..11 })
        // A verb, so the word after it is whom it wakes ("wake the kids"), not a thing it describes.
        if (WAKE_REGEX.containsMatchIn(words)) return fit(hour.takeIf { it in 1..11 })
        if (TO_WORK_REGEX.findAll(words).any { counts(it) }) return fit(hour.takeIf { it in 4..11 })
        return null
    }

    /**
     * Whether the words of [words] that say which half of the day ([hourForWords]) put [hour24], a time read as
     * written, in the other half: "dinner at 7:30" on a 24-hour phone is 07:30, which no dinner is.
     */
    internal fun wordsDisagreeWithWrittenHour(words: String, hour24: Int): Boolean {
        val said = halfOfDay(words, if (hour24 % 12 == 0) 12 else hour24 % 12) ?: return false
        return said != hour24
    }

    /**
     * Whether the phone's region writes the month before the day ("11/5" is November 5 in the US, May 11 in the UK),
     * from its own short date pattern.
     */
    private fun monthBeforeDay(locale: Locale): Boolean {
        val pattern = (DateFormat.getDateInstance(DateFormat.SHORT, locale) as? SimpleDateFormat)?.toPattern() ?: return true
        val month = pattern.indexOfFirst { it == 'M' || it == 'L' }
        val day = pattern.indexOf('d')
        return month < 0 || day < 0 || month < day
    }

    /**
     * [day] of this month, or of the next month that has it once it's past ("on the 31st" in November is December 31).
     * Null when no month has it.
     */
    private fun dayOfMonthOnOrAfter(today: LocalDate, day: Int): LocalDate? {
        if (day !in 1..31) return null
        for (monthsAhead in 0L..12L) {
            val month = today.withDayOfMonth(1).plusMonths(monthsAhead)
            if (day > month.lengthOfMonth()) continue
            val date = month.withDayOfMonth(day)
            if (date >= today) return date
        }
        return null
    }

    /**
     * [day] of [month] (1-12): in [year] when one was given, else the next time that date comes round, today included.
     * Null when the date doesn't exist ("feb 30").
     */
    private fun dateOn(today: LocalDate, month: Int, day: Int, year: Int?): LocalDate? {
        if (month !in 1..12 || day !in 1..31) return null
        // "feb 29" may be a few years ahead.
        for (candidateYear in (year ?: today.year)..(year ?: (today.year + 8))) {
            val date = runCatching { LocalDate.of(candidateYear, month, day) }.getOrNull() ?: continue
            if (year == null && date < today) continue
            return date
        }
        return null
    }

    /**
     * The minutes a [RELATIVE_TIME_REGEX] or [ALARM_DURATION_REGEX] match puts ahead, every part added up ("1 hour 30
     * minutes" is 90), or null when unreadable or more than a year.
     */
    internal fun relativeMinutes(match: MatchResult): Double? {
        val text = match.value.lowercase(Locale.ROOT)
        val parts = RELATIVE_PART_REGEX.findAll(text).toList()
        val minutes = if (parts.isNotEmpty()) {
            val said = parts.sumOf { part ->
                val amount = part.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return null
                amount * minutesPer(part.groupValues[2])
            }
            // "1 hour and a half" is half the last unit more; "1 hour 30" is 30 of the next smaller one, minutes after
            // hours and seconds after minutes. 60 or more of it is a typo, and days have no unit left unsaid.
            val lastUnit = minutesPer(parts.last().groupValues[2])
            val after = text.substring(parts.last().range.last + 1)
            val trailing = RELATIVE_TRAILING_REGEX.find(after)?.groupValues?.get(1)?.toInt()
            when {
                RELATIVE_HALF_REGEX.containsMatchIn(after) -> said + lastUnit / 2.0
                trailing != null -> if (lastUnit > 60 || trailing >= 60) return null else said + trailing * lastUnit / 60.0
                else -> said
            }
        } else {
            val unit = RELATIVE_WORD_UNIT_REGEX.find(text)?.value ?: return null
            val amount = when {
                text.contains("and a half") -> 1.5
                text.contains("half") -> 0.5
                else -> 1.0
            }
            amount * minutesPer(unit)
        }
        return minutes.takeIf { it.isFinite() && it <= 366.0 * MINUTES_PER_DAY }
    }

    /** Whether a time from now is whole days or weeks only, which keep the clock time across a daylight saving change. */
    private fun inDaysOnly(match: MatchResult): Boolean {
        val text = match.value.lowercase(Locale.ROOT)
        val units = RELATIVE_PART_REGEX.findAll(text).map { it.groupValues[2] }.toList()
            .ifEmpty { listOfNotNull(RELATIVE_WORD_UNIT_REGEX.find(text)?.value) }
        return units.isNotEmpty() && units.all { it[0] in "dw" }
    }

    private fun minutesPer(unit: String): Int = when (unit[0]) {
        'w' -> 7 * MINUTES_PER_DAY
        'd' -> MINUTES_PER_DAY
        'h' -> 60
        else -> 1
    }

    /**
     * An alarm's time of day, 24-hour; [bare] when typed with no am/pm or leading zero ("7", "7:30"), and [hasMinutes]
     * when its minutes follow a colon or a dot ("7:30", "6.30"). [words] are where it was in the text.
     */
    internal data class AlarmTime(val hour: Int, val minute: Int, val bare: Boolean, val words: IntRange, val hasMinutes: Boolean)

    internal fun extractTime(text: String): AlarmTime? {
        NOON_OR_MIDNIGHT_REGEX.find(text)?.let {
            return AlarmTime(if (it.groupValues[1].equals("midnight", ignoreCase = true)) 0 else 12, 0, false, it.range, false)
        }
        val match = CLOCK_TIME_REGEX.find(text) ?: return null

        var hour = match.groupValues[1].toIntOrNull() ?: return null
        val minute = match.groupValues[3].toIntOrNull() ?: 0
        val amPm = match.groupValues[4].lowercase(Locale.ROOT)

        if (amPm.isNotEmpty() && hour !in 1..12) return null
        if (amPm == "p" && hour < 12) hour += 12
        if (amPm == "a" && hour == 12) hour = 0

        if (hour !in 0..23 || minute !in 0..59) return null
        return AlarmTime(
            hour, minute, bare = amPm.isEmpty() && hour in 1..12 && !match.groupValues[1].startsWith("0"), match.range,
            hasMinutes = match.groupValues[2].isNotBlank()
        )
    }
}
