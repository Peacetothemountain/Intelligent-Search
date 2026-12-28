package com.pixel.intelligentsearch.feature.settings

import android.content.Context
import android.content.SharedPreferences
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.rememberSetting
import com.pixel.intelligentsearch.core.navigation.Route
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import com.pixel.intelligentsearch.feature.tabs.ui.blurBands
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
    onHighlightSetting: (String) -> Unit = {},
    /** Called with a dropdown setting title before navigating so the destination opens its menu on arrival. */
    onAutoOpenSetting: (String) -> Unit = {},
    /** Reports whether the halftone bottom search bar is open so the floating tab pill steps aside. */
    onSearchingChanged: (Boolean) -> Unit = {}
) {
    var showInfoDialog by remember { mutableStateOf(false) }
    var isSearching by rememberSaveable { mutableStateOf(false) }
    val searchField = rememberTextFieldState()
    // Derived boolean keeps keystrokes from recomposing the whole Scaffold, TopBar, and BugdroidPlayer;
    // only [SettingsSearchResultsBody] below observes searchField.text directly.
    val hasSearchQuery by remember(searchField) { derivedStateOf { searchField.text.isNotBlank() } }
    var resumeTick by remember { mutableIntStateOf(0) }
    var isResumed by remember { mutableStateOf(false) }
    val resumedOnce = remember { booleanArrayOf(false) }
    val latestOnSearchingChanged = rememberUpdatedState(onSearchingChanged)
    LaunchedEffect(isSearching) {
        latestOnSearchingChanged.value(isSearching)
    }
    DisposableEffect(Unit) {
        onDispose { latestOnSearchingChanged.value(false) }
    }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        isResumed = true
        if (resumedOnce[0]) resumeTick++ else resumedOnce[0] = true
        onPauseOrDispose { isResumed = false }
    }

    fun closeSearch() {
        isSearching = false
        searchField.clearText()
    }

    BackHandler(enabled = isSearching) {
        closeSearch()
    }

    val rawDebugUnlocked by rememberSetting(SettingsManager.DEBUG_UNLOCKED)
    val isDebugUnlocked = rawDebugUnlocked

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            SettingsSearchTopBar(
                title = "Settings",
                open = isSearching,
                query = searchField,
                placeholder = "Search settings",
                onOpen = { isSearching = true },
                onClose = { closeSearch() },
                onBack = onBack,
                inputTestTag = "settings_search_input",
                trailingActions = {
                    IconButton(onClick = { showInfoDialog = true }) {
                        Icon(Symbols.Outlined.Info, contentDescription = "Developer note")
                    }
                }
            )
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

        // While the system blurs, cards scroll under the top bar and the pill, softening into a blur that dissolves
        // cleanly into the page glow (no dark top scrim/shadow); otherwise content stops below the bar.
        val blurOn = com.pixel.intelligentsearch.feature.tabs.ui.rememberProgressiveBlurOn()
        val density = LocalDensity.current
        val layoutDirection = androidx.compose.ui.platform.LocalLayoutDirection.current
        val topRoom = padding.calculateTopPadding()
        val topBlurRampPx = with(density) { 16.dp.toPx() }
        val topBlur = remember(scrollState, topBlurRampPx) {
            { (scrollState.value / topBlurRampPx).coerceIn(0f, 1f) }
        }
        val contentTopPadPx = with(density) { ((if (blurOn) topRoom else 0.dp) + 16.dp).toPx() }

        // Defer attaching TextureView and starting the hardware HEVC decoder until the mascot rises above the
        // floating pill (not hidden behind it on tall phones) and the Settings slide-in transition has landed.
        val pillCoverPx = with(density) { (if (isSearching) 0.dp else pillRoom).toPx() }
        var entranceSettled by remember { mutableStateOf(com.pixel.intelligentsearch.core.util.isRobolectricTest) }
        LaunchedEffect(Unit) {
            if (!entranceSettled) {
                kotlinx.coroutines.delay(220L)
                entranceSettled = true
            }
        }
        val bugdroidInView by remember(scrollState, contentTopPadPx, pillCoverPx, bugdroidPlayer) {
            derivedStateOf {
                if (bugdroidPlayer == null) return@derivedStateOf false
                val vp = scrollState.viewportSize
                val top = footerTopPx
                val bottom = footerBottomPx
                if (vp <= 0 || bottom <= top) return@derivedStateOf false
                val topInViewport = contentTopPadPx + top - scrollState.value
                val bottomInViewport = contentTopPadPx + bottom - scrollState.value
                bottomInViewport > 0f && topInViewport < vp.toFloat() - pillCoverPx
            }
        }
        // Keep the mascot unmounted on Frame 0 while it rests behind or below the floating pill so cold start
        // skips its GraphicsLayers, AGSL shaders, poster decode, and 30fps blurBands collisions; mounts as soon
        // as the user starts scrolling or when already above the pill on tablets/Robolectric goldens.
        val bugdroidNearView by remember(scrollState, contentTopPadPx, pillCoverPx, bugdroidPlayer) {
            derivedStateOf {
                if (bugdroidPlayer == null) return@derivedStateOf false
                if (com.pixel.intelligentsearch.core.util.isRobolectricTest) return@derivedStateOf true
                val vp = scrollState.viewportSize
                val top = footerTopPx
                val bottom = footerBottomPx
                if (vp <= 0 || bottom <= top) return@derivedStateOf false
                val topInViewport = contentTopPadPx + top - scrollState.value
                val bottomInViewport = contentTopPadPx + bottom - scrollState.value
                val visibleBottom = vp.toFloat() - pillCoverPx
                val abovePill = bottomInViewport > 0f && topInViewport < visibleBottom
                val approachingWhileScrolling = scrollState.value > 0 && topInViewport < vp * 1.4f && bottomInViewport > -vp * 0.4f
                abovePill || approachingWhileScrolling
            }
        }
        val shouldPlayBugdroid = bugdroidPlayer != null && isResumed && isActive && !showTutorial && bugdroidInView && entranceSettled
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
        var contentBottomPx by remember { mutableFloatStateOf(0f) }
        val rawPillBlur = com.pixel.intelligentsearch.feature.tabs.ui.LocalPillBlur.current
        val bottomBandPx = rawPillBlur?.let { ceil(with(density) { it.height.toPx() }) } ?: 0f
        val gatedPillBlur = remember(rawPillBlur, scrollState, contentTopPadPx, bottomBandPx) {
            rawPillBlur?.let { pill ->
                com.pixel.intelligentsearch.feature.tabs.ui.PillBlur(pill.height) {
                    val base = pill.strength()
                    val vp = scrollState.viewportSize
                    val bottom = maxOf(footerBottomPx, contentBottomPx)
                    if (base <= 0f || (vp > 0 && bottom > 0f && contentTopPadPx + bottom - scrollState.value <= vp.toFloat() - bottomBandPx)) {
                        0f
                    } else {
                        base
                    }
                }
            }
        }
        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (!blurOn) Modifier.padding(padding)
                        else Modifier
                            .padding(start = padding.calculateStartPadding(layoutDirection), end = padding.calculateEndPadding(layoutDirection))
                            .blurBands(
                                top = topRoom + com.pixel.intelligentsearch.feature.tabs.ui.BLUR_SHARP_GAP,
                                topStrength = topBlur,
                                bottom = if (isSearching) null else gatedPillBlur,
                                fadeTopEdge = true
                            )
                    )
                    // Layout-phase IME inset (above nav bar) avoids recomposing all of MainSettingsScreen on every IME frame.
                    .then(
                        if (isSearching) {
                            Modifier.windowInsetsPadding(
                                WindowInsets.ime.exclude(WindowInsets.navigationBars).only(WindowInsetsSides.Bottom)
                            )
                        } else {
                            Modifier
                        }
                    )
                    .verticalScroll(scrollState)
                    .then(if (blurOn) Modifier.padding(top = topRoom, bottom = padding.calculateBottomPadding()) else Modifier)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
            if (isSearching && hasSearchQuery) {
                com.pixel.intelligentsearch.core.ui.FoldableCenteredPane {
                    SettingsSearchResultsBody(
                        searchField = searchField,
                        includeDebug = isDebugUnlocked,
                        onSelectEntry = { entry ->
                            onHighlightSetting(entry.highlightKey)
                            closeSearch()
                            onNavigate(entry.route)
                        }
                    )
                }
                Spacer(modifier = Modifier.height(24.dp))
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
            // A weekly backup that stopped working says so here too: nothing else brings the user back to its page.
            val autoBackupFailing by produceState(initialValue = false, appContext, resumeTick) {
                value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    com.pixel.intelligentsearch.core.backup.AutoBackup(appContext).let { it.isEnabled && it.lastFailure != null }
                }
            }
            val holidayPromptDue = rememberHolidayThemePromptDue()
            val searchEngine by rememberSetting(SettingsManager.SEARCH_ENGINE)
            val customEngineName by rememberSetting(SettingsManager.CUSTOM_SEARCH_ENGINE_NAME)
            val searchEngineName = if (searchEngine == "Custom") customEngineName.ifBlank { searchEngine } else searchEngine
            val webSuggestions by rememberSetting(SettingsManager.SEARCH_WEB_SUGGESTIONS)
            val filesSummary = "Folders, photos, text in images"

            val primarySettingsCards: @Composable () -> Unit = {
                setupSummary?.let { (setupDone, setupTotal) ->
                    SettingsCard {
                        SettingsRow(
                            title = "Finish setting up",
                            subtitle = "$setupDone of $setupTotal done. Let search find your contacts and files.",
                            icon = Symbols.Outlined.Checklist,
                            onClick = { onNavigate(Route.Setup) },
                            showDivider = false
                        )
                    }
                }
                if (holidayPromptDue) {
                    HolidayThemeSettingsCard(
                        onOpenThemeSettings = {
                            onHighlightSetting(HolidayThemePrompt.APP_THEME_TITLE)
                            onAutoOpenSetting(HolidayThemePrompt.APP_THEME_TITLE)
                            onNavigate(Route.Appearance)
                        }
                    )
                }
                SettingsSectionHeader("Look and feel")
                SegmentedSettingsCard {
                    item {
                        SettingsRow(
                            title = "Appearance",
                            subtitle = "Theme, icons, wallpaper",
                            icon = TonedIcon(Symbols.Outlined.Palette, SettingsTone.LOOK),
                            onClick = { onNavigate(Route.Appearance) },
                            showDivider = false
                        )
                    }
                    item {
                        SettingsRow(
                            title = "Search page",
                            subtitle = "Bar position, keyboard, voice",
                            icon = TonedIcon(Symbols.Outlined.VerticalAlignBottom, SettingsTone.LOOK),
                            onClick = { onNavigate(Route.SearchBehavior) },
                            showDivider = false
                        )
                    }
                    item {
                        SettingsRow(
                            title = "Discover",
                            subtitle = "Cards, order, At a Glance",
                            icon = TonedIcon(Symbols.Outlined.Today, SettingsTone.LOOK),
                            onClick = { onNavigate(Route.Discover) },
                            showDivider = false
                        )
                    }
                }
                SettingsSectionHeader("Search")
                SegmentedSettingsCard {
                    item {
                        SettingsRow(
                            title = "Results",
                            subtitle = "Apps, contacts, calculator, order",
                            icon = TonedIcon(Symbols.Outlined.SavedSearch, SettingsTone.SEARCH),
                            onClick = { onNavigate(Route.SearchSources) },
                            showDivider = false
                        )
                    }
                    item {
                        SettingsRow(
                            title = "Web and AI Answers",
                            subtitle = "$searchEngineName, ${if (webSuggestions) "suggestions on" else "suggestions off"}",
                            icon = TonedIcon(Symbols.Outlined.Language, SettingsTone.SEARCH),
                            onClick = { onNavigate(Route.WebSearch) },
                            showDivider = false
                        )
                    }
                    item {
                        SettingsRow(
                            title = "Files",
                            subtitle = filesSummary,
                            icon = TonedIcon(Symbols.Outlined.Folder, SettingsTone.SEARCH),
                            onClick = { onNavigate(Route.FileSearch) },
                            showDivider = false
                        )
                    }
                }
            }

            val secondarySettingsCards: @Composable () -> Unit = {
                SettingsSectionHeader("Home screen")
                SegmentedSettingsCard {
                    item {
                        SettingsRow(
                            title = "Widget and shortcuts",
                            subtitle = "Bar style, Quick Settings, floating button",
                            icon = TonedIcon(Symbols.Outlined.Widgets, SettingsTone.HOME),
                            onClick = { onNavigate(Route.LaunchPortal) },
                            showDivider = false
                        )
                    }
                }
                SettingsSectionHeader("Phone")
                SegmentedSettingsCard {
                    item {
                        SettingsRow(
                            title = "Backup",
                            subtitle = if (autoBackupFailing) "Automatic backup needs attention" else "Export, restore, weekly backups",
                            icon = TonedIcon(Symbols.Outlined.Security, SettingsTone.PHONE),
                            onClick = { onNavigate(Route.BackupRestore) },
                            showDivider = false
                        )
                    }
                    item {
                        SettingsRow(
                            title = "Health and about",
                            subtitle = "Battery, activity, feedback",
                            icon = TonedIcon(Symbols.Outlined.Info, SettingsTone.PHONE),
                            onClick = { onNavigate(Route.About) },
                            showDivider = false
                        )
                    }
                }
            }

            val bugdroidFooter: @Composable () -> Unit = {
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
                    val footerDensity = LocalDensity.current
                    val fontScale = footerDensity.fontScale.coerceIn(0.85f, 1.5f)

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
                            if (bugdroidNearView) {
                                BugdroidPlayer(
                                    player = bugdroidPlayer,
                                    clip = BugdroidClip.SETTINGS,
                                    modifier = Modifier
                                        .width(playerWidth)
                                        .height(playerHeight),
                                    scaleFactor = 0.69f,
                                    attachVideo = shouldPlayBugdroid
                                )
                            } else {
                                Spacer(
                                    modifier = Modifier
                                        .width(playerWidth)
                                        .height(playerHeight)
                                )
                            }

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
            }

            val posture = com.pixel.intelligentsearch.core.ui.rememberEffectiveFoldablePosture()
            val containerStartInsetDp = padding.calculateLeftPadding(layoutDirection) + 16.dp
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val twoPaneSplit = if (maxWidth >= 680.dp) {
                    posture.verticalSplit(
                        containerWidthDp = maxWidth,
                        containerStartOffsetDp = containerStartInsetDp,
                        minGapDp = if (posture.isBookPosture) 28.dp else 20.dp,
                        minLeftDp = 300.dp,
                        minRightDp = 300.dp,
                        fallbackLeftFraction = 0.50f,
                        allowWithoutHinge = true
                    )
                } else {
                    null
                }
                if (twoPaneSplit != null) {
                    com.pixel.intelligentsearch.core.ui.FoldableTwoPaneRow(
                        split = twoPaneSplit,
                        modifier = Modifier.onPlaced { coords ->
                            contentBottomPx = coords.positionInParent().y + coords.size.height
                        },
                        left = {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(16.dp)
                            ) {
                                primarySettingsCards()
                            }
                        },
                        right = {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(16.dp)
                            ) {
                                secondarySettingsCards()
                                Spacer(modifier = Modifier.height(8.dp))
                                bugdroidFooter()
                            }
                        }
                    )
                } else {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        primarySettingsCards()
                        secondarySettingsCards()
                        Spacer(modifier = Modifier.height(32.dp))
                        bugdroidFooter()
                    }
                }
            }
            // Under the floating tab pill, the thank-you and the mascot rest clear at the end of the list.
            Spacer(modifier = Modifier.height(if (isSearching) 24.dp else if (pillRoom > 0.dp) pillRoom + 16.dp else 32.dp))
            }
        }
    }
}

/** Scoped search results list so keystrokes recompose only the matching rows instead of all of [MainSettingsScreen]. */
@Composable
private fun SettingsSearchResultsBody(
    searchField: androidx.compose.foundation.text.input.TextFieldState,
    includeDebug: Boolean,
    onSelectEntry: (SettingsSearchEntry) -> Unit
) {
    val searchQuery = searchField.text.toString()
    val searchResults = remember(searchQuery, includeDebug) {
        SettingsSearchIndex.search(searchQuery, includeDebug = includeDebug)
    }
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
                    text = "No settings match",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Try searching for theme, widget, backup, haptics or permissions",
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
                        onClick = { onSelectEntry(entry) },
                        showDivider = false
                    )
                }
            }
        }
    }
}
