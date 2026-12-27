package com.pixel.intelligentsearch.feature.gemini

import android.os.Build
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.pixel.intelligentsearch.core.ui.rememberAnimationsEnabled
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import com.pixel.intelligentsearch.feature.settings.bouncyClickable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Plain non-Snapshot touch input holder for [GeminiFloatingPill] so pointer events never trigger
 * Compose recompositions or Snapshot observer writes during 120–240 Hz drags.
 */
private class SettledPillTouchState {
    @Volatile var pointerActive = false
    @Volatile var targetBiasX = 0f
    @Volatile var targetBiasY = 0f
    @Volatile var pendingRipple = 0f

    fun release() {
        pointerActive = false
        targetBiasX = 0f
        targetBiasY = 0f
    }
}


/**
 * Initial 5-control floating Gemini pill (`1927.png`) anchored cleanly above the navigation bar
 * (`56dp` layout track + unbounded `264dp` star crown & `92dp` orb centered on the track so the pill
 * never hovers too high) with Material 3 Expressive spatial-vs-effects decoupled unfurl choreography
 * and a unified vertical emergence baseline across track, buttons, and orb.
 */
@Composable
internal fun GeminiFloatingPill(
    palette: GeminiOverlayPalette,
    orbBloom: () -> Float,
    trackUnfurl: () -> Float,
    innerButtons: () -> Float,
    outerButtons: () -> Float,
    bubbleAppear: () -> Float,
    bubbleWaveStrength: () -> Float,
    bubbleWaveTime: () -> Float,
    morphOut: () -> Float,
    enabled: Boolean,
    swipeEnabled: Boolean,
    onAddClick: () -> Unit,
    onShareScreenClick: () -> Unit,
    onOrbClick: () -> Unit,
    onMicClick: () -> Unit,
    onCloseClick: () -> Unit,
    onSwipeUp: () -> Unit,
    onSwipeDown: () -> Unit,
    floatingLiveAvailable: Boolean = true,
    onOpenCamera: () -> Unit = onShareScreenClick,
    effectsAlpha: () -> Float = { 1f },
    lowPower: Boolean = false
) {
    val animationsEnabled by rememberAnimationsEnabled()
    val lifecycleOwner = LocalLifecycleOwner.current
    val density = LocalDensity.current
    val orbCenterFromBottomPx = with(density) { 54.dp.toPx() }
    val orbTrackRadiusPx = with(density) { 128.dp.toPx() }
    val orbRippleHitRadiusPx = with(density) { 46.dp.toPx() }
    // On API 31–32 (no AGSL), keep settled orb ripple lightweight without driving the heavy CPU dot loop.
    val settledHaloEnabled = animationsEnabled && !lowPower && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    // Interactive Settled Velvet Pill physics (TRUE zero recompositions; 0 Choreographer wakeups at rest):
    // pointer events update plain non-Snapshot fields and ping a conflated Channel that wakes a single
    // long-lived loop only until tilt, ripple, and halo decay cleanly back to zero.
    val touch = remember { SettledPillTouchState() }
    val wakeChannel = remember { Channel<Unit>(Channel.CONFLATED) }
    val orbBiasX = remember { mutableFloatStateOf(0f) }
    val orbBiasY = remember { mutableFloatStateOf(0f) }
    val orbRipple = remember { mutableFloatStateOf(0f) }
    val settledWake = remember { mutableFloatStateOf(0f) }
    val settledClock = remember { mutableFloatStateOf(OPENING_WAVE_SECONDS + 0.05f) }

    LaunchedEffect(enabled) {
        if (!enabled) {
            touch.release()
            wakeChannel.trySend(Unit)
        }
    }

    LaunchedEffect(animationsEnabled, lowPower, settledHaloEnabled, lifecycleOwner) {
        if (!animationsEnabled || lowPower) {
            touch.release()
            touch.pendingRipple = 0f
            orbBiasX.floatValue = 0f
            orbBiasY.floatValue = 0f
            orbRipple.floatValue = 0f
            settledWake.floatValue = 0f
            return@LaunchedEffect
        }

        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (isActive) {
                if (touch.pendingRipple > 0f) {
                    orbRipple.floatValue = max(orbRipple.floatValue, touch.pendingRipple)
                    touch.pendingRipple = 0f
                }
                val needsAnimation = touch.pointerActive ||
                    settledWake.floatValue > 0.004f ||
                    orbRipple.floatValue > 0.004f ||
                    abs(orbBiasX.floatValue) > 0.004f ||
                    abs(orbBiasY.floatValue) > 0.004f
                if (!needsAnimation) {
                    wakeChannel.receive()
                    continue
                }

                var lastNanos = 0L
                while (isActive) {
                    val frameNanos = withFrameNanos { it }
                    val dt = if (lastNanos == 0L) 0.016f
                    else ((frameNanos - lastNanos) * 1e-9f).coerceIn(0.001f, 0.05f)
                    lastNanos = frameNanos

                    if (touch.pendingRipple > 0f) {
                        orbRipple.floatValue = max(orbRipple.floatValue, touch.pendingRipple)
                        touch.pendingRipple = 0f
                    }
                    val active = touch.pointerActive
                    val kBias = 1f - exp(-dt * if (active) 14f else 8f)
                    orbBiasX.floatValue += (touch.targetBiasX - orbBiasX.floatValue) * kBias
                    orbBiasY.floatValue += (touch.targetBiasY - orbBiasY.floatValue) * kBias

                    val targetWake = if (active && settledHaloEnabled) 0.48f else 0f
                    val kWake = 1f - exp(-dt * if (active) 11f else 4.8f)
                    settledWake.floatValue += (targetWake - settledWake.floatValue) * kWake

                    if (orbRipple.floatValue > 0f) {
                        orbRipple.floatValue = (orbRipple.floatValue - dt * 1.85f).coerceAtLeast(0f)
                    }

                    if (settledWake.floatValue > 0.004f) {
                        // Track opening wave cleanly while opening is still visible, then continue
                        // seamlessly past OPENING_WAVE_SECONDS without a handoff jump or wrap pop.
                        if (bubbleAppear() > 0.01f) {
                            settledClock.floatValue = max(OPENING_WAVE_SECONDS + 0.01f, bubbleWaveTime())
                        } else {
                            val nextT = settledClock.floatValue + dt * 0.55f
                            settledClock.floatValue = if (nextT > 600f) OPENING_WAVE_SECONDS + (nextT % OPENING_WAVE_SECONDS) else nextT
                        }
                    }

                    val settled = !active &&
                        touch.pendingRipple <= 0f &&
                        settledWake.floatValue <= 0.004f &&
                        orbRipple.floatValue <= 0.004f &&
                        abs(orbBiasX.floatValue) <= 0.004f &&
                        abs(orbBiasY.floatValue) <= 0.004f
                    if (settled) {
                        orbBiasX.floatValue = 0f
                        orbBiasY.floatValue = 0f
                        orbRipple.floatValue = 0f
                        settledWake.floatValue = 0f
                        break
                    }
                }
            }
        }
    }

    // Outer 216dp container encloses the entire upper star field (182dp above nav bar) and 92dp orb
    // (100dp above nav bar) inside parent bounds — zero clipped bounds or phantom squares above the bubble!
    // Vertical swipe detector sits on this enclosing container so dragging up/down from the pill track,
    // buttons, or orb itself works reliably (never shadowed by child tap handlers).
    Box(
        contentAlignment = Alignment.BottomCenter,
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .height(216.dp)
            .pointerInput(enabled, animationsEnabled, lowPower, orbCenterFromBottomPx, orbTrackRadiusPx, orbRippleHitRadiusPx) {
                if (!enabled || !animationsEnabled || lowPower) {
                    touch.release()
                    wakeChannel.trySend(Unit)
                    return@pointerInput
                }
                try {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val activeChange = event.changes.firstOrNull { it.pressed }
                            if (activeChange != null) {
                                val cx = size.width * 0.5f
                                val cy = size.height - orbCenterFromBottomPx
                                val dx = activeChange.position.x - cx
                                val dy = activeChange.position.y - cy
                                touch.targetBiasX = (dx / orbTrackRadiusPx).coerceIn(-1f, 1f)
                                touch.targetBiasY = (dy / orbTrackRadiusPx).coerceIn(-1f, 1f)
                                val newlyPressed = event.changes.any { it.pressed && !it.previousPressed }
                                if (newlyPressed && hypot(dx, dy) <= orbRippleHitRadiusPx) {
                                    touch.pendingRipple = 1f
                                }
                                touch.pointerActive = true
                                wakeChannel.trySend(Unit)
                            } else if (touch.pointerActive) {
                                touch.release()
                                wakeChannel.trySend(Unit)
                            }
                        }
                    }
                } finally {
                    touch.release()
                    wakeChannel.trySend(Unit)
                }
            }
            .verticalSwipeTrigger(enabled = swipeEnabled, onSwipeUp = onSwipeUp, onSwipeDown = onSwipeDown)
    ) {
        // Layer 1: Gemini sparkle halftone crown behind the stadium glass pill bar so the glass bar
        // naturally occludes anything behind it (zero dot bleed onto the pill top bevel), while NO alpha
        // on graphicsLayer lets the shader handle appear directly with ZERO offscreen square FBO!
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 26.dp)
                .height(56.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .wrapContentSize(unbounded = true)
                    .graphicsLayer {
                        val ob = orbBloom()
                        val m = morphOut().coerceIn(0f, 1f)
                        val sc = (0.72f + 0.28f * ob).coerceAtLeast(0.5f) * (1f - 0.45f * m)
                        scaleX = sc
                        scaleY = sc
                        translationY = (1f - ob) * 12.dp.toPx() + 6.dp.toPx() * m
                        clip = false
                    }
            ) {
                GeminiBubbleRippleField(
                    palette = palette,
                    appear = {
                        val opening = bubbleAppear()
                        val wake = settledWake.floatValue * effectsAlpha().coerceIn(0f, 1f)
                        (max(opening, wake) * (1f - morphOut() * 1.35f)).coerceIn(0f, 1f)
                    },
                    size = 264.dp,
                    orbRimRadius = 41.5.dp,
                    waveStrength = { max(bubbleWaveStrength(), settledWake.floatValue * 0.72f) },
                    time = { if (bubbleAppear() > 0.01f) bubbleWaveTime() else settledClock.floatValue },
                    lowPower = lowPower
                )
            }
        }

        // Layer 2: Sculpted obsidian/porcelain Material You stadium pill track matching the speaking/typing bar.
        // Its width is measured, and only ever scaled by the same amount both ways, so the 28dp end-caps stay perfect
        // circles with crisp velvet bevels while it opens and closes, instead of squashed ellipses.
        val trackScale = { (0.88f + 0.12f * trackUnfurl().coerceIn(0f, 1f)) * (1f - 0.10f * morphOut().coerceIn(0f, 1f)) }
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 26.dp)
                .padding(horizontal = 16.dp)
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .height(56.dp)
                .layout { measurable, constraints ->
                    val u = trackUnfurl().coerceIn(0f, 1.04f)
                    val fullW = constraints.maxWidth
                    val minW = 56.dp.roundToPx().coerceAtMost(fullW)
                    val m = morphOut().coerceIn(0f, 1f)
                    val targetW = if (u >= 0.999f && m == 0f) {
                        fullW
                    } else {
                        // The width it shows at, before the scale below is taken off it again.
                        val shownW = (minW + (fullW - minW) * u) * (1f - 0.25f * m)
                        (shownW / trackScale()).roundToInt().coerceIn(minW, fullW)
                    }
                    val placeable = measurable.measure(constraints.copy(minWidth = targetW, maxWidth = targetW))
                    layout(fullW, placeable.height) {
                        placeable.placeRelative((fullW - placeable.width) / 2, 0)
                    }
                }
                .graphicsLayer {
                    val uClamped = trackUnfurl().coerceIn(0f, 1f)
                    val m = morphOut().coerceIn(0f, 1f)
                    val ob = orbBloom()
                    val ea = effectsAlpha().coerceIn(0f, 1f)
                    scaleX = trackScale()
                    scaleY = scaleX
                    translationY = (1f - ob) * 12.dp.toPx() + 6.dp.toPx() * m
                    alpha = (ea * (uClamped * 2.4f).coerceIn(0f, 1f)) * (1f - m * 1.15f).coerceIn(0f, 1f)
                    clip = false
                }
                .testTag(GEMINI_OVERLAY_PILL_TAG)
                .officialGeminiBarPlate(
                    cornerRadius = 28.dp,
                    alpha = if (palette.isDark) 0.94f else 1f,
                    bevelScale = 0.66f
                )
                .clip(CircleShape)
                .pointerInput(Unit) { detectTapGestures { } }
        )

        // Layer 4a: Four 52dp circular buttons gliding smoothly outward from behind orb inside unfurling track.
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 26.dp)
                .padding(horizontal = 16.dp)
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .height(56.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    GeminiPillCircleButton(
                        icon = GeminiPillPlusIcon,
                        contentDescription = "Open Gemini attachments and tools",
                        palette = palette,
                        enabled = enabled,
                        modifier = Modifier
                            .graphicsLayer {
                                val p = outerButtons()
                                val pClamped = p.coerceIn(0f, 1f)
                                val ob = orbBloom()
                                val ea = effectsAlpha().coerceIn(0f, 1f)
                                val m = morphOut().coerceIn(0f, 1f)
                                val sc = (0.54f + 0.46f * p).coerceAtLeast(0.4f) * (1f - 0.22f * m)
                                scaleX = sc
                                scaleY = sc
                                translationX = 52.dp.toPx() * (1f - p)
                                translationY = (1f - ob) * 12.dp.toPx() + 8.dp.toPx() * m
                                alpha = (ea * (pClamped * 2.2f).coerceIn(0f, 1f)) * (1f - m * 1.65f).coerceIn(0f, 1f)
                            }
                            .testTag(GEMINI_OVERLAY_ADD_TAG),
                        onClick = onAddClick
                    )
                    GeminiPillCircleButton(
                        icon = if (floatingLiveAvailable) ShareScreenIcon else Symbols.Filled.ImageSearch,
                        contentDescription = if (floatingLiveAvailable) "Open Gemini Live" else "Search with Google Lens",
                        palette = palette,
                        enabled = enabled,
                        modifier = Modifier
                            .graphicsLayer {
                                val p = innerButtons()
                                val pClamped = p.coerceIn(0f, 1f)
                                val ob = orbBloom()
                                val ea = effectsAlpha().coerceIn(0f, 1f)
                                val m = morphOut().coerceIn(0f, 1f)
                                val sc = (0.62f + 0.38f * p).coerceAtLeast(0.4f) * (1f - 0.22f * m)
                                scaleX = sc
                                scaleY = sc
                                translationX = 28.dp.toPx() * (1f - p)
                                translationY = (1f - ob) * 12.dp.toPx() + 8.dp.toPx() * m
                                alpha = (ea * (pClamped * 2.2f).coerceIn(0f, 1f)) * (1f - m * 1.65f).coerceIn(0f, 1f)
                            }
                            .testTag(GEMINI_OVERLAY_SHARE_SCREEN_TAG),
                        onClick = if (floatingLiveAvailable) onShareScreenClick else onOpenCamera
                    )
                }

                Spacer(modifier = Modifier.weight(1f))

                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    GeminiPillCircleButton(
                        icon = GeminiPillMicIcon,
                        contentDescription = "Speak to Gemini",
                        palette = palette,
                        enabled = enabled,
                        modifier = Modifier
                            .graphicsLayer {
                                val p = innerButtons()
                                val pClamped = p.coerceIn(0f, 1f)
                                val ob = orbBloom()
                                val ea = effectsAlpha().coerceIn(0f, 1f)
                                val m = morphOut().coerceIn(0f, 1f)
                                val sc = (0.62f + 0.38f * p).coerceAtLeast(0.4f) * (1f - 0.22f * m)
                                scaleX = sc
                                scaleY = sc
                                translationX = -28.dp.toPx() * (1f - p)
                                translationY = (1f - ob) * 12.dp.toPx() + 8.dp.toPx() * m
                                alpha = (ea * (pClamped * 2.2f).coerceIn(0f, 1f)) * (1f - m * 1.65f).coerceIn(0f, 1f)
                            }
                            .testTag(GEMINI_OVERLAY_MIC_TAG),
                        onClick = onMicClick
                    )
                    GeminiPillCircleButton(
                        icon = GeminiCloseIcon,
                        contentDescription = "Close Gemini overlay",
                        palette = palette,
                        enabled = enabled,
                        modifier = Modifier
                            .graphicsLayer {
                                val p = outerButtons()
                                val pClamped = p.coerceIn(0f, 1f)
                                val ob = orbBloom()
                                val ea = effectsAlpha().coerceIn(0f, 1f)
                                val m = morphOut().coerceIn(0f, 1f)
                                val sc = (0.54f + 0.46f * p).coerceAtLeast(0.4f) * (1f - 0.22f * m)
                                scaleX = sc
                                scaleY = sc
                                translationX = -52.dp.toPx() * (1f - p)
                                translationY = (1f - ob) * 12.dp.toPx() + 8.dp.toPx() * m
                                alpha = (ea * (pClamped * 2.2f).coerceIn(0f, 1f)) * (1f - m * 1.65f).coerceIn(0f, 1f)
                            }
                            .testTag(GEMINI_OVERLAY_CLOSE_TAG),
                        onClick = onCloseClick
                    )
                }
            }
        }

        // Layer 4b: Sculpted 92dp Material You glass orb sitting 100% inside the 216dp container
        // (bottom = 8dp -> center = 54dp above nav bar, exact match to pill track!). Fade handled
        // natively inside GeminiGlowingOrb's shader so ZERO offscreen square alpha layer is allocated.
        GeminiGlowingOrb(
            palette = palette,
            orbSize = 92.dp,
            appear = {
                val ea = effectsAlpha().coerceIn(0f, 1f)
                val ob = orbBloom().coerceIn(0f, 1f)
                val m = morphOut().coerceIn(0f, 1f)
                (ea * (ob * 2.5f).coerceIn(0f, 1f)) * (1f - m).coerceIn(0f, 1f)
            },
            waveStrength = bubbleWaveStrength,
            time = bubbleWaveTime,
            touchBiasX = { orbBiasX.floatValue },
            touchBiasY = { orbBiasY.floatValue },
            tapRipple = { orbRipple.floatValue },
            enabled = enabled,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 8.dp)
                .graphicsLayer {
                    val ob = orbBloom()
                    val m = morphOut().coerceIn(0f, 1f)
                    val sc = (0.38f + 0.62f * ob).coerceAtLeast(0.1f) * (1f - 0.62f * m)
                    scaleX = sc
                    scaleY = sc
                    translationY = (1f - ob) * 12.dp.toPx() + 8.dp.toPx() * m
                    clip = false
                }
                .testTag(GEMINI_OVERLAY_ORB_TAG),
            onClick = onOrbClick
        )
    }
}

/** One 52dp circular Material You pill action button matching the speaking/typing bar glass plate (`2020.png`). */
@Composable
private fun GeminiPillCircleButton(
    icon: ImageVector,
    contentDescription: String,
    palette: GeminiOverlayPalette,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(52.dp)
            .officialGeminiBarPlate(
                cornerRadius = 26.dp,
                alpha = if (palette.isDark) 0.96f else 1f,
                bevelScale = 0.52f
            )
            .semantics {
                this.contentDescription = contentDescription
                role = Role.Button
            }
            .then(
                if (enabled) Modifier.bouncyClickable(shape = CircleShape, role = Role.Button, onClick = onClick)
                else Modifier
            )
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = palette.buttonIcon,
            modifier = Modifier.size(25.dp)
        )
    }
}
