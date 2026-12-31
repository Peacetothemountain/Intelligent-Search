package com.pixel.intelligentsearch.feature.settings

import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import com.pixel.intelligentsearch.core.data.settings.get
import com.pixel.intelligentsearch.core.data.settings.rememberSetting
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.glance.NotificationAccess
import com.pixel.intelligentsearch.core.navigation.Route
import com.pixel.intelligentsearch.core.util.isRobolectricTest
import com.pixel.intelligentsearch.di.appEntryPoint
import android.content.SharedPreferences
import com.pixel.intelligentsearch.core.ui.expressive.ExpressiveMotionTokens
import com.pixel.intelligentsearch.core.ui.rememberAnimationsEnabled
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What turning on Smart Clipboard Suggestions gives the user, and when the app looks at what they copied. */
internal const val SMART_CLIPBOARD_DIALOG_TEXT =
    "Each time you open search, it offers a shortcut for what you last copied: open the link, call the number, or " +
        "search the text or picture. It looks only while search is open, and passwords copied from a password " +
        "manager are left out."

/** Which of Search Behavior's settings a card shows: the everyday ones, the ones under More Options, or all of them. */
internal enum class SettingsPart(val everyday: Boolean, val more: Boolean) {
    ALL(true, true),
    EVERYDAY(true, false),
    MORE(false, true)
}

/** The settings under More Options, by title. */
private val MORE_OPTIONS = setOf(
    "Smart Clipboard Suggestions", "Quick App Panel", "Recall Dismissed Notifications", "Enable Search Overlay Page",
    "Back Swipe to Enter Search Overlay Page", "Start Assistant with Voice", "Enter Opens the First App",
    "Timers and Stopwatches", "Next Alarm", "Media Controls", "Calendar Events", "Birthdays", "Show Clock"
)

/** Search Behavior: the search bar, Discover, At a Glance and the keyboard, with the rest under More Options. */
@Composable
fun SearchBehaviorScreen(
    prefs: SharedPreferences,
    onBack: () -> Unit
) = SearchBehaviorScreen(prefs = prefs, onBack = onBack, onNavigate = {})

