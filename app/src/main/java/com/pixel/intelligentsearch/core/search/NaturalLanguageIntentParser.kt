package com.pixel.intelligentsearch.core.search

import com.pixel.intelligentsearch.core.search.WhenPhrases.ALARM_DURATION_REGEX
import com.pixel.intelligentsearch.core.search.WhenPhrases.ALARM_LABEL_LEAD_REGEX
import com.pixel.intelligentsearch.core.search.WhenPhrases.ALARM_PREFIXES
import com.pixel.intelligentsearch.core.search.WhenPhrases.CALENDAR_TRIGGERS
import com.pixel.intelligentsearch.core.search.WhenPhrases.COMPACT_TIME_REGEX
import com.pixel.intelligentsearch.core.search.WhenPhrases.EXPLICIT_ALARM_LABEL_REGEX
import com.pixel.intelligentsearch.core.search.WhenPhrases.LEADING_TO_REGEX
import com.pixel.intelligentsearch.core.search.WhenPhrases.MEETING_PREPOSITION_REGEX
import com.pixel.intelligentsearch.core.search.WhenPhrases.MINUTES_PER_DAY
import com.pixel.intelligentsearch.core.search.WhenPhrases.NamedDay
import com.pixel.intelligentsearch.core.search.WhenPhrases.SPOKEN_CLOCK_REGEX
import com.pixel.intelligentsearch.core.search.WhenPhrases.STRAY_PUNCTUATION
import com.pixel.intelligentsearch.core.search.WhenPhrases.TRAILING_AT_BEFORE_TIME_REGEX
import com.pixel.intelligentsearch.core.search.WhenPhrases.UNFIT_HOUR
import com.pixel.intelligentsearch.core.search.WhenPhrases.UNREAD_ALARM_DURATION_REGEX
import com.pixel.intelligentsearch.core.search.WhenPhrases.WHITESPACE_REGEX
import com.pixel.intelligentsearch.core.search.WhenPhrases.extractTemporalInfo
import com.pixel.intelligentsearch.core.search.WhenPhrases.extractTime
import com.pixel.intelligentsearch.core.search.WhenPhrases.halfOfDay
import com.pixel.intelligentsearch.core.search.WhenPhrases.isPlainTask
import com.pixel.intelligentsearch.core.search.WhenPhrases.readDay
import com.pixel.intelligentsearch.core.search.WhenPhrases.relativeMinutes
import com.pixel.intelligentsearch.core.search.WhenPhrases.spellClockTimes
import com.pixel.intelligentsearch.core.search.WhenPhrases.wordsDisagreeWithWrittenHour
import android.annotation.SuppressLint
import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.MediaStore
import java.time.LocalDate
import java.util.Calendar
import java.util.Locale

/**
 * On-device Natural Language Intent Parser and Date/Time Extractor.
 * Parses conversational commands into direct executable Android system intents:
 * - Calendar Events ("meeting tomorrow at 3pm", "lunch with Sarah on Friday at 12:30", "meeting on dec 5 at 3pm")
 * - Alarms ("set alarm for 7am", "wake me up tomorrow at 6:30", "alarm for 20 minutes")
 * - Timers ("set a timer for 10 minutes", "set timer 15m", "timer 5 minutes 30 seconds")
 * - Reminders ("remind me to call John in 2 hours")
 * - Direct Messaging ("text Sarah: I will be late", "message Dave on WhatsApp saying hi", "text mom hello")
 * - Phone Calls ("call Mom", "dial 555-0199")
 * - Navigation ("directions to Central Park", "navigate to work", "directions home")
 * - Media ("play lo-fi beats", "play Taylor Swift on Spotify", "play jazz on YouTube Music")
 *
 * When an event, reminder or alarm is set for is read by [readDay]'s closed grammar, which lists every date and time
 * expression it reads. Any other word of when ("around 7", "every monday", "a week from today") makes the phrase no
 * action rather than one set for now or a guessed day.
 *
 * THE WHOLE-PHRASE RULE. Enter must never do the wrong thing, so an event, reminder or alarm is made only when every
 * word of the phrase is accounted for. Each word must be one of three things:
 * - the words that ask for it ("remind me to", "set an alarm for", "meeting", "schedule");
 * - a date or time [readDay] and the clock-time reader read;
 * - a plain word of the task ([isPlainTask]).
 * A plain word is letters only: no digits, '@', '#' or currency sign. It is also no word of when: no day, month or
 * weekday name, no "tonight" or "tmrw", no "am" or "night", no time zone. And it is not a misspelling of one
 * ("tomorrrow", "firday", "mornign"). Anything else left over means the reader only partly understood the phrase, so
 * there is no action and the query stays a search: "call mom @ 5" now reads "@" as "at", but "call mom 5", "meeting
 * at 3pm est", "dentist 15.11 at 3pm" and "call mom tomorrrow at 5" give none.
 *
 * A timer works the same way: it is set only when the whole length is read ("an hour and 15 minutes", "1 1/2 hours",
 * "one and a half hours", "an hour thirty"), and an amount or unit left over gives no timer ([parseTimer]).
 *
 * A bare hour (no am/pm, no leading zero) in an event or reminder follows one rule, shared with
 * [ShortActionPhrasing], on 12- and 24-hour phones alike ([bareHour]): 1 to 7 is the afternoon or evening, 12 is noon,
 * and 8 to 11 is the morning on a named day, or the next one still ahead today. On a 24-hour phone a time with minutes
 * and no am/pm ("9:30") is 24-hour notation and is read as written (09:30); a bare hour there still follows the rule.
 * An alarm's bare hour is whichever of its AM and PM comes round first ([ringsOnTheDayNamed]).
 *
 * THE CERTAINTY RULE FOR ENTER. Enter runs an action only when nothing about it was guessed; every reading is either
 * certain or guessed ([ParsedIntent.Alarm.certain], [ParsedIntent.Reminder.certain]). It is certain when the whole
 * phrase is read under the whole-phrase rule, and:
 * - the time says itself: am/pm, a 24-hour hour (13-23, or 0), a leading zero ("07:00"), noon or midnight, a part of
 *   the day ("at 7 in the evening", "tonight at 9"), or minutes on a 24-hour phone ("9:30");
 * - and the day is named ("today", "tomorrow", "friday", "dec 5"), or no day is said at all: a time that says
 *   itself with no day ("remind me to call mom at 5pm") is the next such time, as an alarm's is. A time from now
 *   ("in 10 minutes", "in 2 days") is certain too.
 * A timer read whole is certain. Anything the reader had to decide is guessed: a bare hour read by [bareHour], by a
 * meal or bed word, by a task that says its half of the day ("wake up at 7"), or by an alarm's next AM or PM, the
 * small hours of a night, and a time the reader filled in ("tonight" alone is 8 PM, "remind me tomorrow" now's
 * minute). A guessed action is still shown, its day and time first, so the user can tap it once they see when it is
 * for; Enter only searches, as for any other query.
 */
