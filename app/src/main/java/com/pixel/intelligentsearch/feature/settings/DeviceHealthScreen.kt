package com.pixel.intelligentsearch.feature.settings

import com.pixel.intelligentsearch.core.util.isRobolectricTest
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pixel.intelligentsearch.core.security.AttestationResult
import com.pixel.intelligentsearch.core.security.HardwareSecurityDetector
import com.pixel.intelligentsearch.core.security.HardwareSecurityLevel
import com.pixel.intelligentsearch.core.security.KeyAttestationVerifier
import com.pixel.intelligentsearch.core.security.SecurityPosture
import com.pixel.intelligentsearch.core.theme.pageTrack
import com.pixel.intelligentsearch.core.ui.rememberAnimationsEnabled
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import com.pixel.intelligentsearch.di.appEntryPoint
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal const val DEVICE_HEALTH_TAB_DIAGNOSTICS = 0
internal const val DEVICE_HEALTH_TAB_SECURITY = 1

private const val SECURITY_CACHE_TTL_MS = 300_000L

@Volatile
private var cachedHardwareLevel: Pair<java.lang.ref.WeakReference<android.content.Context>, HardwareSecurityLevel>? = null

@Volatile
private var cachedAttestationResult: Triple<java.lang.ref.WeakReference<android.content.Context>, Long, AttestationResult>? = null

/**
 * First-class full-screen destination for live Battery & Memory Diagnostics and Hardware Security Posture,
 * promoted out of the cramped Developer Note dialog so graphs, readings, and attestation details breathe.
 */
