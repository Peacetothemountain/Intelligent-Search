package com.pixel.intelligentsearch.core.ui

import android.content.ClipData
import com.pixel.intelligentsearch.core.theme.raisedContainer
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import com.pixel.intelligentsearch.core.ui.icons.Icons
import com.pixel.intelligentsearch.core.ui.icons.automirrored.filled.ArrowForward
import com.pixel.intelligentsearch.core.ui.icons.automirrored.filled.MenuBook
import com.pixel.intelligentsearch.core.ui.icons.filled.AccessTime
import com.pixel.intelligentsearch.core.ui.icons.filled.Calculate
import com.pixel.intelligentsearch.core.ui.icons.filled.CalendarMonth
import com.pixel.intelligentsearch.core.ui.icons.filled.Check
import com.pixel.intelligentsearch.core.ui.icons.filled.ContentCopy
import com.pixel.intelligentsearch.core.ui.icons.filled.Language
import com.pixel.intelligentsearch.core.ui.icons.filled.SyncAlt
import com.pixel.intelligentsearch.core.ui.icons.filled.WbSunny
import com.pixel.intelligentsearch.core.ui.icons.outlined.Info
import com.pixel.intelligentsearch.core.ui.icons.outlined.Storage
import com.pixel.intelligentsearch.core.ui.icons.outlined.Wifi
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pixel.intelligentsearch.core.haptics.TactileSonicEngine
import com.pixel.intelligentsearch.core.theme.GoogleSansFlex
import com.pixel.intelligentsearch.core.ui.expressive.ExpressiveCornerTokens
import com.pixel.intelligentsearch.core.ui.expressive.ExpressiveMotionTokens
import com.pixel.intelligentsearch.core.ui.expressive.SquircleShape
import kotlinx.coroutines.delay

/**
 * Pixel Native OneBox Cards.
 * Indistinguishable from Google Search and Pixel Launcher instant answer modules,
 * adhering to Android 18 / Material 3 Expressive guidelines with continuous squircle curvature,
 * fluid color transitions, tactile sensory feedback, dynamic LTPO display frame pacing,
 * chromatic dual-tone border illumination, and 2.5D specular top reflections.
 */

internal val DefaultOneBoxPadding = PaddingValues(20.dp)

/**
 * Reusable Material 3 Expressive squircle card container for OneBox modules.
 * Supports both static cards and interactive clickable cards with dynamic 120Hz LTPO frame pacing,
 * micro-press scale, elevation depth shift, chromatic lighting borders, and specular top sheens.
 */