object NaturalLanguageIntentParser {

    private val CALL_TRIGGERS get() = MsgRules.CALL_TRIGGERS
    private val NAV_TRIGGERS get() = MsgRules.NAV_TRIGGERS
    private val HOME_NAVIGATION_PHRASES get() = MsgRules.HOME_NAVIGATION_PHRASES

    private const val RECIPIENT = "[\\p{L}\\p{N}_\\s'’.+\\-()]"
    private const val MESSENGER_NAMES = "whatsapp\\s+business|whatsapp|telegram|signal"
    private const val MESSAGE_VERBS = "message|text|send message to|send text to|$MESSENGER_NAMES"
    private val MESSAGE_REGEX get() = MsgRules.MESSAGE_REGEX
    private val MESSAGE_WITHOUT_SEPARATOR_REGEX get() = MsgRules.MESSAGE_WITHOUT_SEPARATOR_REGEX
    private val WORD_REGEX get() = MsgRules.WORD_REGEX
    /** The most words a name is tried with when nothing marks where it ends ("text mary ann smith hi"). */
    private const val MAX_RECIPIENT_WORDS = 4
    private val NAME_TOKEN_SPLIT get() = MsgRules.NAME_TOKEN_SPLIT
    private val MARKS_REGEX get() = MsgRules.MARKS_REGEX
    private val NOT_A_NAME get() = MsgRules.NOT_A_NAME

    /** Deferred holder for messaging, calling, and navigation regexes/tables. */
    private object MsgRules {
        val CALL_TRIGGERS = listOf("call ", "dial ", "phone ")
        val NAV_TRIGGERS = listOf("directions to ", "navigate to ", "route to ", "take me to ")
        val HOME_NAVIGATION_PHRASES = setOf("directions home", "navigate home", "take me home", "route home")
        val MESSAGE_REGEX = Regex(
            "^($MESSAGE_VERBS)\\s+($RECIPIENT+?)(?:\\s+(?:on|via)\\s+($MESSENGER_NAMES))?(?:\\s*[:,]\\s*|\\s+(?:that|saying|to)\\s+)(.+)$",
            RegexOption.IGNORE_CASE
        )
        val MESSAGE_WITHOUT_SEPARATOR_REGEX = Regex("^($MESSAGE_VERBS)\\s+(.+)$", RegexOption.IGNORE_CASE)
        val WORD_REGEX = Regex("\\S+")
        val NAME_TOKEN_SPLIT = Regex("[^\\p{L}\\p{N}]+")
        val MARKS_REGEX = Regex("\\p{M}+")
        val INITIAL_REGEX = Regex("\\p{L}\\.?")
        val POSSESSIVE_REGEX = Regex("^([\\p{L}\\p{M}]+)['’]s?$")
        val ON_MESSENGER_PREFIX_REGEX = Regex("^(?:on|via)\\s+($MESSENGER_NAMES)\\b\\s*", RegexOption.IGNORE_CASE)
        val JOINED_NAMES_REGEX = Regex("(?:^|\\s)(?:and|&|or|\\+|n)(?:\\s|$)", RegexOption.IGNORE_CASE)
        val TROUBLESHOOTING = Regex(
            "^(?:(?:not|won'?t|doesn'?t|isn'?t|can'?t|cannot|didn'?t|aren'?t|wasn'?t|stopped|stuck)\\s+" +
                "(?:(?:be|being|get|getting)\\s+)?(?:send(?:s|ing)?|sent|deliver(?:s|ed|ing)?|go(?:es|ing)?\\s+through|" +
                "fail(?:s|ed|ing)?|load(?:s|ed|ing)?|receiv(?:e|es|ed|ing)|show(?:s|ing)?\\s+up)" +
                "(?:\\s+(?:any\\s+|my\\s+|the\\s+|group\\s+)?(?:messages?|texts?|sms|mms|imessages?|pictures?|photos?|pics?|" +
                "images?|videos?|attachments?|links?|gifs?|emojis?|codes?|verification\\s+codes?))?" +
                "(?:\\s+(?:to|on|from|with)\\s+(?:an?\\s+)?(?:android|iphone|ios|samsung|pixel|my\\s+phone|wi-?fi))?\\W*$|" +
                "(?:not|won'?t|doesn'?t|isn'?t|aren'?t|stopped)\\s+work(?:s|ing)?\\W*$|keeps\\s+fail(?:s|ing)?(?!\\p{L}))",
            RegexOption.IGNORE_CASE
        )
        val NOT_A_NAME = setOf(
            "to", "me", "in", "for", "a", "an", "the", "my", "your", "our", "his", "her", "their", "on", "at", "of", "from",
            "with", "and", "or", "about", "this", "that", "these", "is", "it", "its", "how", "what", "when", "where", "why",
            "saying", "all", "every", "everyone", "someone", "somebody", "people", "back", "not", "no", "free", "best",
            "editor", "editors", "board", "boards", "box", "file", "files", "art", "generator", "font", "fonts", "format",
            "message", "messages", "text", "texts", "app", "apps", "web", "desktop", "online", "bubble", "bubbles", "size",
            "style", "styles", "color", "tone", "tones", "template", "templates", "scanner", "converter", "translator",
            "speech", "voice", "video", "chat", "chats", "group", "groups", "backup", "status", "business", "settings",
            "sticker", "stickers", "emoji", "symbol", "symbols", "number", "numbers", "recovery", "deleted", "delete",
            "forwarding", "notification", "notifications", "alert", "alerts", "blocker", "spam", "download", "update",
            "channel", "channels", "bot", "bots", "strength", "booster", "bars"
        )
    }

    internal data class ParsedRecipientQuery(
        val wholeTokens: List<String>,
        val initials: List<String>,
        val valid: Boolean
    )

    internal fun parseRecipientQuery(typed: String): ParsedRecipientQuery {
        val trimmed = typed.trim()
        if (trimmed.isEmpty()) return ParsedRecipientQuery(emptyList(), emptyList(), valid = false)
        val wholeTokens = ArrayList<String>(4)
        val initials = ArrayList<String>(2)
        for (word in trimmed.split(WHITESPACE_REGEX)) {
            val tokens = nameTokens(word)
            if (tokens.isEmpty()) return ParsedRecipientQuery(emptyList(), emptyList(), valid = false)
            if (INITIAL_REGEX.matches(word)) {
                initials += tokens.single()
            } else {
                wholeTokens.addAll(tokens)
            }
        }
        return ParsedRecipientQuery(wholeTokens, initials, valid = wholeTokens.isNotEmpty())
    }

