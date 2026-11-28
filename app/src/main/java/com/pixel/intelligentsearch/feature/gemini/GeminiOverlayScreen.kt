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
import androidx.compose.ui.draw.drawBehind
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

private val EmphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1.0f)
private val EmphasizedAccelerate = CubicBezierEasing(0.3f, 0.0f, 0.8f, 0.15f)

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
@OptIn(ExperimentalLayoutApi::class)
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
    onOpeningSqueeze: () -> Unit = {}
) {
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
    val imeVisible = WindowInsets.isImeVisible
    var prevImeVisible by remember { mutableStateOf(imeVisible) }
    val latestOnImeDismissedEmpty by rememberUpdatedState(onImeDismissedEmpty)
    LaunchedEffect(imeVisible, mode, isAskBarExpanded, promptText, attachment, answerState, statusMessage) {
        val justHid = prevImeVisible && !imeVisible
        prevImeVisible = imeVisible
        if (justHid &&
            mode == GeminiOverlayMode.AskBar &&
            isAskBarExpanded &&
            promptText.isEmpty() &&
            attachment == null &&
            answerState == null &&
            statusMessage.isNullOrBlank()
        ) {
            latestOnImeDismissedEmpty()
        }
    }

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

    Box(
        modifier = Modifier
            .fillMaxSize()
            .semantics { paneTitle = overlayPaneTitle }
            .drawBehind {
                val sheetAlpha = sheetScrimAlphaState.value
                if (sheetAlpha > 0.001f) {
                    drawRect(Color.Black.copy(alpha = sheetAlpha))
                }
                val barAlpha = (scrimAppear.value * barScrimAlphaState.value).coerceIn(0f, 1f)
                if (barAlpha > 0.001f) {
                    val topY = size.height * 0.90f
                    drawRect(
                        brush = Brush.verticalGradient(
                            0.0f to Color.Transparent,
                            0.60f to palette.scrimBottom.copy(alpha = palette.scrimBottom.alpha * 0.45f * barAlpha),
                            1.0f to palette.scrimBottom.copy(alpha = palette.scrimBottom.alpha * barAlpha),
                            startY = topY,
                            endY = size.height
                        ),
                        topLeft = Offset(0f, topY),
                        size = Size(size.width, size.height - topY)
                    )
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
        // Kept mounted so tapping '+' or dismissing mid-wave fades gracefully via visibilityAlpha!
        GeminiOpeningEdgeWave(
            palette = palette,
            burstProgress = { burstProgress.value },
            burstStrength = { burstStrength.value },
            visibilityAlpha = { layerAAlphaState.value * scrimAppear.value.coerceIn(0f, 1f) },
            allowPreview = previewBurst != null
        )

        // Full-size overlay container (must stay fillMaxSize so its offscreen alpha layer never clips the
        // 264dp star field, 92dp orb, or bar shadow to a sharp horizontal rectangle during fade-in/out!).
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = scrimAppear.value.coerceIn(0f, 1f)
                    clip = false
                },
            contentAlignment = Alignment.BottomCenter
        ) {
            // Layer A: Floating Pill <-> Unified Morphing Voice/Ask Bar.
            // Kept fillMaxSize so layerAAlpha's offscreen buffer never clips the overflowing star halo!
            val latestOnCloseSheet by rememberUpdatedState(onCloseAttachSheet)
            Box(
                contentAlignment = Alignment.BottomCenter,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        alpha = layerAAlphaState.value
                        clip = false
                    }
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
                val barReadyForIme by remember(animationsEnabled) {
                    derivedStateOf { !animationsEnabled || pillToBarMorph.value >= 0.72f }
                }

                Box(contentAlignment = Alignment.BottomCenter) {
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
                                }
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
                                isAskBarExpanded = isAskBarExpanded,
                                isSheetOpen = sheetOpen,
                                palette = palette,
                                isListening = isListening,
                                isSpeechActive = isSpeechActive,
                                voiceLevel = voiceLevel,
                                liveTranscript = liveTranscript,
                                promptText = promptText,
                                attachment = attachment,
                                answerState = answerState,
                                statusMessage = statusMessage,
                                autoFocusAskBar = autoFocusAskBar && barReadyForIme,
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
                                }
                            )
                        }
                    }
                }
            }

            // Layer B: Extended '+' bottom sheet sliding cleanly UP over the fading bar (`nat_plus_over_settings.png`).
            AnimatedVisibility(
                visible = sheetOpen,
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
                    }
                )
            }
        }
    }
}

