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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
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

internal const val GEMINI_OVERLAY_PILL_TAG = "gemini_overlay_pill"
internal const val GEMINI_OVERLAY_ORB_TAG = "gemini_overlay_orb"
internal const val GEMINI_OVERLAY_ASK_BAR_TAG = "gemini_overlay_ask_bar"
internal const val GEMINI_OVERLAY_VOICE_BAR_TAG = "gemini_overlay_voice_bar"
internal const val GEMINI_OVERLAY_ATTACH_SHEET_TAG = "gemini_overlay_attach_sheet"
internal const val GEMINI_OVERLAY_SHARE_LIVE_CHIP_TAG = "gemini_overlay_share_live_chip"
internal const val GEMINI_OVERLAY_ADD_TAG = "gemini_overlay_add"
internal const val GEMINI_OVERLAY_SHARE_SCREEN_TAG = "gemini_overlay_share_screen"
internal const val GEMINI_OVERLAY_LIVE_TAG = "gemini_overlay_live"
internal const val GEMINI_OVERLAY_MIC_TAG = "gemini_overlay_mic"
internal const val GEMINI_OVERLAY_CLOSE_TAG = "gemini_overlay_close"

internal val EmphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1.0f)
internal val EmphasizedAccelerate = CubicBezierEasing(0.3f, 0.0f, 0.8f, 0.15f)

/** How long the screen squeezes in before the pill bursts out of it (the squeeze peaks at ~100ms). */
private const val OPENING_SQUEEZE_LEAD_MS = 70L

/**
 * Suspends until two frames have been presented: the overlay window's first frames carry the activity
 * launch and the shaders' compile, and an animation clock started before them loses its opening.
 */
private suspend fun awaitFirstPresentedFrames() {
    withFrameNanos { }
    withFrameNanos { }
}

/** Active surface displayed at the bottom of the screen. */
internal enum class GeminiOverlayMode {
    /** Floating 5-control Gemini pill (`1927.png`) with calm Gemini stars + conformal opening bezel wave. */
    Pill,
    /** Official Gemini Voice listening bar (`1931.png`) + docked `"Share screen with Live"` pill. */
    VoiceBar,
    /** Official Gemini "Ask Gemini" bar (`nat_over_settings.png` / `1929.png`) + docked `"Share screen with Live"` pill. */
    AskBar,
    /** Official Gemini `+` bottom sheet (`nat_plus_over_settings.png` / `1930.png`) sliding over the bar. */
    AttachSheet
}

/** An attached photo, video or file staged in the Gemini overlay before sending. */
@Immutable
data class GeminiAttachment(
    val uri: Uri,
    val label: String,
    val mimeType: String?
)

/**
 * Bottom-of-screen Gemini overlay matching Pixel 11 Pro XL Android 17 Gemini (`1927.png`, `1929.png`,
 * `1930.png`, `1931.png`, `off_swipe_right.mp4`, `off_t115.png`, `gem_plus.mp4`, `gem_voice_start.mp4`):
 * - Synchronized `1250ms` official Google wide-blurred billowing aurora + curl-noise particle swarm +
 *   non-pixelated astroid-to-dot bubble wave (pure Material You, zero hardcoded yellow/blue)
 * - Center-out organic pill unfurl (`orbBloom -> trackUnfurl -> innerButtons -> outerButtons`) that
 *   rests cleanly on [GeminiOverlayMode.Pill] after the opening animation finishes (never auto-opens `AskBar`)
 * - True-speech-gated 11-dot voice equalizer waiting calmly on `3.2dp` circular dots until speech
 * - Clean bare speaking-mouth icon (`GeminiLiveIcon`) on `VoiceBar` with zero circle behind it
 * - Exact `38dp`-radius `+` attachment sheet with modal scrim dim & `98dp` `42%`-squircle tiles
 */
