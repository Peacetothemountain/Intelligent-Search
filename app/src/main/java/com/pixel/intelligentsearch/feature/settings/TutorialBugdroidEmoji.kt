package com.pixel.intelligentsearch.feature.settings

import com.pixel.intelligentsearch.core.util.isRobolectricTest
import android.content.res.Resources
import android.util.LruCache
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.repeatOnLifecycle
import com.pixel.intelligentsearch.R
import com.pixel.intelligentsearch.core.performance.ADPFThermalManager
import com.pixel.intelligentsearch.core.ui.decodeSampledResource
import com.pixel.intelligentsearch.core.ui.rememberAnimationsEnabled
import com.pixel.intelligentsearch.core.ui.rememberPowerSaveMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.cos
import kotlin.math.sin

@Immutable
private data class BugdroidMascotFrames(
    val balloon: ImageBitmap?,
    val bodyOpen: ImageBitmap?,
    val bodyHalf: ImageBitmap?,
    val bodyBlink: ImageBitmap?
)

/** Bounded cache for decoded Bugdroid mascot frames so repeat tutorial cards never re-decode PNGs. */
private val bugdroidFrameCache = LruCache<Int, BugdroidMascotFrames>(4)

private fun decodeBugdroidFrames(resources: Resources, px: Int): BugdroidMascotFrames {
    bugdroidFrameCache.get(px)?.let { return it }
    val balloon = decodeSampledResource(resources, R.drawable.ic_bugdroid_balloon, px)?.asImageBitmap()
    val open = decodeSampledResource(resources, R.drawable.ic_bugdroid_body, px)?.asImageBitmap()
    val half = decodeSampledResource(resources, R.drawable.ic_bugdroid_body_half, px)?.asImageBitmap() ?: open
    val blink = decodeSampledResource(resources, R.drawable.ic_bugdroid_body_blink, px)?.asImageBitmap() ?: open
    return BugdroidMascotFrames(balloon, open, half, blink).also { bugdroidFrameCache.put(px, it) }
}

/**
 * Official 3D Bugdroid holding a 4-color Google star balloon with expressive breeze physics:
 * The balloon lightly floats and sways organically in the breeze anchored to Bugdroid's hand,
 * while Bugdroid gently hovers up and down with natural eye blinking.
 * High-resolution multi-layer graphicsLayer implementation with zero clipping or rippling.
 */
@Composable
fun AnimatedBugdroidEmoji(
    modifier: Modifier = Modifier
) {
    val resources = androidx.compose.ui.platform.LocalResources.current
    // Each picture is decoded only as large as the mascot is drawn (its 40 dp width), not at its full 418 px.
    val px = with(LocalDensity.current) { MASCOT_WIDTH.roundToPx() }
    val isRobolectric = isRobolectricTest
    val ioDispatcher = if (isRobolectric) Dispatchers.Unconfined else Dispatchers.IO

    val frames by produceState(
        initialValue = bugdroidFrameCache.get(px) ?: BugdroidMascotFrames(null, null, null, null),
        resources, px
    ) {
        if (value.bodyOpen == null && value.balloon == null) {
            value = withContext(ioDispatcher) { decodeBugdroidFrames(resources, px) }
        }
    }

    val animationsEnabled by rememberAnimationsEnabled()
    val powerSave by rememberPowerSaveMode()
    val thermal by ADPFThermalManager.sharedThermalThrottleLevel.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val lifecycleState by lifecycle.currentStateAsState()
    val motionActive = animationsEnabled &&
        !powerSave &&
        thermal < ADPFThermalManager.ThermalThrottleLevel.SEVERE &&
        lifecycleState.isAtLeast(Lifecycle.State.RESUMED)

    // Both phases stay State and are read only inside graphicsLayer {} below, so the float and sway run
    // in the draw phase instead of recomposing the mascot every frame. Skipped when paused/reduced-motion/hot.
    val hoverPhase: State<Float>
    val breezePhase: State<Float>
    if (motionActive) {
        val infiniteTransition = rememberInfiniteTransition(label = "bugdroid_motion_transition")
        hoverPhase = infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = (Math.PI * 2).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2600, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "hover_phase"
        )
        breezePhase = infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = (Math.PI * 2).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 3800, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "breeze_phase"
        )
    } else {
        hoverPhase = remember { mutableFloatStateOf(0f) }
        breezePhase = remember { mutableFloatStateOf(0f) }
    }

    // 0 = open, 1 = half closed/opening, 2 = fully closed
    var blinkPhase by remember { mutableIntStateOf(0) }

    val blinkEnabled = animationsEnabled && !powerSave && thermal < ADPFThermalManager.ThermalThrottleLevel.SEVERE
    LaunchedEffect(blinkEnabled, lifecycle) {
        if (!blinkEnabled) {
            blinkPhase = 0
            return@LaunchedEffect
        }
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val random = java.util.Random()
            while (true) {
                // Idle interval between blinks: around 3.2 to 4.2 seconds
                delay(3200L + random.nextInt(1000))
                // Natural blink down
                blinkPhase = 1
                delay(35L)
                blinkPhase = 2
                delay(80L)
                blinkPhase = 1
                delay(35L)
                blinkPhase = 0

                // 15% chance of an expressive double-blink matching the settings video
                if (random.nextFloat() < 0.15f) {
                    delay(120L)
                    blinkPhase = 1
                    delay(30L)
                    blinkPhase = 2
                    delay(70L)
                    blinkPhase = 1
                    delay(30L)
                    blinkPhase = 0
                }
            }
        }
    }

    val currentBodyBitmap = when (blinkPhase) {
        1 -> frames.bodyHalf
        2 -> frames.bodyBlink
        else -> frames.bodyOpen
    }

    Box(
        // The default size comes after the caller's modifier, so a size the caller passes wins.
        modifier = modifier.size(width = MASCOT_WIDTH, height = 56.dp),
        contentAlignment = Alignment.Center
    ) {
        // Layer 1: Balloon & String (drawn behind hand, anchored at hand pivot 0.2033f, 0.4455f)
        frames.balloon?.let { balloonBitmap ->
            Image(
                bitmap = balloonBitmap,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                filterQuality = FilterQuality.High,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val breeze = breezePhase.value
                        val bodyHoverPx = sin(hoverPhase.value) * 1.5.dp.toPx()
                        transformOrigin = TransformOrigin(0.2033f, 0.4455f)
                        rotationZ = (sin(breeze) * 3.5f) + (sin(breeze * 0.5f) * 1.2f)
                        translationX = cos(breeze) * 0.8.dp.toPx()
                        translationY = bodyHoverPx + sin(breeze * 1.3f) * 1.0.dp.toPx()
                    }
            )
        }

        // Layer 2: Bugdroid Body (hand grips over string anchor, floating & blinking)
        currentBodyBitmap?.let { bodyBitmap ->
            Image(
                bitmap = bodyBitmap,
                contentDescription = "Bugdroid",
                contentScale = ContentScale.Fit,
                filterQuality = FilterQuality.High,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        translationY = sin(hoverPhase.value) * 1.5.dp.toPx()
                    }
            )
        }
    }
}

/** How wide the mascot is drawn; its pictures are decoded for this, not their full size. */
private val MASCOT_WIDTH = 40.dp
