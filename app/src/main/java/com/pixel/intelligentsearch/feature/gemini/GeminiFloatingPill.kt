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


/**
 * Initial 5-control floating Gemini pill (`1927.png`) anchored cleanly above the navigation bar
 * (`56dp` layout track + unbounded `272dp` star field & `104dp` orb centered on the track so the pill
 * never hovers 90dp too high!) with center-out organic unfurl choreography.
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
    onOpenCamera: () -> Unit = onShareScreenClick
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
                        icon = if (floatingLiveAvailable) ShareScreenIcon else Symbols.Filled.ImageSearch,
                        contentDescription = if (floatingLiveAvailable) "Open Gemini Live" else "Search with Google Lens",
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
