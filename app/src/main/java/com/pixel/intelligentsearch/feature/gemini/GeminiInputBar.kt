package com.pixel.intelligentsearch.feature.gemini

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import com.pixel.intelligentsearch.core.ai.AiProvider
import com.pixel.intelligentsearch.core.system.launchSafeIntent
import com.pixel.intelligentsearch.core.ui.decodeSampledBitmap
import com.pixel.intelligentsearch.feature.search.AI_REPORT_ADDRESS
import com.pixel.intelligentsearch.feature.search.MarkdownBlock
import com.pixel.intelligentsearch.feature.search.ReportAiAnswerDialog
import com.pixel.intelligentsearch.feature.search.aiAnswerReportIntent
import com.pixel.intelligentsearch.feature.search.parseMarkdownBlocks
import com.pixel.intelligentsearch.feature.search.rememberAiModel
import com.pixel.intelligentsearch.feature.search.renderMarkdownTextBlock
import com.pixel.intelligentsearch.feature.settings.IconButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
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
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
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
import kotlinx.coroutines.delay


internal const val GEMINI_ANSWER_EXPAND_TAG = "gemini_answer_expand_toggle"
internal const val GEMINI_ANSWER_CODE_BLOCK_TAG = "gemini_answer_code_block"
internal const val GEMINI_ATTACHMENT_THUMBNAIL_TAG = "gemini_attachment_thumbnail"

