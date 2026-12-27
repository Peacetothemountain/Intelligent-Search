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
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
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
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.pixel.intelligentsearch.core.haptics.TactileSonicEngine
import com.pixel.intelligentsearch.core.ui.expressive.ExpressiveCornerTokens
import com.pixel.intelligentsearch.core.ui.expressive.ExpressiveMotionTokens
import com.pixel.intelligentsearch.core.ui.expressive.expressivePress

private val SystemToggleCardRipple = ripple(bounded = true)

@androidx.compose.runtime.Immutable
data class SystemToggleUiState(
    val id: String,
    val title: String,
    val subtitle: String,
    val iconType: String,
    val isEnabled: Boolean,
    val isActionOnly: Boolean = false,
    val onToggle: (Boolean) -> Unit,
    val onOpenSettings: () -> Unit = {},
    /** Reads the live OS (enabled, subtitle) state on resume and post-toggle so the card never shows stale cached UI. */
    val readLiveState: (() -> Pair<Boolean, String>)? = null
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
    var liveSubtitle by remember(toggleState.id) { mutableStateOf(toggleState.subtitle) }
    val latestReadLiveState by rememberUpdatedState(toggleState.readLiveState)
    val latestEnabled by rememberUpdatedState(toggleState.isEnabled)
    val latestSubtitle by rememberUpdatedState(toggleState.subtitle)

    val liveScope = rememberCoroutineScope()
    var syncJob by remember(toggleState.id) { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    fun syncFromLive(delayMs: Long = 0L) {
        val reader = latestReadLiveState
        if (reader == null) {
            isChecked = latestEnabled
            liveSubtitle = latestSubtitle
            return
        }
        syncJob?.cancel()
        syncJob = liveScope.launch {
            if (delayMs > 0L) kotlinx.coroutines.delay(delayMs)
            val live = withContext(Dispatchers.IO) { reader() }
            isChecked = live.first
            liveSubtitle = live.second
        }
    }

    // Reconcile optimistic local state whenever external system service state changes
    LaunchedEffect(toggleState.isEnabled, toggleState.subtitle) {
        syncJob?.cancel()
        isChecked = toggleState.isEnabled
        liveSubtitle = toggleState.subtitle
    }

    val context = LocalContext.current

    // Wi-Fi, Bluetooth, and settings-routed toggles open a system panel; refresh live OS state on resume
    // so toggling inside the panel or cancelling without changes reflects immediately with zero stale UI.
    androidx.lifecycle.compose.LifecycleResumeEffect(toggleState.id) {
        syncFromLive()
        onPauseOrDispose { }
    }

    // Observe external Auto-Rotate changes (e.g., Quick Settings tile) while the card stays visible.
    DisposableEffect(context, toggleState.id) {
        if (toggleState.id != "autorotate") {
            onDispose { }
        } else {
            val uri = android.provider.Settings.System.getUriFor(android.provider.Settings.System.ACCELEROMETER_ROTATION)
            val observer = object : android.database.ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) {
                    syncFromLive()
                }
            }
            val registered = runCatching {
                context.contentResolver.registerContentObserver(uri, false, observer)
            }.isSuccess
            onDispose {
                if (registered) {
                    runCatching { context.contentResolver.unregisterContentObserver(observer) }
                }
            }
        }
    }

    val view = LocalView.current
    val sensoryEngine = remember(context) { runCatching { TactileSonicEngine.get(context) }.getOrNull() }

    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    // 120Hz / 144Hz LTPO OLED Dynamic Refresh Rate Pacing
    LaunchedEffect(isPressed) {
        if (isPressed) {
            val pacing = WindowFramePacing.acquireDynamicLtpoPacing(view)
            try {
                kotlinx.coroutines.awaitCancellation()
            } finally {
                // On release, and also if the card leaves mid-press, without clobbering concurrent leases.
                pacing.release()
            }
        }
    }

    // Tactile Icon Scale Elasticity (deferred to graphicsLayer)
    val iconScaleState = animateFloatAsState(
        targetValue = if (isChecked) 1.15f else 1.0f,
        animationSpec = ExpressiveMotionTokens.Spatial.FastSpatial(),
        label = "systemToggleIconScale"
    )

    val iconVector: ImageVector = remember(toggleState.iconType, isChecked) {
        when (toggleState.iconType) {
            "flashlight" -> if (isChecked) Symbols.Outlined.FlashlightOn else Symbols.Outlined.FlashlightOff
            "bluetooth" -> if (isChecked) Symbols.Outlined.BluetoothConnected else Symbols.Outlined.Bluetooth
            "wifi" -> if (isChecked) Symbols.Outlined.Wifi else Symbols.Outlined.WifiOff
            "cellular" -> if (isChecked) Symbols.Outlined.SignalCellularAlt else Symbols.Outlined.SignalCellularOff
            "airplane" -> if (isChecked) Symbols.Outlined.AirplanemodeActive else Symbols.Outlined.AirplanemodeInactive
            "autorotate" -> Symbols.Outlined.ScreenRotation
            "dnd" -> if (isChecked) Symbols.Outlined.DoNotDisturbOn else Symbols.Outlined.DoNotDisturbOff
            "battery" -> if (isChecked) Symbols.Outlined.BatterySaver else Symbols.Outlined.BatteryStd
            "location" -> if (isChecked) Symbols.Outlined.LocationOn else Symbols.Outlined.LocationOff
            "hotspot" -> if (isChecked) Symbols.Outlined.WifiTethering else Symbols.Outlined.WifiTetheringOff
            "darkmode" -> if (isChecked) Symbols.Outlined.DarkMode else Symbols.Outlined.LightMode
            "nightlight" -> Symbols.Outlined.Nightlight
            "nfc" -> Symbols.Outlined.Nfc
            "sound" -> if (isChecked) Symbols.AutoMirrored.Outlined.VolumeOff else Symbols.AutoMirrored.Outlined.VolumeUp
            "cast" -> Symbols.Outlined.Cast
            "brightness" -> Symbols.Outlined.BrightnessMedium
            "privacy" -> Symbols.Outlined.Security
            else -> Symbols.Outlined.Tune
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
    val dynamicSubtitle = remember(toggleState.id, liveSubtitle, isChecked) {
        if (toggleState.isActionOnly) {
            liveSubtitle
        } else {
            when (toggleState.iconType) {
                "flashlight" -> if (isChecked) "Flashlight is on" else "Flashlight is off"
                "bluetooth" -> if (isChecked) "Bluetooth is on" else "Bluetooth is off"
                "dnd" -> if (isChecked) "Do Not Disturb is on" else "Do Not Disturb is off"
                "darkmode" -> if (isChecked) "Dark theme is on" else "Dark theme is off"
                "autorotate" -> if (isChecked) "Auto-rotate is on" else "Auto-rotate is off"
                "sound" -> if (isChecked) "Sound is muted" else "Sound is active"
                else -> liveSubtitle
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

    val pressDownTick = remember(sensoryEngine, view) { { sensoryEngine?.tick(view); Unit } }
    val elevationProvider = remember(animatedElevationState) { { animatedElevationState.value } }
    val borderColorProvider = remember(animatedBorderColorState) { { animatedBorderColorState.value } }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .then(accessibilityModifier)
            .expressivePress(
                interactionSource = interactionSource,
                rest = cardShape,
                onPressDownTick = pressDownTick,
                shadowElevation = elevationProvider,
                borderWidth = 1.dp,
                borderColor = borderColorProvider
            )
            .drawBehind { drawRect(animatedContainerColorState.value) }
            .combinedClickable(
                interactionSource = interactionSource,
                indication = SystemToggleCardRipple,
                onClick = {
                    if (toggleState.isActionOnly) {
                        sensoryEngine?.click(view)
                        toggleState.onOpenSettings()
                    } else {
                        val newState = !isChecked
                        val settingsOnly = opensSettingsOnly()
                        if (!settingsOnly) isChecked = newState
                        sensoryEngine?.toggle(view)
                        toggleState.onToggle(newState)
                        if (!settingsOnly && latestReadLiveState != null) {
                            syncFromLive(delayMs = if (toggleState.id == "flashlight") 350L else 0L)
                        }
                    }
                },
                onLongClick = {
                    sensoryEngine?.click(view)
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
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold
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
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            if (toggleState.isActionOnly) {
                Icon(
                    imageVector = Symbols.Outlined.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(24.dp)
                )
            } else {
                // Google Messages 20261002 Material 3 Expressive Switch
                com.pixel.intelligentsearch.core.ui.expressive.GoogleMessagesSwitch(
                    checked = isChecked,
                    onCheckedChange = { newState ->
                        val settingsOnly = opensSettingsOnly()
                        if (!settingsOnly) isChecked = newState
                        toggleState.onToggle(newState)
                        if (!settingsOnly && latestReadLiveState != null) {
                            syncFromLive(delayMs = if (toggleState.id == "flashlight") 350L else 0L)
                        }
                    },
                    modifier = Modifier.clearAndSetSemantics { }
                )
            }
        }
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
 * stream level directly; [onVolumeChange] applies each step to AudioManager, and [readLevel] reads the
 * level back, so the card follows the volume keys and shows what a change really did.
 */
@Composable
fun VolumeSliderCard(
    title: String,
    streamType: Int,
    currentLevel: Int,
    maxLevel: Int,
    onVolumeChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    minLevel: Int = 0,
    readLevel: () -> Int = { currentLevel }
) {
    val context = LocalContext.current
    val view = LocalView.current
    val sensoryEngine = remember(context) { runCatching { TactileSonicEngine.get(context) }.getOrNull() }
    val safeMax = maxLevel.coerceAtLeast(1)
    val safeMin = minLevel.coerceIn(0, safeMax - 1)
    var level by remember(streamType) { mutableFloatStateOf(currentLevel.coerceIn(0, safeMax).toFloat()) }
    LaunchedEffect(currentLevel, safeMax) {
        level = currentLevel.coerceIn(0, safeMax).toFloat()
    }
    val latestReadLevel by rememberUpdatedState(readLevel)
    val scope = rememberCoroutineScope()
    var adjusting by remember(streamType) { mutableStateOf(false) }
    fun syncLevel() {
        scope.launch {
            val live = withContext(Dispatchers.IO) { latestReadLevel() }
            // While a finger is on the slider it leads.
            if (!adjusting) level = live.coerceIn(0, safeMax).toFloat()
        }
    }
    androidx.lifecycle.compose.LifecycleResumeEffect(streamType) {
        syncLevel()
        // Android keeps each stream's volume in the system settings, so the volume keys and Quick Settings show up there.
        val observer = object : android.database.ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean, uri: android.net.Uri?) {
                if (uri?.lastPathSegment?.startsWith("volume_") != false) syncLevel()
            }
        }
        val registered = runCatching {
            context.contentResolver.registerContentObserver(android.provider.Settings.System.CONTENT_URI, true, observer)
        }.isSuccess
        onPauseOrDispose {
            if (registered) runCatching { context.contentResolver.unregisterContentObserver(observer) }
        }
    }
    val icon = when (streamType) {
        android.media.AudioManager.STREAM_RING -> Symbols.Outlined.NotificationsActive
        android.media.AudioManager.STREAM_ALARM -> Symbols.Outlined.Alarm
        else -> if (level <= 0f) Symbols.AutoMirrored.Outlined.VolumeOff else Symbols.AutoMirrored.Outlined.VolumeUp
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
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.clearAndSetSemantics {}
                )
                val sliderSteps = safeMax - safeMin - 1
                val sliderState = remember(streamType, safeMin, safeMax) { SliderState(level, sliderSteps, safeMin.toFloat()..safeMax.toFloat()) }
                LaunchedEffect(level) {
                    if (sliderState.value != level) sliderState.value = level
                }
                Slider(
                    state = sliderState,
                    onValueChange = { newValue ->
                        adjusting = true
                        val stepped = newValue.roundToInt().coerceIn(safeMin, safeMax)
                        val steppedFloat = stepped.toFloat()
                        sliderState.value = steppedFloat
                        if (stepped != level.toInt()) {
                            sensoryEngine?.tick(view)
                            onVolumeChange(stepped)
                        }
                        level = steppedFloat
                    },
                    onValueChangeFinished = {
                        adjusting = false
                        syncLevel()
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