    /**
     * Pre-parsed overload that matches [parsed] against pre-tokenized [contactNameWords] without repeating
     * Unicode NFD normalization or regex splitting across every candidate contact.
     */
    internal fun namesContact(parsed: ParsedRecipientQuery, contactNameWords: List<String>): Boolean {
        if (!parsed.valid || contactNameWords.isEmpty()) return false
        val left = contactNameWords.toMutableList()
        for (token in parsed.wholeTokens) {
            if (!left.remove(token) && token !in contactNameWords) return false
        }
        if (left.size == contactNameWords.size) return false
        return parsed.initials.all { initial -> left.firstOrNull { it.startsWith(initial) }?.let(left::remove) == true }
    }

    /**
     * Whether [typed] names the contact called [contactName]: every typed word is a whole word of the name, accents
     * aside ("tom" and "tom baker" are Tom Baker, "jose" is José), or a lone letter that starts another of its words
     * ("sarah c" is Sarah Connor, not Sarah Lee). At least one word must be whole. The contacts search matches the
     * start of any name, so "to" finds Tom and "art" Arthur; a message only goes to someone named outright.
     */
    internal fun namesContact(typed: String, contactName: String): Boolean {
        val parsed = parseRecipientQuery(typed)
        if (!parsed.valid) return false
        return namesContact(parsed, nameTokens(contactName))
    }

    private val INITIAL_REGEX get() = MsgRules.INITIAL_REGEX
    private val POSSESSIVE_REGEX get() = MsgRules.POSSESSIVE_REGEX

    // Letters with no accent to take off ("ø", "ß") are written as people type them without the key, as the search
    // does, so "bjorn" names Bjørn and "strasse" Straße.
    private fun nameTokens(text: String): List<String> =
        java.text.Normalizer.normalize(QueryNormalizer.foldLetters(text), java.text.Normalizer.Form.NFD)
            .replace(MARKS_REGEX, "").lowercase(Locale.ROOT).split(NAME_TOKEN_SPLIT).filter { it.isNotEmpty() }

    private const val MAX_QUERY_LENGTH = 256

    /** Messaging app targeted by [ParsedIntent.DirectMessage]. */
    enum class Messenger(val displayName: String, val packageName: String?) {
        SMS("SMS", null),
        WHATSAPP("WhatsApp", "com.whatsapp"),
        WHATSAPP_BUSINESS("WhatsApp Business", "com.whatsapp.w4b"),
        TELEGRAM("Telegram", "org.telegram.messenger"),
        SIGNAL("Signal", "org.thoughtcrime.securesms")
    }

    /** Checks whether a given package is installed on [context], never throwing. */
    fun packageChecker(context: Context): (String) -> Boolean = { packageName ->
        runCatching {
            val pm = context.packageManager
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(packageName, android.content.pm.PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(packageName, 0)
            }
        }.isSuccess
    }

    @androidx.compose.runtime.Immutable
    sealed class ParsedIntent {
        /** [certain]: the day and time were said, not guessed (THE CERTAINTY RULE FOR ENTER). */
        data class CalendarEvent(
            val title: String,
            val startMillis: Long,
            val endMillis: Long,
            val intent: Intent,
            val certain: Boolean = false
        ) : ParsedIntent()

        /**
         * [ringsAtMillis] is the next time [hour]:[minute] comes round, when the clock rings. [certain]: the time was
         * said, not guessed, so Enter may set it (THE CERTAINTY RULE FOR ENTER).
         */
        data class Alarm(
            val hour: Int,
            val minute: Int,
            val message: String,
            val intent: Intent,
            val ringsAtMillis: Long = 0L,
            val certain: Boolean = false
        ) : ParsedIntent()

        data class Timer(
            val durationSeconds: Int,
            val label: String,
            val intent: Intent
        ) : ParsedIntent()

        /** [certain]: the day and time were said, not guessed, so Enter may set it (THE CERTAINTY RULE FOR ENTER). */
        data class Reminder(
            val task: String,
            val triggerMillis: Long,
            val intent: Intent,
            val certain: Boolean = false
        ) : ParsedIntent()

        /** [fallbackIntent] opens when [intent]'s messenger app isn't installed. */
        data class DirectMessage(
            val recipientName: String,
            val body: String,
            val isWhatsApp: Boolean,
            val intent: Intent,
            val fallbackIntent: Intent? = null,
            val messenger: Messenger = if (isWhatsApp) Messenger.WHATSAPP else Messenger.SMS
        ) : ParsedIntent()

        data class PhoneCall(
            val contactNameOrNumber: String,
            val intent: Intent,
            val resolvedPhoneNumber: String? = null
        ) : ParsedIntent()

        /** [fallbackIntent] opens when [intent]'s app (Google Maps) isn't installed. */
        data class Navigation(
            val destination: String,
            val intent: Intent,
            val fallbackIntent: Intent? = null
        ) : ParsedIntent()

        /**
         * Plays [query] from a search in a media app: [appName]'s when one was named ([intent] is then sent to that
         * app, and [fallbackIntent], to any player, when it isn't installed), else whichever player answers.
         */
        data class MediaPlay(
            val query: String,
            val appName: String?,
            val intent: Intent,
            val fallbackIntent: Intent? = null
        ) : ParsedIntent()
    }

    private val MEDIA_APPS get() = MediaRules.MEDIA_APPS
    private val PLAY_ON_APP_REGEX get() = MediaRules.PLAY_ON_APP_REGEX
    private val NOT_MEDIA_FIRST_WORDS get() = MediaRules.NOT_MEDIA_FIRST_WORDS

    private object MediaRules {
        val MEDIA_APPS = mapOf(
            "spotify" to ("Spotify" to "com.spotify.music"),
            "youtube music" to ("YouTube Music" to "com.google.android.apps.youtube.music"),
            "yt music" to ("YouTube Music" to "com.google.android.apps.youtube.music")
        )
        val PLAY_ON_APP_REGEX = Regex(
            "^play (.+?) (?:on|in|with|using|via) (spotify|youtube music|yt music|youtube)$",
            RegexOption.IGNORE_CASE
        )
        val NOT_MEDIA_FIRST_WORDS = setOf(
            "store", "games", "game", "console", "books", "movies", "services", "protect", "points", "pass", "billing"
        )
    }