/**
 * Initial 5-control floating Gemini pill (`1927.png`) anchored cleanly above the navigation bar
 * (`56dp` layout track + unbounded `272dp` star field & `104dp` orb centered on the track so the pill
 * never hovers 90dp too high!) with center-out organic unfurl choreography.
 */
@Composable
private fun GeminiFloatingPill(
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
    onSwipeDown: () -> Unit
) {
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
            .verticalSwipeTrigger(enabled = swipeEnabled, onSwipeUp = onSwipeUp, onSwipeDown = onSwipeDown)
    ) {
        // Layer 1: Sculpted obsidian/porcelain Material You stadium pill track matching the speaking/typing bar.
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 26.dp)
                .padding(horizontal = 16.dp)
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .height(56.dp)
                .graphicsLayer {
                    val u = trackUnfurl().coerceIn(0f, 1f)
                    val m = morphOut().coerceIn(0f, 1f)
                    val ob = orbBloom()
                    scaleX = (0.28f + 0.72f * u) * (1f - 0.25f * m)
                    scaleY = 1f - 0.10f * m
                    translationY = (1f - ob) * 10.dp.toPx() + 6.dp.toPx() * m
                    alpha = (u * 2.0f).coerceIn(0f, 1f) * (1f - m * 1.15f).coerceIn(0f, 1f)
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

        // Layer 2+3: Gemini sparkle halftone around the orb; wave rolls inward & flows smoothly up
        // along the circular orb wall. NO alpha on graphicsLayer (shader handles appear directly ->
        // ZERO offscreen square FBO allocation!).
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
                        val sc = (0.68f + 0.32f * ob).coerceAtLeast(0.5f) * (1f - 0.45f * m)
                        scaleX = sc
                        scaleY = sc
                        translationY = (1f - ob) * 10.dp.toPx() + 6.dp.toPx() * m
                        clip = false
                    }
            ) {
                GeminiBubbleRippleField(
                    palette = palette,
                    appear = { (bubbleAppear() * (1f - morphOut() * 1.35f)).coerceIn(0f, 1f) },
                    size = 264.dp,
                    orbRimRadius = 41.5.dp,
                    waveStrength = bubbleWaveStrength,
                    time = bubbleWaveTime
                )
            }
        }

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
                                val p = outerButtons().coerceIn(0f, 1f)
                                val m = morphOut().coerceIn(0f, 1f)
                                val sc = (0.56f + 0.44f * p) * (1f - 0.22f * m)
                                scaleX = sc
                                scaleY = sc
                                translationX = 48.dp.toPx() * (1f - p)
                                translationY = (1f - p) * 6.dp.toPx() + 8.dp.toPx() * m
                                alpha = (p * 1.9f).coerceIn(0f, 1f) * (1f - m * 1.65f).coerceIn(0f, 1f)
                            }
                            .testTag(GEMINI_OVERLAY_ADD_TAG),
                        onClick = onAddClick
                    )
                    GeminiPillCircleButton(
                        icon = ShareScreenIcon,
                        contentDescription = "Open Gemini Live",
                        palette = palette,
                        enabled = enabled,
                        modifier = Modifier
                            .graphicsLayer {
                                val p = innerButtons().coerceIn(0f, 1f)
                                val m = morphOut().coerceIn(0f, 1f)
                                val sc = (0.64f + 0.36f * p) * (1f - 0.22f * m)
                                scaleX = sc
                                scaleY = sc
                                translationX = 26.dp.toPx() * (1f - p)
                                translationY = (1f - p) * 6.dp.toPx() + 8.dp.toPx() * m
                                alpha = (p * 1.9f).coerceIn(0f, 1f) * (1f - m * 1.65f).coerceIn(0f, 1f)
                            }
                            .testTag(GEMINI_OVERLAY_SHARE_SCREEN_TAG),
                        onClick = onShareScreenClick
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
                                val p = innerButtons().coerceIn(0f, 1f)
                                val m = morphOut().coerceIn(0f, 1f)
                                val sc = (0.64f + 0.36f * p) * (1f - 0.22f * m)
                                scaleX = sc
                                scaleY = sc
                                translationX = -26.dp.toPx() * (1f - p)
                                translationY = (1f - p) * 6.dp.toPx() + 8.dp.toPx() * m
                                alpha = (p * 1.9f).coerceIn(0f, 1f) * (1f - m * 1.65f).coerceIn(0f, 1f)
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
                                val p = outerButtons().coerceIn(0f, 1f)
                                val m = morphOut().coerceIn(0f, 1f)
                                val sc = (0.56f + 0.44f * p) * (1f - 0.22f * m)
                                scaleX = sc
                                scaleY = sc
                                translationX = -48.dp.toPx() * (1f - p)
                                translationY = (1f - p) * 6.dp.toPx() + 8.dp.toPx() * m
                                alpha = (p * 1.9f).coerceIn(0f, 1f) * (1f - m * 1.65f).coerceIn(0f, 1f)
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
                val ob = orbBloom().coerceIn(0f, 1f)
                val m = morphOut().coerceIn(0f, 1f)
                (ob * 2.2f).coerceIn(0f, 1f) * (1f - m).coerceIn(0f, 1f)
            },
            waveStrength = bubbleWaveStrength,
            time = bubbleWaveTime,
            enabled = enabled,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 8.dp)
                .graphicsLayer {
                    val ob = orbBloom()
                    val m = morphOut().coerceIn(0f, 1f)
                    val sc = (0.34f + 0.66f * ob).coerceAtLeast(0.1f) * (1f - 0.62f * m)
                    scaleX = sc
                    scaleY = sc
                    translationY = (1f - ob) * 14.dp.toPx() + 8.dp.toPx() * m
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

/**
 * Floating second pill (`[↑] Share screen with Live`) docked 12dp above the left edge of the
 * official Voice and Ask Gemini bars (`nat_over_settings.png`, `zoom_share_screen_chip.png`).
 * Uses `bevelScale = 0.58f` before [bouncyClickable] so its obsidian bevel & ambient shadow
 * stay silky and proportioned to `48dp` height, gliding smoothly upward from behind the bar!
 */
@Composable
private fun ShareScreenWithLivePill(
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

/**
 * Unified in-place morphing Gemini Input Bar (`VoiceBar` <-> resting single-row `AskBar` <->
 * expanded typing `AskBar`) + docked `"Share screen with Live"` second pill:
 * - Exact native Pixel 11 Pro XL widths (`494dp` compact/voice -> `542dp` expanded typing bar)
 * - Rock-steady `16dp` horizontal inner padding across all 3 modes (zero icon jitter!)
 * - Bare speaking-mouth icon (`GeminiLiveIcon`) on `VoiceBar` — ZERO circle behind it!
 * - True-speech-gated 11-dot voice equalizer waiting calmly on `3.2dp` circular dots until speech
 */
@Composable
private fun UnifiedGeminiInputBar(
    isVoiceMode: Boolean,
    isAskBarExpanded: Boolean,
    isSheetOpen: Boolean,
    palette: GeminiOverlayPalette,
    isListening: Boolean,
    isSpeechActive: Boolean,
    voiceLevel: () -> Float,
    liveTranscript: String,
    promptText: String,
    attachment: GeminiAttachment?,
    answerState: AiAnswerState?,
    statusMessage: String?,
    autoFocusAskBar: Boolean,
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
    val canSubmit = promptText.isNotBlank() || attachment != null
    val isCompactAskBar = !isVoiceMode && !isAskBarExpanded &&
        promptText.isEmpty() && attachment == null && answerState == null && statusMessage.isNullOrBlank()
    val isSingleRowBar = isVoiceMode || isCompactAskBar

    val barAnimDuration = if (animationsEnabled) 220 else 0
    val cornerRadius by animateDpAsState(
        targetValue = if (isSingleRowBar) 40.dp else 28.dp,
        animationSpec = tween(durationMillis = barAnimDuration, easing = EmphasizedDecelerate),
        label = "gemini_bar_corner"
    )
    val horizontalPad by animateDpAsState(
        targetValue = if (isSingleRowBar) 10.dp else 8.dp,
        animationSpec = tween(durationMillis = barAnimDuration, easing = EmphasizedDecelerate),
        label = "gemini_bar_hpad"
    )
    // Width cap includes horizontalPad*2 so the actual plate hits exact native 494dp compact / 542dp expanded!
    val maxOuterWidth by animateDpAsState(
        targetValue = if (isSingleRowBar) 514.dp else 558.dp,
        animationSpec = tween(durationMillis = barAnimDuration, easing = EmphasizedDecelerate),
        label = "gemini_bar_maxw"
    )
    val barTopPad by animateDpAsState(
        targetValue = if (isSingleRowBar) 16.dp else 20.dp,
        animationSpec = tween(durationMillis = barAnimDuration, easing = EmphasizedDecelerate),
        label = "gemini_bar_top_pad"
    )
    val barBottomPad by animateDpAsState(
        targetValue = if (isSingleRowBar) 16.dp else 13.dp,
        animationSpec = tween(durationMillis = barAnimDuration, easing = EmphasizedDecelerate),
        label = "gemini_bar_bot_pad"
    )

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

    // Right dock contracts 96dp (AskBar: bare Mic + bare Mouth) -> 48dp (VoiceBar: bare Mouth ONLY, zero circle!).
    // Delayed 55ms on contraction so bare Mic fades out before the dock narrows onto the Live icon.
    val rightDockWidth by animateDpAsState(
        targetValue = if (isVoiceMode) 48.dp else 96.dp,
        animationSpec = tween(
            durationMillis = if (animationsEnabled) 220 else 0,
            delayMillis = if (animationsEnabled && isVoiceMode) 55 else 0,
            easing = EmphasizedDecelerate
        ),
        label = "gemini_right_dock_w"
    )
    val bareMicAlpha by animateFloatAsState(
        targetValue = if (isVoiceMode) 0f else 1f,
        animationSpec = tween(
            durationMillis = if (!animationsEnabled) 0 else if (isVoiceMode) 110 else 180,
            delayMillis = if (!animationsEnabled || isVoiceMode) 0 else 90,
            easing = EmphasizedDecelerate
        ),
        label = "gemini_bare_mic_alpha"
    )
    val bareMicScale by animateFloatAsState(
        targetValue = if (isVoiceMode) 0.72f else 1f,
        animationSpec = tween(
            durationMillis = if (animationsEnabled) 170 else 0,
            delayMillis = if (!animationsEnabled || isVoiceMode) 0 else 90,
            easing = EmphasizedDecelerate
        ),
        label = "gemini_bare_mic_scale"
    )
    val endCapIconTint by animateColorAsState(
        targetValue = if (isVoiceMode && !isListening) scheme.onSurfaceVariant else scheme.onSurface,
        animationSpec = tween(durationMillis = if (animationsEnabled) 180 else 0, easing = EmphasizedDecelerate),
        label = "gemini_endcap_tint"
    )

    val showShareChip = answerState == null && attachment == null && !(isVoiceMode && liveTranscript.isNotBlank())

    Column(
        modifier = Modifier
            .widthIn(max = maxOuterWidth)
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
            .padding(start = horizontalPad, end = horizontalPad, top = 16.dp, bottom = 8.dp),
        horizontalAlignment = Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Live spoken transcript pill above VoiceBar (NO liveRegion while listening -> prevents TalkBack mic loop!).
        AnimatedVisibility(
            visible = isVoiceMode && liveTranscript.isNotBlank(),
            enter = if (!animationsEnabled) fadeIn(tween(0)) else fadeIn(tween(180, easing = EmphasizedDecelerate)) +
                expandVertically(tween(200, easing = EmphasizedDecelerate), expandFrom = Alignment.Bottom),
            exit = if (!animationsEnabled) fadeOut(tween(0)) else fadeOut(tween(130, easing = EmphasizedAccelerate)) +
                shrinkVertically(tween(160, easing = EmphasizedAccelerate), shrinkTowards = Alignment.Bottom)
        ) {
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
                        text = liveTranscript,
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

        AnimatedVisibility(
            visible = isVoiceMode && liveTranscript.isBlank() && !statusMessage.isNullOrBlank(),
            enter = if (!animationsEnabled) fadeIn(tween(0)) else fadeIn(tween(180, easing = EmphasizedDecelerate)) +
                expandVertically(tween(200, easing = EmphasizedDecelerate), expandFrom = Alignment.Bottom),
            exit = if (!animationsEnabled) fadeOut(tween(0)) else fadeOut(tween(130, easing = EmphasizedAccelerate)) +
                shrinkVertically(tween(160, easing = EmphasizedAccelerate), shrinkTowards = Alignment.Bottom)
        ) {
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
                        text = statusMessage.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurface,
                        modifier = Modifier
                            .padding(horizontal = 14.dp, vertical = 6.dp)
                            .semantics { liveRegion = LiveRegionMode.Polite }
                    )
                }
            }
        }

        // Second floating obsidian pill (`[↑] Share screen with Live`) sliding out from behind the bar (`zIndex = -1f`).
        // clip = false keeps the pill's drop shadow and bottom bevel unclipped during enter/exit.
        AnimatedVisibility(
            visible = showShareChip,
            modifier = Modifier.zIndex(-1f),
            enter = if (!animationsEnabled) fadeIn(tween(0)) else fadeIn(tween(180, easing = EmphasizedDecelerate)) +
                expandVertically(tween(200, easing = EmphasizedDecelerate), expandFrom = Alignment.Bottom, clip = false),
            exit = if (!animationsEnabled) fadeOut(tween(0)) else fadeOut(tween(130, easing = EmphasizedAccelerate)) +
                shrinkVertically(tween(160, easing = EmphasizedAccelerate), shrinkTowards = Alignment.Bottom, clip = false)
        ) {
            ShareScreenWithLivePill(isDark = palette.isDark, onClick = onShareScreenClick)
        }

        // Single continuous morphing obsidian glass plate (`VoiceBar` <-> resting `AskBar` <-> expanded `AskBar`).
        // officialGeminiBarPlate is placed BEFORE .clip(plateShape) so the soft 18dp elevation shadow draws unclipped!
        val plateShape = RoundedCornerShape(cornerRadius)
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
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 80.dp)
                .testTag(if (isVoiceMode) GEMINI_OVERLAY_VOICE_BAR_TAG else GEMINI_OVERLAY_ASK_BAR_TAG)
                .officialGeminiBarPlate(
                    cornerRadius = cornerRadius,
                    alpha = if (palette.isDark) 0.94f else 1f,
                    bevelScale = 1f
                )
                .clip(plateShape)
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
                    .padding(top = barTopPad, bottom = barBottomPad),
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
                            promptText = promptText,
                            attachment = attachment,
                            answerState = answerState,
                            statusMessage = statusMessage,
                            palette = palette,
                            autoFocusKeyboard = autoFocusAskBar,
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

                    val centerMode = when {
                        isVoiceMode && isListening -> 0
                        isVoiceMode -> 1
                        isCompactAskBar -> 2
                        else -> 3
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
                                GeminiVoiceDotsEqualizer(
                                    voiceLevel = voiceLevel,
                                    isSpeechActive = isSpeechActive,
                                    speechPulseKey = liveTranscript,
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

                    // Right action dock: 96dp (AskBar: bare Mic + bare Mouth/Send) <-> 48dp (VoiceBar: bare Mouth ONLY!).
                    Box(
                        modifier = Modifier
                            .width(rightDockWidth)
                            .height(48.dp),
                        contentAlignment = Alignment.CenterEnd
                    ) {
                        if (!isVoiceMode || bareMicAlpha > 0.01f) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .align(Alignment.CenterStart)
                                    .graphicsLayer {
                                        alpha = bareMicAlpha
                                        scaleX = bareMicScale
                                        scaleY = bareMicScale
                                    }
                                    .then(if (isVoiceMode) Modifier.clearAndSetSemantics {} else Modifier)
                            ) {
                                BareGeminiIconButton(
                                    icon = GeminiMicIcon,
                                    contentDescription = "Speak to Gemini",
                                    tint = scheme.onSurface,
                                    iconSize = 24.dp,
                                    enabled = !isVoiceMode && bareMicAlpha >= 0.5f,
                                    modifier = if (!isVoiceMode) Modifier.testTag(GEMINI_OVERLAY_MIC_TAG) else Modifier,
                                    onClick = onMicClick
                                )
                            }
                        }

                        AnimatedContent(
                            targetState = canSubmit && !isVoiceMode,
                            modifier = Modifier.align(Alignment.CenterEnd),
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
                                        .bouncyClickable(shape = CircleShape, role = Role.Button, onClick = submitWithFlush)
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
                                    Canvas(modifier = Modifier.size(28.dp)) {
                                        val arcP = stopArcProgress.value
                                        if (!isVoiceMode && arcP > 0.01f && arcP < 0.99f) {
                                            val startAngle = -55f + arcP * 240f
                                            val sweep = 72f * (1f - kotlin.math.abs(arcP - 0.5f) * 1.1f).coerceIn(0.15f, 1f)
                                            val arcAlpha = (1f - kotlin.math.abs(arcP - 0.5f) * 2f).coerceIn(0f, 1f)
                                            drawArc(
                                                color = scheme.onSurface.copy(alpha = arcAlpha * 0.85f),
                                                startAngle = startAngle,
                                                sweepAngle = sweep,
                                                useCenter = false,
                                                topLeft = Offset(2.dp.toPx(), 2.dp.toPx()),
                                                size = Size(size.width - 4.dp.toPx(), size.height - 4.dp.toPx()),
                                                style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AskBarUpperContent(
    promptText: String,
    attachment: GeminiAttachment?,
    answerState: AiAnswerState?,
    statusMessage: String?,
    palette: GeminiOverlayPalette,
    autoFocusKeyboard: Boolean,
    isSheetOpen: Boolean,
    flushPromptRef: Array<(() -> Unit)?>,
    onPromptChange: (String) -> Unit,
    onSubmitPrompt: () -> Unit,
    onClearAttachment: () -> Unit,
    onCopyAnswer: (String) -> Unit,
    onContinueInGemini: (String) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current

    val hideImeForState = isSheetOpen || answerState != null || !statusMessage.isNullOrBlank()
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
    LaunchedEffect(autoFocusKeyboard, isSheetOpen) {
        if (!autoFocusKeyboard || isSheetOpen) return@LaunchedEffect
        runCatching {
            focusRequester.requestFocus()
            keyboard?.show()
        }
    }

    if (attachment != null) {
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

    if (answerState != null) {
        Box(modifier = Modifier.padding(horizontal = 20.dp)) {
            GeminiAnswerContent(
                answerState = answerState,
                onCopyAnswer = onCopyAnswer,
                onContinueInGemini = onContinueInGemini
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
    }

    val textFieldState = rememberTextFieldState(initialText = promptText)
    var lastEmittedText by remember { mutableStateOf(promptText) }
    val latestOnPromptChange by rememberUpdatedState(onPromptChange)
    val latestOnSubmit by rememberUpdatedState(onSubmitPrompt)
    val latestAttachment by rememberUpdatedState(attachment)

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
    LaunchedEffect(promptText) {
        if (promptText != lastEmittedText && textFieldState.text.toString() != promptText) {
            lastEmittedText = promptText
            textFieldState.setTextAndPlaceCursorAtEnd(promptText)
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
            if (textFieldState.text.isNotBlank() || latestAttachment != null) latestOnSubmit()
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

    if (!statusMessage.isNullOrBlank()) {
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

/**
 * Exact official Pixel 11 Pro XL Gemini `+` attachment & tools bottom sheet (`nat_plus_over_settings.png`,
 * `gem_plus_ui.xml`, `frames_gem_plus.png`):
 * - Concentric `38.dp` top corners, `44dp × 4dp` drag handle, `98dp × 98dp` `42%`-squircle tiles (`Screen` first),
 *   `15sp` tile labels, uniform `1.80f` icon stroke weight, `17dp` bottom pad above gesture bar!
 */
@Composable
private fun OfficialGeminiAttachSheet(
    palette: GeminiOverlayPalette,
    enabled: Boolean,
    onScreen: () -> Unit,
    onPhotos: () -> Unit,
    onCamera: () -> Unit,
    onFiles: () -> Unit,
    onDrive: () -> Unit,
    onMap: () -> Unit,
    onCreateImages: () -> Unit,
    onCreateVideos: () -> Unit,
    onCreateMusic: () -> Unit,
    onCanvas: () -> Unit,
    onSwipeDown: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val animationsEnabled by rememberAnimationsEnabled()
    val sheetShape = RoundedCornerShape(topStart = 38.dp, topEnd = 38.dp)
    val scrollState = rememberScrollState()
    val latestOnSwipeDown by rememberUpdatedState(onSwipeDown)
    val swipeThresholdPx = with(LocalDensity.current) { 40.dp.toPx() }

    val tilesReveal = remember { Animatable(if (animationsEnabled) 0f else 1f) }
    val rowsReveal = remember { Animatable(if (animationsEnabled) 0f else 1f) }
    LaunchedEffect(animationsEnabled) {
        if (!animationsEnabled) {
            tilesReveal.snapTo(1f)
            rowsReveal.snapTo(1f)
        } else {
            coroutineScope {
                launch {
                    tilesReveal.animateTo(1f, tween(durationMillis = 190, easing = EmphasizedDecelerate))
                }
                launch {
                    delay(20L)
                    rowsReveal.animateTo(1f, tween(durationMillis = 210, easing = EmphasizedDecelerate))
                }
            }
        }
    }

    val nestedSwipeDismiss = remember(scrollState, swipeThresholdPx) {
        var accumulated = 0f
        var triggered = false
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (available.y < 0f) {
                    accumulated = 0f
                    triggered = false
                }
                return Offset.Zero
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && scrollState.value == 0 && available.y > 0f) {
                    accumulated += available.y
                    if (!triggered && accumulated >= swipeThresholdPx) {
                        triggered = true
                        latestOnSwipeDown()
                    }
                } else if (available.y <= 0f) {
                    accumulated = 0f
                    triggered = false
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                accumulated = 0f
                triggered = false
                return Velocity.Zero
            }
        }
    }

    Surface(
        shape = sheetShape,
        color = palette.sheetSurface,
        modifier = Modifier
            .widthIn(max = 640.dp)
            .fillMaxWidth()
            .testTag(GEMINI_OVERLAY_ATTACH_SHEET_TAG)
            .pointerInput(Unit) { detectTapGestures { } }
            .nestedScroll(nestedSwipeDismiss)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(scrollState)
                .padding(top = 6.dp, bottom = 17.dp)
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .width(44.dp)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(palette.sheetHandle)
            )

            Spacer(modifier = Modifier.height(7.dp))

            // Horizontally scrollable 98dp x 98dp 42%-squircle quick-attach carousel with exact native `Screen`
            // tile at index 0 (`Screen`, `Photos`, `Camera`, `Files`, `Drive`, peeking `Map`).
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .graphicsLayer {
                        val p = tilesReveal.value
                        alpha = (0.35f + 0.65f * p).coerceIn(0f, 1f)
                        translationY = (1f - p) * 14.dp.toPx()
                    },
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                GeminiSheetQuickTile(
                    icon = GeminiSheetScreenIcon,
                    label = "Screen",
                    tileColor = palette.sheetTileContainer,
                    contentColor = scheme.onSurface,
                    enabled = enabled,
                    onClick = onScreen
                )
                GeminiSheetQuickTile(
                    icon = GeminiAddPhotoIcon,
                    label = "Photos",
                    tileColor = palette.sheetTileContainer,
                    contentColor = scheme.onSurface,
                    enabled = enabled,
                    onClick = onPhotos
                )
                GeminiSheetQuickTile(
                    icon = GeminiCameraIcon,
                    label = "Camera",
                    tileColor = palette.sheetTileContainer,
                    contentColor = scheme.onSurface,
                    enabled = enabled,
                    onClick = onCamera
                )
                GeminiSheetQuickTile(
                    icon = GeminiPaperclipIcon,
                    label = "Files",
                    tileColor = palette.sheetTileContainer,
                    contentColor = scheme.onSurface,
                    enabled = enabled,
                    onClick = onFiles
                )
                GeminiSheetQuickTile(
                    icon = GeminiDriveIcon,
                    label = "Drive",
                    tileColor = palette.sheetTileContainer,
                    contentColor = scheme.onSurface,
                    enabled = enabled,
                    onClick = onDrive
                )
                GeminiSheetQuickTile(
                    icon = GeminiMapIcon,
                    label = "Map",
                    tileColor = palette.sheetTileContainer,
                    contentColor = scheme.onSurface,
                    enabled = enabled,
                    onClick = onMap
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            Column(
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        val p = rowsReveal.value
                        alpha = (0.25f + 0.75f * p).coerceIn(0f, 1f)
                        translationY = (1f - p) * 18.dp.toPx()
                    }
            ) {
                GeminiSheetToolRow(
                    icon = GeminiCreateImagesIcon,
                    title = "Create images",
                    subtitle = "Visualize and edit",
                    isDark = palette.isDark,
                    enabled = enabled,
                    onClick = onCreateImages
                )
                GeminiSheetToolRow(
                    icon = GeminiCreateVideosIcon,
                    title = "Create videos",
                    subtitle = "Bring ideas to life",
                    isDark = palette.isDark,
                    enabled = enabled,
                    onClick = onCreateVideos
                )
                GeminiSheetToolRow(
                    icon = GeminiCreateMusicIcon,
                    title = "Create music",
                    subtitle = "Make audio tracks",
                    isDark = palette.isDark,
                    enabled = enabled,
                    onClick = onCreateMusic
                )
                GeminiSheetToolRow(
                    icon = GeminiCanvasIcon,
                    title = "Canvas",
                    subtitle = "Code, write, or make slides",
                    isDark = palette.isDark,
                    enabled = enabled,
                    onClick = onCanvas
                )
            }
        }
    }
}

@Composable
private fun GeminiSheetQuickTile(
    icon: ImageVector,
    label: String,
    tileColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    // Native Pixel 11 Pro XL Android 17 Gemini uses exact 98dp x 98dp 42%-squircle carousel tiles.
    val tileShape = RoundedCornerShape(percent = 42)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
        modifier = modifier
            .size(98.dp)
            .semantics { role = Role.Button }
            .then(
                if (enabled) Modifier.bouncyClickable(shape = tileShape, role = Role.Button, onClick = onClick)
                else Modifier.clip(tileShape)
            )
            .background(tileColor, tileShape)
            .padding(horizontal = 4.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(24.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontSize = 15.sp,
                lineHeight = 18.5.sp,
                letterSpacing = 0.sp
            ),
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun GeminiSheetToolRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    isDark: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val rowShape = RoundedCornerShape(16.dp)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp)
            .semantics { role = Role.Button }
            .then(
                if (enabled) Modifier.bouncyClickable(shape = rowShape, role = Role.Button, onClick = onClick)
                else Modifier.clip(rowShape)
            )
            .padding(start = 16.dp, end = 16.dp, top = 15.dp, bottom = 15.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = scheme.onSurface,
            modifier = Modifier.size(24.dp)
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontSize = 16.sp,
                    lineHeight = 20.sp,
                    letterSpacing = 0.1.sp
                ),
                color = scheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontSize = 14.sp,
                    lineHeight = 18.sp,
                    letterSpacing = 0.1.sp
                ),
                color = scheme.onSurfaceVariant.copy(alpha = if (isDark) 0.88f else 0.90f)
            )
        }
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

/** Cumulative dp-scaled vertical swipe trigger firing at most once per gesture. */
@Composable
private fun Modifier.verticalSwipeTrigger(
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
