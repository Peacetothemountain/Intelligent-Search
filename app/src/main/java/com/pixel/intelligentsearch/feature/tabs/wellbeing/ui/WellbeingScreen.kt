package com.pixel.intelligentsearch.feature.tabs.wellbeing.ui

import androidx.compose.runtime.mutableIntStateOf
import com.pixel.intelligentsearch.feature.tabs.ui.*
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import com.pixel.intelligentsearch.feature.settings.TutorialManager
import com.pixel.intelligentsearch.feature.settings.tutorialSpot
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.pixel.intelligentsearch.core.wellbeing.WellbeingPrefs
import com.pixel.intelligentsearch.feature.tabs.PageChrome
import com.pixel.intelligentsearch.feature.tabs.wellbeing.model.Fmt
import com.pixel.intelligentsearch.feature.tabs.wellbeing.model.Period
import com.pixel.intelligentsearch.feature.tabs.wellbeing.model.Range
import com.pixel.intelligentsearch.feature.tabs.wellbeing.model.WellbeingModel
import kotlinx.coroutines.launch
import kotlin.math.abs

/** Where the page is: waiting for its first look, no Usage Access, reading, or ready. */
@Stable
sealed interface Load {
    data object Waiting : Load
    data object NoAccess : Load
    @Immutable data class Loading(val done: Int, val total: Int, val first: Boolean) : Load
    @Stable class Ready(val model: WellbeingModel, val fresh: Boolean) : Load
}

/**
 * What the page's buttons hand to the phone. [openDigitalWellbeing] and [openTimer] are null where nothing on the phone
 * opens them, and their buttons aren't shown.
 */
@Immutable
data class WellbeingActions(
    val grantAccess: () -> Unit = {},
    val openDigitalWellbeing: (() -> Unit)? = {},
    val openTimer: ((String) -> Unit)? = {},
    val openNotifications: (String) -> Unit = {},
    val clearHistory: () -> Unit = {},
    val setDailyGoal: (Int?) -> Unit = {}
)

enum class Sheet { About, Clear, Goal }

/**
 * The page's own state: the period, the selected bar, the open app row, the list's toggles, what is shown over the page
 * and how far it is scrolled. It is saved with the screen ([Saver]), so Android recreating the activity ("Don't keep
 * activities", the app stopped in the background) brings the page back exactly as it was left.
 */
@Stable
class ViewState(
    range: Range = Range.Day, day: java.time.LocalDate? = null, sel: Int? = null, open: String? = null, recap: Boolean = false,
    recapSlide: Int = 0, sheet: Sheet? = null, showAll: Boolean = false, leastFollowed: Boolean = false,
    lastToday: java.time.LocalDate? = null, scrollTo: Int? = null, scrollToIndex: Int? = null,
    showGoalLine: Boolean = false, recapWeekStart: java.time.LocalDate? = null
) {
    var period by mutableStateOf<Period?>(day?.let { Period(range, it) })
    private var selected by mutableStateOf(sel)
    /** The selected bar or hour. Picking another (or none) closes an open app row: the list below it is then another. */
    var sel: Int?
        get() = selected
        set(v) {
            if (v != selected) open = null
            selected = v
        }
    var open by mutableStateOf(open)
    var showAll by mutableStateOf(showAll)
    var leastFollowed by mutableStateOf(leastFollowed)
    var recap by mutableStateOf(recap)
    var recapSlide by mutableIntStateOf(recapSlide)
    /** Start date of the specific completed week open in [RecapLayer], or null for the latest full week. */
    var recapWeekStart by mutableStateOf(recapWeekStart)
    /** On Week view, whether the dashed reference line shows the Daily Goal instead of Your Usual Day. */
    var showGoalLine by mutableStateOf(showGoalLine)
    var sheet by mutableStateOf(sheet)
    /** The day that was today when the page last showed; when the date moves on, a page on that day follows it. */
    var lastToday: java.time.LocalDate? = lastToday
    val listState = LazyListState()
    /** A scroll position to go back to once the page has its content again (after the activity was recreated). */
    var scrollTo: Int? = scrollTo
    var scrollToIndex: Int? = scrollToIndex
    /** The period whose chart last rose: coming back to the tab, it doesn't rise again from empty. */
    var risen: Period? = null

    fun go(p: Period) { period = p; sel = null; open = null; showAll = false }

    companion object {
        val Saver: Saver<ViewState, Any> = listSaver(
            save = { v ->
                listOf(
                    v.period?.range?.name, v.period?.day?.toString(), v.sel, v.open, v.recap, v.recapSlide, v.sheet?.name,
                    v.showAll, v.leastFollowed, v.lastToday?.toString(),
                    v.scrollTo ?: v.listState.firstVisibleItemScrollOffset,
                    v.scrollToIndex ?: v.listState.firstVisibleItemIndex,
                    v.showGoalLine,
                    v.recapWeekStart?.toString()
                )
            },
            restore = { l ->
                val savedOffset = (l[10] as Int).takeIf { it > 0 }
                val savedIndex = (l.getOrNull(11) as? Int)?.takeIf { it > 0 }
                ViewState(
                    range = (l[0] as String?)?.let { Range.valueOf(it) } ?: Range.Day,
                    day = (l[1] as String?)?.let { java.time.LocalDate.parse(it) },
                    sel = l[2] as Int?, open = l[3] as String?, recap = l[4] as Boolean, recapSlide = l[5] as Int,
                    sheet = (l[6] as String?)?.let { Sheet.valueOf(it) }, showAll = l[7] as Boolean, leastFollowed = l[8] as Boolean,
                    lastToday = (l[9] as String?)?.let { java.time.LocalDate.parse(it) },
                    scrollTo = if (savedOffset != null || savedIndex != null) (savedOffset ?: 0) else null,
                    scrollToIndex = savedIndex,
                    showGoalLine = (l.getOrNull(12) as? Boolean) ?: false,
                    recapWeekStart = (l.getOrNull(13) as? String)?.let { java.time.LocalDate.parse(it) }
                )
            }
        )
    }
}

