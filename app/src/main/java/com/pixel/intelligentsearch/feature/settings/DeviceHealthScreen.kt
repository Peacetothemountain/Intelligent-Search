package com.pixel.intelligentsearch.feature.settings

import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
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
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import com.pixel.intelligentsearch.di.appEntryPoint
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal const val DEVICE_HEALTH_TAB_DIAGNOSTICS = 0
internal const val DEVICE_HEALTH_TAB_SECURITY = 1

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
    val ioDispatcher = remember { if (Build.FINGERPRINT == "robolectric") Dispatchers.Unconfined else Dispatchers.IO }
    var selectedTab by rememberSaveable(initialTab) { mutableIntStateOf(initialTab.coerceIn(0, 1)) }

    val keystore = remember(context) { context.appEntryPoint.strongBoxSecurityManager() }
    val attestationVerifier = remember(context) { KeyAttestationVerifier(context) }

    val initialHardwareLevel = remember(context) {
        if (context.packageManager.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE)) {
            HardwareSecurityLevel.STRONGBOX
        } else {
            HardwareSecurityLevel.TEE
        }
    }
    val hardwareLevel by produceState(initialValue = initialHardwareLevel, keystore) {
        value = try {
            withContext(ioDispatcher) { keystore.deviceKeySecurityLevel() }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Log.w("DeviceHealthScreen", "Could not read hardware security level", e)
            value
        }
    }
    val hardwareInfo = remember(context, hardwareLevel) {
        HardwareSecurityDetector.detectSecurityHardware(context, hardwareLevel)
    }
    val attestationResult by produceState<AttestationResult?>(initialValue = null, attestationVerifier) {
        value = try {
            withContext(ioDispatcher) { attestationVerifier.generateAndVerifyAttestation() }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Log.w("DeviceHealthScreen", "Could not verify hardware attestation", e)
            null
        }
    }
    val setupHandle = rememberPhoneSetupState(context)
    val setupState = setupHandle.state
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
                title = "Device Health & Security",
                onBack = onBack
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            ShellSelector(
                options = listOf(DEVICE_HEALTH_TAB_DIAGNOSTICS, DEVICE_HEALTH_TAB_SECURITY),
                selected = selectedTab,
                onSelect = { selectedTab = it },
                role = Role.Tab,
                containerColor = MaterialTheme.colorScheme.pageTrack(0.55f),
                shape = RoundedCornerShape(18.dp),
                indicatorShape = RoundedCornerShape(14.dp),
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

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(bottom = 16.dp)
            ) {
                if (selectedTab == DEVICE_HEALTH_TAB_DIAGNOSTICS) {
                    BatteryAndMemoryDiagnosticsPage(context = context)
                } else {
                    HardwareSecurityPage(
                        hardwareInfo = hardwareInfo,
                        attestationResult = attestationResult,
                        posture = posture,
                        advancedProtectionEnabled = setupState.advancedProtectionEnabled
                    )
                }
            }
        }
    }
}