    /**
     * [contactLookup] resolves a name in "call ..." and "text ..." to a contact; without it only numbers resolve.
     * [locale]'s region says whether "11/5" is November 5 or May 11, and which day a week starts on. [is24Hour] is the
     * phone's clock setting: on a 24-hour phone "9:30" is 09:30, as written.
     */
    fun parse(
        rawQuery: String,
        currentTimeMs: Long = System.currentTimeMillis(),
        contactLookup: ((String) -> com.pixel.intelligentsearch.core.data.ContactItem?)? = null,
        locale: Locale = Locale.getDefault(),
        is24Hour: Boolean = false,
        isPackageInstalled: ((String) -> Boolean)? = null
    ): ParsedIntent? {
        val query = rawQuery.trim()
        if (query.isEmpty() || query.length > MAX_QUERY_LENGTH) return null
        // Every natural-language command requires at least one whitespace separator.
        if (!query.any(Char::isWhitespace)) return null
        val lower = query.lowercase(Locale.ROOT)

        return when (lower[0]) {
            's' -> parseTimer(lower)
                ?: parseAlarm(lower, query, currentTimeMs, locale, is24Hour)
                ?: parseCalendar(lower, query, currentTimeMs, locale, is24Hour)
                ?: parseDirectMessage(lower, query, contactLookup, isPackageInstalled)
            't' -> parseTimer(lower)
                ?: parseDirectMessage(lower, query, contactLookup, isPackageInstalled)
                ?: parseNavigation(lower, query)
            'a' -> parseAlarm(lower, query, currentTimeMs, locale, is24Hour)
                ?: parseCalendar(lower, query, currentTimeMs, locale, is24Hour)
            'w' -> parseAlarm(lower, query, currentTimeMs, locale, is24Hour)
                ?: parseDirectMessage(lower, query, contactLookup, isPackageInstalled)
            'r' -> parseReminder(lower, query, currentTimeMs, locale, is24Hour)
                ?: parseNavigation(lower, query)
            'm' -> parseCalendar(lower, query, currentTimeMs, locale, is24Hour)
                ?: parseDirectMessage(lower, query, contactLookup, isPackageInstalled)
            'n' -> parseCalendar(lower, query, currentTimeMs, locale, is24Hour)
                ?: parseNavigation(lower, query)
            'c' -> parsePhoneCall(lower, query, contactLookup)
            'd' -> parsePhoneCall(lower, query, contactLookup)
                ?: parseNavigation(lower, query)
            'p' -> parsePhoneCall(lower, query, contactLookup)
                ?: parseMediaPlay(lower, query)
            else -> null
        }
    }

    // ---------------------------------------------------------------------------------------------
    // TIMER PARSER
    // ---------------------------------------------------------------------------------------------

    /**
     * A timer, under the whole-phrase rule: its length is read whole or not at all. The length is one run of parts
     * ([TIMER_PART_REGEX]), each unit once, joined by nothing, a comma or "and" ("1h30m", "an hour and 15 minutes", "1
     * 1/2 hours"), then "and a half" ("an hour and a half") or a bare number at the end in the next smaller unit ("2
     * hours 30"). The words around it may name what it's for ("timer 3 minutes for eggs", "timer for pasta 10 minutes",
     * "timer for 2 eggs 5 minutes"), but none may be part of a length the reader didn't read: a unit or "half" left
     * over ("twenty minutes", "5 minutes ... 3 minutes"), or a number that counts nothing ("3 to 4 minutes", "45
     * minutes then 10", "1½ minutes") gives no timer rather than one of the wrong length. With no part, the whole of
     * what follows "timer" may be a number of minutes ("timer 15") or a clock form ("timer 1:30", "timer 1:05:00").
     *
     * Amounts in words are read as their digits first ([spellNumbers]): "one and a half hours" is 1.5 hours, "an hour
     * thirty" 1 h 30 min and "ninety seconds" 90 s. "One and a half hours" was half an hour, "a half hours" read on its
     * own with "one and" left as words of what the timer is for. Number words it can't read ("a hundred minutes", "a
     * couple of minutes") are left-over amounts, never words of what the timer is for, so they give no timer.
     */
    private fun parseTimer(lower: String): ParsedIntent.Timer? = NaturalLanguageTimerParser.parseTimer(lower)

    // ---------------------------------------------------------------------------------------------
    // ALARM PARSER
    // ---------------------------------------------------------------------------------------------

    private data class AlarmSchedule(val certain: Boolean, val rawLabel: String)

    private fun cleanAlarmLabel(raw: String): String {
        val collapsed = raw.replace(WHITESPACE_REGEX, " ").trim(*STRAY_PUNCTUATION)
        if (collapsed.isEmpty()) return ""
        return collapsed.replace(ALARM_LABEL_LEAD_REGEX, "").trim(*STRAY_PUNCTUATION)
    }

