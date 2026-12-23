package com.pixel.intelligentsearch.feature.search

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.pixel.intelligentsearch.core.system.CompoundModeKind
import com.pixel.intelligentsearch.core.system.CompoundModeRequest
import com.pixel.intelligentsearch.core.system.openSettingsPageToGrant
import com.pixel.intelligentsearch.core.theme.raisedContainer
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import com.pixel.intelligentsearch.core.util.findActivity
import com.pixel.intelligentsearch.di.appEntryPoint
import com.pixel.intelligentsearch.feature.search.today.DialPillButton
import com.pixel.intelligentsearch.feature.settings.bouncyClickable
import com.pixel.intelligentsearch.feature.settings.declinedForGood
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.ceil

/*
 * Inline Compound Modes Confirmation & Control Card for Search Overlay by NG Designs.
 *
 * Appears directly in Search when typing "focus", "focus 45m", "bedtime", "commute", or "end focus"
 * with self-learning toggle chips, real Android permission prompts (DND, Write Settings, and
 * POST_NOTIFICATIONS refreshed on ON_RESUME with zero Binder IPC in composition), atomic snapshot
 * & restore, Android 16-18 Live Updates sync, and a 1-line Catch-Up recap on finish.
 */

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OverlayCompoundModeCard(
    request: CompoundModeRequest,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val modeManager = remember(context) { context.appEntryPoint.compoundModeManager() }
    val activeSession by modeManager.activeSession.collectAsStateWithLifecycle()
    val lastRecap by modeManager.lastRecap.collectAsStateWithLifecycle()
    val optionsByKind by modeManager.optionsByKind.collectAsStateWithLifecycle()
    val options = optionsByKind[request.kind] ?: modeManager.optionsFor(request.kind)

    var selectedMinutes by remember(request.kind, request.durationMinutes) {
        mutableIntStateOf(
            if (request.durationMinutes > 0) request.durationMinutes else request.kind.defaultMinutes
        )
    }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    var dndOk by remember(modeManager) { mutableStateOf(modeManager.hasDndAccess()) }
    var dimOk by remember(modeManager) { mutableStateOf(modeManager.canAdjustBrightness()) }
    var notifOk by remember(modeManager) { mutableStateOf(modeManager.canPostLiveUpdates()) }

    DisposableEffect(lifecycleOwner, modeManager) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                dndOk = modeManager.hasDndAccess()
                dimOk = modeManager.canAdjustBrightness()
                notifOk = modeManager.canPostLiveUpdates()
                modeManager.reconcileNow()
                nowMs = System.currentTimeMillis()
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
            modeManager.updateOptions(request.kind) { it.copy(showLiveUpdate = true) }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val activity = context.findActivity()
            if (activity != null && declinedForGood(activity, Manifest.permission.POST_NOTIFICATIONS, notifRationaleBefore)) {
                openSettingsPageToGrant(context, modeManager.notificationSettingsIntent())
            }
        }
    }

    LaunchedEffect(lifecycleOwner, activeSession?.startedAtMs, activeSession?.endsAtMs) {
        val session = activeSession ?: return@LaunchedEffect
        nowMs = System.currentTimeMillis()
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (isActive) {
                val cur = System.currentTimeMillis()
                nowMs = cur
                if (cur >= session.endsAtMs) {
                    modeManager.reconcileNow()
                    break
                }
                delay(1000L)
            }
        }
    }

    val isSameActive = activeSession?.kind == request.kind
    val displayKind = if (request.isStopCommand && activeSession != null) activeSession!!.kind else request.kind

    val icon = when (displayKind) {
        CompoundModeKind.FOCUS -> Symbols.Outlined.Timer
        CompoundModeKind.BEDTIME -> Symbols.Outlined.DoNotDisturbOn
        CompoundModeKind.COMMUTE -> Symbols.Filled.Directions
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(scheme.raisedContainer)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = scheme.primary,
                modifier = Modifier.size(22.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                val heading = when {
                    request.isStopCommand && activeSession != null ->
                        "End ${activeSession!!.kind.label}"
                    request.isStopCommand ->
                        "End ${request.kind.label}"
                    isSameActive && activeSession != null -> {
                        val minsLeft = ceil((activeSession!!.endsAtMs - nowMs).coerceAtLeast(0L) / 60_000.0)
                            .toInt().coerceAtLeast(1)
                        "${request.kind.label} Active · ${minsLeft}m left"
                    }
                    request.kind == CompoundModeKind.FOCUS ->
                        "Focus · ${selectedMinutes}m"
                    else ->
                        "${request.kind.label} Mode"
                }
                val sub = when {
                    request.isStopCommand && activeSession != null ->
                        "Restores your saved settings and ends the active session."
                    request.isStopCommand ->
                        "No active mode is running right now."
                    isSameActive ->
                        "Changes are saved and restored automatically when you end."
                    activeSession != null ->
                        "Switching from ${activeSession!!.kind.label} keeps your original settings for restore."
                    else ->
                        "Applies selected actions now and restores your prior state when done."
                }
                Text(
                    text = heading,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = sub,
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // Self-learning toggle chips (remembered automatically per mode across Search & Discover)
        if (!isSameActive && !request.isStopCommand) {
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
                        modeManager.updateOptions(request.kind) { it.copy(enableDnd = !it.enableDnd) }
                    }
                }
                DialPillButton(
                    label = if (dimOk) "Dim Screen" else "Allow Dim",
                    icon = Symbols.Outlined.BrightnessMedium,
                    toggledOn = if (dimOk) options.dimScreen else null
                ) {
                    if (!dimOk) {
                        openSettingsPageToGrant(context, modeManager.writeSettingsIntent())
                    } else {
                        modeManager.updateOptions(request.kind) { it.copy(dimScreen = !it.dimScreen) }
                    }
                }
                val mediaLabel = when (request.kind) {
                    CompoundModeKind.COMMUTE -> "Audio 65%"
                    else -> "Quiet Media"
                }
                DialPillButton(
                    label = mediaLabel,
                    icon = Symbols.Outlined.MusicNote,
                    toggledOn = options.adjustMediaVolume
                ) {
                    modeManager.updateOptions(request.kind) { it.copy(adjustMediaVolume = !it.adjustMediaVolume) }
                }
                DialPillButton(
                    label = if (notifOk) "Live Pill" else "Allow Pill",
                    icon = Symbols.Outlined.Notifications,
                    toggledOn = if (notifOk) options.showLiveUpdate else null
                ) {
                    if (!notifOk) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            notifRationaleBefore = context.findActivity()
                                ?.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS) == true
                            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            openSettingsPageToGrant(context, modeManager.notificationSettingsIntent())
                        }
                    } else {
                        modeManager.updateOptions(request.kind) { it.copy(showLiveUpdate = !it.showLiveUpdate) }
                    }
                }
            }
        }

        // Primary action + duration quick presets
        if (!request.isStopCommand || activeSession != null) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                if (activeSession != null && (isSameActive || request.isStopCommand)) {
                    DialPillButton(
                        label = "End & Restore",
                        icon = Symbols.Filled.Close,
                        emphasized = true
                    ) {
                        focusManager.clearFocus(force = true)
                        keyboardController?.hide()
                        modeManager.endActiveMode(completed = false)
                    }
                    if (!request.isStopCommand) {
                        DialPillButton(label = "+5m") {
                            modeManager.extendActiveMode(5, accentArgb = scheme.primary.toArgb())
                            nowMs = System.currentTimeMillis()
                        }
                    }
                } else {
                    DialPillButton(
                        label = if (request.kind == CompoundModeKind.FOCUS) "Start ${selectedMinutes}m Focus" else "Start ${request.kind.label}",
                        icon = Symbols.Filled.PlayArrow,
                        emphasized = true
                    ) {
                        focusManager.clearFocus(force = true)
                        keyboardController?.hide()
                        modeManager.startMode(
                            kind = request.kind,
                            durationMinutes = selectedMinutes,
                            options = null,
                            accentArgb = scheme.primary.toArgb()
                        )
                        nowMs = System.currentTimeMillis()
                    }
                    if (request.kind == CompoundModeKind.FOCUS) {
                        for (preset in intArrayOf(15, 25, 45, 60)) {
                            if (preset != selectedMinutes) {
                                DialPillButton(label = "${preset}m") {
                                    selectedMinutes = preset
                                }
                            }
                        }
                    }
                }
            }
        }

        // 1-line Catch-Up recap after restoring
        AnimatedVisibility(visible = lastRecap != null && activeSession == null) {
            lastRecap?.let { recap ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(scheme.secondaryContainer.copy(alpha = 0.78f))
                        .bouncyClickable(shape = RoundedCornerShape(14.dp)) { modeManager.dismissRecap() }
                        .semantics { liveRegion = LiveRegionMode.Polite }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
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
