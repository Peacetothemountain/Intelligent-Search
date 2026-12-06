package com.pixel.intelligentsearch.core.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import com.pixel.intelligentsearch.core.ui.icons.Icons
import com.pixel.intelligentsearch.core.ui.icons.automirrored.outlined.VolumeOff
import com.pixel.intelligentsearch.core.ui.icons.automirrored.outlined.VolumeUp
import com.pixel.intelligentsearch.core.ui.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import com.pixel.intelligentsearch.core.haptics.TactileSonicEngine
import com.pixel.intelligentsearch.core.theme.GoogleSansFlex
import com.pixel.intelligentsearch.core.ui.expressive.ExpressiveCornerTokens
import com.pixel.intelligentsearch.core.ui.expressive.ExpressiveMotionTokens

@androidx.compose.runtime.Immutable
data class SystemToggleUiState(
    val id: String,
    val title: String,
    val subtitle: String,
    val iconType: String,
    val isEnabled: Boolean,
    val isActionOnly: Boolean = false,
    val onToggle: (Boolean) -> Unit,
    val onOpenSettings: () -> Unit = {}
)

/**
 * Modern Material 3 Expressive System Toggle Card.
 * Conforms to Android 17 (Canary ZP11) and Pixel Quick Settings design guidelines:
 * - Continuous squircle corner geometry (ExpressiveCornerTokens.ShapeExtraLarge)
 * - 120Hz/144Hz LTPO dynamic display frame pacing via WindowFramePacing
 * - Material 3 Expressive spring physics with tactile sonic feedback
 * - Fluid color transitions without chromatic aberration
 * - Single-node accessible TalkBack semantics preventing dual-focus conflicts
 */