    private fun parseAlarm(lower: String, original: String, currentTimeMs: Long, locale: Locale, is24Hour: Boolean): ParsedIntent.Alarm? {
        val matchedPrefix = ALARM_PREFIXES.firstOrNull { lower.startsWith(it) } ?: return null
        val fullRemainder = spellClockTimes(original.substring(matchedPrefix.length).trim())
        if (SPOKEN_CLOCK_REGEX.containsMatchIn(fullRemainder)) return null

        // An explicit label clause at the end ("set alarm for 7:30am called Morning Meds") carries the user's
        // literal label, so words like "Morning" inside it aren't mistaken for stray schedule words.
        val explicitLabelMatch = EXPLICIT_ALARM_LABEL_REGEX.find(fullRemainder)
        val explicitLabel = explicitLabelMatch?.groupValues?.get(1)?.trim(*STRAY_PUNCTUATION)?.takeIf { it.isNotEmpty() }
        val remainder = if (explicitLabel != null) {
            fullRemainder.substring(0, explicitLabelMatch.range.first).trim()
        } else {
            fullRemainder
        }

        // "alarm in 10 minutes" and "alarm for 10 minutes" are a time from now, not 10 o'clock. An alarm is only an
        // hour and minute, so a day or more ahead ("alarm 2 days") can't be set, and "alarm 5 seconds" is not 5 o'clock.
        val relative = ALARM_DURATION_REGEX.find(remainder)
        val now = Calendar.getInstance().apply { timeInMillis = currentTimeMs }
        val rings = (now.clone() as Calendar).apply { set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
        val certain: Boolean
        val rawLabel: String
        if (relative != null) {
            // The whole-phrase rule, as for a clock time: "alarm in 20 minutes tomorrow" is no alarm.
            rawLabel = remainder.removeRange(relative.range)
            if (!isPlainTask(rawLabel)) return null
            val minutes = relativeMinutes(relative) ?: return null
            // Under a minute from now is the current minute, which the clock would set for tomorrow.
            if (minutes >= MINUTES_PER_DAY || Math.round(minutes) < 1) return null
            rings.add(Calendar.MINUTE, Math.round(minutes).toInt())
            certain = true
        } else {
            if (UNREAD_ALARM_DURATION_REGEX.containsMatchIn(remainder)) return null
            // The words that say which half of the day are the whole phrase's: "wake me up at 6" is the morning.
            val schedulePhrase = if (explicitLabel != null) {
                spellClockTimes(lower.substring(0, (matchedPrefix.length + remainder.length).coerceAtMost(lower.length)))
            } else {
                spellClockTimes(lower)
            }
            val schedule = ringsOnTheDayNamed(remainder, schedulePhrase, now, rings, locale, is24Hour) ?: return null
            certain = schedule.certain
            rawLabel = schedule.rawLabel
        }
        val hour = rings.get(Calendar.HOUR_OF_DAY)
        val minute = rings.get(Calendar.MINUTE)
        val label = explicitLabel ?: cleanAlarmLabel(rawLabel)

        val formattedTime = String.format(Locale.US, "%02d:%02d", hour, minute)
        return ParsedIntent.Alarm(
            hour = hour,
            minute = minute,
            message = label.ifBlank { "Alarm for $formattedTime" },
            intent = alarmIntent(hour, minute, label),
            ringsAtMillis = rings.timeInMillis,
            certain = certain
        )
    }

    /**
     * Sets [rings] to the next time the clock time in [words] comes round after [now] on the day [words] name, if any,
     * and says whether that time is certain (THE CERTAINTY RULE FOR ENTER); null when there is no alarm. The clock's
     * alarm is only a time of day (it rings the next time that comes round), so "wake me up at 7 tomorrow" said at 9 PM
     * is an alarm, but said at 6:40 AM it would ring in 20 minutes, and "alarm monday at 6" said on a Friday would ring
     * on Saturday: those are no alarm. Null too when [words] have no clock time, or when-words the reader can't read
     * ([readDay]).
     *
     * One hour rule for alarms, the short phrasing's too: am/pm, a 24-hour hour, a leading zero and, on a 24-hour
     * phone, minutes ("7:30") are as written, and certain. A bare hour goes by the first rule that says which half of
     * the day it is: "tonight" or a part of the day ("alarm at 7 in the evening" is 7 PM, certain; "alarm for 1
     * tonight" the small hours after midnight, guessed), then words of [phrase] that say so ([hourForWords]: "wake me
     * up at 6" is 6 AM, "alarm at 6 to start dinner" 6 PM, guessed), else whichever of its AM and PM rings first on the
     * day named, or at all ("alarm for 3" said at 10 AM is 3 PM, guessed). It was the hour as written, so "set an alarm
     * for 3 to pick up the kids from school" rang at 3 AM, and the short "at 3" on the same phone said 3 PM.
     */
    private fun ringsOnTheDayNamed(
        words: String, phrase: String, now: Calendar, rings: Calendar, locale: Locale, is24Hour: Boolean
    ): AlarmSchedule? {
        // "730am" is 7:30 AM, as in extractTemporalInfo.
        val expanded = words.replace(COMPACT_TIME_REGEX) { "${it.groupValues[1]}:${it.groupValues[2]}" }
        val day = readDay(expanded, now, locale) ?: return null
        val time = extractTime(day.text) ?: return null
        // The whole-phrase rule: once the day and time (and any "at" immediately preceding the time) are out,
        // only plain words may be left ("alarm 7am for work"), never another number or a word of when
        // ("alarm 6:45 pm est", "alarm 7 30 45"). Keep "at" when it sits inside a real label ("meeting at office").
        val beforeTime = day.text.substring(0, time.words.first).replace(TRAILING_AT_BEFORE_TIME_REGEX, " ")
        val afterTime = day.text.substring(time.words.last + 1)
        val rawLabel = "$beforeTime $afterTime"
        if (!isPlainTask(rawLabel)) return null
        val typed = time.hour
        val night = day.namedDay == NamedDay.TONIGHT || day.period == "night"
        var smallHours = false
        var certain = true
        val hours: List<Int> = when {
            !time.bare -> listOf(typed)
            // "9:30" on a 24-hour phone is 24-hour notation, unless the words say the other half ("alarm 7:30 for dinner").
            is24Hour && time.hasMinutes -> if (wordsDisagreeWithWrittenHour(phrase, typed)) return null else listOf(typed)
            night -> listOf(when (typed) {
                in 6..11 -> typed + 12
                5 -> return null
                else -> { smallHours = true; certain = false; typed % 12 }
            })
            // "12:30 in the morning" is half past midnight.
            day.period == "morning" -> listOf(typed % 12)
            day.period != null -> listOf(if (typed != 12) typed + 12 else typed)
            else -> {
                certain = false
                val half = halfOfDay(phrase, typed)
                if (half == UNFIT_HOUR) return null
                half?.let { listOf(it) } ?: listOf(typed % 12, typed % 12 + 12)
            }
        }
        val today = LocalDate.of(now.get(Calendar.YEAR), now.get(Calendar.MONTH) + 1, now.get(Calendar.DAY_OF_MONTH))
        // "This morning", like "today", names today.
        val named = when {
            day.date != null -> if (smallHours) day.date.plusDays(1) else day.date
            day.period != null && !day.periodWithIn -> if (smallHours) today.plusDays(1) else today
            else -> null
        }
        val first = hours.map { hour ->
            (rings.clone() as Calendar).apply {
                set(Calendar.HOUR_OF_DAY, hour)
                set(Calendar.MINUTE, time.minute)
                if (!after(now)) add(Calendar.DAY_OF_YEAR, 1)
            }
        }.filter { ring ->
            named == null || named == LocalDate.of(ring.get(Calendar.YEAR), ring.get(Calendar.MONTH) + 1, ring.get(Calendar.DAY_OF_MONTH))
        }.minByOrNull { it.timeInMillis } ?: return null
        rings.timeInMillis = first.timeInMillis
        return AlarmSchedule(certain = certain, rawLabel = rawLabel)
    }

    // ---------------------------------------------------------------------------------------------
    // REMINDER PARSER
    // ---------------------------------------------------------------------------------------------

    private fun parseReminder(lower: String, original: String, currentTimeMs: Long, locale: Locale, is24Hour: Boolean): ParsedIntent.Reminder? {
        if (!lower.startsWith("remind me to ") && !lower.startsWith("reminder to ") && !lower.startsWith("remind me ")) return null

        val prefixLen = if (lower.startsWith("remind me to ")) 13 else if (lower.startsWith("reminder to ")) 12 else 10
        val rawTask = original.substring(prefixLen).trim()

        val temporalResult = extractTemporalInfo(rawTask, currentTimeMs, locale, is24Hour) ?: return null
        // "remind me tomorrow at 9" names no task; its time words aren't one. "Remind me on friday to call mom" puts its
        // "to" after the time, which is no part of the task either.
        val cleanTask = temporalResult.cleanText.replace(LEADING_TO_REGEX, "").ifBlank { "Reminder" }
        val triggerTime = temporalResult.timestampMs

        return ParsedIntent.Reminder(
            task = cleanTask,
            triggerMillis = triggerTime,
            intent = reminderIntent(cleanTask, triggerTime),
            certain = temporalResult.certain
        )
    }

    // ---------------------------------------------------------------------------------------------
    // CALENDAR PARSER
    // ---------------------------------------------------------------------------------------------

    private fun parseCalendar(lower: String, original: String, currentTimeMs: Long, locale: Locale, is24Hour: Boolean): ParsedIntent.CalendarEvent? {
        val matchedTrigger = CALENDAR_TRIGGERS.firstOrNull { lower.startsWith(it) } ?: return null

        val rawBody = original.substring(matchedTrigger.length).trim()
        val temporalResult = extractTemporalInfo(rawBody, currentTimeMs, locale, is24Hour) ?: return null

        // "meeting tomorrow at 3pm" names no event beyond the meeting itself; its time words aren't a title.
        val isMeeting = "meeting" in matchedTrigger
        val text = temporalResult.cleanText
        val cleanTitle = when {
            text.isBlank() -> if (isMeeting) "Meeting" else "Event"
            isMeeting && MEETING_PREPOSITION_REGEX.containsMatchIn(text) -> "Meeting $text"
            else -> text
        }
        val startMs = temporalResult.timestampMs
        // A range ("2-3pm") ends when it says; anything else is an hour long.
        val endMs = temporalResult.endMs ?: (startMs + 60 * 60 * 1000)

        val intent = Intent(Intent.ACTION_INSERT).apply {
            data = CalendarContract.Events.CONTENT_URI
            putExtra(CalendarContract.Events.TITLE, cleanTitle)
            putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, startMs)
            putExtra(CalendarContract.EXTRA_EVENT_END_TIME, endMs)
        }

        return ParsedIntent.CalendarEvent(
            title = cleanTitle,
            startMillis = startMs,
            endMillis = endMs,
            intent = intent,
            certain = temporalResult.certain
        )
    }