@Composable
internal fun ExpressiveOneBoxCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    cornerRadius: Dp = ExpressiveCornerTokens.ExtraLarge,
    containerColor: Color = MaterialTheme.colorScheme.raisedContainer,
    borderColor: Color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
    pressedBorderColor: Color? = null,
    idleElevation: Dp = 2.dp,
    pressedElevation: Dp = 6.dp,
    contentPadding: PaddingValues = DefaultOneBoxPadding,
    content: @Composable BoxScope.() -> Unit
) {
    val cardShape = remember(cornerRadius) {
        if (cornerRadius == ExpressiveCornerTokens.ExtraLarge) ExpressiveCornerTokens.ShapeExtraLarge
        else SquircleShape(cornerRadius)
    }

    if (onClick == null) {
        val restingBorderColor = borderColor.copy(alpha = 0.20f)
        Box(
            modifier = modifier
                .fillMaxWidth()
                .graphicsLayer {
                    shadowElevation = idleElevation.toPx()
                    shape = cardShape
                    clip = true
                }
                .background(containerColor, cardShape)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(contentPadding),
                content = content
            )
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .border(1.dp, restingBorderColor, cardShape)
            )
        }
        return
    }

    val context = LocalContext.current
    val view = LocalView.current
    val sensoryEngine = remember(context) { TactileSonicEngine.get(context) }

    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    LaunchedEffect(isPressed) {
        if (isPressed) {
            sensoryEngine.tick(view)
            WindowFramePacing.setDynamicLtpoPacing(view, isMoving = true)
            try {
                kotlinx.coroutines.awaitCancellation()
            } finally {
                // On release, and also if the card leaves mid-press, so the window never stays at high refresh.
                WindowFramePacing.setDynamicLtpoPacing(view, isMoving = false)
            }
        }
    }

    val currentOnClick by rememberUpdatedState(onClick)

    val scaleState = animateFloatAsState(
        targetValue = if (isPressed) ExpressiveMotionTokens.PRESS_SCALE_CARD else 1.0f,
        animationSpec = if (isPressed) {
            ExpressiveMotionTokens.Effects.FastSpatial()
        } else {
            ExpressiveMotionTokens.Spatial.ExpressiveDefault()
        },
        label = "oneBoxCard_press_scale"
    )

    val elevationState = animateDpAsState(
        targetValue = if (isPressed) pressedElevation else idleElevation,
        animationSpec = ExpressiveMotionTokens.criticallyDampedSpring(),
        label = "oneBoxCard_elevation"
    )

    val resolvedPressedBorderColor = pressedBorderColor ?: MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
    val animatedBorderColorState = animateColorAsState(
        targetValue = if (isPressed) {
            resolvedPressedBorderColor.copy(alpha = 0.50f)
        } else {
            borderColor.copy(alpha = 0.20f)
        },
        animationSpec = ExpressiveMotionTokens.Effects.ExpressiveDefault(),
        label = "oneBoxCard_border_color"
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                val s = scaleState.value
                scaleX = s
                scaleY = s
                shadowElevation = elevationState.value.toPx()
                shape = cardShape
                clip = true
            }
            .background(containerColor, cardShape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = {
                    if (ClickDebouncer.canClick(120L)) {
                        sensoryEngine.click(view)
                        currentOnClick()
                    }
                }
            )
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(contentPadding),
            content = content
        )
        AnimatedCardBorder(
            shape = cardShape,
            colorState = animatedBorderColorState,
            modifier = Modifier.matchParentSize()
        )
    }
}

/**
 * Isolated 1 dp border overlay using Compose's standard [Modifier.border] so rounded-corner anti-aliasing matches
 * `Surface(border = ...)` bit-for-bit while keeping card content out of border-color animation recompositions.
 */
@Composable
internal fun AnimatedCardBorder(
    shape: Shape,
    colorState: State<Color>,
    modifier: Modifier = Modifier
) {
    Box(modifier = modifier.border(1.dp, colorState.value, shape))
}

/**
 * Modern Material 3 Expressive Animated Copy Chip.
 * Transitions smoothly with spring physics between the idle copy state and the confirmed
 * "Copied" state, triggering tactile sonic feedback, frame rate pacing, and adhering to Android 13+ clipboard standards.
 */
