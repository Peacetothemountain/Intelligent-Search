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
 * Exact official Pixel 11 Pro XL Gemini `+` attachment & tools bottom sheet (`nat_plus_over_settings.png`,
 * `gem_plus_ui.xml`, `frames_gem_plus.png`):
 * - Concentric `38.dp` top corners, `44dp × 4dp` drag handle, `98dp × 98dp` `42%`-squircle tiles (`Screen` first),
 *   `15sp` tile labels, uniform `1.80f` icon stroke weight, `17dp` bottom pad above gesture bar!
 */
@Composable
internal fun OfficialGeminiAttachSheet(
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
    onSwipeDown: () -> Unit,
    floatingLiveAvailable: Boolean = true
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
                if (floatingLiveAvailable) {
                    GeminiSheetQuickTile(
                        icon = GeminiSheetScreenIcon,
                        label = "Screen",
                        tileColor = palette.sheetTileContainer,
                        contentColor = scheme.onSurface,
                        enabled = enabled,
                        onClick = onScreen
                    )
                } else {
                    GeminiSheetQuickTile(
                        icon = Symbols.Filled.ImageSearch,
                        label = "Lens",
                        tileColor = palette.sheetTileContainer,
                        contentColor = scheme.onSurface,
                        enabled = enabled,
                        onClick = onCamera
                    )
                }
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
