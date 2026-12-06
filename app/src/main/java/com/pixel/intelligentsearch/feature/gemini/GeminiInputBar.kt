package com.pixel.intelligentsearch.feature.gemini

import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.maxLengthTrim
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.pixel.intelligentsearch.core.ai.AiAnswerState
import com.pixel.intelligentsearch.core.ai.AiAnswers
import com.pixel.intelligentsearch.core.haptics.PixelHapticEngine
import com.pixel.intelligentsearch.core.ui.expressive.ExpressiveLoadingIndicator
import com.pixel.intelligentsearch.core.ui.rememberAnimationsEnabled
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import com.pixel.intelligentsearch.feature.settings.TextButton
import com.pixel.intelligentsearch.feature.settings.bouncyClickable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch


/**
 * Floating second pill (`[↑] Share screen with Live`) docked 12dp above the left edge of the
 * official Voice and Ask Gemini bars (`nat_over_settings.png`, `zoom_share_screen_chip.png`).
 * Uses `bevelScale = 0.58f` before [bouncyClickable] so its obsidian bevel & ambient shadow
 * stay silky and proportioned to `48dp` height, gliding smoothly upward from behind the bar!
 */
@Composable
internal fun ShareScreenWithLivePill(
    isDark: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val animationsEnabled by rememberAnimationsEnabled()
    val chipAppear = remember { Animatable(if (animationsEnabled) 0f else 1f) }
    val chipInteractive by remember { derivedStateOf { chipAppear.value >= 0.5f } }
    LaunchedEffect(animationsEnabled) {
        if (!animationsEnabled) {
            chipAppear.snapTo(1f)
        } else {
            delay(120L)
            chipAppear.animateTo(1f, tween(durationMillis = 240, easing = EmphasizedDecelerate))
        }
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .graphicsLayer {
                val p = chipAppear.value
                alpha = p.coerceIn(0f, 1f)
                translationY = (1f - p) * 28.dp.toPx()
                val sc = 0.94f + 0.06f * p
                scaleX = sc
                scaleY = sc
                clip = false
            }
            .height(48.dp)
            .testTag(GEMINI_OVERLAY_SHARE_LIVE_CHIP_TAG)
            .officialGeminiBarPlate(
                cornerRadius = 24.dp,
                alpha = if (isDark) 0.94f else 1f,
                bevelScale = 0.58f
            )
            .semantics { role = Role.Button }
            .then(
                if (chipInteractive) Modifier.bouncyClickable(shape = CircleShape, role = Role.Button, onClick = onClick)
                else Modifier
            )
            .padding(start = 14.dp, end = 16.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = ShareScreenIcon,
                contentDescription = null,
                tint = scheme.onSurface,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = "Share screen with Live",
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontSize = 14.sp,
                    lineHeight = 18.sp,
                    letterSpacing = 0.sp,
                    fontWeight = FontWeight.Normal
                ),
                color = scheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** Reusable rounded clip shape swapped in ping-pong slots inside graphicsLayer to avoid per-frame allocations. */
private class DynamicPlateClipShape : Shape {
    var radiusDp: Dp = Dp.Unspecified

    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val raw = if (radiusDp == Dp.Unspecified) 0f else with(density) { radiusDp.toPx() }
        val r = raw.coerceIn(0f, minOf(size.width, size.height) * 0.5f)
        return Outline.Rounded(RoundRect(0f, 0f, size.width, size.height, CornerRadius(r, r)))
    }
}

private fun Modifier.dynamicFillMaxWidth(maxWidth: State<Dp>): Modifier = layout { measurable, constraints ->
    val capPx = maxWidth.value.roundToPx().coerceAtLeast(0)
    val wrappedMaxW = if (constraints.hasBoundedWidth) {
        capPx.coerceIn(constraints.minWidth, constraints.maxWidth)
    } else {
        capPx.coerceAtLeast(constraints.minWidth)
    }
    val placeable = measurable.measure(constraints.copy(minWidth = wrappedMaxW, maxWidth = wrappedMaxW))
    layout(placeable.width, placeable.height) {
        placeable.placeRelative(0, 0)
    }
}

private fun Modifier.dynamicPadding(horizontal: State<Dp>, top: Dp, bottom: Dp): Modifier = layout { measurable, constraints ->
    val hPx = horizontal.value.roundToPx()
    val topPx = top.roundToPx()
    val bottomPx = bottom.roundToPx()
    val totalH = hPx * 2
    val totalV = topPx + bottomPx
    val placeable = measurable.measure(constraints.offset(-totalH, -totalV))
    layout(
        width = constraints.constrainWidth(placeable.width + totalH),
        height = constraints.constrainHeight(placeable.height + totalV)
    ) {
        placeable.placeRelative(hPx, topPx)
    }
}

private fun Modifier.dynamicVerticalPadding(top: State<Dp>, bottom: State<Dp>): Modifier = layout { measurable, constraints ->
    val topPx = top.value.roundToPx()
    val bottomPx = bottom.value.roundToPx()
    val totalV = topPx + bottomPx
    val placeable = measurable.measure(constraints.offset(vertical = -totalV))
    layout(
        width = constraints.constrainWidth(placeable.width),
        height = constraints.constrainHeight(placeable.height + totalV)
    ) {
        placeable.placeRelative(0, topPx)
    }
}

private fun Modifier.dynamicWidth(width: State<Dp>): Modifier = layout { measurable, constraints ->
    val wPx = width.value.roundToPx().coerceIn(constraints.minWidth, constraints.maxWidth)
    val placeable = measurable.measure(constraints.copy(minWidth = wPx, maxWidth = wPx))
    layout(placeable.width, placeable.height) {
        placeable.placeRelative(0, 0)
    }
}

/**
 * Isolated zero-child backdrop so animating [cornerRadiusState] updates [officialGeminiBarPlate]
 * without recomposing [AskBarUpperContent], [BasicTextField], or the persistent control row.
 */
@Composable
private fun OfficialBarPlateBackdrop(
    cornerRadiusState: State<Dp>,
    alpha: Float,
    bevelScale: Float,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.officialGeminiBarPlate(
            cornerRadius = cornerRadiusState.value,
            alpha = alpha,
            bevelScale = bevelScale
        )
    )
}

