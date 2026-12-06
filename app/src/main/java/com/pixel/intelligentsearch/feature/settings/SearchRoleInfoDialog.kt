package com.pixel.intelligentsearch.feature.settings

import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import com.pixel.intelligentsearch.di.appEntryPoint
import com.pixel.intelligentsearch.core.ui.expressive.MatteShell
import com.pixel.intelligentsearch.core.ui.expressive.matteShell
import androidx.compose.ui.draw.clip
import android.content.Context
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.widget.Toast
import android.content.pm.PackageManager
import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.animation.core.*
import com.pixel.intelligentsearch.core.ui.icons.Icons
import com.pixel.intelligentsearch.core.ui.icons.filled.*
import com.pixel.intelligentsearch.core.ui.icons.outlined.*
import com.pixel.intelligentsearch.core.ui.icons.automirrored.outlined.*
import com.pixel.intelligentsearch.core.ui.icons.automirrored.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.draw.*
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.*

/**
 * The "Developer Note" dialog of the main settings page: how the search engine role works, the
 * device's current state, and the one-time ADB steps that put this app on the device's search engine list.
 */
@Composable
internal fun SearchRoleInfoDialog(context: Context, onDismiss: () -> Unit) {
    val pagerState = androidx.compose.foundation.pager.rememberPagerState(pageCount = { 3 })
    val coroutineScope = rememberCoroutineScope()
    val keystore = remember { context.appEntryPoint.strongBoxSecurityManager() }
    val attestationVerifier = remember { com.pixel.intelligentsearch.core.security.KeyAttestationVerifier(context) }
    val hardwareLevel by androidx.compose.runtime.produceState(initialValue = if (context.packageManager.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE)) com.pixel.intelligentsearch.core.security.HardwareSecurityLevel.STRONGBOX else com.pixel.intelligentsearch.core.security.HardwareSecurityLevel.TEE) {
        // A Keystore failure keeps the feature-flag estimate instead of crashing Settings.
        value = try {
            withContext(Dispatchers.IO) { keystore.deviceKeySecurityLevel() }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            android.util.Log.w("SettingsScreens", "Could not read hardware security level", e)
            value
        }
    }
    val hardwareInfo = remember(hardwareLevel) {
        com.pixel.intelligentsearch.core.security.HardwareSecurityDetector.detectSecurityHardware(context, hardwareLevel)
    }
    val attestationResult by androidx.compose.runtime.produceState<com.pixel.intelligentsearch.core.security.AttestationResult?>(initialValue = null) {
        value = withContext(Dispatchers.IO) {
            attestationVerifier.generateAndVerifyAttestation()
        }
    }
    // Read again as the screen comes back: the page's own Set Screen Lock button leaves for Android's
    // settings with this dialog still open, and the lock set there has to show on return.
    val resumes = rememberPhoneStateTick()
    val deviceSecure = remember(resumes) {
        (context.getSystemService(Context.KEYGUARD_SERVICE) as? android.app.KeyguardManager)?.isDeviceSecure == true
    }
    val advancedProtectionEnabled = remember(resumes) {
        if (android.os.Build.VERSION.SDK_INT >= 36) {
            runCatching {
                context.getSystemService(android.security.advancedprotection.AdvancedProtectionManager::class.java)
                    ?.isAdvancedProtectionEnabled
            }.getOrNull()
        } else null
    }
    val posture = remember(hardwareLevel, attestationResult, deviceSecure) {
        com.pixel.intelligentsearch.core.security.SecurityPosture.score(
            keyLevel = hardwareLevel,
            attestation = attestationResult,
            securityPatch = android.os.Build.VERSION.SECURITY_PATCH,
            today = java.time.LocalDate.now(),
            deviceSecure = deviceSecure
        )
    }
    val view = androidx.compose.ui.platform.LocalView.current

    // The app's own container rather than the stock dialog's: a settings card's colour, hairline and matte surface,
    // with the light behind it.
    val shellShape = com.pixel.intelligentsearch.core.ui.expressive.ExpressiveCornerTokens.ShapeExtraLarge
    val shellLook = com.pixel.intelligentsearch.core.ui.expressive.rememberMatteShellLook(lit = true)
    AlertDialog(
        onDismissRequest = { onDismiss() },
        // A little wider than Android's own dialog width, 12 dp from each side of the screen (up to the 560 dp every
        // Material dialog keeps to), so the Settings page's bugdroid doesn't show around the card's sides.
        modifier = Modifier.padding(horizontal = 12.dp).matteShell(shellLook, shellShape),
        properties = com.pixel.intelligentsearch.core.ui.rememberBlurredDialogProperties(usePlatformDefaultWidth = false),
        shape = shellShape,
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        tonalElevation = 0.dp,
        icon = { Icon(Symbols.Outlined.Info, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = when (pagerState.currentPage) {
                        0 -> "Developer Note"
                        1 -> "Battery & System Diagnostics"
                        else -> "Hardware & Security"
                    },
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f, fill = false),
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.width(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        repeat(3) { pageIndex ->
                            val isSelected = pagerState.currentPage == pageIndex
                            Box(
                                modifier = Modifier
                                    .size(if (isSelected) 10.dp else 6.dp)
                                    .clip(androidx.compose.foundation.shape.CircleShape)
                                    .background(if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant)
                            )
                        }
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Symbols.Outlined.Close,
                            contentDescription = "Close",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        },
        text = {
            // Window size rather than Configuration.screenHeightDp, so split-screen and
            // freeform windows size the pager to the space the dialog actually has.
            val windowHeightPx = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.height
            val pagerDensity = androidx.compose.ui.platform.LocalDensity.current
            val pagerHeight = remember(windowHeightPx, pagerDensity) {
                with(pagerDensity) {
                    val windowHeightDp = windowHeightPx.toDp().value
                    ((windowHeightDp - 200f).coerceAtLeast(120f))
                        .coerceAtMost((windowHeightDp * 0.54f).coerceAtMost(520f))
                        .dp
                }
            }
            androidx.compose.foundation.pager.HorizontalPager(
                state = pagerState,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(pagerHeight)
            ) { page ->
                when (page) {
                    0 -> DeveloperNotePage(context)
                    1 -> {
                        BatteryAndMemoryDiagnosticsPage(context = context)
                    }
                    else -> {
                        HardwareSecurityPage(
                            hardwareInfo = hardwareInfo,
                            attestationResult = attestationResult,
                            posture = posture,
                            advancedProtectionEnabled = advancedProtectionEnabled
                        )
                    }
                }
            }
        },
        confirmButton = {
            when (pagerState.currentPage) {
                0 -> {
                    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                    androidx.compose.foundation.layout.FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        TextButton(onClick = {
                            coroutineScope.launch { pagerState.animateScrollToPage(1) }
                        }) {
                            Text("Diagnostics")
                        }
                        // Once it is the default search engine there is nothing left to run.
                        if (!remember(resumes) { com.pixel.intelligentsearch.core.system.SearchRoleManager.isSearchRoleHeld(context) }) {
                            TextButton(onClick = {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                                // Every command: selecting the app alone fails while it isn't on the search engine list.
                                val clip = android.content.ClipData.newPlainText("ADB Commands", com.pixel.intelligentsearch.core.system.SearchRoleManager.ADB_ACTIVATION_COMMANDS)
                                clipboard?.setPrimaryClip(clip)
                                com.pixel.intelligentsearch.core.haptics.TactileSonicEngine.get(context).click(view)
                                Toast.makeText(context, "ADB commands copied to clipboard.", Toast.LENGTH_SHORT).show()
                            }) {
                                Text("Copy Commands")
                            }
                        }
                    }
                }
                1 -> {
                    TextButton(onClick = {
                        coroutineScope.launch { pagerState.animateScrollToPage(2) }
                    }) {
                        Text("Security Info")
                    }
                }
                else -> {
                    TextButton(onClick = {
                        coroutineScope.launch { pagerState.animateScrollToPage(0) }
                    }) {
                        Text("Developer Note")
                    }
                }
            }
        },
        dismissButton = when (pagerState.currentPage) {
            1 -> {
                {
                    TextButton(onClick = {
                        coroutineScope.launch { pagerState.animateScrollToPage(0) }
                    }) {
                        Text("Developer Note")
                    }
                }
            }
            2 -> {
                {
                    TextButton(onClick = {
                        coroutineScope.launch { pagerState.animateScrollToPage(1) }
                    }) {
                        Text("Diagnostics")
                    }
                }
            }
            else -> null
        }
    )
}