@Composable
internal fun GeminiOverlayScreen(
    mode: GeminiOverlayMode,
    isListening: Boolean,
    voiceLevel: () -> Float,
    liveTranscript: String,
    promptText: String,
    attachment: GeminiAttachment?,
    answerState: AiAnswerState?,
    statusMessage: String?,
    closing: Boolean,
    rippleTrigger: Int,
    onPromptChange: (String) -> Unit,
    onSubmitPrompt: () -> Unit,
    onOpenAskBar: () -> Unit,
    onOpenAttachSheet: () -> Unit,
    onCloseAttachSheet: () -> Unit,
    onToggleMic: () -> Unit,
    onPickPhoto: () -> Unit,
    onOpenCamera: () -> Unit,
    onPickFile: () -> Unit,
    onOpenDrive: () -> Unit,
    onOpenMap: () -> Unit,
    onSelectTool: (String) -> Unit,
    onClearAttachment: () -> Unit,
    onShareScreen: () -> Unit,
    onOpenGeminiLive: () -> Unit = onShareScreen,
    onCopyAnswer: (String) -> Unit,
    onContinueInGemini: (String) -> Unit,
    onDismiss: () -> Unit,
    baseMode: GeminiOverlayMode? = null,
    isSpeechActive: Boolean = false,
    isAskBarExpanded: Boolean = true,
    onExpandAskBar: () -> Unit = {},
    onImeDismissedEmpty: () -> Unit = {},
    autoFocusAskBar: Boolean = true,
    previewBurst: Pair<Float, Float>? = null,
    holdOpening: Boolean = false,
    onOpeningSqueeze: () -> Unit = {},
    floatingLiveAvailable: Boolean = true
) {
    val modeState = rememberUpdatedState(mode)
    val baseModeState = rememberUpdatedState(baseMode)
    val isListeningState = rememberUpdatedState(isListening)
    val isSpeechActiveState = rememberUpdatedState(isSpeechActive)
    val liveTranscriptState = rememberUpdatedState(liveTranscript)
    val promptTextState = rememberUpdatedState(promptText)
    val attachmentState = rememberUpdatedState(attachment)
    val answerStateHolder = rememberUpdatedState(answerState)
    val statusMessageState = rememberUpdatedState(statusMessage)
    val closingState = rememberUpdatedState(closing)
    val rippleTriggerState = rememberUpdatedState(rippleTrigger)
    val isAskBarExpandedState = rememberUpdatedState(isAskBarExpanded)
    val autoFocusAskBarState = rememberUpdatedState(autoFocusAskBar)
    val floatingLiveAvailableState = rememberUpdatedState(floatingLiveAvailable)

    GeminiOverlayScreen(
        modeProvider = remember { { modeState.value } },
        isListeningProvider = remember { { isListeningState.value } },
        voiceLevel = voiceLevel,
        liveTranscriptProvider = remember { { liveTranscriptState.value } },
        promptTextProvider = remember { { promptTextState.value } },
        attachmentProvider = remember { { attachmentState.value } },
        answerStateProvider = remember { { answerStateHolder.value } },
        statusMessageProvider = remember { { statusMessageState.value } },
        closingProvider = remember { { closingState.value } },
        rippleTriggerProvider = remember { { rippleTriggerState.value } },
        onPromptChange = onPromptChange,
        onSubmitPrompt = onSubmitPrompt,
        onOpenAskBar = onOpenAskBar,
        onOpenAttachSheet = onOpenAttachSheet,
        onCloseAttachSheet = onCloseAttachSheet,
        onToggleMic = onToggleMic,
        onPickPhoto = onPickPhoto,
        onOpenCamera = onOpenCamera,
        onPickFile = onPickFile,
        onOpenDrive = onOpenDrive,
        onOpenMap = onOpenMap,
        onSelectTool = onSelectTool,
        onClearAttachment = onClearAttachment,
        onShareScreen = onShareScreen,
        onOpenGeminiLive = onOpenGeminiLive,
        onCopyAnswer = onCopyAnswer,
        onContinueInGemini = onContinueInGemini,
        onDismiss = onDismiss,
        baseModeProvider = remember { { baseModeState.value } },
        isSpeechActiveProvider = remember { { isSpeechActiveState.value } },
        isAskBarExpandedProvider = remember { { isAskBarExpandedState.value } },
        onExpandAskBar = onExpandAskBar,
        onImeDismissedEmpty = onImeDismissedEmpty,
        autoFocusAskBarProvider = remember { { autoFocusAskBarState.value } },
        previewBurst = previewBurst,
        holdOpening = holdOpening,
        onOpeningSqueeze = onOpeningSqueeze,
        floatingLiveAvailableProvider = remember { { floatingLiveAvailableState.value } }
    )
}

