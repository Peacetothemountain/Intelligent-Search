package com.pixel.intelligentsearch.feature.search.today

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.pixel.intelligentsearch.core.haptics.PixelHapticEngine
import com.pixel.intelligentsearch.core.system.ComesBackContext
import com.pixel.intelligentsearch.core.system.WaitsForPermissionGrant
import com.pixel.intelligentsearch.core.ui.rememberAnimationsEnabled
import com.pixel.intelligentsearch.core.util.findActivity
import com.pixel.intelligentsearch.feature.search.rememberGlanceNow
import com.pixel.intelligentsearch.feature.settings.bouncyClickable
import kotlin.math.hypot

/** Material's emphasized curves, for the page opening out of its button and closing back into it (and its cards' motion). */
internal val EmphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
private val EmphasizedAccelerate = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)
private const val OPEN_MS = 560
private const val CLOSE_MS = 380

/**
 * The Today page over the search panel, open while [isOpen], opening out of its button in the search bar ([origin], in
 * the window's coordinates) as a growing circle and closing back into it (at once with animations off). Back closes it.
 */
@Composable
internal fun TodayLayer(
    isOpen: () -> Boolean,
    closesAtOnce: () -> Boolean,
    origin: () -> Offset,
    hiddenApps: Set<String>,
    recentSearches: List<String>,
    onClose: () -> Unit,
    onSearch: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onOccludedChanged: (Boolean) -> Unit = {},
    animateOpenFromClosed: Boolean = false
) {
    val open = isOpen()
    val animate by rememberAnimationsEnabled()
    val reveal = remember { Animatable(if (open && !animateOpenFromClosed) 1f else 0f) }
    val revealed by remember { derivedStateOf { reveal.value > 0f } }
    val occluded by remember { derivedStateOf { reveal.value >= 0.999f } }
    val currentOnOccludedChanged by rememberUpdatedState(onOccludedChanged)
    val fullyOccluded = open && occluded
    LaunchedEffect(fullyOccluded) {
        currentOnOccludedChanged(fullyOccluded)
    }
    DisposableEffect(Unit) {
        onDispose { currentOnOccludedChanged(false) }
    }
    var layerTopLeft by remember { mutableStateOf(Offset.Zero) }
    val weatherCache = remember { TodayWeatherCache() }
    val cachedSources = remember { arrayOfNulls<TodaySources>(1) }

    LaunchedEffect(open, animate) {
        val spec = when {
            !animate || (!open && closesAtOnce()) -> snap()
            open -> tween(OPEN_MS, easing = EmphasizedDecelerate)
            else -> tween<Float>(CLOSE_MS, easing = EmphasizedAccelerate)
        }
        reveal.animateTo(if (open) 1f else 0f, spec)
    }
    val view = LocalView.current
    BackHandler(enabled = open) {
        PixelHapticEngine.playButtonTap(view.context, view)
        onClose()
    }

    val revealShape = remember { CircleReveal() }
    Box(Modifier.fillMaxSize().onGloballyPositioned { layerTopLeft = it.positionInRoot() }) {
        if (open || revealed) {
            val context = LocalContext.current
            val sources = LocalTodaySources.current
                ?: cachedSources[0]
                ?: AndroidTodaySources(context).also { cachedSources[0] = it }
            val comesBack = remember(context) {
                (context.findActivity() as? WaitsForPermissionGrant)?.let { ComesBackContext(context, it) } ?: context
            }
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val progress = reveal.value
                        if (progress < 1f) {
                            val from = origin()
                            val center = if (from != Offset.Unspecified) from - layerTopLeft else Offset(size.width * 0.1f, size.height - 40.dp.toPx())
                            val far = hypot(maxOf(center.x, size.width - center.x), maxOf(center.y, size.height - center.y))
                            revealShape.center = center
                            revealShape.radius = far * progress
                            shape = revealShape
                            clip = true
                        } else {
                            clip = false
                        }
                    }
            ) {
                CompositionLocalProvider(LocalTodaySources provides sources, LocalContext provides comesBack) {
                    SharedLoops(active = open) {
                        TodayPage(
                            active = open,
                            hiddenApps = hiddenApps,
                            recentSearches = recentSearches,
                            onBack = onClose,
                            onSearch = onSearch,
                            onOpenSettings = onOpenSettings,
                            weatherCache = weatherCache
                        )
                    }
                }
            }
        }
    }
}

/** A circle of [radius] around [center], the Today page's edge as it opens out of its button. */
private class CircleReveal : Shape {
    var center: Offset = Offset.Zero
    var radius: Float = 0f
    private val path = Path()

    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        path.rewind()
        path.addOval(Rect(center, radius))
        return Outline.Generic(path)
    }
}

/**
 * Today's button in the search bar, to the left of the lens: the sun on its arc ([TodayIcon]), placed by the time of
 * day and rising to it as the search opens, at 30 dp (a little larger than the lens beside it) in the bar's icon weight and color.
 */
@Composable
internal fun TodayBarButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val now = rememberGlanceNow(60_000L)
    val animate by rememberAnimationsEnabled()
    Box(
        modifier = modifier
            .size(48.dp)
            .clip(CircleShape)
            .semantics { contentDescription = "Discover" }
            .bouncyClickable(shape = CircleShape, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        TodayIcon(
            hour = hourOfDay(now),
            color = MaterialTheme.colorScheme.onSurface,
            rise = animate,
            modifier = Modifier.size(30.dp)
        )
    }
}
