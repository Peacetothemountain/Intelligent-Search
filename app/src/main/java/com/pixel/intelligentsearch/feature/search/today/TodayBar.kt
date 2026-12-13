package com.pixel.intelligentsearch.feature.search.today

import android.content.Context
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import com.pixel.intelligentsearch.R
import com.pixel.intelligentsearch.core.haptics.PixelHapticEngine
import com.pixel.intelligentsearch.core.theme.GoogleSansFlex
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import com.pixel.intelligentsearch.core.ui.rememberAnimationsEnabled
import com.pixel.intelligentsearch.feature.search.today.cards.grid.EditIcons
import com.pixel.intelligentsearch.feature.settings.FLASH_MILLIS
import com.pixel.intelligentsearch.feature.settings.FlashDecay
import com.pixel.intelligentsearch.feature.settings.IconButton
import com.pixel.intelligentsearch.feature.settings.PILL_HEIGHT
import com.pixel.intelligentsearch.feature.settings.PILL_MARGIN
import com.pixel.intelligentsearch.feature.settings.PILL_SIDE
import com.pixel.intelligentsearch.feature.settings.PILL_TEXT
import com.pixel.intelligentsearch.feature.settings.SEARCH_MILLIS
import com.pixel.intelligentsearch.feature.settings.SearchEasing
import com.pixel.intelligentsearch.feature.settings.bouncyClickable
import com.pixel.intelligentsearch.feature.settings.drawSearchPill
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/*
 * Discover's bar at the bottom of the page, and the button that starts editing it.
 *
 * NG Designs
 */

/** How long the first-run bar stays wide before morphing down to Back and Settings. */
private const val BAR_SHRINK_DELAY_MS = 1_500L

/** The compact bar: Back and Settings, each a 48 dp button 12 dp in from its end. */
private val BAR_COMPACT_WIDTH = 120.dp
private val BAR_BUTTON_INSET = 12.dp
private val BAR_BUTTON = 48.dp

/** Space kept clear at the trailing edge so the immediately-visible [EditButton] never overlaps the first-run bar. */
private val EDIT_BUTTON_RESERVE = 68.dp

private const val BAR_PREFS = "discover_cards"
private const val KEY_BAR_HINT_SHOWN = "bar_hint_shown"

/** Whether the user has already seen the first-run `"Back to Search"` morph on Discover. */
internal fun hasSeenTodayBarHint(context: Context): Boolean =
    context.applicationContext.getSharedPreferences(BAR_PREFS, Context.MODE_PRIVATE)
        .getBoolean(KEY_BAR_HINT_SHOWN, false)

/** Records that the first-run `"Back to Search"` morph has been shown. */
internal fun markTodayBarHintSeen(context: Context) {
    context.applicationContext.getSharedPreferences(BAR_PREFS, Context.MODE_PRIVATE)
        .edit { putBoolean(KEY_BAR_HINT_SHOWN, true) }
}

/**
 * Today's bar at the bottom start: Back and Settings in a compact 120 dp pill immediately on returning visits. On the
 * very first open (tracked in prefs, or overridden via [firstRunMorph]), it briefly introduces `"Back to Search"` for
 * [BAR_SHRINK_DELAY_MS] while staying clear of [EditButton], then morphs cleanly into the compact pill.
 */
