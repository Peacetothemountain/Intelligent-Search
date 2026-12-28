package com.pixel.intelligentsearch.feature.search.today.cards

import androidx.compose.runtime.Immutable
import java.time.DayOfWeek
import java.time.LocalDateTime

/*
 * How Discover shows its default arrangement, by NG Designs: the card that matters most now comes first, at the largest
 * size; the others keep their order, with the ones that hold a single small fact side by side. A page the user arranged
 * never moves.
 */

private val MORNING = listOf(CardKind.WEATHER, CardKind.UP_NEXT)
private val AFTERNOON = listOf(CardKind.UP_NEXT, CardKind.REST_OF_DAY, CardKind.WEATHER)
private val EVENING = listOf(CardKind.TOMORROW, CardKind.NOW_PLAYING, CardKind.WEATHER)
private val WEEKEND = listOf(CardKind.WEATHER, CardKind.NOW_PLAYING, CardKind.CATCH_UP)

/** The card that leads at [now], of those that [has] something to show. An event about to start ([eventSoon]) always leads. */
internal fun leadCard(now: LocalDateTime, eventSoon: Boolean, has: (CardKind) -> Boolean): CardKind? {
    if (eventSoon && has(CardKind.UP_NEXT)) return CardKind.UP_NEXT
    val weekend = now.dayOfWeek == DayOfWeek.SATURDAY || now.dayOfWeek == DayOfWeek.SUNDAY
    val order = when {
        now.hour < 5 || now.hour >= 18 -> EVENING
        weekend -> WEEKEND
        now.hour < 12 -> MORNING
        else -> AFTERNOON
    }
    return order.firstOrNull(has)
}

/** Whether the page's own cards are in the default arrangement, with any the user added after them. */
internal fun DiscoverLayout.isDefaultArrangement(): Boolean {
    val own = cards.takeWhile { it.kind in CardKind.PAGE_ORDER }
    if (cards.drop(own.size).any { it.kind in CardKind.PAGE_ORDER }) return false
    val plain = CardFrame()
    return own.all { it.form == CardForm.CARD && it.frame == plain } &&
        own.zipWithNext().all { (a, b) -> CardKind.PAGE_ORDER.indexOf(a.kind) < CardKind.PAGE_ORDER.indexOf(b.kind) }
}

/** Which card leads the default arrangement now, and which are [small] enough now to share a row, [smallHeight] dp tall. */
@Immutable
internal data class DayPage(val lead: CardKind? = null, val small: Set<CardKind> = emptySet(), val smallHeight: Float = 0f) {

    /** [plain], a default arrangement, as the page shows it: the lead first, and each small card beside the next one. */
    fun show(plain: DiscoverLayout): DiscoverLayout {
        val first = plain.cards.firstOrNull { it.kind == lead }
        val rest = (if (first == null) plain.cards else plain.cards - first).toMutableList()
        val shown = ArrayList<CardSpec>(plain.cards.size)
        if (first != null) shown += first
        while (rest.isNotEmpty()) {
            val card = rest.removeAt(0)
            val next = if (card.kind in small) rest.indexOfFirst { it.kind in small } else -1
            if (next < 0) {
                shown += card
            } else {
                shown += card.copy(frame = CardFrame(x = 0f, width = 0.5f, height = smallHeight))
                shown += rest.removeAt(next).copy(frame = CardFrame(x = 0.5f, width = 0.5f, height = smallHeight))
            }
        }
        return plain.copy(cards = shown)
    }

    /** The default arrangement [shown] was made from by [show], or null when it is one of the user's own. */
    fun plain(shown: DiscoverLayout): DiscoverLayout? {
        val (own, added) = shown.cards.partition { it.kind in CardKind.PAGE_ORDER }
        val plain = shown.copy(
            cards = own.sortedBy { CardKind.PAGE_ORDER.indexOf(it.kind) }.map { it.copy(frame = CardFrame()) } + added
        )
        return plain.takeIf { it.isDefaultArrangement() && show(it) == shown }
    }
}