    // ---------------------------------------------------------------------------------------------
    // DIRECT MESSAGING & CALL PARSERS
    // ---------------------------------------------------------------------------------------------

    private fun parseDirectMessage(
        lower: String,
        original: String,
        contactLookup: ((String) -> com.pixel.intelligentsearch.core.data.ContactItem?)?,
        isPackageInstalled: ((String) -> Boolean)? = null
    ): ParsedIntent.DirectMessage? {
        if (!lower.startsWith("message") && !lower.startsWith("text") &&
            !(lower.length > 4 && lower.startsWith("send") && lower[4].isWhitespace()) &&
            !lower.startsWith("whatsapp") &&
            !lower.startsWith("telegram") &&
            !lower.startsWith("signal")
        ) {
            return null
        }
        // "text Sarah: hi", "message Dave saying ok": the words mark where the name ends. When that name finds no one
        // but a shorter one does ("text mom hello to everyone"), or nothing marks it ("text mom hello"), the name is
        // the most words that find a contact or make a number.
        val separated = MESSAGE_REGEX.find(original)
        val separatedTo = separated?.let { resolveRecipient(it.groupValues[2].trim(), contactLookup) }
        val verb: String
        val typedName: String
        val body: String
        val recipient: Recipient?
        val clauseMessenger: Messenger?
        val split = if (separated == null || separatedTo == null) splitAtRecipient(original, contactLookup) else null
        if (split != null) {
            verb = split.verb
            typedName = split.name
            recipient = split.recipient
            body = split.body
            clauseMessenger = split.messenger
        } else {
            separated ?: return null
            // "text editor, free" and "message saying sorry to her" name no one: no contact answers and the words are
            // a search's. A name no contact answers is still taken when it could be one ("text Sarah: running late").
            if (separatedTo == null && startsAsSearch(separated.groupValues[2])) return null
            // "text mom and dad that i landed" names two people, which one message to one number can't reach.
            if (separatedTo == null && JOINED_NAMES_REGEX.containsMatchIn(separated.groupValues[2])) return null
            // "text dad's work number to mom" names someone by whose they are, which no contact answers.
            if (separatedTo == null && separated.groupValues[2].split(WHITESPACE_REGEX).any { POSSESSIVE_REGEX.matches(it) }) return null
            verb = separated.groupValues[1]
            typedName = separated.groupValues[2].trim()
            recipient = separatedTo
            clauseMessenger = parseMessenger(separated.groupValues[3])
            body = separated.groupValues[4].trim()
        }
        val verbMessenger = parseMessenger(verb)
        // Searches start with messenger app names too ("whatsapp, backup chats", "signal strength", "telegram bot");
        // as a verb it needs someone resolved to message.
        if (verbMessenger != null && recipient == null) return null
        val requestedMessenger = clauseMessenger ?: verbMessenger ?: Messenger.SMS

        // Resolved the same way calls are, so the composer opens addressed to them.
        val number = recipient?.number

        val sms = Intent(Intent.ACTION_SENDTO).apply {
            data = parseUriOrNull("smsto:" + (number?.let { Uri.encode(it) } ?: ""))
            putExtra("sms_body", body)
        }
        val resolved = resolveMessengerTarget(requestedMessenger, isPackageInstalled)
        val effectiveMessenger = resolved?.first ?: Messenger.SMS
        val intent = if (resolved != null) {
            buildMessengerIntent(resolved.first, resolved.second, number, body)
        } else {
            sms
        }
        val isWhatsApp = effectiveMessenger == Messenger.WHATSAPP || effectiveMessenger == Messenger.WHATSAPP_BUSINESS

        return ParsedIntent.DirectMessage(
            // The contact's own name, as "call" shows it, rather than however it was typed.
            recipientName = recipient?.name ?: typedName,
            body = body,
            isWhatsApp = isWhatsApp,
            intent = intent,
            // Without the messenger app installed, the message still goes as a text.
            fallbackIntent = sms.takeIf { resolved != null },
            messenger = effectiveMessenger
        )
    }

    private fun parseMessenger(raw: String): Messenger? {
        if (raw.isBlank()) return null
        return when (raw.trim().lowercase(Locale.ROOT).replace(WHITESPACE_REGEX, " ")) {
            "whatsapp" -> Messenger.WHATSAPP
            "whatsapp business" -> Messenger.WHATSAPP_BUSINESS
            "telegram" -> Messenger.TELEGRAM
            "signal" -> Messenger.SIGNAL
            else -> null
        }
    }

    /**
     * Resolves the target messenger and package name. When [isPackageInstalled] is provided, picks the first
     * installed variant (e.g., WhatsApp Business when WhatsApp is absent, or Telegram Web when Play Telegram is absent)
     * and returns null to fall back cleanly to SMS if no matching messenger app is installed.
     */
    private fun resolveMessengerTarget(
        requested: Messenger,
        isPackageInstalled: ((String) -> Boolean)?
    ): Pair<Messenger, String>? {
        val candidates = when (requested) {
            Messenger.SMS -> return null
            Messenger.WHATSAPP -> listOf(
                Messenger.WHATSAPP to "com.whatsapp",
                Messenger.WHATSAPP_BUSINESS to "com.whatsapp.w4b"
            )
            Messenger.WHATSAPP_BUSINESS -> listOf(
                Messenger.WHATSAPP_BUSINESS to "com.whatsapp.w4b",
                Messenger.WHATSAPP to "com.whatsapp"
            )
            Messenger.TELEGRAM -> listOf(
                Messenger.TELEGRAM to "org.telegram.messenger",
                Messenger.TELEGRAM to "org.telegram.messenger.web"
            )
            Messenger.SIGNAL -> listOf(
                Messenger.SIGNAL to "org.thoughtcrime.securesms"
            )
        }
        return if (isPackageInstalled == null) {
            candidates.first()
        } else {
            candidates.firstOrNull { (_, pkg) -> isPackageInstalled(pkg) }
        }
    }

