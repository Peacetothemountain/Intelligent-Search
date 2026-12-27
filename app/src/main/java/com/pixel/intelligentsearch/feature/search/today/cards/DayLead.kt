package com.pixel.intelligentsearch.feature.search.today.cards

import java.time.DayOfWeek
import java.time.LocalDateTime

/*
 * Discover's lead card, by NG Designs: the card that matters most now comes first, and the others keep their order.
 * It is only how the page shows its default arrangement; a page the user arranged never moves.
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

/** This default arrangement with [lead] first. */
internal fun DiscoverLayout.ledBy(lead: CardKind?): DiscoverLayout {
    val card = cards.firstOrNull { it.kind == lead } ?: return this
    return if (cards.first() === card) this else copy(cards = listOf(card) + (cards - card))
}

/** This page with its [lead] card back in its usual place: the arrangement [ledBy] was made from. */
internal fun DiscoverLayout.withoutLead(lead: CardKind?): DiscoverLayout {
    val card = cards.firstOrNull()?.takeIf { it.kind == lead } ?: return this
    val rest = cards.drop(1)
    val place = CardKind.PAGE_ORDER.indexOf(card.kind)
    val at = rest.indexOfFirst { CardKind.PAGE_ORDER.indexOf(it.kind).let { i -> i < 0 || i > place } }
    val index = if (at < 0) rest.size else at
    return copy(cards = rest.take(index) + card + rest.drop(index))
}