@Composable
fun SystemToggleCard(
    toggleState: SystemToggleUiState,
    modifier: Modifier = Modifier
) {
    var isChecked by remember(toggleState.id) { mutableStateOf(toggleState.isEnabled) }

    // Reconcile optimistic local state whenever external system service state changes
    LaunchedEffect(toggleState.isEnabled) {
        isChecked = toggleState.isEnabled
    }
    // Wi-Fi (and Bluetooth on 13+) only open a system panel. If it is closed without a change the state above
    // never changes, so drop the optimistic flip when the screen comes back.
    androidx.lifecycle.compose.LifecycleResumeEffect(toggleState.isEnabled) {
        isChecked = toggleState.isEnabled
        onPauseOrDispose { }
    }

    val context = LocalContext.current
    val view = LocalView.current
    val sensoryEngine = remember(context) { TactileSonicEngine.get(context) }

    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    // 120Hz / 144Hz LTPO OLED Dynamic Refresh Rate Pacing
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

    // Material 3 Expressive Card Press Scale Micro-Physics (deferred to graphicsLayer to avoid recomposition)
    val cardScaleState = animateFloatAsState(
        targetValue = if (isPressed) ExpressiveMotionTokens.PRESS_SCALE_CARD else 1.0f,
        animationSpec = if (isPressed) {
            ExpressiveMotionTokens.Effects.FastSpatial()
        } else {
            ExpressiveMotionTokens.Spatial.ExpressiveDefault()
        },
        label = "systemToggleCardScale"
    )

    // Tactile Icon Scale Elasticity (deferred to graphicsLayer)
    val iconScaleState = animateFloatAsState(
        targetValue = if (isChecked) 1.15f else 1.0f,
        animationSpec = ExpressiveMotionTokens.Spatial.FastSpatial(),
        label = "systemToggleIconScale"
    )

    val iconVector: ImageVector = remember(toggleState.iconType, isChecked) {
        when (toggleState.iconType) {
            "flashlight" -> if (isChecked) Icons.Outlined.FlashlightOn else Icons.Outlined.FlashlightOff
            "bluetooth" -> if (isChecked) Icons.Outlined.BluetoothConnected else Icons.Outlined.Bluetooth
            "wifi" -> if (isChecked) Icons.Outlined.Wifi else Icons.Outlined.WifiOff
            "cellular" -> if (isChecked) Icons.Outlined.SignalCellularAlt else Icons.Outlined.SignalCellularOff
            "airplane" -> if (isChecked) Icons.Outlined.AirplanemodeActive else Icons.Outlined.AirplanemodeInactive
            "autorotate" -> Icons.Outlined.ScreenRotation
            "dnd" -> if (isChecked) Icons.Outlined.DoNotDisturbOn else Icons.Outlined.DoNotDisturbOff
            "battery" -> if (isChecked) Icons.Outlined.BatterySaver else Icons.Outlined.BatteryStd
            "location" -> if (isChecked) Icons.Outlined.LocationOn else Icons.Outlined.LocationOff
            "hotspot" -> if (isChecked) Icons.Outlined.WifiTethering else Icons.Outlined.WifiTetheringOff
            "darkmode" -> if (isChecked) Icons.Outlined.DarkMode else Icons.Outlined.LightMode
            "nightlight" -> Icons.Outlined.Nightlight
            "nfc" -> Icons.Outlined.Nfc
            "sound" -> if (isChecked) Icons.AutoMirrored.Outlined.VolumeOff else Icons.AutoMirrored.Outlined.VolumeUp
            "cast" -> Icons.Outlined.Cast
            "brightness" -> Icons.Outlined.BrightnessMedium
            "privacy" -> Icons.Outlined.Security
            else -> Icons.Outlined.Tune
        }
    }

    // Material 3 Expressive Liquid Color Transitions (read only in draw phase so animations never recompose the card)
    val animatedContainerColorState = animateColorAsState(
        targetValue = if (isChecked) {
            MaterialTheme.colorScheme.surfaceContainerHigh
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        animationSpec = ExpressiveMotionTokens.Effects.ExpressiveDefault(),
        label = "toggleCardContainerColor"
    )

    val targetBorderColor = when {
        isPressed -> MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
        isChecked -> MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
        else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
    }

    val animatedBorderColorState = animateColorAsState(
        targetValue = targetBorderColor,
        animationSpec = ExpressiveMotionTokens.Effects.ExpressiveDefault(),
        label = "toggleCardBorderColor"
    )

    val animatedIconBgColorState = animateColorAsState(
        targetValue = if (isChecked) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHighest
        },
        animationSpec = ExpressiveMotionTokens.Effects.ExpressiveDefault(),
        label = "toggleIconBgColor"
    )

    val animatedIconTintState = animateColorAsState(
        targetValue = if (isChecked) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        animationSpec = ExpressiveMotionTokens.Effects.ExpressiveDefault(),
        label = "toggleIconTint"
    )

    // Elevation Depth Shift (critically damped so shadow never bounces; deferred to graphicsLayer)
    val targetElevation = when {
        isPressed -> 6.dp
        isChecked -> 3.dp
        else -> 1.dp
    }
    val animatedElevationState = animateDpAsState(
        targetValue = targetElevation,
        animationSpec = ExpressiveMotionTokens.Effects.ExpressiveDefault(),
        label = "toggleCardElevation"
    )

    val stateDesc = if (isChecked) "On" else "Off"
    // Toggles that open a Settings page or system panel cannot change state directly, so don't optimistically flip
    // the switch behind the system sheet. Checked at tap time so returning from granting permission takes effect.
    fun opensSettingsOnly(): Boolean = when (toggleState.id) {
        "bluetooth", "wifi" -> true
        "autorotate" -> !runCatching { android.provider.Settings.System.canWrite(context) }.getOrDefault(false)
        "dnd" -> !runCatching {
            context.getSystemService(android.app.NotificationManager::class.java)?.isNotificationPolicyAccessGranted == true
        }.getOrDefault(false)
        else -> false
    }

    // Derive dynamic subtitle synchronized with live toggle state to prevent visual contradiction
    val dynamicSubtitle = remember(toggleState.id, toggleState.subtitle, isChecked) {
        if (toggleState.isActionOnly) {
            toggleState.subtitle
        } else {
            when (toggleState.iconType) {
                "flashlight" -> if (isChecked) "Flashlight is on" else "Flashlight is off"
                "bluetooth" -> if (isChecked) "Bluetooth is on" else "Bluetooth is off"
                "dnd" -> if (isChecked) "Do Not Disturb is on" else "Do Not Disturb is off"
                "darkmode" -> if (isChecked) "Dark theme is on" else "Dark theme is off"
                "autorotate" -> if (isChecked) "Auto-rotate is on" else "Auto-rotate is off"
                "sound" -> if (isChecked) "Sound is muted" else "Sound is active"
                else -> toggleState.subtitle
            }
        }
    }

    val cardShape = remember { ExpressiveCornerTokens.ShapeExtraLarge }

    // Unified single-target semantics for accessibility
    val accessibilityModifier = if (toggleState.isActionOnly) {
        // A card that only opens a settings page is a plain button: it has no state to read.
        Modifier.semantics {
            role = Role.Button
        }
    } else {
        Modifier.semantics {
            role = Role.Switch
            toggleableState = ToggleableState(isChecked)
            stateDescription = stateDesc
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .then(accessibilityModifier)
            .graphicsLayer {
                val s = cardScaleState.value
                scaleX = s
                scaleY = s
                shadowElevation = animatedElevationState.value.toPx()
                shape = cardShape
                clip = true
            }
            .drawWithCache {
                val outline = cardShape.createOutline(size, layoutDirection, this)
                onDrawBehind { drawOutline(outline, animatedContainerColorState.value) }
            }
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = {
                    if (toggleState.isActionOnly) {
                        sensoryEngine.click(view)
                        toggleState.onOpenSettings()
                    } else {
                        val newState = !isChecked
                        if (!opensSettingsOnly()) isChecked = newState
                        sensoryEngine.toggle(view)
                        toggleState.onToggle(newState)
                    }
                },
                onLongClick = {
                    sensoryEngine.click(view)
                    toggleState.onOpenSettings()
                }
            )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Android 17 Material Outline Icon Box
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .graphicsLayer {
                        val s = iconScaleState.value
                        scaleX = s
                        scaleY = s
                    }
                    .drawBehind { drawCircle(animatedIconBgColorState.value) },
                contentAlignment = Alignment.Center
            ) {
                DeferredTintIcon(
                    imageVector = iconVector,
                    tint = animatedIconTintState,
                    modifier = Modifier.size(26.dp)
                )
            }

            Spacer(modifier = Modifier.width(16.dp))

            // Title and Live Connection Status Subtitle
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = toggleState.title,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = GoogleSansFlex
                )

                Spacer(modifier = Modifier.height(2.dp))

                AnimatedContent(
                    targetState = dynamicSubtitle,
                    transitionSpec = {
                        (fadeIn(ExpressiveMotionTokens.Effects.FastSpatial()) + slideInVertically(ExpressiveMotionTokens.Spatial.FastSpatial()) { it / 2 })
                            .togetherWith(fadeOut(ExpressiveMotionTokens.Effects.FastSpatial()) + slideOutVertically(ExpressiveMotionTokens.Spatial.FastSpatial()) { -it / 2 })
                    },
                    label = "connectionSubtitle"
                ) { currentSubtitle ->
                    Text(
                        text = currentSubtitle,
                        color = if (isChecked) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.outline,
                        fontSize = 13.sp,
                        fontFamily = GoogleSansFlex,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            if (toggleState.isActionOnly) {
                Icon(
                    imageVector = Icons.Outlined.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(24.dp)
                )
            } else {
                // Google Messages 20261002 Material 3 Expressive Switch
                com.pixel.intelligentsearch.core.ui.expressive.GoogleMessagesSwitch(
                    checked = isChecked,
                    onCheckedChange = { newState ->
                        if (!opensSettingsOnly()) isChecked = newState
                        sensoryEngine.toggle(view)
                        toggleState.onToggle(newState)
                    },
                    modifier = Modifier.clearAndSetSemantics { }
                )
            }
        }
        AnimatedCardBorder(
            shape = cardShape,
            colorState = animatedBorderColorState,
            modifier = Modifier.matchParentSize()
        )
    }
}