/**
 * The Wellbeing page. Its top bar is the one every page shares (back, the title, About on the right), pinned, with the
 * page scrolling beneath it; once the period's own header has scrolled away the bar names the period, and a tap on its
 * title springs the page back to the top. [snack], when set, shows the preview's snackbar ([onSnackDone] once it goes).
 */
@Composable
fun WellbeingScreen(
    load: Load,
    chrome: PageChrome,
    actions: WellbeingActions,
    modifier: Modifier = Modifier,
    view: ViewState = remember { ViewState() },
    snack: Snack? = null,
    onSnackDone: () -> Unit = {}
) {
    val listState = view.listState
    val rightListState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val pad = chrome.contentPadding
    val model = (load as? Load.Ready)?.model
    val rawPeriod = view.period
    // Resolve the period to show purely during composition; persist transitions (initial day, midnight/timezone
    // roll-forward, or Clear history fallback) in LaunchedEffect so composition has no side effects.
    val period = when {
        model == null -> rawPeriod
        rawPeriod == null -> Period(Range.Day, model.today)
        view.lastToday != null && view.lastToday != model.today && rawPeriod.day == view.lastToday ->
            Period(rawPeriod.range, model.today)
        rawPeriod.day.isAfter(model.today) || (rawPeriod.range == Range.Day && !model.h.has(rawPeriod.day)) ->
            Period(Range.Day, model.today)
        else -> rawPeriod
    }
    // Validate the selection synchronously against the resolved period so a midnight rollover or clearHistory()
    // fallback never hands an out-of-range bar/day index to Chart or Lists before LaunchedEffect clears view.sel.
    val effectiveSel = if (model != null && period != null && period == rawPeriod) {
        model.validSel(period, view.sel)
    } else {
        null
    }
    LaunchedEffect(model, rawPeriod) {
        if (model == null) return@LaunchedEffect
        if (view.period == null) {
            view.period = Period(Range.Day, model.today)
        } else if (period != null && period != view.period) {
            view.go(period)
        }
        view.lastToday = model.today
    }
    // Back where it was after the activity was recreated, once there is something to scroll.
    LaunchedEffect(model != null) {
        val toIndex = view.scrollToIndex
        val toOffset = view.scrollTo
        if ((toIndex == null && toOffset == null) || model == null) return@LaunchedEffect
        snapshotFlow { listState.layoutInfo.totalItemsCount }.first { it > 0 }
        val maxIndex = (listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)
        listState.scrollToItem((toIndex ?: 0).coerceIn(0, maxIndex), (toOffset ?: 0).coerceAtLeast(0))
        view.scrollToIndex = null
        view.scrollTo = null
    }
    val posture = com.pixel.intelligentsearch.core.ui.rememberEffectiveFoldablePosture()
    val twoPaneSplit = remember(posture) {
        val contentWidthDp = (posture.windowWidthDp - PageGutter * 2).coerceAtLeast(0.dp)
        if (contentWidthDp >= 680.dp) {
            posture.verticalSplit(
                containerWidthDp = contentWidthDp,
                containerStartOffsetDp = PageGutter,
                minGapDp = if (posture.isBookPosture) 28.dp else 18.dp,
                minLeftDp = 310.dp,
                minRightDp = 310.dp,
                fallbackLeftFraction = 0.48f,
                allowWithoutHinge = true
            )
        } else {
            null
        }
    }
    LaunchedEffect(listState, rightListState, twoPaneSplit != null) {
        snapshotFlow {
            listState.canScrollBackward || (twoPaneSplit != null && rightListState.canScrollBackward)
        }.collect { if (!it) chrome.revealPill() }
    }

    // The tutorial's Wellbeing step: the page scrolls, if it must and can, to keep the part in the step's spotlight
    // clear of the step's card, never taking it up under the top bar.
    val tourHere = TutorialManager.liveStep == TutorialManager.WELLBEING_STEP
    LaunchedEffect(tourHere) {
        if (!tourHere) return@LaunchedEffect
        val (spot, cardTop) = snapshotFlow { TutorialManager.targetStates[TutorialManager.WELLBEING_STEP]?.rect to TutorialManager.cardTop }
            .first { it.first != null && it.second > 0f }
        val target = spot ?: return@LaunchedEffect
        val over = target.bottom + with(density) { 16.dp.toPx() } - cardTop
        val room = target.top - with(density) { (pad.calculateTopPadding() + 72.dp).toPx() }
        val by = minOf(over, room)
        if (by > 0f) listState.animateScrollBy(by, Springs.spatial())
    }

    val activeRecapWeek = model?.let { m -> view.recapWeekStart?.takeIf { m.isWeekRecapReady(it) } ?: m.recapWeek[0] }
    val recapReady = model != null && activeRecapWeek != null && view.recap && model.isWeekRecapReady(activeRecapWeek)
    LaunchedEffect(load, model, recapReady) {
        if (view.recap && (load is Load.NoAccess || (model != null && !recapReady))) {
            view.recap = false
        }
    }
    val covered = recapReady || view.sheet != null
    LaunchedEffect(covered) { chrome.setCovered(covered) }
    val focusManager = LocalFocusManager.current
    LaunchedEffect(covered) { if (covered) focusManager.clearFocus(force = true) }
    BackHandler(recapReady && view.sheet == null) { view.recap = false }

    val blurOn = rememberProgressiveBlurOn()
    val statusTop = pad.calculateTopPadding()
    val appBarHeight = statusTop + 64.dp
    val headerGonePx = with(density) { 64.dp.toPx() }
    val headerGone by remember(listState, rightListState, headerGonePx, twoPaneSplit != null) {
        derivedStateOf {
            listState.firstVisibleItemIndex > 0 ||
                listState.firstVisibleItemScrollOffset > headerGonePx ||
                (twoPaneSplit != null && (rightListState.firstVisibleItemIndex > 0 || rightListState.firstVisibleItemScrollOffset > headerGonePx))
        }
    }
    val topBlurState = remember(density, listState, rightListState, twoPaneSplit != null) {
        derivedStateOf {
            val rampPx = with(density) { TOP_BLUR_RAMP.toPx() }
            val leftStrength = if (listState.firstVisibleItemIndex > 0) 1f
            else (listState.firstVisibleItemScrollOffset / rampPx).coerceIn(0f, 1f)
            if (twoPaneSplit == null) {
                leftStrength
            } else {
                val rightStrength = if (rightListState.firstVisibleItemIndex > 0) 1f
                else (rightListState.firstVisibleItemScrollOffset / rampPx).coerceIn(0f, 1f)
                maxOf(leftStrength, rightStrength)
            }
        }
    }

    val topBar = @Composable { barModifier: Modifier ->
        PageTopBar(
            if (headerGone && model != null && period != null) model.title(period) else "Wellbeing",
            onBack = chrome.onBack,
            modifier = barModifier.padding(top = statusTop),
            onTitleClick = {
                scope.launch {
                    launch {
                        if (listState.firstVisibleItemIndex > 6) listState.scrollToItem(6)
                        listState.animateScrollToItem(0)
                    }
                    if (twoPaneSplit != null) {
                        launch {
                            if (rightListState.firstVisibleItemIndex > 6) rightListState.scrollToItem(6)
                            rightListState.animateScrollToItem(0)
                        }
                    }
                }
            },
            paneTitle = "Wellbeing"
        ) {
            TopBarAction(Symbols.Info, "About these numbers", { view.sheet = Sheet.About })
        }
    }

    val listContent = @Composable { listModifier: Modifier, topPad: Dp ->
        if (twoPaneSplit != null && load is Load.Ready && period != null) {
            // Hinge-aware two-pane Wellbeing dashboard with independent lazy columns so expanding
            // "Show All N Apps" keeps every app row fully virtualized via appsCardItems while Hero + Chart
            // remain effortlessly scrollable beside it with zero crease crossing.
            val readyModel = load.model
            val stepPeriod: (Int) -> Unit = { dir ->
                readyModel.stepTarget(period, dir)?.let { target -> view.go(Period(period.range, target)) }
            }
            val showLatestRecap = readyModel.isCurrent(period) && period.range != Range.Month
            val pastWeekStart = if (period.range == Range.Week && !readyModel.isCurrent(period) && readyModel.isWeekRecapReady(period.day)) {
                readyModel.weekStart(period.day)
            } else null
            val panePadding = PaddingValues(top = topPad, bottom = pad.calculateBottomPadding() + 24.dp)
            com.pixel.intelligentsearch.core.ui.FoldableTwoPaneRow(
                split = twoPaneSplit,
                modifier = listModifier.padding(horizontal = PageGutter),
                left = {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = panePadding
                    ) {
                        item(key = "header_left", contentType = "header") {
                            PeriodTitleHeader(readyModel, period, view, onStepPeriod = stepPeriod)
                        }
                        item(key = "hero", contentType = "hero") {
                            Column(Modifier.fillMaxWidth()) {
                                Box(Modifier.tutorialSpot(TutorialManager.WELLBEING_STEP)) {
                                    HeroCard(readyModel, period, load.fresh, onEditGoal = { view.sheet = Sheet.Goal })
                                }
                                Gap(2.dp)
                            }
                        }
                        item(key = "chart", contentType = "chart") {
                            ChartCard(readyModel, period, view, load.fresh, effectiveSel, onStepPeriod = stepPeriod)
                        }
                        if (showLatestRecap || pastWeekStart != null) {
                            item(key = "recap", contentType = "recap") {
                                Column(Modifier.fillMaxWidth()) {
                                    Gap(12.dp)
                                    RecapEntry(readyModel, weekStart = pastWeekStart) {
                                        view.recapWeekStart = pastWeekStart
                                        view.recapSlide = 0
                                        view.recap = true
                                    }
                                }
                            }
                        }
                        if (actions.openDigitalWellbeing != null) {
                            item(key = "limits", contentType = "limits") { Column(Modifier.fillMaxWidth()) { LimitsCard(actions) } }
                        }
                        item(key = "footer", contentType = "footer") { Column(Modifier.fillMaxWidth()) { Footer(view) } }
                    }
                },
                right = {
                    LazyColumn(
                        state = rightListState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = panePadding
                    ) {
                        item(key = "header_right", contentType = "header") {
                            Box(
                                Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 14.dp).heightIn(min = 56.dp),
                                contentAlignment = Alignment.CenterEnd
                            ) {
                                Box(Modifier.widthIn(max = 360.dp)) {
                                    RangeSelector(period.range) { r -> if (r != period.range) view.go(Period(r, period.day)) }
                                }
                            }
                        }
                        appsCardItems(readyModel, period, view, actions, effectiveSel)
                        item(key = "ai", contentType = "ai") {
                            Column(Modifier.fillMaxWidth()) {
                                Gap(12.dp)
                                AiCard(readyModel, period, view, actions)
                            }
                        }
                        item(key = "interruptions", contentType = "interruptions") {
                            Column(Modifier.fillMaxWidth()) {
                                Gap(12.dp)
                                InterruptionsCard(readyModel, period, view, actions)
                            }
                        }
                    }
                }
            )
        } else {
            LazyColumn(
                state = listState,
                modifier = listModifier.fillMaxWidth(),
                contentPadding = PaddingValues(
                    start = PageGutter,
                    end = PageGutter,
                    top = topPad,
                    bottom = pad.calculateBottomPadding() + 24.dp
                )
            ) {
                when (load) {
                    Load.Waiting -> {}
                    Load.NoAccess -> {
                        item(key = "firstRun", contentType = "firstRun") {
                            com.pixel.intelligentsearch.core.ui.FoldableCenteredPane(maxWidth = 600.dp) {
                                FirstRunCard(actions.grantAccess)
                            }
                        }
                        if (actions.openDigitalWellbeing != null) {
                            item(key = "limits", contentType = "limits") {
                                com.pixel.intelligentsearch.core.ui.FoldableCenteredPane(maxWidth = 600.dp) {
                                    Column(Modifier.fillMaxWidth()) { LimitsCard(actions) }
                                }
                            }
                        }
                        item(key = "footer", contentType = "footer") {
                            com.pixel.intelligentsearch.core.ui.FoldableCenteredPane(maxWidth = 600.dp) {
                                Column(Modifier.fillMaxWidth()) { Footer(view) }
                            }
                        }
                    }
                    is Load.Loading -> {
                        item(key = "loading", contentType = "loading") {
                            com.pixel.intelligentsearch.core.ui.FoldableCenteredPane(maxWidth = 600.dp) {
                                LoadingCard(load)
                            }
                        }
                        if (actions.openDigitalWellbeing != null) {
                            item(key = "limits", contentType = "limits") {
                                com.pixel.intelligentsearch.core.ui.FoldableCenteredPane(maxWidth = 600.dp) {
                                    Column(Modifier.fillMaxWidth()) { LimitsCard(actions) }
                                }
                            }
                        }
                        item(key = "footer", contentType = "footer") {
                            com.pixel.intelligentsearch.core.ui.FoldableCenteredPane(maxWidth = 600.dp) {
                                Column(Modifier.fillMaxWidth()) { Footer(view) }
                            }
                        }
                    }
                    is Load.Ready -> if (period != null) {
                        val readyModel = load.model
                        val stepPeriod: (Int) -> Unit = { dir ->
                            readyModel.stepTarget(period, dir)?.let { target -> view.go(Period(period.range, target)) }
                        }
                        val showLatestRecap = readyModel.isCurrent(period) && period.range != Range.Month
                        val pastWeekStart = if (period.range == Range.Week && !readyModel.isCurrent(period) && readyModel.isWeekRecapReady(period.day)) {
                            readyModel.weekStart(period.day)
                        } else null
                        item(key = "header", contentType = "header") {
                            Column(Modifier.fillMaxWidth()) {
                                PeriodHeader(readyModel, period, view, onStepPeriod = stepPeriod)
                            }
                        }
                        item(key = "hero", contentType = "hero") {
                            Column(Modifier.fillMaxWidth()) {
                                Box(Modifier.tutorialSpot(TutorialManager.WELLBEING_STEP)) {
                                    HeroCard(readyModel, period, load.fresh, onEditGoal = { view.sheet = Sheet.Goal })
                                }
                                Gap(2.dp)
                            }
                        }
                        item(key = "chart", contentType = "chart") {
                            Column(Modifier.fillMaxWidth()) {
                                ChartCard(readyModel, period, view, load.fresh, effectiveSel, onStepPeriod = stepPeriod)
                                Gap(12.dp)
                            }
                        }
                        if (showLatestRecap || pastWeekStart != null) {
                            item(key = "recap", contentType = "recap") {
                                Column(Modifier.fillMaxWidth()) {
                                    RecapEntry(readyModel, weekStart = pastWeekStart) {
                                        view.recapWeekStart = pastWeekStart
                                        view.recapSlide = 0
                                        view.recap = true
                                    }
                                    Gap(12.dp)
                                }
                            }
                        }
                        appsCardItems(readyModel, period, view, actions, effectiveSel)
                        item(key = "ai", contentType = "ai") {
                            Column(Modifier.fillMaxWidth()) {
                                Gap(12.dp)
                                AiCard(readyModel, period, view, actions)
                            }
                        }
                        item(key = "interruptions", contentType = "interruptions") {
                            Column(Modifier.fillMaxWidth()) {
                                Gap(12.dp)
                                InterruptionsCard(readyModel, period, view, actions)
                            }
                        }
                        if (actions.openDigitalWellbeing != null) {
                            item(key = "limits", contentType = "limits") { Column(Modifier.fillMaxWidth()) { LimitsCard(actions) } }
                        }
                        item(key = "footer", contentType = "footer") { Column(Modifier.fillMaxWidth()) { Footer(view) } }
                    }
                }
            }
        }
    }

    Box(modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .then(if (covered) Modifier.clearAndSetSemantics { } else Modifier)
                .focusProperties { onEnter = { if (covered) cancelFocusChange() } }
                .focusGroup()
        ) {
            if (blurOn) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .blurBands(
                            top = appBarHeight + BLUR_SHARP_GAP,
                            topStrength = { topBlurState.value },
                            bottom = LocalPillBlur.current
                        )
                ) {
                    listContent(Modifier.fillMaxSize(), appBarHeight)
                }
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(appBarHeight + BLUR_SHARP_GAP)
                        .topBarTint(appBarHeight, appBarHeight + BLUR_SHARP_GAP, { topBlurState.value }, slide = false)
                )
                topBar(Modifier)
            } else {
                Column(Modifier.fillMaxSize()) {
                    topBar(Modifier)
                    listContent(Modifier.weight(1f).blurBands(bottom = LocalPillBlur.current), 0.dp)
                }
            }
        }
        // Floating return chip whenever browsing a historical Day, Week, or Month (hidden while a snackbar is showing).
        val showTodayChip = model != null && period != null && !model.isCurrent(period) && !covered && snack == null
        AnimatedVisibility(
            visible = showTodayChip,
            enter = scaleIn(Springs.spatial(), initialScale = 0.85f) + fadeIn(),
            exit = scaleOut(Springs.effects(), targetScale = 0.85f) + fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = PageGutter, bottom = pad.calculateBottomPadding() + 12.dp)
        ) {
            val c = MaterialTheme.colorScheme
            val chipShape = RoundedCornerShape(24.dp)
            val returnLabel = when (period?.range) {
                Range.Week -> "This week"
                Range.Month -> "This month"
                else -> "Today"
            }
            Row(
                Modifier
                    .shadow(6.dp, chipShape)
                    .heightIn(min = 48.dp)
                    .bouncyClickable(chipShape, role = Role.Button, onClickLabel = "Jump to ${returnLabel.lowercase()}") {
                        if (model != null && period != null) {
                            view.go(Period(period.range, model.today))
                        }
                    }
                    .background(c.primaryContainer, chipShape)
                    .semantics { contentDescription = "Return to ${returnLabel.lowercase()}" }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Symbols.Today, null, tint = c.onPrimaryContainer, modifier = Modifier.size(18.dp))
                Text(returnLabel, style = WbType.label14, color = c.onPrimaryContainer)
            }
        }
        if (model != null) {
            Box(
                Modifier
                    .fillMaxSize()
                    .then(if (view.sheet != null) Modifier.clearAndSetSemantics { } else Modifier)
                    .focusProperties { onEnter = { if (view.sheet != null) cancelFocusChange() } }
                    .focusGroup()
            ) {
                RecapLayer(model, view, actions, pad)
            }
        }
        SheetLayer(view, model, actions)
        PreviewSnackbar(snack, bottom = pad.calculateBottomPadding() + 8.dp, onDismiss = onSnackDone, modifier = Modifier.align(Alignment.BottomCenter))
    }
}

