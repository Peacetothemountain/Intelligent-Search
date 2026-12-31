package com.pixel.intelligentsearch.feature.settings

import android.graphics.Color as AndroidColor
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.pixel.intelligentsearch.core.haptics.PixelHapticEngine
import com.pixel.intelligentsearch.core.performance.ADPFThermalManager
import com.pixel.intelligentsearch.core.theme.mcu.Hct
import com.pixel.intelligentsearch.core.ui.RuntimeShaderPool
import com.pixel.intelligentsearch.core.ui.WindowFramePacing
import com.pixel.intelligentsearch.core.ui.rememberPowerSaveMode
import com.pixel.intelligentsearch.core.ui.rememberPooledRuntimeShader
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull
import org.intellij.lang.annotations.Language
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Optical 3D Gemini Horizon Orb for Internal Storage diagnostics (NG Designs).
 *
 * Pairs a single-pass pooled AGSL physically-shaded 3D sphere (hand-polished smoked-obsidian crystal in dark
 * mode, sculpted satin liquid-porcelain with studio elevation shadow in light mode) with a zero-allocation
 * circular halftone terrain field:
 * - Free space hugs the curved 3D sphere cleanly; occupied categories (`Apps`, `Media`, `System OS`, `Cache`)
 *   rise into honest, distinct jewel-toned halftone hills without white-wash on OLED or washed-out light tones.
 * - Idle motion follows a calm 7.4 s Gemini cycle: a silky organic terrain ripple rolls across the hills
 *   before a concentrated-to-diffused color sweep glides through behind it.
 * - Adaptive efficiency across Android 12–18: pauses completely when off-screen, backgrounded, in Battery
 *   Saver, under severe ADPF thermal throttling, or with Remove Animations enabled; steps calmly at ~30 fps
 *   while idle for LTPO OLED power savings and acquires a ref-counted [WindowFramePacing] 120 Hz lease
 *   immediately on touch, orbit drag, tap ripple, or reveal. Zero offscreen layers and zero per-frame
 *   allocations in draw.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun InternalStorageHero(
    storage: StorageSnapshot,
    animate: Boolean,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val isDark = scheme.surface.luminance() < 0.5f
    val palette = remember(scheme, isDark) { storageOrbPalette(scheme, isDark) }
    val scene = remember { StorageOrbScene() }
    val pooledShader = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        rememberPooledRuntimeShader(StorageSphereShaders.pool)
    } else {
        null
    }
    val painter = remember(pooledShader) {
        StorageOrbPainter(
            sphereShader = pooledShader?.shader,
            sphereBrush = pooledShader?.brush
        )
    }

    val context = LocalContext.current
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val windowInfo = LocalWindowInfo.current

    val powerSave by rememberPowerSaveMode()
    val thermalLevel by ADPFThermalManager.sharedThermalThrottleLevel.collectAsStateWithLifecycle()
    val severelyThrottled = thermalLevel >= ADPFThermalManager.ThermalThrottleLevel.SEVERE
    val canAnimate = animate && !powerSave && !severelyThrottled

    val reading = remember(storage) { storage.toOrbReading() }
    val latestReading by rememberUpdatedState(reading)

    // Viewport visibility: pauses frame ticks completely while scrolled off-screen inside Diagnostics.
    var onScreen by remember { mutableStateOf(true) }
    // Immediate wake trigger so touch/tap jumps from 30 Hz idle to 120 Hz with zero 30 ms lag.
    val wakeChannel = remember { Channel<Unit>(Channel.CONFLATED) }

    // Frame ticker read strictly inside Canvas draw so motion never recomposes the card.
    val frameNanos = remember { mutableLongStateOf(0L) }
    var pickedIndex by remember { mutableIntStateOf(-1) }

    LaunchedEffect(pickedIndex) {
        scene.setPicked(pickedIndex)
        wakeChannel.trySend(Unit)
    }

    LaunchedEffect(canAnimate, onScreen, scene, lifecycleOwner, view) {
        if (!canAnimate || !onScreen) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var pacingLease: WindowFramePacing.PacingHandle? = null
            try {
                while (isActive) {
                    withFrameNanos { now ->
                        scene.frame(now, latestReading)
                        frameNanos.longValue = now
                    }
                    val highRate = scene.needsHighFrameRate()
                    if (highRate) {
                        if (pacingLease == null) {
                            pacingLease = WindowFramePacing.acquireDynamicLtpoPacing(view)
                        }
                    } else {
                        if (pacingLease != null) {
                            pacingLease.release()
                            pacingLease = null
                        }
                        // Calm ~30 Hz idle pacing lets Android 15–18 LTPO OLED drop refresh power;
                        // wakes immediately on tap, drag, or category change.
                        withTimeoutOrNull(IDLE_FRAME_GAP_MS) {
                            wakeChannel.receive()
                        }
                    }
                }
            } finally {
                pacingLease?.release()
            }
        }
    }

    val isLowSpace = storage.usedPercent >= 90
    val freeIndex = reading.usedCount
    val activeCategory = if (pickedIndex in 0 until reading.usedCount) storage.categories.getOrNull(pickedIndex) else null

    val heroNumber = when {
        activeCategory != null -> formatStorageGbPrecise(activeCategory.gb)
        pickedIndex == freeIndex -> formatStorageGbPrecise(storage.freeGb)
        else -> formatStorageGbPrecise(storage.usedGb)
    }
    val heroCaption = when {
        activeCategory != null -> {
            val sharePct = ((activeCategory.gb / storage.totalGb.coerceAtLeast(0.1)) * 100.0).roundToInt().coerceAtLeast(1)
            "${activeCategory.name} · $sharePct% of ${formatStorageTierGb(storage.totalGb)}"
        }
        pickedIndex == freeIndex -> "Free space · ${(100 - storage.usedPercent).coerceAtLeast(0)}% open"
        else -> "${formatStorageGbPrecise(storage.freeGb)} GB free"
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(0.dp)
    ) {
        // Hero numeric readout row (wraps cleanly at 2x font scale or narrow widths without clipping)
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = heroNumber,
                    style = MaterialTheme.typography.headlineSmall.copy(
                        fontWeight = FontWeight.ExtraBold,
                        fontFeatureSettings = "tnum"
                    ),
                    color = scheme.onSurface,
                    maxLines = 1
                )
                Text(
                    text = "GB",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 3.dp)
                )
            }
            Text(
                text = heroCaption,
                style = MaterialTheme.typography.labelMedium,
                color = scheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .align(Alignment.Bottom)
                    .padding(bottom = 3.dp)
            )
        }

        Spacer(modifier = Modifier.height(10.dp))
        val density = LocalDensity.current
        val stageShape = RoundedCornerShape(16.dp)

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(194.dp)
                .onGloballyPositioned { coords ->
                    val winSize = windowInfo.containerSize
                    val visible = if (winSize == IntSize.Zero) {
                        true
                    } else {
                        val b = coords.boundsInWindow()
                        b.right > 0f && b.bottom > 0f && b.left < winSize.width && b.top < winSize.height
                    }
                    if (visible != onScreen) onScreen = visible
                }
                .clip(stageShape)
                .border(1.dp, palette.wellBorder, stageShape)
                .then(
                    if (canAnimate) {
                        Modifier
                            .pointerInput(scene) {
                                // Horizontal-only drag orbits the 3D sphere without hijacking parent verticalScroll.
                                detectHorizontalDragGestures(
                                    onDragStart = {
                                        scene.beginDrag()
                                        wakeChannel.trySend(Unit)
                                    },
                                    onDragEnd = { scene.endDrag() },
                                    onDragCancel = { scene.endDrag() },
                                    onHorizontalDrag = { _, dragAmount ->
                                        scene.dragHorizontal(dragAmount / density.density)
                                        wakeChannel.trySend(Unit)
                                    }
                                )
                            }
                            .pointerInput(scene) {
                                detectTapGestures { offset ->
                                    val hit = scene.hitTestX(offset.x / density.density)
                                    if (hit >= 0) {
                                        PixelHapticEngine.playButtonTap(context, view)
                                        pickedIndex = if (pickedIndex == hit) -1 else hit
                                        wakeChannel.trySend(Unit)
                                    }
                                }
                            }
                    } else {
                        Modifier
                    }
                )
                .clearAndSetSemantics {
                    contentDescription = "Internal Storage ${storage.usedPercent}% used, ${formatStorageGbPrecise(storage.usedGb)} of ${formatStorageTierGb(storage.totalGb)}, ${formatStorageGbPrecise(storage.freeGb)} GB free"
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val wDp = size.width / this.density
                val hDp = size.height / this.density
                if (wDp <= 0f || hDp <= 0f) return@Canvas
                // Touch frame ticker inside draw scope so only Canvas redraws; zero recompositions.
                val tick = frameNanos.longValue
                val currentPicked = pickedIndex
                if (!canAnimate) {
                    scene.setPicked(currentPicked)
                    scene.settle(latestReading)
                } else if (tick == 0L) {
                    scene.setPicked(currentPicked)
                    scene.prepareReveal(latestReading)
                }
                painter.draw(
                    scope = this,
                    scene = scene,
                    reading = latestReading,
                    palette = palette,
                    wDp = wDp,
                    hDp = hDp,
                    density = this.density,
                    isLowSpace = isLowSpace
                )
            }
        }

        // Sleek proportional ruler bar tying the 3D peaks to an exact 1D share
        StorageSegmentRuler(
            reading = reading,
            palette = palette,
            isLowSpace = isLowSpace,
            pickedIndex = pickedIndex,
            onPick = { idx ->
                PixelHapticEngine.playButtonTap(context, view)
                pickedIndex = if (pickedIndex == idx) -1 else idx
                wakeChannel.trySend(Unit)
            }
        )

        // Clean 2-column category breakdown
        StorageCategoryGrid(
            categories = storage.categories,
            palette = palette,
            isLowSpace = isLowSpace,
            pickedIndex = pickedIndex,
            onPick = { idx ->
                PixelHapticEngine.playButtonTap(context, view)
                pickedIndex = if (pickedIndex == idx) -1 else idx
                wakeChannel.trySend(Unit)
            }
        )
    }
}

private const val IDLE_FRAME_GAP_MS = 30L

@Composable
private fun StorageSegmentRuler(
    reading: StorageOrbReading,
    palette: StorageOrbPalette,
    isLowSpace: Boolean,
    pickedIndex: Int,
    onPick: (Int) -> Unit
) {
    val total = reading.totalGb.coerceAtLeast(0.1f)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        for (i in 0 until reading.usedCount) {
            val weight = (reading.gbs[i] / total).coerceAtLeast(0.028f)
            val color = palette.roleColor(reading.roles[i], isLowSpace && i == 0)
            val dimmed = pickedIndex >= 0 && pickedIndex != i
            val isPicked = pickedIndex == i
            val segLabel = "${reading.names[i]}, ${formatStorageCategorySize(reading.rawGbs[i])}"
            Box(
                modifier = Modifier
                    .weight(weight)
                    .fillMaxHeight()
                    .semantics {
                        contentDescription = segLabel
                        selected = isPicked
                    }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Button,
                        onClick = { onPick(i) }
                    ),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .graphicsLayer { alpha = if (dimmed) 0.22f else 1f }
                        .clip(CircleShape)
                        .background(color)
                )
            }
        }
        val freeIdx = reading.usedCount
        val freeWeight = (reading.freeGb / total).coerceAtLeast(0.04f)
        val freeDimmed = pickedIndex >= 0 && pickedIndex != freeIdx
        val freePicked = pickedIndex == freeIdx
        val freeLabel = "Free, ${formatStorageCategorySize(reading.rawGbs[freeIdx])}"
        Box(
            modifier = Modifier
                .weight(freeWeight)
                .fillMaxHeight()
                .semantics {
                    contentDescription = freeLabel
                    selected = freePicked
                }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    role = Role.Button,
                    onClick = { onPick(freeIdx) }
                ),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(5.dp)
                    .graphicsLayer { alpha = if (freeDimmed) 0.22f else 1f }
                    .clip(CircleShape)
                    .background(palette.freeChip)
            )
        }
    }
}

