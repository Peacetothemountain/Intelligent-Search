package com.pixel.intelligentsearch.feature.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.pixel.intelligentsearch.core.theme.pageContainer
import com.pixel.intelligentsearch.core.ui.expressive.ExpressiveCornerTokens
import com.pixel.intelligentsearch.core.ui.expressive.ExpressiveMotionTokens
import com.pixel.intelligentsearch.core.ui.expressive.MatteShell
import com.pixel.intelligentsearch.core.ui.expressive.MatteShellDefaults
import com.pixel.intelligentsearch.core.ui.rememberAnimationsEnabled

/** Whether the current settings row sits inside a [SegmentedSettingsCard], which draws its own 2dp-gapped matte tiles. */
internal val LocalInSegmentedCard = compositionLocalOf { false }

/** The resting shape of the enclosing [SegmentedSettingsCard] tile, for ripple clipping and press morphing. */
internal val LocalSettingsSegmentShape = compositionLocalOf<Shape?> { null }

/** Outer and inner corner radii of Material 3 1.5 segmented settings tiles. */
private val SEGMENT_OUTER_RADIUS = 24.dp
private val SEGMENT_INNER_RADIUS = 4.dp
private val SEGMENT_SHAPE_SINGLE = RoundedCornerShape(SEGMENT_OUTER_RADIUS)
private val SEGMENT_SHAPE_TOP = RoundedCornerShape(
    topStart = SEGMENT_OUTER_RADIUS,
    topEnd = SEGMENT_OUTER_RADIUS,
    bottomEnd = SEGMENT_INNER_RADIUS,
    bottomStart = SEGMENT_INNER_RADIUS
)
private val SEGMENT_SHAPE_MIDDLE = RoundedCornerShape(SEGMENT_INNER_RADIUS)
private val SEGMENT_SHAPE_BOTTOM = RoundedCornerShape(
    topStart = SEGMENT_INNER_RADIUS,
    topEnd = SEGMENT_INNER_RADIUS,
    bottomEnd = SEGMENT_OUTER_RADIUS,
    bottomStart = SEGMENT_OUTER_RADIUS
)

/** A single segment inside [SegmentedSettingsCard], optionally revealed under a parent switch. */
internal class SettingsSegmentEntry(
    val visible: Boolean = true,
    val animated: Boolean = false,
    val content: @Composable () -> Unit
)

/** Collector DSL for [SegmentedSettingsCard] so rows and attached sub-rows automatically receive M3 1.5 segmented shapes. */
class SettingsSegmentScope internal constructor() {
    internal val entries = mutableListOf<SettingsSegmentEntry>()

    /** Adds one always-visible settings row as its own segmented matte tile. */
    fun item(content: @Composable () -> Unit) {
        entries += SettingsSegmentEntry(visible = true, animated = false, content = content)
    }

    /** Adds one or more sub-rows attached under a switch that smoothly reveal/collapse and morph neighbor corners. */
    fun attached(visible: Boolean, block: SettingsSegmentScope.() -> Unit) {
        val nested = SettingsSegmentScope().apply(block)
        nested.entries.forEach { child ->
            entries += SettingsSegmentEntry(
                visible = visible && child.visible,
                animated = true,
                content = child.content
            )
        }
    }
}

/**
 * Material 3 1.5 Expressive segmented settings card group: each row lives in its own matte tile separated by
 * [ListItemDefaults.SegmentedGap] (2.dp) with 24.dp outer corners on the first and last visible tiles and crisp 4.dp
 * inner corners between adjacent tiles — zero legacy hairline dividers.
 */