@Composable
internal fun TodayBar(
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    firstRunMorph: Boolean? = null
) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val view = LocalView.current
    val animate by rememberAnimationsEnabled()
    val shouldMorph = remember(context, firstRunMorph) { firstRunMorph ?: !hasSeenTodayBarHint(context) }
    val shrink = remember(shouldMorph) { Animatable(if (shouldMorph) 0f else 1f) }
    val landing = remember { Animatable(0f) }
    val tappable by remember(shrink) { derivedStateOf { shrink.value < 0.5f } }
    LaunchedEffect(shouldMorph, animate) {
        if (!shouldMorph) {
            shrink.snapTo(1f)
            return@LaunchedEffect
        }
        delay(BAR_SHRINK_DELAY_MS)
        markTodayBarHintSeen(context)
        if (!animate) {
            shrink.snapTo(1f)
            return@LaunchedEffect
        }
        shrink.animateTo(1f, tween(SEARCH_MILLIS, easing = SearchEasing))
        landing.snapTo(1f)
        landing.animateTo(0f, tween(FLASH_MILLIS, easing = FlashDecay))
    }
    val body = scheme.surfaceVariant
    val light = scheme.primary
    val onPill = scheme.onSurfaceVariant
    val density = LocalDensity.current
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .padding(start = PILL_SIDE, end = PILL_SIDE + EDIT_BUTTON_RESERVE, bottom = PILL_MARGIN)
            .height(PILL_HEIGHT)
    ) {
        val compactPx = with(density) { BAR_COMPACT_WIDTH.toPx() }
        val fullPx = with(density) { maxWidth.toPx() }.coerceAtLeast(compactPx)
        fun edge(s: Float) = fullPx - s * (fullPx - compactPx)
        Box(
            Modifier
                .fillMaxSize()
                .drawBehind {
                    val rtl = layoutDirection == LayoutDirection.Rtl
                    withTransform({
                        if (rtl) scale(-1f, 1f, pivot = Offset(size.width / 2f, size.height / 2f))
                    }) {
                        val s = shrink.value
                        when {
                            s <= 0f -> drawSearchPill(size, 1f, 1f, 0f, body, light, mirrored = false)
                            s < 1f -> {
                                drawRoundRect(
                                    body,
                                    size = Size(compactPx, size.height),
                                    cornerRadius = CornerRadius(size.height / 2f),
                                    alpha = smoothStep(0.6f, 1f, s)
                                )
                                if (fullPx > 0f) drawSearchPill(size, edge(s) / fullPx, 1f, 0f, body, light, mirrored = true)
                            }
                            else -> drawSearchPill(Size(compactPx, size.height), 1f, 1f, landing.value, body, light, mirrored = true)
                        }
                    }
                }
                .then(
                    if (tappable) {
                        Modifier.pointerInput(Unit) {
                            detectTapGestures {
                                PixelHapticEngine.playButtonTap(view.context, view)
                                onBack()
                            }
                        }
                    } else Modifier
                )
        )
        IconButton(
            onClick = onBack,
            shapes = IconButtonDefaults.shapes(),
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = BAR_BUTTON_INSET)
                .size(BAR_BUTTON)
        ) {
            Icon(Symbols.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to Search", tint = onPill)
        }
        Text(
            "Back to Search",
            color = onPill,
            fontSize = PILL_TEXT,
            fontFamily = GoogleSansFlex,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = BAR_BUTTON_INSET + BAR_BUTTON + 4.dp)
                .graphicsLayer { alpha = 1f - smoothStep(0f, 0.35f, shrink.value) }
                .clearAndSetSemantics {}
        )
        IconButton(
            onClick = onOpenSettings,
            shapes = IconButtonDefaults.shapes(),
            modifier = Modifier
                .align(Alignment.CenterStart)
                .offset {
                    val x = edge(shrink.value) - (BAR_BUTTON_INSET + BAR_BUTTON).toPx()
                    IntOffset(x.roundToInt(), 0)
                }
                .size(BAR_BUTTON)
        ) {
            Icon(painterResource(R.drawable.ic_three_bars), contentDescription = "Discover settings", tint = onPill)
        }
    }
}

/**
 * Edit Discover: a compact round button at the bottom right shown immediately on open (no 1.5s delay) and stepping
 * aside while editing.
 */
@Composable
internal fun EditButton(visible: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val animate by rememberAnimationsEnabled()
    val shownState = animateFloatAsState(
        if (visible) 1f else 0f,
        if (animate) spring(dampingRatio = 0.7f, stiffness = 500f) else snap(),
        label = "edit button"
    )
    val mounted by remember(visible, shownState) {
        derivedStateOf { shownState.value > 0f || visible }
    }
    if (!mounted) return
    Box(
        modifier.padding(end = PILL_SIDE, bottom = PILL_MARGIN).height(PILL_HEIGHT),
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier
                .size(56.dp)
                .graphicsLayer {
                    val shown = shownState.value
                    alpha = shown.coerceIn(0f, 1f)
                    val s = 0.7f + 0.3f * shown
                    scaleX = s
                    scaleY = s
                }
                .clip(CircleShape)
                .background(scheme.surfaceVariant)
                .bouncyClickable(shape = CircleShape, onClick = onClick)
                .semantics { contentDescription = "Edit Discover" },
            contentAlignment = Alignment.Center
        ) {
            Icon(EditIcons.Edit, contentDescription = null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(24.dp))
        }
    }
}

/** Hermite smoothing of [x] between [edge0] and [edge1], as the search pill's own. */
private fun smoothStep(edge0: Float, edge1: Float, x: Float): Float {
    val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}