/**
 * State-deferred overload of [GeminiOverlayScreen] that reads high-frequency dictation, prompt,
 * attachment, and streaming AI answer state only in the leaf composables that display them,
 * preventing keystrokes, partial voice words, speech-activity blips, and streaming tokens from
 * recomposing the theme, scrims, opening wave, or pill chrome.
 */
@Composable
internal fun GeminiOverlayScreen(
    modeProvider: () -> GeminiOverlayMode,
    isListeningProvider: () -> Boolean,
    voiceLevel: () -> Float,
    liveTranscriptProvider: () -> String,
    promptTextProvider: () -> String,
    attachmentProvider: () -> GeminiAttachment?,
    answerStateProvider: () -> AiAnswerState?,
    statusMessageProvider: () -> String?,
    closingProvider: () -> Boolean,
    rippleTriggerProvider: () -> Int,
    onPromptChange: (String) -> Unit,
    onSubmitPrompt: () -> Unit,
    onOpenAskBar: () -> Unit,
    onOpenAttachSheet: () -> Unit,
    onCloseAttachSheet: () -> Unit,
    onToggleMic: () -> Unit,
    onPickPhoto: () -> Unit,
    onOpenCamera: () -> Unit,
    onPickFile: () -> Unit,
    onOpenDrive: () -> Unit,
    onOpenMap: () -> Unit,
    onSelectTool: (String) -> Unit,
    onClearAttachment: () -> Unit,
    onShareScreen: () -> Unit,
    onOpenGeminiLive: () -> Unit = onShareScreen,
    onCopyAnswer: (String) -> Unit,
    onContinueInGemini: (String) -> Unit,
    onDismiss: () -> Unit,
    baseModeProvider: () -> GeminiOverlayMode? = { null },
    isSpeechActiveProvider: () -> Boolean = { false },
    isAskBarExpandedProvider: () -> Boolean = { true },
    onExpandAskBar: () -> Unit = {},
    onImeDismissedEmpty: () -> Unit = {},
    autoFocusAskBarProvider: () -> Boolean = { true },
    previewBurst: Pair<Float, Float>? = null,
    holdOpening: Boolean = false,
    onOpeningSqueeze: () -> Unit = {},
    floatingLiveAvailableProvider: () -> Boolean = { true }
) {
    val mode = modeProvider()
    val baseMode = baseModeProvider()
    val closing = closingProvider()
    val rippleTrigger = rippleTriggerProvider()
    val scheme = MaterialTheme.colorScheme
    val palette = remember(scheme) { geminiOverlayPalette(scheme) }
    val animationsEnabled by rememberAnimationsEnabled()
    val context = LocalContext.current
    val view = LocalView.current
    val playTapHaptic = remember(context, view) {
        { PixelHapticEngine.playButtonTap(context, view) }
    }
    val playCancelHaptic = remember(context, view) {
        { runCatching { PixelHapticEngine.get(context) }.getOrNull()?.performPredictiveBackCancelHaptic(view); Unit }
    }

    // Collapse expanded empty AskBar smoothly if user hides the keyboard via IME Back/chevron.
    AskBarImeAutoCollapse(
        modeProvider = modeProvider,
        isAskBarExpandedProvider = isAskBarExpandedProvider,
        promptTextProvider = promptTextProvider,
        attachmentProvider = attachmentProvider,
        answerStateProvider = answerStateProvider,
        statusMessageProvider = statusMessageProvider,
        onImeDismissedEmpty = onImeDismissedEmpty
    )

    // Center-out staggered opening clocks (`0..295ms`), synchronized with the unified 1250ms opening wave.
    val scrimAppear = remember { Animatable(if (animationsEnabled || holdOpening) 0f else 1f) }
    val orbBloom = remember { Animatable(if (animationsEnabled || holdOpening) 0f else 1f) }
    val trackUnfurl = remember { Animatable(if (animationsEnabled || holdOpening) 0f else 1f) }
    val innerButtons = remember { Animatable(if (animationsEnabled || holdOpening) 0f else 1f) }
    val outerButtons = remember { Animatable(if (animationsEnabled || holdOpening) 0f else 1f) }

    // If holdOpening already paused the window while prefetching a clean screen, first frames were already presented.
    var heldBeforeOpen by remember(rippleTrigger) { mutableStateOf(holdOpening) }
    if (holdOpening) heldBeforeOpen = true

    LaunchedEffect(closing, rippleTrigger, animationsEnabled, holdOpening) {
        if (holdOpening && !closing) {
            scrimAppear.snapTo(0f)
            orbBloom.snapTo(0f)
            trackUnfurl.snapTo(0f)
            innerButtons.snapTo(0f)
            outerButtons.snapTo(0f)
            return@LaunchedEffect
        }
        if (!animationsEnabled) {
            val target = if (closing) 0f else 1f
            scrimAppear.snapTo(target)
            orbBloom.snapTo(target)
            trackUnfurl.snapTo(target)
            innerButtons.snapTo(target)
            outerButtons.snapTo(target)
            return@LaunchedEffect
        }
        if (closing) {
            coroutineScope {
                val spec = tween<Float>(durationMillis = 190, easing = EmphasizedAccelerate)
                launch { scrimAppear.animateTo(0f, spec) }
                launch { orbBloom.animateTo(0f, spec) }
                launch { trackUnfurl.animateTo(0f, spec) }
                launch { innerButtons.animateTo(0f, spec) }
                launch { outerButtons.animateTo(0f, spec) }
            }
        } else {
            scrimAppear.snapTo(0f)
            orbBloom.snapTo(0f)
            trackUnfurl.snapTo(0f)
            innerButtons.snapTo(0f)
            outerButtons.snapTo(0f)
            // Start on the first frame actually on screen (the window's first frames carry the launch and
            // shader-compile hitch), unless holdOpening already waited for those frames.
            if (!heldBeforeOpen) awaitFirstPresentedFrames()
            // The screen squeezes in first (see GeminiOpeningEdgeWave); when prefetch already held opening,
            // trim the lead so the pill pops out crisply without feeling sluggish.
            delay(if (heldBeforeOpen) 25L else OPENING_SQUEEZE_LEAD_MS)
            coroutineScope {
                launch { scrimAppear.animateTo(1f, tween(240, easing = EmphasizedDecelerate)) }
                launch { orbBloom.animateTo(1f, spring(dampingRatio = 0.62f, stiffness = 380f)) }
                launch {
                    delay(20L)
                    trackUnfurl.animateTo(1f, tween(220, easing = EmphasizedDecelerate))
                }
                launch {
                    delay(40L)
                    innerButtons.animateTo(1f, tween(210, easing = EmphasizedDecelerate))
                }
                launch {
                    delay(75L)
                    outerButtons.animateTo(1f, tween(220, easing = EmphasizedDecelerate))
                }
            }
        }
    }

    // Single authoritative opening timeline (`0..OPENING_WAVE_SECONDS` = 1250ms): drives BOTH the
    // full-screen official Google wave AND the bubble sparkle wave in exact lockstep, then rests
    // cleanly on Pill without automatically opening AskBar.
    val burstProgress = remember { Animatable(previewBurst?.first ?: 0f) }
    val burstStrength = remember { Animatable(previewBurst?.second ?: 0f) }
    val latestOnOpeningSqueeze by rememberUpdatedState(onOpeningSqueeze)
    var squeezePlayedForTrigger by remember(rippleTrigger) { mutableStateOf(false) }
    LaunchedEffect(closing, rippleTrigger, animationsEnabled, previewBurst, holdOpening) {
        if (previewBurst != null) {
            burstProgress.snapTo(previewBurst.first)
            burstStrength.snapTo(previewBurst.second)
            return@LaunchedEffect
        }
        if (closing) {
            // Stop advancing the opening wave; visibilityAlpha fades any in-flight wave cleanly with scrimAppear.
            return@LaunchedEffect
        }
        if (holdOpening) {
            burstProgress.snapTo(0f)
            burstStrength.snapTo(0f)
            return@LaunchedEffect
        }
        if (!animationsEnabled) {
            burstProgress.snapTo(0f)
            burstStrength.snapTo(0f)
            if (!squeezePlayedForTrigger) {
                squeezePlayedForTrigger = true
                latestOnOpeningSqueeze()
            }
            return@LaunchedEffect
        }
        burstProgress.snapTo(0f)
        burstStrength.snapTo(0f)
        if (!heldBeforeOpen) awaitFirstPresentedFrames()
        burstStrength.snapTo(1f)
        // The squeeze haptic swells as the screen pinches in and clicks at its peak.
        if (!squeezePlayedForTrigger) {
            squeezePlayedForTrigger = true
            latestOnOpeningSqueeze()
        }
        burstProgress.animateTo(
            1f,
            tween(durationMillis = (OPENING_WAVE_SECONDS * 1000f).toInt(), easing = LinearEasing)
        )
        burstStrength.snapTo(0f)
    }

    // Underlying base surface beneath '+' AttachSheet (caller can provide authoritative baseMode).
    var rememberedBaseMode by remember {
        mutableStateOf(if (mode == GeminiOverlayMode.AttachSheet) GeminiOverlayMode.Pill else mode)
    }
    if (mode != GeminiOverlayMode.AttachSheet) {
        rememberedBaseMode = mode
    }
    val resolvedBaseMode = baseMode?.takeIf { it != GeminiOverlayMode.AttachSheet } ?: rememberedBaseMode
    val sheetOpen = mode == GeminiOverlayMode.AttachSheet

    val sheetScrimAlphaState = animateFloatAsState(
        targetValue = if (sheetOpen && !closing) (if (palette.isDark) 0.36f else 0.24f) else 0f,
        animationSpec = tween(
            durationMillis = if (!animationsEnabled) 0 else if (sheetOpen && !closing) 200 else 190,
            easing = if (sheetOpen && !closing) EmphasizedDecelerate else EmphasizedAccelerate
        ),
        label = "gemini_sheet_scrim"
    )
    val layerAAlphaState = animateFloatAsState(
        targetValue = if (sheetOpen) 0f else 1f,
        animationSpec = tween(
            durationMillis = if (!animationsEnabled) 0 else if (sheetOpen) 90 else 190,
            delayMillis = if (!animationsEnabled || sheetOpen) 0 else 55,
            easing = if (sheetOpen) LinearEasing else EmphasizedDecelerate
        ),
        label = "gemini_layer_a_alpha"
    )

    val overlayPaneTitle = when (mode) {
        GeminiOverlayMode.Pill -> "Gemini overlay"
        GeminiOverlayMode.VoiceBar -> "Gemini voice input"
        GeminiOverlayMode.AskBar -> "Ask Gemini"
        GeminiOverlayMode.AttachSheet -> "Gemini attachments and tools"
    }

    val isPillBase = resolvedBaseMode == GeminiOverlayMode.Pill
    val barScrimAlphaState = animateFloatAsState(
        targetValue = if (!isPillBase && !sheetOpen && !closing) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (!animationsEnabled) 0 else if (!isPillBase && !sheetOpen && !closing) 220 else 190,
            easing = if (!isPillBase && !sheetOpen && !closing) EmphasizedDecelerate else EmphasizedAccelerate
        ),
        label = "gemini_bar_scrim"
    )

    val showOpeningWave by remember(previewBurst) {
        derivedStateOf { previewBurst != null || burstProgress.value < 0.998f }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .semantics { paneTitle = overlayPaneTitle }
            .drawWithCache {
                val topY = size.height * 0.90f
                val scrimTopLeft = Offset(0f, topY)
                val scrimSize = Size(size.width, size.height - topY)
                val barScrimBrush = Brush.verticalGradient(
                    0.0f to Color.Transparent,
                    0.60f to palette.scrimBottom.copy(alpha = palette.scrimBottom.alpha * 0.45f),
                    1.0f to palette.scrimBottom,
                    startY = topY,
                    endY = size.height
                )
                onDrawBehind {
                    val sheetAlpha = sheetScrimAlphaState.value
                    if (sheetAlpha > 0.001f) {
                        drawRect(Color.Black.copy(alpha = sheetAlpha))
                    }
                    val barAlpha = (scrimAppear.value * barScrimAlphaState.value).coerceIn(0f, 1f)
                    if (barAlpha > 0.001f) {
                        drawRect(
                            brush = barScrimBrush,
                            topLeft = scrimTopLeft,
                            size = scrimSize,
                            alpha = barAlpha
                        )
                    }
                }
            }
            .pointerInput(mode) {
                detectTapGestures {
                    playCancelHaptic()
                    if (mode == GeminiOverlayMode.AttachSheet) onCloseAttachSheet()
                    else onDismiss()
                }
            }
    ) {
        // Full-screen conformal hardware-bezel opening aurora + curved-row bottom sparkle matrix.
        // Kept mounted while active so tapping '+' or dismissing mid-wave fades gracefully via visibilityAlpha,
        // and unmounted once the opening wave finishes (>= 0.998f) to free the full-screen draw node.
        if (showOpeningWave) {
            GeminiOpeningEdgeWave(
                palette = palette,
                burstProgress = { burstProgress.value },
                burstStrength = { burstStrength.value },
                visibilityAlpha = { layerAAlphaState.value * scrimAppear.value.coerceIn(0f, 1f) },
                allowPreview = previewBurst != null
            )
        }

        // Full-size overlay container without any full-screen alpha graphicsLayer: alpha lives strictly
        // on the bottom-anchored content boxes so open/close/sheet fades never allocate a full-screen GPU FBO.
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.BottomCenter
        ) {
            // Layer A: Floating Pill <-> Unified Morphing Voice/Ask Bar.
            // Outer fillMaxSize Box handles sheet-open touch/focus/semantics interception without a graphicsLayer.
            val latestOnCloseSheet by rememberUpdatedState(onCloseAttachSheet)
            Box(
                contentAlignment = Alignment.BottomCenter,
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (sheetOpen) {
                            Modifier
                                .clearAndSetSemantics {}
                                .focusProperties { onEnter = { cancelFocusChange() } }
                                .focusGroup()
                                .pointerInput(Unit) {
                                    awaitPointerEventScope {
                                        var downPos: Offset? = null
                                        val touchSlopSq = viewConfiguration.touchSlop * viewConfiguration.touchSlop
                                        while (true) {
                                            val event = awaitPointerEvent(PointerEventPass.Initial)
                                            val first = event.changes.firstOrNull()
                                            if (first != null) {
                                                if (first.pressed && !first.previousPressed) {
                                                    downPos = first.position
                                                } else if (!first.pressed && first.previousPressed) {
                                                    val start = downPos
                                                    downPos = null
                                                    if (start != null) {
                                                        val delta = first.position - start
                                                        if (delta.x * delta.x + delta.y * delta.y <= touchSlopSq) {
                                                            playCancelHaptic()
                                                            latestOnCloseSheet()
                                                        }
                                                    }
                                                }
                                            }
                                            event.changes.forEach { it.consume() }
                                        }
                                    }
                                }
                        } else {
                            Modifier
                        }
                    )
            ) {
                // Pill -> Ask/Voice bar: stars collapse back into the orb while the bar plate grows out of it.
                // Driven via Animatable + derivedStateOf + graphicsLayer so zero recompositions happen per frame.
                val pillToBarMorph = remember { Animatable(if (isPillBase) 0f else 1f) }
                var lastMorphTrigger by remember { mutableIntStateOf(rippleTrigger) }
                LaunchedEffect(isPillBase, rippleTrigger, animationsEnabled) {
                    val triggerChanged = rippleTrigger != lastMorphTrigger
                    lastMorphTrigger = rippleTrigger
                    val target = if (isPillBase) 0f else 1f
                    if (!animationsEnabled || triggerChanged) {
                        pillToBarMorph.snapTo(target)
                    } else {
                        pillToBarMorph.animateTo(
                            targetValue = target,
                            animationSpec = tween(
                                durationMillis = if (isPillBase) 260 else 340,
                                easing = LinearEasing
                            )
                        )
                    }
                }
                val pillMounted by remember { derivedStateOf { pillToBarMorph.value < 0.45f } }
                val barMounted by remember { derivedStateOf { pillToBarMorph.value > 0.01f } }
                val barReadyForImeState = remember(animationsEnabled) {
                    derivedStateOf { !animationsEnabled || pillToBarMorph.value >= 0.72f }
                }
                val resolvedAutoFocusAskBarProvider = remember(autoFocusAskBarProvider, barReadyForImeState) {
                    { autoFocusAskBarProvider() && barReadyForImeState.value }
                }

                Box(
                    contentAlignment = Alignment.BottomCenter,
                    modifier = Modifier.graphicsLayer {
                        alpha = (scrimAppear.value * layerAAlphaState.value).coerceIn(0f, 1f)
                        clip = false
                    }
                ) {
                    if (pillMounted) {
                        Box(modifier = if (!isPillBase) Modifier.clearAndSetSemantics {} else Modifier) {
                            GeminiFloatingPill(
                                palette = palette,
                                orbBloom = { orbBloom.value },
                                trackUnfurl = { trackUnfurl.value },
                                innerButtons = { innerButtons.value },
                                outerButtons = { outerButtons.value },
                                bubbleAppear = {
                                    if (!animationsEnabled && previewBurst == null) {
                                        0f
                                    } else {
                                        val t = burstProgress.value * OPENING_WAVE_SECONDS
                                        (geminiBubbleOpeningEnvelope(t) * burstStrength.value * scrimAppear.value)
                                            .coerceIn(0f, 1f)
                                    }
                                },
                                bubbleWaveStrength = {
                                    if (!animationsEnabled && previewBurst == null) {
                                        0f
                                    } else {
                                        val t = burstProgress.value * OPENING_WAVE_SECONDS
                                        (geminiBubbleOpeningEnvelope(t) * burstStrength.value)
                                            .coerceIn(0f, 1f)
                                    }
                                },
                                bubbleWaveTime = {
                                    if (!animationsEnabled && previewBurst == null) {
                                        0f
                                    } else {
                                        burstProgress.value * OPENING_WAVE_SECONDS
                                    }
                                },
                                morphOut = {
                                    EmphasizedAccelerate.transform((pillToBarMorph.value / 0.42f).coerceIn(0f, 1f))
                                },
                                enabled = isPillBase && !sheetOpen && !closing,
                                swipeEnabled = !sheetOpen && isPillBase && !closing,
                                onAddClick = onOpenAttachSheet,
                                onShareScreenClick = onShareScreen,
                                onOrbClick = onOpenAskBar,
                                onMicClick = onToggleMic,
                                onCloseClick = onDismiss,
                                onSwipeUp = {
                                    playTapHaptic()
                                    onOpenAskBar()
                                },
                                onSwipeDown = {
                                    playCancelHaptic()
                                    onDismiss()
                                },
                                floatingLiveAvailable = floatingLiveAvailableProvider(),
                                onOpenCamera = onOpenCamera
                            )
                        }
                    }

                    if (barMounted) {
                        Box(
                            modifier = Modifier
                                .then(if (isPillBase) Modifier.clearAndSetSemantics {} else Modifier)
                                .graphicsLayer {
                                    val p = pillToBarMorph.value
                                    val tIn = ((p - 0.06f) / 0.94f).coerceIn(0f, 1f)
                                    val ex = EmphasizedDecelerate.transform(tIn)
                                    val ey = EmphasizedDecelerate.transform((tIn * 1.65f).coerceAtMost(1f))
                                    alpha = if (!animationsEnabled) 1f else (tIn / 0.28f).coerceIn(0f, 1f)
                                    transformOrigin = TransformOrigin(0.5f, 0.82f)
                                    scaleX = 0.28f + 0.72f * ex
                                    scaleY = 0.68f + 0.32f * ey
                                    translationY = -4.dp.toPx() * (1f - ey)
                                    clip = false
                                }
                        ) {
                            UnifiedGeminiInputBar(
                                isVoiceMode = resolvedBaseMode == GeminiOverlayMode.VoiceBar,
                                isAskBarExpandedProvider = isAskBarExpandedProvider,
                                isSheetOpen = sheetOpen,
                                palette = palette,
                                isListeningProvider = isListeningProvider,
                                isSpeechActiveProvider = isSpeechActiveProvider,
                                voiceLevel = voiceLevel,
                                liveTranscriptProvider = liveTranscriptProvider,
                                promptTextProvider = promptTextProvider,
                                attachmentProvider = attachmentProvider,
                                answerStateProvider = answerStateProvider,
                                statusMessageProvider = statusMessageProvider,
                                autoFocusAskBarProvider = resolvedAutoFocusAskBarProvider,
                                onPromptChange = onPromptChange,
                                onSubmitPrompt = onSubmitPrompt,
                                onExpandAskBar = onExpandAskBar,
                                onAddClick = onOpenAttachSheet,
                                onMicClick = onToggleMic,
                                onShareScreenClick = onShareScreen,
                                onLiveClick = onOpenGeminiLive,
                                onClearAttachment = onClearAttachment,
                                onCopyAnswer = onCopyAnswer,
                                onContinueInGemini = onContinueInGemini,
                                onSwipeDown = {
                                    playCancelHaptic()
                                    onDismiss()
                                },
                                floatingLiveAvailableProvider = floatingLiveAvailableProvider
                            )
                        }
                    }
                }
            }

            // Layer B: Extended '+' bottom sheet sliding cleanly UP over the fading bar (`nat_plus_over_settings.png`).
            AnimatedVisibility(
                visible = sheetOpen,
                modifier = Modifier.graphicsLayer {
                    alpha = scrimAppear.value.coerceIn(0f, 1f)
                    clip = false
                },
                enter = if (!animationsEnabled) {
                    fadeIn(tween(0))
                } else {
                    slideInVertically(tween(320, easing = EmphasizedDecelerate)) { (it * 0.45f).toInt() } +
                        fadeIn(tween(110, easing = LinearEasing))
                },
                exit = if (!animationsEnabled) {
                    fadeOut(tween(0))
                } else {
                    slideOutVertically(tween(220, easing = EmphasizedAccelerate)) { (it * 0.55f).toInt() } +
                        fadeOut(tween(160, delayMillis = 40, easing = EmphasizedAccelerate))
                }
            ) {
                OfficialGeminiAttachSheet(
                    palette = palette,
                    enabled = sheetOpen && !closing,
                    onScreen = onShareScreen,
                    onPhotos = onPickPhoto,
                    onCamera = onOpenCamera,
                    onFiles = onPickFile,
                    onDrive = onOpenDrive,
                    onMap = onOpenMap,
                    onCreateImages = { onSelectTool("Create an image of ") },
                    onCreateVideos = { onSelectTool("Create a video of ") },
                    onCreateMusic = { onSelectTool("Create music: ") },
                    onCanvas = { onSelectTool("Canvas: ") },
                    onSwipeDown = {
                        playCancelHaptic()
                        onCloseAttachSheet()
                    },
                    floatingLiveAvailable = floatingLiveAvailableProvider()
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AskBarImeAutoCollapse(
    modeProvider: () -> GeminiOverlayMode,
    isAskBarExpandedProvider: () -> Boolean,
    promptTextProvider: () -> String,
    attachmentProvider: () -> GeminiAttachment?,
    answerStateProvider: () -> AiAnswerState?,
    statusMessageProvider: () -> String?,
    onImeDismissedEmpty: () -> Unit
) {
    val imeVisible = WindowInsets.isImeVisible
    var prevImeVisible by remember { mutableStateOf(imeVisible) }
    val latestOnImeDismissedEmpty by rememberUpdatedState(onImeDismissedEmpty)
    LaunchedEffect(imeVisible) {
        val justHid = prevImeVisible && !imeVisible
        prevImeVisible = imeVisible
        if (justHid &&
            modeProvider() == GeminiOverlayMode.AskBar &&
            isAskBarExpandedProvider() &&
            promptTextProvider().isEmpty() &&
            attachmentProvider() == null &&
            answerStateProvider() == null &&
            statusMessageProvider().isNullOrBlank()
        ) {
            latestOnImeDismissedEmpty()
        }
    }
}

/** Cumulative dp-scaled vertical swipe trigger firing at most once per gesture. */
@Composable
internal fun Modifier.verticalSwipeTrigger(
    enabled: Boolean = true,
    threshold: Dp = 40.dp,
    onSwipeUp: (() -> Unit)? = null,
    onSwipeDown: (() -> Unit)? = null
): Modifier {
    val latestUp by rememberUpdatedState(onSwipeUp)
    val latestDown by rememberUpdatedState(onSwipeDown)
    val thresholdPx = with(LocalDensity.current) { threshold.toPx() }
    return this.pointerInput(enabled, thresholdPx) {
        if (!enabled) return@pointerInput
        var total = 0f
        var triggered = false
        detectVerticalDragGestures(
            onDragStart = {
                total = 0f
                triggered = false
            },
            onDragEnd = {
                total = 0f
                triggered = false
            },
            onDragCancel = {
                total = 0f
                triggered = false
            }
        ) { change, dragAmount ->
            if (triggered) return@detectVerticalDragGestures
            if ((total > 0f && dragAmount < 0f) || (total < 0f && dragAmount > 0f)) {
                total = 0f
            }
            total += dragAmount
            when {
                latestUp != null && total <= -thresholdPx -> {
                    triggered = true
                    change.consume()
                    latestUp?.invoke()
                }
                latestDown != null && total >= thresholdPx -> {
                    triggered = true
                    change.consume()
                    latestDown?.invoke()
                }
            }
        }
    }
}