@Composable
internal fun SearchBehaviorScreen(
    prefs: SharedPreferences,
    onBack: () -> Unit,
    onNavigate: (Route) -> Unit
) {
    val context = LocalContext.current
    val scrollState = rememberScrollState()
    val density = LocalDensity.current
    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            SettingsTopBar("Search Behavior", onBack)
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(scrollState)
                .padding(16.dp),
            contentAlignment = androidx.compose.ui.Alignment.TopCenter
        ) {
        Column(
            modifier = Modifier
                .widthIn(max = com.pixel.intelligentsearch.core.ui.FoldablePosture.READING_MAX_WIDTH_DP)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            var smartClipboard by rememberSetting(SettingsManager.SMART_CLIPBOARD_SUGGESTIONS)
            var showClipboardWarning by remember { mutableStateOf(false) }

            if (showClipboardWarning) {
                AlertDialog(
                    onDismissRequest = { showClipboardWarning = false },
                    properties = com.pixel.intelligentsearch.core.ui.rememberBlurredDialogProperties(),
                    title = { Text("Turn On Smart Clipboard?", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge) },
                    // Scrolls, so its last lines are still read at the largest text in a short window.
                    text = { Text(SMART_CLIPBOARD_DIALOG_TEXT, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.verticalScroll(rememberScrollState())) },
                    confirmButton = {
                        TextButton(onClick = {
                            smartClipboard = true
                            showClipboardWarning = false
                        }) {
                            Text("Turn On", style = MaterialTheme.typography.labelLarge)
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { showClipboardWarning = false }) {
                            Text("Cancel", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                )
            }

            SettingsSectionHeader("Layout")
            var bottomSearch by rememberSetting(SettingsManager.BOTTOM_SEARCH)
            val appContext = remember(context) { context.applicationContext ?: context }
            val lifecycle = LocalLifecycleOwner.current.lifecycle
            val notificationAccess = if (isRobolectricTest) {
                var granted by remember(appContext) { mutableStateOf(NotificationAccess.isGranted(appContext)) }
                DisposableEffect(lifecycle, appContext) {
                    val observer = LifecycleEventObserver { _, event ->
                        if (event == Lifecycle.Event.ON_RESUME) {
                            granted = NotificationAccess.isGranted(appContext)
                        }
                    }
                    lifecycle.addObserver(observer)
                    onDispose { lifecycle.removeObserver(observer) }
                }
                granted
            } else {
                produceState(initialValue = NotificationAccess.lastKnownGranted ?: false, appContext, lifecycle) {
                    lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                        value = withContext(Dispatchers.IO) { NotificationAccess.isGranted(appContext) }
                    }
                }.value
            }
            SegmentedSettingsCard {
                item {
                    SettingsRowToggle(
                        title = "Bottom Search Bar",
                        subtitle = "Position the search bar at the bottom of the screen",
                        icon = Symbols.Outlined.VerticalAlignBottom,
                        isChecked = bottomSearch,
                        onCheckedChange = { bottomSearch = it },
                        showDivider = false
                    )
                }
                attached(visible = bottomSearch) {
                    item {
                        var bottomResult by rememberSetting(SettingsManager.BOTTOM_SEARCH_RESULT)
                        SettingsRowToggle(
                            title = "Bottom Search Results",
                            subtitle = "Order search results from bottom to top above the bar",
                            icon = Symbols.Outlined.AlignVerticalBottom,
                            isChecked = bottomResult,
                            onCheckedChange = { bottomResult = it },
                            showDivider = false
                        )
                    }
                }
            }

            SettingsSectionHeader("Discover Overlay")
            val todayButton by rememberSetting(SettingsManager.TODAY_BUTTON)
            SegmentedSettingsCard {
                todaySettingsSegments(button = todayButton)
            }

            AtAGlanceSettingsCard(SettingsPart.EVERYDAY)
            KeyboardSettingsCard(SettingsPart.EVERYDAY)

            // The rest wait under More Options. Settings search opens it when the setting it found is in there.
            val searchedFor = LocalHighlightedSetting.current
            var showMore by rememberSaveable { mutableStateOf(searchedFor in MORE_OPTIONS) }
            var userExpandNonce by remember { mutableIntStateOf(0) }
            var moreSectionTopPx by remember { mutableIntStateOf(0) }
            LaunchedEffect(searchedFor) { if (searchedFor in MORE_OPTIONS) showMore = true }
            val arrow = animateFloatAsState(if (showMore) 180f else 0f, MaterialTheme.motionScheme.fastSpatialSpec(), label = "more_options")
            val animate by rememberAnimationsEnabled()
            val topRevealMarginPx = with(density) { 8.dp.roundToPx() }
            LaunchedEffect(userExpandNonce, showMore) {
                if (userExpandNonce == 0 || !showMore) return@LaunchedEffect
                // Wait one frame so AnimatedVisibility begins measuring the expanded block, then scroll in lockstep
                // with expandVertically() so scrollState.maxValue grows continuously instead of clamping at frame 2.
                withFrameNanos { }
                val startY = scrollState.value.toFloat()
                if (!animate) {
                    withFrameNanos { }
                    val target = (moreSectionTopPx - topRevealMarginPx).coerceIn(0, scrollState.maxValue)
                    if (target > scrollState.value) scrollState.scrollTo(target)
                    return@LaunchedEffect
                }
                val durationNanos = 440_000_000L
                val settleCapNanos = 600_000_000L
                scrollState.scroll {
                    var startNanos = 0L
                    var finished = false
                    while (!finished) {
                        withFrameNanos { now ->
                            if (startNanos == 0L) startNanos = now
                            val elapsed = now - startNanos
                            val rawT = (elapsed.toFloat() / durationNanos.toFloat()).coerceIn(0f, 1f)
                            val eased = FastOutSlowInEasing.transform(rawT)
                            val goalY = (moreSectionTopPx - topRevealMarginPx).coerceAtLeast(0).toFloat()
                            val desired = startY + (goalY - startY) * eased
                            val maxReachable = scrollState.maxValue.toFloat()
                            val target = desired.coerceAtMost(maxReachable)
                            val delta = target - scrollState.value.toFloat()
                            if (delta > 0.5f) {
                                scrollBy(delta)
                            }
                            val reachedGoal = scrollState.value.toFloat() >= goalY - 1f
                            finished = (rawT >= 1f && (reachedGoal || elapsed >= settleCapNanos)) || goalY <= startY
                        }
                    }
                }
            }
            // One item of the page, so the space above the rows opens and closes with them.
            Column(
                modifier = Modifier.onGloballyPositioned { coords ->
                    moreSectionTopPx = coords.positionInParent().y.roundToInt()
                }
            ) {
                SegmentedSettingsCard(Modifier.semantics { stateDescription = if (showMore) "Expanded" else "Collapsed" }) {
                    item {
                        SettingsRow(
                            title = "More Options",
                            subtitle = "Clipboard, Quick App Panel, navigation, voice, and At a Glance",
                            icon = Symbols.Outlined.Tune,
                            onClick = {
                                val opening = !showMore
                                showMore = opening
                                if (opening) userExpandNonce++
                            },
                            showDivider = false,
                            trailingIcon = Symbols.Filled.ExpandMore,
                            trailingIconTurn = { arrow.value }
                        )
                    }
                }
                AnimatedVisibility(
                    visible = showMore,
                    enter = ExpressiveMotionTokens.Reveal.blockEnter,
                    exit = ExpressiveMotionTokens.Reveal.blockExit
                ) {
                    Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        SettingsSectionHeader("Suggestions")
                        SegmentedSettingsCard {
                            item {
                                SettingsRowToggle(
                                    title = "Smart Clipboard Suggestions",
                                    subtitle = "Offer quick actions for copied links, numbers, text, and images",
                                    icon = Symbols.Outlined.ContentPaste,
                                    isChecked = smartClipboard,
                                    onCheckedChange = {
                                        if (it) {
                                            showClipboardWarning = true
                                        } else {
                                            smartClipboard = false
                                        }
                                    },
                                    showDivider = false
                                )
                            }
                            item {
                                SettingsRow(
                                    title = "Quick App Panel",
                                    subtitle = "Choose pinned apps, automatic suggestions, and panel size",
                                    icon = Symbols.Outlined.ViewCompact,
                                    onClick = { onNavigate(Route.AppSearch) },
                                    showDivider = false
                                )
                            }
                            attached(visible = notificationAccess) {
                                item {
                                    var recallDismissed by rememberSetting(SettingsManager.RECALL_DISMISSED_NOTIFICATIONS) {
                                        if (!prefs[SettingsManager.RECALL_DISMISSED_NOTIFICATIONS]) {
                                            context.appEntryPoint.notificationIndex().clearDismissed()
                                        }
                                    }
                                    SettingsRowToggle(
                                        title = "Recall Dismissed Notifications",
                                        subtitle = "Keep dismissed notifications searchable for 24 hours",
                                        icon = Symbols.Outlined.History,
                                        isChecked = recallDismissed,
                                        onCheckedChange = { recallDismissed = it },
                                        showDivider = false
                                    )
                                }
                            }
                        }

                        SettingsSectionHeader("Overlay and Navigation")
                        SegmentedSettingsCard {
                            item {
                                var enableSearchOverlay by rememberSetting(SettingsManager.SEARCH_OVERLAY_ENABLED) {
                                    updateWidgets(context)
                                    if (!prefs[SettingsManager.SEARCH_OVERLAY_ENABLED]) {
                                        com.pixel.intelligentsearch.core.system.OverlayDismissal.request()
                                    }
                                }
                                SettingsRowToggle(
                                    title = "Enable Search Overlay Page",
                                    subtitle = "When off, tapping the search bar widget opens Google Search instead",
                                    icon = Symbols.Outlined.Layers,
                                    isChecked = enableSearchOverlay,
                                    onCheckedChange = { enableSearchOverlay = it },
                                    showDivider = false
                                )
                            }
                            item {
                                var settingsBackToSearchOverlay by rememberSetting(SettingsManager.BACK_TO_SEARCH_OVERLAY) {}
                                SettingsRowToggle(
                                    title = "Back Swipe to Enter Search Overlay Page",
                                    subtitle = "Return to search when swiping back from Settings",
                                    icon = Symbols.AutoMirrored.Outlined.ArrowBack,
                                    isChecked = settingsBackToSearchOverlay,
                                    onCheckedChange = { settingsBackToSearchOverlay = it },
                                    showDivider = false
                                )
                            }
                        }

                        KeyboardSettingsCard(SettingsPart.MORE)
                        AtAGlanceSettingsCard(SettingsPart.MORE)
                    }
                }
            }
        }
        }
    }
}
