package com.pixel.intelligentsearch.feature.search.today

import android.Manifest
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.pixel.intelligentsearch.core.haptics.PixelHapticEngine
import com.pixel.intelligentsearch.core.system.ActiveModeSession
import com.pixel.intelligentsearch.core.system.CompoundModeKind
import com.pixel.intelligentsearch.core.system.openSettingsPageToGrant
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import com.pixel.intelligentsearch.core.util.findActivity
import com.pixel.intelligentsearch.di.appEntryPoint
import com.pixel.intelligentsearch.feature.search.today.cards.shape.CardType
import com.pixel.intelligentsearch.feature.settings.bouncyClickable
import com.pixel.intelligentsearch.feature.settings.declinedForGood
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin

/*
 * Material 3 Expressive Ambient Focus Dial for Discover by NG Designs.
 *
 * Shares MaterialDialEngine's chamfered bezel, viewport-gated zero-wakeup idle architecture, and
 * zero-alloc Canvas rendering. Twist the bezel to dial Focus length (10-90 min with 5-minute haptic
 * detents), tap the dome or Start button to engage CompoundModeManager with atomic pre-mode snapshot
 * & Android 16-18 Live Updates sync, yield drags cleanly to page scroll while active, and show a
 * 1-line Catch-Up recap when the session completes or ends early.
 */

private const val FOCUS_MIN_MINUTES = 10f
private const val FOCUS_MAX_MINUTES = 90f
private const val FOCUS_SPAN_MINUTES = FOCUS_MAX_MINUTES - FOCUS_MIN_MINUTES
private val ANCHOR_MINUTES = intArrayOf(15, 25, 45, 60)
private val ANCHOR_LABELS = arrayOf("15", "25", "45", "60")

private fun snappedFocusMinutes(minutes: Float): Int =
    ((minutes / 5f).roundToInt() * 5).coerceIn(10, 90)

private class FocusDialController(initialMinutes: Float = 25f) {
    var targetMinutes = initialMinutes.coerceIn(FOCUS_MIN_MINUTES, FOCUS_MAX_MINUTES)
    var displayMinutes = targetMinutes
    var velMinutes = 0f
    var bezelAngle = 0f
    var turnEnergy = 0f
    var dragging = false
    var lastDetentMin = snappedFocusMinutes(targetMinutes)
    var breathPhase = 0f
    val readoutVersion = mutableIntStateOf(0)
    private val wakeSignal = Channel<Unit>(Channel.CONFLATED)

    val needsSpringLoop: Boolean
        get() = dragging || abs(targetMinutes - displayMinutes) > 0.08f || abs(velMinutes) > 0.1f || turnEnergy > 0.015f

    fun wake() { wakeSignal.trySend(Unit) }
    suspend fun awaitWake() { wakeSignal.receive() }

    fun snapStatic() {
        displayMinutes = targetMinutes
        velMinutes = 0f
        turnEnergy = 0f
    }

    fun step(dtSec: Float, staticMode: Boolean, animateBreath: Boolean): Boolean {
        val dt = dtSec.coerceIn(0.001f, 0.05f)
        if (staticMode) {
            snapStatic()
            return false
        }
        val force = (targetMinutes - displayMinutes) * 205f - velMinutes * 25f
        velMinutes += force * dt
        displayMinutes = (displayMinutes + velMinutes * dt).coerceIn(FOCUS_MIN_MINUTES, FOCUS_MAX_MINUTES)
        turnEnergy *= exp(-dt * 5.2f)
        if (animateBreath) {
            breathPhase = (breathPhase + dt * 1.45f) % DIAL_TAU
        }
        return needsSpringLoop || animateBreath
    }
}