// ---------------------------------------------------------------------- header
/** Left-pane header for two-pane Wellbeing mode: period title + previous/next chevrons aligned to the RangeSelector height. */
@Composable
private fun PeriodTitleHeader(
    m: WellbeingModel,
    p: Period,
    view: ViewState,
    onStepPeriod: (Int) -> Unit
) {
    val noun = p.range.name.lowercase()
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 4.dp, bottom = 14.dp, start = 4.dp)
            .heightIn(min = 56.dp)
            .pointerInput(p, isRtl, onStepPeriod) {
                var dragX = 0f
                val threshold = 48.dp.toPx()
                detectHorizontalDragGestures(
                    onDragStart = { dragX = 0f },
                    onDragEnd = {
                        if (abs(dragX) >= threshold) {
                            val dir = if (dragX > 0f) (if (isRtl) 1 else -1) else (if (isRtl) -1 else 1)
                            onStepPeriod(dir)
                        }
                        dragX = 0f
                    },
                    onDragCancel = { dragX = 0f }
                ) { _, delta ->
                    dragX += delta
                }
            },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(m.title(p), style = WbType.title30, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f).semantics { heading() })
        val prev = m.stepTarget(p, -1)
        val next = m.stepTarget(p, 1)
        PreviewIconButton(Symbols.ChevronLeft, "Previous $noun", enabled = prev != null, onClick = { prev?.let { view.go(Period(p.range, it)) } })
        PreviewIconButton(Symbols.ChevronRight, "Next $noun", enabled = next != null, onClick = { next?.let { view.go(Period(p.range, it)) } })
    }
}

