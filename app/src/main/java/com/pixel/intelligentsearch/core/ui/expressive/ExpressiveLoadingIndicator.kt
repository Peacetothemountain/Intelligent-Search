package com.pixel.intelligentsearch.core.ui.expressive

import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.WavyProgressIndicatorDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.pixel.intelligentsearch.core.ui.rememberAnimationsEnabled

/**
 * Material 3 1.5 Expressive wavy circular loading indicator.
 * Respects Android's Remove Animations setting by flattening wave amplitude to zero when motion is disabled.
 */
@Composable
fun ExpressiveLoadingIndicator(
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = WavyProgressIndicatorDefaults.trackColor,
    strokeWidth: Dp? = null,
    wavelength: Dp = WavyProgressIndicatorDefaults.CircularWavelength
) {
    val animationsEnabled by rememberAnimationsEnabled()
    val density = LocalDensity.current
    val stroke = if (strokeWidth != null) {
        Stroke(width = with(density) { strokeWidth.toPx() }, cap = StrokeCap.Round)
    } else {
        WavyProgressIndicatorDefaults.circularIndicatorStroke
    }
    val trackStroke = if (strokeWidth != null) {
        Stroke(width = with(density) { strokeWidth.toPx() }, cap = StrokeCap.Round)
    } else {
        WavyProgressIndicatorDefaults.circularTrackStroke
    }
    CircularWavyProgressIndicator(
        modifier = modifier,
        color = color,
        trackColor = trackColor,
        stroke = stroke,
        trackStroke = trackStroke,
        amplitude = if (animationsEnabled) 1f else 0f,
        wavelength = wavelength,
        waveSpeed = if (animationsEnabled) wavelength else 0.dp
    )
}