/** The Developer Note's Default Search Engine text: the three steps on this page set it. */
private const val DEFAULT_SEARCH_ENGINE_NOTE =
    "To make Intelligent Search your default search on the Pixel Launcher, follow the three steps below from a computer."

/** The steps that set it, in order; the commands themselves are listed under the last one. */
internal val ADB_STEPS = listOf(
    "Turn on USB debugging and connect your phone to a computer.",
    "In a terminal on the computer, type adb shell and press Enter.",
    "Copy these commands, paste them in and press Enter."
)

/** What to expect once the commands have run. */
private const val ADB_DONE_NOTE = "The checklist below checks itself off as each one is done."

/** The Developer Note dialog's cards: the Diagnostics and Hardware & Security pages' own, matte with a hairline. */
private val NoteCardShape = RoundedCornerShape(16.dp)

@Composable
private fun noteCardBorder() = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

/**
 * The Developer Note page: how the search engine role works, whether this app holds it (and the way to it when it
 * doesn't), the ADB commands that list it, and notes on what it affects. Its cards are matte shells like the
 * dialog's other two pages ([DiagnosticsCard]) and every container in the app.
 */
@Composable
internal fun DeveloperNotePage(context: Context) {
    val scheme = MaterialTheme.colorScheme
    androidx.compose.foundation.layout.BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val density = androidx.compose.ui.platform.LocalDensity.current
        val pageHeight = maxHeight
        var cardsHeight by remember { mutableIntStateOf(0) }
        Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Box(Modifier.onSizeChanged { cardsHeight = it.height }) { DeveloperNoteCards(context, scheme) }
            Spacer(Modifier.height(DiagnosticsCardSpacing))
            // The loop fits what the cards leave, so its search bar shows without scrolling whenever there is room.
            val left = pageHeight - with(density) { cardsHeight.toDp() } - DiagnosticsCardSpacing
            DeveloperNoteAnimations(context, maxLoopHeight = left.coerceAtLeast(DeveloperNoteLoopMinHeight))
        }
    }
}