@Composable
fun SegmentedSettingsCard(
    modifier: Modifier = Modifier,
    content: SettingsSegmentScope.() -> Unit
) {
    val entries = SettingsSegmentScope().apply(content).entries
    val hasAnimatedEntries = entries.any { it.animated }
    val animationsOn = if (hasAnimatedEntries) rememberAnimationsEnabled().value else false
    val cornerSpec = if (animationsOn) MaterialTheme.motionScheme.fastSpatialSpec<Dp>() else null

    val firstVisible = entries.indexOfFirst { it.visible }
    val lastVisible = entries.indexOfLast { it.visible }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp)
            .semantics { isTraversalGroup = true }
    ) {
        entries.forEachIndexed { index, entry ->
            val isFirst = index == firstVisible || (firstVisible == -1 && index == 0)
            val isLast = index == lastVisible || (lastVisible == -1 && index == entries.lastIndex)
            val hasVisibleAbove = firstVisible != -1 && index > firstVisible
            val gapAtTop = if (entry.visible) hasVisibleAbove else (firstVisible != -1 && index > firstVisible)
            val gapAtBottom = !entry.visible && firstVisible != -1 && index < firstVisible
            val tileShape = if (animationsOn && cornerSpec != null) {
                val targetTop = if (isFirst) SEGMENT_OUTER_RADIUS else SEGMENT_INNER_RADIUS
                val targetBottom = if (isLast) SEGMENT_OUTER_RADIUS else SEGMENT_INNER_RADIUS
                val topRadius by animateDpAsState(targetValue = targetTop, animationSpec = cornerSpec, label = "seg_top_$index")
                val bottomRadius by animateDpAsState(targetValue = targetBottom, animationSpec = cornerSpec, label = "seg_bot_$index")
                RoundedCornerShape(
                    topStart = topRadius.coerceAtLeast(0.dp),
                    topEnd = topRadius.coerceAtLeast(0.dp),
                    bottomEnd = bottomRadius.coerceAtLeast(0.dp),
                    bottomStart = bottomRadius.coerceAtLeast(0.dp)
                )
            } else {
                when {
                    isFirst && isLast -> SEGMENT_SHAPE_SINGLE
                    isFirst -> SEGMENT_SHAPE_TOP
                    isLast -> SEGMENT_SHAPE_BOTTOM
                    else -> SEGMENT_SHAPE_MIDDLE
                }
            }

            @Composable
            fun Tile() {
                Column(modifier = Modifier.fillMaxWidth()) {
                    if (gapAtTop) Spacer(modifier = Modifier.height(ListItemDefaults.SegmentedGap))
                    MatteShell(
                        modifier = Modifier.fillMaxWidth(),
                        shape = tileShape,
                        containerColor = MaterialTheme.colorScheme.pageContainer,
                        border = MatteShellDefaults.border(),
                        lit = false
                    ) {
                        CompositionLocalProvider(
                            LocalInSegmentedCard provides true,
                            LocalSettingsSegmentShape provides tileShape
                        ) {
                            entry.content()
                        }
                    }
                    if (gapAtBottom) Spacer(modifier = Modifier.height(ListItemDefaults.SegmentedGap))
                }
            }

            if (entry.animated) {
                AttachedRows(visible = entry.visible) { Tile() }
            } else if (entry.visible) {
                Tile()
            }
        }
    }
}

/**
 * A group of settings rows: a flat card in the page's container color ([pageContainer]: surfaceContainer in dark,
 * the light palette's near-white on the light theme's tinted page) with a faint outline-variant hairline, drawn as a
 * matte shell ([MatteShell]), so it keeps exactly that colour and only gains the matte grain on its surface.
 */
@Composable
fun SettingsCard(
    // Goes inside the card's own full width and 4dp side inset.
    modifier: Modifier = Modifier,
    // A page's main cards, the ones holding its settings, have the light behind them; a card that only holds a
    // selector (a design switch, an icon picker) doesn't.
    lit: Boolean = true,
    // The card's own title, in its top left corner in the section header's style (Widget Customization's cards).
    title: String? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    MatteShell(
        // Not clipped here: the shell clips its own content, and the light behind it has to show around the edge.
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp).then(modifier),
        shape = ExpressiveCornerTokens.ShapeExtraLarge,
        containerColor = MaterialTheme.colorScheme.pageContainer,
        border = MatteShellDefaults.border(),
        lit = lit
    ) {
        Column(modifier = Modifier.padding(vertical = 12.dp)) {
            if (title != null) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        // 16dp: the title starts on the same line as the row icons below it and the section headers.
                        .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp)
                        .semantics { heading() }
                )
            }
            content()
        }
    }
}

/**
 * Rows attached under a switch in the same card ([visible] while it is on): they drop down out of it as it turns on
 * and rise back up into it as it turns off, on [ExpressiveMotionTokens.Reveal]'s quick, settled motion. Every switch
 * with rows of its own uses this, so they all move alike.
 */
@Composable
fun ColumnScope.AttachedRows(
    visible: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable AnimatedVisibilityScope.() -> Unit
) {
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = ExpressiveMotionTokens.Reveal.enter,
        exit = ExpressiveMotionTokens.Reveal.exit,
        content = content
    )
}