private const val MAX_ATTACHMENT_THUMBNAIL_BYTES = 16 * 1024 * 1024
private const val ANSWER_EXPAND_CHAR_THRESHOLD = 280
private const val ANSWER_EXPAND_NEWLINE_THRESHOLD = 5
private const val ANSWER_COLLAPSED_MAX_HEIGHT_DP = 220
private const val ANSWER_EXPANDED_MAX_HEIGHT_DP = 460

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
    onStopAnswer: () -> Unit = {},
    onContinueInGemini: (String) -> Unit,
    onSwipeDown: () -> Unit,
    floatingLiveAvailableProvider: () -> Boolean = { true }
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
            floatingLiveAvailableProvider = floatingLiveAvailableProvider,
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
                    // Weighted, down to the answer's own text: the prompt and controls are measured first, so a long
                    // answer scrolls in what is left instead of pushing them out.
                    AnimatedVisibility(
                        visible = !isVoiceMode && !isCompactAskBar,
                        modifier = Modifier.weight(1f, fill = false),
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
                                onStopAnswer = onStopAnswer,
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
                            floatingLiveAvailableProvider = floatingLiveAvailableProvider,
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
    floatingLiveAvailableProvider: () -> Boolean,
    answerStateProvider: () -> AiAnswerState?,
    attachmentProvider: () -> GeminiAttachment?,
    liveTranscriptProvider: () -> String,
    isDark: Boolean,
    animationsEnabled: Boolean,
    onShareScreenClick: () -> Unit
) {
    val showShareChip by remember(
        isVoiceMode,
        floatingLiveAvailableProvider,
        answerStateProvider,
        attachmentProvider,
        liveTranscriptProvider
    ) {
        derivedStateOf {
            floatingLiveAvailableProvider() &&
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
    floatingLiveAvailableProvider: () -> Boolean,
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
            floatingLiveAvailableProvider = floatingLiveAvailableProvider,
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
    floatingLiveAvailableProvider: () -> Boolean,
    isListeningProvider: () -> Boolean,
    promptTextProvider: () -> String,
    attachmentProvider: () -> GeminiAttachment?,
    onSubmitPrompt: () -> Unit,
    onLiveClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val isListening = isListeningProvider()
    val floatingLiveAvailable = floatingLiveAvailableProvider()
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
                        contentDescription = if (floatingLiveAvailable) "Open Gemini Live" else "Open Gemini"
                        role = Role.Button
                    }
                    .bouncyClickable(
                        shape = CircleShape,
                        role = Role.Button,
                        onClick = onLiveClick
                    )
            ) {
                // Bare speaking-mouth icon when floating Live is available, or Gemini sparkle fallback.
                Icon(
                    imageVector = if (floatingLiveAvailable) GeminiLiveIcon else Symbols.Outlined.AutoAwesome,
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
private fun ColumnScope.AskBarUpperContent(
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
    onStopAnswer: () -> Unit = {},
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
        onStopAnswer = onStopAnswer,
        onContinueInGemini = onContinueInGemini,
        modifier = Modifier.weight(1f, fill = false)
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
    val context = LocalContext.current
    val isImage = attachment.mimeType?.startsWith("image/") == true
    val targetPx = with(LocalDensity.current) { 36.dp.roundToPx().coerceAtLeast(1) }
    val thumbnail by produceState<ImageBitmap?>(
        initialValue = null,
        key1 = attachment.uri,
        key2 = isImage,
        key3 = targetPx
    ) {
        value = if (isImage) {
            withContext(Dispatchers.IO) {
                decodeAttachmentThumbnail(context, attachment.uri, targetPx)?.asImageBitmap()
            }
        } else {
            null
        }
    }
    val bitmap = thumbnail
    Box(modifier = Modifier.padding(horizontal = 20.dp)) {
        Surface(
            shape = if (bitmap != null) RoundedCornerShape(16.dp) else CircleShape,
            color = scheme.secondaryContainer.copy(alpha = 0.85f),
            border = BorderStroke(1.dp, scheme.outlineVariant.copy(alpha = 0.35f))
        ) {
            Row(
                modifier = Modifier.padding(start = if (bitmap != null) 8.dp else 14.dp, end = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .testTag(GEMINI_ATTACHMENT_THUMBNAIL_TAG)
                    )
                } else {
                    Icon(
                        imageVector = if (isImage) Symbols.Outlined.Image else Symbols.Outlined.Description,
                        contentDescription = null,
                        tint = scheme.onSecondaryContainer,
                        modifier = Modifier.size(16.dp)
                    )
                }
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

internal fun decodeAttachmentThumbnail(context: Context, uri: Uri, targetPx: Int): Bitmap? {
    val safeTargetPx = targetPx.coerceAtLeast(1)
    // Prefer ImageDecoder's native streaming FD decode first to avoid buffering 16-32 MB full photos in Java heap.
    runCatching {
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val size = info.size
            if (size.width > 0 && size.height > 0 && (size.width > safeTargetPx || size.height > safeTargetPx)) {
                val scale = maxOf(safeTargetPx.toFloat() / size.width, safeTargetPx.toFloat() / size.height)
                if (scale < 1f) {
                    decoder.setTargetSize(
                        (size.width * scale).toInt().coerceAtLeast(1),
                        (size.height * scale).toInt().coerceAtLeast(1)
                    )
                }
            }
        }
    }.getOrNull()?.let { return it }

    val bytes = runCatching {
        context.contentResolver.openInputStream(uri)?.use { stream ->
            readBoundedBytes(stream, MAX_ATTACHMENT_THUMBNAIL_BYTES)
        }
    }.getOrNull() ?: return null
    return decodeSampledBitmap(bytes, safeTargetPx)
}

private fun readBoundedBytes(stream: InputStream, maxBytes: Int): ByteArray? {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(8 * 1024)
    var total = 0
    while (true) {
        val read = stream.read(buffer)
        if (read < 0) break
        total += read
        if (total > maxBytes) return null
        out.write(buffer, 0, read)
    }
    return out.toByteArray()
}

@Composable
private fun AskBarAnswerSlot(
    answerStateProvider: () -> AiAnswerState?,
    onCopyAnswer: (String) -> Unit,
    onContinueInGemini: (String) -> Unit,
    modifier: Modifier = Modifier,
    onStopAnswer: () -> Unit = {}
) {
    val answerState = answerStateProvider() ?: return
    Box(modifier = modifier.padding(horizontal = 20.dp)) {
        GeminiAnswerContent(
            answerState = answerState,
            onCopyAnswer = onCopyAnswer,
            onStopAnswer = onStopAnswer,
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
    onStopAnswer: () -> Unit = {},
    onContinueInGemini: (String) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val animationsEnabled by rememberAnimationsEnabled()
    val model = rememberAiModel(answerState.provider)
    var reported by rememberSaveable(answerState.provider, answerState.question) { mutableStateOf(false) }
    var reporting by remember { mutableStateOf(false) }
    var isExpanded by remember(answerState.provider, answerState.question) { mutableStateOf(false) }
    if (reporting && answerState is AiAnswerState.Answer) {
        ReportAiAnswerDialog(
            onDismiss = { reporting = false },
            onReport = { reason ->
                reporting = false
                reported = true
                if (!launchSafeIntent(context, aiAnswerReportIntent(answerState, model, reason))) {
                    android.widget.Toast.makeText(
                        context,
                        "No email app found. Send your report to $AI_REPORT_ADDRESS.",
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                }
            }
        )
    }
    val blocks = remember(answerState, reported) {
        if (answerState is AiAnswerState.Answer && !reported) parseMarkdownBlocks(answerState.text) else emptyList()
    }
    val isExpandable = answerState is AiAnswerState.Answer && !reported && (
        answerState.text.length >= ANSWER_EXPAND_CHAR_THRESHOLD ||
            answerState.text.count { it == '\n' } >= ANSWER_EXPAND_NEWLINE_THRESHOLD
        )
    val posture = com.pixel.intelligentsearch.core.ui.rememberEffectiveFoldablePosture()
    val tabletopBodyCap = if (posture.isTabletopPosture && posture.hingeBoundsDp != null) {
        // Keep the expanded answer plate strictly below the horizontal fold crease in Tabletop mode.
        val lowerDeckDp = (posture.windowHeightDp - posture.hingeBoundsDp.bottom - 148.dp).coerceIn(140.dp, ANSWER_EXPANDED_MAX_HEIGHT_DP.dp)
        lowerDeckDp
    } else {
        ANSWER_EXPANDED_MAX_HEIGHT_DP.dp
    }
    val maxBodyHeight by animateDpAsState(
        targetValue = if (isExpanded) tabletopBodyCap else minOf(ANSWER_COLLAPSED_MAX_HEIGHT_DP.dp, tabletopBodyCap),
        animationSpec = tween(
            durationMillis = if (animationsEnabled) 220 else 0,
            easing = EmphasizedDecelerate
        ),
        label = "gemini_answer_max_height"
    )
    val openLink = remember(context) {
        { url: String ->
            GeminiOverlayHandoff.openSafeWebUrl(context, url)
            Unit
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        when (answerState) {
            is AiAnswerState.Asking -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics { liveRegion = LiveRegionMode.Polite },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    ExpressiveLoadingIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
                    Text(
                        text = "Asking ${answerState.provider.displayName}…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = onStopAnswer,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Icon(Symbols.Filled.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Stop")
                    }
                }
            }
            is AiAnswerState.Answer -> {
                if (answerState.provider != AiProvider.GEMINI) {
                    Text(
                        text = answerState.provider.displayName,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        color = scheme.primary
                    )
                }
                if (reported) {
                    Text(
                        text = "You reported this answer, so it's hidden.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onSurfaceVariant,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .fillMaxWidth()
                            .heightIn(max = maxBodyHeight)
                            .verticalScroll(rememberScrollState())
                            .then(
                                if (answerState.done) {
                                    Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                                } else {
                                    Modifier
                                }
                            ),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SelectionContainer {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                blocks.forEach { block ->
                                    when (block) {
                                        is MarkdownBlock.CodeBlock -> GeminiCodeBlockCard(
                                            block = block,
                                            onCopy = { onCopyAnswer(block.code) }
                                        )
                                        is MarkdownBlock.TextBlock -> {
                                            val styled = remember(
                                                block,
                                                scheme.surfaceContainerHighest,
                                                scheme.primary,
                                                openLink
                                            ) {
                                                renderMarkdownTextBlock(
                                                    block = block,
                                                    codeBackground = scheme.surfaceContainerHighest,
                                                    linkColor = scheme.primary,
                                                    onOpenUrl = openLink
                                                )
                                            }
                                            Text(
                                                text = styled,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = scheme.onSurface
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        if (answerState.done && answerState.truncated) {
                            Text(
                                text = "Answer was cut short.",
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant
                            )
                        }
                    }
                }
                if (isExpandable || answerState.done || !answerState.done) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (!answerState.done) {
                            TextButton(
                                onClick = onStopAnswer,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Icon(Symbols.Filled.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Stop")
                            }
                        }
                        if (isExpandable) {
                            TextButton(
                                onClick = { isExpanded = !isExpanded },
                                modifier = Modifier.testTag(GEMINI_ANSWER_EXPAND_TAG),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Icon(
                                    imageVector = if (isExpanded) Symbols.Filled.ExpandLess else Symbols.Filled.ExpandMore,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(if (isExpanded) "Collapse" else "Expand")
                            }
                        }
                        if (answerState.done && !reported) {
                            TextButton(
                                onClick = { onCopyAnswer(answerState.text) },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Icon(Symbols.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Copy")
                            }
                        }
                        if (answerState.done) {
                            TextButton(
                                onClick = { onContinueInGemini(answerState.question) },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Icon(Symbols.Outlined.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Open in ${answerState.provider.displayName}")
                            }
                        }
                        if (answerState.done && !reported) {
                            TextButton(
                                onClick = { reporting = true },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Icon(Symbols.Outlined.Flag, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Report")
                            }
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
                    Text("Open in ${answerState.provider.displayName}")
                }
            }
        }
    }
}

@Composable
private fun GeminiCodeBlockCard(
    block: MarkdownBlock.CodeBlock,
    onCopy: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag(GEMINI_ANSWER_CODE_BLOCK_TAG),
        shape = RoundedCornerShape(12.dp),
        color = scheme.surfaceContainerHighest,
        border = BorderStroke(1.dp, scheme.outlineVariant.copy(alpha = 0.35f))
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(scheme.surfaceContainerHigh.copy(alpha = 0.7f))
                    .padding(start = 12.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = block.language?.takeIf { it.isNotBlank() } ?: "Code",
                    style = MaterialTheme.typography.labelMedium,
                    color = scheme.onSurfaceVariant,
                    fontFamily = FontFamily.Monospace
                )
                IconButton(onClick = onCopy) {
                    Icon(
                        imageVector = Symbols.Outlined.ContentCopy,
                        contentDescription = "Copy code",
                        tint = scheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            Text(
                text = block.code,
                fontFamily = FontFamily.Monospace,
                fontSize = 13.sp,
                lineHeight = 19.sp,
                color = scheme.onSurface,
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(12.dp)
            )
        }
    }
}