@Composable
private fun PeriodHeader(
    m: WellbeingModel,
    p: Period,
    view: ViewState,
    onStepPeriod: (Int) -> Unit
) {
    val noun = p.range.name.lowercase()
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .pointerInput(p, isRtl, onStepPeriod) {
                var dragX = 0f
                val threshold = 48.dp.toPx()
                detectHorizontalDragGestures(
                    onDragStart = { dragX = 0f },
                    onDragEnd = {
                        if (abs(dragX) >= threshold) {
                            val dir = if (dragX > 0f) (if (isRtl) 1 else -1) else (if (isRtl) -1 else 1)
                            onStepPeriod(dir)
                        }
                        dragX = 0f
                    },
                    onDragCancel = { dragX = 0f }
                ) { _, delta ->
                    dragX += delta
                }
            }
            .padding(top = 4.dp, bottom = 10.dp, start = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(m.title(p), style = WbType.title30, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f).semantics { heading() })
        val prev = m.stepTarget(p, -1)
        val next = m.stepTarget(p, 1)
        PreviewIconButton(Symbols.ChevronLeft, "Previous $noun", enabled = prev != null, onClick = { prev?.let { view.go(Period(p.range, it)) } })
        PreviewIconButton(Symbols.ChevronRight, "Next $noun", enabled = next != null, onClick = { next?.let { view.go(Period(p.range, it)) } })
    }
    RangeSelector(p.range) { r -> if (r != p.range) view.go(Period(r, p.day)) }
    Gap(12.dp)
}