/**
 * Unified in-place morphing Gemini Input Bar (`VoiceBar` <-> resting single-row `AskBar` <->
 * expanded typing `AskBar`) + docked `"Share screen with Live"` second pill:
 * - Exact native Pixel 11 Pro XL widths (`494dp` compact/voice -> `542dp` expanded typing bar)
 * - Rock-steady `16dp` horizontal inner padding across all 3 modes (zero icon jitter!)
 * - Bare speaking-mouth icon (`GeminiLiveIcon`) on `VoiceBar` — ZERO circle behind it!
 * - True-speech-gated 11-dot voice equalizer waiting calmly on `3.2dp` circular dots until speech
 */
@Composable
internal fun UnifiedGeminiInputBar(
    isVoiceMode: Boolean,
    isAskBarExpandedProvider: () -> Boolean,
    isSheetOpen: Boolean,
    palette: GeminiOverlayPalette,
    isListeningProvider: () -> Boolean,
    isSpeechActiveProvider: () -> Boolean,
    voiceLevel: () -> Float,
    liveTranscriptProvider: () -> String,
    promptTextProvider: () -> String,
    attachmentProvider: () -> GeminiAttachment?,
    answerStateProvider: () -> AiAnswerState?,
    statusMessageProvider: () -> String?,
    autoFocusAskBarProvider: () -> Boolean,
    onPromptChange: (String) -> Unit,
    onSubmitPrompt: () -> Unit,
    onExpandAskBar: () -> Unit,
    onAddClick: () -> Unit,
    onMicClick: () -> Unit,
    onShareScreenClick: () -> Unit,
    onLiveClick: () -> Unit,
    onClearAttachment: () -> Unit,
    onCopyAnswer: (String) -> Unit,
    onContinueInGemini: (String) -> Unit,
    onSwipeDown: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val animationsEnabled by rememberAnimationsEnabled()
    val barHandleColor = scheme.onSurfaceVariant.copy(alpha = if (palette.isDark) 0.42f else 0.38f)
    val isCompactAskBar by remember(
        isVoiceMode,
        isAskBarExpandedProvider,
        promptTextProvider,
        attachmentProvider,
        answerStateProvider,
        statusMessageProvider
    ) {
        derivedStateOf {
            !isVoiceMode &&
                !isAskBarExpandedProvider() &&
                promptTextProvider().isEmpty() &&
                attachmentProvider() == null &&
                answerStateProvider() == null &&
                statusMessageProvider().isNullOrBlank()
        }
    }
    val isSingleRowBar = isVoiceMode || isCompactAskBar

    val barAnimDuration = if (animationsEnabled) 220 else 0
    val cornerRadiusState = animateDpAsState(
        targetValue = if (isSingleRowBar) 40.dp else 28.dp,
        animationSpec = tween(durationMillis = barAnimDuration, easing = EmphasizedDecelerate),
        label = "gemini_bar_corner"
    )
    val horizontalPadState = animateDpAsState(
        targetValue = if (isSingleRowBar) 10.dp else 8.dp,
        animationSpec = tween(durationMillis = barAnimDuration, easing = EmphasizedDecelerate),
        label = "gemini_bar_hpad"
    )
    // Width cap includes horizontalPad*2 so the actual plate hits exact native 494dp compact / 542dp expanded!
    val maxOuterWidthState = animateDpAsState(
        targetValue = if (isSingleRowBar) 514.dp else 558.dp,
        animationSpec = tween(durationMillis = barAnimDuration, easing = EmphasizedDecelerate),
        label = "gemini_bar_maxw"
    )
    val barTopPadState = animateDpAsState(
        targetValue = if (isSingleRowBar) 16.dp else 20.dp,
        animationSpec = tween(durationMillis = barAnimDuration, easing = EmphasizedDecelerate),
        label = "gemini_bar_top_pad"
    )
    val barBottomPadState = animateDpAsState(
        targetValue = if (isSingleRowBar) 16.dp else 13.dp,
        animationSpec = tween(durationMillis = barAnimDuration, easing = EmphasizedDecelerate),
        label = "gemini_bar_bot_pad"
    )

    // Right dock contracts 96dp (AskBar: bare Mic + bare Mouth) -> 48dp (VoiceBar: bare Mouth ONLY, zero circle!).
    // Delayed 55ms on contraction so bare Mic fades out before the dock narrows onto the Live icon.
    val rightDockWidthState = animateDpAsState(
        targetValue = if (isVoiceMode) 48.dp else 96.dp,
        animationSpec = tween(
            durationMillis = if (animationsEnabled) 220 else 0,
            delayMillis = if (animationsEnabled && isVoiceMode) 55 else 0,
            easing = EmphasizedDecelerate
        ),
        label = "gemini_right_dock_w"
    )

    Column(
        modifier = Modifier
            .dynamicFillMaxWidth(maxOuterWidthState)
            .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
            .dynamicPadding(horizontal = horizontalPadState, top = 16.dp, bottom = 8.dp),
        horizontalAlignment = Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Live spoken transcript pill above VoiceBar (NO liveRegion while listening -> prevents TalkBack mic loop!).
        VoiceLiveTranscriptPillHost(
            isVoiceMode = isVoiceMode,
            liveTranscriptProvider = liveTranscriptProvider,
            palette = palette,
            animationsEnabled = animationsEnabled
        )

        VoiceStatusPillHost(
            isVoiceMode = isVoiceMode,
            liveTranscriptProvider = liveTranscriptProvider,
            statusMessageProvider = statusMessageProvider,
            palette = palette,
            animationsEnabled = animationsEnabled
        )

        // Second floating obsidian pill (`[↑] Share screen with Live`) sliding out from behind the bar (`zIndex = -1f`).
        // clip = false keeps the pill's drop shadow and bottom bevel unclipped during enter/exit.
        ShareScreenChipHost(
            isVoiceMode = isVoiceMode,
            answerStateProvider = answerStateProvider,
            attachmentProvider = attachmentProvider,
            liveTranscriptProvider = liveTranscriptProvider,
            isDark = palette.isDark,
            animationsEnabled = animationsEnabled,
            onShareScreenClick = onShareScreenClick
        )

        // Single continuous morphing obsidian glass plate (`VoiceBar` <-> resting `AskBar` <-> expanded `AskBar`).
        // OfficialBarPlateBackdrop sits unclipped behind the clipped inner content so the 18dp shadow draws unclipped!
        val barContext = LocalContext.current
        val barView = LocalView.current
        val flushPromptRef = remember { arrayOfNulls<() -> Unit>(1) }
        val latestOnSubmitPrompt by rememberUpdatedState(onSubmitPrompt)
        val submitWithFlush = remember {
            {
                flushPromptRef[0]?.invoke()
                latestOnSubmitPrompt()
            }
        }
        val clipShapes = remember { arrayOf(DynamicPlateClipShape(), DynamicPlateClipShape()) }
        val clipShapeIndex = remember { intArrayOf(0) }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 80.dp)
                .testTag(if (isVoiceMode) GEMINI_OVERLAY_VOICE_BAR_TAG else GEMINI_OVERLAY_ASK_BAR_TAG)
                .pointerInput(Unit) { detectTapGestures { } }
                .verticalSwipeTrigger(
                    enabled = !isSheetOpen,
                    onSwipeUp = if (isCompactAskBar) {
                        {
                            PixelHapticEngine.playButtonTap(barContext, barView)
                            onExpandAskBar()
                        }
                    } else null,
                    onSwipeDown = onSwipeDown
                )
        ) {
            OfficialBarPlateBackdrop(
                cornerRadiusState = cornerRadiusState,
                alpha = if (palette.isDark) 0.94f else 1f,
                bevelScale = 1f,
                modifier = Modifier.matchParentSize()
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 80.dp)
                    .graphicsLayer {
                        val r = cornerRadiusState.value
                        val current = clipShapes[clipShapeIndex[0]]
                        if (current.radiusDp != r) {
                            val nextIdx = clipShapeIndex[0] xor 1
                            val next = clipShapes[nextIdx]
                            next.radiusDp = r
                            clipShapeIndex[0] = nextIdx
                            shape = next
                        } else {
                            shape = current
                        }
                        clip = true
                    }
            ) {
                // Subtle centered top drag handle tucked tight against the upper rim (32dp x 2.1dp).
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 5.5.dp)
                        .width(32.dp)
                        .height(2.1.dp)
                        .clip(CircleShape)
                        .background(barHandleColor)
                )

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .dynamicVerticalPadding(top = barTopPadState, bottom = barBottomPadState),
                    verticalArrangement = Arrangement.Top
                ) {
                    // Expanded AskBar upper area (no outer animateContentSize -> smooth single-eased sync with rising IME!)
                    AnimatedVisibility(
                        visible = !isVoiceMode && !isCompactAskBar,
                        enter = if (!animationsEnabled) fadeIn(tween(0)) else fadeIn(tween(150, delayMillis = 50, easing = EmphasizedDecelerate)) +
                            expandVertically(tween(200, easing = EmphasizedDecelerate), expandFrom = Alignment.Top),
                        exit = if (!animationsEnabled) fadeOut(tween(0)) else fadeOut(tween(120, easing = EmphasizedAccelerate)) +
                            shrinkVertically(tween(200, easing = EmphasizedDecelerate), shrinkTowards = Alignment.Top)
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            AskBarUpperContent(
                                promptTextProvider = promptTextProvider,
                                attachmentProvider = attachmentProvider,
                                answerStateProvider = answerStateProvider,
                                statusMessageProvider = statusMessageProvider,
                                palette = palette,
                                autoFocusKeyboardProvider = autoFocusAskBarProvider,
                                isSheetOpen = isSheetOpen,
                                flushPromptRef = flushPromptRef,
                                onPromptChange = onPromptChange,
                                onSubmitPrompt = submitWithFlush,
                                onClearAttachment = onClearAttachment,
                                onCopyAnswer = onCopyAnswer,
                                onContinueInGemini = onContinueInGemini
                            )
                            Spacer(modifier = Modifier.height(14.dp))
                        }
                    }

                    // Shared persistent bottom/main control row (rock-steady 16dp horizontal padding across ALL 3 modes!).
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        BareGeminiIconButton(
                            icon = GeminiPlusIcon,
                            contentDescription = "Open Gemini attachments and tools",
                            tint = scheme.onSurface,
                            iconSize = 28.dp,
                            modifier = Modifier.testTag(GEMINI_OVERLAY_ADD_TAG),
                            onClick = onAddClick
                        )

                        CenterBarSlot(
                            isVoiceMode = isVoiceMode,
                            isCompactAskBar = isCompactAskBar,
                            animationsEnabled = animationsEnabled,
                            isListeningProvider = isListeningProvider,
                            isSpeechActiveProvider = isSpeechActiveProvider,
                            voiceLevel = voiceLevel,
                            liveTranscriptProvider = liveTranscriptProvider,
                            onMicClick = onMicClick,
                            onExpandAskBar = onExpandAskBar
                        )

                        // Right action dock: 96dp (AskBar: bare Mic + bare Mouth/Send) <-> 48dp (VoiceBar: bare Mouth ONLY!).
                        RightActionDock(
                            isVoiceMode = isVoiceMode,
                            isSheetOpen = isSheetOpen,
                            animationsEnabled = animationsEnabled,
                            palette = palette,
                            rightDockWidthState = rightDockWidthState,
                            isListeningProvider = isListeningProvider,
                            promptTextProvider = promptTextProvider,
                            attachmentProvider = attachmentProvider,
                            onMicClick = onMicClick,
                            onSubmitPrompt = submitWithFlush,
                            onLiveClick = onLiveClick
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.VoiceLiveTranscriptPillHost(
    isVoiceMode: Boolean,
    liveTranscriptProvider: () -> String,
    palette: GeminiOverlayPalette,
    animationsEnabled: Boolean
) {
    val visible by remember(isVoiceMode, liveTranscriptProvider) {
        derivedStateOf { isVoiceMode && liveTranscriptProvider().isNotBlank() }
    }
    AnimatedVisibility(
        visible = visible,
        enter = if (!animationsEnabled) fadeIn(tween(0)) else fadeIn(tween(180, easing = EmphasizedDecelerate)) +
            expandVertically(tween(200, easing = EmphasizedDecelerate), expandFrom = Alignment.Bottom),
        exit = if (!animationsEnabled) fadeOut(tween(0)) else fadeOut(tween(130, easing = EmphasizedAccelerate)) +
            shrinkVertically(tween(160, easing = EmphasizedAccelerate), shrinkTowards = Alignment.Bottom)
    ) {
        val scheme = MaterialTheme.colorScheme
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = palette.sheetSurface.copy(alpha = 0.94f),
                border = BorderStroke(1.dp, palette.pillBorderTop)
            ) {
                Text(
                    text = liveTranscriptProvider(),
                    style = MaterialTheme.typography.bodyLarge,
                    color = scheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                )
            }
        }
    }
}

