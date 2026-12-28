package com.pixel.intelligentsearch.feature.settings

import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.foundation.layout.widthIn
import android.os.SystemClock
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pixel.intelligentsearch.core.performance.ADPFThermalManager
import com.pixel.intelligentsearch.core.ui.rememberPowerSaveMode
import com.pixel.intelligentsearch.feature.search.today.isInViewport
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pixel.intelligentsearch.core.data.settings.SettingKey
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import com.pixel.intelligentsearch.core.data.settings.rememberSetting
import com.pixel.intelligentsearch.core.haptics.PixelHapticEngine
import com.pixel.intelligentsearch.core.haptics.TactileSonicEngine
import com.pixel.intelligentsearch.core.theme.GoogleSansFlex
import com.pixel.intelligentsearch.core.ui.rememberAnimationsEnabled
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import com.pixel.intelligentsearch.core.util.clampSafely

/**
 * Shared 48dp reset icon button for slider and preference controls across Settings.
 * Uses Material's raw IconButton so [performClickHaptic] is the single haptic per tap.
 */
@Composable
internal fun ResetSettingIconButton(
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    // Material's own IconButton with an explicit 48dp touch target around the 20dp icon,
    // and performClickHaptic below is this button's one haptic.
    IconButton(
        onClick = {
            performClickHaptic(context)
            onClick()
        },
        shapes = IconButtonDefaults.shapes(),
        modifier = modifier.size(48.dp)
    ) {
        Icon(
            imageVector = Symbols.Outlined.RestartAlt,
            contentDescription = contentDescription,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp)
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsSliderRow(
    title: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    icon: ImageVector,
    showDivider: Boolean,
    steps: Int = 0,
    onReset: (() -> Unit)? = null,
    /** The value as shown beside the title and read by TalkBack ("8 dp"); without it TalkBack reads a percentage. */
    valueText: ((Float) -> String)? = null
) {
    val inSegmented = LocalInSegmentedCard.current
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .settingHighlightPulse(title)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SliderLeadingIcon(icon)
            Column(modifier = Modifier.weight(1f)) {
                // The value (and reset) sit beside the title when they fit, and move under it when large text or a
                // narrow window leaves no room, so neither is ever clipped (see TitleWithTrailing).
                TitleWithTrailing {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontFamily = GoogleSansFlex,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (valueText != null) {
                            Text(
                                text = valueText(value),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }
                        if (onReset != null) {
                            ResetSettingIconButton(contentDescription = "Reset $title", onClick = onReset)
                        }
                    }
                }
                Android17Slider(
                    value = value,
                    onValueChange = onValueChange,
                    valueRange = valueRange,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    steps = steps,
                    label = title,
                    valueDescription = valueText?.invoke(value) ?: "${value.toInt()}%"
                )
            }
        }
        if (showDivider && !inSegmented) {
            SettingsRowDivider(start = 56.dp)
        }
    }
}

/**
 * A slider block's leading icon and the 16dp gap after it: the same 24dp icon column every settings row has, so a
 * slider's title starts on the same line as the titles of the rows around it.
 */
@Composable
internal fun SliderLeadingIcon(icon: ImageVector) {
    Icon(
        imageVector = icon,
        contentDescription = null, // decorative: the title is right beside it
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(24.dp)
    )
    Spacer(modifier = Modifier.width(16.dp))
}

/** How many "[label] results" a search shows, 1 to 20, on one line: fewer, the count, more, and back to [defaultCount]. */
@Composable
fun ResultsCountSetting(key: SettingKey<Int>, label: String, defaultCount: Int) {
    var count by rememberSetting(key)
    val title = "$label results"
    Row(
        modifier = Modifier.fillMaxWidth().settingHighlightPulse(title).padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SliderLeadingIcon(Symbols.Outlined.ViewAgenda)
        TitleWithTrailing {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                CountButton(Symbols.Outlined.Remove, "Fewer ${label.lowercase()} results", enabled = count > 1) { count-- }
                Text(
                    text = "$count",
                    style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    modifier = Modifier.widthIn(min = 28.dp).semantics {
                        contentDescription = if (count == 1) "1 result" else "$count results"
                        liveRegion = LiveRegionMode.Polite
                    }
                )
                CountButton(Symbols.Outlined.Add, "More ${label.lowercase()} results", enabled = count < 20) { count++ }
                ResetSettingIconButton(contentDescription = "Reset $title", onClick = { count = defaultCount }, modifier = Modifier.width(40.dp))
            }
        }
    }
}

