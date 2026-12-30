package com.pixel.intelligentsearch.feature.search.today.cards.shape

import androidx.compose.ui.unit.Dp
import com.pixel.intelligentsearch.feature.search.today.cards.AppCardState
import com.pixel.intelligentsearch.feature.search.today.cards.CardKind
import com.pixel.intelligentsearch.feature.search.today.cards.ShapedContent
import com.pixel.intelligentsearch.feature.search.today.cards.SnapLayout

/*
 * How small a card can go and still read: the grid asks these before it lets a card take a size.
 *
 * NG Designs
 */

/** The smallest a shaped design's main value may draw, in dp. */
private const val MIN_MAIN_DP = 11f

/**
 * The least a shaped design's content is scaled by its shape: the smallest optical size, so a design that fits here
 * fits in every shape (narrow middles shrink content further, but the main value still draws).
 */
private const val LEAST_SHAPE_SCALE = 0.83f

/** How much larger the user's font size draws shaped text, as [ShapedCard] draws it. */
internal fun shapedTextScale(fontScale: Float): Float = fontScale.coerceIn(1f, 1.15f)

/** The main value's size in [content]'s shaped design, in design units (of 180). */
internal fun mainUnits(content: ShapedContent): Float = when (content) {
    is ShapedContent.Weather -> 38f
    is ShapedContent.Timer -> 36f
    is ShapedContent.Alarm -> 36f
    is ShapedContent.Delivery -> 15f
    is ShapedContent.Media -> 12f
    is ShapedContent.Battery -> 42f
    is ShapedContent.Word -> 23f
    is ShapedContent.Countdown -> if (content.days <= 0) 30f else 46f
    is ShapedContent.Event -> 30f
    is ShapedContent.Agenda -> 44f
    is ShapedContent.CatchUp -> 44f
    is ShapedContent.Search -> 15f
    is ShapedContent.SavedSearch -> 15f
    is ShapedContent.Tomorrow -> 20f
    is ShapedContent.Site -> 14f
    is ShapedContent.App -> {
        val d = content.data
        val m = d.model
        val hasData = (d.state == AppCardState.READY || d.state == AppCardState.STALE) && m != null
        when {
            !hasData -> if (d.state == AppCardState.PAUSED) 12.5f else 14f
            m.layout == SnapLayout.HERO -> if (m.hero.length > 5) 28f else 34f
            m.layout == SnapLayout.LIST -> if (m.rows.isEmpty()) 15f else 12f
            m.layout == SnapLayout.MONTH -> 40f
            else -> 36f
        }
    }
}

/** Whether a main value of [units] design units reads at [side]: 11 dp or more after optical scaling. */
internal fun mainFits(units: Float, side: Dp, fontScale: Float): Boolean {
    if (side.value <= 0f) return false
    val dp = units * shapedTextScale(fontScale) * LEAST_SHAPE_SCALE * side.value / DESIGN
    return dp >= MIN_MAIN_DP
}

/**
 * The smallest main value any of [kind]'s shaped designs draws, in design units, as [mainUnits] gives them: what an
 * empty card of that kind must leave room for, since it can't tell which design will come.
 */
internal fun leastMainUnits(kind: CardKind): Float = when (kind) {
    CardKind.UP_NEXT -> 30f
    CardKind.REST_OF_DAY -> 44f
    CardKind.WEATHER -> 38f
    CardKind.WEATHER_DIAL -> 38f
    CardKind.DAY_ARC_DIAL -> 36f
    CardKind.FOCUS_DIAL -> 36f
    CardKind.TILES -> 15f
    CardKind.NOW_PLAYING -> 12f
    CardKind.CATCH_UP -> 44f
    CardKind.PHONE -> 42f
    CardKind.LEFT_OFF, CardKind.SEARCH -> 15f
    CardKind.WORD -> 23f
    CardKind.YEAR -> 30f
    CardKind.TOMORROW -> 20f
    CardKind.CONTROLS, CardKind.APP, CardKind.SITE -> 12.5f
}
