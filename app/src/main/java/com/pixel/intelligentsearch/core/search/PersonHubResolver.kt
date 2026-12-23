package com.pixel.intelligentsearch.core.search

import android.net.Uri
import androidx.compose.runtime.Immutable
import com.pixel.intelligentsearch.core.data.CalendarEvent
import com.pixel.intelligentsearch.core.data.ContactItem
import com.pixel.intelligentsearch.core.data.FileItem
import com.pixel.intelligentsearch.core.glance.IndexedNotification
import com.pixel.intelligentsearch.core.util.Durations
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/*
 * Unified Local Person Hub Resolver by NG Designs.
 *
 * Links a ContactItem to active notifications, upcoming calendar events, and user-granted files strictly
 * on-device with zero additional permissions. Uses multi-signal matching (decoded email/phone URI,
 * exact full name, or unambiguous unique single-token name across all indexed contacts) while filtering
 * honorifics/initials and non-phone digit titles to prevent false cross-links.
 */

@Immutable
data class PersonLiveBadge(
    val text: String,
    val primaryActionKind: PrimaryActionKind
) {
    enum class PrimaryActionKind { NONE, REPLY, JOIN_CALL, OPEN_EVENT }
}

@Immutable
data class PersonHub(
    val contact: ContactItem,
    val unreadNotifications: List<IndexedNotification>,
    val nextEvent: CalendarEvent?,
    val relatedFiles: List<FileItem>,
    val meetingUrl: String?
) {
    val hasSignals: Boolean
        get() = unreadNotifications.isNotEmpty() || nextEvent != null || relatedFiles.isNotEmpty()

    /** Picks the single highest-priority live status badge to surface on a contact row or Best Match card. */
    fun liveBadge(nowMs: Long, is24Hour: Boolean, locale: Locale): PersonLiveBadge? {
        val event = nextEvent
        if (event != null) {
            val zone = ZoneId.systemDefault()
            val effBegin = CalendarSearchMatcher.effectiveBeginMillis(event, zone)
            val effEnd = CalendarSearchMatcher.effectiveEndMillis(event, zone)
            val minsUntil = ((effBegin - nowMs) / 60_000L)
            val isOngoing = !event.allDay && nowMs in effBegin..effEnd
            if (isOngoing || (!event.allDay && minsUntil in 0L..120L)) {
                val prefix = when {
                    isOngoing -> "Now"
                    minsUntil <= 1L -> "In 1m"
                    minsUntil < 60L -> "In ${minsUntil}m"
                    else -> Durations.until(effBegin - nowMs)
                }
                val actionKind = if (meetingUrl != null) {
                    PersonLiveBadge.PrimaryActionKind.JOIN_CALL
                } else {
                    PersonLiveBadge.PrimaryActionKind.OPEN_EVENT
                }
                return PersonLiveBadge("$prefix · ${event.title}", actionKind)
            }
        }
        if (unreadNotifications.isNotEmpty()) {
            val newest = unreadNotifications.first()
            val count = unreadNotifications.size
            val text = if (count > 1) "$count unread · ${newest.appLabel}" else "New · ${newest.appLabel}"
            val actionKind = if (newest.replyAction != null) {
                PersonLiveBadge.PrimaryActionKind.REPLY
            } else {
                PersonLiveBadge.PrimaryActionKind.NONE
            }
            return PersonLiveBadge(text, actionKind)
        }
        if (event != null) {
            val zone = ZoneId.systemDefault()
            val effBegin = CalendarSearchMatcher.effectiveBeginMillis(event, zone)
            val eventDate = Instant.ofEpochMilli(effBegin).atZone(zone)
            val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
            val localEventDate = eventDate.toLocalDate()
            val dayLabel = when {
                localEventDate == today -> "Today"
                localEventDate == today.plusDays(1) -> "Tomorrow"
                localEventDate.isBefore(today.plusDays(7)) -> eventDate.format(DateTimeFormatter.ofPattern("EEE", locale))
                else -> eventDate.format(DateTimeFormatter.ofPattern("EEE, MMM d", locale))
            }
            val timeLabel = if (event.allDay) {
                dayLabel
            } else {
                "$dayLabel ${eventDate.format(DateTimeFormatter.ofPattern(if (is24Hour) "HH:mm" else "h:mm a", locale))}"
            }
            return PersonLiveBadge(
                "$timeLabel · ${event.title}",
                if (meetingUrl != null) PersonLiveBadge.PrimaryActionKind.JOIN_CALL else PersonLiveBadge.PrimaryActionKind.OPEN_EVENT
            )
        }
        if (relatedFiles.isNotEmpty()) {
            val first = relatedFiles.first()
            val text = if (relatedFiles.size > 1) "${relatedFiles.size} files · ${first.name}" else first.name
            return PersonLiveBadge(text, PersonLiveBadge.PrimaryActionKind.NONE)
        }
        return null
    }
}