/** Day, Week, Month: the chosen one on an indicator that slides to it on the spatial spring (no fade). */
@Composable
private fun RangeSelector(selected: Range, onSelect: (Range) -> Unit) {
    val c = MaterialTheme.colorScheme
    val animate by rememberAnimationsEnabled()
    val x = remember { Animatable(selected.ordinal.toFloat()) }
    LaunchedEffect(selected) { if (animate) x.animateTo(selected.ordinal.toFloat(), Springs.spatial()) else x.snapTo(selected.ordinal.toFloat()) }
    val track = RoundedCornerShape(28.dp)
    Row(
        Modifier.fillMaxWidth().selectableGroup().matteCard(track, lit = false, border = false).drawBehind {
            val pad = 4.dp.toPx()
            val w = (size.width - 2 * pad) / 3
            drawRoundRect(c.primaryContainer, Offset(pad + x.value * w, pad), Size(w, size.height - 2 * pad), CornerRadius(24.dp.toPx()))
        }.padding(4.dp)
    ) {
        Range.entries.forEach { r ->
            val on = r == selected
            val color by animateColorAsState(if (on) c.onPrimaryContainer else c.onSurfaceVariant, Springs.effects(), label = "range")
            val shape = RoundedCornerShape(24.dp)
            Box(
                Modifier.weight(1f).heightIn(min = 48.dp).clip(shape).semantics { this.selected = on }.bouncyClickable(shape, role = Role.Tab) { onSelect(r) },
                contentAlignment = Alignment.Center
            ) { Text(r.name, style = if (on) WbType.value14 else WbType.label14, color = color, textAlign = TextAlign.Center) }
        }
    }
}