@Composable
private fun ColumnScope.VoiceStatusPillHost(
    isVoiceMode: Boolean,
    liveTranscriptProvider: () -> String,
    statusMessageProvider: () -> String?,
    palette: GeminiOverlayPalette,
    animationsEnabled: Boolean
) {
    val visible by remember(isVoiceMode, liveTranscriptProvider, statusMessageProvider) {
        derivedStateOf {
            isVoiceMode && liveTranscriptProvider().isBlank() && !statusMessageProvider().isNullOrBlank()
        }
    }
    AnimatedVisibility(
        visible = visible,
        enter = if (!animationsEnabled) fadeIn(tween(0)) else fadeIn(tween(180, easing = EmphasizedDecelerate)) +
            expandVertically(tween(200, easing = EmphasizedDecelerate), expandFrom = Alignment.Bottom),
        exit = if (!animationsEnabled) fadeOut(tween(0)) else fadeOut(tween(130, easing = EmphasizedAccelerate)) +
            shrinkVertically(tween(160, easing = EmphasizedAccelerate), shrinkTowards = Alignment.Bottom)
    ) {
        val scheme = MaterialTheme.colorScheme
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                shape = CircleShape,
                color = palette.sheetSurface.copy(alpha = 0.94f),
                border = BorderStroke(1.dp, palette.pillBorderTop)
            ) {
                Text(
                    text = statusMessageProvider().orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurface,
                    modifier = Modifier
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite }
                )
            }
        }
    }
}