@Composable
private fun StorageCategoryGrid(
    categories: List<StorageCategory>,
    palette: StorageOrbPalette,
    isLowSpace: Boolean,
    pickedIndex: Int,
    onPick: (Int) -> Unit
) {
    if (categories.isEmpty()) return
    val scheme = MaterialTheme.colorScheme
    val fontScale = LocalDensity.current.fontScale
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val columns = if (maxWidth < 250.dp || fontScale >= 1.55f) 1 else 2
        val rows = remember(categories, columns) { categories.chunked(columns) }
        Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
            rows.forEachIndexed { rowIdx, group ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    group.forEachIndexed { colIdx, cat ->
                        val idx = rowIdx * columns + colIdx
                        val isPicked = pickedIndex == idx
                        val isDimmed = pickedIndex >= 0 && !isPicked
                        val dotColor = palette.roleColor(cat.role, isLowSpace && idx == 0)
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (isPicked) dotColor.copy(alpha = if (palette.isDark) 0.14f else 0.10f) else Color.Transparent)
                                .graphicsLayer { alpha = if (isDimmed) 0.36f else 1f }
                                .semantics(mergeDescendants = true) {
                                    contentDescription = "${cat.name}, ${formatStorageCategorySize(cat.gb)}"
                                    selected = isPicked
                                }
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    role = Role.Button,
                                    onClick = { onPick(idx) }
                                )
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(if (isPicked) 9.dp else 7.5.dp)
                                    .clip(CircleShape)
                                    .background(dotColor)
                            )
                            Text(
                                text = cat.name,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (isPicked) FontWeight.Bold else FontWeight.Normal,
                                color = scheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = formatStorageCategorySize(cat.gb),
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                fontWeight = FontWeight.Bold,
                                color = if (isPicked) scheme.onSurface else scheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }
                    }
                    if (columns == 2 && group.size == 1) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

/** Immutable reading handed to [StorageOrbScene] and [StorageOrbPainter] (supports 1..4 used categories + free). */
@Immutable
internal class StorageOrbReading(
    val totalGb: Float,
    val usedGb: Float,
    val freeGb: Float,
    val usedPercent: Int,
    val usedCount: Int,
    val names: Array<String>,
    val gbs: FloatArray,
    val roles: Array<StorageCategory.Role>,
    val rawGbs: DoubleArray = DoubleArray(gbs.size) { gbs[it].toDouble() }
)

private fun StorageSnapshot.toOrbReading(): StorageOrbReading {
    val clamped = categories.take(StorageOrbScene.MAX_USED)
    val n = clamped.size
    val names = Array(n + 1) { i -> if (i < n) clamped[i].name else "Free" }
    val rawGbs = DoubleArray(n + 1) { i -> if (i < n) clamped[i].gb.coerceAtLeast(0.0) else freeGb.coerceAtLeast(0.0) }
    val gbs = FloatArray(n + 1) { i -> if (i < n) clamped[i].gb.toFloat().coerceAtLeast(0.05f) else freeGb.toFloat().coerceAtLeast(0f) }
    val roles = Array(n) { i -> clamped[i].role }
    return StorageOrbReading(
        totalGb = totalGb.toFloat().coerceAtLeast(0.1f),
        usedGb = usedGb.toFloat().coerceAtLeast(0f),
        freeGb = freeGb.toFloat().coerceAtLeast(0f),
        usedPercent = usedPercent.coerceIn(0, 100),
        usedCount = n,
        names = names,
        gbs = gbs,
        roles = roles,
        rawGbs = rawGbs
    )
}

@Immutable
internal data class StorageOrbPalette(
    val isDark: Boolean,
    val wellBorder: Color,
    // Dynamic Material You stage & 3D optical sphere uniforms
    val bgFar: Color,
    val bgNear: Color,
    val sphereCore: Color,
    val sphereMid: Color,
    val sphereHi: Color,
    val sphereBounce: Color,
    val specTint: Color,
    val atmTint: Color,
    val shadowTint: Color,
    val floorTint: Color,
    val freeRim: Color,
    // Darker, rich Material You category tones derived strictly from ColorScheme
    val apps: Color,
    val appsCrest: Color,
    val appsGlow: Color,
    val media: Color,
    val mediaCrest: Color,
    val mediaGlow: Color,
    val systemOs: Color,
    val systemOsCrest: Color,
    val systemOsGlow: Color,
    val cache: Color,
    val cacheCrest: Color,
    val cacheGlow: Color,
    val error: Color,
    val errorCrest: Color,
    val errorGlow: Color,
    val freeDot: Color,
    val freeChip: Color
) {
    fun roleColor(role: StorageCategory.Role, lowSpaceError: Boolean): Color = when {
        lowSpaceError -> error
        role == StorageCategory.Role.Apps -> apps
        role == StorageCategory.Role.Media -> media
        role == StorageCategory.Role.SystemOs -> systemOs
        else -> cache
    }

    fun roleCrest(role: StorageCategory.Role, lowSpaceError: Boolean): Color = when {
        lowSpaceError -> errorCrest
        role == StorageCategory.Role.Apps -> appsCrest
        role == StorageCategory.Role.Media -> mediaCrest
        role == StorageCategory.Role.SystemOs -> systemOsCrest
        else -> cacheCrest
    }

    fun roleGlow(role: StorageCategory.Role, lowSpaceError: Boolean): Color = when {
        lowSpaceError -> errorGlow
        role == StorageCategory.Role.Apps -> appsGlow
        role == StorageCategory.Role.Media -> mediaGlow
        role == StorageCategory.Role.SystemOs -> systemOsGlow
        else -> cacheGlow
    }
}

private fun hctColor(hue: Double, chroma: Double, tone: Double): Color {
    val wrappedHue = ((hue % 360.0) + 360.0) % 360.0
    val argb = Hct.from(wrappedHue, chroma.coerceAtLeast(0.0), tone.coerceIn(0.0, 100.0)).toInt()
    return Color(argb or 0xFF000000.toInt())
}

/**
 * Derives every color of the 3D sphere, studio backdrop, and 4 storage categories directly from the active
 * Material You [ColorScheme] via HCT, matching sibling Diagnostics tiles ([BatterySeaTank] and [RamPeaksGraph])
 * while keeping deeper, richer tones that preserve clear category separation without white-wash on OLED.
 */
internal fun storageOrbPalette(scheme: ColorScheme, isDark: Boolean): StorageOrbPalette {
    val pHct = Hct.fromInt(scheme.primary.toArgb())
    val sHct = Hct.fromInt(scheme.secondary.toArgb())
    val tHct = Hct.fromInt(scheme.tertiary.toArgb())
    val eHct = Hct.fromInt(scheme.error.toArgb())
    val isMonochrome = pHct.chroma < 6.0 && tHct.chroma < 6.0

    // Keep System OS on the user's secondary family; if secondary shares primary's exact hue on colorful schemes,
    // use secondary's calmer lower chroma and deeper tone so it reads distinctly beside primary Apps.
    val appsHue = pHct.hue
    val mediaHue = tHct.hue
    val sysHue = sHct.hue
    // Harmonized 4th Material You companion (30° analogous cooler shift from primary, or pure monochrome step).
    val cacheHue = if (isMonochrome) pHct.hue else pHct.hue - 30.0

    return if (isDark) {
        val appsChroma = if (isMonochrome) 0.0 else max(pHct.chroma * 1.12, 42.0).coerceAtMost(60.0)
        val mediaChroma = if (isMonochrome) 0.0 else max(tHct.chroma * 1.14, 34.0).coerceAtMost(56.0)
        val sysChroma = if (isMonochrome) 0.0 else sHct.chroma.coerceIn(14.0, 24.0)
        val cacheChroma = if (isMonochrome) 0.0 else max(pHct.chroma * 0.90, 30.0).coerceAtMost(46.0)
        val errChroma = max(eHct.chroma * 1.05, 48.0).coerceAtMost(68.0)

        // Deeper, richer Material You tones (Tone ~46..56 instead of bleached Tone 80 pastels)
        val apps = hctColor(appsHue, appsChroma, if (isMonochrome) 68.0 else 53.0)
        val appsCrest = hctColor(appsHue, appsChroma * 0.92, if (isMonochrome) 82.0 else 70.0)
        val appsGlow = hctColor(appsHue, appsChroma * 1.08, if (isMonochrome) 42.0 else 36.0)

        val media = hctColor(mediaHue, mediaChroma, if (isMonochrome) 55.0 else 55.0)
        val mediaCrest = hctColor(mediaHue, mediaChroma * 0.92, if (isMonochrome) 70.0 else 72.0)
        val mediaGlow = hctColor(mediaHue, mediaChroma * 1.08, if (isMonochrome) 36.0 else 38.0)

        val systemOs = hctColor(sysHue, sysChroma, if (isMonochrome) 44.0 else 47.0)
        val systemOsCrest = hctColor(sysHue, sysChroma * 0.95, if (isMonochrome) 58.0 else 63.0)
        val systemOsGlow = hctColor(sysHue, sysChroma * 1.05, if (isMonochrome) 30.0 else 32.0)

        val cache = hctColor(cacheHue, cacheChroma, if (isMonochrome) 36.0 else 44.0)
        val cacheCrest = hctColor(cacheHue, cacheChroma * 0.95, if (isMonochrome) 52.0 else 62.0)
        val cacheGlow = hctColor(cacheHue, cacheChroma * 1.08, if (isMonochrome) 26.0 else 30.0)

        val error = hctColor(eHct.hue, errChroma, 56.0)
        val errorCrest = hctColor(eHct.hue, errChroma * 0.90, 72.0)
        val errorGlow = hctColor(eHct.hue, errChroma * 1.08, 40.0)

        val bgFar = lerp(Color(0xFF06070B), scheme.surfaceContainerLowest, 0.42f)
        val bgNear = lerp(Color(0xFF0C0E14), scheme.primaryContainer, 0.24f)
        val sphereCore = lerp(Color(0xFF050609), scheme.surfaceContainerLowest, 0.35f)
        val sphereMid = lerp(Color(0xFF0E1119), scheme.primaryContainer, 0.36f)
        val sphereHi = lerp(Color(0xFF181E2B), scheme.primaryContainer, 0.62f)
        val specTint = lerp(Color.White, scheme.primary, 0.46f)
        val atmTint = hctColor(appsHue, if (isMonochrome) 0.0 else appsChroma.coerceAtMost(46.0), 44.0)
        val freeRim = hctColor(sysHue, if (isMonochrome) 0.0 else max(sysChroma * 1.25, 18.0), 54.0)

        StorageOrbPalette(
            isDark = true,
            wellBorder = scheme.outlineVariant.copy(alpha = 0.42f),
            bgFar = bgFar,
            bgNear = bgNear,
            sphereCore = sphereCore,
            sphereMid = sphereMid,
            sphereHi = sphereHi,
            sphereBounce = sphereMid,
            specTint = specTint,
            atmTint = atmTint,
            shadowTint = sphereCore,
            floorTint = bgFar,
            freeRim = freeRim,
            apps = apps,
            appsCrest = appsCrest,
            appsGlow = appsGlow,
            media = media,
            mediaCrest = mediaCrest,
            mediaGlow = mediaGlow,
            systemOs = systemOs,
            systemOsCrest = systemOsCrest,
            systemOsGlow = systemOsGlow,
            cache = cache,
            cacheCrest = cacheCrest,
            cacheGlow = cacheGlow,
            error = error,
            errorCrest = errorCrest,
            errorGlow = errorGlow,
            freeDot = lerp(scheme.onSurfaceVariant, scheme.outline, 0.38f),
            freeChip = scheme.outlineVariant
        )
    } else {
        val appsChroma = if (isMonochrome) 0.0 else max(pHct.chroma * 1.08, 38.0).coerceAtMost(56.0)
        val mediaChroma = if (isMonochrome) 0.0 else max(tHct.chroma * 1.12, 32.0).coerceAtMost(52.0)
        val sysChroma = if (isMonochrome) 0.0 else sHct.chroma.coerceIn(14.0, 24.0)
        val cacheChroma = if (isMonochrome) 0.0 else max(pHct.chroma * 0.88, 28.0).coerceAtMost(44.0)
        val errChroma = max(eHct.chroma * 1.05, 46.0).coerceAtMost(64.0)

        // Deeper, grounded Material You tones in light mode (Tone 30..44) matching Battery & RAM
        val apps = hctColor(appsHue, appsChroma, if (isMonochrome) 26.0 else 34.0)
        val appsCrest = hctColor(appsHue, appsChroma * 0.96, if (isMonochrome) 40.0 else 48.0)
        val appsGlow = hctColor(appsHue, appsChroma * 1.04, if (isMonochrome) 34.0 else 42.0)

        val media = hctColor(mediaHue, mediaChroma, if (isMonochrome) 38.0 else 38.0)
        val mediaCrest = hctColor(mediaHue, mediaChroma * 0.96, if (isMonochrome) 52.0 else 52.0)
        val mediaGlow = hctColor(mediaHue, mediaChroma * 1.04, if (isMonochrome) 46.0 else 46.0)

        val systemOs = hctColor(sysHue, sysChroma, if (isMonochrome) 48.0 else 45.0)
        val systemOsCrest = hctColor(sysHue, sysChroma * 0.95, if (isMonochrome) 60.0 else 57.0)
        val systemOsGlow = hctColor(sysHue, sysChroma * 1.05, if (isMonochrome) 54.0 else 51.0)

        val cache = hctColor(cacheHue, cacheChroma, if (isMonochrome) 56.0 else 30.0)
        val cacheCrest = hctColor(cacheHue, cacheChroma * 0.95, if (isMonochrome) 66.0 else 44.0)
        val cacheGlow = hctColor(cacheHue, cacheChroma * 1.05, if (isMonochrome) 60.0 else 38.0)

        val error = hctColor(eHct.hue, errChroma, 38.0)
        val errorCrest = hctColor(eHct.hue, errChroma * 0.95, 52.0)
        val errorGlow = hctColor(eHct.hue, errChroma * 1.05, 46.0)

        val bgTop = lerp(scheme.surfaceContainerHigh, scheme.primaryContainer, 0.24f)
        val bgBottom = lerp(scheme.surfaceContainerHighest, scheme.primaryContainer, 0.36f)
        val sphereCrown = scheme.surfaceContainerLowest
        val sphereMid = lerp(scheme.surfaceContainerLow, scheme.primaryContainer, 0.34f)
        val sphereShadow = lerp(scheme.surfaceContainerHigh, scheme.primaryContainer, 0.62f)
        val sphereBounce = lerp(scheme.surfaceContainerLowest, scheme.secondaryContainer, 0.36f)
        val shadowTint = hctColor(sysHue, if (isMonochrome) 0.0 else sysChroma.coerceAtLeast(14.0), 46.0)
        val freeRim = lerp(scheme.secondary, scheme.primary, 0.25f)

        StorageOrbPalette(
            isDark = false,
            wellBorder = scheme.outlineVariant.copy(alpha = 0.45f),
            bgFar = bgTop,
            bgNear = bgBottom,
            sphereCore = sphereShadow,
            sphereMid = sphereMid,
            sphereHi = sphereCrown,
            sphereBounce = sphereBounce,
            specTint = Color.White,
            atmTint = appsGlow,
            shadowTint = shadowTint,
            floorTint = lerp(bgTop, bgBottom, 0.45f),
            freeRim = freeRim,
            apps = apps,
            appsCrest = appsCrest,
            appsGlow = appsGlow,
            media = media,
            mediaCrest = mediaCrest,
            mediaGlow = mediaGlow,
            systemOs = systemOs,
            systemOsCrest = systemOsCrest,
            systemOsGlow = systemOsGlow,
            cache = cache,
            cacheCrest = cacheCrest,
            cacheGlow = cacheGlow,
            error = error,
            errorCrest = errorCrest,
            errorGlow = errorGlow,
            freeDot = lerp(scheme.onSurfaceVariant, scheme.outline, 0.32f),
            freeChip = scheme.outlineVariant
        )
    }
}

