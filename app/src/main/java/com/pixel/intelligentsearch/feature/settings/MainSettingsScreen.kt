package com.pixel.intelligentsearch.feature.settings

import com.pixel.intelligentsearch.core.navigation.Route
import com.pixel.intelligentsearch.core.theme.pageTrack
import com.pixel.intelligentsearch.core.ui.expressive.MatteShell
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import com.pixel.intelligentsearch.core.data.settings.rememberSetting
import com.pixel.intelligentsearch.core.ui.TorBrowserInstallDialog
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.pixel.intelligentsearch.core.data.SettingsManager
import androidx.core.net.toUri
import com.pixel.intelligentsearch.feature.tabs.ui.blurBands
import com.pixel.intelligentsearch.feature.tabs.ui.topBarTint
import kotlin.math.ceil

// -----------------------------------------------------------------------------------------
// MAIN SETTINGS
// -----------------------------------------------------------------------------------------
@Composable
fun MainSettingsScreen(
    prefs: SharedPreferences,
    onNavigate: (Route) -> Unit,
    onBack: () -> Unit,
    context: Context,
    bugdroidPlayer: BugdroidVideo? = null,
    showTutorial: Boolean = false,
    /** Room the floating pill takes over the bottom of the page (above the navigation bar), so the end clears it. */
    pillRoom: androidx.compose.ui.unit.Dp = 0.dp,
    /** True while Settings' main page is the active destination (false during exit transitions or other tabs). */
    isActive: Boolean = true,
    /** Called with a setting title before navigating from Search-in-Settings so the destination pulses it. */
    onHighlightSetting: (String) -> Unit = {}
) {
    var showInfoDialog by remember { mutableStateOf(false) }
    var isSearching by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var resumeTick by remember { mutableIntStateOf(0) }
    var isResumed by remember { mutableStateOf(false) }
    val resumedOnce = remember { booleanArrayOf(false) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        isResumed = true
        if (resumedOnce[0]) resumeTick++ else resumedOnce[0] = true
        onPauseOrDispose { isResumed = false }
    }

    BackHandler(enabled = isSearching) {
        isSearching = false
        searchQuery = ""
    }

    val rawDebugUnlocked by rememberSetting(SettingsManager.DEBUG_UNLOCKED)
    val isDebugUnlocked = rawDebugUnlocked
    val searchResults = remember(searchQuery, isDebugUnlocked) {
        SettingsSearchIndex.search(searchQuery, includeDebug = isDebugUnlocked)
    }

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            if (isSearching) {
                SettingsSearchTopBar(
                    query = searchQuery,
                    onQueryChange = { searchQuery = it },
                    onClose = {
                        isSearching = false
                        searchQuery = ""
                    }
                )
            } else {
                SettingsTopBar(
                    "Settings",
                    onBack = onBack,
                    actions = {
                        SearchToggleButton(
                            open = false,
                            onToggle = { isSearching = true }
                        )
                        IconButton(onClick = { showInfoDialog = true }) {
                            Icon(Symbols.Outlined.Info, contentDescription = "Developer Note")
                        }
                    }
                )
            }
        }
    ) { padding ->
        val scrollState = rememberScrollState()
        var footerTopPx by remember { mutableFloatStateOf(0f) }
        var footerBottomPx by remember { mutableFloatStateOf(0f) }

        if (showInfoDialog) {
            SearchRoleInfoDialog(
                context = context,
                onOpenDeviceHealth = { tab ->
                    showInfoDialog = false
                    onNavigate(Route.DeviceHealth(initialTab = tab))
                },
                onDismiss = { showInfoDialog = false }
            )
        }

        // While the system blurs, the page scrolls on under the top bar and the pill, and softens into a blur there
        // (the top one comes in over the first 40 dp of scroll, under a tint of the page's color); otherwise it stops
        // at the bar, as it always did.
        val blurOn = com.pixel.intelligentsearch.feature.tabs.ui.rememberProgressiveBlurOn()
        val density = LocalDensity.current
        val layoutDirection = androidx.compose.ui.platform.LocalLayoutDirection.current
        val topRoom = padding.calculateTopPadding()
        val topBlurRampPx = with(density) { com.pixel.intelligentsearch.feature.tabs.ui.TOP_BLUR_RAMP.toPx() }
        val topBlur = remember(scrollState, topBlurRampPx) {
            { (scrollState.value / topBlurRampPx).coerceIn(0f, 1f) }
        }
        val contentTopPadPx = with(density) { ((if (blurOn) topRoom else 0.dp) + 16.dp).toPx() }

        // Defer attaching TextureView and starting the hardware H.264 decoder until the mascot is in the viewport,
        // releasing the codec and decoder thread whenever scrolled away, covered by the tutorial, or paused.
        val bugdroidInView by remember(scrollState, contentTopPadPx, bugdroidPlayer) {
            derivedStateOf {
                if (bugdroidPlayer == null) return@derivedStateOf false
                val vp = scrollState.viewportSize
                val top = footerTopPx
                val bottom = footerBottomPx
                if (vp <= 0 || bottom <= top) return@derivedStateOf false
                val topInViewport = contentTopPadPx + top - scrollState.value
                val bottomInViewport = contentTopPadPx + bottom - scrollState.value
                bottomInViewport > 0f && topInViewport < vp.toFloat()
            }
        }
        val shouldPlayBugdroid = bugdroidPlayer != null && isResumed && isActive && !showTutorial && bugdroidInView
        if (bugdroidPlayer != null) {
            DisposableEffect(bugdroidPlayer, shouldPlayBugdroid) {
                if (shouldPlayBugdroid) bugdroidPlayer.play() else bugdroidPlayer.pause()
                onDispose {
                    if (shouldPlayBugdroid) bugdroidPlayer.pause()
                }
            }
        }

        // Gate the bottom blur band when the last content item sits cleanly above the pill blur region (at the bottom
        // of the scroll or on tall screens), avoiding continuous full-page blurBands re-recording while the mascot plays.
        val rawPillBlur = com.pixel.intelligentsearch.feature.tabs.ui.LocalPillBlur.current
        val bottomBandPx = rawPillBlur?.let { ceil(with(density) { it.height.toPx() }) } ?: 0f
        val gatedPillBlur = remember(rawPillBlur, scrollState, contentTopPadPx, bottomBandPx) {
            rawPillBlur?.let { pill ->
                com.pixel.intelligentsearch.feature.tabs.ui.PillBlur(pill.height) {
                    val base = pill.strength()
                    val vp = scrollState.viewportSize
                    val bottom = footerBottomPx
                    if (base <= 0f || (vp > 0 && bottom > 0f && contentTopPadPx + bottom - scrollState.value <= vp.toFloat() - bottomBandPx)) {
                        0f
                    } else {
                        base
                    }
                }
            }
        }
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
                            bottom = gatedPillBlur
                        )
                )
                .verticalScroll(scrollState)
                .then(if (blurOn) Modifier.padding(top = topRoom, bottom = padding.calculateBottomPadding()) else Modifier)
                .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
            if (isSearching && searchQuery.isNotBlank()) {
                if (searchResults.isEmpty()) {
                    SettingsCard {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 24.dp)
                                .semantics { liveRegion = LiveRegionMode.Polite },
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Symbols.Outlined.SearchOff,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(32.dp)
                            )
                            Text(
                                text = "No Settings Match",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Try searching for theme, widget, backup, haptics, or permissions.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                } else {
                    SegmentedSettingsCard {
                        searchResults.forEach { entry ->
                            item {
                                SettingsRow(
                                    title = entry.title,
                                    subtitle = "${entry.section} · ${entry.subtitle}",
                                    icon = entry.icon,
                                    onClick = {
                                        onHighlightSetting(entry.highlightKey)
                                        isSearching = false
                                        searchQuery = ""
                                        onNavigate(entry.route)
                                    },
                                    showDivider = false
                                )
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(if (pillRoom > 0.dp) pillRoom + 16.dp else 32.dp))
                return@Column
            }

            // Offered until everything is set up or the user says they're done; resolved off the main thread while
            // keeping the last known value across resumes and sub-page returns so the card doesn't jump.
            val appContext = remember(context) { context.applicationContext ?: context }
            val setupSummary by produceState(
                initialValue = SetupChecklist.lastProgress(prefs),
                appContext, prefs, resumeTick
            ) {
                value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    SetupChecklist.progressIfOffered(appContext, prefs)
                }
            }
            setupSummary?.let { (setupDone, setupTotal) ->
                SettingsCard {
                    SettingsRow(
                        title = "Finish Setting Up",
                        subtitle = "$setupDone of $setupTotal Done. Let Search Find Your Contacts and Files.",
                        icon = Symbols.Outlined.Checklist,
                        onClick = { onNavigate(Route.Setup) },
                        showDivider = false
                    )
                }
            }
            SegmentedSettingsCard {
                item {
                    SettingsRow(
                        title = "Appearance",
                        subtitle = "Theme, Custom Icons, Visual Effects and Wallpaper.",
                        icon = Symbols.Outlined.Palette,
                        onClick = { onNavigate(Route.Appearance) },
                        showDivider = false,
                    )
                }
                item {
                    SettingsRow(
                        title = "Search Sources",
                        subtitle = "Apps, Web, Contacts, Files and Calculator.",
                        icon = Symbols.Outlined.SavedSearch,
                        onClick = { onNavigate(Route.SearchSources) },
                        showDivider = false,
                    )
                }
                item {
                    SettingsRow(
                        title = "Search Behavior",
                        subtitle = "Layout, Overlay, Discover, Keyboard, Voice and Haptics.",
                        icon = Symbols.Outlined.Tune,
                        onClick = { onNavigate(Route.SearchBehavior) },
                        showDivider = false,
                    )
                }
                item {
                    SettingsRow(
                        title = "Widget Customization",
                        subtitle = "Colors, Icons, Shortcuts and Profiles for the Search Bar Widget.",
                        icon = Symbols.Outlined.Widgets,
                        onClick = { onNavigate(Route.WidgetCustomization) },
                        showDivider = false,
                    )
                }
                item {
                    SettingsRow(
                        title = "Launch Portal",
                        subtitle = "Search Tile, Home Screen Shortcut, Notification Shortcut and Floating Search Button.",
                        icon = Symbols.Outlined.RocketLaunch,
                        onClick = { onNavigate(Route.LaunchPortal) },
                        showDivider = false,
                    )
                }
            }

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
                        onClick = { onNavigate(Route.BackupRestore) },
                        showDivider = false
                    )
                }
                item {
                    SettingsRow(
                        title = "Device Health & Security",
                        subtitle = "Battery Diagnostics, Memory Pressure and Hardware Security.",
                        icon = Symbols.Outlined.VerifiedUser,
                        onClick = { onNavigate(Route.DeviceHealth()) },
                        showDivider = false
                    )
                }
                if (searchEngine == "Google") {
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
                            onClick = { onNavigate(Route.Debug) },
                            showDivider = false
                        )
                    }
                }
            }

            // Always there: Setup Checklist remains recoverable after dismissal, alongside Play rating and feedback.
            SegmentedSettingsCard {
                item {
                    SettingsRow(
                        title = "Setup Checklist & Tutorial",
                        subtitle = "Permissions, Default Search Engine and App Tour.",
                        icon = Symbols.Outlined.Checklist,
                        onClick = { onNavigate(Route.Setup) },
                        showDivider = false
                    )
                }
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
                        icon = Symbols.Filled.Email,
                        onClick = { com.pixel.intelligentsearch.feature.search.RatingAsk.feedback(context) },
                        showDivider = false
                    )
                }
            }

            Spacer(modifier = Modifier.height(32.dp))
            
            BoxWithConstraints(
                modifier = Modifier
                    .onPlaced { coords ->
                        val top = coords.positionInParent().y
                        footerTopPx = top
                        footerBottomPx = top + coords.size.height
                    }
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
                            scaleFactor = 0.69f,
                            attachVideo = shouldPlayBugdroid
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

@Composable
private fun SettingsSearchTopBar(
    query: String,
    onQueryChange: (String) -> Unit,
    onClose: () -> Unit
) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }
    TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = Color.Transparent,
            scrolledContainerColor = Color.Transparent
        ),
        navigationIcon = {
            IconButton(onClick = onClose) {
                Icon(
                    imageVector = Symbols.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = "Close search"
                )
            }
        },
        title = {
            MatteShell(
                shape = RoundedCornerShape(24.dp),
                containerColor = MaterialTheme.colorScheme.pageTrack(0.65f),
                border = null,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = 8.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp)
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Symbols.Outlined.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        val fieldState = rememberTextFieldState(query)
                        LaunchedEffect(query) {
                            if (fieldState.text.toString() != query) {
                                fieldState.setTextAndPlaceCursorAtEnd(query)
                            }
                        }
                        LaunchedEffect(fieldState) {
                            snapshotFlow { fieldState.text.toString() }.collect { current ->
                                if (current != query) onQueryChange(current)
                            }
                        }
                        if (query.isEmpty()) {
                            Text(
                                text = "Search settings",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        BasicTextField(
                            state = fieldState,
                            lineLimits = TextFieldLineLimits.SingleLine,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(
                                color = MaterialTheme.colorScheme.onSurface
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(focusRequester)
                                .testTag("settings_search_input")
                        )
                    }
                    if (query.isNotEmpty()) {
                        IconButton(
                            onClick = { onQueryChange("") },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Symbols.Outlined.Close,
                                contentDescription = "Clear search",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
    )
}
