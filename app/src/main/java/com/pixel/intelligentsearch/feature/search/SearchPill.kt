package com.pixel.intelligentsearch.feature.search

import com.pixel.intelligentsearch.core.ui.AppIconResult
import com.pixel.intelligentsearch.feature.settings.bouncyClickable
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import com.pixel.intelligentsearch.core.ui.icons.filled.*
import com.pixel.intelligentsearch.core.ui.icons.automirrored.filled.*
import com.pixel.intelligentsearch.core.ui.icons.rounded.*
import com.pixel.intelligentsearch.core.ui.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pixel.intelligentsearch.core.data.*
import com.pixel.intelligentsearch.core.theme.GoogleSansFlex
import com.pixel.intelligentsearch.core.ui.expressive.ExpressiveMotionTokens
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** The app icon's size in a quick-app pill at full [SearchPill] scale. */
internal val QuickAppIconSize = 22.dp

/** Test tag on a quick-app pill's icon. */
internal const val QUICK_APP_ICON_TAG = "quick_app_icon"

private val REST_PILL_SHAPE = RoundedCornerShape(24.dp)

@Composable
fun SearchPill(iconRes: Int? = null, iconBitmap: AppIconResult? = null, title: String, scale: Float = 1f, launchIcon: LaunchIconTarget? = null, onClick: () -> Unit) {
    val hPadding = (12 * scale).dp
    val vPadding = (8 * scale).dp
    val iconSize = QuickAppIconSize * scale
    val textSize = (14 * scale).sp

    val interactionSource = remember { MutableInteractionSource() }
    var isPressed by remember { mutableStateOf(false) }
    var morphRadiusDp by remember { mutableFloatStateOf(24f) }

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
            if (nowPressed != isPressed) {
                isPressed = nowPressed
                val target = if (nowPressed) 12f else 24f
                val cornerAnim = anim ?: Animatable(morphRadiusDp).also { anim = it }
                animJob?.cancel()
                animJob = launch {
                    cornerAnim.animateTo(target, ExpressiveMotionTokens.morphSpring()) {
                        morphRadiusDp = value
                    }
                    morphRadiusDp = target
                }
            }
        }
    }

    val shape = if (morphRadiusDp == 24f) REST_PILL_SHAPE else RoundedCornerShape(morphRadiusDp.coerceAtLeast(0f).dp)

    Row(
        modifier = Modifier
            .padding(end = (8 * scale).dp)
            .graphicsLayer {
                this.shape = shape
                clip = true
            }
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = if (isPressed) 0.65f else 0.4f), shape)
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = if (isPressed) 0.35f else 0.15f), shape)
            .bouncyClickable(interactionSource = interactionSource, onClick = onClick)
            .padding(horizontal = hPadding, vertical = vPadding),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (iconBitmap != null) {
            Image(
                bitmap = iconBitmap.bitmap,
                contentDescription = null,
                modifier = Modifier.size(iconSize).testTag(QUICK_APP_ICON_TAG).launchIcon(launchIcon),
                colorFilter = if (iconBitmap.isMonochrome) androidx.compose.ui.graphics.ColorFilter.tint(MaterialTheme.colorScheme.onSurfaceVariant) else null
            )
        } else if (iconRes != null) {
            Image(painter = painterResource(id = iconRes), contentDescription = null, modifier = Modifier.size(iconSize).testTag(QUICK_APP_ICON_TAG).launchIcon(launchIcon))
        }
        Spacer(modifier = Modifier.width((8 * scale).dp))
        Text(
            text = title,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = textSize,
            fontWeight = FontWeight.Medium,
            fontFamily = GoogleSansFlex
        )
    }
}