@Composable
private fun ColumnScope.ShareScreenChipHost(
    isVoiceMode: Boolean,
    answerStateProvider: () -> AiAnswerState?,
    attachmentProvider: () -> GeminiAttachment?,
    liveTranscriptProvider: () -> String,
    isDark: Boolean,
    animationsEnabled: Boolean,
    onShareScreenClick: () -> Unit
) {
    val showShareChip by remember(isVoiceMode, answerStateProvider, attachmentProvider, liveTranscriptProvider) {
        derivedStateOf {
            answerStateProvider() == null &&
                attachmentProvider() == null &&
                !(isVoiceMode && liveTranscriptProvider().isNotBlank())
        }
    }
    AnimatedVisibility(
        visible = showShareChip,
        modifier = Modifier.zIndex(-1f),
        enter = if (!animationsEnabled) fadeIn(tween(0)) else fadeIn(tween(180, easing = EmphasizedDecelerate)) +
            expandVertically(tween(200, easing = EmphasizedDecelerate), expandFrom = Alignment.Bottom, clip = false),
        exit = if (!animationsEnabled) fadeOut(tween(0)) else fadeOut(tween(130, easing = EmphasizedAccelerate)) +
            shrinkVertically(tween(160, easing = EmphasizedAccelerate), shrinkTowards = Alignment.Bottom, clip = false)
    ) {
        ShareScreenWithLivePill(isDark = isDark, onClick = onShareScreenClick)
    }
}

