package com.pixel.intelligentsearch.feature.settings

import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import com.pixel.intelligentsearch.core.data.settings.rememberSetting
import com.pixel.intelligentsearch.core.ui.TorBrowserInstallDialog
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import androidx.compose.animation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.animation.core.*
import com.pixel.intelligentsearch.core.ui.icons.Icons
import com.pixel.intelligentsearch.core.ui.icons.outlined.*
import com.pixel.intelligentsearch.core.ui.icons.filled.Email
import com.pixel.intelligentsearch.core.ui.icons.automirrored.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.draw.*
import androidx.compose.ui.semantics.*
import com.pixel.intelligentsearch.core.data.SettingsManager
import androidx.core.net.toUri
import com.pixel.intelligentsearch.feature.tabs.ui.blurBands
import com.pixel.intelligentsearch.feature.tabs.ui.topBarTint

// -----------------------------------------------------------------------------------------
// MAIN SETTINGS
// -----------------------------------------------------------------------------------------
@Composable
fun MainSettingsScreen(
    prefs: SharedPreferences,
    onNavigate: (com.pixel.intelligentsearch.core.navigation.Route) -> Unit,
    onBack: () -> Unit,
    context: Context,
    bugdroidPlayer: BugdroidVideo? = null,
    showTutorial: Boolean = false,
    /** Room the floating pill takes over the bottom of the page (above the navigation bar), so the end clears it. */
    pillRoom: androidx.compose.ui.unit.Dp = 0.dp
) {
    var showInfoDialog by remember { mutableStateOf(false) }
    var resumeTick by remember { mutableIntStateOf(0) }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
        resumeTick++
    }

    // Not while the tutorial covers the page: the clip would decode and redraw unseen, beside the tutorial's own.
    androidx.lifecycle.compose.LifecycleResumeEffect(bugdroidPlayer, showTutorial) {
        if (!showTutorial) bugdroidPlayer?.play()
        onPauseOrDispose { bugdroidPlayer?.pause() }
    }

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            SettingsTopBar(
                "Settings",
                onBack = onBack,
                actions = {
                    IconButton(onClick = { showInfoDialog = true }) {
                        Icon(Symbols.Outlined.Info, contentDescription = "Developer Note")
                    }
                }
            )
        }
    ) { padding ->
        val scrollState = rememberScrollState()

        if (showInfoDialog) SearchRoleInfoDialog(context = context, onDismiss = { showInfoDialog = false })

        // While the system blurs, the page scrolls on under the top bar and the pill, and softens into a blur there
        // (the top one comes in over the first 40 dp of scroll, under a tint of the page's color); otherwise it stops
        // at the bar, as it always did.
        val blurOn = com.pixel.intelligentsearch.feature.tabs.ui.rememberProgressiveBlurOn()
        val density = LocalDensity.current
        val layoutDirection = androidx.compose.ui.platform.LocalLayoutDirection.current
        val topRoom = padding.calculateTopPadding()
        val topBlur = { (scrollState.value / with(density) { com.pixel.intelligentsearch.feature.tabs.ui.TOP_BLUR_RAMP.toPx() }).coerceIn(0f, 1f) }
                Column(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (!blurOn) Modifier.padding(padding)
                    else Modifier
                        .padding(start = padding.calculateStartPadding(layoutDirection), end = padding.calculateEndPadding(layoutDirection))
                        .topBarTint(topRoom, topRoom + com.pixel.intelligentsearch.feature.tabs.ui.BLUR_SHARP_GAP, topBlur)
                        .blurBands(
                            top = topRoom + com.pixel.intelligentsearch.feature.tabs.ui.BLUR_SHARP_GAP,
                            topStrength = topBlur,
                            bottom = com.pixel.intelligentsearch.feature.tabs.ui.LocalPillBlur.current
                        )
                )
                .verticalScroll(scrollState)
                .then(if (blurOn) Modifier.padding(top = topRoom, bottom = padding.calculateBottomPadding()) else Modifier)
                .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
            // Offered until everything is set up or the user says they're done; read again on every visit.
            val setupSummary = remember(resumeTick) { SetupChecklist.progressIfOffered(context, prefs) }
            if (setupSummary != null) {
                val (setupDone, setupTotal) = setupSummary
                SettingsCard {
                    SettingsRow(
                        title = "Finish Setting Up",
                        subtitle = "$setupDone of $setupTotal Done. Let Search Find Your Contacts and Files.",
                        icon = Symbols.Outlined.Checklist,
                        onClick = { onNavigate(com.pixel.intelligentsearch.core.navigation.Route.Setup) },
                        showDivider = false
                    )
                }
            }
            SegmentedSettingsCard {
                item {
                    SettingsRow(
                        title = "Appearance",
                        subtitle = "Theme, Icons, Search Overlay, Discover Overlay and Wallpaper.",
                        icon = Symbols.Outlined.Palette,
                        onClick = { onNavigate(com.pixel.intelligentsearch.core.navigation.Route.Appearance) },
                        showDivider = false,
                    )
                }
                item {
                    SettingsRow(
                        title = "Search Sources",
                        subtitle = "Apps, Web, Contacts, Files and Calculator.",
                        icon = Symbols.Outlined.SavedSearch,
                        onClick = { onNavigate(com.pixel.intelligentsearch.core.navigation.Route.SearchSources) },
                        showDivider = false,
                    )
                }
                item {
                    SettingsRow(
                        title = "Search Behavior",
                        subtitle = "Layout, Suggestions, Keyboard, Voice and At a Glance.",
                        icon = Symbols.Outlined.Tune,
                        onClick = { onNavigate(com.pixel.intelligentsearch.core.navigation.Route.SearchBehavior) },
                        showDivider = false,
                    )
                }
                item {
                    SettingsRow(
                        title = "Widget Customization",
                        subtitle = "Colors, Icons, Shortcuts and Profiles for the Search Bar Widget.",
                        icon = Symbols.Outlined.Widgets,
                        onClick = { onNavigate(com.pixel.intelligentsearch.core.navigation.Route.WidgetCustomization) },
                        showDivider = false,
                    )
                }
                item {
                    SettingsRow(
                        title = "Launch Portal",
                        subtitle = "Search Tile, Home Screen Shortcut, Notification Shortcut and Floating Search Button.",
                        icon = Symbols.Outlined.RocketLaunch,
                        onClick = { onNavigate(com.pixel.intelligentsearch.core.navigation.Route.LaunchPortal) },
                        showDivider = false,
                    )
                }
            }

            val rawDebugUnlocked by rememberSetting(SettingsManager.DEBUG_UNLOCKED)
            val isDebugUnlocked = rawDebugUnlocked
            val searchEngine by rememberSetting(SettingsManager.SEARCH_ENGINE)
            var showTorBrowserSettingsDialog by remember { mutableStateOf(false) }
            val customEngineUrl by rememberSetting(SettingsManager.CUSTOM_SEARCH_ENGINE_URL)
            // Resolved off the main thread (it asks PackageManager which browsers are installed and default).
            val historyDestination by produceState<com.pixel.intelligentsearch.core.search.BrowserHistoryResolver.Destination?>(
                initialValue = com.pixel.intelligentsearch.core.search.BrowserHistoryResolver.lastFound(searchEngine, customEngineUrl),
                searchEngine, customEngineUrl, resumeTick
            ) {
                value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    com.pixel.intelligentsearch.core.search.BrowserHistoryResolver.forContext(context, searchEngine, customEngineUrl)
                }
            }

            if (showTorBrowserSettingsDialog) {
                TorBrowserInstallDialog(
                    onDismiss = { showTorBrowserSettingsDialog = false }
                )
            }

            SegmentedSettingsCard {
                item {
                    SettingsRow(
                        title = "Encrypted Backup",
                        subtitle = "Export Your Settings, Restore Them and Back Up Weekly.",
                        icon = Symbols.Outlined.Security,
                        onClick = { onNavigate(com.pixel.intelligentsearch.core.navigation.Route.BackupRestore) },
                        showDivider = false
                    )
                }
                item {
                    SettingsRow(
                        title = "Google Activity",
                        subtitle = "View and Manage Your Google Activity.",
                        icon = Symbols.Outlined.History,
                        onClick = {
                            try {
                                val intent = Intent(Intent.ACTION_VIEW, "https://myactivity.google.com/myactivity".toUri())
                                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                context.startActivity(intent)
                            } catch (_: Throwable) {}
                        },
                        showDivider = false,
                    )
                }
                item {
                    SettingsRow(
                        title = "Browser History",
                        subtitle = historyDestination?.subtitle ?: "View Your Search History.",
                        icon = Symbols.Outlined.TravelExplore,
                        onClick = {
                            val resolver = com.pixel.intelligentsearch.core.search.BrowserHistoryResolver
                            val destination = historyDestination ?: resolver.forContext(context, searchEngine, customEngineUrl)
                            when (destination) {
                                com.pixel.intelligentsearch.core.search.BrowserHistoryResolver.Destination.InstallTor -> showTorBrowserSettingsDialog = true
                                is com.pixel.intelligentsearch.core.search.BrowserHistoryResolver.Destination.Unavailable ->
                                    android.widget.Toast.makeText(context, destination.message, android.widget.Toast.LENGTH_LONG).show()
                                else -> {
                                    (destination as? com.pixel.intelligentsearch.core.search.BrowserHistoryResolver.Destination.App)?.note?.let {
                                        android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_LONG).show()
                                    }
                                    try {
                                        resolver.intentFor(context, destination)?.let(context::startActivity)
                                    } catch (e: Exception) {
                                        android.util.Log.w("IntelligentSearch", "Could not open browser history", e)
                                    }
                                }
                            }
                        },
                        showDivider = false,
                    )
                }
                if (isDebugUnlocked) {
                    item {
                        SettingsRow(
                            title = "Debug",
                            subtitle = "Developer Tools and Experiments.",
                            icon = Symbols.Outlined.BugReport,
                            onClick = { onNavigate(com.pixel.intelligentsearch.core.navigation.Route.Debug) },
                            showDivider = false
                        )
                    }
                }
            }

            // Always there, whatever the one-time rating line in At a Glance was answered with.
            SegmentedSettingsCard {
                item {
                    SettingsRow(
                        title = "Rate Intelligent Search",
                        subtitle = "Rate on Google Play.",
                        icon = Symbols.Outlined.Star,
                        onClick = { com.pixel.intelligentsearch.feature.search.RatingAsk.rate(context) },
                        showDivider = false
                    )
                }
                item {
                    SettingsRow(
                        title = "Send Feedback",
                        subtitle = "Email the Developer.",
                        icon = Icons.Filled.Email,
                        onClick = { com.pixel.intelligentsearch.feature.search.RatingAsk.feedback(context) },
                        showDivider = false
                    )
                }
            }

            Spacer(modifier = Modifier.height(32.dp))
            
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                val containerWidth = maxWidth
                val density = LocalDensity.current
                val fontScale = density.fontScale.coerceIn(0.85f, 1.5f)

                val textTargetWidth = (222.dp * (if (fontScale > 1f) (fontScale * 0.9f) else 1f)).coerceIn(205.dp, 255.dp)
                val remainingForPlayer = containerWidth - textTargetWidth - 12.dp
                val playerWidth = remainingForPlayer.coerceIn(80.dp, 160.dp)
                val playerHeight = playerWidth * (200f / 160f)

                // Sized for the width only: sp already follows the user's text size, so large text grows here like anywhere else
                // and wraps rather than being scaled back down.
                val baseScale = (containerWidth / 390.dp).coerceIn(0.82f, 1.0f)
                val titleFontSize = (18.8f * baseScale).coerceIn(15.0f, 18.8f).sp
                val titleLineHeight = (titleFontSize.value * 1.28f).sp

                // Without a player (below Android 13, or when the video can't be keyed) there is no bugdroid to stand
                // beside, so the thank-you centers on its own instead of leaving the bugdroid's room empty.
                val hasBugdroid = bugdroidPlayer != null
                val footerAlign = if (hasBugdroid) TextAlign.Start else TextAlign.Center
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = if (hasBugdroid) Arrangement.Start else Arrangement.Center
                ) {
                    if (hasBugdroid) {
                        BugdroidPlayer(
                            player = bugdroidPlayer,
                            clip = BugdroidClip.SETTINGS,
                            modifier = Modifier
                                .width(playerWidth)
                                .height(playerHeight),
                            scaleFactor = 0.69f
                        )

                        Spacer(modifier = Modifier.width(12.dp))
                    }

                    Column(
                        modifier = if (hasBugdroid) Modifier.weight(1f) else Modifier.widthIn(max = textTargetWidth + 40.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = if (hasBugdroid) Alignment.Start else Alignment.CenterHorizontally
                    ) {
                        Text(
                            // A plain space in the name: where the two words don't fit a line (the largest text beside
                            // the mascot) they part there, not inside "Search".
                            text = "Thank you for using\nIntelligent Search.",
                            fontSize = titleFontSize,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            lineHeight = titleLineHeight,
                            textAlign = footerAlign
                        )
                    }
                }
            }
            // Under the pill, the thank-you and the mascot rest above it at the end of the list.
            Spacer(modifier = Modifier.height(if (pillRoom > 0.dp) pillRoom + 16.dp else 32.dp))
        }
    }
}