/** Draws [imageVector] with [tint] read only during draw, so color animations never recompose the parent card. */
@Composable
private fun DeferredTintIcon(
    imageVector: ImageVector,
    tint: State<Color>,
    modifier: Modifier = Modifier
) {
    val painter = rememberVectorPainter(imageVector)
    Box(
        modifier = modifier.drawWithCache {
            var lastColor = Color.Unspecified
            var lastFilter: ColorFilter? = null
            onDrawBehind {
                val color = tint.value
                val filter = if (color == lastColor && lastFilter != null) {
                    lastFilter
                } else {
                    ColorFilter.tint(color).also {
                        lastColor = color
                        lastFilter = it
                    }
                }
                with(painter) {
                    draw(size, colorFilter = filter)
                }
            }
        }
    )
}

/**
 * Inline volume card for "volume", "ring volume" and "alarm volume" queries. The slider moves the
 * stream level directly; [onVolumeChange] applies each step to AudioManager.
 */
@Composable
fun VolumeSliderCard(
    title: String,
    streamType: Int,
    currentLevel: Int,
    maxLevel: Int,
    onVolumeChange: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val view = LocalView.current
    val sensoryEngine = remember(context) { TactileSonicEngine.get(context) }
    val safeMax = maxLevel.coerceAtLeast(1)
    var level by remember(streamType) { mutableFloatStateOf(currentLevel.coerceIn(0, safeMax).toFloat()) }
    LaunchedEffect(currentLevel, safeMax) {
        level = currentLevel.coerceIn(0, safeMax).toFloat()
    }
    val icon = when (streamType) {
        android.media.AudioManager.STREAM_RING -> Icons.Outlined.NotificationsActive
        android.media.AudioManager.STREAM_ALARM -> Icons.Outlined.Alarm
        else -> if (level <= 0f) Icons.AutoMirrored.Outlined.VolumeOff else Icons.AutoMirrored.Outlined.VolumeUp
    }

    val borderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
    val cardBorder = remember(borderColor) { BorderStroke(1.dp, borderColor) }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        shape = ExpressiveCornerTokens.ShapeExtraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = cardBorder,
        tonalElevation = 1.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
            }
            Spacer(modifier = Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                // The slider below carries the title as its name, so TalkBack reads it once, with the level.
                Text(
                    text = title,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    fontFamily = GoogleSansFlex,
                    modifier = Modifier.clearAndSetSemantics {}
                )
                val sliderSteps = (safeMax - 1).coerceAtLeast(0)
                val sliderState = remember(sliderSteps, safeMax) { SliderState(level, sliderSteps, 0f..safeMax.toFloat()) }
                sliderState.value = level
                Slider(
                    state = sliderState,
                    onValueChange = { newValue ->
                        val stepped = newValue.roundToInt().coerceIn(0, safeMax)
                        if (stepped != level.toInt()) {
                            sensoryEngine.tick(view)
                            onVolumeChange(stepped)
                        }
                        level = stepped.toFloat()
                    },
                    modifier = Modifier.semantics {
                        contentDescription = title
                        stateDescription = "${level.toInt()} of $safeMax"
                    }
                )
            }
        }
    }
}