@Composable
fun DeviceHealthScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    initialTab: Int = DEVICE_HEALTH_TAB_DIAGNOSTICS
) {
    val context = LocalContext.current
    val appContext = remember(context) { context.applicationContext ?: context }
    val ioDispatcher = remember { if (isRobolectricTest) Dispatchers.Unconfined else Dispatchers.IO }
    var selectedTab by rememberSaveable(initialTab) { mutableIntStateOf(initialTab.coerceIn(0, 1)) }
    val foldablePosture = com.pixel.intelligentsearch.core.ui.rememberEffectiveFoldablePosture()

    // Seed from session cache and kick off hardware security probes immediately on screen entry (concurrently with
    // Diagnostics) so switching to Hardware Security never stalls waiting for StrongBox/Titan M keypair generation.
    val initialHardwareLevel = remember(appContext) {
        cachedHardwareLevel?.takeIf { it.first.get() === appContext }?.second
            ?: if (appContext.packageManager.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE)) {
                HardwareSecurityLevel.STRONGBOX
            } else {
                HardwareSecurityLevel.TEE
            }
    }
    val hardwareLevel by produceState(initialValue = initialHardwareLevel, appContext) {
        val loaded = try {
            withContext(ioDispatcher) { appContext.appEntryPoint.strongBoxSecurityManager().deviceKeySecurityLevel() }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Log.w("DeviceHealthScreen", "Could not read hardware security level", e)
            value
        }
        cachedHardwareLevel = java.lang.ref.WeakReference(appContext) to loaded
        value = loaded
    }
    val hardwareInfo = remember(appContext, hardwareLevel) {
        HardwareSecurityDetector.detectSecurityHardware(appContext, hardwareLevel)
    }
    val cachedFreshAttestation = remember(appContext) {
        if (isRobolectricTest) null
        else cachedAttestationResult?.takeIf {
            it.first.get() === appContext &&
                (android.os.SystemClock.elapsedRealtime() - it.second) in 0L..SECURITY_CACHE_TTL_MS
        }?.third
    }
    var attestationFailed by remember { mutableStateOf(false) }
    val attestationResult by produceState<AttestationResult?>(initialValue = cachedFreshAttestation, appContext) {
        if (value != null) return@produceState
        attestationFailed = false
        val verified = try {
            withContext(ioDispatcher) { KeyAttestationVerifier(appContext).generateAndVerifyAttestation() }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Log.w("DeviceHealthScreen", "Could not verify hardware attestation", e)
            attestationFailed = true
            null
        }
        if (verified != null && !isRobolectricTest) {
            cachedAttestationResult = Triple(
                java.lang.ref.WeakReference(appContext),
                android.os.SystemClock.elapsedRealtime(),
                verified
            )
        }
        value = verified
    }
    val setupState = rememberPhoneSetupState(context).state
    val posture = remember(hardwareLevel, attestationResult, setupState.deviceSecure) {
        SecurityPosture.score(
            keyLevel = hardwareLevel,
            attestation = attestationResult,
            securityPatch = Build.VERSION.SECURITY_PATCH,
            today = LocalDate.now(),
            deviceSecure = setupState.deviceSecure
        )
    }

    Scaffold(
        modifier = modifier,
        containerColor = Color.Transparent,
        topBar = {
            SettingsTopBar(
                title = "Device Health and Security",
                onBack = onBack
            )
        }
    ) { padding ->
        val startInsetDp = padding.calculateLeftPadding(androidx.compose.ui.platform.LocalLayoutDirection.current) + 16.dp
        androidx.compose.foundation.layout.BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp)
        ) {
            val twoPaneSplit = if (maxWidth >= 668.dp) {
                foldablePosture.verticalSplit(
                    containerWidthDp = maxWidth,
                    containerStartOffsetDp = startInsetDp,
                    minGapDp = if (foldablePosture.isBookPosture) 28.dp else 20.dp,
                    minLeftDp = 310.dp,
                    minRightDp = 310.dp,
                    fallbackLeftFraction = 0.50f,
                    allowWithoutHinge = true
                )
            } else {
                null
            }
            if (twoPaneSplit != null) {
                com.pixel.intelligentsearch.core.ui.FoldableTwoPaneRow(
                    split = twoPaneSplit,
                    modifier = Modifier.fillMaxSize(),
                    left = {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            SettingsSectionHeader("Diagnostics")
                            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                                BatteryAndMemoryDiagnosticsPage(context = context)
                            }
                        }
                    },
                    right = {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            SettingsSectionHeader("Hardware Security")
                            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                                HardwareSecurityPage(
                                    hardwareInfo = hardwareInfo,
                                    attestationResult = attestationResult,
                                    posture = posture,
                                    verifying = attestationResult == null && !attestationFailed,
                                    advancedProtectionEnabled = setupState.advancedProtectionEnabled
                                )
                            }
                        }
                    }
                )
            } else {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    ShellSelector(
                        options = listOf(DEVICE_HEALTH_TAB_DIAGNOSTICS, DEVICE_HEALTH_TAB_SECURITY),
                        selected = selectedTab,
                        onSelect = { selectedTab = it },
                        role = Role.Tab,
                        containerColor = MaterialTheme.colorScheme.pageTrack(0.55f),
                        shape = RoundedCornerShape(24.dp),
                        indicatorShape = RoundedCornerShape(20.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("device_health_tabs")
                    ) { tab, isSelected ->
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 8.dp)
                        ) {
                            Icon(
                                imageVector = if (tab == DEVICE_HEALTH_TAB_DIAGNOSTICS) Symbols.Outlined.Memory else Symbols.Outlined.VerifiedUser,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = if (tab == DEVICE_HEALTH_TAB_DIAGNOSTICS) "Diagnostics" else "Hardware Security",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    val animationsEnabled by rememberAnimationsEnabled()
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    ) {
                        Crossfade(
                            targetState = selectedTab,
                            animationSpec = if (animationsEnabled) tween(200) else snap(),
                            label = "device_health_tab"
                        ) { tab ->
                            if (tab == DEVICE_HEALTH_TAB_DIAGNOSTICS) {
                                BatteryAndMemoryDiagnosticsPage(context = context)
                            } else {
                                HardwareSecurityPage(
                                    hardwareInfo = hardwareInfo,
                                    attestationResult = attestationResult,
                                    posture = posture,
                                    verifying = attestationResult == null && !attestationFailed,
                                    advancedProtectionEnabled = setupState.advancedProtectionEnabled
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
