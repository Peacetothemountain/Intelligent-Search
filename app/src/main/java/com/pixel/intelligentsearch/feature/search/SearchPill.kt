package com.pixel.intelligentsearch.feature.search

import com.pixel.intelligentsearch.core.ui.AppIconResult
import com.pixel.intelligentsearch.feature.settings.bouncyClickable
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.foundation.Image
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pixel.intelligentsearch.core.theme.GoogleSansFlex
import com.pixel.intelligentsearch.core.ui.expressive.ExpressiveMotionTokens
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** The app icon's size in a quick-app pill at full [SearchPill] scale. */
internal val QuickAppIconSize = 22.dp

/** Test tag on a quick-app pill's icon. */
internal const val QUICK_APP_ICON_TAG = "quick_app_icon"

private val REST_PILL_SHAPE = RoundedCornerShape(24.dp)

/**
 * Draw/layer-only holder for [SearchPill]'s press corner morph so animated spring frames invalidate only the
 * graphicsLayer/draw phases with zero 120Hz [RoundedCornerShape] recompositions.
 */
private class PillMorphState {
    var radiusDp by mutableFloatStateOf(24f)
    var pressed by mutableStateOf(false)
    private var lastRadius = 24f
    private var cachedShape: RoundedCornerShape = REST_PILL_SHAPE

    fun currentShape(): RoundedCornerShape {
        val r = radiusDp.coerceAtLeast(0f)
        if (r == 24f) return REST_PILL_SHAPE
        if (r == lastRadius) return cachedShape
        lastRadius = r
        return RoundedCornerShape(r.dp).also { cachedShape = it }
    }
}

@Composable
fun SearchPill(iconRes: Int? = null, iconBitmap: AppIconResult? = null, title: String, scale: Float = 1f, launchIcon: LaunchIconTarget? = null, onClick: () -> Unit) {
    val hPadding = (12 * scale).dp
    val vPadding = (8 * scale).dp
    val iconSize = QuickAppIconSize * scale
    val textSize = (14 * scale).sp

    val interactionSource = remember { MutableInteractionSource() }
    val morph = remember { PillMorphState() }

    // Single collector with lazy Animatable allocated only on first press: idle pills on cold overlay open
    // allocate zero Animatable / Channel / SideEffect / SpringSpec state and reuse REST_PILL_SHAPE.
    LaunchedEffect(interactionSource) {
        var pressCount = 0
        var anim: Animatable<Float, AnimationVector1D>? = null
        var animJob: Job? = null
        interactionSource.interactions.collect { interaction ->
            when (interaction) {
                is PressInteraction.Press -> pressCount++
                is PressInteraction.Release, is PressInteraction.Cancel -> pressCount = (pressCount - 1).coerceAtLeast(0)
                else -> return@collect
            }
            val nowPressed = pressCount > 0
            if (nowPressed != morph.pressed) {
                morph.pressed = nowPressed
                val target = if (nowPressed) 12f else 24f
                val cornerAnim = anim ?: Animatable(morph.radiusDp).also { anim = it }
                animJob?.cancel()
                animJob = launch {
                    cornerAnim.animateTo(target, ExpressiveMotionTokens.morphSpring()) {
                        morph.radiusDp = value
                    }
                    morph.radiusDp = target
                }
            }
        }
    }

    val surfaceVariant = MaterialTheme.colorScheme.surfaceVariant
    val outline = MaterialTheme.colorScheme.outline
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant

    Row(
        modifier = Modifier
            .padding(end = (8 * scale).dp)
            .graphicsLayer {
                shape = morph.currentShape()
                clip = true
            }
            .drawBehind {
                val rPx = morph.radiusDp.coerceAtLeast(0f).dp.toPx().coerceAtMost(size.minDimension / 2f)
                val pressed = morph.pressed
                drawRoundRect(
                    color = surfaceVariant.copy(alpha = if (pressed) 0.65f else 0.4f),
                    cornerRadius = CornerRadius(rPx, rPx)
                )
                val strokePx = 1.dp.toPx()
                val half = strokePx / 2f
                val strokeRadius = (rPx - half).coerceAtLeast(0f)
                drawRoundRect(
                    color = outline.copy(alpha = if (pressed) 0.35f else 0.15f),
                    topLeft = Offset(half, half),
                    size = Size((size.width - strokePx).coerceAtLeast(0f), (size.height - strokePx).coerceAtLeast(0f)),
                    cornerRadius = CornerRadius(strokeRadius, strokeRadius),
                    style = Stroke(width = strokePx)
                )
            }
            .bouncyClickable(interactionSource = interactionSource, onClick = onClick)
            .padding(horizontal = hPadding, vertical = vPadding),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (iconBitmap != null) {
            Image(
                bitmap = iconBitmap.bitmap,
                contentDescription = null,
                modifier = Modifier.size(iconSize).testTag(QUICK_APP_ICON_TAG).launchIcon(launchIcon),
                colorFilter = if (iconBitmap.isMonochrome) ColorFilter.tint(onSurfaceVariant) else null
            )
        } else if (iconRes != null) {
            Image(painter = painterResource(id = iconRes), contentDescription = null, modifier = Modifier.size(iconSize).testTag(QUICK_APP_ICON_TAG).launchIcon(launchIcon))
        }
        Spacer(modifier = Modifier.width((8 * scale).dp))
        Text(
            text = title,
            color = onSurfaceVariant,
            fontSize = textSize,
            fontWeight = FontWeight.Medium,
            fontFamily = GoogleSansFlex
        )
    }
}
