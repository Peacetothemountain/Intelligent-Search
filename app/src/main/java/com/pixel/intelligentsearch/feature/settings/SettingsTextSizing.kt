package com.pixel.intelligentsearch.feature.settings

import android.content.Context
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pixel.intelligentsearch.core.haptics.TactileSonicEngine
import com.pixel.intelligentsearch.core.ui.WholeWordText
import com.pixel.intelligentsearch.core.ui.splitsAWord

/** The app's one haptic for a click with no view to hand; the vibrator plays it as a touch vibration. */
fun performClickHaptic(context: Context) {
    TactileSonicEngine.get(context).click()
}

/**
 * Auto-size for one-line text with a fixed space: a selector pill, a tab, a title bar. At large text sizes on narrow
 * screens such text would clip or split mid-word; this shrinks it just enough to stay on one line, never below 60%
 * of its size. Where it already fits it keeps its size, so nothing changes there.
 */
fun oneLineAutoSize(style: TextStyle, shrinkBy: Float = ONE_LINE_SHRINK): TextAutoSize {
    // Steps run up from the minimum, so the minimum sits a whole number of steps below the normal size; otherwise
    // the largest size reachable would fall just short of it and fitting text would render a little small.
    return TextAutoSize.StepBased(
        minFontSize = oneLineMinFontSize(style, shrinkBy),
        maxFontSize = style.fontSize,
        stepSize = ONE_LINE_AUTO_SIZE_STEP.sp
    )
}

private const val ONE_LINE_AUTO_SIZE_STEP = 0.25f

/** How far one-line text shrinks at most: by this share of its size. */
private const val ONE_LINE_SHRINK = 0.4f

/**
 * For a single word in one of four pills across the page ("Material", "Accented"): at the largest text on the
 * narrowest phone the usual limit left it split ("Mate-"), so it may shrink further and stay whole.
 */
internal const val ONE_WORD_PILL_SHRINK = 0.6f

/**
 * A selector's label (a profile chip, a design pill): one line, shrinking to fit ([oneLineAutoSize]). Where even its
 * smallest size overflows the line, as at the largest text in a narrow chip, it wraps between its words instead
 * ([WholeWordText]) rather than be cut off or spill over the chip's outline. Where
 * even a single word can't fit whole (five profile chips on the narrowest phone at the largest text), it shows
 * [shortText] instead ("1" for "Profile 1"), still read out as [text].
 */
@Composable
internal fun OneLineLabel(
    text: String,
    style: TextStyle,
    fontWeight: FontWeight,
    modifier: Modifier = Modifier,
    shortText: String? = null,
    /** Show [shortText] as soon as the label needs a second line, for a chip too short to hold two. */
    shortWhenWrapped: Boolean = false
) {
    var wraps by remember(text, style) { mutableStateOf(false) }
    var short by remember(text, style) { mutableStateOf(false) }
    val wrapped = style.copy(fontWeight = fontWeight, textAlign = TextAlign.Center)
    if (short && shortText != null) {
        Text(
            shortText,
            style = wrapped,
            maxLines = 1,
            modifier = modifier.semantics { contentDescription = text }
        )
    } else if (wraps) {
        WholeWordText(
            text,
            style = wrapped,
            modifier = modifier,
            onTextLayout = { if (shortText != null && splitsAWord(text, it)) short = true }
        )
    } else {
        Text(
            text,
            style = style,
            fontWeight = fontWeight,
            maxLines = 1,
            autoSize = oneLineAutoSize(style),
            onTextLayout = {
                if (it.hasVisualOverflow) {
                    wraps = true
                    if (shortWhenWrapped && shortText != null) short = true
                }
            },
            modifier = modifier
        )
    }
}

/** The smallest size [oneLineAutoSize] shrinks [style]'s text to. */
fun oneLineMinFontSize(style: TextStyle, shrinkBy: Float = ONE_LINE_SHRINK): TextUnit {
    val step = ONE_LINE_AUTO_SIZE_STEP
    val max = style.fontSize.value
    return (max - kotlin.math.floor(max * shrinkBy / step) * step).sp
}

/**
 * A title and what trails it (a value, a reset button): side by side, the trailing part at the end, when both fit
 * at their full size; otherwise the trailing part on its own line under the title. Unlike a flow row, the trailing
 * part is always measured against the whole row, never squeezed into what's left beside the title.
 */
@Composable
internal fun TitleWithTrailing(content: @Composable () -> Unit) {
    Layout(content = content, modifier = Modifier.fillMaxWidth()) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        // Measured once, at the row's full width: never squeezed into the space beside the title.
        val trailing = measurables.getOrNull(1)?.measure(loose)
        val trailingWidth = trailing?.width ?: 0
        val gap = 8.dp.roundToPx()
        val sideBySide = trailing == null || measurables[0].maxIntrinsicWidth(loose.maxHeight) + gap + trailingWidth <= constraints.maxWidth
        val title = measurables[0].measure(
            if (sideBySide && trailing != null) loose.copy(maxWidth = (constraints.maxWidth - gap - trailingWidth).coerceAtLeast(0)) else loose
        )
        val width = constraints.maxWidth
        if (sideBySide) {
            val height = maxOf(title.height, trailing?.height ?: 0)
            layout(width, height) {
                title.placeRelative(0, (height - title.height) / 2)
                trailing?.placeRelative(width - trailingWidth, (height - trailing.height) / 2)
            }
        } else {
            // The trailing part on its own line.
            layout(width, title.height + trailing.height) {
                title.placeRelative(0, 0)
                trailing.placeRelative(0, title.height)
            }
        }
    }
}