@Composable
private fun CountButton(icon: ImageVector, contentDescription: String, enabled: Boolean, onClick: () -> Unit) {
    val context = LocalContext.current
    IconButton(
        onClick = {
            performClickHaptic(context)
            onClick()
        },
        enabled = enabled,
        shapes = IconButtonDefaults.shapes(),
        modifier = Modifier.width(40.dp).height(48.dp)
    ) {
        Icon(icon, contentDescription = contentDescription, modifier = Modifier.size(20.dp))
    }
}

/** One turn of a slider's wave, and how often it moves on while nobody holds the thumb: 30 times a second. */
private const val WAVE_TURN_NANOS = 2_400_000_000L
private const val WAVE_STEP_NANOS = 33_333_333L

/**
 * Rolls a slider's wave: on every frame during a drag, and [WAVE_STEP_NANOS] apart otherwise, where it looks the same and
 * lets the screen rest in between. The steps are cut from the frame clock, so all the sliders on a page move together.
 */
private suspend fun rollWave(phase: MutableFloatState, dragging: () -> Boolean) {
    val turn = WAVE_TURN_NANOS * (currentCoroutineContext()[MotionDurationScale]?.scaleFactor ?: 1f).toDouble()
    if (turn <= 0.0) return
    var last = Long.MIN_VALUE
    var turned = phase.floatValue / (2.0 * Math.PI)
    while (true) {
        val now = withInfiniteAnimationFrameNanos { frame ->
            if (last != Long.MIN_VALUE) turned = (turned + (frame - last) / turn) % 1.0
            last = frame
            phase.floatValue = (turned * 2.0 * Math.PI).toFloat()
            frame
        }
        if (!dragging()) delay((WAVE_STEP_NANOS - now % WAVE_STEP_NANOS) / 1_000_000L)
    }
}