/** The loop's least height, used when the cards leave it less and the page scrolls to it. */
private val DeveloperNoteLoopMinHeight = 190.dp

/** The Developer Note's cards: the default search engine, how to set it, and the compatibility note. */
@Composable
private fun DeveloperNoteCards(context: Context, scheme: androidx.compose.material3.ColorScheme) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(DiagnosticsCardSpacing)
    ) {
        // Read again whenever the user comes back, so the cards follow the commands as soon as they have run.
        val resumes = rememberPhoneStateTick()
        val roleHeld = remember(resumes) { com.pixel.intelligentsearch.core.system.SearchRoleManager.isSearchRoleHeld(context) }
        // Once it is the default, the card below says so and can change it.
        if (!roleHeld) {
            DiagnosticsCard(icon = Symbols.Outlined.TravelExplore, title = "Default Search Engine", accent = scheme.primary) {
                Text(
                    text = DEFAULT_SEARCH_ENGINE_NOTE,
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onSurfaceVariant
                )
            }
        }

        if (roleHeld) {
            MatteShell(
                modifier = Modifier.fillMaxWidth(),
                shape = NoteCardShape,
                containerColor = scheme.primaryContainer,
                border = noteCardBorder()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.Button) {
                            com.pixel.intelligentsearch.core.system.SearchRoleManager.openDefaultSearchEngineSettings(context)
                        }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Symbols.Filled.CheckCircle,
                        contentDescription = null,
                        tint = scheme.primary,
                        modifier = Modifier.size(26.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Intelligent Search is your default search engine.",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = scheme.onPrimaryContainer
                        )
                        Text(
                            text = "Your home screen search bar opens Intelligent Search. Tap to change this in Android's settings.",
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onPrimaryContainer.copy(alpha = 0.8f)
                        )
                    }
                    Icon(
                        imageVector = Symbols.AutoMirrored.Outlined.OpenInNew,
                        contentDescription = "Open Settings",
                        tint = scheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        } else {
            val isListed = remember(resumes) { com.pixel.intelligentsearch.core.system.SearchRoleManager.isListedAsSearchEngine(context) }
            DiagnosticsCard(
                icon = Symbols.Outlined.CheckCircle,
                title = "Search Engine List",
                accent = scheme.primary,
                trailing = {
                    IconButton(
                        onClick = {
                            val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                            clipboard?.setPrimaryClip(android.content.ClipData.newPlainText("ADB Commands", com.pixel.intelligentsearch.core.system.SearchRoleManager.ADB_ACTIVATION_COMMANDS))
                            Toast.makeText(context, "ADB commands copied to clipboard.", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Symbols.Outlined.ContentCopy,
                            contentDescription = "Copy ADB Commands",
                            tint = scheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            ) {
                Text(
                    text = "The Intelligent Search widget is always there for you to use. To have Intelligent Search replace the Pixel Launcher's own search bar instead:",
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onSurface
                )
                ADB_STEPS.forEachIndexed { i, step ->
                    // One line to a screen reader; the number hangs so a wrapped step stays lined up.
                    Row(
                        modifier = Modifier.semantics(mergeDescendants = true) {},
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "${i + 1}.",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            color = scheme.primary
                        )
                        Text(
                            text = step,
                            style = MaterialTheme.typography.bodyMedium,
                            color = scheme.onSurface
                        )
                    }
                }
                MatteShell(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    containerColor = scheme.surfaceContainerLowest,
                    border = null
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        // The same commands the copy button copies, one per line.
                        com.pixel.intelligentsearch.core.system.SearchRoleManager.ADB_ACTIVATION_COMMANDS.lines().forEach { command ->
                            Text(
                                command,
                                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                fontFamily = com.pixel.intelligentsearch.core.theme.GoogleSansFlex,
                                color = scheme.primary
                            )
                        }
                    }
                }
                Text(
                    text = ADB_DONE_NOTE,
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant
                )
                // Already listed (the commands were run before): picking it in Android's settings is all that's left.
                if (isListed) {
                    Button(
                        onClick = {
                            com.pixel.intelligentsearch.core.system.SearchRoleManager.syncAllSearchEngineSettings(context)
                            com.pixel.intelligentsearch.core.system.SearchRoleManager.openDefaultSearchEngineSettings(context)
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Symbols.Outlined.CheckCircle,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Set as Default Search Engine")
                    }
                }
            }
        }

        DiagnosticsCard(icon = Symbols.Outlined.Info, title = "Compatibility Note", accent = scheme.primary) {
            Text(
                text = "On Pixel phones, making Intelligent Search the Pixel Launcher's search bar removes the Sports and Finance cards from Google's At a Glance.",
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant
            )
        }
    }
}