object PersonHubResolver {
    private const val MAX_NOTIFICATIONS = 3
    private const val MAX_FILES = 3
    private const val EVENT_LOOKAHEAD_MS = 14L * 24L * 60L * 60L * 1000L

    private val HONORIFICS_AND_SUFFIXES = setOf(
        "dr", "mr", "mrs", "ms", "miss", "prof", "rev", "jr", "sr", "ii", "iii", "iv"
    )

    private val NON_PERSON_NOTIFICATION_CATEGORIES = setOf(
        android.app.Notification.CATEGORY_EVENT,
        android.app.Notification.CATEGORY_REMINDER,
        android.app.Notification.CATEGORY_PROMO,
        android.app.Notification.CATEGORY_RECOMMENDATION,
        android.app.Notification.CATEGORY_ALARM,
        android.app.Notification.CATEGORY_STOPWATCH,
        android.app.Notification.CATEGORY_TRANSPORT,
        android.app.Notification.CATEGORY_PROGRESS,
        android.app.Notification.CATEGORY_SERVICE,
        android.app.Notification.CATEGORY_STATUS,
        android.app.Notification.CATEGORY_SYSTEM,
        android.app.Notification.CATEGORY_NAVIGATION,
        android.app.Notification.CATEGORY_LOCATION_SHARING,
        android.app.Notification.CATEGORY_ERROR
    )

    /** Filters out dismissed, ongoing, chronometer, hidden-app, and non-communication alerts from Person Hub. */
    fun isEligibleNotification(entry: IndexedNotification, hiddenApps: Set<String>): Boolean =
        !entry.isDismissed &&
            !entry.isOngoingOrProgress &&
            entry.chronometer == null &&
            entry.packageName !in hiddenApps &&
            entry.category !in NON_PERSON_NOTIFICATION_CATEGORIES

    /** Stable map key for a [ContactItem] across contact rows, Best Match, and Detail Pane. */
    fun contactKey(contact: ContactItem): String =
        contact.lookupUri.ifBlank { "${contact.name}|${contact.phoneNumber}|${contact.email}" }

    /**
     * Batch-resolves [PersonHub] for every contact in [contacts] in a single pass, pre-filtering
     * notifications/events and computing contact-token frequency counts once across [allContacts].
     */
    fun resolveBatch(
        contacts: List<ContactItem>,
        allContacts: List<ContactItem>,
        notifications: List<IndexedNotification>,
        calendarEvents: List<CalendarEvent>,
        files: List<FileItem>,
        hiddenApps: Set<String>,
        nowMs: Long = System.currentTimeMillis()
    ): Map<String, PersonHub> {
        if (contacts.isEmpty()) return emptyMap()
        val eligibleNotifs = if (notifications.isEmpty()) emptyList() else {
            notifications.filter { isEligibleNotification(it, hiddenApps) }
                .sortedByDescending { it.postedAt }
        }
        val zone = ZoneId.systemDefault()
        val cutoffMs = nowMs + EVENT_LOOKAHEAD_MS
        val upcomingEvents = if (calendarEvents.isEmpty()) emptyList() else {
            calendarEvents.filter {
                CalendarSearchMatcher.effectiveEndMillis(it, zone) >= nowMs &&
                    CalendarSearchMatcher.effectiveBeginMillis(it, zone) <= cutoffMs
            }.sortedBy { CalendarSearchMatcher.effectiveBeginMillis(it, zone) }
        }
        val tokenFreq = if (allContacts.isEmpty()) emptyMap() else buildTokenFrequencies(allContacts)
        val out = LinkedHashMap<String, PersonHub>(contacts.size)
        for (contact in contacts) {
            val hub = resolveInternal(
                contact = contact,
                hasAllContactsIndex = allContacts.isNotEmpty(),
                tokenFrequencies = tokenFreq,
                eligibleNotifs = eligibleNotifs,
                upcomingEvents = upcomingEvents,
                files = files
            )
            if (hub.hasSignals) out[contactKey(contact)] = hub
        }
        return out
    }