@Composable
fun AnimatedCopyChip(
    textToCopy: String,
    modifier: Modifier = Modifier,
    label: String = "Copy",
    copiedLabel: String = "Copied",
    clipLabel: String = "Search Result"
) {
    var isCopied by remember(textToCopy) { mutableStateOf(false) }
    val context = LocalContext.current
    val view = LocalView.current
    val sensoryEngine = remember(context) { TactileSonicEngine.get(context) }

    LaunchedEffect(isCopied, textToCopy) {
        if (isCopied) {
            WindowFramePacing.setDynamicLtpoPacing(view, isMoving = true)
            try {
                // Release high-refresh pacing once the entrance spring settles instead of pinning 120 Hz for 2 s.
                delay(300L)
                WindowFramePacing.setDynamicLtpoPacing(view, isMoving = false)
                delay(1700L)
                isCopied = false
            } finally {
                // Also runs if the card leaves composition mid-delay, so the view never stays at high refresh.
                WindowFramePacing.setDynamicLtpoPacing(view, isMoving = false)
            }
        }
    }

    val animatedContainerColorState = animateColorAsState(
        targetValue = if (isCopied) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
        animationSpec = ExpressiveMotionTokens.Effects.ExpressiveDefault(),
        label = "copyChipContainerColor"
    )

    val animatedContentColorState = animateColorAsState(
        targetValue = if (isCopied) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
        animationSpec = ExpressiveMotionTokens.Effects.ExpressiveDefault(),
        label = "copyChipContentColor"
    )

    val animatedBorderColorState = animateColorAsState(
        targetValue = if (isCopied) MaterialTheme.colorScheme.primary.copy(alpha = 0.55f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
        animationSpec = ExpressiveMotionTokens.Effects.ExpressiveDefault(),
        label = "copyChipBorderColor"
    )

    // Defer color-state reads into CopyChipShell and leaf Text/Icon scopes so color animation frames never
    // recompose AnimatedCopyChip or either AnimatedContent subtree.
    CopyChipShell(
        containerColorState = animatedContainerColorState,
        contentColorState = animatedContentColorState,
        borderColorState = animatedBorderColorState,
        onClick = {
            if (textToCopy.isBlank()) return@CopyChipShell
            if (tryCopyAnswerText(context, textToCopy, clipLabel)) {
                isCopied = true
                sensoryEngine.click(view)
            }
        },
        label = {
            AnimatedContent(
                targetState = isCopied,
                transitionSpec = {
                    (fadeIn(ExpressiveMotionTokens.Effects.FastSpatial()) + scaleIn(ExpressiveMotionTokens.Spatial.FastSpatial(), initialScale = 0.85f))
                        .togetherWith(fadeOut(ExpressiveMotionTokens.Effects.FastSpatial()) + scaleOut(ExpressiveMotionTokens.Spatial.FastSpatial(), targetScale = 0.85f))
                },
                label = "copyChipLabelAnimation"
            ) { copied ->
                CopyChipLabelText(
                    text = if (copied) copiedLabel else label,
                    colorState = animatedContentColorState
                )
            }
        },
        leadingIcon = {
            AnimatedContent(
                targetState = isCopied,
                transitionSpec = {
                    (fadeIn(ExpressiveMotionTokens.Effects.FastSpatial()) + scaleIn(ExpressiveMotionTokens.Spatial.FastSpatial(), initialScale = 0.8f))
                        .togetherWith(fadeOut(ExpressiveMotionTokens.Effects.FastSpatial()) + scaleOut(ExpressiveMotionTokens.Spatial.FastSpatial(), targetScale = 0.8f))
                },
                label = "copyChipIconAnimation"
            ) { copied ->
                CopyChipLeadingIcon(
                    imageVector = if (copied) Icons.Default.Check else Icons.Default.ContentCopy,
                    colorState = animatedContentColorState
                )
            }
        },
        modifier = modifier.semantics {
            liveRegion = LiveRegionMode.Polite
            role = Role.Button
            contentDescription = if (isCopied) "$clipLabel copied" else "Copy $clipLabel"
        }
    )
}

@Composable
private fun CopyChipShell(
    containerColorState: State<Color>,
    contentColorState: State<Color>,
    borderColorState: State<Color>,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    leadingIcon: @Composable () -> Unit,
    modifier: Modifier = Modifier
) {
    val borderColor = borderColorState.value
    val contentColor = contentColorState.value
    val chipBorder = remember(borderColor) { BorderStroke(1.dp, borderColor) }
    AssistChip(
        onClick = onClick,
        label = label,
        leadingIcon = leadingIcon,
        shape = ExpressiveCornerTokens.ShapeFull,
        colors = AssistChipDefaults.assistChipColors(
            containerColor = containerColorState.value,
            labelColor = contentColor,
            leadingIconContentColor = contentColor
        ),
        border = chipBorder,
        modifier = modifier
    )
}

@Composable
private fun CopyChipLabelText(text: String, colorState: State<Color>) {
    Text(
        text = text,
        fontFamily = GoogleSansFlex,
        fontWeight = FontWeight.Medium,
        color = colorState.value,
        // The chip's own description says it in full ("Copy Calculation"); TalkBack reads it once.
        modifier = Modifier.clearAndSetSemantics {}
    )
}

@Composable
private fun CopyChipLeadingIcon(imageVector: ImageVector, colorState: State<Color>) {
    Icon(
        imageVector = imageVector,
        contentDescription = null,
        tint = colorState.value,
        modifier = Modifier.size(16.dp)
    )
}

@Composable
fun MathResultOneBox(
    expression: String,
    result: String,
    modifier: Modifier = Modifier,
    onOpenCalculator: (() -> Unit)? = null,
    /** What "ans" stands for in [expression] ("ans = 55"), when it is used there. */
    ansLine: String? = null,
    /** Results kept from earlier sums, newest first; a tap hands one to [onEarlier] to go into what is being typed. */
    earlier: List<String> = emptyList(),
    onEarlier: ((index: Int) -> Unit)? = null
) {
    val context = LocalContext.current
    val view = LocalView.current
    val sensoryEngine = remember(context) { TactileSonicEngine.get(context) }
    val calcChipShape = remember { ExpressiveCornerTokens.ShapeFull }
    val calcChipBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
    val calcChipBorder = remember(calcChipBorderColor) {
        BorderStroke(1.dp, calcChipBorderColor)
    }

    ExpressiveOneBoxCard(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        cornerRadius = ExpressiveCornerTokens.ExtraLarge,
        containerColor = MaterialTheme.colorScheme.raisedContainer,
        borderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
        idleElevation = 2.dp,
        contentPadding = DefaultOneBoxPadding
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = expression,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontFamily = GoogleSansFlex,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .background(
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                            shape = ExpressiveCornerTokens.ShapeFull
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Calculate,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            if (ansLine != null) {
                Text(
                    text = ansLine,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontFamily = GoogleSansFlex,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = "= $result",
                fontSize = 32.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                fontFamily = GoogleSansFlex,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(modifier = Modifier.height(16.dp))

            // Flows onto a second line when both chips don't fit (narrow phones, large text) instead of squeezing one.
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically
            ) {
                AnimatedCopyChip(
                    textToCopy = result,
                    label = "Copy",
                    copiedLabel = "Copied",
                    clipLabel = "Calculation"
                )

                if (onOpenCalculator != null) {
                    AssistChip(
                        onClick = {
                            sensoryEngine.click(view)
                            onOpenCalculator()
                        },
                        label = {
                            Text(
                                "Open Calculator",
                                fontFamily = GoogleSansFlex,
                                fontWeight = FontWeight.Medium
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.Calculate,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        shape = calcChipShape,
                        colors = AssistChipDefaults.assistChipColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            labelColor = MaterialTheme.colorScheme.onSurface,
                            leadingIconContentColor = MaterialTheme.colorScheme.primary
                        ),
                        border = calcChipBorder
                    )
                }
            }

            if (earlier.isNotEmpty() && onEarlier != null) {
                Spacer(modifier = Modifier.height(12.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                Spacer(modifier = Modifier.height(4.dp))
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    itemVerticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "EARLIER",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontFamily = GoogleSansFlex,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.8.sp
                    )
                    earlier.forEachIndexed { index, number ->
                        AssistChip(
                            onClick = {
                                sensoryEngine.click(view)
                                onEarlier(index)
                            },
                            // Read once, as the chip's description says it ("Use earlier result 55").
                            label = { Text(number, fontFamily = GoogleSansFlex, fontWeight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.clearAndSetSemantics {}) },
                            shape = calcChipShape,
                            colors = AssistChipDefaults.assistChipColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                labelColor = MaterialTheme.colorScheme.onSurface
                            ),
                            border = calcChipBorder,
                            modifier = Modifier.semantics { contentDescription = "Use earlier result $number" }
                        )
                    }
                }
            }
        }
    }
}

/**
 * A unit or currency conversion. [ratesLabel], for currencies, says where the rates come from; [header] names the
 * kind of answer above it, and [clipLabel] names what the Copy chip copies.
 */
@Composable
fun ConversionOneBox(
    conversionText: String,
    modifier: Modifier = Modifier,
    ratesLabel: String? = null,
    header: String = "UNIT CONVERSION",
    clipLabel: String = "Unit Conversion"
) {
    ExpressiveOneBoxCard(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        cornerRadius = ExpressiveCornerTokens.ExtraLarge,
        containerColor = MaterialTheme.colorScheme.raisedContainer,
        borderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
        idleElevation = 2.dp,
        contentPadding = DefaultOneBoxPadding
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .background(
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                            shape = ExpressiveCornerTokens.ShapeFull
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.SyncAlt,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = header,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontFamily = GoogleSansFlex,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.8.sp
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Whole, however large the text: it wraps between words, shrinking where a word wouldn't fit, rather than be
            // cut off after two lines (the largest text and display size cut the result, or lost it).
            WholeWordText(
                text = conversionText,
                style = androidx.compose.material3.LocalTextStyle.current.merge(
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontFamily = GoogleSansFlex
                )
            )

            if (ratesLabel != null) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = ratesLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontFamily = GoogleSansFlex,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            AnimatedCopyChip(
                textToCopy = conversionText,
                label = "Copy",
                copiedLabel = "Copied",
                clipLabel = clipLabel
            )
        }
    }
}

@Composable
fun DictionaryOneBox(
    word: String,
    providerName: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val iconShape = remember { ExpressiveCornerTokens.ShapeMedium }

    ExpressiveOneBoxCard(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        cornerRadius = ExpressiveCornerTokens.ExtraLarge,
        containerColor = MaterialTheme.colorScheme.raisedContainer,
        borderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
        pressedBorderColor = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.55f),
        idleElevation = 2.dp,
        pressedElevation = 6.dp,
        contentPadding = DefaultOneBoxPadding
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .background(
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        shape = iconShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.MenuBook,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onTertiaryContainer,
                    modifier = Modifier.size(24.dp)
                )
            }

            Spacer(modifier = Modifier.width(16.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "DICTIONARY",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.tertiary,
                    fontFamily = GoogleSansFlex,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.8.sp
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = word.replaceFirstChar { it.uppercase() },
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontFamily = GoogleSansFlex,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Tap for definitions on $providerName",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontFamily = GoogleSansFlex,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
fun UrlNavigationOneBox(
    url: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val cleanUrl = remember(url) {
        url.removePrefix("http://").removePrefix("https://").removeSuffix("/")
    }
    val iconShape = remember { ExpressiveCornerTokens.ShapeMedium }

    ExpressiveOneBoxCard(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        cornerRadius = ExpressiveCornerTokens.ExtraLarge,
        containerColor = MaterialTheme.colorScheme.raisedContainer,
        borderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
        pressedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.55f),
        idleElevation = 2.dp,
        pressedElevation = 6.dp,
        contentPadding = DefaultOneBoxPadding
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .background(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = iconShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Language,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(26.dp)
                )
            }

            Spacer(modifier = Modifier.width(16.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "WEBSITE",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontFamily = GoogleSansFlex,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.8.sp
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = cleanUrl,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontFamily = GoogleSansFlex,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Tap to open website",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontFamily = GoogleSansFlex,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

private enum class OneBoxThemeContainer {
    Primary, Secondary, Tertiary
}

private data class OneBoxCategoryConfig(
    val icon: ImageVector,
    val containerType: OneBoxThemeContainer,
    val label: String
)

/**
 * Copies an answer's [text]. From Android 13 the system shows what was copied itself; before that a toast names it
 * with [clipLabel] ("Address copied").
 */
fun copyAnswerText(context: Context, text: String, clipLabel: String) {
    tryCopyAnswerText(context, text, clipLabel)
}

private fun tryCopyAnswerText(context: Context, text: String, clipLabel: String): Boolean = try {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    if (clipboard == null) {
        try {
            Toast.makeText(context.applicationContext, "Couldn’t copy.", Toast.LENGTH_SHORT).show()
        } catch (_: Throwable) {}
        false
    } else {
        clipboard.setPrimaryClip(ClipData.newPlainText(clipLabel, text))
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            Toast.makeText(context.applicationContext, "$clipLabel copied", Toast.LENGTH_SHORT).show()
        }
        true
    }
} catch (e: Throwable) {
    android.util.Log.e("OneBoxCards", "Failed to set primary clip", e)
    try {
        Toast.makeText(context.applicationContext, "Couldn’t copy.", Toast.LENGTH_SHORT).show()
    } catch (_: Throwable) {}
    false
}

@Composable
fun TimeWeatherOneBox(
    title: String,
    subtitle: String,
    iconType: String,
    modifier: Modifier = Modifier,
    /** What the card's end shows: an arrow where a tap opens something, a copy symbol where it copies, or nothing. */
    trailingIcon: ImageVector? = Icons.AutoMirrored.Filled.ArrowForward,
    /** Null for a card a tap does nothing on (no network address to copy). */
    onClick: (() -> Unit)?
) {
    val isWeather = iconType == "weather"
    val isTime = iconType == "time"
    // A date answer's title is a full date ("Sunday, January 17, 2027"), which needs room for two lines.
    val isDate = iconType == "date"

    val categoryConfig = remember(iconType) {
        when {
            isWeather -> OneBoxCategoryConfig(
                icon = Icons.Default.WbSunny,
                containerType = OneBoxThemeContainer.Tertiary,
                label = "WEATHER"
            )
            isTime -> OneBoxCategoryConfig(
                icon = Icons.Default.AccessTime,
                containerType = OneBoxThemeContainer.Secondary,
                label = "TIME"
            )
            isDate -> OneBoxCategoryConfig(
                icon = Icons.Default.CalendarMonth,
                containerType = OneBoxThemeContainer.Secondary,
                label = "DATE"
            )
            iconType == "storage" -> OneBoxCategoryConfig(
                icon = Icons.Outlined.Storage,
                containerType = OneBoxThemeContainer.Secondary,
                label = "PHONE STORAGE"
            )
            iconType == "ip" -> OneBoxCategoryConfig(
                icon = Icons.Outlined.Wifi,
                containerType = OneBoxThemeContainer.Secondary,
                label = "LOCAL NETWORK ADDRESS"
            )
            else -> OneBoxCategoryConfig(
                icon = Icons.Outlined.Info,
                containerType = OneBoxThemeContainer.Primary,
                label = "RANDOM"
            )
        }
    }

    val iconBoxBg = when (categoryConfig.containerType) {
        OneBoxThemeContainer.Tertiary -> MaterialTheme.colorScheme.tertiaryContainer
        OneBoxThemeContainer.Secondary -> MaterialTheme.colorScheme.secondaryContainer
        OneBoxThemeContainer.Primary -> MaterialTheme.colorScheme.primaryContainer
    }
    val iconTint = when (categoryConfig.containerType) {
        OneBoxThemeContainer.Tertiary -> MaterialTheme.colorScheme.onTertiaryContainer
        OneBoxThemeContainer.Secondary -> MaterialTheme.colorScheme.onSecondaryContainer
        OneBoxThemeContainer.Primary -> MaterialTheme.colorScheme.onPrimaryContainer
    }
    val categoryColor = when (categoryConfig.containerType) {
        OneBoxThemeContainer.Tertiary -> MaterialTheme.colorScheme.tertiary
        OneBoxThemeContainer.Secondary -> MaterialTheme.colorScheme.secondary
        OneBoxThemeContainer.Primary -> MaterialTheme.colorScheme.primary
    }

    val iconShape = remember { ExpressiveCornerTokens.ShapeMedium }

    ExpressiveOneBoxCard(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        cornerRadius = ExpressiveCornerTokens.ExtraLarge,
        containerColor = MaterialTheme.colorScheme.raisedContainer,
        borderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
        pressedBorderColor = categoryColor.copy(alpha = 0.55f),
        idleElevation = 2.dp,
        pressedElevation = 6.dp,
        contentPadding = DefaultOneBoxPadding
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .background(
                        color = iconBoxBg,
                        shape = iconShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = categoryConfig.icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(26.dp)
                )
            }

            Spacer(modifier = Modifier.width(16.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = categoryConfig.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = categoryColor,
                    fontFamily = GoogleSansFlex,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.8.sp
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = title,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontFamily = GoogleSansFlex,
                    // A long (IPv6) network address needs a second line, as a full date does.
                    maxLines = if (isDate || iconType == "ip") 2 else 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontFamily = GoogleSansFlex,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (trailingIcon != null) {
                Icon(
                    imageVector = trailingIcon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}
