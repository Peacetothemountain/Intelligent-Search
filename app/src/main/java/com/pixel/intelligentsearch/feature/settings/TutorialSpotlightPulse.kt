package com.pixel.intelligentsearch.feature.settings

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import com.pixel.intelligentsearch.core.ui.rememberAnimationsEnabled

/**
 * Modernized Material 3 Expressive Fluid Spotlight Pulse Ring.
 * Utilizes a hardware-accelerated GraphicsLayer to isolate continuous GPU rasterization,
 * preventing CPU recomposition invalidation loops and delivering 120 FPS fluid multi-harmonic waves.
 */
@Composable
internal fun FluidSpotlightPulseRing(
    targetCenter: Offset,
    targetRadius: Float,
    primaryColor: Color,
    tertiaryColor: Color,
    modifier: Modifier = Modifier,
    shouldAnimate: Boolean = true
) {
    val animate by rememberAnimationsEnabled()
    if (!animate || !shouldAnimate) {
        // Animations off or backgrounded/throttled: the resting frame, the focal ring and its glow, still.
        val still = remember { mutableFloatStateOf(1f) }
        PulseRingCanvas(targetCenter, targetRadius, primaryColor, tertiaryColor, still, still, still, modifier)
        return
    }
    val infiniteTransition = rememberInfiniteTransition(label = "fluid_pulse_transition")

    val rippleWave1 = infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1600, easing = CubicBezierEasing(0.2f, 0.0f, 0.2f, 1.0f)),
            repeatMode = RepeatMode.Restart
        ),
        label = "ripple1"
    )

    val rippleWave2 = infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = 1600,
                delayMillis = 800,
                easing = CubicBezierEasing(0.2f, 0.0f, 0.2f, 1.0f)
            ),
            repeatMode = RepeatMode.Restart
        ),
        label = "ripple2"
    )

    val breathingFactor = infiniteTransition.animateFloat(
        initialValue = 1f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "breathing"
    )
    PulseRingCanvas(targetCenter, targetRadius, primaryColor, tertiaryColor, rippleWave1, rippleWave2, breathingFactor, modifier)
}

/** The ring drawn at the waves' [rippleWave1], [rippleWave2] and [breathingFactor]; a wave at 1 has faded out. */
@Composable
private fun PulseRingCanvas(
    targetCenter: Offset,
    targetRadius: Float,
    primaryColor: Color,
    tertiaryColor: Color,
    rippleWave1: State<Float>,
    rippleWave2: State<Float>,
    breathingFactor: State<Float>,
    modifier: Modifier
) {
    val auraColors = remember(primaryColor) {
        listOf(
            primaryColor.copy(alpha = 0.25f),
            primaryColor.copy(alpha = 0.08f),
            Color.Transparent
        )
    }

    Spacer(
        modifier = modifier
            .fillMaxSize()
            // Hardware RenderNode isolation (default CompositingStrategy.Auto — no BlendMode or group alpha needs Offscreen FBO)
            .graphicsLayer {}
            .drawWithCache {
                val strokeBaseWidth = 3.dp.toPx()
                val minWaveStroke = 1.dp.toPx()
                val anchorStroke = Stroke(width = strokeBaseWidth)
                val baseAuraRadius = (targetRadius * 1.5f).coerceAtLeast(1f)
                val auraBrush = Brush.radialGradient(
                    colors = auraColors,
                    center = targetCenter,
                    radius = baseAuraRadius
                )
                val wavePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    style = android.graphics.Paint.Style.STROKE
                }

                onDrawBehind {
                    val breathing = breathingFactor.value
                    val focalRadius = targetRadius * breathing

                    // 1. Soft focal ambient glow aura behind target
                    scale(breathing, breathing, pivot = targetCenter) {
                        drawCircle(
                            brush = auraBrush,
                            center = targetCenter,
                            radius = baseAuraRadius
                        )
                    }

                    // 2. Focal anchor ring with breathing micro-scale
                    drawCircle(
                        color = primaryColor,
                        alpha = 0.88f,
                        radius = focalRadius,
                        center = targetCenter,
                        style = anchorStroke
                    )

                    // 3. Fluid Wave 1 (Primary harmonic wave expanding outward with non-linear dissipation)
                    val p1 = rippleWave1.value
                    val a1 = ((1f - p1) * 0.78f).coerceIn(0f, 1f)
                    if (a1 > 0f) {
                        val r1 = targetRadius + (targetRadius * 0.75f * p1)
                        wavePaint.color = primaryColor.copy(alpha = primaryColor.alpha * a1).toArgb()
                        wavePaint.strokeWidth = (strokeBaseWidth * (1f - p1 * 0.45f)).coerceAtLeast(minWaveStroke)
                        drawIntoCanvas { it.nativeCanvas.drawCircle(targetCenter.x, targetCenter.y, r1, wavePaint) }
                    }

                    // 4. Fluid Wave 2 (Tertiary harmonic chromatic wave staggered by 800ms)
                    val p2 = rippleWave2.value
                    val a2 = ((1f - p2) * 0.65f).coerceIn(0f, 1f)
                    if (a2 > 0f) {
                        val r2 = targetRadius + (targetRadius * 0.75f * p2)
                        wavePaint.color = tertiaryColor.copy(alpha = tertiaryColor.alpha * a2).toArgb()
                        wavePaint.strokeWidth = (strokeBaseWidth * (1f - p2 * 0.45f)).coerceAtLeast(minWaveStroke)
                        drawIntoCanvas { it.nativeCanvas.drawCircle(targetCenter.x, targetCenter.y, r2, wavePaint) }
                    }
                }
            }
    )
}