/**
 * Pure Kotlin spring and 3D kinematics state for [InternalStorageHero].
 * Allocated once per composition; stepping a frame allocates zero objects.
 */
internal class StorageOrbScene {
    var time = 0f
        private set
    var revealClock = 0f
        private set
    var still = true
        private set

    var picked = -1
        private set

    val animGb = FloatArray(MAX_SLOTS)
    private val gbVel = FloatArray(MAX_SLOTS)
    private var hasSeededGb = false

    val revealSpring = FloatArray(MAX_USED) { 1f }
    private val revealVel = FloatArray(MAX_USED)

    val focusSpring = FloatArray(MAX_SLOTS)
    private val focusVel = FloatArray(MAX_SLOTS)
    val rippleAge = FloatArray(MAX_SLOTS) { -1f }

    var idleFocusMix = 1f
        private set
    private var idleFocusVel = 0f

    var orbitYaw = 0f
        private set
    var orbitPitch = 0f
        private set
    private var orbitYawVel = 0f
    private var orbitPitchVel = 0f
    var leanYaw = 0f
        private set
    private var leanYawVel = 0f
    private var dragging = false

    // Updated during paint for hit testing (all in dp)
    val segU0 = FloatArray(MAX_SLOTS)
    val segU1 = FloatArray(MAX_SLOTS)
    val segMid = FloatArray(MAX_SLOTS)
    val segShare = FloatArray(MAX_SLOTS)
    val zoneMinX = FloatArray(MAX_SLOTS)
    val zoneMaxX = FloatArray(MAX_SLOTS)

    private var lastNanos = 0L
    private var activeSlotCount = 1

    fun setPicked(index: Int) {
        if (picked == index) return
        picked = index
        if (index in 0 until MAX_SLOTS) {
            rippleAge[index] = 0f
        }
    }

    fun beginDrag() {
        dragging = true
    }

    fun dragHorizontal(deltaDp: Float) {
        // Horizontal drag orbits yaw smoothly and couples subtle pitch bow without touching vertical scroll.
        orbitYaw = (orbitYaw + deltaDp * 0.0052f).coerceIn(-0.56f, 0.56f)
        orbitPitch = (-abs(orbitYaw) * 0.14f).coerceIn(-0.18f, 0.18f)
        orbitYawVel = deltaDp * 0.020f
    }

    fun endDrag() {
        dragging = false
    }

    /** True while active springs, gestures, or tap ripples require native 120 Hz LTPO pacing. */
    fun needsHighFrameRate(): Boolean {
        if (dragging || revealClock < 1.35f) return true
        if (abs(orbitYaw) > 0.004f || abs(orbitYawVel) > 0.015f) return true
        if (abs(orbitPitch) > 0.004f || abs(orbitPitchVel) > 0.015f) return true
        if (abs(leanYawVel) > 0.015f || abs(idleFocusVel) > 0.02f) return true
        for (i in 0 until MAX_USED) {
            if (abs(revealVel[i]) > 0.02f || abs(1f - revealSpring[i]) > 0.008f) return true
        }
        for (i in 0 until activeSlotCount) {
            if (rippleAge[i] >= 0f) return true
            if (abs(focusVel[i]) > 0.02f || abs(gbVel[i]) > 0.04f) return true
        }
        return false
    }

    fun hitTestX(xDp: Float): Int {
        var best = -1
        var bestDist = Float.MAX_VALUE
        for (i in 0 until activeSlotCount) {
            if (xDp in (zoneMinX[i] - 6f)..(zoneMaxX[i] + 6f)) {
                val mid = (zoneMinX[i] + zoneMaxX[i]) * 0.5f
                val dist = abs(xDp - mid)
                if (dist < bestDist) {
                    bestDist = dist
                    best = i
                }
            }
        }
        return best
    }

    /** Calm settled pose for the first frame, goldens, Battery Saver, severe thermal throttling, and Remove Animations. */
    fun settle(reading: StorageOrbReading) {
        still = true
        lastNanos = 0L
        time = 0f
        revealClock = 5f
        activeSlotCount = reading.usedCount + 1
        for (i in 0 until MAX_USED) {
            revealSpring[i] = 1f
            revealVel[i] = 0f
        }
        for (i in 0 until MAX_SLOTS) {
            animGb[i] = if (i < reading.gbs.size) reading.gbs[i] else 0f
            gbVel[i] = 0f
            focusSpring[i] = if (picked == i) 1f else 0f
            focusVel[i] = 0f
            rippleAge[i] = -1f
        }
        hasSeededGb = true
        idleFocusMix = if (picked < 0) 1f else 0.22f
        idleFocusVel = 0f
        orbitYaw = 0f
        orbitPitch = 0f
        orbitYawVel = 0f
        orbitPitchVel = 0f
        leanYaw = 0f
        leanYawVel = 0f
        updateSegments(reading)
    }

    /** Initial animated pose before the first frame tick so hills rise cleanly without a 1-frame settle flash. */
    fun prepareReveal(reading: StorageOrbReading) {
        still = true
        lastNanos = 0L
        time = 0f
        revealClock = 0f
        for (i in 0 until MAX_USED) {
            revealSpring[i] = 0f
            revealVel[i] = 0f
        }
        for (i in 0 until MAX_SLOTS) {
            focusSpring[i] = if (picked == i) 1f else 0f
            focusVel[i] = 0f
            rippleAge[i] = -1f
        }
        idleFocusMix = if (picked < 0) 1f else 0.22f
        idleFocusVel = 0f
        orbitYaw = 0f
        orbitPitch = 0f
        orbitYawVel = 0f
        orbitPitchVel = 0f
        leanYaw = 0f
        leanYawVel = 0f
        seedReading(reading)
    }

    fun frame(nanos: Long, reading: StorageOrbReading) {
        if (still) {
            still = false
            lastNanos = nanos
            // Immediate west-to-east reveal starting on frame 1 so the orb never stalls blank.
            revealClock = 0f
            time = 0f
            for (i in 0 until MAX_USED) {
                revealSpring[i] = 0f
                revealVel[i] = 0f
            }
            seedReading(reading)
            step(1f / 60f, reading)
            return
        }
        val dt = if (lastNanos == 0L) 1f / 60f else ((nanos - lastNanos) / 1e9f).coerceIn(0f, 0.05f)
        lastNanos = nanos
        if (dt <= 0f) return

        // Sub-step into <= 12.5 ms slices so critically damped springs stay identical across 30/60/90/120 Hz.
        val subSteps = when {
            dt > 0.028f -> 3
            dt > 0.013f -> 2
            else -> 1
        }
        val subDt = dt / subSteps
        repeat(subSteps) { step(subDt, reading) }
    }

    private fun seedReading(reading: StorageOrbReading) {
        activeSlotCount = reading.usedCount + 1
        for (i in 0 until MAX_SLOTS) {
            animGb[i] = if (i < reading.gbs.size) reading.gbs[i] else 0f
            gbVel[i] = 0f
        }
        hasSeededGb = true
        updateSegments(reading)
    }

    private fun step(dt: Float, reading: StorageOrbReading) {
        if (!hasSeededGb) seedReading(reading)
        activeSlotCount = reading.usedCount + 1
        time = (time + dt) % IDLE_CLOCK_WRAP_S
        revealClock += dt

        // Critically damped immediate staggered hill reveal (starts at t=0, zero dead pause)
        for (i in 0 until MAX_USED) {
            val target = if (revealClock >= i * 0.025f) 1f else 0f
            val a = 220f * (target - revealSpring[i]) - 29.6f * revealVel[i]
            revealVel[i] += a * dt
            revealSpring[i] = (revealSpring[i] + revealVel[i] * dt).coerceAtLeast(0f)
        }

        for (i in 0 until MAX_SLOTS) {
            val wantGb = if (i < reading.gbs.size) reading.gbs[i] else 0f
            val aGb = 120f * (wantGb - animGb[i]) - 22.0f * gbVel[i]
            gbVel[i] += aGb * dt
            animGb[i] = (animGb[i] + gbVel[i] * dt).coerceAtLeast(0f)

            val wantFocus = if (picked == i) 1f else 0f
            val aFoc = 170f * (wantFocus - focusSpring[i]) - 26.0f * focusVel[i]
            focusVel[i] += aFoc * dt
            focusSpring[i] += focusVel[i] * dt

            if (rippleAge[i] >= 0f) {
                rippleAge[i] += dt * 0.92f
                if (rippleAge[i] > 1.35f) rippleAge[i] = -1f
            }
        }

        updateSegments(reading)

        val targetLean = if (picked in 0 until activeSlotCount) {
            (0.5f - segMid[picked]) * 0.26f
        } else {
            0f
        }
        val aLean = 90f * (targetLean - leanYaw) - 19.0f * leanYawVel
        leanYawVel += aLean * dt
        leanYaw += leanYawVel * dt

        val wantIdle = if (picked < 0) 1f else 0.22f
        val aIdle = 45f * (wantIdle - idleFocusMix) - 13.5f * idleFocusVel
        idleFocusVel += aIdle * dt
        idleFocusMix = (idleFocusMix + idleFocusVel * dt).coerceIn(0f, 1f)

        if (!dragging) {
            val aYaw = -26f * orbitYaw - 10.2f * orbitYawVel
            orbitYawVel += aYaw * dt
            orbitYaw += orbitYawVel * dt

            val aPitch = -26f * orbitPitch - 10.2f * orbitPitchVel
            orbitPitchVel += aPitch * dt
            orbitPitch += orbitPitchVel * dt
        }
    }

    internal fun updateSegments(reading: StorageOrbReading) {
        val total = reading.totalGb.coerceAtLeast(0.1f)
        val nUsed = reading.usedCount
        val slotCount = nUsed + 1
        var sum = 0f
        for (i in 0 until slotCount) {
            val share = (animGb[i] / total).coerceIn(0f, 1f)
            segShare[i] = share
            val raw = if (i < nUsed) max(0.068f, share) else max(0.085f, share)
            segU0[i] = raw
            sum += raw
        }
        val invSum = if (sum > 0f) 1f / sum else 1f
        var cursor = 0f
        for (i in 0 until slotCount) {
            val w = segU0[i] * invSum
            segU0[i] = cursor
            segU1[i] = cursor + w
            segMid[i] = cursor + w * 0.5f
            cursor += w
        }
    }

    companion object {
        const val MAX_USED = 4
        const val MAX_SLOTS = MAX_USED + 1
        /** Owner-approved spherical curvature (60%): monumental smoked-obsidian / porcelain orb with halftone hills. */
        const val ORBITAL_CURVATURE = 0.60f
        /** Whole multiple of the 7.4 s Gemini idle cycle so clock wrap never jumps. */
        private const val IDLE_CLOCK_WRAP_S = 7.4f * 400f
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private object StorageSphereShaders {
    val pool = RuntimeShaderPool(AGSL_STORAGE_SPHERE, maxSize = 2)
}

/** Pre-compiles one 3D storage sphere AGSL [RuntimeShader] into the pool off the main thread. */
internal fun prewarmStorageSphereShader() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        StorageSphereShaders.pool.prewarm()
    }
}