private class FocusDialCanvasRenderer(baseTypeface: Typeface) {
    private val bezelCache = MaterialDialBezelCache()
    private val ovalRect = RectF()
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val boldTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = baseTypeface
        fontVariationSettings = "'wght' 700, 'wdth' 100, 'slnt' 0, 'GRAD' 0, 'ROND' 0"
    }
    private val mediumTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = baseTypeface
        fontVariationSettings = "'wght' 500, 'wdth' 100, 'slnt' 0, 'GRAD' 0, 'ROND' 0"
    }
    private val regularTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = baseTypeface
        fontVariationSettings = "'wght' 400, 'wdth' 100, 'slnt' 0, 'GRAD' 0, 'ROND' 0"
    }
    private var cachedHaloCx = Float.NaN
    private var cachedHaloCy = Float.NaN
    private var cachedHaloRadius = 0f
    private var cachedHaloColor = 0
    private var cachedSec = -1
    private var cachedTimeText = "0:00"
    private var cachedMins = -1
    private var cachedMinsText = "25"

    fun draw(
        canvas: android.graphics.Canvas,
        width: Float,
        height: Float,
        palette: MaterialDialPalette,
        controller: FocusDialController,
        session: ActiveModeSession?,
        nowMs: Long,
        animateBreath: Boolean,
        compact: Boolean
    ) {
        val cx = width * 0.5f
        val cy = height * 0.5f
        val domeR = bezelCache.drawBezelAndDome(canvas, width, height, palette, controller.bezelAngle, controller.turnEnergy)

        // Subtle calm breathing halo inside dome while Focus is active (0 per-frame Shader allocations!)
        val haloR = domeR * 0.86f
        val haloColor = palette.primary
        if (cachedHaloCx != cx || cachedHaloCy != cy || cachedHaloRadius != haloR || cachedHaloColor != haloColor) {
            cachedHaloCx = cx
            cachedHaloCy = cy
            cachedHaloRadius = haloR
            cachedHaloColor = haloColor
            haloPaint.shader = RadialGradient(
                cx, cy, haloR,
                intArrayOf(haloColor.withAlphaFloat(0.24f), 0x00000000),
                floatArrayOf(0.12f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        val breathAlpha = when {
            session != null && animateBreath -> 0.55f + 0.45f * (0.5f + 0.5f * sin(controller.breathPhase))
            session != null -> 0.72f
            else -> 0.22f
        }
        haloPaint.alpha = (breathAlpha * 255f).toInt().coerceIn(0, 255)
        canvas.drawCircle(cx, cy, haloR, haloPaint)

        // Track ring
        val trackR = domeR * 0.80f
        val strokeW = (domeR * 0.055f).coerceAtLeast(4f)
        ovalRect.set(cx - trackR, cy - trackR, cx + trackR, cy + trackR)
        trackPaint.color = palette.trackMuted
        trackPaint.strokeWidth = strokeW
        canvas.drawArc(ovalRect, DIAL_ARC_START_DEG, DIAL_ARC_SPAN_DEG, false, trackPaint)

        // 5-minute ticks from 10 to 90
        for (m in 10..90 step 5) {
            val frac = (m - FOCUS_MIN_MINUTES) / FOCUS_SPAN_MINUTES
            val a = dialFractionToAngleRad(frac)
            val major = m == 15 || m == 25 || m == 45 || m == 60 || m == 90
            val r0 = trackR - domeR * (if (major) 0.072f else 0.048f)
            val r1 = trackR - domeR * 0.028f
            trackPaint.strokeWidth = if (major) (domeR * 0.011f).coerceAtLeast(1.8f) else (domeR * 0.006f).coerceAtLeast(1.1f)
            trackPaint.color = palette.inkSub.withAlphaFloat(if (major) 0.44f else 0.20f)
            canvas.drawLine(dialPointX(cx, r0, a), dialPointY(cy, r0, a), dialPointX(cx, r1, a), dialPointY(cy, r1, a), trackPaint)
        }

        // Static anchor numerals at 15, 25, 45, 60 (zero per-frame allocations)
        if (!compact) {
            mediumTextPaint.textSize = domeR * 0.068f
            mediumTextPaint.color = palette.inkSub.withAlphaFloat(0.85f)
            val lr = trackR - domeR * 0.145f
            val yOff = mediumTextPaint.textSize * 0.35f
            for (i in ANCHOR_MINUTES.indices) {
                val frac = (ANCHOR_MINUTES[i] - FOCUS_MIN_MINUTES) / FOCUS_SPAN_MINUTES
                val a = dialFractionToAngleRad(frac)
                canvas.drawText(ANCHOR_LABELS[i], dialPointX(cx, lr, a), dialPointY(cy, lr, a) + yOff, mediumTextPaint)
            }
        }

        // Active progress arc (draining when focusing, dialing when setting up)
        val remainingMs = session?.let { (it.endsAtMs - nowMs).coerceAtLeast(0L) } ?: 0L
        val frac = if (session != null) {
            (remainingMs.toFloat() / session.totalDurationMs.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)
        } else {
            ((controller.displayMinutes - FOCUS_MIN_MINUTES) / FOCUS_SPAN_MINUTES).coerceIn(0f, 1f)
        }
        val sweepDeg = (frac * DIAL_ARC_SPAN_DEG).coerceAtLeast(2f)
        trackPaint.color = palette.primary
        trackPaint.strokeWidth = strokeW * 1.12f
        canvas.drawArc(ovalRect, DIAL_ARC_START_DEG, sweepDeg, false, trackPaint)

        // Thumb
        val endA = dialFractionToAngleRad(frac)
        val tx = dialPointX(cx, trackR, endA)
        val ty = dialPointY(cy, trackR, endA)
        val thumbR = domeR * (0.048f + controller.turnEnergy * 0.011f)
        fillPaint.color = palette.primary
        canvas.drawCircle(tx, ty, thumbR, fillPaint)
        fillPaint.color = palette.onPrimary
        canvas.drawCircle(tx, ty, thumbR * 0.42f, fillPaint)

        // Center dome typography
        boldTextPaint.textSize = domeR * (if (compact) 0.11f else 0.088f)
        boldTextPaint.color = palette.primary
        val topLabel = when (session?.kind) {
            CompoundModeKind.FOCUS -> "Focus"
            CompoundModeKind.BEDTIME -> "Bedtime"
            CompoundModeKind.COMMUTE -> "Commute"
            null -> "Focus"
        }
        canvas.drawText(topLabel, cx, cy - domeR * 0.28f, boldTextPaint)

        val mainText = if (session != null) {
            val totalSec = (remainingMs / 1000L).toInt().coerceAtLeast(0)
            if (totalSec != cachedSec) {
                cachedSec = totalSec
                cachedTimeText = String.format(Locale.US, "%d:%02d", totalSec / 60, totalSec % 60)
            }
            cachedTimeText
        } else {
            val m = controller.displayMinutes.roundToInt()
            if (m != cachedMins) {
                cachedMins = m
                cachedMinsText = m.toString()
            }
            cachedMinsText
        }
        mediumTextPaint.textSize = domeR * (if (compact) 0.30f else if (session != null) 0.28f else 0.36f)
        mediumTextPaint.color = palette.inkMain
        canvas.drawText(mainText, cx, cy + domeR * 0.08f, mediumTextPaint)

        if (!compact) {
            regularTextPaint.textSize = domeR * 0.086f
            regularTextPaint.color = palette.inkSub
            canvas.drawText(
                if (session != null) "Tap dome to end & restore" else "minutes · tap dome to start",
                cx,
                cy + domeR * 0.30f,
                regularTextPaint
            )
        }
    }
}

private fun formatMinutesLeftSpoken(label: String, minsLeft: Int): String =
    if (minsLeft == 1) "$label active, 1 minute left" else "$label active, $minsLeft minutes left"

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FocusDialCard(
    editing: Boolean = false,
    onEditDiscover: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val view = LocalView.current
    val scheme = MaterialTheme.colorScheme
    val palette = remember(scheme) { materialDialPalette(scheme) }
    val power = rememberDialPowerPolicy()
    val overlayLock = LocalOverlayGestureLock.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val containerSize = LocalWindowInfo.current.containerSize

    val modeManager = remember(context) { context.appEntryPoint.compoundModeManager() }
    val activeSession by modeManager.activeSession.collectAsStateWithLifecycle()
    val lastRecap by modeManager.lastRecap.collectAsStateWithLifecycle()
    val optionsByKind by modeManager.optionsByKind.collectAsStateWithLifecycle()
    val options = optionsByKind[CompoundModeKind.FOCUS] ?: modeManager.optionsFor(CompoundModeKind.FOCUS)

    var dndOk by remember(modeManager) { mutableStateOf(modeManager.hasDndAccess()) }
    var dimOk by remember(modeManager) { mutableStateOf(modeManager.canAdjustBrightness()) }
    var notifOk by remember(modeManager) { mutableStateOf(modeManager.canPostLiveUpdates()) }

    val controller = remember { FocusDialController(25f) }
    val renderer = remember(context) { FocusDialCanvasRenderer(CardType.typeface(context)) }
    val frameTick = remember { mutableIntStateOf(0) }
    val nowMsState = remember { mutableLongStateOf(System.currentTimeMillis()) }
    var activeMinutesLeft by remember { mutableIntStateOf(1) }
    var onScreen by remember { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner, modeManager) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                dndOk = modeManager.hasDndAccess()
                dimOk = modeManager.canAdjustBrightness()
                notifOk = modeManager.canPostLiveUpdates()
                modeManager.reconcileNow()
                val now = System.currentTimeMillis()
                nowMsState.longValue = now
                activeSession?.let { s ->
                    activeMinutesLeft = ceil((s.endsAtMs - now).coerceAtLeast(0L) / 60_000.0).toInt().coerceAtLeast(1)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var notifRationaleBefore by remember { mutableStateOf(false) }
    val notifPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        val ok = granted || modeManager.canPostLiveUpdates()
        notifOk = ok
        if (ok) {
            modeManager.updateOptions(CompoundModeKind.FOCUS) { it.copy(showLiveUpdate = true) }
        } else {
            val activity = context.findActivity()
            if (activity != null && declinedForGood(activity, Manifest.permission.POST_NOTIFICATIONS, notifRationaleBefore)) {
                openSettingsPageToGrant(context, modeManager.notificationSettingsIntent())
            }
        }
    }

    LaunchedEffect(activeSession?.startedAtMs, activeSession?.endsAtMs) {
        val session = activeSession ?: return@LaunchedEffect
        val now = System.currentTimeMillis()
        nowMsState.longValue = now
        activeMinutesLeft = ceil((session.endsAtMs - now).coerceAtLeast(0L) / 60_000.0).toInt().coerceAtLeast(1)
        frameTick.intValue++
    }

    val animateBreath = activeSession != null && !editing && !power.staticMode && !power.lowPower

    // Keep live countdown clock accurate ONLY while on-screen, not editing/covered, and active (zero idle wakeups!)
    LaunchedEffect(lifecycleOwner, activeSession, onScreen, editing) {
        val session = activeSession ?: return@LaunchedEffect
        if (!onScreen || editing) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (isActive) {
                val now = System.currentTimeMillis()
                nowMsState.longValue = now
                val mins = ceil((session.endsAtMs - now).coerceAtLeast(0L) / 60_000.0).toInt().coerceAtLeast(1)
                if (activeMinutesLeft != mins) activeMinutesLeft = mins
                frameTick.intValue++
                if (now >= session.endsAtMs) {
                    modeManager.reconcileNow()
                    break
                }
                delay(1000L)
            }
        }
    }

    LaunchedEffect(lifecycleOwner, controller, onScreen, animateBreath, power.staticMode, power.lowPower) {
        if (!onScreen) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (isActive) {
                if (!controller.needsSpringLoop && !animateBreath) {
                    controller.awaitWake()
                    continue
                }
                if (power.staticMode) {
                    controller.snapStatic()
                    frameTick.intValue++
                    controller.awaitWake()
                    continue
                }
                var prevNs = 0L
                while (isActive && (controller.needsSpringLoop || animateBreath)) {
                    val keepGoing = withFrameNanos { ns ->
                        val dt = if (prevNs == 0L) 0.016f else ((ns - prevNs) / 1_000_000_000f)
                        prevNs = ns
                        val cont = controller.step(dt, staticMode = false, animateBreath = animateBreath)
                        frameTick.intValue++
                        cont
                    }
                    if (!keepGoing) break
                    // Calm breathing halo runs at LTPO-friendly ~28fps; bezel turns stay full 120Hz (30Hz in lowPower)!
                    if (power.lowPower || !controller.needsSpringLoop) delay(36L)
                }
            }
        }
    }

    // Read discrete readoutVersion so Compose updates selectedMins strictly on 5m detents / preset taps (never 120Hz)
    @Suppress("UNUSED_VARIABLE")
    val readoutVer = controller.readoutVersion.intValue
    val selectedMins = snappedFocusMinutes(controller.targetMinutes)

    fun toggleStartOrEnd(fromCanvasTap: Boolean = false) {
        val current = activeSession
        if (current != null) {
            modeManager.endActiveMode(completed = false)
            if (fromCanvasTap) PixelHapticEngine.get(context).performFanLand(view)
        } else {
            val mins = snappedFocusMinutes(controller.targetMinutes)
            controller.targetMinutes = mins.toFloat()
            controller.readoutVersion.intValue++
            modeManager.startMode(
                kind = CompoundModeKind.FOCUS,
                durationMinutes = mins,
                options = null,
                accentArgb = scheme.primary.toArgb()
            )
            nowMsState.longValue = System.currentTimeMillis()
            activeMinutesLeft = mins
            if (fromCanvasTap) PixelHapticEngine.get(context).performFanLand(view)
            controller.wake()
        }
    }

    val spokenState = activeSession?.let { formatMinutesLeftSpoken(it.kind.label, activeMinutesLeft) }
        ?: "$selectedMins minutes ready"

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .onGloballyPositioned { coords ->
                val vis = coords.isInViewport(containerSize)
                if (onScreen != vis) onScreen = vis
            }
            .clip(RoundedCornerShape(28.dp))
            .background(scheme.surfaceContainer.copy(alpha = CARD_ALPHA))
            .padding(16.dp)
            .semantics(mergeDescendants = false) {
                contentDescription = "Ambient focus dial"
                stateDescription = spokenState
                customActions = buildList {
                    if (activeSession == null) {
                        add(CustomAccessibilityAction("Add 5 minutes") {
                            val next = (snappedFocusMinutes(controller.targetMinutes) + 5).coerceAtMost(90)
                            controller.targetMinutes = next.toFloat()
                            controller.lastDetentMin = next
                            controller.readoutVersion.intValue++
                            controller.wake()
                            true
                        })
                        add(CustomAccessibilityAction("Subtract 5 minutes") {
                            val next = (snappedFocusMinutes(controller.targetMinutes) - 5).coerceAtLeast(10)
                            controller.targetMinutes = next.toFloat()
                            controller.lastDetentMin = next
                            controller.readoutVersion.intValue++
                            controller.wake()
                            true
                        })
                    }
                    add(CustomAccessibilityAction(if (activeSession != null) "End focus and restore" else "Start $selectedMins minute focus") {
                        toggleStartOrEnd()
                        true
                    })
                    if (onEditDiscover != null) {
                        add(CustomAccessibilityAction("Edit Discover") { onEditDiscover(); true })
                    }
                }
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = 264.dp)
                .fillMaxWidth()
                .aspectRatio(1f)
                .materialDialRotaryGesture(
                    enabled = !editing,
                    overlayLock = overlayLock,
                    canDrag = activeSession == null,
                    onTurnStart = {
                        controller.dragging = true
                        controller.wake()
                    },
                    onTurnDelta = { deltaRad ->
                        if (activeSession != null) return@materialDialRotaryGesture
                        controller.bezelAngle += deltaRad
                        controller.targetMinutes = (controller.targetMinutes + (deltaRad / DIAL_ARC_SPAN_RAD) * FOCUS_SPAN_MINUTES * 1.35f)
                            .coerceIn(FOCUS_MIN_MINUTES, FOCUS_MAX_MINUTES)
                        controller.turnEnergy = (controller.turnEnergy + abs(deltaRad) * 2.1f).coerceAtMost(1f)
                        val snapped = snappedFocusMinutes(controller.targetMinutes)
                        if (snapped != controller.lastDetentMin) {
                            controller.lastDetentMin = snapped
                            PixelHapticEngine.get(context).performFanPass(view)
                            controller.readoutVersion.intValue++
                        }
                        controller.wake()
                    },
                    onTurnEnd = {
                        controller.dragging = false
                        if (activeSession == null) {
                            controller.targetMinutes = snappedFocusMinutes(controller.targetMinutes).toFloat()
                        }
                        controller.readoutVersion.intValue++
                        controller.wake()
                    },
                    onCenterTap = { toggleStartOrEnd(fromCanvasTap = true) }
                )
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                // Read per-second and physics ticks strictly inside DrawScope (zero 120Hz or 1Hz card recompositions!)
                @Suppress("UNUSED_EXPRESSION")
                frameTick.intValue
                val now = nowMsState.longValue
                drawIntoCanvas { canvas ->
                    renderer.draw(
                        canvas = canvas.nativeCanvas,
                        width = size.width,
                        height = size.height,
                        palette = palette,
                        controller = controller,
                        session = activeSession,
                        nowMs = now,
                        animateBreath = animateBreath,
                        compact = false
                    )
                }
            }
        }

        // Self-learning toggle chips (remembered automatically across Search & Discover)
        if (activeSession == null) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                DialPillButton(
                    label = if (dndOk) "Do Not Disturb" else "Allow DND",
                    icon = Symbols.Outlined.DoNotDisturbOn,
                    toggledOn = if (dndOk) options.enableDnd else null
                ) {
                    if (!dndOk) {
                        openSettingsPageToGrant(context, modeManager.dndAccessIntent())
                    } else {
                        modeManager.updateOptions(CompoundModeKind.FOCUS) { it.copy(enableDnd = !it.enableDnd) }
                    }
                }
                DialPillButton(
                    label = if (dimOk) "Dim screen" else "Allow dim",
                    icon = Symbols.Outlined.BrightnessMedium,
                    toggledOn = if (dimOk) options.dimScreen else null
                ) {
                    if (!dimOk) {
                        openSettingsPageToGrant(context, modeManager.writeSettingsIntent())
                    } else {
                        modeManager.updateOptions(CompoundModeKind.FOCUS) { it.copy(dimScreen = !it.dimScreen) }
                    }
                }
                DialPillButton(
                    label = if (notifOk) "Live pill" else "Allow pill",
                    icon = Symbols.Outlined.Notifications,
                    toggledOn = if (notifOk) options.showLiveUpdate else null
                ) {
                    if (!notifOk) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            val hostActivity = context.findActivity()
                            notifRationaleBefore = hostActivity
                                ?.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS) == true
                            if (hostActivity == null) {
                                DiscoverOverlayService.pendingOverlayLeaveBy = null
                                DiscoverOverlayService.pendingOverlayNotifOrigin = DiscoverOverlayService.NOTIF_ORIGIN_FOCUS
                            }
                            try {
                                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } finally {
                                DiscoverOverlayService.pendingOverlayNotifOrigin = null
                                DiscoverOverlayService.pendingOverlayLeaveBy = null
                            }
                        } else {
                            openSettingsPageToGrant(context, modeManager.notificationSettingsIntent())
                        }
                    } else {
                        modeManager.updateOptions(CompoundModeKind.FOCUS) { it.copy(showLiveUpdate = !it.showLiveUpdate) }
                    }
                }
            }
        }

        // Primary action controls
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            DialPillButton(
                label = if (activeSession != null) "End & restore" else "Start ${selectedMins}m Focus",
                icon = if (activeSession != null) Symbols.Filled.Close else Symbols.Filled.PlayArrow,
                emphasized = true
            ) { toggleStartOrEnd() }

            if (activeSession != null) {
                DialPillButton(label = "+5m") {
                    modeManager.extendActiveMode(5, accentArgb = scheme.primary.toArgb())
                    nowMsState.longValue = System.currentTimeMillis()
                }
            } else {
                for (preset in ANCHOR_MINUTES) {
                    if (preset != selectedMins) {
                        DialPillButton(label = "${preset}m") {
                            controller.targetMinutes = preset.toFloat()
                            controller.lastDetentMin = preset
                            controller.readoutVersion.intValue++
                            controller.wake()
                        }
                    }
                }
            }
        }

        // 1-line atomic restore & Catch-Up recap
        AnimatedVisibility(visible = lastRecap != null && activeSession == null) {
            lastRecap?.let { recap ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(scheme.secondaryContainer.copy(alpha = 0.78f))
                        .bouncyClickable(shape = RoundedCornerShape(16.dp)) { modeManager.dismissRecap() }
                        .semantics { liveRegion = LiveRegionMode.Polite }
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = recap.summary,
                        style = MaterialTheme.typography.labelMedium,
                        color = scheme.onSecondaryContainer,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
internal fun FocusDialShapedContent(
    outlineShape: Shape,
    editing: Boolean,
    onEditDiscover: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val view = LocalView.current
    val scheme = MaterialTheme.colorScheme
    val palette = remember(scheme) { materialDialPalette(scheme) }
    val power = rememberDialPowerPolicy()
    val overlayLock = LocalOverlayGestureLock.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val containerSize = LocalWindowInfo.current.containerSize

    val modeManager = remember(context) { context.appEntryPoint.compoundModeManager() }
    val activeSession by modeManager.activeSession.collectAsStateWithLifecycle()
    val controller = remember { FocusDialController(25f) }
    val renderer = remember(context) { FocusDialCanvasRenderer(CardType.typeface(context)) }
    val frameTick = remember { mutableIntStateOf(0) }
    val nowMsState = remember { mutableLongStateOf(System.currentTimeMillis()) }
    var activeMinutesLeft by remember { mutableIntStateOf(1) }
    var onScreen by remember { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner, modeManager) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                modeManager.reconcileNow()
                val now = System.currentTimeMillis()
                nowMsState.longValue = now
                activeSession?.let { s ->
                    activeMinutesLeft = ceil((s.endsAtMs - now).coerceAtLeast(0L) / 60_000.0).toInt().coerceAtLeast(1)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(activeSession?.startedAtMs, activeSession?.endsAtMs) {
        val session = activeSession ?: return@LaunchedEffect
        val now = System.currentTimeMillis()
        nowMsState.longValue = now
        activeMinutesLeft = ceil((session.endsAtMs - now).coerceAtLeast(0L) / 60_000.0).toInt().coerceAtLeast(1)
        frameTick.intValue++
    }

    val animateBreath = activeSession != null && !editing && !power.staticMode && !power.lowPower

    LaunchedEffect(lifecycleOwner, activeSession, onScreen, editing) {
        val session = activeSession ?: return@LaunchedEffect
        if (!onScreen || editing) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (isActive) {
                val now = System.currentTimeMillis()
                nowMsState.longValue = now
                val mins = ceil((session.endsAtMs - now).coerceAtLeast(0L) / 60_000.0).toInt().coerceAtLeast(1)
                if (activeMinutesLeft != mins) activeMinutesLeft = mins
                frameTick.intValue++
                if (now >= session.endsAtMs) {
                    modeManager.reconcileNow()
                    break
                }
                delay(1000L)
            }
        }
    }

    LaunchedEffect(lifecycleOwner, controller, onScreen, animateBreath, power.staticMode, power.lowPower) {
        if (!onScreen) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (isActive) {
                if (!controller.needsSpringLoop && !animateBreath) {
                    controller.awaitWake()
                    continue
                }
                if (power.staticMode) {
                    controller.snapStatic()
                    frameTick.intValue++
                    controller.awaitWake()
                    continue
                }
                var prevNs = 0L
                while (isActive && (controller.needsSpringLoop || animateBreath)) {
                    val keepGoing = withFrameNanos { ns ->
                        val dt = if (prevNs == 0L) 0.016f else ((ns - prevNs) / 1_000_000_000f)
                        prevNs = ns
                        val cont = controller.step(dt, staticMode = false, animateBreath = animateBreath)
                        frameTick.intValue++
                        cont
                    }
                    if (!keepGoing) break
                    if (power.lowPower || !controller.needsSpringLoop) delay(36L)
                }
            }
        }
    }

    @Suppress("UNUSED_VARIABLE")
    val readoutVer = controller.readoutVersion.intValue
    val selectedMins = snappedFocusMinutes(controller.targetMinutes)

    fun toggleStartOrEnd(fromCanvasTap: Boolean = false) {
        if (activeSession != null) {
            modeManager.endActiveMode(completed = false)
        } else {
            val mins = snappedFocusMinutes(controller.targetMinutes)
            controller.targetMinutes = mins.toFloat()
            controller.readoutVersion.intValue++
            modeManager.startMode(CompoundModeKind.FOCUS, mins, accentArgb = scheme.primary.toArgb())
            nowMsState.longValue = System.currentTimeMillis()
            activeMinutesLeft = mins
        }
        if (fromCanvasTap) PixelHapticEngine.get(context).performFanLand(view)
        controller.wake()
    }

    val spokenState = activeSession?.let { formatMinutesLeftSpoken(it.kind.label, activeMinutesLeft) }
        ?: "$selectedMins minutes ready"

    Box(
        modifier = modifier
            .onGloballyPositioned { coords ->
                val vis = coords.isInViewport(containerSize)
                if (onScreen != vis) onScreen = vis
            }
            .clip(outlineShape)
            .background(scheme.surfaceContainer)
            .materialDialRotaryGesture(
                enabled = !editing,
                overlayLock = overlayLock,
                canDrag = activeSession == null,
                onTurnStart = { controller.dragging = true; controller.wake() },
                onTurnDelta = { deltaRad ->
                    if (activeSession != null) return@materialDialRotaryGesture
                    controller.bezelAngle += deltaRad
                    controller.targetMinutes = (controller.targetMinutes + (deltaRad / DIAL_ARC_SPAN_RAD) * FOCUS_SPAN_MINUTES * 1.35f)
                        .coerceIn(FOCUS_MIN_MINUTES, FOCUS_MAX_MINUTES)
                    controller.turnEnergy = (controller.turnEnergy + abs(deltaRad) * 2.1f).coerceAtMost(1f)
                    val snapped = snappedFocusMinutes(controller.targetMinutes)
                    if (snapped != controller.lastDetentMin) {
                        controller.lastDetentMin = snapped
                        PixelHapticEngine.get(context).performFanPass(view)
                        controller.readoutVersion.intValue++
                    }
                    controller.wake()
                },
                onTurnEnd = {
                    controller.dragging = false
                    if (activeSession == null) {
                        controller.targetMinutes = snappedFocusMinutes(controller.targetMinutes).toFloat()
                    }
                    controller.readoutVersion.intValue++
                    controller.wake()
                },
                onCenterTap = { toggleStartOrEnd(fromCanvasTap = true) }
            )
            .semantics(mergeDescendants = false) {
                contentDescription = "Ambient focus dial"
                stateDescription = spokenState
                customActions = buildList {
                    if (activeSession == null) {
                        add(CustomAccessibilityAction("Add 5 minutes") {
                            val next = (snappedFocusMinutes(controller.targetMinutes) + 5).coerceAtMost(90)
                            controller.targetMinutes = next.toFloat()
                            controller.lastDetentMin = next
                            controller.readoutVersion.intValue++
                            controller.wake()
                            true
                        })
                        add(CustomAccessibilityAction("Subtract 5 minutes") {
                            val next = (snappedFocusMinutes(controller.targetMinutes) - 5).coerceAtLeast(10)
                            controller.targetMinutes = next.toFloat()
                            controller.lastDetentMin = next
                            controller.readoutVersion.intValue++
                            controller.wake()
                            true
                        })
                    }
                    add(CustomAccessibilityAction(if (activeSession != null) "End focus and restore" else "Start $selectedMins minute focus") {
                        toggleStartOrEnd()
                        true
                    })
                    add(CustomAccessibilityAction("Edit Discover") { onEditDiscover(); true })
                }
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize().padding(4.dp)) {
            @Suppress("UNUSED_EXPRESSION")
            frameTick.intValue
            val now = nowMsState.longValue
            drawIntoCanvas { canvas ->
                renderer.draw(
                    canvas = canvas.nativeCanvas,
                    width = size.width,
                    height = size.height,
                    palette = palette,
                    controller = controller,
                    session = activeSession,
                    nowMs = now,
                    animateBreath = animateBreath,
                    compact = true
                )
            }
        }
    }
}