@Composable
private fun RowScope.CenterBarSlot(
    isVoiceMode: Boolean,
    isCompactAskBar: Boolean,
    animationsEnabled: Boolean,
    isListeningProvider: () -> Boolean,
    isSpeechActiveProvider: () -> Boolean,
    voiceLevel: () -> Float,
    liveTranscriptProvider: () -> String,
    onMicClick: () -> Unit,
    onExpandAskBar: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val centerMode by remember(isVoiceMode, isCompactAskBar, isListeningProvider) {
        derivedStateOf {
            when {
                isVoiceMode && isListeningProvider() -> 0
                isVoiceMode -> 1
                isCompactAskBar -> 2
                else -> 3
            }
        }
    }
    AnimatedContent(
        targetState = centerMode,
        modifier = Modifier.weight(1f),
        contentAlignment = if (isCompactAskBar) Alignment.CenterStart else Alignment.Center,
        transitionSpec = {
            if (!animationsEnabled) {
                (fadeIn(tween(0)) togetherWith fadeOut(tween(0))).using(SizeTransform(clip = false))
            } else {
                (fadeIn(tween(140, easing = EmphasizedDecelerate))
                    togetherWith fadeOut(tween(90, easing = EmphasizedAccelerate)))
                    .using(SizeTransform(clip = false))
            }
        },
        label = "gemini_bar_center"
    ) { state ->
        when (state) {
            0 -> Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag(GEMINI_OVERLAY_MIC_TAG)
                    .clip(RoundedCornerShape(16.dp))
                    .semantics {
                        contentDescription = "Stop listening and ask Gemini"
                        role = Role.Button
                    }
                    .bouncyClickable(
                        shape = RoundedCornerShape(16.dp),
                        role = Role.Button,
                        onClick = onMicClick
                    ),
                contentAlignment = Alignment.Center
            ) {
                VoiceEqualizerLeaf(
                    voiceLevel = voiceLevel,
                    isSpeechActiveProvider = isSpeechActiveProvider,
                    liveTranscriptProvider = liveTranscriptProvider,
                    color = scheme.onSurface
                )
            }
            1 -> Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag(GEMINI_OVERLAY_MIC_TAG)
                    .clip(RoundedCornerShape(16.dp))
                    .semantics {
                        contentDescription = "Speak to Gemini"
                        role = Role.Button
                    }
                    .bouncyClickable(
                        shape = RoundedCornerShape(16.dp),
                        role = Role.Button,
                        onClick = onMicClick
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Tap to speak",
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center
                )
            }
            2 -> {
                // Native single-row resting Ask Gemini prompt (`nat_over_settings.png`, exact 68dp X inset!).
                Box(
                    contentAlignment = Alignment.CenterStart,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .semantics { role = Role.Button }
                        .bouncyClickable(
                            shape = RoundedCornerShape(16.dp),
                            role = Role.Button,
                            onClick = onExpandAskBar
                        )
                        .padding(start = 4.dp, end = 6.dp)
                ) {
                    Text(
                        text = "Ask Gemini",
                        style = MaterialTheme.typography.bodyLarge.copy(
                            fontSize = 18.sp,
                            lineHeight = 24.sp,
                            letterSpacing = 0.sp,
                            fontWeight = FontWeight.Normal
                        ),
                        color = scheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            else -> Spacer(modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun VoiceEqualizerLeaf(
    voiceLevel: () -> Float,
    isSpeechActiveProvider: () -> Boolean,
    liveTranscriptProvider: () -> String,
    color: Color
) {
    GeminiVoiceDotsEqualizer(
        voiceLevel = voiceLevel,
        isSpeechActive = isSpeechActiveProvider(),
        speechPulseKey = liveTranscriptProvider(),
        color = color
    )
}

@Composable
private fun RightActionDock(
    isVoiceMode: Boolean,
    isSheetOpen: Boolean,
    animationsEnabled: Boolean,
    palette: GeminiOverlayPalette,
    rightDockWidthState: State<Dp>,
    isListeningProvider: () -> Boolean,
    promptTextProvider: () -> String,
    attachmentProvider: () -> GeminiAttachment?,
    onMicClick: () -> Unit,
    onSubmitPrompt: () -> Unit,
    onLiveClick: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val bareMicAlphaState = animateFloatAsState(
        targetValue = if (isVoiceMode) 0f else 1f,
        animationSpec = tween(
            durationMillis = if (!animationsEnabled) 0 else if (isVoiceMode) 110 else 180,
            delayMillis = if (!animationsEnabled || isVoiceMode) 0 else 90,
            easing = EmphasizedDecelerate
        ),
        label = "gemini_bare_mic_alpha"
    )
    val bareMicScaleState = animateFloatAsState(
        targetValue = if (isVoiceMode) 0.72f else 1f,
        animationSpec = tween(
            durationMillis = if (animationsEnabled) 170 else 0,
            delayMillis = if (!animationsEnabled || isVoiceMode) 0 else 90,
            easing = EmphasizedDecelerate
        ),
        label = "gemini_bare_mic_scale"
    )
    val bareMicVisible by remember { derivedStateOf { bareMicAlphaState.value > 0.01f } }
    val bareMicClickable by remember { derivedStateOf { bareMicAlphaState.value >= 0.5f } }

    Box(
        modifier = Modifier
            .dynamicWidth(rightDockWidthState)
            .height(48.dp),
        contentAlignment = Alignment.CenterEnd
    ) {
        if (!isVoiceMode || bareMicVisible) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .graphicsLayer {
                        alpha = bareMicAlphaState.value
                        val sc = bareMicScaleState.value
                        scaleX = sc
                        scaleY = sc
                    }
                    .then(if (isVoiceMode) Modifier.clearAndSetSemantics {} else Modifier)
            ) {
                BareGeminiIconButton(
                    icon = GeminiMicIcon,
                    contentDescription = "Speak to Gemini",
                    tint = scheme.onSurface,
                    iconSize = 24.dp,
                    enabled = !isVoiceMode && bareMicClickable,
                    modifier = if (!isVoiceMode) Modifier.testTag(GEMINI_OVERLAY_MIC_TAG) else Modifier,
                    onClick = onMicClick
                )
            }
        }

        RightEndCapAction(
            isVoiceMode = isVoiceMode,
            isSheetOpen = isSheetOpen,
            animationsEnabled = animationsEnabled,
            palette = palette,
            isListeningProvider = isListeningProvider,
            promptTextProvider = promptTextProvider,
            attachmentProvider = attachmentProvider,
            onSubmitPrompt = onSubmitPrompt,
            onLiveClick = onLiveClick,
            modifier = Modifier.align(Alignment.CenterEnd)
        )
    }
}

@Composable
private fun RightEndCapAction(
    isVoiceMode: Boolean,
    isSheetOpen: Boolean,
    animationsEnabled: Boolean,
    palette: GeminiOverlayPalette,
    isListeningProvider: () -> Boolean,
    promptTextProvider: () -> String,
    attachmentProvider: () -> GeminiAttachment?,
    onSubmitPrompt: () -> Unit,
    onLiveClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val isListening = isListeningProvider()
    val showSendAction by remember(isVoiceMode, promptTextProvider, attachmentProvider) {
        derivedStateOf {
            !isVoiceMode && (promptTextProvider().isNotBlank() || attachmentProvider() != null)
        }
    }

    // Smooth LinearEasing clockwise stop-arc sweep (`zoom_voice_stop_arc.png`), suppressed when opening '+' sheet.
    var prevListening by remember { mutableStateOf(isListening) }
    val stopArcProgress = remember { Animatable(0f) }
    LaunchedEffect(isListening, isSheetOpen, animationsEnabled) {
        val justStopped = prevListening && !isListening
        prevListening = isListening
        if (justStopped && !isSheetOpen && animationsEnabled) {
            stopArcProgress.snapTo(0.01f)
            stopArcProgress.animateTo(1f, tween(durationMillis = 260, easing = LinearEasing))
            stopArcProgress.snapTo(0f)
        } else if (isListening || isSheetOpen || !animationsEnabled) {
            stopArcProgress.snapTo(0f)
        }
    }

    val endCapIconTint by animateColorAsState(
        targetValue = if (isVoiceMode && !isListening) scheme.onSurfaceVariant else scheme.onSurface,
        animationSpec = tween(durationMillis = if (animationsEnabled) 180 else 0, easing = EmphasizedDecelerate),
        label = "gemini_endcap_tint"
    )

    AnimatedContent(
        targetState = showSendAction,
        modifier = modifier,
        contentAlignment = Alignment.Center,
        transitionSpec = {
            if (!animationsEnabled) {
                (fadeIn(tween(0)) togetherWith fadeOut(tween(0))).using(SizeTransform(clip = false))
            } else {
                (fadeIn(tween(120, easing = EmphasizedDecelerate)) +
                    scaleIn(tween(120, easing = EmphasizedDecelerate), initialScale = 0.84f)
                    togetherWith
                    fadeOut(tween(90, easing = EmphasizedAccelerate)) +
                    scaleOut(tween(90, easing = EmphasizedAccelerate), targetScale = 0.84f))
                    .using(SizeTransform(clip = false))
            }
        },
        label = "gemini_endcap_action"
    ) { showSend ->
        if (showSend) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(48.dp)
                    .semantics {
                        contentDescription = "Send to Gemini"
                        role = Role.Button
                    }
                    .bouncyClickable(shape = CircleShape, role = Role.Button, onClick = onSubmitPrompt)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(40.dp)
                        .background(palette.buttonActiveContainer, CircleShape)
                ) {
                    Icon(
                        imageVector = Symbols.AutoMirrored.Filled.ArrowForward,
                        contentDescription = null,
                        tint = palette.buttonActiveIcon,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        } else {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(48.dp)
                    .testTag(GEMINI_OVERLAY_LIVE_TAG)
                    .semantics {
                        contentDescription = "Open Gemini Live"
                        role = Role.Button
                    }
                    .bouncyClickable(
                        shape = CircleShape,
                        role = Role.Button,
                        onClick = onLiveClick
                    )
            ) {
                // Bare speaking-mouth icon ONLY — zero circle fill, zero border, zero sparkles!
                Icon(
                    imageVector = GeminiLiveIcon,
                    contentDescription = null,
                    tint = endCapIconTint,
                    modifier = Modifier
                        .size(24.dp)
                        .graphicsLayer {
                            val arcP = stopArcProgress.value
                            alpha = when {
                                isVoiceMode || arcP <= 0.01f || arcP >= 0.99f -> 1f
                                arcP < 0.22f -> (1f - arcP / 0.22f).coerceIn(0f, 1f)
                                arcP < 0.65f -> 0f
                                else -> ((arcP - 0.65f) / 0.35f).coerceIn(0f, 1f)
                            }
                        }
                )
                // Smooth LinearEasing clockwise stop-arc sweep read purely in draw phase.
                val stopArcDensity = LocalDensity.current
                val stopArcStroke = remember(stopArcDensity) {
                    Stroke(width = with(stopArcDensity) { 1.8.dp.toPx() }, cap = StrokeCap.Round)
                }
                Canvas(modifier = Modifier.size(28.dp)) {
                    val arcP = stopArcProgress.value
                    if (!isVoiceMode && arcP > 0.01f && arcP < 0.99f) {
                        val startAngle = -55f + arcP * 240f
                        val sweep = 72f * (1f - kotlin.math.abs(arcP - 0.5f) * 1.1f).coerceIn(0.15f, 1f)
                        val arcAlpha = (1f - kotlin.math.abs(arcP - 0.5f) * 2f).coerceIn(0f, 1f)
                        val inset = 2.dp.toPx()
                        drawArc(
                            color = scheme.onSurface.copy(alpha = arcAlpha * 0.85f),
                            startAngle = startAngle,
                            sweepAngle = sweep,
                            useCenter = false,
                            topLeft = Offset(inset, inset),
                            size = Size(size.width - inset * 2f, size.height - inset * 2f),
                            style = stopArcStroke
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AskBarUpperContent(
    promptTextProvider: () -> String,
    attachmentProvider: () -> GeminiAttachment?,
    answerStateProvider: () -> AiAnswerState?,
    statusMessageProvider: () -> String?,
    palette: GeminiOverlayPalette,
    autoFocusKeyboardProvider: () -> Boolean,
    isSheetOpen: Boolean,
    flushPromptRef: Array<(() -> Unit)?>,
    onPromptChange: (String) -> Unit,
    onSubmitPrompt: () -> Unit,
    onClearAttachment: () -> Unit,
    onCopyAnswer: (String) -> Unit,
    onContinueInGemini: (String) -> Unit
) {
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current

    val hideImeForState by remember(isSheetOpen, answerStateProvider, statusMessageProvider) {
        derivedStateOf {
            isSheetOpen || answerStateProvider() != null || !statusMessageProvider().isNullOrBlank()
        }
    }
    LaunchedEffect(hideImeForState) {
        if (hideImeForState) {
            runCatching {
                focusManager.clearFocus(force = true)
                keyboard?.hide()
            }
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            flushPromptRef[0] = null
            runCatching {
                focusManager.clearFocus(force = true)
                keyboard?.hide()
            }
        }
    }
    LaunchedEffect(autoFocusKeyboardProvider, isSheetOpen) {
        if (isSheetOpen) return@LaunchedEffect
        snapshotFlow { autoFocusKeyboardProvider() }.collect { shouldAutoFocus ->
            if (shouldAutoFocus) {
                runCatching {
                    focusRequester.requestFocus()
                    keyboard?.show()
                }
            }
        }
    }

    AskBarAttachmentSlot(
        attachmentProvider = attachmentProvider,
        onClearAttachment = onClearAttachment
    )

    AskBarAnswerSlot(
        answerStateProvider = answerStateProvider,
        onCopyAnswer = onCopyAnswer,
        onContinueInGemini = onContinueInGemini
    )

    AskBarPromptField(
        promptTextProvider = promptTextProvider,
        attachmentProvider = attachmentProvider,
        palette = palette,
        focusRequester = focusRequester,
        flushPromptRef = flushPromptRef,
        onPromptChange = onPromptChange,
        onSubmitPrompt = onSubmitPrompt
    )

    AskBarStatusSlot(statusMessageProvider = statusMessageProvider)
}

@Composable
private fun AskBarAttachmentSlot(
    attachmentProvider: () -> GeminiAttachment?,
    onClearAttachment: () -> Unit
) {
    val attachment = attachmentProvider() ?: return
    val scheme = MaterialTheme.colorScheme
    Box(modifier = Modifier.padding(horizontal = 20.dp)) {
        Surface(
            shape = CircleShape,
            color = scheme.secondaryContainer.copy(alpha = 0.85f),
            border = BorderStroke(1.dp, scheme.outlineVariant.copy(alpha = 0.35f))
        ) {
            Row(
                modifier = Modifier.padding(start = 14.dp, end = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = if (attachment.mimeType?.startsWith("image/") == true) Symbols.Outlined.Image else Symbols.Outlined.Description,
                    contentDescription = null,
                    tint = scheme.onSecondaryContainer,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = attachment.label,
                    style = MaterialTheme.typography.labelMedium,
                    color = scheme.onSecondaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 200.dp)
                )
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .semantics {
                            contentDescription = "Remove attachment"
                            role = Role.Button
                        }
                        .bouncyClickable(shape = CircleShape, role = Role.Button, onClick = onClearAttachment)
                ) {
                    Icon(
                        imageVector = Symbols.Outlined.Close,
                        contentDescription = null,
                        tint = scheme.onSecondaryContainer,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
    Spacer(modifier = Modifier.height(6.dp))
}

@Composable
private fun AskBarAnswerSlot(
    answerStateProvider: () -> AiAnswerState?,
    onCopyAnswer: (String) -> Unit,
    onContinueInGemini: (String) -> Unit
) {
    val answerState = answerStateProvider() ?: return
    Box(modifier = Modifier.padding(horizontal = 20.dp)) {
        GeminiAnswerContent(
            answerState = answerState,
            onCopyAnswer = onCopyAnswer,
            onContinueInGemini = onContinueInGemini
        )
    }
    Spacer(modifier = Modifier.height(8.dp))
}

@Composable
private fun AskBarPromptField(
    promptTextProvider: () -> String,
    attachmentProvider: () -> GeminiAttachment?,
    palette: GeminiOverlayPalette,
    focusRequester: FocusRequester,
    flushPromptRef: Array<(() -> Unit)?>,
    onPromptChange: (String) -> Unit,
    onSubmitPrompt: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val initialPrompt = remember { Snapshot.withoutReadObservation { promptTextProvider() } }
    val textFieldState = rememberTextFieldState(initialText = initialPrompt)
    var lastEmittedText by remember { mutableStateOf(initialPrompt) }
    val latestOnPromptChange by rememberUpdatedState(onPromptChange)
    val latestOnSubmit by rememberUpdatedState(onSubmitPrompt)
    val latestAttachmentProvider by rememberUpdatedState(attachmentProvider)

    SideEffect {
        flushPromptRef[0] = {
            val current = textFieldState.text.toString()
            if (current != lastEmittedText) {
                lastEmittedText = current
                latestOnPromptChange(current)
            }
            runCatching {
                focusManager.clearFocus(force = true)
                keyboard?.hide()
            }
        }
    }

    // Only write external prompt changes (tool prefix, voice transcript, reset) so IME composing & cursor never jump!
    LaunchedEffect(promptTextProvider, textFieldState) {
        snapshotFlow { promptTextProvider() }.collect { externalPrompt ->
            if (externalPrompt != lastEmittedText && textFieldState.text.toString() != externalPrompt) {
                lastEmittedText = externalPrompt
                textFieldState.setTextAndPlaceCursorAtEnd(externalPrompt)
            }
        }
    }
    LaunchedEffect(textFieldState) {
        snapshotFlow { textFieldState.text.toString() }.collect { current ->
            if (current != lastEmittedText) {
                lastEmittedText = current
                latestOnPromptChange(current)
            }
        }
    }

    val askTextStyle = MaterialTheme.typography.bodyLarge.copy(
        fontSize = 18.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.sp,
        fontWeight = FontWeight.Normal
    )
    BasicTextField(
        state = textFieldState,
        textStyle = askTextStyle.copy(color = scheme.onSurface),
        cursorBrush = SolidColor(scheme.primary),
        inputTransformation = InputTransformation.maxLengthTrim(AiAnswers.MAX_QUESTION_LENGTH),
        lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 4),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
        onKeyboardAction = {
            if (textFieldState.text.isNotBlank() || latestAttachmentProvider() != null) latestOnSubmit()
        },
        decorator = { inner ->
            Box(
                contentAlignment = Alignment.CenterStart,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
            ) {
                if (textFieldState.text.isEmpty()) {
                    Text(
                        text = "Ask Gemini",
                        style = askTextStyle,
                        color = scheme.onSurfaceVariant.copy(alpha = if (palette.isDark) 0.72f else 0.78f)
                    )
                }
                inner()
            }
        },
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp)
            .semantics { contentDescription = "Ask Gemini" }
            .focusRequester(focusRequester)
    )
}

@Composable
private fun AskBarStatusSlot(
    statusMessageProvider: () -> String?
) {
    val statusMessage = statusMessageProvider()
    if (!statusMessage.isNullOrBlank()) {
        val scheme = MaterialTheme.colorScheme
        Text(
            text = statusMessage,
            style = MaterialTheme.typography.bodySmall,
            color = scheme.onSurfaceVariant,
            modifier = Modifier
                .padding(horizontal = 24.dp, vertical = 4.dp)
                .semantics { liveRegion = LiveRegionMode.Polite }
        )
    }
}

/** Bare 48dp accessible icon button matching the unboxed `+`, `mic`, and Live controls in 1929.png & 1931.png. */
@Composable
private fun BareGeminiIconButton(
    icon: ImageVector,
    contentDescription: String,
    tint: Color,
    modifier: Modifier = Modifier,
    iconSize: Dp = 24.dp,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(48.dp)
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
            tint = tint,
            modifier = Modifier.size(iconSize)
        )
    }
}

@Composable
private fun GeminiAnswerContent(
    answerState: AiAnswerState,
    onCopyAnswer: (String) -> Unit,
    onContinueInGemini: (String) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 220.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        when (answerState) {
            is AiAnswerState.Asking -> {
                Row(
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    ExpressiveLoadingIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
                    Text(
                        text = "Asking Gemini…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onSurfaceVariant
                    )
                }
            }
            is AiAnswerState.Answer -> {
                Text(
                    text = answerState.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onSurface,
                    modifier = if (answerState.done) {
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                    } else {
                        Modifier
                    }
                )
                if (answerState.done && answerState.truncated) {
                    Text(
                        text = "Answer was cut short.",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant
                    )
                }
                if (answerState.done) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(
                            onClick = { onCopyAnswer(answerState.text) },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                        ) {
                            Icon(Symbols.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Copy")
                        }
                        TextButton(
                            onClick = { onContinueInGemini(answerState.question) },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                        ) {
                            Icon(Symbols.Outlined.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Open in Gemini")
                        }
                    }
                }
            }
            is AiAnswerState.Failed -> {
                Text(
                    text = answerState.problem.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.error,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                )
                TextButton(
                    onClick = { onContinueInGemini(answerState.question) },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                ) {
                    Text("Open in Gemini App")
                }
            }
        }
    }
}