    /**
     * Resolves local context for [contact] across live [notifications], indexed [calendarEvents],
     * and granted [files]. [allContacts] is used strictly to verify whether a single-token name is
     * unique before matching bare first names.
     */
    fun resolve(
        contact: ContactItem,
        allContacts: List<ContactItem>,
        notifications: List<IndexedNotification>,
        calendarEvents: List<CalendarEvent>,
        files: List<FileItem>,
        hiddenApps: Set<String>,
        nowMs: Long = System.currentTimeMillis()
    ): PersonHub {
        val eligibleNotifs = if (notifications.isEmpty()) emptyList() else {
            notifications.filter { isEligibleNotification(it, hiddenApps) }
                .sortedByDescending { it.postedAt }
        }
        val zone = ZoneId.systemDefault()
        val cutoffMs = nowMs + EVENT_LOOKAHEAD_MS
        val upcomingEvents = if (calendarEvents.isEmpty()) emptyList() else {
            calendarEvents.filter {
                CalendarSearchMatcher.effectiveEndMillis(it, zone) >= nowMs &&
                    CalendarSearchMatcher.effectiveBeginMillis(it, zone) <= cutoffMs
            }.sortedBy { CalendarSearchMatcher.effectiveBeginMillis(it, zone) }
        }
        val tokenFreq = if (allContacts.isEmpty()) emptyMap() else buildTokenFrequencies(allContacts)
        return resolveInternal(
            contact = contact,
            hasAllContactsIndex = allContacts.isNotEmpty(),
            tokenFrequencies = tokenFreq,
            eligibleNotifs = eligibleNotifs,
            upcomingEvents = upcomingEvents,
            files = files
        )
    }

    private fun resolveInternal(
        contact: ContactItem,
        hasAllContactsIndex: Boolean,
        tokenFrequencies: Map<String, Int>,
        eligibleNotifs: List<IndexedNotification>,
        upcomingEvents: List<CalendarEvent>,
        files: List<FileItem>
    ): PersonHub {
        val fullNorm = QueryNormalizer.normalize(contact.name)
        val rawTokens = fullNorm.split(' ').filter { it.isNotEmpty() }
        val meaningfulRaw = rawTokens.filterNot { it in HONORIFICS_AND_SUFFIXES }
        val hasInitial = meaningfulRaw.any { it.length == 1 }
        val nameTokens = meaningfulRaw.filter { it.length >= 2 }.distinct()
        // Require >=2 distinct tokens ("Sarah O'Brien", "Sarah J. Connor" qualify; "Dr. A. Smith" and "Bob Bob" do not).
        val hasMultiTokenName = nameTokens.size >= 2
        val matchTokens = if (hasMultiTokenName && hasInitial) meaningfulRaw.distinct() else nameTokens
        val emailNorm = contact.email.trim().lowercase(Locale.ROOT)
        val phoneTails = buildPhoneTails(contact)
        // Only treat a single-token name as unique when the full contacts index is loaded AND no other contact
        // shares that token in ANY position (first, middle, or last name).
        val singleToken = if (!hasInitial && nameTokens.size == 1 && nameTokens[0].length >= 3) nameTokens[0] else null
        val isSingleNameUnique = hasAllContactsIndex && singleToken != null && (tokenFrequencies[singleToken] ?: 0) <= 1

        // 1. Live active notifications (pre-filtered: never dismissed recall, hidden apps, or ongoing services)
        val matchedNotifs = if (eligibleNotifs.isEmpty() || (fullNorm.isEmpty() && emailNorm.isEmpty() && phoneTails.isEmpty())) {
            emptyList()
        } else {
            val list = ArrayList<IndexedNotification>(MAX_NOTIFICATIONS)
            for (entry in eligibleNotifs) {
                if (matchesNotification(entry, fullNorm, matchTokens, hasMultiTokenName, emailNorm, phoneTails, isSingleNameUnique)) {
                    list.add(entry)
                    if (list.size >= MAX_NOTIFICATIONS) break
                }
            }
            list
        }

        // 2. Soonest upcoming or currently ongoing calendar event within 14 days (pre-sorted by effectiveBeginMillis)
        val nextEvent = if (upcomingEvents.isEmpty() || (fullNorm.isEmpty() && emailNorm.isEmpty())) {
            null
        } else {
            upcomingEvents.firstOrNull { event ->
                matchesEvent(event, fullNorm, matchTokens, hasMultiTokenName, emailNorm, isSingleNameUnique, singleToken)
            }
        }
        val meetingUrl = nextEvent?.meetingUrl?.takeIf { it.isNotBlank() }

        // 3. Matching user-granted files (requires unambiguous multi-word name)
        val matchedFiles = if (files.isEmpty() || !hasMultiTokenName) {
            emptyList()
        } else {
            files.asSequence()
                .filter { file -> matchesFile(file, matchTokens) }
                .sortedByDescending { it.lastModifiedMs }
                .take(MAX_FILES)
                .toList()
        }

        return PersonHub(
            contact = contact,
            unreadNotifications = matchedNotifs,
            nextEvent = nextEvent,
            relatedFiles = matchedFiles,
            meetingUrl = meetingUrl
        )
    }