/**
 * Same-height frame-0 shell for [InternalStorageHero] during a rare cold deep-link before the first
 * fast [android.os.StatFs] reading returns, keeping all three Diagnostics cards aligned with zero pop-in.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun InternalStorageLoadingHero(
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val isDark = scheme.surface.luminance() < 0.5f
    val palette = remember(scheme, isDark) { storageOrbPalette(scheme, isDark) }
    val stageShape = RoundedCornerShape(16.dp)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "—",
                    style = MaterialTheme.typography.headlineSmall.copy(
                        fontWeight = FontWeight.ExtraBold,
                        fontFeatureSettings = "tnum"
                    ),
                    color = scheme.onSurface,
                    maxLines = 1
                )
                Text(
                    text = "GB",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 3.dp)
                )
            }
            Text(
                text = "Reading storage…",
                style = MaterialTheme.typography.labelMedium,
                color = scheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .align(Alignment.Bottom)
                    .padding(bottom = 3.dp)
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(194.dp)
                .clip(stageShape)
                .background(palette.bgFar)
                .border(1.dp, palette.wellBorder, stageShape)
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(5.dp)
                .clip(CircleShape)
                .background(palette.freeChip.copy(alpha = 0.45f))
        )

        Spacer(modifier = Modifier.height(52.dp))
    }
}

/**
 * Zero-allocation renderer for [StorageOrbScene].
 *
 * - On Android 13–18 (API 33+): renders the entire physically-shaded 3D obsidian-glass / frosted-porcelain
 *   sphere, external aurora, studio elevation shadow, curved glass specular reflections, chromatic Schlick
 *   Fresnel rim, traveling Gemini light sweep, and tap radial ripple in ONE single pooled AGSL shader pass.
 * - On Android 12 (API 31–32): draws a pre-allocated cached RadialGradient sphere fallback with zero per-frame
 *   allocations.
 * - Renders all ~1,220 circular halftone dots with continuous per-dot floating-point RGB, alpha, and radius
 *   using a single reused [Paint] so the pre-sweep hill ripple and color sweep glide like silk with zero
 *   tier-quantization flicker.
 */