    private fun buildMessengerIntent(
        messenger: Messenger,
        packageName: String,
        number: String?,
        body: String
    ): Intent {
        val e164Digits = number?.takeIf { it.startsWith("+") }?.filter { it.isDigit() }?.takeIf { it.isNotEmpty() }
        return when (messenger) {
            Messenger.WHATSAPP, Messenger.WHATSAPP_BUSINESS -> {
                // WhatsApp needs the full international number; without a country code it rejects the link, so
                // only address the chat when the stored number has one and otherwise let the user pick.
                val phoneParam = e164Digits?.let { "phone=$it&" } ?: ""
                Intent(Intent.ACTION_VIEW).apply {
                    data = parseUriOrNull("https://api.whatsapp.com/send?${phoneParam}text=${java.net.URLEncoder.encode(body, "UTF-8")}")
                    setPackage(packageName)
                }
            }
            Messenger.TELEGRAM -> {
                if (e164Digits != null) {
                    Intent(Intent.ACTION_VIEW).apply {
                        data = parseUriOrNull("https://t.me/+$e164Digits?text=${java.net.URLEncoder.encode(body, "UTF-8")}")
                        putExtra(Intent.EXTRA_TEXT, body)
                        setPackage(packageName)
                    }
                } else {
                    Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, body)
                        setPackage(packageName)
                    }
                }
            }
            Messenger.SIGNAL -> {
                if (e164Digits != null) {
                    Intent(Intent.ACTION_VIEW).apply {
                        data = parseUriOrNull("https://signal.me/#p/+$e164Digits")
                        putExtra(Intent.EXTRA_TEXT, body)
                        setPackage(packageName)
                    }
                } else {
                    Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, body)
                        setPackage(packageName)
                    }
                }
            }
            Messenger.SMS -> Intent(Intent.ACTION_SENDTO).apply {
                data = parseUriOrNull("smsto:" + (number?.let { Uri.encode(it) } ?: ""))
                putExtra("sms_body", body)
            }
        }
    }

    @SuppressLint("UseKtx") // Plain JVM unit tests stub Uri.parse to null, where String.toUri() throws NPE.
    private fun parseUriOrNull(value: String): Uri? = Uri.parse(value)

    /** Who a message goes to: the name to show and the number to send to. */
    private data class Recipient(val name: String, val number: String)

    /** A message with nothing marking where the name ends, split where the name finds someone. */
    private data class SplitMessage(
        val verb: String,
        val name: String,
        val recipient: Recipient,
        val body: String,
        val messenger: Messenger? = null
    )

    private val ON_MESSENGER_PREFIX_REGEX get() = MsgRules.ON_MESSENGER_PREFIX_REGEX
    private val JOINED_NAMES_REGEX get() = MsgRules.JOINED_NAMES_REGEX

    /** Whether [name], as typed where a recipient would be, starts with one of the [NOT_A_NAME] words. */
    private fun startsAsSearch(name: String): Boolean =
        WORD_REGEX.find(name)?.value?.lowercase(Locale.ROOT)?.trim(',', ':', '.') in NOT_A_NAME

    /**
     * "text mom hello" read as "mom" and "hello": the most leading words (up to [MAX_RECIPIENT_WORDS], leaving at least
     * one for the message) that name a contact outright or make a number. Null when none do, or when the words start
     * as a search does ([NOT_A_NAME]), so "text to speech app" is never taken for a message, whoever is in contacts.
     */
    private fun splitAtRecipient(
        original: String,
        contactLookup: ((String) -> com.pixel.intelligentsearch.core.data.ContactItem?)?
    ): SplitMessage? {
        val match = MESSAGE_WITHOUT_SEPARATOR_REGEX.find(original) ?: return null
        val rest = match.groupValues[2]
        if (startsAsSearch(rest)) return null
        val words = WORD_REGEX.findAll(rest).toList()
        for (count in minOf(words.size - 1, MAX_RECIPIENT_WORDS) downTo 1) {
            val name = rest.substring(0, words[count - 1].range.last + 1).trim()
            val recipient = resolveRecipient(name, contactLookup) ?: continue
            // "text will not send", "message mark won't go through": a search for help with messages, whoever is in
            // contacts. "Text mom: not coming" still goes, its colon marking the message.
            var body = rest.substring(words[count].range.first).trim()
            val messengerPrefix = ON_MESSENGER_PREFIX_REGEX.find(body)
            val messenger = messengerPrefix?.let { parseMessenger(it.groupValues[1]) }
            if (messengerPrefix != null) {
                body = body.substring(messengerPrefix.range.last + 1).trim()
                if (body.isEmpty()) continue
            }
            if (TROUBLESHOOTING.containsMatchIn(body.replace('’', '\''))) return null
            // "text mom and dad that i landed", "text mom & dad hi": more people than the one found. It was a message to
            // Mom alone, with "and dad that i landed" as its words.
            if (JOINED_NAMES_REGEX.find(" $body")?.range?.first == 0) return null
            // "text will smith's wife happy birthday": the name runs on into whose someone is, so the message is for
            // someone else, not Will Smith with "smith's wife ..." as its words.
            val owner = POSSESSIVE_REGEX.matchEntire(words[count].value)?.groupValues?.get(1)
            if (owner != null && nameTokens(owner).all { it in nameTokens(recipient.name) }) return null
            return SplitMessage(match.groupValues[1], name, recipient, body, messenger)
        }
        return null
    }

    /**
     * What, right after a name, makes "text <name> ..." a question about messages not working ("text will not send",
     * "message mark not delivered", "text grace keeps failing"): a not-word or a stuck-word, then a word about sending
     * with nothing after it but what a phone sends ("not sending pictures", "won't receive texts from iphone"), or "not
     * working" with nothing after it. A message that only starts with one ("text mom can't make it", "text sarah stuck
     * in traffic", "text boss not working today", "text mom didn't receive the package") still goes.
     */
    private val TROUBLESHOOTING get() = MsgRules.TROUBLESHOOTING

    /** [target] as someone to message: a number if it is one, else a matching contact with a number. */
    private fun resolveRecipient(
        target: String,
        contactLookup: ((String) -> com.pixel.intelligentsearch.core.data.ContactItem?)?
    ): Recipient? {
        if (target.isEmpty()) return null
        if (target.all { it.isDigit() || it in "+- ()" }) {
            val number = target.filter { it.isDigit() || it == '+' }.takeIf { it.count(Char::isDigit) >= 3 } ?: return null
            return Recipient(target, number)
        }
        val contact = contactLookup?.invoke(target)
            ?.takeIf { it.phoneNumber.isNotBlank() && namesContact(target, it.name) } ?: return null
        // The number chats go to (the default, else a mobile), as the contact row's chat buttons use, not the first saved.
        val number = contact.chatNumber.ifBlank { contact.phoneNumber }.filter { it.isDigit() || it == '+' }
            .takeIf { it.isNotEmpty() } ?: return null
        return Recipient(contact.name.ifBlank { target }, number)
    }

    private fun parsePhoneCall(
        lower: String,
        original: String,
        contactLookup: ((String) -> com.pixel.intelligentsearch.core.data.ContactItem?)?
    ): ParsedIntent.PhoneCall? {
        val matchedTrigger = CALL_TRIGGERS.firstOrNull { lower.startsWith(it) } ?: return null
        val target = original.substring(matchedTrigger.length).trim()
        if (target.isEmpty()) return null

        val isNumeric = target.all { it.isDigit() || it in "+- ()" }
        val cleanNumber = if (isNumeric) {
            target.filter { it.isDigit() || it == '+' }.takeIf { it.count(Char::isDigit) >= 3 }
        } else null

        // Only someone the words name outright, as for a message: the contacts search finds Will Smith for "will's mom"
        // too, who isn't the one to call.
        val matchedContact = if (cleanNumber == null) {
            contactLookup?.invoke(target)?.takeIf { it.phoneNumber.isNotBlank() && namesContact(target, it.name) }
        } else null

        if (cleanNumber == null && matchedContact == null) return null

        // A contact's number is dialled as saved: service codes need their '*' and '#' ("*86#"), and built into a
        // "tel:" link with Uri.parse, everything from '#' on would be dropped.
        val number = cleanNumber ?: matchedContact!!.phoneNumber.trim()
        val intent = Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null))
        return ParsedIntent.PhoneCall(
            contactNameOrNumber = matchedContact?.name ?: target,
            intent = intent,
            resolvedPhoneNumber = matchedContact?.phoneNumber ?: cleanNumber
        )
    }

    // ---------------------------------------------------------------------------------------------
    // NAVIGATION PARSER
    // ---------------------------------------------------------------------------------------------

    private fun parseNavigation(lower: String, original: String): ParsedIntent.Navigation? {
        // "directions home" has no "to"; Maps resolves "Home" to the user's saved home address.
        val dest = if (lower in HOME_NAVIGATION_PHRASES) {
            "Home"
        } else {
            val matchedTrigger = NAV_TRIGGERS.firstOrNull { lower.startsWith(it) } ?: return null
            original.substring(matchedTrigger.length).trim()
        }
        if (dest.isEmpty()) return null

        val uri = parseUriOrNull("google.navigation:q=${java.net.URLEncoder.encode(dest, "UTF-8")}")
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            setPackage("com.google.android.apps.maps")
        }

        return ParsedIntent.Navigation(
            destination = dest,
            intent = intent,
            // Any maps app answers a geo: search for the place when Google Maps isn't there. Built as a plain view of
            // a geo: address, never parsed from text, so nothing typed can make it another kind of intent.
            fallbackIntent = Intent(Intent.ACTION_VIEW, geoSearchUri(dest))
        )
    }

    /**
     * "geo:0,0?q=<place>", the place encoded. Built step by step and typed nullable: in plain JVM tests the stubbed
     * builder returns null from each call.
     */
    private fun geoSearchUri(place: String): Uri? {
        val builder = Uri.Builder()
        builder.scheme("geo")
        builder.encodedOpaquePart("0,0?q=" + Uri.encode(place))
        return builder.build()
    }

    // ---------------------------------------------------------------------------------------------
    // MEDIA PARSER
    // ---------------------------------------------------------------------------------------------

    private fun parseMediaPlay(lower: String, original: String): ParsedIntent.MediaPlay? {
        if (lower.length <= PLAY.length || !lower.startsWith("play") || !lower[4].isWhitespace()) return null
        val collapsed = original.trim().replace(WHITESPACE_REGEX, " ")
        if (!collapsed.startsWith(PLAY, ignoreCase = true)) return null
        val named = PLAY_ON_APP_REGEX.matchEntire(collapsed)
        val what: String
        var app: Pair<String, String>? = null
        if (named != null) {
            // "play x on youtube" means a video, which YouTube's own search finds better than a music player.
            app = MEDIA_APPS[named.groupValues[2].lowercase(Locale.ROOT)] ?: return null
            what = named.groupValues[1].trim()
        } else {
            what = collapsed.substring(PLAY.length).trim()
            if (what.substringBefore(' ').lowercase(Locale.ROOT) in NOT_MEDIA_FIRST_WORDS) return null
        }
        if (what.none { it.isLetterOrDigit() }) return null
        val anyPlayer = mediaPlayIntent(what)
        return if (app != null) {
            ParsedIntent.MediaPlay(what, app.first, mediaPlayIntent(what).setPackage(app.second), fallbackIntent = anyPlayer)
        } else {
            ParsedIntent.MediaPlay(what, null, anyPlayer)
        }
    }

    private const val PLAY = "play "

    /** Asks a media app to search for [query] and play the best match, as "play ..." said to the Assistant does. */
    internal fun mediaPlayIntent(query: String): Intent = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
        putExtra(SearchManager.QUERY, query)
        // Any kind of media: the app decides whether the words name an artist, an album, a song or a playlist.
        putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
    }

    // ---------------------------------------------------------------------------------------------
    // ACTION INTENTS (shared with ShortActionPhrasing, which offers "15 min", "7:30am", "laundry in 2 hrs")
    // ---------------------------------------------------------------------------------------------

    /** The clock's timer for [durationSeconds] (1..86400), shown to the user to start rather than started silently. */
    internal fun timerIntent(durationSeconds: Int, label: String = ""): Intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
        putExtra(AlarmClock.EXTRA_LENGTH, durationSeconds)
        putExtra(AlarmClock.EXTRA_MESSAGE, label.trim().ifBlank { "Intelligent Search timer" })
        putExtra(AlarmClock.EXTRA_SKIP_UI, false)
    }

    /** The clock's new alarm at [hour]:[minute] (24-hour), shown to the user to confirm. */
    internal fun alarmIntent(hour: Int, minute: Int, label: String = ""): Intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
        putExtra(AlarmClock.EXTRA_HOUR, hour)
        putExtra(AlarmClock.EXTRA_MINUTES, minute)
        putExtra(AlarmClock.EXTRA_MESSAGE, label.trim().ifBlank { "Alarm" })
        putExtra(AlarmClock.EXTRA_SKIP_UI, false)
    }

    /** A reminder: a half-hour calendar event named [task] at [triggerMillis], opened in the calendar to save. */
    internal fun reminderIntent(task: String, triggerMillis: Long): Intent = Intent(Intent.ACTION_INSERT).apply {
        data = CalendarContract.Events.CONTENT_URI
        putExtra(CalendarContract.Events.TITLE, task)
        putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, triggerMillis)
        putExtra(CalendarContract.EXTRA_EVENT_END_TIME, triggerMillis + 30 * 60 * 1000)
        putExtra(CalendarContract.Events.ALL_DAY, 0)
    }
}