    private fun matchesNotification(
        entry: IndexedNotification,
        fullNorm: String,
        nameTokens: List<String>,
        hasMultiTokenName: Boolean,
        emailNorm: String,
        phoneTails: Set<String>,
        isSingleNameUnique: Boolean
    ): Boolean {
        val hint = entry.senderUriHint
        if (hint.isNotEmpty()) {
            if (emailNorm.isNotEmpty() && hint.startsWith("mailto:", ignoreCase = true)) {
                val decodedEmail = Uri.decode(hint.substring(7)).trim().lowercase(Locale.ROOT)
                if (decodedEmail == emailNorm) return true
            }
            if (phoneTails.isNotEmpty() && hint.startsWith("tel:", ignoreCase = true)) {
                val decodedTel = Uri.decode(hint.substring(4))
                val tail = normalizePhoneTail(decodedTel)
                if (tail.length >= 7 && tail in phoneTails) return true
            }
        }
        val title = entry.foldedTitle
        if (title.isEmpty()) return false
        if (fullNorm.isNotEmpty() && title == fullNorm) {
            return hasMultiTokenName || isSingleNameUnique || nameTokens.size >= 2
        }
        if (hasMultiTokenName) {
            val titleTokens = title.split(' ')
            if (nameTokens.all { tok -> titleTokens.any { it == tok } }) return true
        }
        // Only treat entry.title as an unsaved phone number when it contains no letters (never "Order #5551234 shipped").
        if (phoneTails.isNotEmpty() && !entry.title.any { it.isLetter() }) {
            val titleDigits = normalizePhoneTail(entry.title)
            if (titleDigits.length >= 7 && titleDigits in phoneTails) return true
        }
        return false
    }

    private fun matchesEvent(
        event: CalendarEvent,
        fullNorm: String,
        nameTokens: List<String>,
        hasMultiTokenName: Boolean,
        emailNorm: String,
        isSingleNameUnique: Boolean,
        singleToken: String?
    ): Boolean {
        if (emailNorm.isNotEmpty() && containsBoundedEmail(event.location, emailNorm)) return true
        if (hasMultiTokenName) {
            if (nameTokens.all { tok -> event.titleTokens.any { it == tok } }) return true
        } else if (isSingleNameUnique && singleToken != null && singleToken.length >= 4) {
            if (event.titleTokens.any { it == singleToken }) return true
        } else if (fullNorm.isNotEmpty() && fullNorm.contains(' ') && event.foldedTitle == fullNorm) {
            return true
        }
        return false
    }

    private fun matchesFile(file: FileItem, nameTokens: List<String>): Boolean {
        val fileTokens = file.normalizedBaseTokens
        if (fileTokens.size < nameTokens.size) return false
        return nameTokens.all { tok -> fileTokens.any { it == tok } }
    }

    private fun containsBoundedEmail(rawLocation: String, emailNorm: String): Boolean {
        if (rawLocation.length < emailNorm.length) return false
        val lower = rawLocation.lowercase(Locale.ROOT)
        var start = lower.indexOf(emailNorm)
        while (start >= 0) {
            val beforeOk = start == 0 || !isEmailChar(lower[start - 1])
            val afterIdx = start + emailNorm.length
            val afterOk = afterIdx == lower.length || !isEmailChar(lower[afterIdx])
            if (beforeOk && afterOk) return true
            start = lower.indexOf(emailNorm, start + 1)
        }
        return false
    }

    private fun isEmailChar(ch: Char): Boolean =
        ch.isLetterOrDigit() || ch == '.' || ch == '_' || ch == '+' || ch == '-' || ch == '@'

    private fun buildTokenFrequencies(allContacts: List<ContactItem>): Map<String, Int> {
        val counts = HashMap<String, Int>(allContacts.size * 2)
        val seenPerContact = HashSet<String>(4)
        for (c in allContacts) {
            seenPerContact.clear()
            val norm = QueryNormalizer.normalize(c.name)
            if (norm.isEmpty()) continue
            var start = 0
            while (start < norm.length) {
                var end = norm.indexOf(' ', start)
                if (end < 0) end = norm.length
                if (end - start >= 2) {
                    val tok = norm.substring(start, end)
                    if (tok !in HONORIFICS_AND_SUFFIXES && seenPerContact.add(tok)) {
                        counts[tok] = (counts[tok] ?: 0) + 1
                    }
                }
                start = end + 1
            }
        }
        return counts
    }

    private fun buildPhoneTails(contact: ContactItem): Set<String> {
        val set = HashSet<String>(3)
        fun add(raw: String) {
            val t = normalizePhoneTail(raw)
            if (t.length >= 7) set.add(t)
        }
        if (contact.phoneNumber.isNotBlank()) add(contact.phoneNumber)
        if (contact.chatNumber.isNotBlank()) add(contact.chatNumber)
        for (alt in contact.alternateNumbers) if (alt.isNotBlank()) add(alt)
        return set
    }

    private fun normalizePhoneTail(raw: String): String {
        val digits = buildString(raw.length) {
            for (ch in raw) if (ch in '0'..'9') append(ch)
        }
        return if (digits.length > 10) digits.substring(digits.length - 10) else digits
    }
}