// ---------------------------------------------------------------------- the page
@Composable
internal fun LimitsCard(actions: WellbeingActions) {
    // Limits are set in Digital Wellbeing: on a phone without it, there is nothing for this card to open.
    val openDigitalWellbeing = actions.openDigitalWellbeing ?: return
    Gap(12.dp)
    MatteCard(Modifier.fillMaxWidth()) {
        CardTitle("Set limits")
        Gap(4.dp)
        Text("App timers, Focus mode and Bedtime mode are set in Digital Wellbeing.", style = WbType.body14, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Gap(16.dp)
        PreviewButton("Open Digital Wellbeing", ButtonKind.Tonal, modifier = Modifier.fillMaxWidth(), tall = true, trailingIcon = Symbols.OpenInNew, onClick = openDigitalWellbeing)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Footer(view: ViewState) {
    Row(Modifier.fillMaxWidth().padding(top = 16.dp, start = 8.dp, end = 8.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        Icon(Symbols.Lock, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        HGap(8.dp)
        Text("Worked out on your phone. Nothing leaves it.", style = WbType.body12, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
        PreviewButton("Daily screen time goal", ButtonKind.Text, textStyle = WbType.label12, onClick = { view.sheet = Sheet.Goal })
        PreviewButton("About these numbers", ButtonKind.Text, textStyle = WbType.label12, onClick = { view.sheet = Sheet.About })
        PreviewButton("Clear Wellbeing history", ButtonKind.Text, textStyle = WbType.label12, onClick = { view.sheet = Sheet.Clear })
    }
}

// ---------------------------------------------------------------------- first run and loading
@Composable
private fun FirstRunCard(grant: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val context = LocalContext.current
    val name = remember(context) { context.applicationInfo.loadLabel(context.packageManager).toString() }
    MatteCard(Modifier.fillMaxWidth().tutorialSpot(TutorialManager.WELLBEING_STEP), color = c.primaryContainer, contentColor = c.onPrimaryContainer, padding = 24.dp) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            ShapeMark(Range.Day, 96.dp, c.primary, Symbols.HourglassTop, c.onPrimary, 40.dp)
            Gap(12.dp)
            Text("See where your time goes", style = WbType.headline28, textAlign = TextAlign.Center, modifier = Modifier.semantics { heading() })
            Gap(8.dp)
            Text("Turn on usage access to see your screen time, unlocks and AI use, worked out on your phone.", style = WbType.body16, textAlign = TextAlign.Center)
            Gap(12.dp)
            Text(
                "Your history stays on this phone for up to 400 days. Clear it any time at the bottom of this page.",
                style = WbType.body14, textAlign = TextAlign.Center
            )
            Gap(20.dp)
            PreviewButton("Turn on usage access", ButtonKind.Filled, modifier = Modifier.fillMaxWidth(), tall = true, onClick = grant)
            Gap(8.dp)
            Text("On the next screen, choose $name and switch it on.", style = WbType.body12, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun LoadingCard(load: Load.Loading) {
    val c = MaterialTheme.colorScheme
    MatteCard(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, color = c.primaryContainer, contentColor = c.onPrimaryContainer, padding = 24.dp) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            ShapeMark(Range.Day, 96.dp, c.primary, Symbols.History, c.onPrimary, 40.dp)
            Gap(12.dp)
            Text("Catching up", style = WbType.headline28, textAlign = TextAlign.Center)
            Gap(8.dp)
            Text(
                if (load.total > 2) "Reading the days your phone has kept. This takes about a second, once." else "Reading today so far.",
                style = WbType.body16, textAlign = TextAlign.Center
            )
            Gap(8.dp)
            val target = if (load.total > 0) load.done.toFloat() / load.total else 0f
            val vState = animateFloatAsState(target, Springs.fast(), label = "catch")
            Gauge(Modifier.fillMaxWidth().height(24.dp), value = { vState.value.toDouble() }, max = { 1.0 }, mark = null, stop = null, wavy = true, line = c.primary, track = c.onPrimaryContainer, cut = c.primaryContainer, stopOn = c.onPrimary)
            Gap(6.dp)
            if (load.total > 0) Text("${load.done} of ${load.total} days", style = WbType.label12)
        }
    }
}

// ---------------------------------------------------------------------- sheets
/** What each number means, results first: a bold name, then a line or two. */
private val ABOUT = listOf(
    "Screen time" to "Time with an app on screen. The home screen, lock screen, and music or calls with the screen off don't count. Two apps side by side count once.",
    "Digital Wellbeing" to "It can show more. It may count time on the home screen, and apps in a work profile or Private Space, which aren't counted here.",
    "Your usual day" to "Your average full day over the 4 weeks before. Until there are 4 weeks, it's from the days so far.",
    "Daily goal" to "An optional on-device target you set. It stays on this phone and shows on your gauge, Week chart, Month heatmap, and Weekly Recap.",
    "Phone down" to "Your longest break of 3 hours or more that ends in the morning. A quick look at night counts as a pick-up.",
    "AI apps" to "Apps made for AI chat, plus Gemini wherever it opens. AI built into other apps isn't counted.",
    "Notifications" to "“Opened” means you went to the app within 10 minutes. “After a notification” means one arrived just before you unlocked.",
    "Your history" to "Kept only on this phone, for up to 400 days. Clear it any time at the bottom of the page."
)

/** About these numbers, Daily Screen Time Goal, and Clear Wellbeing history: the preview's one sheet ([PreviewSheet]). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SheetLayer(view: ViewState, model: WellbeingModel?, actions: WellbeingActions) {
    val c = MaterialTheme.colorScheme
    PreviewSheet(
        view.sheet,
        onDismiss = { view.sheet = null },
        paneTitle = {
            when (it) {
                Sheet.About -> "About these numbers"
                Sheet.Goal -> "Daily screen time goal"
                Sheet.Clear -> "Clear Wellbeing history"
            }
        }
    ) { s ->
        when (s) {
            Sheet.About -> {
                SheetTitle("About these numbers")
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    ABOUT.forEach { (name, line) ->
                        Text(
                            androidx.compose.ui.text.buildAnnotatedString {
                                withStyle(androidx.compose.ui.text.SpanStyle(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, color = c.onSurface)) { append("$name. ") }
                                append(line)
                            },
                            style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant
                        )
                    }
                }
                SheetButtons { PreviewButton("Done", ButtonKind.Filled, onClick = { view.sheet = null }) }
            }
            Sheet.Goal -> {
                val context = androidx.compose.ui.platform.LocalContext.current
                val storedGoal by androidx.compose.runtime.produceState<Int?>(
                    initialValue = model?.h?.dailyGoalMin,
                    key1 = model,
                    key2 = context
                ) {
                    value = model?.h?.dailyGoalMin ?: kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        WellbeingPrefs.dailyGoalMinutes(context)
                    }
                }
                val existing = model?.h?.dailyGoalMin ?: storedGoal
                var draftMin by remember(existing) { mutableIntStateOf(existing ?: WellbeingPrefs.DEFAULT_DAILY_GOAL_MIN) }
                SheetTitle("Daily screen time goal")
                SheetText(
                    "Set an optional on-device daily target. It appears on your gauge, Week bars, Month heatmap, and Weekly Recap.",
                    Modifier.padding(bottom = 14.dp)
                )
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(22.dp))
                            .background(c.surfaceContainerHighest)
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        PreviewIconButton(
                            Symbols.Remove,
                            "Decrease goal by 15 minutes",
                            enabled = draftMin > WellbeingPrefs.MIN_DAILY_GOAL_MIN,
                            tint = c.onSurface,
                            container = c.surfaceContainerHigh
                        ) {
                            draftMin = (draftMin - 15).coerceAtLeast(WellbeingPrefs.MIN_DAILY_GOAL_MIN)
                        }
                        Text(
                            Fmt.dur(draftMin * 60),
                            style = WbType.headline28,
                            color = c.onSurface,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.semantics {
                                liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite
                                contentDescription = Fmt.say(Fmt.dur(draftMin * 60))
                            }
                        )
                        PreviewIconButton(
                            Symbols.Add,
                            "Increase goal by 15 minutes",
                            enabled = draftMin < WellbeingPrefs.MAX_DAILY_GOAL_MIN,
                            tint = c.onSurface,
                            container = c.surfaceContainerHigh
                        ) {
                            draftMin = (draftMin + 15).coerceAtMost(WellbeingPrefs.MAX_DAILY_GOAL_MIN)
                        }
                    }
                    Gap(12.dp)
                    val presets = listOf(60, 120, 180, 240, 300, 360)
                    FlowRow(
                        Modifier.fillMaxWidth().selectableGroup(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        for (preset in presets) {
                            val on = draftMin == preset
                            val chipShape = androidx.compose.foundation.shape.CircleShape
                            Box(
                                Modifier
                                    .heightIn(min = 48.dp)
                                    .bouncyClickable(chipShape, role = Role.RadioButton) { draftMin = preset }
                                    .background(if (on) c.secondaryContainer else c.surfaceContainerHighest, chipShape)
                                    .semantics { selected = on }
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    Fmt.dur(preset * 60),
                                    style = if (on) WbType.value14 else WbType.label14,
                                    color = if (on) c.onSecondaryContainer else c.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
                SheetButtonGroup {
                    PreviewButton("Cancel", ButtonKind.Text, onClick = { view.sheet = null })
                    if (existing != null) {
                        PreviewButton("Remove goal", ButtonKind.Text) {
                            view.sheet = null
                            actions.setDailyGoal(null)
                        }
                    }
                    PreviewButton("Save goal", ButtonKind.Filled) {
                        view.sheet = null
                        actions.setDailyGoal(draftMin)
                    }
                }
            }
            Sheet.Clear -> {
                SheetTitle("Clear Wellbeing history?")
                SheetText(
                    "This deletes your Wellbeing history from this phone. About the last 10 days come back from your phone's own records. Older days are gone for good."
                )
                SheetButtons {
                    PreviewButton("Cancel", ButtonKind.Text, onClick = { view.sheet = null })
                    PreviewButton("Clear history", ButtonKind.Filled, onClick = { view.sheet = null; actions.clearHistory() })
                }
            }
        }
    }
}