internal class StorageOrbPainter(
    private val sphereShader: RuntimeShader? = null,
    private val sphereBrush: ShaderBrush? = null
) {
    private val gridU = FloatArray(CELL_COUNT)
    private val gridV = FloatArray(CELL_COUNT)
    private val gridEdgeFade = FloatArray(CELL_COUNT)
    private val gridLimbMask = FloatArray(CELL_COUNT)
    private val gridValid = BooleanArray(CELL_COUNT)

    // Precomputed row (ROWS) & unique-u (2 * COLS) LUTs eliminating >90% of per-frame exp/sin/cos calls.
    private val rowVBell = FloatArray(ROWS)
    private val rowVSweepEnv = FloatArray(ROWS)
    private val rowDv2 = FloatArray(ROWS)
    private val rowExpNegDv2 = FloatArray(ROWS)
    private val rowCosPhi = FloatArray(ROWS)
    private val rowSinPhi = FloatArray(ROWS)
    private var cachedMaxArcPhi = Float.NaN

    private val uniqueU = FloatArray(COLS * 2)
    private val uniqueSinT = FloatArray(COLS * 2)
    private val uniqueCosT = FloatArray(COLS * 2)
    private var cachedMaxArcTheta = Float.NaN

    private val uniqueOwner = IntArray(COLS * 2)
    private val uniqueSweep = FloatArray(COLS * 2)
    private val uniquePreActive = BooleanArray(COLS * 2)
    private val uniquePrePrimary = FloatArray(COLS * 2)
    private val uniquePreEnvR = FloatArray(COLS * 2)
    private val uniqueDr = FloatArray(COLS * 2)
    private val uniqueSwellCos2 = FloatArray(COLS * 2)
    private val uniqueSegDu2 = FloatArray(StorageOrbScene.MAX_USED * COLS * 2)
    private val uniqueSegExp = FloatArray(StorageOrbScene.MAX_USED * COLS * 2)

    private val gridH = FloatArray(CELL_COUNT)
    private val gridOwner = IntArray(CELL_COUNT)
    private val gridRipple = FloatArray(CELL_COUNT)

    // Reusable paints & scratch arrays (zero per-frame heap allocations)
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val fallbackBgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fallbackDomePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fallbackRimPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fallbackPoolPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fallbackClipPath = Path()
    private val fallbackMatrix = Matrix()
    private var cachedFallbackKey = 0L
    private var cachedPoolShaders: Array<RadialGradient?> = arrayOfNulls(StorageOrbScene.MAX_USED)

    private val invHalfW = FloatArray(StorageOrbScene.MAX_USED)
    private val catGain = FloatArray(StorageOrbScene.MAX_USED)
    private val ripMid = FloatArray(StorageOrbScene.MAX_SLOTS)
    private val ripRad = FloatArray(StorageOrbScene.MAX_SLOTS)
    private val ripEnv = FloatArray(StorageOrbScene.MAX_SLOTS)
    private val poolX = FloatArray(StorageOrbScene.MAX_USED)
    private val poolY = FloatArray(StorageOrbScene.MAX_USED)
    private val poolR = FloatArray(StorageOrbScene.MAX_USED)
    private val poolA = FloatArray(StorageOrbScene.MAX_USED)
    private val outColorRgb = FloatArray(6) // [crestR, crestG, crestB, glowR, glowG, glowB]

    // Dirty-tracked static AGSL uniform keys so 22 palette/dimension uniforms skip redundant JNI binds at 120 Hz.
    private var lastAgslShader: Any? = null
    private var lastAgslW: Float = Float.NaN
    private var lastAgslH: Float = Float.NaN
    private var lastAgslDensity: Float = Float.NaN
    private var lastAgslPalette: StorageOrbPalette? = null
    private var lastAgslLowSpace: Boolean = false
    private var lastAgslUsedCount: Int = -1
    private var lastAgslRolesHash: Int = 0

    init {
        for (parity in 0..1) {
            val base = parity * COLS
            val shift = parity * 0.5f
            for (c in 0 until COLS) {
                uniqueU[base + c] = (c + shift) / (COLS - 0.5f)
            }
        }
        for (r in 0 until ROWS) {
            val vNorm = (r.toFloat() / (ROWS - 1)) * 2f - 1f
            val v2 = vNorm * vNorm
            val v4 = v2 * v2
            rowVBell[r] = exp(-v2 * 1.12f)
            rowVSweepEnv[r] = exp(-v2 * 1.05f)
            val dv = (vNorm + 0.05f) * 1.58f
            val dv2 = dv * dv * 0.86f
            rowDv2[r] = dv2
            rowExpNegDv2[r] = exp(-dv2)
            val parityBase = (r and 1) * COLS
            for (c in 0 until COLS) {
                val idx = r * COLS + c
                val u = uniqueU[parityBase + c]
                val uEdge = (u - 0.5f) * 2f
                val ellipSq = uEdge * uEdge + v2
                gridU[idx] = u
                gridV[idx] = vNorm
                gridValid[idx] = u in 0f..1f && ellipSq <= 1.24f
                gridEdgeFade[idx] = (1f - max(0f, ellipSq - 0.80f) * 2.15f).coerceIn(0.04f, 1f)
                gridLimbMask[idx] = (1f - (v4 * 0.56f + uEdge.pow(4) * 0.16f)).coerceIn(0.10f, 1f)
            }
        }
    }

    fun draw(
        scope: DrawScope,
        scene: StorageOrbScene,
        reading: StorageOrbReading,
        palette: StorageOrbPalette,
        wDp: Float,
        hDp: Float,
        density: Float,
        isLowSpace: Boolean
    ) {
        val isDark = palette.isDark
        val curv = StorageOrbScene.ORBITAL_CURVATURE
        val nUsed = reading.usedCount.coerceIn(0, StorageOrbScene.MAX_USED)
        val slotCount = nUsed + 1
        val freeSlot = nUsed

        val cxDp = wDp * 0.5f
        val narrowScale = (wDp / 324f).coerceIn(0.68f, 1.08f)
        val camDist = 360f
        val sphereR = (84f + (1f - curv).pow(1.45f) * 230f) * narrowScale
        val sphereWorldCenterY = -sphereR * (1f - curv.pow(2.2f) * 0.86f)
        val screenOriginY = hDp * (0.60f - curv.pow(1.8f) * 0.05f)

        // Poised camera at rest — moves strictly on orbit drag or tapped category focus.
        val camYaw = scene.orbitYaw + scene.leanYaw
        val camPitch = (0.42f - curv * 0.14f) + scene.orbitPitch
        val cY = cos(camYaw)
        val sY = sin(camYaw)
        val cP = cos(camPitch)
        val sP = sin(camPitch)

        val coreZ = sphereWorldCenterY * sP
        val corePersp = camDist / max(90f, camDist - coreZ)
        val coreSxDp = cxDp
        val coreSyDp = screenOriginY - (sphereWorldCenterY * cP) * corePersp
        val dCam = max(sphereR + 24f, camDist - coreZ)
        val coreScreenRDp = sphereR * camDist / sqrt(max(100f, dCam * dCam - sphereR * sphereR))

        val maxArcTheta = min(
            1.02f,
            asin(((wDp * 0.39f) / sphereR).coerceIn(-0.88f, 0.88f)) * (1f - curv * 0.14f) + curv * 0.24f
        )
        val maxArcPhi = min(1.16f, 0.36f + curv * 0.74f)

        val rimRevU = (scene.revealClock / 0.52f).coerceIn(0f, 1f)
        val invRim = 1f - rimRevU
        val rimRev = 1f - invRim * invRim * invRim

        // Coordinated 7.4 s Gemini idle cycle (seeded at 3.15 s so settled / golden frames catch the luminous crest).
        val cycleTime = (if (scene.still) 0f else scene.time) + 3.15f
        val cyclePhase = ((cycleTime % IDLE_CYCLE_PERIOD) + IDLE_CYCLE_PERIOD) % IDLE_CYCLE_PERIOD
        val idleMix = scene.idleFocusMix.coerceIn(0f, 1f) * rimRev

        var idleRipHead = -1.5f
        var idleRipEnv = 0f
        if (!scene.still && cyclePhase < PRE_RIPPLE_DURATION) {
            val tr = cyclePhase / PRE_RIPPLE_DURATION
            idleRipHead = -0.24f + quinticEase(tr, 0.90f) * 1.62f
            idleRipEnv = smoothWindow(tr, 0.14f, 0.22f) * idleMix
        }

        var sweepHead = -1.5f
        var sweepEnv = 0f
        if (cyclePhase >= SWEEP_START_S && cyclePhase < SWEEP_END_S) {
            val ts = (cyclePhase - SWEEP_START_S) / (SWEEP_END_S - SWEEP_START_S)
            sweepHead = -0.26f + quinticEase(ts, 0.86f) * 2.02f
            sweepEnv = smoothWindow(ts, 0.10f, 0.16f) * idleMix
        }

        val calmBreath = if (scene.still) 0.96f else 0.91f + 0.09f * sin(scene.time * 0.90f)

        // Compute projected subsurface category pools and any active tap radial gradient ripple.
        var activeTapX = 0f
        var activeTapY = 0f
        var activeTapR = 1f
        var activeTapA = 0f
        var activeTapColor = if (isDark) Color(0xFFA0C3FF) else Color(0xFF6480B2)

        for (s in 0 until StorageOrbScene.MAX_USED) {
            if (s < nUsed) {
                val rev = scene.revealSpring[s].coerceIn(0f, 1f)
                val isDim = scene.picked >= 0 && scene.picked != s
                val foc = scene.focusSpring[s]
                val sw = geminiSweepKernel(scene.segMid[s], sweepHead, sweepEnv)
                val drift = if (scene.still) 0f else sin(scene.time * 0.62f + s * 1.7f) * 0.032f
                val driftV = if (scene.still) 0f else cos(scene.time * 0.48f + s * 2.1f) * 4.0f
                val theta = (scene.segMid[s] + drift - 0.5f) * 2f * maxArcTheta
                val bx = sin(theta) * sphereR * 0.90f
                val by = sphereWorldCenterY + cos(theta) * sphereR * 0.90f
                val x1 = bx * cY
                val z1 = -bx * sY
                val y2 = by * cP - z1 * sP
                val z2 = by * sP + z1 * cP
                val pp = camDist / max(90f, camDist - z2)
                val mx = cxDp + x1 * pp
                val my = screenOriginY - y2 * pp + driftV
                val rad = max(44f, coreScreenRDp * (0.28f + scene.segShare[s] * 0.60f)) * (1f + foc * 0.22f + sw * 0.24f)
                val baseA = (if (isDark) 0.36f else 0.28f) + foc * (if (isDark) 0.32f else 0.22f) + sw * (if (isDark) 0.32f else 0.20f)
                poolX[s] = mx
                poolY[s] = my
                poolR[s] = rad
                poolA[s] = min(0.84f, baseA * rev * calmBreath * (if (isDim) 0.14f else 1f))

                val age = scene.rippleAge[s]
                if (age in 0f..1.35f) {
                    val t = age / 1.35f
                    val easeOut = 1f - (1f - t).pow(2.4f)
                    activeTapX = mx
                    activeTapY = my
                    activeTapR = 16f + easeOut * coreScreenRDp * 0.85f
                    activeTapA = sin(min(1f, t * 2.2f) * (PI.toFloat() * 0.5f)) * (1f - t).pow(1.55f) * (if (isDark) 0.52f else 0.42f)
                    activeTapColor = palette.roleCrest(reading.roles[s], isLowSpace && s == 0)
                }
            } else {
                poolX[s] = cxDp
                poolY[s] = coreSyDp
                poolR[s] = 1f
                poolA[s] = 0f
            }
        }

        if (freeSlot < StorageOrbScene.MAX_SLOTS) {
            val freeAge = scene.rippleAge[freeSlot]
            if (freeAge in 0f..1.35f) {
                val t = freeAge / 1.35f
                val easeOut = 1f - (1f - t).pow(2.4f)
                val theta = (scene.segMid[freeSlot] - 0.5f) * 2f * maxArcTheta
                val bx = sin(theta) * sphereR * 0.90f
                val by = sphereWorldCenterY + cos(theta) * sphereR * 0.90f
                val x1 = bx * cY
                val z1 = -bx * sY
                val y2 = by * cP - z1 * sP
                val z2 = by * sP + z1 * cP
                val pp = camDist / max(90f, camDist - z2)
                activeTapX = cxDp + x1 * pp
                activeTapY = screenOriginY - y2 * pp
                activeTapR = 16f + easeOut * coreScreenRDp * 0.78f
                activeTapA = (1f - t).pow(1.5f) * (if (isDark) 0.32f else 0.26f)
                activeTapColor = if (isDark) Color(0xFFB4C8EC) else Color(0xFF6480B2)
            }
        }

        // 1. Render physically-shaded optical 3D sphere + aurora + studio shadow in ONE single GPU pass (API 33+)
        val activeShader = sphereShader
        val activeBrush = sphereBrush
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && activeShader != null && activeBrush != null) {
            drawSphereAgsl(
                scope = scope,
                shader = activeShader,
                brush = activeBrush,
                scene = scene,
                reading = reading,
                palette = palette,
                isLowSpace = isLowSpace,
                wDp = wDp,
                hDp = hDp,
                density = density,
                cxDp = cxDp,
                sphereR = sphereR,
                sphereWorldCenterY = sphereWorldCenterY,
                screenOriginY = screenOriginY,
                camDist = camDist,
                camYaw = camYaw,
                cY = cY,
                sY = sY,
                cP = cP,
                sP = sP,
                coreSxDp = coreSxDp,
                coreSyDp = coreSyDp,
                coreScreenRDp = coreScreenRDp,
                maxArcTheta = maxArcTheta,
                rimRev = rimRev,
                sweepHead = sweepHead,
                sweepEnv = sweepEnv,
                activeTapX = activeTapX,
                activeTapY = activeTapY,
                activeTapR = activeTapR,
                activeTapA = activeTapA,
                activeTapColor = activeTapColor
            )
        } else {
            drawSphereFallback(
                scope = scope,
                reading = reading,
                palette = palette,
                isLowSpace = isLowSpace,
                wDp = wDp,
                hDp = hDp,
                density = density,
                coreSxDp = coreSxDp,
                coreSyDp = coreSyDp,
                coreScreenRDp = coreScreenRDp
            )
        }

        // 2. Single-pass heightfield evaluation (honest stepped heights + pre-sweep hill ripple -> color sweep)
        var maxShare = 0.08f
        for (s in 0 until nUsed) {
            if (scene.segShare[s] > maxShare) maxShare = scene.segShare[s]
        }
        for (s in 0 until nUsed) {
            invHalfW[s] = 1f / max(0.048f, (scene.segU1[s] - scene.segU0[s]) * 0.60f)
            val rel = max(0.10f, scene.segShare[s] / maxShare)
            val flankBoost = 1f + (abs(scene.segMid[s] - 0.5f) * 2f).pow(1.7f) * 0.30f
            val honestH = min(1.18f, rel.pow(0.88f) * flankBoost)
            catGain[s] = honestH * (1f + scene.focusSpring[s] * 0.34f) * max(0f, scene.revealSpring[s])
        }

        var activeRipCount = 0
        for (s in 0 until slotCount) {
            val age = scene.rippleAge[s]
            if (age in 0f..1.35f) {
                val t = age / 1.35f
                val ease = 1f - (1f - t).pow(2.2f)
                ripMid[activeRipCount] = scene.segMid[s]
                ripRad[activeRipCount] = ease * 1.32f
                ripEnv[activeRipCount] = sin(min(1f, t * 3.0f) * (PI.toFloat() * 0.5f)) * (1f - t).pow(1.5f) * 0.34f
                activeRipCount++
            }
        }

        val freeFocus = scene.focusSpring[freeSlot]
        val swellT1 = scene.time * 1.25f
        val swellT2 = scene.time * 0.85f
        val animateSwell = !scene.still
        val uniqueCount = COLS * 2
        val hasPreRipple = idleRipEnv > 0.001f

        // Precompute u-only terms across 2*COLS unique columns instead of 1,792 cells (14-28x fewer transcendentals).
        for (ui in 0 until uniqueCount) {
            val u = uniqueU[ui]
            var oi = freeSlot
            for (s in 0 until nUsed) {
                if (u <= scene.segU1[s] + 0.0001f) {
                    oi = s
                    break
                }
            }
            uniqueOwner[ui] = oi
            uniqueSweep[ui] = geminiSweepKernel(u, sweepHead, sweepEnv)
            if (hasPreRipple) {
                val dr = u - idleRipHead
                val dr2 = dr * dr
                if (dr2 < 0.36f) {
                    uniquePreActive[ui] = true
                    uniqueDr[ui] = dr
                    uniquePreEnvR[ui] = exp(-dr2 / (0.20f * 0.20f))
                    uniquePrePrimary[ui] = 0.19f * exp(-dr2 / (0.13f * 0.13f))
                } else {
                    uniquePreActive[ui] = false
                }
            }
            if (animateSwell) {
                uniqueSwellCos2[ui] = 0.020f * cos(swellT2 + u * 2.8f)
            }
        }
        for (s in 0 until nUsed) {
            val segMid = scene.segMid[s]
            val segInvHalfW = invHalfW[s]
            val segGain = catGain[s]
            val segBase = s * uniqueCount
            for (ui in 0 until uniqueCount) {
                val du = (uniqueU[ui] - segMid) * segInvHalfW
                val du2 = du * du * 1.18f
                uniqueSegDu2[segBase + ui] = du2
                uniqueSegExp[segBase + ui] = if (du2 < 6.5f) exp(-du2) * segGain else 0f
            }
        }

        for (r in 0 until ROWS) {
            val rowOff = r * COLS
            val parityBase = (r and 1) * COLS
            val vNorm = gridV[rowOff]
            val dv2 = rowDv2[r]
            val expNegDv2 = rowExpNegDv2[r]
            val vBell = rowVBell[r]
            val preRowScale = idleRipEnv * vBell
            val swellRowScale = idleMix * vBell

            for (c in 0 until COLS) {
                val i = rowOff + c
                if (!gridValid[i]) {
                    gridH[i] = 0f
                    continue
                }
                val ui = parityBase + c
                val u = uniqueU[ui]
                val oi = uniqueOwner[ui]
                gridOwner[i] = oi

                var elev = 0f
                for (s in 0 until nUsed) {
                    val segIdx = s * uniqueCount + ui
                    if (uniqueSegDu2[segIdx] + dv2 < 6.5f) {
                        val ridge = uniqueSegExp[segIdx] * expNegDv2
                        elev = if (ridge > elev) ridge + elev * 0.14f else elev + ridge * 0.14f
                    }
                }

                var tapRip = 0f
                for (k in 0 until activeRipCount) {
                    val dx = (u - ripMid[k]) * 2.1f
                    val dy = vNorm * 0.90f
                    val dd = sqrt(dx * dx + dy * dy) - ripRad[k]
                    val g = dd * 7.2f
                    if (g * g < 6.0f) tapRip += exp(-g * g) * ripEnv[k]
                }
                gridRipple[i] = tapRip

                val swU = uniqueSweep[ui]
                val preRipple = if (hasPreRipple && uniquePreActive[ui]) {
                    val secondary = 0.095f * cos(uniqueDr[ui] * 13.5f - vNorm * 1.4f) * uniquePreEnvR[ui]
                    (uniquePrePrimary[ui] + secondary) * preRowScale
                } else {
                    0f
                }
                val gentleSwell = if (animateSwell) {
                    (0.042f * sin(swellT1 - u * 4.4f + vNorm * 1.2f) + uniqueSwellCos2[ui]) * swellRowScale
                } else {
                    0f
                }
                val idleWaveLift = preRipple + swU * vBell * 0.10f + gentleSwell

                val lm = gridLimbMask[i]
                gridH[i] = if (oi == freeSlot) {
                    ((freeFocus * 0.09f + max(0f, preRipple * 0.22f + swU * vBell * 0.03f) + tapRip * 0.42f) * lm).coerceIn(0f, 0.30f)
                } else {
                    ((elev * (0.96f + idleWaveLift) + max(0f, preRipple * 0.16f) + tapRip * 0.78f) * lm).coerceIn(0f, 1.46f)
                }
            }
        }

        // Refresh arc sin/cos tables only when screen width / curvature changes (zero trig inside dot loop).
        if (maxArcTheta != cachedMaxArcTheta) {
            cachedMaxArcTheta = maxArcTheta
            val twoMaxArcTheta = 2f * maxArcTheta
            for (ui in 0 until uniqueCount) {
                val theta = (uniqueU[ui] - 0.5f) * twoMaxArcTheta
                uniqueSinT[ui] = sin(theta)
                uniqueCosT[ui] = cos(theta)
            }
        }
        if (maxArcPhi != cachedMaxArcPhi) {
            cachedMaxArcPhi = maxArcPhi
            for (r in 0 until ROWS) {
                val phi = gridV[r * COLS] * maxArcPhi
                rowCosPhi[r] = cos(phi)
                rowSinPhi[r] = sin(phi)
            }
        }

        // 3. Project & render 3D circular halftone dots back-to-front with continuous per-dot color (zero tier flicker!)
        for (s in 0 until slotCount) {
            scene.zoneMinX[s] = Float.MAX_VALUE
            scene.zoneMaxX[s] = -Float.MAX_VALUE
        }

        val maxLift = (36f + (1f - curv) * 14f) * narrowScale
        val lx = -0.06f
        val ly = 0.72f
        val lz = 0.69f
        val zMin = -sphereR * 0.55f
        val invZRange = 1f / (sphereR * 1.45f)
        val zCull = -sphereR * 0.65f

        val freeDotR = palette.freeDot.red
        val freeDotG = palette.freeDot.green
        val freeDotB = palette.freeDot.blue
        val freeSweepTarget = if (isDark) palette.appsCrest else palette.apps
        val freeSweepTargetR = freeSweepTarget.red
        val freeSweepTargetG = freeSweepTarget.green
        val freeSweepTargetB = freeSweepTarget.blue

        scope.drawIntoCanvas { canvas ->
            val nc = canvas.nativeCanvas

            for (r in 0 until ROWS) {
                val rowOff = r * COLS
                val parityBase = (r and 1) * COLS
                val cosPhi = rowCosPhi[r]
                val sinPhi = rowSinPhi[r]
                val vSweepEnv = rowVSweepEnv[r]

                for (c in 0 until COLS) {
                    val idx = rowOff + c
                    if (!gridValid[idx]) continue

                    val ui = parityBase + c
                    val hv = gridH[idx]
                    val oi = gridOwner[idx]
                    val sinT = uniqueSinT[ui]
                    val cosT = uniqueCosT[ui]

                    val nxBase = sinT * cosPhi
                    val nyBase = cosT * cosPhi
                    val nzBase = sinPhi

                    val lift = hv * maxLift
                    val bx = nxBase * (sphereR + lift * 0.86f)
                    val by = sphereWorldCenterY + nyBase * sphereR + (nyBase * 0.76f + 0.28f) * lift
                    val bz = nzBase * (sphereR + lift * 0.88f)

                    val x1 = bx * cY + bz * sY
                    val z1 = -bx * sY + bz * cY
                    val y2 = by * cP - z1 * sP
                    val z2 = by * sP + z1 * cP
                    if (z2 < zCull) continue

                    val persp = camDist / max(90f, camDist - z2)
                    val sxDp = cxDp + x1 * persp
                    val syDp = screenOriginY - y2 * persp

                    if (sxDp < scene.zoneMinX[oi]) scene.zoneMinX[oi] = sxDp
                    if (sxDp > scene.zoneMaxX[oi]) scene.zoneMaxX[oi] = sxDp

                    // O(1) finite-difference 3D surface normal shading
                    val hL = if (c > 0) gridH[idx - 1] else hv
                    val hR = if (c < COLS - 1) gridH[idx + 1] else hv
                    val hB = if (r > 0) gridH[idx - COLS] else hv
                    val hF = if (r < ROWS - 1) gridH[idx + COLS] else hv
                    val nx = nxBase - (hR - hL) * 4.0f
                    val ny = nyBase + 0.58f
                    val nz = nzBase - (hF - hB) * 3.0f
                    val invLen = 1f / max(0.0001f, sqrt(nx * nx + ny * ny + nz * nz))
                    val ndotl = ((nx * lx + ny * ly + nz * lz) * invLen).coerceIn(0f, 1f)

                    val depth01 = ((z2 - zMin) * invZRange).coerceIn(0f, 1f)
                    val depthFog = 0.24f + 0.76f * depth01
                    val edgeFade = gridEdgeFade[idx]
                    val foc = scene.focusSpring[oi]
                    val rip = gridRipple[idx]
                    val isFree = oi == freeSlot
                    val isDim = scene.picked >= 0 && scene.picked != oi

                    val swDot = uniqueSweep[ui] * vSweepEnv * (if (isDim) 0.15f else 1f)
                    val lit = (0.30f + 0.70f * ndotl + foc * 0.28f + swDot * 0.42f + rip * 1.15f).coerceIn(0f, 1.35f)

                    val dotRDp: Float
                    val strength: Float
                    if (isFree) {
                        dotRDp = (0.62f + 0.48f * depth01 + foc * 0.36f + swDot * 0.24f + rip * 0.55f) * persp
                        strength = depthFog * edgeFade * (0.36f + 0.38f * ndotl + foc * 0.50f + swDot * 0.34f + rip * 0.90f)
                    } else {
                        val hPow = sqrt(max(0.04f, hv))
                        dotRDp = (0.62f + 1.32f * hPow * (0.58f + 0.42f * min(1f, lit)) + foc * 0.24f + swDot * 0.26f + rip * 0.65f) * persp
                        strength = depthFog * edgeFade * (0.30f + 0.70f * hPow * (0.56f + 0.44f * min(1f, lit)) + foc * 0.24f + swDot * 0.28f + rip * 0.75f)
                    }
                    if (strength < 0.05f) continue

                    val sxPx = sxDp * density
                    val syPx = syDp * density
                    val rPx = max(0.45f, dotRDp) * density
                    val sClamped = min(1f, strength)

                    if (isFree) {
                        val mixAmt = swDot * 0.55f
                        val cr = freeDotR + (freeSweepTargetR - freeDotR) * mixAmt
                        val cg = freeDotG + (freeSweepTargetG - freeDotG) * mixAmt
                        val cb = freeDotB + (freeSweepTargetB - freeDotB) * mixAmt
                        val alpha = ((if (isDark) 0.16f else 0.20f) + sClamped * (if (isDark) 0.54f else 0.48f)) * (if (isDim) 0.22f else 1f)
                        dotPaint.color = packArgb(alpha, cr, cg, cb)
                        nc.drawCircle(sxPx, syPx, rPx, dotPaint)
                    } else {
                        val lowFirst = isLowSpace && oi == 0
                        val core = palette.roleColor(reading.roles[oi], lowFirst)
                        val crest = palette.roleCrest(reading.roles[oi], lowFirst)
                        val glow = palette.roleGlow(reading.roles[oi], lowFirst)

                        if (isDark && !isDim && ((hv > 0.48f && ndotl > 0.56f) || (swDot > 0.42f && hv > 0.22f)) && depth01 > 0.28f) {
                            val crestHalo = max(0f, (hv - 0.48f) * 0.24f) + swDot * 0.18f * (0.4f + 0.6f * hv)
                            val haloA = min(0.28f, crestHalo * depth01 * (1f + foc * 0.4f))
                            dotPaint.color = packArgb(haloA, glow.red, glow.green, glow.blue)
                            nc.drawCircle(sxPx, syPx, rPx * (2.3f + swDot * 0.6f), dotPaint)
                        }

                        val crestBase = (hv * ndotl + rip * 0.75f).coerceIn(0f, 1f)
                        val crestMix = min(0.88f, crestBase.pow(1.55f) * 0.65f + swDot * 0.52f)
                        val shade = if (isDark) (0.68f + 0.32f * min(1.12f, lit)) else (0.88f + 0.12f * min(1f, lit))
                        val cr = ((core.red + (crest.red - core.red) * crestMix) * shade).coerceIn(0f, 1f)
                        val cg = ((core.green + (crest.green - core.green) * crestMix) * shade).coerceIn(0f, 1f)
                        val cb = ((core.blue + (crest.blue - core.blue) * crestMix) * shade).coerceIn(0f, 1f)
                        val alpha = ((if (isDark) 0.20f else 0.24f) + sClamped * (if (isDark) 0.78f else 0.74f)) * (if (isDim) 0.18f else 1f)
                        dotPaint.color = packArgb(alpha, cr, cg, cb)
                        nc.drawCircle(sxPx, syPx, rPx, dotPaint)
                    }
                }
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun drawSphereAgsl(
        scope: DrawScope,
        shader: RuntimeShader,
        brush: ShaderBrush,
        scene: StorageOrbScene,
        reading: StorageOrbReading,
        palette: StorageOrbPalette,
        isLowSpace: Boolean,
        wDp: Float,
        hDp: Float,
        density: Float,
        cxDp: Float,
        sphereR: Float,
        sphereWorldCenterY: Float,
        screenOriginY: Float,
        camDist: Float,
        camYaw: Float,
        cY: Float,
        sY: Float,
        cP: Float,
        sP: Float,
        coreSxDp: Float,
        coreSyDp: Float,
        coreScreenRDp: Float,
        maxArcTheta: Float,
        rimRev: Float,
        sweepHead: Float,
        sweepEnv: Float,
        activeTapX: Float,
        activeTapY: Float,
        activeTapR: Float,
        activeTapA: Float,
        activeTapColor: Color
    ) {
        val isDark = palette.isDark
        val nUsed = reading.usedCount.coerceIn(0, StorageOrbScene.MAX_USED)
        var rolesHash = 0
        for (s in 0 until StorageOrbScene.MAX_USED) {
            val roleOrdinal = if (s < nUsed) reading.roles[s].ordinal else StorageCategory.Role.Cache.ordinal
            rolesHash = rolesHash * 31 + roleOrdinal
        }

        val shaderChanged = lastAgslShader !== shader
        if (shaderChanged || lastAgslW != wDp || lastAgslH != hDp) {
            lastAgslW = wDp
            lastAgslH = hDp
            shader.setFloatUniform("uRes", wDp, hDp)
        }
        if (shaderChanged || lastAgslDensity != density) {
            lastAgslDensity = density
            shader.setFloatUniform("uDensity", density)
        }
        if (shaderChanged || lastAgslPalette != palette) {
            shader.setFloatUniform("uDark", if (isDark) 1f else 0f)
            // Material You dynamic stage & optical sphere uniforms (follows the user's wallpaper on every theme!)
            shader.setFloatUniform("uBgFar", palette.bgFar.red, palette.bgFar.green, palette.bgFar.blue)
            shader.setFloatUniform("uBgNear", palette.bgNear.red, palette.bgNear.green, palette.bgNear.blue)
            shader.setFloatUniform("uSphereCore", palette.sphereCore.red, palette.sphereCore.green, palette.sphereCore.blue)
            shader.setFloatUniform("uSphereMid", palette.sphereMid.red, palette.sphereMid.green, palette.sphereMid.blue)
            shader.setFloatUniform("uSphereHi", palette.sphereHi.red, palette.sphereHi.green, palette.sphereHi.blue)
            shader.setFloatUniform("uSphereBounce", palette.sphereBounce.red, palette.sphereBounce.green, palette.sphereBounce.blue)
            shader.setFloatUniform("uSpecTint", palette.specTint.red, palette.specTint.green, palette.specTint.blue)
            shader.setFloatUniform("uAtmTint", palette.atmTint.red, palette.atmTint.green, palette.atmTint.blue)
            shader.setFloatUniform("uShadowTint", palette.shadowTint.red, palette.shadowTint.green, palette.shadowTint.blue)
            shader.setFloatUniform("uFloorTint", palette.floorTint.red, palette.floorTint.green, palette.floorTint.blue)
            shader.setFloatUniform("uFreeRim", palette.freeRim.red, palette.freeRim.green, palette.freeRim.blue)
        }
        val roleColorsChanged = shaderChanged ||
            lastAgslPalette != palette ||
            lastAgslLowSpace != isLowSpace ||
            lastAgslUsedCount != nUsed ||
            lastAgslRolesHash != rolesHash
        if (roleColorsChanged) {
            for (s in 0 until StorageOrbScene.MAX_USED) {
                val role = if (s < nUsed) reading.roles[s] else StorageCategory.Role.Cache
                val lowFirst = isLowSpace && s == 0
                val coreCol = palette.roleColor(role, lowFirst)
                val glowCol = palette.roleGlow(role, lowFirst)
                shader.setFloatUniform(COL_UNIFORMS[s], coreCol.red, coreCol.green, coreCol.blue)
                shader.setFloatUniform(GLOW_UNIFORMS[s], glowCol.red, glowCol.green, glowCol.blue)
            }
            lastAgslPalette = palette
            lastAgslLowSpace = isLowSpace
            lastAgslUsedCount = nUsed
            lastAgslRolesHash = rolesHash
        }
        lastAgslShader = shader

        shader.setFloatUniform("uCore", coreSxDp, coreSyDp, coreScreenRDp)
        shader.setFloatUniform("uCamYaw", camYaw)
        shader.setFloatUniform("uRimRev", rimRev)

        for (s in 0 until StorageOrbScene.MAX_USED) {
            shader.setFloatUniform(POOL_UNIFORMS[s], poolX[s], poolY[s], poolR[s], poolA[s])
        }

        if (sweepEnv > 0.01f && sweepHead in -0.18f..1.22f) {
            val uClamp = sweepHead.coerceIn(0f, 1f)
            val edgeFade = sin(((sweepHead + 0.18f) / 1.40f).coerceIn(0f, 1f) * PI.toFloat())
            sampleHorizonColor(uClamp, scene, reading, palette, isLowSpace, outColorRgb)
            val thetaS = (uClamp - 0.5f) * 2f * maxArcTheta
            val bx = sin(thetaS) * sphereR * 0.96f
            val by = sphereWorldCenterY + cos(thetaS) * sphereR * 0.96f
            val x1 = bx * cY
            val z1 = -bx * sY
            val y2 = by * cP - z1 * sP
            val z2 = by * sP + z1 * cP
            val pp = camDist / max(90f, camDist - z2)
            shader.setFloatUniform(
                "uSweep",
                cxDp + x1 * pp,
                screenOriginY - y2 * pp,
                edgeFade * sweepEnv * (if (isDark) 0.62f else 0.42f),
                coreScreenRDp * 0.56f
            )
            shader.setFloatUniform("uSweepCol", outColorRgb[0], outColorRgb[1], outColorRgb[2])

            val uTail = (sweepHead - 0.16f).coerceIn(0f, 1f)
            sampleHorizonColor(uTail, scene, reading, palette, isLowSpace, outColorRgb)
            val thetaT = (uTail - 0.5f) * 2f * maxArcTheta
            val bxt = sin(thetaT) * sphereR * 0.90f
            val byt = sphereWorldCenterY + cos(thetaT) * sphereR * 0.90f
            val xt1 = bxt * cY
            val zt1 = -bxt * sY
            val yt2 = byt * cP - zt1 * sP
            val zt2 = byt * sP + zt1 * cP
            val ppt = camDist / max(90f, camDist - zt2)
            shader.setFloatUniform(
                "uSweepTail",
                cxDp + xt1 * ppt,
                screenOriginY - yt2 * ppt,
                edgeFade * sweepEnv * (if (isDark) 0.52f else 0.34f),
                coreScreenRDp * 0.68f
            )
            shader.setFloatUniform("uSweepTailCol", outColorRgb[3], outColorRgb[4], outColorRgb[5])
        } else {
            shader.setFloatUniform("uSweep", 0f, 0f, 0f, 1f)
            shader.setFloatUniform("uSweepCol", 0f, 0f, 0f)
            shader.setFloatUniform("uSweepTail", 0f, 0f, 0f, 1f)
            shader.setFloatUniform("uSweepTailCol", 0f, 0f, 0f)
        }

        shader.setFloatUniform("uTapRip", activeTapX, activeTapY, activeTapR, activeTapA)
        shader.setFloatUniform("uTapCol", activeTapColor.red, activeTapColor.green, activeTapColor.blue)

        scope.drawRect(brush = brush)
    }

    /** Zero-per-frame-allocation cached Canvas fallback for Android 12 (API 31–32). */
    private fun drawSphereFallback(
        scope: DrawScope,
        reading: StorageOrbReading,
        palette: StorageOrbPalette,
        isLowSpace: Boolean,
        wDp: Float,
        hDp: Float,
        density: Float,
        coreSxDp: Float,
        coreSyDp: Float,
        coreScreenRDp: Float
    ) {
        val isDark = palette.isDark
        val coreSxPx = coreSxDp * density
        val coreSyPx = coreSyDp * density
        val coreRPx = max(1f, coreScreenRDp * density)
        var roleHash = reading.usedCount.toLong()
        for (i in 0 until reading.usedCount) {
            roleHash = roleHash * 31L + reading.roles[i].ordinal
        }
        val key = (wDp.toBits().toLong() shl 32) xor
            (hDp.toBits().toLong() and 0xFFFFFFFFL) xor
            (if (isDark) 0x101L else 0x202L) xor
            (if (isLowSpace) 0x404L else 0L) xor
            (roleHash shl 12) xor
            palette.apps.toArgb().toLong()

        if (key != cachedFallbackKey) {
            cachedFallbackKey = key
            fallbackBgPaint.shader = RadialGradient(
                scope.size.width * 0.5f,
                scope.size.height * 0.96f,
                max(scope.size.width * 0.85f, scope.size.height * 1.15f),
                intArrayOf(palette.bgNear.toArgb(), lerp(palette.bgNear, palette.bgFar, 0.55f).toArgb(), palette.bgFar.toArgb()),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
            fallbackDomePaint.shader = RadialGradient(
                coreSxPx - coreRPx * 0.24f,
                coreSyPx - coreRPx * 0.54f,
                coreRPx * 1.12f,
                intArrayOf(palette.sphereHi.toArgb(), palette.sphereMid.toArgb(), palette.sphereCore.toArgb()),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP
            )
            fallbackRimPaint.shader = RadialGradient(
                coreSxPx,
                coreSyPx,
                coreRPx,
                if (isDark) intArrayOf(0x00000000, palette.atmTint.copy(alpha = 0.12f).toArgb(), palette.specTint.copy(alpha = 0.34f).toArgb())
                else intArrayOf(0x00000000, Color.White.copy(alpha = 0.18f).toArgb(), Color.White.copy(alpha = 0.72f).toArgb()),
                floatArrayOf(0.76f, 0.94f, 1f),
                Shader.TileMode.CLAMP
            )
            for (s in 0 until StorageOrbScene.MAX_USED) {
                val role = if (s < reading.usedCount) reading.roles[s] else StorageCategory.Role.Cache
                val c = palette.roleColor(role, isLowSpace && s == 0)
                val g = palette.roleGlow(role, isLowSpace && s == 0)
                cachedPoolShaders[s] = RadialGradient(
                    0f,
                    0f,
                    1f,
                    intArrayOf(
                        c.copy(alpha = if (isDark) 0.42f else 0.24f).toArgb(),
                        g.copy(alpha = if (isDark) 0.16f else 0.08f).toArgb(),
                        0
                    ),
                    floatArrayOf(0f, 0.52f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
        }

        scope.drawIntoCanvas { canvas ->
            canvas.nativeCanvas.drawRect(0f, 0f, scope.size.width, scope.size.height, fallbackBgPaint)
        }

        fallbackClipPath.rewind()
        fallbackClipPath.addOval(
            Rect(
                left = coreSxPx - coreRPx,
                top = coreSyPx - coreRPx,
                right = coreSxPx + coreRPx,
                bottom = coreSyPx + coreRPx
            )
        )
        scope.clipPath(fallbackClipPath) {
            drawIntoCanvas { canvas ->
                val nc = canvas.nativeCanvas
                nc.drawRect(0f, 0f, size.width, size.height, fallbackDomePaint)
                for (s in 0 until reading.usedCount.coerceAtMost(StorageOrbScene.MAX_USED)) {
                    val sh = cachedPoolShaders[s] ?: continue
                    val alpha = poolA[s]
                    if (alpha <= 0.01f) continue
                    val radPx = max(1f, poolR[s] * density)
                    fallbackMatrix.setScale(radPx, radPx)
                    fallbackMatrix.postTranslate(poolX[s] * density, poolY[s] * density)
                    sh.setLocalMatrix(fallbackMatrix)
                    fallbackPoolPaint.shader = sh
                    fallbackPoolPaint.alpha = (alpha * 255f).roundToInt().coerceIn(0, 255)
                    nc.drawRect(0f, 0f, size.width, size.height, fallbackPoolPaint)
                }
                nc.drawRect(0f, 0f, size.width, size.height, fallbackRimPaint)
            }
        }
    }

    private fun sampleHorizonColor(
        uPos: Float,
        scene: StorageOrbScene,
        reading: StorageOrbReading,
        palette: StorageOrbPalette,
        isLowSpace: Boolean,
        out: FloatArray
    ) {
        val nUsed = reading.usedCount.coerceIn(0, StorageOrbScene.MAX_USED)
        val count = nUsed + 1
        var idxA = 0
        var idxB = 0
        var frac = 0f
        if (count <= 1 || uPos <= scene.segMid[0]) {
            idxA = 0
            idxB = 0
        } else if (uPos >= scene.segMid[count - 1]) {
            idxA = count - 1
            idxB = count - 1
        } else {
            for (i in 0 until count - 1) {
                val uA = scene.segMid[i]
                val uB = scene.segMid[i + 1]
                if (uPos <= uB) {
                    idxA = i
                    idxB = i + 1
                    val raw = ((uPos - uA) / max(0.001f, uB - uA)).coerceIn(0f, 1f)
                    frac = raw * raw * (3f - 2f * raw)
                    break
                }
            }
        }

        val freeCrest = palette.freeRim
        val freeGlow = if (palette.isDark) palette.atmTint else palette.systemOsGlow
        val cA = if (idxA < nUsed) palette.roleCrest(reading.roles[idxA], isLowSpace && idxA == 0) else freeCrest
        val gA = if (idxA < nUsed) palette.roleGlow(reading.roles[idxA], isLowSpace && idxA == 0) else freeGlow
        val cB = if (idxB < nUsed) palette.roleCrest(reading.roles[idxB], isLowSpace && idxB == 0) else freeCrest
        val gB = if (idxB < nUsed) palette.roleGlow(reading.roles[idxB], isLowSpace && idxB == 0) else freeGlow

        out[0] = cA.red + (cB.red - cA.red) * frac
        out[1] = cA.green + (cB.green - cA.green) * frac
        out[2] = cA.blue + (cB.blue - cA.blue) * frac
        out[3] = gA.red + (gB.red - gA.red) * frac
        out[4] = gA.green + (gB.green - gA.green) * frac
        out[5] = gA.blue + (gB.blue - gA.blue) * frac
    }

    private companion object {
        const val COLS = 64
        const val ROWS = 28
        const val CELL_COUNT = COLS * ROWS

        const val IDLE_CYCLE_PERIOD = 7.4f
        const val PRE_RIPPLE_DURATION = 3.7f
        const val SWEEP_START_S = 1.6f
        const val SWEEP_END_S = 6.7f

        val POOL_UNIFORMS = arrayOf("uPool0", "uPool1", "uPool2", "uPool3")
        val COL_UNIFORMS = arrayOf("uCol0", "uCol1", "uCol2", "uCol3")
        val GLOW_UNIFORMS = arrayOf("uGlow0", "uGlow1", "uGlow2", "uGlow3")

        fun packArgb(alpha: Float, r: Float, g: Float, b: Float): Int = AndroidColor.argb(
            (alpha.coerceIn(0f, 1f) * 255f + 0.5f).toInt(),
            (r.coerceIn(0f, 1f) * 255f + 0.5f).toInt(),
            (g.coerceIn(0f, 1f) * 255f + 0.5f).toInt(),
            (b.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
        )

        fun smoothWindow(t: Float, inSpan: Float, outSpan: Float): Float {
            val a = (t / inSpan).coerceIn(0f, 1f)
            val b = ((1f - t) / outSpan).coerceIn(0f, 1f)
            return (a * a * (3f - 2f * a)) * (b * b * (3f - 2f * b))
        }

        fun quinticEase(t: Float, skew: Float): Float {
            val s = t.coerceIn(0f, 1f).pow(skew)
            return s * s * s * (s * (s * 6f - 15f) + 10f)
        }

        fun geminiSweepKernel(u: Float, sweepHead: Float, sweepEnv: Float): Float {
            if (sweepEnv <= 0.001f) return 0f
            val d = sweepHead - u
            val sigma = if (d < 0f) 0.08f else 0.25f
            val x = d / sigma
            val x2 = x * x
            return if (x2 < 9.0f) exp(-x2) * sweepEnv else 0f
        }
    }
}

/**
 * Single-pass AGSL optical 3D sphere shader (Android 13–18 / SkSL + Robolectric-safe float-only uniforms).
 * Renders the studio backdrop, external aurora / elevation shadow, physically-shaded 3D obsidian crystal
 * (dark) or satin liquid-porcelain (light) sphere, dual orbit-responsive studio specular reflections,
 * internal glass caustic, chromatic Schlick Fresnel rim, traveling Gemini light sweep, and tap ripple.
 */
@Language("AGSL")
private const val AGSL_STORAGE_SPHERE = """
    uniform float2 uRes;
    uniform float uDensity;
    uniform float3 uCore;
    uniform float uDark;
    uniform float uCamYaw;
    uniform float uRimRev;

    uniform float3 uBgFar;
    uniform float3 uBgNear;
    uniform float3 uSphereCore;
    uniform float3 uSphereMid;
    uniform float3 uSphereHi;
    uniform float3 uSphereBounce;
    uniform float3 uSpecTint;
    uniform float3 uAtmTint;
    uniform float3 uShadowTint;
    uniform float3 uFloorTint;
    uniform float3 uFreeRim;

    uniform float4 uPool0;
    uniform float4 uPool1;
    uniform float4 uPool2;
    uniform float4 uPool3;
    uniform float3 uCol0;
    uniform float3 uCol1;
    uniform float3 uCol2;
    uniform float3 uCol3;
    uniform float3 uGlow0;
    uniform float3 uGlow1;
    uniform float3 uGlow2;
    uniform float3 uGlow3;

    uniform float4 uSweep;
    uniform float3 uSweepCol;
    uniform float4 uSweepTail;
    uniform float3 uSweepTailCol;

    uniform float4 uTapRip;
    uniform float3 uTapCol;

    float safeExp(float x) {
        return x < -20.0 ? 0.0 : exp(x);
    }

    float pow2(float x) { return x * x; }
    float pow4(float x) { float a = x * x; return a * a; }
    float pow8(float x) { float a = pow4(x); return a * a; }
    float pow16(float x) { float a = pow8(x); return a * a; }
    float pow32(float x) { float a = pow16(x); return a * a; }
    float pow64(float x) { float a = pow32(x); return a * a; }

    float3 evalPool(float2 p, float4 pool, float3 coreCol, float3 glowCol, float nz, float inside) {
        if (pool.w <= 0.001) return float3(0.0);
        float2 d = p - pool.xy;
        float r = max(1.0, pool.z);
        float dist2 = dot(d, d) / (r * r);
        float coreW = safeExp(-dist2 * 2.8);
        float haloW = safeExp(-dist2 * 0.95);
        float invNz = clamp(1.0 - nz, 0.0, 1.0);
        float curveNz = mix(invNz, sqrt(invNz), 0.30);
        float curve = mix(1.0, 0.56 + 0.44 * curveNz, inside);
        float3 c = mix(glowCol, coreCol, coreW * 0.72);
        float amt = (coreW * 0.72 + haloW * 0.34) * pool.w * curve;
        return c * amt;
    }

    half4 main(float2 fragCoord) {
        float2 fc = fragCoord / max(uDensity, 0.5);
        float2 delta = fc - uCore.xy;
        float R = max(1.0, uCore.z);
        float2 sp = float2(delta.x / R, -delta.y / R);
        float r2 = dot(sp, sp);
        float dist = sqrt(max(0.00001, r2));
        float aa = 1.35 / R;
        float insideMask = 1.0 - smoothstep(1.0 - aa, 1.0 + aa, dist);
        float floorFade = smoothstep(0.0, 38.0, uRes.y - fc.y);

        // 1. Dynamic Material You studio stage backdrop
        float2 bgNorm = (fc - float2(uRes.x * 0.5, uRes.y * 0.98)) / max(uRes.x * 0.85, uRes.y * 1.15);
        float bgDist = length(bgNorm);
        float3 darkBg = mix(uBgNear, uBgFar, smoothstep(0.0, 1.0, bgDist));
        float yGrad = clamp((uRes.y - fc.y) / max(1.0, uRes.y), 0.0, 1.0);
        float3 lightBg = mix(uBgNear, uBgFar, smoothstep(0.0, 0.92, yGrad));
        float vig = smoothstep(0.32, 1.15, length((fc - float2(uRes.x * 0.5, uRes.y * 0.62)) / max(1.0, uRes.x * 0.88)));
        lightBg = mix(lightBg, uShadowTint, vig * 0.12);
        float3 bg = mix(lightBg, darkBg, uDark);

        // External Spectrum-Shift horizon aurora mist
        float3 extAurora = float3(0.0);
        float2 extP = fc + float2(0.0, 10.0);
        extAurora += evalPool(extP, float4(uPool0.xy, uPool0.z * 1.25, uPool0.w), uCol0, uGlow0, 0.0, 0.0);
        extAurora += evalPool(extP, float4(uPool1.xy, uPool1.z * 1.25, uPool1.w), uCol1, uGlow1, 0.0, 0.0);
        extAurora += evalPool(extP, float4(uPool2.xy, uPool2.z * 1.25, uPool2.w), uCol2, uGlow2, 0.0, 0.0);
        extAurora += evalPool(extP, float4(uPool3.xy, uPool3.z * 1.25, uPool3.w), uCol3, uGlow3, 0.0, 0.0);

        float outD = max(0.0, dist - 1.0);
        float limbScatter = safeExp(-outD * 9.5) * uRimRev * smoothstep(-0.18, 0.38, sp.y);
        if (uDark > 0.5) {
            bg = 1.0 - (1.0 - bg) * (1.0 - clamp(extAurora * 0.50, 0.0, 0.82));
            bg += uAtmTint * limbScatter * 0.22 * floorFade;
        } else {
            float broadShadow = safeExp(-outD * 6.8) * (1.0 - smoothstep(-0.15, 1.02, sp.y));
            float midShadow   = safeExp(-outD * 14.0) * (1.0 - smoothstep(0.05, 0.98, sp.y));
            float contactAO   = safeExp(-outD * 32.0) * (1.0 - smoothstep(-0.10, 0.92, sp.y));
            float3 softShadow = mix(uBgNear, uShadowTint, 0.42);
            float3 midShCol   = mix(uBgNear, uShadowTint, 0.62);
            float3 deepAoCol  = mix(uBgNear, uShadowTint, 0.82);
            bg = mix(bg, softShadow, broadShadow * 0.30 * uRimRev);
            bg = mix(bg, midShCol, midShadow * 0.24 * uRimRev);
            bg = mix(bg, deepAoCol, contactAO * 0.26 * uRimRev);
            float extLen = length(extAurora);
            float3 extHue = extAurora / max(0.001, extLen);
            bg = mix(bg, mix(bg, extHue * 0.88 + float3(0.14), 0.42), clamp(extLen * 0.38, 0.0, 0.30));
        }

        // 2. Per-pixel physically-shaded 3D sphere interior (100% Material You derived, zero pow() underflow!)
        float nz = sqrt(max(0.0001, 1.0 - min(0.9999, r2)));
        float3 N = normalize(float3(sp.x, sp.y, nz));
        float3 V = float3(0.0, 0.0, 1.0);

        float cy = cos(-uCamYaw * 0.90);
        float sy = sin(-uCamYaw * 0.90);
        float3 LkeyRaw = normalize(float3(-0.36, 0.72, 0.59));
        float3 Lkey = normalize(float3(LkeyRaw.x * cy + LkeyRaw.z * sy, LkeyRaw.y, -LkeyRaw.x * sy + LkeyRaw.z * cy));
        float3 Hkey = normalize(Lkey + V);

        float3 LrimRaw = normalize(float3(0.62, 0.50, 0.60));
        float3 Lrim = normalize(float3(LrimRaw.x * cy + LrimRaw.z * sy, LrimRaw.y, -LrimRaw.x * sy + LrimRaw.z * cy));
        float3 Hrim = normalize(Lrim + V);

        float ndotl = clamp(dot(N, Lkey), 0.0, 1.0);
        float ndoth = clamp(dot(N, Hkey), 0.0, 1.0);
        float ndothRim = clamp(dot(N, Hrim), 0.0, 1.0);
        float invNz = clamp(1.0 - nz, 0.0, 1.0);
        float fresnelBroad = pow2(invNz);
        float fresnelCrisp = pow4(invNz) * invNz;
        float fresnelHair  = pow8(invNz) * pow4(invNz);
        float cArg = (nz - 0.42) / 0.16;
        float glassCaustic = safeExp(-(cArg * cArg)) * smoothstep(-0.10, 0.65, sp.y);

        float3 subLight = float3(0.0);
        subLight += evalPool(fc, uPool0, uCol0, uGlow0, nz, 1.0);
        subLight += evalPool(fc, uPool1, uCol1, uGlow1, nz, 1.0);
        subLight += evalPool(fc, uPool2, uCol2, uGlow2, nz, 1.0);
        subLight += evalPool(fc, uPool3, uCol3, uGlow3, nz, 1.0);

        float3 sweepLight = float3(0.0);
        float sweepCatch = 0.0;
        if (uSweep.z > 0.002) {
            float2 ds = fc - uSweep.xy;
            float sr = max(1.0, uSweep.w);
            float d2s = dot(ds, ds) / (sr * sr);
            float swCore = safeExp(-d2s * 3.4);
            float swWide = safeExp(-d2s * 1.15);
            sweepLight += uSweepCol * (swCore * 0.66 + swWide * 0.28) * uSweep.z;
            sweepCatch = swCore * uSweep.z;

            float2 dt = fc - uSweepTail.xy;
            float tr = max(1.0, uSweepTail.w);
            float d2t = dot(dt, dt) / (tr * tr);
            sweepLight += uSweepTailCol * safeExp(-d2t * 1.4) * uSweepTail.z * 0.46;
        }

        float uHoriz = clamp(sp.x * 0.5 + 0.5, 0.0, 1.0);
        float3 rimHue = mix(uCol0, uCol1, smoothstep(0.16, 0.40, uHoriz));
        rimHue = mix(rimHue, uCol2, smoothstep(0.42, 0.62, uHoriz));
        rimHue = mix(rimHue, uFreeRim, smoothstep(0.66, 0.84, uHoriz));

        float zArg = (sp.x + 0.08) / 0.44;
        float zenithSoft = 1.0 - 0.62 * safeExp(-(zArg * zArg)) * smoothstep(0.52, 0.98, sp.y);
        float upperArcMask = smoothstep(-0.22, 0.24, sp.y);

        float3 sphereCol;
        if (uDark > 0.5) {
            float domeShade = ndotl * sqrt(ndotl);
            sphereCol = mix(uSphereCore, uSphereMid, smoothstep(0.06, 0.76, domeShade));
            sphereCol = mix(sphereCol, uSphereHi, smoothstep(0.42, 0.98, domeShade) * 0.62);

            float coreAbyss = (1.0 - smoothstep(0.10, 0.90, dist)) * (1.0 - smoothstep(-0.35, 0.52, sp.y));
            sphereCol *= (1.0 - 0.68 * coreAbyss);

            float3 Hsoft = normalize(normalize(float3(-0.24 * cy + 0.50 * sy, 0.85, 0.48 * cy)) + V);
            float ndothSoft = clamp(dot(N, Hsoft), 0.0, 1.0);
            float softSpec  = pow16(ndothSoft) * pow4(ndothSoft) * 0.11;
            float crispSpec = pow64(ndoth) * 0.18;
            float rightSpec = pow32(ndothRim) * pow16(ndothRim) * 0.10;
            sphereCol += uSpecTint * (softSpec + crispSpec + rightSpec) * uRimRev;

            sphereCol += mix(rimHue, uSpecTint, 0.36) * glassCaustic * 0.070 * uRimRev;

            float3 internalEnergy = subLight * 0.72 + sweepLight * 0.64;
            sphereCol = 1.0 - (1.0 - sphereCol) * (1.0 - clamp(internalEnergy, 0.0, 0.88));

            float3 fresnelColor = mix(rimHue, uSpecTint, 0.28);
            float rimStrength = (fresnelBroad * 0.08 + fresnelCrisp * 0.28 + fresnelHair * 0.60) * zenithSoft * upperArcMask * uRimRev * floorFade;
            sphereCol += fresnelColor * rimStrength;

            sphereCol += uSweepCol * (fresnelCrisp * 0.56 + fresnelHair * 0.88) * sweepCatch * upperArcMask * floorFade;

            sphereCol = mix(uFloorTint, sphereCol, mix(0.24, 1.0, floorFade));
        } else {
            float3 satinUpper = mix(uSphereMid, uSphereHi, 0.62);
            float diff = mix(ndotl, sqrt(ndotl), 0.08);
            sphereCol = mix(uSphereCore, uSphereMid, smoothstep(0.04, 0.46, diff));
            sphereCol = mix(sphereCol, satinUpper, smoothstep(0.42, 0.78, diff));
            sphereCol = mix(sphereCol, uSphereHi, smoothstep(0.74, 0.99, diff));

            float lowerDepth = (1.0 - smoothstep(0.18, 0.86, dist)) * (1.0 - smoothstep(-0.35, 0.42, sp.y));
            sphereCol = mix(sphereCol, uSphereCore, lowerDepth * 0.24);

            float bounceLight = pow2(invNz) * (1.0 - smoothstep(-0.35, 0.50, sp.y));
            sphereCol = mix(sphereCol, uSphereBounce, bounceLight * 0.68);

            float3 Hsoft = normalize(normalize(float3(-0.24 * cy + 0.50 * sy, 0.84, 0.50 * cy)) + V);
            float ndothSoft = clamp(dot(N, Hsoft), 0.0, 1.0);
            float softSpec = pow16(ndothSoft) * pow2(ndothSoft) * 0.34;
            float p32 = pow32(ndoth);
            float p64 = p32 * p32;
            float crispSpec = p32 * pow16(ndoth) * 0.52 + p64 * p64 * 0.35;
            float rightSpec = pow32(ndothRim) * pow16(ndothRim) * 0.24;
            sphereCol = mix(sphereCol, float3(1.0), clamp((softSpec + crispSpec + rightSpec) * uRimRev, 0.0, 0.95));

            sphereCol = mix(sphereCol, float3(1.0), glassCaustic * 0.22 * uRimRev);

            float subLen = length(subLight);
            if (subLen > 0.001) {
                float3 subHue = subLight / subLen;
                float subStrength = clamp(subLen * 0.50, 0.0, 0.40);
                sphereCol = mix(sphereCol, mix(sphereCol, subHue * 0.90 + float3(0.08), 0.64), subStrength);
            }

            float swLen = length(sweepLight);
            if (swLen > 0.001) {
                float3 swHue = sweepLight / swLen;
                float swStrength = clamp(swLen * 0.54, 0.0, 0.36);
                sphereCol = mix(sphereCol, mix(sphereCol, swHue * 0.90 + float3(0.10), 0.66), swStrength);
            }

            float3 lightRimCol = mix(rimHue * 0.35 + float3(0.65), float3(1.0), 0.78);
            float lRim = (fresnelCrisp * 0.46 + fresnelHair * 0.95) * zenithSoft * upperArcMask * uRimRev * floorFade;
            sphereCol = mix(sphereCol, lightRimCol, clamp(lRim, 0.0, 0.94));

            float shadedEdge = fresnelHair * (1.0 - smoothstep(-0.15, 0.85, sp.y)) * smoothstep(-0.55, 0.70, sp.x) * floorFade;
            sphereCol = mix(sphereCol, uShadowTint, shadedEdge * 0.36);

            sphereCol = mix(uFloorTint, sphereCol, mix(0.32, 1.0, floorFade));
        }

        if (uTapRip.w > 0.002) {
            float rd = length(fc - uTapRip.xy) / max(1.0, uTapRip.z);
            float rArg = (rd - 0.88) / 0.11;
            float ring = safeExp(-(rArg * rArg)) * smoothstep(0.25, 0.75, rd) * (1.0 - smoothstep(0.95, 1.04, rd));
            float rAlpha = ring * uTapRip.w;
            if (uDark > 0.5) {
                sphereCol += uTapCol * rAlpha;
            } else {
                sphereCol = mix(sphereCol, uTapCol, clamp(rAlpha * 0.72, 0.0, 0.65));
            }
        }

        float3 finalCol = mix(bg, sphereCol, insideMask);
        return half4(clamp(finalCol, 0.0, 1.0), 1.0);
    }
"""

internal fun formatStorageGbPrecise(gb: Double): String =
    String.format(java.util.Locale.US, "%.1f", gb.coerceAtLeast(0.0))

internal fun formatStorageTierGb(gb: Double): String {
    val rounded = gb.roundToInt()
    return if (abs(gb - rounded) < 0.2 || gb >= 100.0) "$rounded GB" else "${formatStorageGbPrecise(gb)} GB"
}

internal fun formatStorageCategorySize(gb: Double): String = when {
    gb < 0.1 -> "${(gb * 1000.0).roundToInt().coerceAtLeast(0)} MB"
    gb < 1.0 -> "${(gb * 1000.0).roundToInt()} MB"
    else -> "${formatStorageGbPrecise(gb)} GB"
}