@Composable
fun Android17Slider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    modifier: Modifier = Modifier,
    steps: Int = 0,
    showTrack: Boolean = true,
    isSquiggly: Boolean = true,
    /** Accessible name; without it TalkBack announces an unlabeled adjustable. */
    label: String? = null,
    /** What TalkBack reads as the value ("Medium", "5 results"); without it TalkBack reads a percentage of the range. */
    valueDescription: String? = null,
    /** Called once a tap, a drag or an accessibility adjustment has finished setting the value. */
    onValueChangeFinished: (() -> Unit)? = null
) {
    val fraction = ((value - valueRange.start) / (valueRange.endInclusive - valueRange.start)).coerceIn(0f, 1f)

    // With animations turned off the wave is drawn still, and dragging doesn't roll it either.
    val animationsEnabled by rememberAnimationsEnabled()
    val powerSave by rememberPowerSaveMode()
    val thermal by ADPFThermalManager.sharedThermalThrottleLevel.collectAsStateWithLifecycle()
    val windowInfo = LocalWindowInfo.current
    var isResumed by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        isResumed = true
        onPauseOrDispose { isResumed = false }
    }
    var inViewport by remember { mutableStateOf(true) }
    // Kept as State and read only inside the draw phase below: reading it here recomposed the slider (and its
    // semantics and gesture setup) on every frame for as long as the screen was open. Static/trackless, off-screen,
    // backgrounded, Battery Saver, or severely throttled sliders allocate no infinite transition.
    val animateSquiggle = isSquiggly && showTrack && animationsEnabled && isResumed && inViewport &&
        !powerSave && thermal < ADPFThermalManager.ThermalThrottleLevel.SEVERE
    val dragging = remember { mutableStateOf(false) }
    var isDragging by dragging
    val phase = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(animateSquiggle) {
        if (animateSquiggle) rollWave(phase, dragging = { dragging.value }) else phase.floatValue = 0f
    }

    val dragPhaseOffset = remember { mutableFloatStateOf(0f) }

    val activeColor = MaterialTheme.colorScheme.primary
    // Outline, slightly softened: at least 3:1 against the card in both themes, where surfaceVariant all but vanished.
    val inactiveColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.85f)
    val thumbColor = MaterialTheme.colorScheme.primary

    val view = LocalView.current
    val context = LocalContext.current
    val hapticEngine = remember(context) { runCatching { PixelHapticEngine.get(context) }.getOrNull() }

    val stepSize = if (steps > 0) {
        (valueRange.endInclusive - valueRange.start) / (steps + 1)
    } else {
        1.0f
    }

    val currentOnValueChange by rememberUpdatedState(onValueChange)
    val currentOnValueChangeFinished by rememberUpdatedState(onValueChangeFinished)
    val currentValue by rememberUpdatedState(value)

    fun snapValue(rawFraction: Float): Float {
        val raw = valueRange.start + rawFraction * (valueRange.endInclusive - valueRange.start)
        return if (steps > 0 && stepSize > 0f) {
            val stepIndex = Math.round((raw - valueRange.start) / stepSize)
            (valueRange.start + stepIndex * stepSize).coerceIn(valueRange.start, valueRange.endInclusive)
        } else {
            if (valueRange.endInclusive - valueRange.start >= 10f) {
                Math.round(raw).toFloat().coerceIn(valueRange.start, valueRange.endInclusive)
            } else {
                raw.coerceIn(valueRange.start, valueRange.endInclusive)
            }
        }
    }

    var lastSliderHapticMs by remember { mutableLongStateOf(0L) }
    fun processChange(rawFraction: Float) {
        val snapped = snapValue(rawFraction)
        if (snapped != currentValue) {
            if (steps > 0) {
                hapticEngine?.performPredictiveBackHaptic(view)
            } else if (valueRange.endInclusive - valueRange.start >= 10f) {
                val now = SystemClock.uptimeMillis()
                if (now - lastSliderHapticMs >= TactileSonicEngine.SCROLL_DETENT_SPACING_MS) {
                    lastSliderHapticMs = now
                    hapticEngine?.performPredictiveBackHaptic(view)
                }
            }
            currentOnValueChange(snapped)
        }
    }

    // Where along the track a pointer at [x] sits, as a fraction; the thumb's half-width is kept clear at each end.
    fun PointerInputScope.fractionAt(x: Float): Float {
        val thumbW = 6.dp.toPx()
        val trackAvailableWidth = (size.width - thumbW).coerceAtLeast(1f)
        return ((x - thumbW / 2f) / trackAvailableWidth).coerceIn(0f, 1f)
    }

    val fractionState = rememberUpdatedState(fraction)
    val cachedPath = remember { Path() }
    val keyboardFocused = remember { mutableStateOf(false) }
    val thumbWidthDp = animateDpAsState(
        targetValue = if (isDragging && animationsEnabled) 4.dp else 5.dp,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "slider_thumb_w"
    )
    val thumbHeightDp = animateDpAsState(
        targetValue = if (isDragging && animationsEnabled) 40.dp else 36.dp,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "slider_thumb_h"
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(48.dp)
            .onGloballyPositioned { coords ->
                val shows = coords.isInViewport(windowInfo.containerSize)
                if (shows != inViewport) inViewport = shows
            }
            // Left and Right move a focused slider one step, so a keyboard can set what a tap or a drag sets
            // (WCAG 2.1.1). The track isn't mirrored for right-to-left, so Right always raises the value.
            .onFocusChanged { keyboardFocused.value = it.isFocused }
            .focusRing(RoundedCornerShape(12.dp)) { keyboardFocused.value }
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                val up = when (event.key) {
                    Key.DirectionRight -> true
                    Key.DirectionLeft -> false
                    else -> return@onKeyEvent false
                }
                val span = valueRange.endInclusive - valueRange.start
                val by = if (steps > 0) stepSize else if (span >= 10f) 1f else span / 20f
                val moved = snapValue(((currentValue + (if (up) by else -by) - valueRange.start) / span).coerceIn(0f, 1f))
                if (moved != currentValue) {
                    currentOnValueChange(moved)
                    currentOnValueChangeFinished?.invoke()
                }
                true
            }
            .focusable()
            .semantics(mergeDescendants = true) {
                if (label != null) contentDescription = label
                if (valueDescription != null) stateDescription = valueDescription
                progressBarRangeInfo = ProgressBarRangeInfo(
                    current = value,
                    range = valueRange,
                    steps = steps
                )
                setProgress { targetValue: Float ->
                    val snapped = snapValue(((targetValue - valueRange.start) / (valueRange.endInclusive - valueRange.start)).coerceIn(0f, 1f))
                    if (snapped != currentValue) {
                        currentOnValueChange(snapped)
                        currentOnValueChangeFinished?.invoke()
                        true
                    } else false
                }
            }
            // A tap or a sideways drag sets the value. The down event is left unconsumed until the drag passes the
            // horizontal touch slop, so a vertical swipe that starts on the slider still scrolls the page.
            .pointerInput(steps, valueRange) {
                detectTapGestures(onTap = {
                    processChange(fractionAt(it.x))
                    currentOnValueChangeFinished?.invoke()
                })
            }
            .pointerInput(steps, valueRange) {
                detectHorizontalDragGestures(
                    onDragStart = {
                        isDragging = true
                        processChange(fractionAt(it.x))
                    },
                    onHorizontalDrag = { change, dragAmount ->
                        change.consume()
                        if (animationsEnabled) dragPhaseOffset.floatValue += dragAmount * 0.04f
                        processChange(fractionAt(change.position.x))
                    },
                    onDragEnd = {
                        isDragging = false
                        currentOnValueChangeFinished?.invoke()
                    },
                    onDragCancel = {
                        isDragging = false
                        currentOnValueChangeFinished?.invoke()
                    }
                )
            },
        contentAlignment = Alignment.CenterStart
    ) {
        Spacer(
            modifier = Modifier
                .fillMaxSize()
                .drawWithCache {
                    val trackHeight = 6.dp.toPx()
                    val activeStroke = Stroke(width = trackHeight, cap = StrokeCap.Round)
                    val baseAmplitude = 3.5.dp.toPx()
                    val waveLength = 32.dp.toPx()
                    val transitionLen = 16.dp.toPx()
                    val thumbTrackGap = 6.dp.toPx()
                    val yDotsOffset = 16.dp.toPx()
                    val stopDotMinSpace = 10.dp.toPx()
                    val stopDotRadius = 2.dp.toPx()
                    val tickRadius = 2.5.dp.toPx()
                    val step = 1.5f
                    val freqStep = step * (2.0 * Math.PI / waveLength)
                    val cosStep = Math.cos(freqStep)
                    val sinStep = Math.sin(freqStep)
                    val activeTickColor = activeColor.copy(alpha = 0.55f)
                    val inactiveTickColor = inactiveColor.copy(alpha = 0.8f)

                    onDrawBehind {
                        val thumbWidth = thumbWidthDp.value.toPx()
                        val thumbHeight = thumbHeightDp.value.toPx()
                        // Material 3 1.5 Expressive slider gap: keeps active and inactive tracks clear of the vertical thumb bar.
                        val halfThumbAndGap = thumbWidth / 2f + thumbTrackGap

                        val thumbX = (fractionState.value * (size.width - thumbWidth) + thumbWidth / 2f)
                            .clampSafely(thumbWidth / 2f, size.width - thumbWidth / 2f)
                        val centerY = size.height / 2f
                        val yDots = centerY + yDotsOffset
                        val effectivePhase = phase.floatValue + dragPhaseOffset.floatValue
                        val activeEnd = (thumbX - halfThumbAndGap).coerceAtLeast(0f)
                        val inactiveStart = (thumbX + halfThumbAndGap).coerceAtMost(size.width)

                        // Draw active track
                        if (showTrack) {
                            if (isSquiggly) {
                                if (activeEnd > 2f) {
                                    cachedPath.rewind()
                                    cachedPath.moveTo(0f, centerY)
                                    var x = 0f
                                    // Exact angle-addition recurrence in Double: 1 sin/cos per frame instead of ~700.
                                    val startAngle = -effectivePhase.toDouble()
                                    var sinVal = Math.sin(startAngle)
                                    var cosVal = Math.cos(startAngle)
                                    while (x <= activeEnd) {
                                        // Smooth envelope tapering at track start (0) and activeEnd
                                        val envLeft = if (x < transitionLen) {
                                            val t = (x / transitionLen).coerceIn(0f, 1f)
                                            t * t * (3f - 2f * t)
                                        } else 1f

                                        val distToEnd = activeEnd - x
                                        val envRight = if (distToEnd < transitionLen) {
                                            val t = (distToEnd / transitionLen).coerceIn(0f, 1f)
                                            t * t * (3f - 2f * t)
                                        } else 1f

                                        val envelope = envLeft * envRight

                                        // Silky unidirectional sine wave without breathing distortion
                                        val wave = sinVal.toFloat()
                                        val y = centerY + wave * baseAmplitude * envelope

                                        cachedPath.lineTo(x, y)
                                        val nextSin = sinVal * cosStep + cosVal * sinStep
                                        val nextCos = cosVal * cosStep - sinVal * sinStep
                                        sinVal = nextSin
                                        cosVal = nextCos
                                        x += step
                                    }
                                    cachedPath.lineTo(activeEnd, centerY)

                                    drawPath(
                                        path = cachedPath,
                                        color = activeColor,
                                        style = activeStroke
                                    )
                                }
                            } else {
                                if (activeEnd > 1f) {
                                    drawLine(
                                        color = activeColor,
                                        start = Offset(0f, centerY),
                                        end = Offset(activeEnd, centerY),
                                        strokeWidth = trackHeight,
                                        cap = StrokeCap.Round
                                    )
                                }
                            }

                            // Draw inactive track (Straight line with M3 1.5 stop indicator dot at end)
                            if (inactiveStart < size.width - 1f) {
                                drawLine(
                                    color = inactiveColor,
                                    start = Offset(inactiveStart, centerY),
                                    end = Offset(size.width, centerY),
                                    strokeWidth = trackHeight,
                                    cap = StrokeCap.Round
                                )
                                if (size.width - inactiveStart > stopDotMinSpace) {
                                    drawCircle(
                                        color = activeColor,
                                        radius = stopDotRadius,
                                        center = Offset(size.width - stopDotRadius, centerY)
                                    )
                                }
                            }
                        }

                        // Draw tick marks (dots underneath track aligned with steps)
                        if (steps > 0) {
                            val segments = steps + 1
                            val availableWidth = size.width - thumbWidth
                            val startX = thumbWidth / 2f

                            for (i in 0..segments) {
                                val cx = startX + i * (availableWidth / segments)
                                drawCircle(
                                    color = if (cx <= thumbX + 1f) activeTickColor else inactiveTickColor,
                                    radius = tickRadius,
                                    center = Offset(cx, yDots)
                                )
                            }
                        }

                        // Draw thumb (vertical pill)
                        drawRoundRect(
                            color = thumbColor,
                            topLeft = Offset(thumbX - thumbWidth / 2f, centerY - thumbHeight / 2f),
                            size = Size(thumbWidth, thumbHeight),
                            cornerRadius = CornerRadius(thumbWidth / 2f)
                        )
                    }
                }
        )
    }
}
