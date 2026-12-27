package com.pixel.intelligentsearch.feature.search.today

import android.appwidget.AppWidgetManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.runtime.SideEffect
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.pixel.intelligentsearch.core.answers.AndroidDeviceLocation
import com.pixel.intelligentsearch.core.answers.HighLow
import com.pixel.intelligentsearch.core.answers.TemperatureUnit
import com.pixel.intelligentsearch.core.answers.WeatherCodes
import com.pixel.intelligentsearch.core.answers.WeatherReport
import com.pixel.intelligentsearch.core.data.CalendarEvent
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.SystemDataProvider
import com.pixel.intelligentsearch.core.data.settings.rememberSetting
import com.pixel.intelligentsearch.core.glance.AndroidGlanceSource
import com.pixel.intelligentsearch.core.glance.GLANCE_EVENT_WINDOW_MS
import com.pixel.intelligentsearch.core.glance.GlanceAlarm
import com.pixel.intelligentsearch.feature.search.today.cards.DayModesState
import com.pixel.intelligentsearch.feature.search.today.cards.DiscoverDayMode
import com.pixel.intelligentsearch.core.glance.GlanceBirthday
import com.pixel.intelligentsearch.core.glance.GlanceItem
import com.pixel.intelligentsearch.core.glance.GlanceMedia
import com.pixel.intelligentsearch.core.glance.GlanceSnapshot
import com.pixel.intelligentsearch.core.glance.GlanceTimer
import com.pixel.intelligentsearch.core.glance.GlanceToggles
import com.pixel.intelligentsearch.core.glance.IndexedNotification
import com.pixel.intelligentsearch.core.glance.NotificationAccess
import com.pixel.intelligentsearch.core.haptics.PixelHapticEngine
import com.pixel.intelligentsearch.core.security.NetworkPolicy
import com.pixel.intelligentsearch.core.system.ComesBackContext
import com.pixel.intelligentsearch.core.system.WaitsForPermissionGrant
import com.pixel.intelligentsearch.core.system.openPendingOrApp
import com.pixel.intelligentsearch.core.theme.LocalThemeMode
import com.pixel.intelligentsearch.core.ui.FestiveChristmasTree
import com.pixel.intelligentsearch.core.ui.FestiveHollySprig
import com.pixel.intelligentsearch.core.ui.FestiveNordicCabinDiorama
import com.pixel.intelligentsearch.core.ui.FestiveSnowfallOverlay
import com.pixel.intelligentsearch.core.ui.FestiveStringLights
import com.pixel.intelligentsearch.core.ui.christmasCountdownText
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import com.pixel.intelligentsearch.core.ui.rememberAnimationsEnabled
import com.pixel.intelligentsearch.core.util.findActivity
import com.pixel.intelligentsearch.di.appEntryPoint
import com.pixel.intelligentsearch.feature.search.LocalGlanceClock
import com.pixel.intelligentsearch.feature.search.LocalGlanceSource
import com.pixel.intelligentsearch.feature.search.openGlanceItem
import com.pixel.intelligentsearch.feature.search.rememberCalendarAllowed
import com.pixel.intelligentsearch.feature.search.rememberGlanceNow
import com.pixel.intelligentsearch.feature.search.rememberNotificationAccessGranted
import com.pixel.intelligentsearch.feature.search.today.cards.AppCardData
import com.pixel.intelligentsearch.feature.search.today.cards.AppCardState
import com.pixel.intelligentsearch.feature.search.today.cards.CardForm
import com.pixel.intelligentsearch.feature.search.today.cards.CardKind
import com.pixel.intelligentsearch.feature.search.today.cards.CardMode
import com.pixel.intelligentsearch.feature.search.today.cards.CardSpec
import com.pixel.intelligentsearch.feature.search.today.cards.DiscoverLayout
import com.pixel.intelligentsearch.feature.search.today.cards.ShapedContent
import com.pixel.intelligentsearch.feature.search.today.cards.SiteData
import com.pixel.intelligentsearch.feature.search.today.cards.grid.CardAccess
import com.pixel.intelligentsearch.feature.search.today.cards.grid.DiscoverEditChrome
import com.pixel.intelligentsearch.feature.search.today.cards.grid.DiscoverEditState
import com.pixel.intelligentsearch.feature.search.today.cards.grid.DiscoverGrid
import com.pixel.intelligentsearch.feature.search.today.cards.grid.EditIcons
import com.pixel.intelligentsearch.feature.search.today.cards.grid.EditSheet
import com.pixel.intelligentsearch.feature.search.today.cards.grid.PartStatus
import com.pixel.intelligentsearch.feature.search.today.cards.grid.cardLayoutStore
import com.pixel.intelligentsearch.feature.search.today.cards.grid.partIcon
import com.pixel.intelligentsearch.feature.search.today.cards.grid.rememberDiscoverEditState
import com.pixel.intelligentsearch.feature.search.today.cards.shape.AppCardBox
import com.pixel.intelligentsearch.feature.search.today.cards.shape.CardOutlineShape
import com.pixel.intelligentsearch.feature.search.today.cards.shape.CoveredBox
import com.pixel.intelligentsearch.feature.search.today.cards.shape.CoveredCard
import com.pixel.intelligentsearch.feature.search.today.cards.shape.ProvideAmbientBudget
import com.pixel.intelligentsearch.feature.search.today.cards.shape.ShapedCard
import com.pixel.intelligentsearch.feature.search.today.cards.shape.SiteCardBox
import com.pixel.intelligentsearch.feature.search.today.cards.site.siteCards
import com.pixel.intelligentsearch.feature.search.today.cards.widget.LiveWidget
import com.pixel.intelligentsearch.feature.search.today.cards.widget.androidWidgetCards
import com.pixel.intelligentsearch.feature.search.today.cards.widget.appCardIcon
import com.pixel.intelligentsearch.feature.search.today.cards.widget.rememberWidgetAdder
import com.pixel.intelligentsearch.feature.search.today.cards.widget.rememberWidgetSetup
import com.pixel.intelligentsearch.feature.search.today.cards.widget.widgetCards
import com.pixel.intelligentsearch.feature.settings.Button
import com.pixel.intelligentsearch.feature.settings.NotificationAccessDialog
import com.pixel.intelligentsearch.feature.settings.OutlinedButton
import com.pixel.intelligentsearch.feature.settings.bouncyClickable
import com.pixel.intelligentsearch.feature.settings.rememberCalendarRequest
import com.pixel.intelligentsearch.feature.settings.rememberNotificationAccessRequest
import com.pixel.intelligentsearch.feature.settings.rememberPermissionState
import com.pixel.intelligentsearch.feature.settings.rememberTodayLocationRequest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Test tags for the Today page and quiet-cards collapse pill. */
internal const val TODAY_PAGE_TAG = "today_page"
internal const val QUIET_CARDS_PILL_TAG = "quiet_cards_pill"

/** Whether the phone uses a 24-hour clock, hoisted once in [TodayPage] (null falls back to reading directly). */
internal val LocalIs24HourFormat = staticCompositionLocalOf<Boolean?> { null }

/** Live ticking clock lambda provided by [TodayPage] so leaf timestamps like `rememberAgo` never freeze. */
internal val LocalTodayNow = staticCompositionLocalOf<(() -> Long)?> { null }

/** Reads the hoisted 24-hour clock preference when inside [TodayPage], or observes the shared system clock format. */
@Composable
internal fun rememberIs24HourFormat(): Boolean {
    LocalIs24HourFormat.current?.let { return it }
    return com.pixel.intelligentsearch.core.ui.rememberShared24HourFormat()
}

/** Material's emphasized curves, for the page opening out of its button and closing back into it (and its cards' motion). */
internal val EmphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
private val EmphasizedAccelerate = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)
private const val OPEN_MS = 560
private const val CLOSE_MS = 380

/** Caches Discover's loaded forecast across open/close within a search or `-1` overlay session without eager fetching. */
@Stable
internal class TodayWeatherCache {
    var report by mutableStateOf<Pair<WeatherReport, WeatherReport?>?>(null)
    var failed by mutableStateOf(false)
    var loadedAt: Long = 0L
    var loadedDate: LocalDate? = null
    var homePlace: String? = null
    var loadedUnit: TemperatureUnit? = null
}

/**
 * Whether [spec] is a quiet/ephemeral empty built-in card that should auto-collapse during normal browsing into the
 * compact `"Quiet right now · N cards"` pill (keeping cards with active content or an actionable card-level CTA visible).
 */
internal fun isQuietEmptyCard(spec: CardSpec, hasContent: Boolean, status: PartStatus): Boolean =
    spec.kind.builtIn && !hasContent && status.fix == null

/** Summary label shown on the collapsed quiet-cards pill. */
internal fun quietCardsPillText(count: Int): String =
    if (count == 1) "Quiet right now · 1 card" else "Quiet right now · $count cards"

/**
 * The Today page over the search panel, open while [isOpen], opening out of its button in the search bar ([origin], in
 * the window's coordinates) as a growing circle and closing back into it (at once with animations off). Back closes it.
 */
@Composable
internal fun TodayLayer(
    isOpen: () -> Boolean,
    closesAtOnce: () -> Boolean,
    origin: () -> Offset,
    hiddenApps: Set<String>,
    recentSearches: List<String>,
    onClose: () -> Unit,
    onSearch: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onOccludedChanged: (Boolean) -> Unit = {},
    animateOpenFromClosed: Boolean = false
) {
    val open = isOpen()
    val animate by rememberAnimationsEnabled()
    val reveal = remember { Animatable(if (open && !animateOpenFromClosed) 1f else 0f) }
    val revealed by remember { derivedStateOf { reveal.value > 0f } }
    val occluded by remember { derivedStateOf { reveal.value >= 0.999f } }
    val currentOnOccludedChanged by rememberUpdatedState(onOccludedChanged)
    val fullyOccluded = open && occluded
    LaunchedEffect(fullyOccluded) {
        currentOnOccludedChanged(fullyOccluded)
    }
    DisposableEffect(Unit) {
        onDispose { currentOnOccludedChanged(false) }
    }
    var layerTopLeft by remember { mutableStateOf(Offset.Zero) }
    val weatherCache = remember { TodayWeatherCache() }
    val cachedSources = remember { arrayOfNulls<TodaySources>(1) }

    LaunchedEffect(open, animate) {
        val spec = when {
            !animate || (!open && closesAtOnce()) -> snap()
            open -> tween(OPEN_MS, easing = EmphasizedDecelerate)
            else -> tween<Float>(CLOSE_MS, easing = EmphasizedAccelerate)
        }
        reveal.animateTo(if (open) 1f else 0f, spec)
    }
    val view = LocalView.current
    BackHandler(enabled = open) {
        PixelHapticEngine.playButtonTap(view.context, view)
        onClose()
    }

    val revealShape = remember { CircleReveal() }
    Box(Modifier.fillMaxSize().onGloballyPositioned { layerTopLeft = it.positionInRoot() }) {
        if (open || revealed) {
            val context = LocalContext.current
            val sources = LocalTodaySources.current
                ?: cachedSources[0]
                ?: AndroidTodaySources(context).also { cachedSources[0] = it }
            val comesBack = remember(context) {
                (context.findActivity() as? WaitsForPermissionGrant)?.let { ComesBackContext(context, it) } ?: context
            }
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val progress = reveal.value
                        if (progress < 1f) {
                            val from = origin()
                            val center = if (from != Offset.Unspecified) from - layerTopLeft else Offset(size.width * 0.1f, size.height - 40.dp.toPx())
                            val far = hypot(maxOf(center.x, size.width - center.x), maxOf(center.y, size.height - center.y))
                            revealShape.center = center
                            revealShape.radius = far * progress
                            shape = revealShape
                            clip = true
                        } else {
                            clip = false
                        }
                    }
            ) {
                CompositionLocalProvider(LocalTodaySources provides sources, LocalContext provides comesBack) {
                    SharedLoops(active = open) {
                        TodayPage(
                            active = open,
                            hiddenApps = hiddenApps,
                            recentSearches = recentSearches,
                            onBack = onClose,
                            onSearch = onSearch,
                            onOpenSettings = onOpenSettings,
                            weatherCache = weatherCache
                        )
                    }
                }
            }
        }
    }
}

/** How old the weather may get before opening or resuming the page reads it again. */
private const val REFRESH_MS = 15 * 60_000L

/** A circle of [radius] around [center], the Today page's edge as it opens out of its button. */
private class CircleReveal : Shape {
    var center: Offset = Offset.Zero
    var radius: Float = 0f
    private val path = Path()

    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        path.rewind()
        path.addOval(Rect(center, radius))
        return Outline.Generic(path)
    }
}

/**
 * Today's button in the search bar, to the left of the lens: the sun on its arc ([TodayIcon]), placed by the time of
 * day and rising to it as the search opens, at 30 dp (a little larger than the lens beside it) in the bar's icon weight and color.
 */
@Composable
internal fun TodayBarButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val now = rememberGlanceNow(60_000L)
    val animate by rememberAnimationsEnabled()
    Box(
        modifier = modifier
            .size(48.dp)
            .clip(CircleShape)
            .semantics { contentDescription = "Discover" }
            .bouncyClickable(shape = CircleShape, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        TodayIcon(
            hour = hourOfDay(now),
            color = MaterialTheme.colorScheme.onSurface,
            rise = animate,
            modifier = Modifier.size(30.dp)
        )
    }
}

/** The page's look: Up Next on the primary container, other cards on the container colors, round 24 to 28 dp corners. */
internal val CardShape = RoundedCornerShape(24.dp)

/**
 * Per-card isolated reactive state holder for [TodayPage]. Keeps rapidly changing feeds (notifications, media progress,
 * widget snapshots, site data, private-card reveal set) out of [TodayPage]'s top-level composition scope so updates
 * recompose only the affected card slot instead of the entire page tree.
 */
@Stable
private class TodayPageState(
    val sources: TodaySources,
    val nowState: State<Long>,
    val snapshotState: State<GlanceSnapshot>,
    val notificationsState: State<List<IndexedNotification>>,
    val appsState: State<Map<Int, AppCardData>>,
    val sitesState: State<Map<String, SiteData>>,
    val batteryState: State<TodayBattery?>
) {
    var active by mutableStateOf(true)
    var hiddenApps by mutableStateOf<Set<String>>(emptySet())
    var recentSearches by mutableStateOf<List<String>>(emptyList())
    var upNextOn by mutableStateOf(true)
    var weatherOn by mutableStateOf(true)
    var catchUpOn by mutableStateOf(true)
    var controlsOn by mutableStateOf(true)
    var phoneOn by mutableStateOf(true)
    var leftOffOn by mutableStateOf(true)
    var extrasOn by mutableStateOf(true)
    var leaveByOn by mutableStateOf(true)
    var locationOk by mutableStateOf(false)
    var leaveByBlocked by mutableStateOf(false)
    var homePlace by mutableStateOf("")
    var web by mutableStateOf(true)
    var webSuggestions by mutableStateOf(true)
    var engine by mutableStateOf("")
    var weather by mutableStateOf<WeatherReport?>(null)
    var tomorrowWeather by mutableStateOf<WeatherReport?>(null)
    var weatherFailed by mutableStateOf(false)
    /** Today's whole calendar and tomorrow's, ended events included; null until read, or while no Day Arc dial needs it. */
    var wholeDayEvents by mutableStateOf<List<CalendarEvent>?>(null)
    var refreshToken by mutableIntStateOf(0)
    var wordOffset by mutableIntStateOf(0)
    var appIcons by mutableStateOf<Map<String, ImageBitmap?>>(emptyMap())
    var revealed by mutableStateOf<Set<String>>(emptySet())
    var partStatuses by mutableStateOf<Map<CardKind, PartStatus>>(emptyMap())
    var pageStatuses by mutableStateOf<Map<CardKind, PartStatus>>(emptyMap())

    val zone: ZoneId get() = ZoneId.systemDefault()
    val readNow: () -> Long = { nowState.value }

    val effectiveRevealed: Set<String> by derivedStateOf { if (active) revealed else emptySet() }

    val today: LocalDate by derivedStateOf {
        Instant.ofEpochMilli(nowState.value).atZone(zone).toLocalDate()
    }

    val filteredNotifications: List<IndexedNotification> by derivedStateOf {
        val all = notificationsState.value
        val hidden = hiddenApps
        if (all.isEmpty() || hidden.isEmpty()) all else all.filterNot { it.packageName in hidden }
    }

    val catchUp: List<IndexedNotification> by derivedStateOf {
        val entries = filteredNotifications
        if (entries.isEmpty()) emptyList() else catchUpFrom(entries, nowState.value)
    }

    val delivery: TodayDelivery? by derivedStateOf {
        val entries = filteredNotifications
        if (entries.isEmpty()) null else deliveryFrom(entries, nowState.value, zone)
    }

    val events: List<CalendarEvent> by derivedStateOf {
        val all = snapshotState.value.events
        if (all.isEmpty()) emptyList() else all.filter { !it.allDay && it.beginMillis > nowState.value }
    }

    /** Today's timed events, ended and in-progress ones included, for the 24-hour Day Arc dial. */
    val dayArcEvents: List<CalendarEvent> by derivedStateOf {
        val all = wholeDayEvents ?: snapshotState.value.events
        if (all.isEmpty()) emptyList() else all.filter { !it.allDay }
    }

    val upNext: CalendarEvent? by derivedStateOf {
        if (!upNextOn) null else events.firstOrNull()?.takeIf { it.beginMillis - nowState.value < GLANCE_EVENT_WINDOW_MS }
    }

    val laterToday: List<CalendarEvent> by derivedStateOf {
        val day = today
        events.filter { Instant.ofEpochMilli(it.beginMillis).atZone(zone).toLocalDate() == day }
    }

    val tomorrowEvent: CalendarEvent? by derivedStateOf {
        if (!upNextOn) {
            null
        } else {
            val tomorrow = today.plusDays(1)
            events.firstOrNull { Instant.ofEpochMilli(it.beginMillis).atZone(zone).toLocalDate() == tomorrow }
        }
    }

    val birthdaysToday: List<GlanceBirthday> by derivedStateOf {
        snapshotState.value.birthdays.filter { it.daysAway == 0 }
    }

    val timer: GlanceTimer? by derivedStateOf { snapshotState.value.timers.firstOrNull() }

    val alarm: GlanceAlarm? by derivedStateOf {
        snapshotState.value.alarm?.takeIf { it.triggerAt > nowState.value && it.triggerAt - nowState.value < 24 * 3_600_000L }
    }

    val alarmTomorrow: GlanceAlarm? by derivedStateOf {
        snapshotState.value.alarm?.takeIf {
            Instant.ofEpochMilli(it.triggerAt).atZone(zone).toLocalDate() == today.plusDays(1)
        }
    }

    val media: GlanceMedia? by derivedStateOf { snapshotState.value.media }

    val sunset: Long? by derivedStateOf {
        weather?.sunset?.toEpochMilli()?.takeIf { it > nowState.value }
    }

    val countdown: TodayCountdown? by derivedStateOf {
        if (extrasOn) sources.countdown(today) else null
    }

    val word: TodayWord by derivedStateOf { wordOfTheDay(today, wordOffset) }

    val hasUpNext: Boolean by derivedStateOf { upNext != null }
    val hasRestOfDay: Boolean by derivedStateOf { laterToday.size + (if (sunset != null) 1 else 0) >= 2 }
    val hasWeather: Boolean by derivedStateOf {
        val w = weather
        w != null && w.hours.size >= 3
    }
    val hasTiles: Boolean by derivedStateOf { timer != null || alarm != null || delivery != null }
    val hasMedia: Boolean by derivedStateOf { snapshotState.value.media != null }
    val hasCatchUp: Boolean by derivedStateOf { catchUp.isNotEmpty() }
    val hasBattery: Boolean by derivedStateOf { batteryState.value != null }
    val hasRecentSearches: Boolean by derivedStateOf { recentSearches.isNotEmpty() }
    val hasCountdown: Boolean by derivedStateOf { countdown != null }
    val hasTomorrow: Boolean by derivedStateOf { alarmTomorrow != null || tomorrowWeather != null || tomorrowEvent != null }

    fun isHiddenAppCard(spec: CardSpec): Boolean {
        if (spec.kind != CardKind.APP) return false
        val hidden = hiddenApps
        if (hidden.isEmpty()) return false
        val providerPkg = spec.provider?.let { android.content.ComponentName.unflattenFromString(it)?.packageName }
        if (providerPkg != null && providerPkg in hidden) return true
        val dataPkg = appsState.value[spec.widgetId]?.packageName
        return !dataPkg.isNullOrEmpty() && dataPkg in hidden
    }

    fun baseShown(spec: CardSpec): Boolean = when (spec.kind) {
        CardKind.UP_NEXT, CardKind.REST_OF_DAY, CardKind.DAY_ARC_DIAL -> upNextOn
        CardKind.WEATHER, CardKind.WEATHER_DIAL -> weatherOn
        CardKind.FOCUS_DIAL, CardKind.TILES, CardKind.NOW_PLAYING, CardKind.TOMORROW -> true
        CardKind.CATCH_UP -> catchUpOn
        CardKind.CONTROLS -> controlsOn
        CardKind.PHONE -> phoneOn
        CardKind.LEFT_OFF -> leftOffOn
        CardKind.WORD, CardKind.YEAR -> extrasOn
        CardKind.APP -> !isHiddenAppCard(spec) && (spec.form == CardForm.CARD || spec.widgetId in appsState.value)
        CardKind.SITE -> spec.url in sitesState.value
    }

    fun hasContent(spec: CardSpec): Boolean = when (spec.kind) {
        CardKind.UP_NEXT -> hasUpNext
        CardKind.REST_OF_DAY -> hasRestOfDay
        CardKind.DAY_ARC_DIAL -> partStatus(CardKind.DAY_ARC_DIAL).access == null
        CardKind.WEATHER -> hasWeather
        CardKind.WEATHER_DIAL -> weather != null
        CardKind.FOCUS_DIAL -> true
        CardKind.TILES -> hasTiles
        CardKind.NOW_PLAYING -> hasMedia
        CardKind.CATCH_UP -> hasCatchUp
        CardKind.CONTROLS, CardKind.WORD -> true
        CardKind.PHONE -> spec.mode != CardMode.SHAPED || hasBattery
        CardKind.LEFT_OFF -> hasRecentSearches
        CardKind.YEAR -> hasCountdown
        CardKind.TOMORROW -> hasTomorrow
        CardKind.APP, CardKind.SITE -> true
    }

    fun partStatus(kind: CardKind): PartStatus = partStatuses[kind] ?: DEFAULT_STATUS
    fun pageStatus(kind: CardKind): PartStatus = pageStatuses[kind] ?: DEFAULT_STATUS

    fun shapedContent(
        context: Context,
        spec: CardSpec,
        forceCompact: Boolean = false,
        elapsedMs: Long = android.os.SystemClock.elapsedRealtime()
    ): ShapedContent? {
        val has = if (forceCompact && spec.kind == CardKind.PHONE) batteryState.value != null else hasContent(spec)
        if (!has) return null
        return when (spec.kind) {
            CardKind.UP_NEXT -> upNext?.let { shapedEvent(context, it, nowState.value) }
            CardKind.REST_OF_DAY -> shapedAgenda(context, laterToday, sunset)
            CardKind.DAY_ARC_DIAL -> null
            CardKind.CATCH_UP -> shapedCatchUp(catchUp)
            CardKind.LEFT_OFF -> recentSearches.firstOrNull()?.let { ShapedContent.Search(it) }
            CardKind.TOMORROW -> shapedTomorrow(context, today.plusDays(1), alarmTomorrow?.triggerAt, tomorrowWeather, tomorrowEvent)
            CardKind.WEATHER -> weather?.let { shapedWeather(context, it, nowState.value) }
            CardKind.WEATHER_DIAL -> null
            CardKind.FOCUS_DIAL -> null
            CardKind.TILES -> timer?.let { shapedTimer(it, nowState.value) }
                ?: alarm?.let { shapedAlarm(context, it, nowState.value) }
                ?: delivery?.let(::shapedDelivery)
            CardKind.NOW_PLAYING -> media?.let { shapedMedia(it, elapsedMs) }
            CardKind.PHONE -> batteryState.value?.let(::shapedBattery)
            CardKind.WORD -> shapedWord(word)
            CardKind.YEAR -> countdown?.let(::shapedCountdown)
            CardKind.APP -> appsState.value[spec.widgetId]?.let { ShapedContent.App(it, appIcons[it.packageName]) }
            CardKind.SITE -> sitesState.value[spec.url]?.let { ShapedContent.Site(it) }
            CardKind.CONTROLS -> null
        }
    }

    private companion object {
        val DEFAULT_STATUS = PartStatus("Has nothing to show right now")
    }
}

/**
 * The Today page: full-width cards in the page's order by default (Bento and Compact are Edit presets), pull-to-refresh,
 * auto-collapsed quiet cards pill during
 * browsing (full empty cards visible during Edit Mode), isolated per-card recomposition scopes, and live timestamps.
 */
@Composable
internal fun TodayPage(
    active: Boolean,
    hiddenApps: Set<String>,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    recentSearches: List<String> = emptyList(),
    onSearch: (String) -> Unit = {},
    preloadedWeather: Pair<WeatherReport, WeatherReport?>? = null,
    weatherCache: TodayWeatherCache? = null,
    immediateEntrance: Boolean = false,
    exitEditWhenInactive: Boolean = true,
    onEditingChanged: (Boolean) -> Unit = {}
) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val sources = LocalTodaySources.current ?: remember(context) { AndroidTodaySources(context) }
    val nowState = rememberTodayNowState(30_000L, enabled = active)
    var refreshToken by remember { mutableIntStateOf(0) }
    var weatherRefreshToken by remember { mutableIntStateOf(0) }
    var refreshing by remember { mutableStateOf(false) }

    val snapshotState = rememberTodaySnapshotState(hiddenApps, active, refreshToken)
    var upNextOn by rememberSetting(SettingsManager.TODAY_UP_NEXT)
    var weatherOn by rememberSetting(SettingsManager.TODAY_WEATHER)
    var catchUpOn by rememberSetting(SettingsManager.TODAY_CATCH_UP)
    var controlsOn by rememberSetting(SettingsManager.TODAY_CONTROLS)
    var phoneOn by rememberSetting(SettingsManager.TODAY_PHONE)
    var leftOffOn by rememberSetting(SettingsManager.TODAY_LEFT_OFF)
    var extrasOn by rememberSetting(SettingsManager.TODAY_EXTRAS)
    val leaveByOn by rememberSetting(SettingsManager.TODAY_LEAVE_BY)
    val homePlace by rememberSetting(SettingsManager.WEATHER_HOME_LOCATION)
    val web by rememberSetting(SettingsManager.SEARCH_WEB)
    val webSuggestions by rememberSetting(SettingsManager.SEARCH_WEB_SUGGESTIONS)
    val engine by rememberSetting(SettingsManager.SEARCH_ENGINE)
    val weatherBlock = NetworkPolicy.webAnswersBlock(web, webSuggestions, engine)
    val locationOk = rememberPermissionState { AndroidDeviceLocation(it).permitted() }
    val locationRequest = rememberTodayLocationRequest { }
    val temperatureChoice by rememberSetting(SettingsManager.TEMPERATURE_UNIT)
    val preferredUnit = TemperatureUnit.chosen(temperatureChoice, LocalLocale.current.platformLocale)
    val cache = weatherCache ?: remember { TodayWeatherCache() }

    LaunchedEffect(
        sources, cache, preloadedWeather == null, active, weatherOn, locationOk,
        preferredUnit, homePlace, weatherBlock, weatherRefreshToken
    ) {
        if (weatherBlock != null) {
            cache.report = null
            cache.failed = false
            cache.loadedAt = 0L
            return@LaunchedEffect
        }
        if (!weatherOn || preloadedWeather != null || !active) return@LaunchedEffect
        if (cache.homePlace != homePlace || cache.loadedUnit != preferredUnit) {
            cache.report = null
            cache.failed = false
            cache.loadedAt = 0L
            cache.homePlace = homePlace
            cache.loadedUnit = preferredUnit
        }
        if (!locationOk && homePlace.isBlank()) {
            cache.failed = false
            return@LaunchedEffect
        }
        val nowMs = System.currentTimeMillis()
        val todayDate = LocalDate.now()
        if (cache.report == null || cache.failed || nowMs - cache.loadedAt > REFRESH_MS || cache.loadedDate != todayDate) {
            val fetched = sources.weather()
            if (fetched != null) {
                cache.homePlace = homePlace
                cache.loadedUnit = preferredUnit
                cache.loadedAt = System.currentTimeMillis()
                cache.loadedDate = LocalDate.now()
                cache.report = fetched
                cache.failed = false
            } else if (cache.report == null) {
                cache.failed = true
            }
        }
    }

    val cachedWeather = cache.report?.takeIf {
        cache.homePlace == homePlace && cache.loadedUnit == preferredUnit
    }
    val loadedWeather = (preloadedWeather ?: cachedWeather)?.takeIf { weatherOn && weatherBlock == null }
    val weather = loadedWeather?.first
    val tomorrowWeather = loadedWeather?.second
    val weatherFailed = preloadedWeather == null &&
        weatherOn &&
        weatherBlock == null &&
        (locationOk || homePlace.isNotBlank()) &&
        weather == null &&
        cache.failed

    val notificationsOk = rememberNotificationAccessGranted()
    val notificationsState = rememberNotificationsState(
        sources,
        active,
        catchUpOn && (notificationsOk || !sources.requiresSystemNotificationGrant)
    )
    if (sources.requiresSystemNotificationGrant) {
        val syncLifecycle = LocalLifecycleOwner.current.lifecycle
        LaunchedEffect(active, syncLifecycle, notificationsOk, hiddenApps) {
            if (!active) return@LaunchedEffect
            val app = context.applicationContext
            val index = runCatching { app.appEntryPoint.notificationIndex() }.getOrNull() ?: return@LaunchedEffect
            syncLifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                withContext(Dispatchers.Default) {
                    com.pixel.intelligentsearch.core.glance.NotificationAccess.syncIndex(app, index)
                }
            }
        }
    }
    val cardStore = remember(context) { cardLayoutStore(context.applicationContext) }
    val cardLayout by cardStore.layout.collectAsStateWithLifecycle()
    val cardsLoaded by cardStore.isLoaded.collectAsStateWithLifecycle()
    val editState = rememberDiscoverEditState()
    val overlayGestureLock = LocalOverlayGestureLock.current
    val currentOnEditingChanged by rememberUpdatedState(onEditingChanged)
    val widgetHost = remember(context) { androidWidgetCards(context.applicationContext) }
    editState.onEditingChanged = { editing -> currentOnEditingChanged(editing) }
    editState.onHoldWidget = widgetHost::holdForEditSession
    editState.onReleaseWidget = widgetHost::releaseEditSessionHold
    DisposableEffect(editState, overlayGestureLock) {
        overlayGestureLock?.onExitEdit = { if (editState.editing) editState.exit() }
        onDispose {
            overlayGestureLock?.onExitEdit = null
            currentOnEditingChanged(false)
        }
    }
    LaunchedEffect(active, exitEditWhenInactive) {
        if (exitEditWhenInactive && !active && editState.editing) editState.exit()
    }
    LaunchedEffect(cardsLoaded) {
        if (cardsLoaded) editState.syncLoadedLayout(cardStore.layout.value)
    }

    val widgets = remember(context) { widgetCards(context.applicationContext) }
    val appsState = widgets.cards.collectAsStateWithLifecycle()
    val siteSource = remember(context) { siteCards(context.applicationContext) }
    val sitesState = siteSource.sites.collectAsStateWithLifecycle()

    val phoneNeedsBattery = remember(cardLayout.cards, phoneOn) {
        phoneOn && cardLayout.cards.any { it.kind == CardKind.PHONE }
    }
    val batteryState = remember(sources, active && phoneNeedsBattery) {
        if (active && phoneNeedsBattery) sources.battery() else emptyFlow()
    }.collectAsStateWithLifecycle(initialValue = null)

    val pageState = remember(sources, nowState, snapshotState, notificationsState, appsState, sitesState, batteryState) {
        TodayPageState(sources, nowState, snapshotState, notificationsState, appsState, sitesState, batteryState)
    }
    pageState.active = active
    pageState.hiddenApps = hiddenApps
    pageState.recentSearches = recentSearches
    pageState.upNextOn = upNextOn
    pageState.weatherOn = weatherOn
    pageState.catchUpOn = catchUpOn
    pageState.controlsOn = controlsOn
    pageState.phoneOn = phoneOn
    pageState.leftOffOn = leftOffOn
    pageState.extrasOn = extrasOn
    pageState.leaveByOn = leaveByOn
    pageState.locationOk = locationOk
    pageState.leaveByBlocked = NetworkPolicy.aiBlock(web, engine) != null
    pageState.homePlace = homePlace
    pageState.web = web
    pageState.webSuggestions = webSuggestions
    pageState.engine = engine
    pageState.weather = weather
    pageState.tomorrowWeather = tomorrowWeather
    pageState.weatherFailed = weatherFailed
    pageState.refreshToken = refreshToken

    val widgetIds = remember(cardLayout.cards) { cardLayout.cards.filter { it.kind == CardKind.APP }.map { it.widgetId }.toSet() }
    val shapedWidgetIds = remember(cardLayout.cards, hiddenApps) {
        cardLayout.cards
            .filter { it.kind == CardKind.APP && it.form == CardForm.SHAPE && !pageState.isHiddenAppCard(it) }
            .map { it.widgetId }
            .toSet()
    }
    val siteUrls = remember(cardLayout.cards) { cardLayout.cards.mapNotNull { it.url }.toSet() }
    val lifecycleOwner = LocalLifecycleOwner.current

    LaunchedEffect(active, shapedWidgetIds) {
        if (!active) return@LaunchedEffect
        if (shapedWidgetIds.isNotEmpty()) widgets.refresh(shapedWidgetIds)
    }
    // Pre-warm widget picker choices off-main on entering Edit Mode so Replace / Add -> Widgets opens immediately.
    LaunchedEffect(editState.editing) {
        if (editState.editing) {
            try {
                widgets.choices()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                // Picker will retry cleanly if opened.
            }
        }
    }
    LaunchedEffect(active, siteUrls, lifecycleOwner) {
        if (!active || siteUrls.isEmpty()) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            siteSource.refresh(siteUrls)
        }
    }
    LaunchedEffect(cardsLoaded, widgetIds) {
        if (!cardsLoaded) return@LaunchedEffect
        widgets.keepOnly(cardStore.allReferencedWidgetIds() + widgetIds + editState.pendingWidgets)
    }

    // Isolated observer for app card icons so widget map emissions never recompose TodayPage.
    AppIconsObserver(pageState, context)

    val calendarOk = rememberCalendarAllowed()
    // The Day Arc dial maps the whole day, and the snapshot's events leave out what has ended. Read again whenever those
    // change. Only from the phone's own calendar: a source given to the page has all its events in the snapshot.
    val readsWholeDay = LocalGlanceSource.current == null && calendarOk && upNextOn &&
        cardLayout.cards.any { it.kind == CardKind.DAY_ARC_DIAL }
    LaunchedEffect(pageState, active, readsWholeDay, refreshToken) {
        if (!readsWholeDay) {
            pageState.wholeDayEvents = null
            return@LaunchedEffect
        }
        if (!active) return@LaunchedEffect
        snapshotFlow { snapshotState.value.events }.collectLatest {
            pageState.wholeDayEvents = SystemDataProvider.getUpcomingEvents(context.applicationContext, wholeToday = true)
        }
    }
    val calendarRequest = rememberCalendarRequest { upNextOn = true }
    var notificationsFor by rememberSaveable { mutableStateOf<String?>(null) }
    val notificationsRequest = rememberNotificationAccessRequest { granted ->
        if (granted) {
            if (notificationsFor == CardKind.CATCH_UP.key) catchUpOn = true
            NotificationAccess.start(context)
        }
        notificationsFor = null
    }
    NotificationAccessDialog(notificationsRequest)

    val retryWeather: () -> Unit = remember(cache) {
        {
            cache.loadedAt = 0L
            cache.failed = false
            weatherRefreshToken += 1
        }
    }

    val statusMap = remember(
        calendarOk, notificationsOk, locationOk, upNextOn, weatherOn, catchUpOn,
        controlsOn, phoneOn, leftOffOn, extrasOn, weatherBlock, homePlace.isBlank(), weatherFailed
    ) {
        fun turnOn(on: () -> Unit) = PartStatus("Turned off", "Tap to turn on", "Turn On", on)
        fun askNotifications(kind: CardKind) = PartStatus(
            "Needs notification access",
            "Tap to allow",
            "Allow Notification Access",
            access = CardAccess.NOTIFICATIONS,
            fix = {
                notificationsFor = kind.key
                notificationsRequest.request()
            }
        )
        val calendarNeeded = PartStatus(
            "Needs calendar access",
            "Tap to allow",
            "Allow Calendar Access",
            access = CardAccess.CALENDAR,
            fix = { calendarRequest.request() }
        )
        CardKind.entries.associateWith { kind ->
            when (kind) {
                CardKind.UP_NEXT -> when {
                    !calendarOk -> calendarNeeded
                    !upNextOn -> turnOn { upNextOn = true }
                    else -> PartStatus("Shows when you have an event in the next 24 hours")
                }
                CardKind.REST_OF_DAY -> when {
                    !calendarOk -> calendarNeeded
                    !upNextOn -> turnOn { upNextOn = true }
                    else -> PartStatus("Shows when two or more things are left today")
                }
                CardKind.DAY_ARC_DIAL -> when {
                    !calendarOk -> calendarNeeded
                    !upNextOn -> turnOn { upNextOn = true }
                    else -> PartStatus("Interactive 24-hour schedule dial")
                }
                CardKind.FOCUS_DIAL -> PartStatus("Twist to set a Focus timer with automatic restore")
                CardKind.WEATHER, CardKind.WEATHER_DIAL -> when {
                    !weatherOn -> turnOn { weatherOn = true }
                    weatherBlock != null -> PartStatus(
                        when (weatherBlock) {
                            NetworkPolicy.Block.TOR -> "Off while Tor is your search engine"
                            NetworkPolicy.Block.WEB_OFF -> "Needs Web on in Search Sources"
                            NetworkPolicy.Block.WEB_SUGGESTIONS_OFF -> "Needs Web Suggestions on in Web Search"
                        }
                    )
                    !locationOk && homePlace.isBlank() -> PartStatus(
                        "Needs your location",
                        "Tap to allow",
                        "Allow Location",
                        access = CardAccess.LOCATION,
                        fix = { locationRequest.request() }
                    )
                    weatherFailed -> PartStatus(
                        "Couldn't load the forecast",
                        "Tap to retry",
                        "Retry",
                        fix = retryWeather
                    )
                    else -> PartStatus("Shows once the forecast is in")
                }
                CardKind.TILES -> if (!notificationsOk) askNotifications(kind) else PartStatus("Shows with a timer, an alarm within a day, or a package on its way while Catch Up is on")
                CardKind.NOW_PLAYING -> if (!notificationsOk) askNotifications(kind) else PartStatus("Shows while something is playing")
                CardKind.CATCH_UP -> when {
                    !notificationsOk -> askNotifications(kind)
                    !catchUpOn -> turnOn { catchUpOn = true }
                    else -> PartStatus("Shows missed calls, messages and emails from the last 12 hours")
                }
                CardKind.CONTROLS -> if (!controlsOn) turnOn { controlsOn = true } else PartStatus("Shows your quick controls")
                CardKind.PHONE -> if (!phoneOn) turnOn { phoneOn = true } else PartStatus("Shows your battery and screen time")
                CardKind.LEFT_OFF -> if (!leftOffOn) turnOn { leftOffOn = true } else PartStatus("Shows after your first search")
                CardKind.WORD -> if (!extrasOn) turnOn { extrasOn = true } else PartStatus("Shows today's word")
                CardKind.YEAR -> if (!extrasOn) turnOn { extrasOn = true } else PartStatus("Shows when a holiday is coming up")
                CardKind.TOMORROW -> PartStatus("Shows when tomorrow has an alarm, an event or a forecast")
                CardKind.APP, CardKind.SITE -> PartStatus("Has nothing to show right now")
            }
        }
    }
    val pageStatusMap = remember(statusMap) {
        statusMap.mapValues { (_, st) -> if (st.access != null) PartStatus(st.note, access = st.access) else st }
    }
    pageState.partStatuses = statusMap
    pageState.pageStatuses = pageStatusMap
    editState.updatePartStatuses(statusMap)

    // Private cards re-lock immediately when Discover becomes inactive or the host pauses.
    val currentActive by rememberUpdatedState(active)
    val scope = rememberCoroutineScope()
    val accessibility = LocalAccessibilityManager.current
    val revealJobs = remember { HashMap<String, Job>() }
    val clearRevealed = remember(pageState, revealJobs) {
        {
            revealJobs.values.forEach { it.cancel() }
            revealJobs.clear()
            if (pageState.revealed.isNotEmpty()) pageState.revealed = emptySet()
        }
    }
    val revealCard: (CardSpec) -> Unit = remember(pageState, revealJobs, scope, accessibility) {
        { spec ->
            if (currentActive) {
                pageState.revealed = pageState.revealed + spec.id
                revealJobs.remove(spec.id)?.cancel()
                revealJobs[spec.id] = scope.launch {
                    delay(
                        accessibility?.calculateRecommendedTimeoutMillis(
                            PRIVATE_SHOWN_MS,
                            containsIcons = true,
                            containsText = true,
                            containsControls = true
                        ) ?: PRIVATE_SHOWN_MS
                    )
                    revealJobs.remove(spec.id)
                    pageState.revealed = pageState.revealed - spec.id
                }
            }
        }
    }
    LaunchedEffect(active) {
        if (!active) clearRevealed()
    }

    val removeCard: (CardSpec) -> Unit = remember(cardStore, widgets, siteSource) {
        { spec ->
            cardStore.edit { now -> now.copy(cards = now.cards.filterNot { it.id == spec.id }) }
            forgetCard(
                spec = spec,
                layout = cardStore.layout.value,
                widgets = widgets,
                sites = siteSource,
                allReferencedWidgetIds = cardStore.allReferencedWidgetIds(),
                allReferencedSiteUrls = cardStore.allReferencedSiteUrls()
            )
        }
    }

    val is24Hour = com.pixel.intelligentsearch.core.ui.rememberShared24HourFormat()
    var setupLaunched by rememberSaveable { mutableStateOf(false) }
    val currentShapedWidgetIds by rememberUpdatedState(shapedWidgetIds)
    val currentWeatherOn by rememberUpdatedState(weatherOn)
    val currentWeatherBlock by rememberUpdatedState(weatherBlock)
    val currentPreloadedWeather by rememberUpdatedState(preloadedWeather)

    DisposableEffect(lifecycleOwner, widgets, cache) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                clearRevealed()
            } else if (event == Lifecycle.Event.ON_RESUME) {
                if (setupLaunched && currentActive) {
                    setupLaunched = false
                    val apps = pageState.appsState.value
                    val ids = currentShapedWidgetIds.filter { apps[it]?.state == AppCardState.SETUP }
                    if (ids.isNotEmpty()) widgets.refresh(ids)
                }
                if (currentActive && currentWeatherOn && currentWeatherBlock == null && currentPreloadedWeather == null) {
                    val stale = cache.report == null ||
                        cache.failed ||
                        System.currentTimeMillis() - cache.loadedAt > REFRESH_MS ||
                        cache.loadedDate != LocalDate.now()
                    if (stale) {
                        weatherRefreshToken++
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            clearRevealed()
        }
    }

    val triggerManualRefresh: () -> Unit = {
        if (!refreshing) {
            refreshing = true
            scope.launch {
                val startedAt = System.currentTimeMillis()
                if (weatherOn && weatherBlock == null && preloadedWeather == null && (locationOk || homePlace.isNotBlank())) {
                    cache.loadedAt = 0L
                    cache.failed = false
                    val fetched = sources.weather()
                    if (fetched != null) {
                        cache.homePlace = homePlace
                        cache.loadedUnit = preferredUnit
                        cache.loadedAt = System.currentTimeMillis()
                        cache.report = fetched
                        cache.failed = false
                    } else if (cache.report == null) {
                        cache.failed = true
                    }
                }
                if (siteUrls.isNotEmpty()) siteSource.forceRefresh(siteUrls)
                if (shapedWidgetIds.isNotEmpty()) widgets.refresh(shapedWidgetIds)
                refreshToken++
                val elapsed = System.currentTimeMillis() - startedAt
                if (elapsed < 350L) delay(350L - elapsed)
                refreshing = false
            }
        }
    }

    val density = LocalDensity.current
    val resources = androidx.compose.ui.platform.LocalResources.current
    val setUpWidget = rememberWidgetSetup(onLaunched = { setupLaunched = true })
    val addWidget = rememberWidgetAdder(
        onAdded = { id, provider, replaceCardId ->
            val info = runCatching { AppWidgetManager.getInstance(context).getAppWidgetInfo(id) }.getOrNull()
            val newCard = newAppCard(id, provider, info, density.density)
            if (replaceCardId != null) {
                val minWidthDp = (info?.minResizeWidth?.takeIf { it > 0 } ?: info?.minWidth ?: 0) / density.density
                val minHeightDp = (info?.minResizeHeight?.takeIf { it > 0 } ?: info?.minHeight ?: 0) / density.density
                val minWidthFrac = if (minWidthDp > 0f) {
                    if (editState.page > 0) {
                        ((minWidthDp * density.density + editState.gap) / editState.page).coerceIn(0f, 1f)
                    } else {
                        val pageDp = (resources.displayMetrics.widthPixels / density.density - 28f).coerceAtLeast(1f)
                        ((minWidthDp + 10f) / (pageDp + 10f)).coerceIn(0f, 1f)
                    }
                } else {
                    0f
                }
                if (editState.editing) {
                    editState.replaceWidgetCard(replaceCardId, newCard, minWidthFrac = minWidthFrac, minHeightDp = minHeightDp)
                } else {
                    cardStore.edit { now ->
                        val idx = now.cards.indexOfFirst { it.id == replaceCardId }
                        if (idx >= 0) {
                            val old = now.cards[idx]
                            val targetForm = old.form
                            val targetMode = if (targetForm == CardForm.SHAPE) CardMode.SHAPED else CardMode.BOX
                            val targetWidth = if (targetMode == CardMode.BOX) {
                                maxOf(old.frame.width, minWidthFrac).coerceIn(0f, 1f)
                            } else {
                                old.frame.width
                            }
                            val targetX = old.frame.x.coerceIn(0f, (1f - targetWidth).coerceAtLeast(0f))
                            val targetHeight = if (targetMode == CardMode.BOX) {
                                maxOf(old.frame.height.takeIf { it > 0f } ?: newCard.frame.height, minHeightDp)
                            } else {
                                0f
                            }
                            val updated = now.cards.toMutableList().apply {
                                this[idx] = old.copy(
                                    id = newCard.id,
                                    kind = CardKind.APP,
                                    widgetId = newCard.widgetId,
                                    provider = newCard.provider,
                                    url = null,
                                    form = targetForm,
                                    frame = old.frame.copy(x = targetX, width = targetWidth, height = targetHeight)
                                )
                            }
                            val nextHidden = if (old.kind.builtIn) now.hidden + old.kind else now.hidden
                            now.copy(cards = updated, hidden = nextHidden)
                        } else {
                            now.copy(cards = now.cards + newCard)
                        }
                    }
                }
                editState.announce("Widget replaced")
            } else {
                if (editState.editing) {
                    editState.addCustomCard(newCard)
                } else {
                    cardStore.edit { now -> now.copy(cards = now.cards + newCard) }
                }
                editState.announce("Card added")
            }
        },
        onFailed = { message -> Toast.makeText(context, message, Toast.LENGTH_SHORT).show() },
        onSetupLaunched = { setupLaunched = true }
    )

    val warm = if (scheme.surface.luminance() < 0.5f) Color(0xFFF2B872) else Color(0xFFB5651D)
    val scroll = rememberScrollState()
    val animate by rememberAnimationsEnabled()
    val parts = remember(immediateEntrance) { PartsInTurn(all = !animate || immediateEntrance) }
    LaunchedEffect(parts, animate, immediateEntrance) {
        if (!animate || immediateEntrance) parts.revealAll() else parts.composeInTurn()
    }

    val themeMode = LocalThemeMode.current
    val askLocationCallback = remember(locationRequest) { { locationRequest.request() } }
    Box(
        Modifier
            .fillMaxSize()
            .background(scheme.surface)
            .pointerInput(Unit) { detectTapGestures { } }
            .semantics { isTraversalGroup = true }
            .testTag(TODAY_PAGE_TAG)
    ) {
        LivingLight(warm, moving = active)
        if (themeMode.isFullChristmas) {
            FestiveSnowfallOverlay(isPaused = !active)
        }
        CompositionLocalProvider(
            LocalIs24HourFormat provides is24Hour,
            LocalTodayNow provides pageState.readNow
        ) {
            ConfettiHost {
                ProvideAmbientBudget(active = !editState.editing) {
                    val pullToRefreshState = rememberPullToRefreshState()
                    PullToRefreshBox(
                        isRefreshing = refreshing,
                        onRefresh = triggerManualRefresh,
                        state = pullToRefreshState,
                        enabled = !editState.editing,
                        indicator = {
                            @OptIn(ExperimentalMaterial3ExpressiveApi::class)
                            PullToRefreshDefaults.LoadingIndicator(
                                state = pullToRefreshState,
                                isRefreshing = refreshing,
                                modifier = Modifier.align(Alignment.TopCenter)
                            )
                        },
                        modifier = Modifier
                            .fillMaxSize()
                            .statusBarsPadding()
                            .semantics { traversalIndex = 0f }
                    ) {
                        // Snap top padding on Frame 1 so the scroll anchor compensates it in one pass without drifting active drags/pinches.
                        val contentTopPad = if (editState.editing) 64.dp else 8.dp
                        val posture = com.pixel.intelligentsearch.core.ui.rememberEffectiveFoldablePosture()
                        val innerWidthDp = (posture.windowWidthDp - 28.dp).coerceAtLeast(0.dp)
                        val browseTwoPaneSplit = if (!editState.editing && innerWidthDp >= 680.dp) {
                            posture.verticalSplit(
                                containerWidthDp = innerWidthDp,
                                containerStartOffsetDp = 14.dp,
                                minGapDp = if (posture.isBookPosture) 24.dp else 16.dp,
                                minLeftDp = 300.dp,
                                minRightDp = 300.dp,
                                fallbackLeftFraction = 0.50f,
                                allowWithoutHinge = true
                            )
                        } else {
                            null
                        }
                        val wideEditCanvas = editState.editing && innerWidthDp >= 600.dp
                        Column(
                            Modifier
                                .fillMaxSize()
                                .imePadding()
                                .verticalScroll(scroll)
                                .pointerInput(editState) {
                                    detectTapGestures {
                                        if (editState.editing && editState.active == null && editState.selectedId != null) {
                                            editState.select(null)
                                        }
                                    }
                                }
                                .padding(start = 14.dp, end = 14.dp, top = contentTopPad),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            val greetingBlock = @Composable {
                                Box(
                                    Modifier
                                        .graphicsLayer {
                                            alpha = (1f - scroll.value / with(density) { 260.dp.toPx() }).coerceIn(0f, 1f)
                                        }
                                        .then(
                                            if (editState.editing) {
                                                Modifier
                                                    .clearAndSetSemantics {}
                                                    .focusProperties { onEnter = { cancelFocusChange() } }
                                                    .focusGroup()
                                            } else Modifier
                                        )
                                ) {
                                    Enter(0, parts, immediate = immediateEntrance) {
                                        GreetingHost(pageState, warm)
                                    }
                                    if (editState.editing) {
                                        // Shield greeting chips while editing so taps deselect instead of launching apps.
                                        Box(
                                            Modifier
                                                .matchParentSize()
                                                .pointerInput(editState) {
                                                    detectTapGestures {
                                                        if (editState.active == null && editState.selectedId != null) {
                                                            editState.select(null)
                                                        }
                                                    }
                                                }
                                        )
                                    }
                                }
                            }
                            if (browseTwoPaneSplit != null) {
                                com.pixel.intelligentsearch.core.ui.FoldableTwoPaneRow(
                                    split = browseTwoPaneSplit,
                                    left = { greetingBlock() },
                                    right = {
                                        AccessCardHost(
                                            layout = cardLayout,
                                            state = pageState,
                                            editing = false,
                                            parts = parts,
                                            immediateEntrance = immediateEntrance
                                        )
                                    }
                                )
                            } else if (wideEditCanvas) {
                                com.pixel.intelligentsearch.core.ui.FoldableCenteredPane(maxWidth = 520.dp) {
                                    greetingBlock()
                                }
                            } else {
                                greetingBlock()
                                AccessCardHost(
                                    layout = cardLayout,
                                    state = pageState,
                                    editing = editState.editing,
                                    parts = parts,
                                    immediateEntrance = immediateEntrance
                                )
                            }
                            val shownInBrowsing = remember(pageState) {
                                { spec: CardSpec ->
                                    pageState.baseShown(spec) &&
                                        !isQuietEmptyCard(spec, pageState.hasContent(spec), pageState.pageStatus(spec.kind))
                                }
                            }
                            editState.browsingShown = shownInBrowsing
                            val shownInGrid = remember(pageState, editState, shownInBrowsing) {
                                { spec: CardSpec ->
                                    if (!pageState.baseShown(spec)) {
                                        false
                                    } else if (editState.editing) {
                                        true
                                    } else {
                                        shownInBrowsing(spec)
                                    }
                                }
                            }
                            editState.editTitle = { spec -> editCardTitle(spec, pageState.appsState.value, pageState.sitesState.value) }
                            val cardIds = remember(cardLayout.cards) { cardLayout.cards.map { it.id } }
                            val turns = remember(cardIds) {
                                cardIds.withIndex().associate { (i, id) -> id to (1 + i) }
                            }
                            val anyGridVisible by remember(cardLayout.cards, shownInGrid) {
                                derivedStateOf { cardLayout.cards.any(shownInGrid) }
                            }
                            val anyQuietCards by remember(cardLayout.cards, pageState, editState.editing) {
                                derivedStateOf {
                                    !editState.editing && cardLayout.cards.any { spec ->
                                        pageState.baseShown(spec) && isQuietEmptyCard(spec, pageState.hasContent(spec), pageState.pageStatus(spec.kind))
                                    }
                                }
                            }
                            val dayModesState by cardStore.dayModes.collectAsStateWithLifecycle()
                            LaunchedEffect(active, editState.editing, dayModesState.enabled, dayModesState.autoSwitch) {
                                if (active && !editState.editing && dayModesState.enabled && dayModesState.autoSwitch) {
                                    cardStore.syncAutoDayMode(pageState.readNow())
                                }
                            }
                            val glanceClock = LocalGlanceClock.current
                            val discoverMinShape = remember(pageState, context, glanceClock, density.fontScale) {
                                { spec: CardSpec ->
                                    leastShapeDp(
                                        pageState.shapedContent(context, spec, elapsedMs = glanceClock.elapsed()),
                                        density.fontScale,
                                        emptyKind = spec.kind
                                    )
                                }
                            }
                            val discoverLabel = remember(pageState) {
                                { spec: CardSpec -> cardLabel(spec, pageState.appsState.value, pageState.sitesState.value) }
                            }
                            // Keep editState synchronized at the TodayPage level even when DiscoverGrid is unmounted in
                            // unfolded two-pane browsing, so Day Mode switches / external edits never leave editState.layout
                            // or pendingScrollAnchor stale before entering Edit Mode.
                            SideEffect {
                                editState.onLayoutChange = cardStore::update
                                editState.shown = shownInGrid
                                editState.minShape = discoverMinShape
                                editState.label = discoverLabel
                                editState.scroll = scroll
                                if (!editState.editing && editState.layout != cardLayout) {
                                    editState.layout = cardLayout
                                }
                                if (browseTwoPaneSplit != null && editState.pendingScrollAnchor != null) {
                                    editState.pendingScrollAnchor = null
                                }
                            }
                            LaunchedEffect(widgetIds, density.density) {
                                if (widgetIds.isEmpty()) return@LaunchedEffect
                                editState.preloadWidgetLeast(widgetIds.toList())
                            }
                            if (editState.editing || dayModesState.enabled) {
                                val dayModesContent = @Composable {
                                    DiscoverDayModesBar(
                                        state = dayModesState,
                                        editing = editState.editing,
                                        onToggleEnabled = cardStore::setDayModesEnabled,
                                        onToggleAuto = { auto ->
                                            val cur = cardStore.dayModes.value
                                            val nowMs = System.currentTimeMillis()
                                            val willSwitch = cardStore.isLoaded.value &&
                                                auto &&
                                                cur.enabled &&
                                                DiscoverDayMode.forLocalTime(nowMs) != cur.activeMode
                                            if (editState.editing && willSwitch) {
                                                editState.prepareForDayModeSwitch()
                                            }
                                            cardStore.setDayModesAutoSwitch(auto, nowMs)
                                            if (editState.editing && cardStore.dayModes.value.activeMode != cur.activeMode) {
                                                editState.rebaseForDayMode(cardStore.layout.value)
                                            }
                                        },
                                        onSelectMode = { mode ->
                                            if (!cardStore.isLoaded.value || cardStore.dayModes.value.activeMode == mode) {
                                                return@DiscoverDayModesBar
                                            }
                                            if (editState.editing) editState.prepareForDayModeSwitch()
                                            cardStore.selectDayMode(mode)
                                            if (editState.editing) {
                                                editState.rebaseForDayMode(cardStore.layout.value)
                                            }
                                        }
                                    )
                                }
                                if (wideEditCanvas || browseTwoPaneSplit != null) {
                                    com.pixel.intelligentsearch.core.ui.FoldableCenteredPane(
                                        maxWidth = if (wideEditCanvas) 520.dp else 680.dp
                                    ) {
                                        dayModesContent()
                                    }
                                } else {
                                    dayModesContent()
                                }
                            }
                            IdleClockScope(layout = cardLayout, state = pageState, editing = editState.editing, active = active) { idleTime ->
                                if (browseTwoPaneSplit != null) {
                                    // Hinge-aware two-half browsing masonry on unfolded foldables & wide displays:
                                    // keeps shaped tiles at crisp ~185-195dp pairs inside one half, dials & Quick Controls
                                    // at authentic ~380-400dp proportions, and ensures zero cards ever cross the fold crease.
                                    val visibleCards by remember(cardLayout.cards, shownInGrid) {
                                        derivedStateOf { cardLayout.cards.filter(shownInGrid).distinctBy { it.id } }
                                    }
                                    DiscoverFoldableTwoPaneBody(
                                        split = browseTwoPaneSplit,
                                        cards = visibleCards,
                                        turns = turns,
                                        parts = parts,
                                        immediateEntrance = immediateEntrance,
                                        state = pageState,
                                        editState = editState,
                                        idleTime = idleTime,
                                        onSearch = onSearch,
                                        onReveal = revealCard,
                                        onRemove = removeCard,
                                        onSetupWidget = setUpWidget,
                                        onRetryWeather = retryWeather,
                                        onAskLocation = askLocationCallback
                                    )
                                } else {
                                    val gridComposable = @Composable {
                                        DiscoverGrid(
                                            state = editState,
                                            layout = cardLayout,
                                            onLayoutChange = cardStore::update,
                                            shown = shownInGrid,
                                            minShape = discoverMinShape,
                                            label = discoverLabel,
                                            scroll = scroll,
                                            compactCard = { spec, cardModifier ->
                                                Enter(turns[spec.id] ?: 1, parts, immediate = immediateEntrance || editState.editing) {
                                                    TodayShapedSlot(
                                                        spec = spec,
                                                        state = pageState,
                                                        editState = editState,
                                                        idleTime = idleTime,
                                                        onSearch = onSearch,
                                                        onReveal = revealCard,
                                                        onRemove = removeCard,
                                                        onSetupWidget = setUpWidget,
                                                        forceCompact = true,
                                                        modifier = cardModifier
                                                    )
                                                }
                                            }
                                        ) { spec, cardModifier ->
                                            Enter(turns[spec.id] ?: 1, parts, immediate = immediateEntrance || editState.editing) {
                                                TodayCardSlot(
                                                    spec = spec,
                                                    state = pageState,
                                                    editState = editState,
                                                    idleTime = idleTime,
                                                    onSearch = onSearch,
                                                    onReveal = revealCard,
                                                    onRemove = removeCard,
                                                    onSetupWidget = setUpWidget,
                                                    onRetryWeather = retryWeather,
                                                    onAskLocation = askLocationCallback,
                                                    modifier = cardModifier
                                                )
                                            }
                                        }
                                    }
                                    if (wideEditCanvas) {
                                        com.pixel.intelligentsearch.core.ui.FoldableCenteredPane(maxWidth = 520.dp) {
                                            gridComposable()
                                        }
                                    } else {
                                        gridComposable()
                                    }
                                }
                            }
                            if (!anyGridVisible && !anyQuietCards) {
                                com.pixel.intelligentsearch.core.ui.FoldableCenteredPane(maxWidth = 600.dp) {
                                    EmptyDiscoverCard(
                                        onAddCards = {
                                            if (!editState.editing) editState.enter(null)
                                            editState.open(EditSheet.ADD)
                                        },
                                        onChooseLayout = {
                                            if (!editState.editing) editState.enter(null)
                                            editState.open(EditSheet.LAYOUTS)
                                        }
                                    )
                                }
                            }
                            com.pixel.intelligentsearch.core.ui.FoldableCenteredPane(maxWidth = 680.dp) {
                                QuietCardsHost(
                                    layout = cardLayout,
                                    state = pageState,
                                    editing = editState.editing,
                                    onEditCard = { editState.enter(it.id, revealCard = true) }
                                )
                            }
                            if (themeMode.isFestive) {
                                val confettiFooter = LocalConfetti.current
                                com.pixel.intelligentsearch.core.ui.FoldableCenteredPane(maxWidth = 680.dp) {
                                    FestiveNordicCabinDiorama(
                                        height = if (themeMode.isFullChristmas) 184.dp else 152.dp,
                                        isPaused = !active,
                                        onTreeTap = { pos -> confettiFooter.burst(pos) },
                                        modifier = Modifier
                                            .padding(top = 8.dp)
                                            .clip(RoundedCornerShape(24.dp))
                                    )
                                }
                            }
                            EditBottomClearanceSpacer(editState, animate)
                        }
                    }
                }
            }
        }
        if (!editState.editing) {
            val bottomFade = remember(scheme.surface) { Brush.verticalGradient(listOf(Color.Transparent, scheme.surface)) }
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(110.dp)
                    .background(bottomFade)
            )
        }
        TodayBar(
            onBack = onBack,
            onOpenSettings = onOpenSettings,
            visible = !editState.editing,
            modifier = Modifier.align(Alignment.BottomStart).navigationBarsPadding()
        )
        if (themeMode.isFestive) {
            FestiveStringLights(
                dense = themeMode.isFullChristmas,
                isPaused = !active,
                modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding()
            )
        }
        EditButton(
            visible = !editState.editing,
            onClick = { editState.enter(null) },
            modifier = Modifier.align(Alignment.BottomEnd).navigationBarsPadding()
        )
        DiscoverEditChrome(
            state = editState,
            layout = cardLayout,
            onLayoutChange = cardStore::update,
            widgetChoices = { widgets.choices().filterNot { it.packageName in hiddenApps } },
            onAddWidget = addWidget,
            onAddSite = { input, form, shape, replaceCardId ->
                addNormalizedSiteCard(
                    input = input,
                    existingCards = {
                        val all = cardStore.layout.value.cards
                        if (replaceCardId == null) all else all.filter { it.id != replaceCardId }
                    },
                    addSite = { siteSource.add(it) },
                    onCommit = { data ->
                        val newCard = newSiteCard(data.url, form, shape)
                        if (replaceCardId != null) {
                            if (editState.editing) {
                                editState.replaceWithSite(replaceCardId, newCard)
                            } else {
                                cardStore.edit { now ->
                                    val idx = now.cards.indexOfFirst { it.id == replaceCardId }
                                    if (idx >= 0) {
                                        val old = now.cards[idx]
                                        val targetHeight = if (newCard.form == CardForm.SHAPE) 0f else old.frame.height.takeIf { it > 0f } ?: newCard.frame.height
                                        val updated = now.cards.toMutableList().apply {
                                            this[idx] = old.copy(
                                                id = newCard.id,
                                                kind = CardKind.SITE,
                                                widgetId = 0,
                                                provider = null,
                                                url = newCard.url,
                                                form = newCard.form,
                                                shape = newCard.shape,
                                                frame = old.frame.copy(height = targetHeight)
                                            )
                                        }
                                        val nextHidden = if (old.kind.builtIn) now.hidden + old.kind else now.hidden
                                        now.copy(cards = updated, hidden = nextHidden)
                                    } else {
                                        now.copy(cards = now.cards + newCard)
                                    }
                                }
                            }
                        } else if (editState.editing) {
                            editState.addCustomCard(newCard)
                        } else {
                            cardStore.edit { now -> now.copy(cards = now.cards + newCard) }
                        }
                    }
                )
            },
            onRemoveCustom = {
                forgetCard(
                    spec = it,
                    layout = cardStore.layout.value,
                    widgets = widgets,
                    sites = siteSource,
                    allReferencedWidgetIds = cardStore.allReferencedWidgetIds(),
                    allReferencedSiteUrls = cardStore.allReferencedSiteUrls()
                )
            },
            modifier = Modifier.fillMaxSize().semantics { traversalIndex = -1f }
        )
    }
}

/** Visual block inside Discover's foldable two-half browsing layout: either one full-pane card or a crisp pair of compact/shaped tiles. */
private sealed interface DiscoverBrowsingBlock {
    val estimatedWeight: Int
    data class Single(val spec: CardSpec, override val estimatedWeight: Int) : DiscoverBrowsingBlock
    data class Pair(val first: CardSpec, val second: CardSpec?, override val estimatedWeight: Int) : DiscoverBrowsingBlock
}

private fun estimatedCardHeightWeight(spec: CardSpec): Int = when (spec.kind) {
    CardKind.WEATHER_DIAL, CardKind.DAY_ARC_DIAL, CardKind.FOCUS_DIAL -> 340
    CardKind.WEATHER, CardKind.REST_OF_DAY, CardKind.CATCH_UP -> 220
    CardKind.CONTROLS -> 160
    CardKind.UP_NEXT, CardKind.NOW_PLAYING, CardKind.PHONE, CardKind.WORD, CardKind.TOMORROW -> 170
    else -> if (spec.mode == CardMode.SHAPED) 195 else 150
}

private fun buildFoldableBrowsingColumns(
    cards: List<CardSpec>,
    canPairAsHalfTile: (CardSpec) -> Boolean
): Pair<List<DiscoverBrowsingBlock>, List<DiscoverBrowsingBlock>> {
    val blocks = ArrayList<DiscoverBrowsingBlock>(cards.size)
    var i = 0
    while (i < cards.size) {
        val cur = cards[i]
        val isCompactTile = canPairAsHalfTile(cur)
        if (isCompactTile) {
            val next = cards.getOrNull(i + 1)
            val nextCompact = next != null && canPairAsHalfTile(next)
            if (nextCompact) {
                blocks += DiscoverBrowsingBlock.Pair(cur, next, 195)
                i += 2
            } else {
                blocks += DiscoverBrowsingBlock.Pair(cur, null, 195)
                i += 1
            }
        } else {
            blocks += DiscoverBrowsingBlock.Single(cur, estimatedCardHeightWeight(cur))
            i += 1
        }
    }
    val left = ArrayList<DiscoverBrowsingBlock>()
    val right = ArrayList<DiscoverBrowsingBlock>()
    var leftWeight = 0
    var rightWeight = 0
    for (block in blocks) {
        if (leftWeight <= rightWeight) {
            left += block
            leftWeight += block.estimatedWeight
        } else {
            right += block
            rightWeight += block.estimatedWeight
        }
    }
    return left to right
}

/**
 * Browsing long-press detector for unfolded Discover cards: mirrors [DiscoverGrid]'s long-press-to-edit trigger
 * while letting taps, scrolling, dial rotation, and suppressed controls (e.g. Quick Controls) pass through untouched.
 */
private fun Modifier.foldableBrowsingLongPressEdit(
    cardId: String,
    editState: DiscoverEditState,
    suppressor: com.pixel.intelligentsearch.feature.search.today.cards.grid.CardLongPressSuppressor
): Modifier = pointerInput(editState, cardId, suppressor) {
    val slop = viewConfiguration.touchSlop
    val holdMs = viewConfiguration.longPressTimeoutMillis
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        if (editState.editing) return@awaitEachGesture
        val start = down.position
        val timedOut = withTimeoutOrNull(holdMs) {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull true
                if (!change.pressed || event.changes.count { it.pressed } > 1) return@withTimeoutOrNull true
                if ((change.position - start).getDistance() > slop) return@withTimeoutOrNull true
            }
        }
        if (timedOut == null && !editState.editing && !suppressor.suppressed) {
            currentEvent.changes.forEach { it.consume() }
            editState.enter(cardId)
        }
    }
}

/**
 * Hinge-aware two-half browsing layout for unfolded foldables & wide screens.
 * Keeps every card, dial, Quick Controls row, and shaped tile pair on its own side of the fold crease
 * at authentic flagship proportions while preserving every tap, dial gesture, long-press edit trigger,
 * custom natural/widget dimensions, and private reveal.
 */
@Composable
private fun DiscoverFoldableTwoPaneBody(
    split: com.pixel.intelligentsearch.core.ui.VerticalPaneSplit,
    cards: List<CardSpec>,
    turns: Map<String, Int>,
    parts: PartsInTurn,
    immediateEntrance: Boolean,
    state: TodayPageState,
    editState: DiscoverEditState,
    idleTime: LoopReader,
    onSearch: (String) -> Unit,
    onReveal: (CardSpec) -> Unit,
    onRemove: (CardSpec) -> Unit,
    onSetupWidget: (Int) -> Unit,
    onRetryWeather: () -> Unit,
    onAskLocation: () -> Unit
) {
    val widgetLeastVersion = editState.widgetLeastVersion
    val minPaneWidthDp = minOf(split.leftWidth, split.rightWidth)
    val maxHalfTileDp = ((minPaneWidthDp - 10.dp) / 2f).coerceIn(136.dp, 212.dp)
    val (leftBlocks, rightBlocks) = remember(cards, widgetLeastVersion, maxHalfTileDp) {
        buildFoldableBrowsingColumns(cards) { spec ->
            if (spec.mode == CardMode.SHAPED) return@buildFoldableBrowsingColumns true
            if (spec.frame.width > 0.52f) return@buildFoldableBrowsingColumns false
            if (spec.mode == CardMode.BOX) {
                val minFrac = editState.runtimeMinWidthFraction(spec)
                if (minFrac > 0.52f) return@buildFoldableBrowsingColumns false
                // Promote widgets whose Edit-canvas minimum width exceeds our half-tile width.
                if (minFrac * 520f > maxHalfTileDp.value) return@buildFoldableBrowsingColumns false
            }
            true
        }
    }
    val cardLongPressSuppressor = remember(editState) {
        com.pixel.intelligentsearch.feature.search.today.cards.grid.CardLongPressSuppressor()
    }

    @Composable
    fun RenderBlock(block: DiscoverBrowsingBlock, paneWidth: androidx.compose.ui.unit.Dp) {
        when (block) {
            is DiscoverBrowsingBlock.Single -> {
                val spec = block.spec
                androidx.compose.runtime.key(spec.id) {
                    val baseMod = when (spec.mode) {
                        CardMode.BOX -> {
                            val minH = editState.runtimeMinHeightDp(spec)
                            val savedH = spec.frame.height.takeIf { it > 0f } ?: 170f
                            Modifier.fillMaxWidth().height(maxOf(savedH, minH).dp)
                        }
                        CardMode.NATURAL -> {
                            if (spec.frame.height > 0f) Modifier.fillMaxWidth().height(spec.frame.height.dp)
                            else Modifier.fillMaxWidth()
                        }
                        CardMode.SHAPED -> Modifier.fillMaxWidth()
                    }
                    val slotMod = baseMod.foldableBrowsingLongPressEdit(spec.id, editState, cardLongPressSuppressor)
                    Enter(turns[spec.id] ?: 1, parts, immediate = immediateEntrance) {
                        TodayCardSlot(
                            spec = spec,
                            state = state,
                            editState = editState,
                            idleTime = idleTime,
                            onSearch = onSearch,
                            onReveal = onReveal,
                            onRemove = onRemove,
                            onSetupWidget = onSetupWidget,
                            onRetryWeather = onRetryWeather,
                            onAskLocation = onAskLocation,
                            modifier = slotMod
                        )
                    }
                }
            }
            is DiscoverBrowsingBlock.Pair -> {
                val tileWidth = ((paneWidth - 10.dp) / 2f).coerceIn(136.dp, 212.dp)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = if (paneWidth > 440.dp) {
                        Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)
                    } else {
                        Arrangement.spacedBy(10.dp)
                    }
                ) {
                    @Composable
                    fun RenderHalfTile(spec: CardSpec) {
                        androidx.compose.runtime.key(spec.id) {
                            val useCompact = spec.mode == CardMode.SHAPED ||
                                com.pixel.intelligentsearch.feature.search.today.cards.grid.shouldUseCompactForm(spec, tileWidth.value)
                            val baseMod = when {
                                useCompact -> Modifier.size(tileWidth)
                                spec.mode == CardMode.BOX -> {
                                    val minH = editState.runtimeMinHeightDp(spec)
                                    val savedH = spec.frame.height.takeIf { it > 0f } ?: 170f
                                    Modifier.width(tileWidth).height(maxOf(savedH, minH).dp)
                                }
                                spec.mode == CardMode.NATURAL && spec.frame.height > 0f ->
                                    Modifier.width(tileWidth).height(spec.frame.height.dp)
                                else -> Modifier.width(tileWidth)
                            }
                            val mod = baseMod.foldableBrowsingLongPressEdit(spec.id, editState, cardLongPressSuppressor)
                            Enter(turns[spec.id] ?: 1, parts, immediate = immediateEntrance) {
                                if (useCompact && spec.mode != CardMode.SHAPED) {
                                    TodayShapedSlot(
                                        spec = spec,
                                        state = state,
                                        editState = editState,
                                        idleTime = idleTime,
                                        onSearch = onSearch,
                                        onReveal = onReveal,
                                        onRemove = onRemove,
                                        onSetupWidget = onSetupWidget,
                                        forceCompact = true,
                                        modifier = mod
                                    )
                                } else {
                                    TodayCardSlot(
                                        spec = spec,
                                        state = state,
                                        editState = editState,
                                        idleTime = idleTime,
                                        onSearch = onSearch,
                                        onReveal = onReveal,
                                        onRemove = onRemove,
                                        onSetupWidget = onSetupWidget,
                                        onRetryWeather = onRetryWeather,
                                        onAskLocation = onAskLocation,
                                        modifier = mod
                                    )
                                }
                            }
                        }
                    }
                    RenderHalfTile(block.first)
                    if (block.second != null) {
                        RenderHalfTile(block.second)
                    } else {
                        Spacer(Modifier.width(tileWidth))
                    }
                }
            }
        }
    }

    CompositionLocalProvider(
        com.pixel.intelligentsearch.feature.search.today.cards.grid.LocalCardLongPressSuppressor provides cardLongPressSuppressor
    ) {
        com.pixel.intelligentsearch.core.ui.FoldableTwoPaneRow(
            split = split,
            left = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    for (block in leftBlocks) RenderBlock(block, split.leftWidth)
                }
            },
            right = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    for (block in rightBlocks) RenderBlock(block, split.rightWidth)
                }
            }
        )
    }
}

/** Loads app-card icons off-main inside its own scope so widget updates never recompose [TodayPage]. */
@Composable
private fun AppIconsObserver(state: TodayPageState, context: Context) {
    val packages by remember(state) {
        derivedStateOf {
            val hidden = state.hiddenApps
            state.appsState.value.values.map { it.packageName }.filterNot { it in hidden }.toSet()
        }
    }
    LaunchedEffect(packages, context) {
        state.appIcons = if (packages.isEmpty()) {
            emptyMap()
        } else {
            withContext(Dispatchers.IO) {
                coroutineScope {
                    packages.map { pkg -> pkg to async { appCardIcon(context, pkg) } }
                        .associate { (pkg, deferred) -> pkg to deferred.await() }
                }
            }
        }
    }
}

/**
 * Isolated bottom scroll-clearance spacer so dynamic Edit Mode dock height changes (such as expanding the inline
 * shape tray or hiding the dock during a drag) never recompose [TodayPage] or re-measure [DiscoverGrid], and never
 * snap the bottom scroll bound mid-drag. Subtracts the parent Column's 10 dp item spacing so total clearance matches
 * browsing (100 dp) and editing layouts identically.
 */
@Composable
private fun EditBottomClearanceSpacer(editState: DiscoverEditState, animate: Boolean) {
    val density = LocalDensity.current
    val editing = editState.editing
    val clearancePx = if (editState.dockHeightPx > 0f) editState.dockHeightPx else editState.restingDockHeightPx
    val targetHeight = when {
        !editing -> 90.dp
        clearancePx > 0f -> (with(density) { clearancePx.toDp() } + 14.dp).coerceAtLeast(0.dp)
        editState.selectedId != null -> 250.dp
        else -> 114.dp
    }
    val spacerHeight by animateDpAsState(
        targetValue = targetHeight,
        animationSpec = if (animate && !editing) tween(220) else snap(),
        label = "edit bottom clearance"
    )
    Spacer(Modifier.height(spacerHeight))
}

/** Isolates greeting state reads (weather, sunset, birthdays) from notifications and media ticks. */
@Composable
private fun GreetingHost(state: TodayPageState, warm: Color) {
    Greeting(
        now = state.readNow,
        weather = state.weather,
        sunset = state.sunset,
        birthdays = state.birthdaysToday,
        warm = warm,
        active = state.active
    )
}

/** Isolates the permission-prompt [AccessCard] from unrelated per-card updates. */
@Composable
private fun AccessCardHost(
    layout: DiscoverLayout,
    state: TodayPageState,
    editing: Boolean,
    parts: PartsInTurn,
    immediateEntrance: Boolean
) {
    if (editing) return
    val asks by remember(layout, state) {
        derivedStateOf {
            layout.cards
                .filter { it.kind.builtIn && state.baseShown(it) && !state.hasContent(it) }
                .map { state.partStatus(it.kind) }
                .filter { it.access != null && it.fix != null }
                .distinctBy { it.access }
        }
    }
    if (asks.isNotEmpty()) {
        Enter(1, parts, immediate = immediateEntrance) { AccessCard(asks) }
    }
}

/** Provides a single [rememberIdleTime] clock active only while at least one empty card is visibly rendered. */
@Composable
private fun IdleClockScope(
    layout: DiscoverLayout,
    state: TodayPageState,
    editing: Boolean,
    active: Boolean,
    content: @Composable (LoopReader) -> Unit
) {
    val hasVisibleBrowsingEmptyCards by remember(layout, state, editing) {
        derivedStateOf {
            !editing && layout.cards.any { spec ->
                state.baseShown(spec) &&
                    spec.kind.builtIn &&
                    !state.hasContent(spec) &&
                    !isQuietEmptyCard(spec, false, state.pageStatus(spec.kind))
            }
        }
    }
    // Hold idle-light shaders at their current pleasing frame in Edit Mode (where all quiet cards expand at once)
    // so 120 Hz dragging, resizing, and sheets stay jank-free while browsing idle glow animation remains untouched.
    val idleTime = rememberIdleTime(moving = active && hasVisibleBrowsingEmptyCards)
    content(idleTime)
}

/** Material 3 Expressive empty-page recovery card shown when every Discover card is hidden. */
@Composable
private fun EmptyDiscoverCard(
    onAddCards: () -> Unit,
    onChooseLayout: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(scheme.surfaceContainer.copy(alpha = CARD_ALPHA))
            .padding(horizontal = 20.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(scheme.primaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Icon(EditIcons.SpaceDashboard, contentDescription = null, tint = scheme.onPrimaryContainer, modifier = Modifier.size(24.dp))
        }
        Text(
            "Your Discover page is empty",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = scheme.onSurface
        )
        Text(
            "Add built-in cards, widgets, or websites — or pick a ready-made layout.",
            style = MaterialTheme.typography.bodySmall,
            color = scheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
        FlowRow(
            modifier = Modifier.padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically
        ) {
            Button(onClick = onAddCards) {
                Icon(EditIcons.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Add cards")
            }
            OutlinedButton(onClick = onChooseLayout) {
                Text("Choose layout")
            }
        }
    }
}

/**
 * Compact expandable `"Quiet right now · N cards"` pill replacing a vertical wall of blank idle cards during normal
 * browsing. Expanding shows each quiet card's icon, name, reason, and quick action/customize link.
 */
@Composable
private fun QuietCardsHost(
    layout: DiscoverLayout,
    state: TodayPageState,
    editing: Boolean,
    onEditCard: (CardSpec) -> Unit
) {
    if (editing) return
    val quietCards by remember(layout, state) {
        derivedStateOf {
            layout.cards.filter { spec ->
                state.baseShown(spec) && isQuietEmptyCard(spec, state.hasContent(spec), state.pageStatus(spec.kind))
            }
        }
    }
    if (quietCards.isEmpty()) return
    var expanded by rememberSaveable { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme
    Column(
        Modifier
            .fillMaxWidth()
            .animateContentSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            Modifier
                .heightIn(min = 48.dp)
                .testTag(QUIET_CARDS_PILL_TAG)
                .clip(CircleShape)
                .bouncyClickable(shape = CircleShape) { expanded = !expanded },
            contentAlignment = Alignment.Center
        ) {
            Surface(
                shape = CircleShape,
                color = scheme.surfaceContainerHigh.copy(alpha = 0.92f),
                tonalElevation = 1.dp
            ) {
                Row(
                    Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        quietCardsPillText(quietCards.size),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium,
                        color = scheme.onSurfaceVariant
                    )
                    Icon(
                        if (expanded) Symbols.Filled.ExpandLess else Symbols.Filled.ExpandMore,
                        contentDescription = if (expanded) "Collapse quiet cards" else "Expand quiet cards",
                        tint = scheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
        AnimatedVisibility(visible = expanded) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(CardShape)
                    .background(scheme.surfaceContainer.copy(alpha = CARD_ALPHA))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                for (spec in quietCards) {
                    val status = state.partStatus(spec.kind)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(scheme.surfaceContainerHigh.copy(alpha = 0.7f))
                            .bouncyClickable(shape = RoundedCornerShape(16.dp)) {
                                status.fix?.invoke() ?: onEditCard(spec)
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(scheme.surfaceContainerHighest),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(partIcon(spec.kind), contentDescription = null, tint = scheme.primary, modifier = Modifier.size(18.dp))
                        }
                        Column(Modifier.weight(1f)) {
                            Text(
                                spec.kind.label,
                                style = MaterialTheme.typography.labelLarge,
                                color = scheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                status.note,
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        val action = status.button
                        if (action != null && status.fix != null) {
                            Text(
                                action,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = scheme.primary
                            )
                        } else {
                            Icon(
                                EditIcons.Edit,
                                contentDescription = "Arrange ${spec.kind.label}",
                                tint = scheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Renders one individual card slot, reading ONLY the reactive slice of [state] needed by [spec] so updates in other
 * cards (e.g. a notification or media progress tick) never recompose unrelated cards.
 */
@Composable
private fun TodayCardSlot(
    spec: CardSpec,
    state: TodayPageState,
    editState: DiscoverEditState,
    idleTime: LoopReader,
    onSearch: (String) -> Unit,
    onReveal: (CardSpec) -> Unit,
    onRemove: (CardSpec) -> Unit,
    onSetupWidget: (Int) -> Unit,
    onRetryWeather: () -> Unit,
    onAskLocation: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isRevealed by remember(spec.id, state) { derivedStateOf { spec.id in state.effectiveRevealed } }
    val covered = spec.private && !isRevealed
    val editTitle = if (editState.editing) editState.editTitle(spec) else null
    when (spec.mode) {
        CardMode.NATURAL -> {
            // Tactile dials own their own unified TalkBack semantics (with spoken state + Edit Discover) when loaded;
            // fall back to namedCard when private-covered or idle/retrying so TalkBack always has exactly 1 node.
            val needsSlotName = when (spec.kind) {
                CardKind.WEATHER_DIAL -> covered || state.weather == null
                CardKind.DAY_ARC_DIAL -> covered || !state.hasContent(spec)
                CardKind.FOCUS_DIAL -> covered
                else -> spec.private
            }
            val own = if (needsSlotName) modifier.namedCard(spec, state, editState, covered) else modifier
            CoveredCard(
                covered = covered,
                shape = CardShape,
                modifier = if (covered) own.bouncyClickable(shape = CardShape) { onReveal(spec) } else own,
                editTitle = editTitle
            ) {
                NaturalCardBody(
                    spec = spec,
                    state = state,
                    idleTime = idleTime,
                    onSearch = onSearch,
                    onRetryWeather = onRetryWeather,
                    onAskLocation = onAskLocation,
                    editing = editState.editing || covered,
                    covered = covered,
                    onEditDiscover = { editState.enter(spec.id) }
                )
            }
        }
        CardMode.SHAPED -> {
            TodayShapedSlot(
                spec = spec,
                state = state,
                editState = editState,
                idleTime = idleTime,
                onSearch = onSearch,
                onReveal = onReveal,
                onRemove = onRemove,
                onSetupWidget = onSetupWidget,
                forceCompact = false,
                modifier = modifier
            )
        }
        CardMode.BOX -> if (spec.kind == CardKind.APP) {
            LiveWidget(
                widgetId = spec.widgetId,
                modifier = (if (spec.private) modifier.namedCard(spec, state, editState, covered) else modifier).let { own ->
                    if (covered) own.bouncyClickable { onReveal(spec) } else own
                },
                private = spec.private,
                revealed = isRevealed,
                active = state.active,
                editTitle = editTitle,
                hiddenApps = state.hiddenApps,
                onGone = { _ ->
                    val gone = state.appsState.value[spec.widgetId]?.copy(state = AppCardState.REMOVED)
                        ?: AppCardData(spec.widgetId, "", "App", "", 0xFF8A8A8A.toInt(), AppCardState.REMOVED, null, 0L)
                    val content = ShapedContent.App(gone, null)
                    AppCardBox(
                        gone,
                        null,
                        modifier = modifier.cardTapAction(spec, content, state, editState, covered, onSearch, onReveal, onRemove, onSetupWidget, name = true),
                        private = spec.private,
                        revealed = isRevealed,
                        editTitle = editTitle
                    )
                }
            )
        } else {
            val context = LocalContext.current
            when (val content = state.shapedContent(context, spec)) {
                is ShapedContent.App -> AppCardBox(
                    content.data,
                    content.icon,
                    modifier = modifier.cardTapAction(spec, content, state, editState, covered, onSearch, onReveal, onRemove, onSetupWidget),
                    private = spec.private,
                    revealed = isRevealed,
                    editTitle = editTitle
                )
                is ShapedContent.Site -> SiteCardBox(
                    content.data,
                    modifier = modifier.cardTapAction(spec, content, state, editState, covered, onSearch, onReveal, onRemove, onSetupWidget),
                    private = spec.private,
                    revealed = isRevealed,
                    editTitle = editTitle
                )
                else -> Box(modifier, propagateMinConstraints = true) {
                    NaturalCardBody(spec, state, idleTime, onSearch, onRetryWeather, onAskLocation, editing = editState.editing || covered)
                }
            }
        }
    }
}

/** Isolated shaped card slot used both for [CardMode.SHAPED] and narrowed [CardMode.NATURAL] compact transitions. */
@Composable
private fun TodayShapedSlot(
    spec: CardSpec,
    state: TodayPageState,
    editState: DiscoverEditState,
    idleTime: LoopReader,
    onSearch: (String) -> Unit,
    onReveal: (CardSpec) -> Unit,
    onRemove: (CardSpec) -> Unit,
    onSetupWidget: (Int) -> Unit,
    forceCompact: Boolean,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val clock = LocalGlanceClock.current
    val isRevealed by remember(spec.id, state) { derivedStateOf { spec.id in state.effectiveRevealed } }
    val covered = spec.private && !isRevealed
    val editTitle = if (editState.editing) editState.editTitle(spec) else null
    if (spec.kind == CardKind.WEATHER_DIAL && state.weather != null) {
        val outlineShape = remember(spec.shape) { CardOutlineShape(spec.shape) }
        val dialMod = if (covered) modifier.namedCard(spec, state, editState, covered) else modifier
        CoveredBox(
            covered = covered,
            shape = outlineShape,
            modifier = if (covered) dialMod.bouncyClickable { onReveal(spec) } else dialMod,
            editTitle = editTitle
        ) {
            WeatherDialShapedContent(
                report = state.weather!!,
                outlineShape = outlineShape,
                editing = editState.editing || covered,
                onOpenWeather = { openWeather(context) },
                onEditDiscover = { editState.enter(spec.id) },
                modifier = Modifier.fillMaxSize()
            )
        }
        return
    }
    if (spec.kind == CardKind.DAY_ARC_DIAL && state.hasContent(spec)) {
        val outlineShape = remember(spec.shape) { CardOutlineShape(spec.shape) }
        val dialMod = if (covered) modifier.namedCard(spec, state, editState, covered) else modifier
        CoveredBox(
            covered = covered,
            shape = outlineShape,
            modifier = if (covered) dialMod.bouncyClickable { onReveal(spec) } else dialMod,
            editTitle = editTitle
        ) {
            DayArcDialShapedContent(
                events = state.dayArcEvents,
                weather = state.weather,
                sunsetMs = state.sunset,
                nowMs = state.readNow(),
                outlineShape = outlineShape,
                editing = editState.editing || covered,
                onEditDiscover = { editState.enter(spec.id) },
                modifier = Modifier.fillMaxSize()
            )
        }
        return
    }
    if (spec.kind == CardKind.FOCUS_DIAL) {
        val outlineShape = remember(spec.shape) { CardOutlineShape(spec.shape) }
        val dialMod = if (covered) modifier.namedCard(spec, state, editState, covered) else modifier
        CoveredBox(
            covered = covered,
            shape = outlineShape,
            modifier = if (covered) dialMod.bouncyClickable { onReveal(spec) } else dialMod,
            editTitle = editTitle
        ) {
            FocusDialShapedContent(
                outlineShape = outlineShape,
                editing = editState.editing || covered,
                onEditDiscover = { editState.enter(spec.id) },
                modifier = Modifier.fillMaxSize()
            )
        }
        return
    }
    if (spec.kind == CardKind.NOW_PLAYING && state.media != null && !covered && !editState.editing) {
        val media = state.media!!
        val view = androidx.compose.ui.platform.LocalView.current
        val overlayLock = LocalOverlayGestureLock.current
        val mediaLifecycle = LocalLifecycleOwner.current
        var scrubbing by remember(media.title, media.artist) { mutableStateOf(false) }
        var scrubFraction by remember(media.title, media.artist) { mutableFloatStateOf(0f) }
        var lastScrubDetent by remember(media.title, media.artist) { mutableIntStateOf(-1) }
        var pendingSeekFraction by remember(media.title, media.artist) { mutableFloatStateOf(0f) }
        var pendingSeekUntilElapsed by remember(media.title, media.artist) { mutableLongStateOf(0L) }
        var playbackTick by remember(media.title, media.artist) { mutableIntStateOf(0) }

        LaunchedEffect(mediaLifecycle, media.isPlaying, media.progress, scrubbing, state.active) {
            if (!media.isPlaying || media.progress == null || scrubbing || !state.active) return@LaunchedEffect
            mediaLifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) {
                    delay(1_000L)
                    playbackTick++
                }
            }
        }
        LaunchedEffect(pendingSeekUntilElapsed) {
            if (pendingSeekUntilElapsed <= 0L) return@LaunchedEffect
            val waitMs = (pendingSeekUntilElapsed - clock.elapsed()).coerceAtLeast(0L)
            if (waitMs > 0L) delay(waitMs)
            pendingSeekUntilElapsed = 0L
        }

        @Suppress("UNUSED_EXPRESSION")
        playbackTick
        val nowElapsed = clock.elapsed()
        val optimisticOverride = when {
            scrubbing -> scrubFraction
            nowElapsed < pendingSeekUntilElapsed -> pendingSeekFraction
            else -> null
        }
        val mediaContent = shapedMedia(
            media = media,
            elapsedMs = nowElapsed,
            scrubFractionOverride = optimisticOverride,
            scrubbing = scrubbing
        )

        fun livePositionNowMs(): Long {
            val prog = media.progress ?: return 0L
            val t = clock.elapsed()
            if (t < pendingSeekUntilElapsed) {
                return (pendingSeekFraction * prog.durationMs).toLong().coerceIn(0L, prog.durationMs)
            }
            return com.pixel.intelligentsearch.core.system.MediaSessionAccess.livePositionMs(prog, t)
        }

        val canScrub = media.progress?.canSeek == true && mediaContent.durationMs > 0L && mediaContent.progress != null
        val rimMod = if (canScrub) {
            val baseLabel = cardLabel(spec.copy(private = false), state.appsState.value, state.sitesState.value)
            modifier
                .materialDialRotaryGesture(
                    enabled = true,
                    overlayLock = overlayLock,
                    canDrag = true,
                    requireOuterRingForDrag = true,
                    onTurnStart = {
                        val dur = media.progress.durationMs.coerceAtLeast(1L)
                        scrubbing = true
                        scrubFraction = (livePositionNowMs().toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                        lastScrubDetent = (scrubFraction * 20f).toInt()
                    },
                    onTurnDelta = { deltaRad ->
                        if (!scrubbing) return@materialDialRotaryGesture
                        scrubFraction = (scrubFraction + deltaRad / DIAL_TAU).coerceIn(0f, 1f)
                        val det = (scrubFraction * 20f).toInt()
                        if (det != lastScrubDetent) {
                            lastScrubDetent = det
                            com.pixel.intelligentsearch.core.haptics.PixelHapticEngine.get(context).performFanPass(view)
                        }
                    },
                    onTurnEnd = {
                        if (!scrubbing) return@materialDialRotaryGesture
                        val dur = media.progress.durationMs.coerceAtLeast(0L)
                        val targetFrac = scrubFraction.coerceIn(0f, 1f)
                        val targetMs = (targetFrac * dur).toLong().coerceIn(0L, dur)
                        scrubbing = false
                        pendingSeekFraction = targetFrac
                        pendingSeekUntilElapsed = clock.elapsed() + 650L
                        media.controls.seekTo(targetMs)
                    },
                    onCenterTap = {
                        if (media.isPlaying) media.controls.pause() else media.controls.play()
                        com.pixel.intelligentsearch.core.haptics.PixelHapticEngine.get(context).performFanLand(view)
                    },
                    onOuterTap = {
                        media.controls.open(context)
                    }
                )
                .semantics {
                    contentDescription = listOfNotNull(baseLabel, shapedSpoken(mediaContent)).joinToString(", ")
                    customActions = listOf(
                        CustomAccessibilityAction(if (media.isPlaying) "Pause" else "Play") {
                            if (media.isPlaying) media.controls.pause() else media.controls.play()
                            true
                        },
                        CustomAccessibilityAction("Seek forward 15 seconds") {
                            val dur = media.progress.durationMs.coerceAtLeast(1L)
                            val nextMs = (livePositionNowMs() + 15_000L).coerceAtMost(dur)
                            pendingSeekFraction = (nextMs.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                            pendingSeekUntilElapsed = clock.elapsed() + 650L
                            media.controls.seekTo(nextMs)
                            true
                        },
                        CustomAccessibilityAction("Seek back 15 seconds") {
                            val dur = media.progress.durationMs.coerceAtLeast(1L)
                            val nextMs = (livePositionNowMs() - 15_000L).coerceAtLeast(0L)
                            pendingSeekFraction = (nextMs.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                            pendingSeekUntilElapsed = clock.elapsed() + 650L
                            media.controls.seekTo(nextMs)
                            true
                        },
                        CustomAccessibilityAction("Open player") {
                            media.controls.open(context)
                            true
                        },
                        CustomAccessibilityAction("Edit Discover") {
                            editState.enter(spec.id)
                            true
                        }
                    )
                }
        } else {
            modifier.cardTapAction(spec, mediaContent, state, editState, covered, onSearch, onReveal, onRemove, onSetupWidget)
        }
        ShapedCard(
            content = mediaContent,
            shape = spec.shape,
            private = spec.private,
            revealed = isRevealed,
            editTitle = editTitle,
            modifier = rimMod
        )
        return
    }
    // A running timer shows its seconds, so it reads a one-second clock of its own, as the full tile does.
    val timer = if (spec.kind == CardKind.TILES) state.timer?.takeIf { it.kind != GlanceTimer.Kind.TimesUp } else null
    val content = if (timer != null) {
        shapedTimer(timer, rememberGlanceNow(1_000L, enabled = state.active && !covered))
    } else {
        state.shapedContent(context, spec, forceCompact = forceCompact, elapsedMs = clock.elapsed())
    }
    if (content != null) {
        ShapedCard(
            content = content,
            shape = spec.shape,
            private = spec.private,
            revealed = isRevealed,
            editTitle = editTitle,
            modifier = modifier.cardTapAction(spec, content, state, editState, covered, onSearch, onReveal, onRemove, onSetupWidget)
        )
    } else if (spec.kind.builtIn) {
        val status = state.pageStatus(spec.kind)
        val fix = status.fix?.takeIf { status.button != null }
        val said = modifier
            .namedCard(spec, state, editState, covered)
            .let { if (covered) it else it.semantics { stateDescription = status.note } }
        val outlineShape = remember(spec.shape) { CardOutlineShape(spec.shape) }
        CoveredBox(
            covered = covered,
            shape = outlineShape,
            modifier = when {
                covered -> said.bouncyClickable { onReveal(spec) }
                fix != null -> said.bouncyClickable(onClickLabel = status.button) { fix() }
                else -> said
            },
            editTitle = editTitle
        ) {
            IdleShapedCard(
                shape = spec.shape,
                kind = spec.kind,
                time = idleTime,
                action = if (fix != null) status.button else null,
                modifier = Modifier.fillMaxSize(),
                editTitle = editTitle
            )
        }
    }
}

/** Natural built-in card body, reading ONLY the slice of [state] relevant to [spec.kind]. */
@Composable
private fun NaturalCardBody(
    spec: CardSpec,
    state: TodayPageState,
    idleTime: LoopReader,
    onSearch: (String) -> Unit,
    onRetryWeather: () -> Unit,
    onAskLocation: () -> Unit,
    editing: Boolean = false,
    covered: Boolean = false,
    onEditDiscover: (() -> Unit)? = null
) {
    val kind = spec.kind
    if ((kind == CardKind.WEATHER || kind == CardKind.WEATHER_DIAL) && state.weatherFailed && state.weather == null) {
        WeatherRetryCard(onRetry = onRetryWeather)
        return
    }
    if (kind.builtIn && !state.hasContent(spec)) {
        IdleCard(kind, state.pageStatus(kind), idleTime)
        return
    }
    when (kind) {
        CardKind.UP_NEXT -> {
            val nextEvent = state.upNext ?: return
            val trip by produceState<TodayTrip?>(
                null,
                nextEvent.eventId, nextEvent.beginMillis, nextEvent.location,
                state.leaveByOn, state.leaveByBlocked, state.active, state.locationOk, state.homePlace, state.web, state.webSuggestions, state.engine
            ) {
                if (!state.active) return@produceState
                value = if (state.leaveByOn && !state.leaveByBlocked) state.sources.trip(nextEvent) else null
            }
            val askLocation = if (state.leaveByOn && !state.locationOk && !state.leaveByBlocked) onAskLocation else null
            UpNextCard(nextEvent, state.readNow, trip, askLocation)
        }
        CardKind.REST_OF_DAY -> RestOfDay(state.laterToday, state.readNow, state.sunset)
        CardKind.DAY_ARC_DIAL -> DayArcDialCard(
            events = state.dayArcEvents,
            weather = state.weather,
            sunsetMs = state.sunset,
            nowMs = state.readNow(),
            editing = editing,
            onEditDiscover = onEditDiscover
        )
        CardKind.WEATHER -> state.weather?.let { WeatherAhead(it) }
        CardKind.WEATHER_DIAL -> {
            val context = LocalContext.current
            state.weather?.let {
                WeatherDialCard(
                    report = it,
                    editing = editing,
                    onOpenWeather = { openWeather(context) },
                    onEditDiscover = onEditDiscover
                )
            }
        }
        CardKind.FOCUS_DIAL -> FocusDialCard(
            editing = editing,
            onEditDiscover = onEditDiscover
        )
        CardKind.TILES -> TimerAlarmTiles(state.timer, state.alarm?.let { GlanceItem.Alarm(it) }, state.delivery, state.readNow)
        CardKind.NOW_PLAYING -> state.media?.let { NowPlaying(it, isPaused = !state.active || covered) }
        CardKind.CATCH_UP -> LiveCatchUpCard(state.catchUp, state.readNow)
        CardKind.CONTROLS -> QuickControls(state.sources.controls, active = state.active)
        CardKind.PHONE -> PhoneToday(
            sources = state.sources,
            active = state.active,
            refreshToken = state.refreshToken,
            preloadedBattery = state.batteryState.value,
            usePreloadedBattery = true
        )
        CardKind.LEFT_OFF -> LeftOff(state.recentSearches.take(6), onSearch)
        CardKind.WORD -> WordOfTheDay(state.word, onSearch, onNextWord = { state.wordOffset++ })
        CardKind.YEAR -> state.countdown?.let { CountdownCard(it) }
        CardKind.TOMORROW -> Tomorrow(state.today.plusDays(1), state.alarmTomorrow?.triggerAt, state.tomorrowWeather, state.tomorrowEvent)
        CardKind.APP, CardKind.SITE -> Unit
    }
}

private fun Modifier.namedCard(
    spec: CardSpec,
    state: TodayPageState,
    editState: DiscoverEditState,
    covered: Boolean,
    content: ShapedContent? = null,
    is24Hour: Boolean = false
): Modifier = semantics {
    val name = cardLabel(if (covered) spec else spec.copy(private = false), state.appsState.value, state.sitesState.value)
    contentDescription = if (covered || content == null) name else listOfNotNull(
        name,
        shapedSpoken(content, nowMs = state.readNow(), is24Hour = is24Hour)
    ).joinToString(", ")
    customActions = listOf(
        CustomAccessibilityAction("Edit Discover") {
            editState.enter(spec.id)
            true
        }
    )
}

@Composable
private fun Modifier.cardTapAction(
    spec: CardSpec,
    content: ShapedContent,
    state: TodayPageState,
    editState: DiscoverEditState,
    covered: Boolean,
    onSearch: (String) -> Unit,
    onReveal: (CardSpec) -> Unit,
    onRemove: (CardSpec) -> Unit,
    onSetupWidget: (Int) -> Unit,
    name: Boolean = true
): Modifier {
    val context = LocalContext.current
    val is24Hour = rememberIs24HourFormat()
    val said = if (name) namedCard(spec, state, editState, covered, content, is24Hour) else this
    val appState = (content as? ShapedContent.App)?.data?.state
    if (!covered && !opensSomething(content) && appState != AppCardState.REMOVED && appState != AppCardState.SETUP) return said
    val tapLabel = if (!covered && appState == AppCardState.REMOVED) "Remove card" else null
    return said.bouncyClickable(onClickLabel = tapLabel) {
        when {
            covered -> onReveal(spec)
            content is ShapedContent.App && content.data.state == AppCardState.REMOVED -> onRemove(spec)
            content is ShapedContent.App && content.data.state == AppCardState.SETUP -> onSetupWidget(content.data.widgetId)
            else -> openShapedCard(
                context = context,
                content = content,
                media = state.media,
                timer = state.timer,
                alarm = state.alarm,
                upNext = state.upNext,
                onCatchUp = { state.catchUp.firstOrNull()?.let { openPendingOrApp(context, it.contentIntent, it.packageName, userHandle = it.userHandle) } },
                onSearch = onSearch
            )
        }
    }
}

/**
 * The time now as a [State], updated every [periodMs] while [enabled] and started so callers can defer reads
 * into [derivedStateOf] checks and narrow leaf composables instead of recomposing the whole page.
 */
@Composable
private fun rememberTodayNowState(periodMs: Long, enabled: Boolean): State<Long> {
    val clock = LocalGlanceClock.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    return produceState(clock.now(), clock, periodMs, enabled, lifecycle) {
        value = clock.now()
        if (!clock.ticks) return@produceState
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            value = clock.now()
            if (!enabled) return@repeatOnLifecycle
            while (true) {
                delay((periodMs - clock.now() % periodMs).coerceAtLeast(1L))
                value = clock.now()
            }
        }
    }
}

/** Isolates 30-second relative-time updates to the Catch Up card alone. */
@Composable
private fun LiveCatchUpCard(entries: List<IndexedNotification>, now: () -> Long) {
    CatchUp(entries, now())
}

/** Returns notification state as a [State] so [TodayPage] itself doesn't subscribe to notification ticks. */
@Composable
private fun rememberNotificationsState(sources: TodaySources, active: Boolean, enabled: Boolean): State<List<IndexedNotification>> {
    val flow = remember(sources, active && enabled) {
        if (active && enabled) sources.notifications() else emptyFlow()
    }
    val collected = flow.collectAsStateWithLifecycle(initialValue = emptyList())
    return remember(collected, enabled) {
        derivedStateOf { if (enabled) collected.value else emptyList() }
    }
}

/** Returns At a Glance snapshot as a [State] so [TodayPage] itself doesn't subscribe to media/timer/event ticks. */
@Composable
private fun rememberTodaySnapshotState(hiddenApps: Set<String>, active: Boolean, refreshToken: Int): State<GlanceSnapshot> {
    val context = LocalContext.current
    val upNext by rememberSetting(SettingsManager.TODAY_UP_NEXT)
    val contacts by rememberSetting(SettingsManager.SEARCH_CONTACTS)
    val notifications = rememberNotificationAccessGranted()
    val calendarAccess = rememberCalendarAllowed()
    val toggles = remember(upNext, contacts, notifications, calendarAccess) {
        GlanceToggles(
            enabled = true, alarm = true, timers = true, media = true, calendar = upNext, birthdays = true,
            notifications = notifications, contacts = contacts, calendarAccess = calendarAccess
        )
    }
    val source = LocalGlanceSource.current ?: remember(context) {
        AndroidGlanceSource(context.applicationContext, context.appEntryPoint.notificationIndex())
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    return produceState(GlanceSnapshot.EMPTY, source, toggles, hiddenApps, lifecycle, active, refreshToken) {
        if (!active) return@produceState
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            source.snapshots(toggles, hiddenApps).collect { value = it }
        }
    }
}

/**
 * Which of the page's parts have been built so far: above-the-fold parts compose together in a single initial batch
 * ([FIRST_WAVE]) so Discover never triggers a 14-frame full-page relayout cascade, and any remaining below-the-fold
 * parts compose together in one second wave on the next frame. With animations off or immediate `-1` overlay mode,
 * [all] parts are built immediately.
 */
@Stable
internal class PartsInTurn(all: Boolean) {
    var built by mutableIntStateOf(if (all) Int.MAX_VALUE else FIRST_WAVE)
        private set

    /** Number of deferred composition waves executed by [composeInTurn] (0 when [all] is true, 1 when batched). */
    internal var wavesRun: Int = 0
        private set

    fun revealAll() {
        built = Int.MAX_VALUE
    }

    suspend fun composeInTurn() {
        if (built == Int.MAX_VALUE) return
        withFrameNanos { }
        wavesRun++
        built = Int.MAX_VALUE
    }

    internal companion object {
        /** Above-the-fold batch composed together on frame 0 (greeting + access card + initial visible cards). */
        const val FIRST_WAVE = 6
    }
}

/**
 * Each part springs up into place as it comes into view (at once with animations off or in [immediate] `-1` overlay
 * entrance mode so the user never slides in a blank page).
 */
@Composable
private fun Enter(index: Int, parts: PartsInTurn, immediate: Boolean = false, content: @Composable () -> Unit) {
    val animate by rememberAnimationsEnabled()
    val instant = !animate || immediate
    val shown = remember { Animatable(if (instant) 1f else 0f) }
    var seenAt by remember { mutableLongStateOf(0L) }
    val opened = remember { System.currentTimeMillis() }
    val built by remember(index, parts) { derivedStateOf { index < parts.built } }
    val late = remember(built) { if (built) System.currentTimeMillis() - opened else 0L }
    LaunchedEffect(seenAt, instant) {
        if (instant) {
            shown.snapTo(1f)
            return@LaunchedEffect
        }
        if (shown.value >= 1f || seenAt == 0L) return@LaunchedEffect
        if (seenAt - opened - late < 400) delay((80L + index * 70L - late).coerceAtLeast(0L))
        shown.animateTo(1f, arriveSpring())
    }
    if (!built) return
    val liftPx = with(LocalDensity.current) { 26.dp.toPx() }
    Box(
        propagateMinConstraints = true,
        modifier = Modifier
            .onFirstSeen { seenAt = System.currentTimeMillis() }
            .graphicsLayer {
                val p = shown.value
                alpha = (p * 3.3f).coerceIn(0f, 1f)
                translationY = (1f - p) * liftPx
                val s = 0.96f + 0.04f * p
                scaleX = s
                scaleY = s
            }
    ) { content() }
}

/** The page's greeting at [hour] of the day (0 to 23). */
internal fun dayGreeting(hour: Int): String = when (hour) {
    in 5..11 -> "Good morning"
    in 12..17 -> "Good afternoon"
    else -> "Good evening"
}

/** The date, a greeting for the time of day, weather chip (showing both High & Low), sunset, and birthday chips. */
@Composable
private fun Greeting(now: () -> Long, weather: WeatherReport?, sunset: Long?, birthdays: List<GlanceBirthday>, warm: Color, active: Boolean) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val config = LocalConfiguration.current
    val locale = config.locales[0]
    val zone = ZoneId.systemDefault()
    val today by remember(now, zone) {
        derivedStateOf { Instant.ofEpochMilli(now()).atZone(zone).toLocalDate() }
    }
    val date = remember(today, locale) {
        today.format(DateTimeFormatter.ofPattern("EEEE, MMMM d", locale)).uppercase(locale)
    }
    val greeting by remember(now, zone) {
        derivedStateOf { dayGreeting(Instant.ofEpochMilli(now()).atZone(zone).hour) }
    }
    val animate by rememberAnimationsEnabled()
    val themeMode = LocalThemeMode.current
    val confetti = LocalConfetti.current
    val topHeaderPad = when {
        themeMode.isFullChristmas -> 32.dp
        themeMode.isFestive -> 26.dp
        else -> 10.dp
    }
    Column(Modifier.padding(start = 4.dp, end = 4.dp, top = topHeaderPad, bottom = 2.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Text(date, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp, color = scheme.onPage)
                SettleText(
                    greeting,
                    style = MaterialTheme.typography.headlineLarge.copy(fontWeight = FontWeight.Normal),
                    color = scheme.onSurface,
                    modifier = Modifier.padding(top = 2.dp, bottom = 10.dp).semantics { heading() }
                )
            }
            if (themeMode.isFestive) {
                FestiveChristmasTree(
                    size = if (themeMode.isFullChristmas) 46.dp else 42.dp,
                    ornate = themeMode.isFullChristmas,
                    isPaused = !active,
                    onTap = { pos -> confetti.burst(pos) },
                    modifier = Modifier.padding(bottom = 12.dp, end = 4.dp)
                )
            }
            GreetingSun(
                now = now,
                zone = zone,
                color = scheme.onSurfaceVariant,
                sunColor = warm,
                rise = animate,
                pulse = animate,
                modifier = Modifier.padding(bottom = 6.dp).size(88.dp)
            )
        }
        if (birthdays.isNotEmpty() || weather != null || sunset != null || themeMode.isFullChristmas) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically
            ) {
                if (themeMode.isFullChristmas) {
                    val countdownLabel = remember(today, locale) {
                        christmasCountdownText(
                            today = today,
                            region = locale.country.uppercase(Locale.ROOT)
                        )
                    }
                    var countdownCenter by remember { mutableStateOf(Offset.Unspecified) }
                    Box(Modifier.onGloballyPositioned { countdownCenter = it.boundsInWindow().center }) {
                        TodayChip(
                            icon = null,
                            leading = { FestiveHollySprig(size = 18.dp) },
                            text = countdownLabel,
                            detail = null,
                            onClick = {
                                // TodayChip already uses bouncyClickable (single haptic click).
                                if (countdownCenter != Offset.Unspecified) confetti.burst(countdownCenter)
                            }
                        )
                    }
                }
                if (weather != null) {
                    TodayChip(
                        icon = weatherIcon(weather.code, weather.isDay),
                        text = "${weather.temperature.roundToInt()}° ${WeatherCodes.describe(weather.code)}",
                        detail = HighLow.drawn(weather.high, weather.low),
                        spokenDetail = HighLow.spoken(weather.high, weather.low),
                        spin = WeatherCodes.kind(weather.code) == WeatherCodes.Kind.CLEAR && weather.isDay,
                        below = {
                            val moon = remember(today, zone) { moonPhase(today, zone) }
                            val color = MaterialTheme.colorScheme.onSurfaceVariant
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                MoonPhaseIcon(moon.age, com.pixel.intelligentsearch.core.occasion.OccasionCalendar.isSouthern(zone), color, Modifier.size(13.dp))
                                Spacer(Modifier.width(5.dp))
                                Text(moon.name, style = MaterialTheme.typography.bodySmall, color = color)
                            }
                        },
                        onClick = { openWeather(context) }
                    )
                }
                if (sunset != null) {
                    val is24 = rememberIs24HourFormat()
                    val time = remember(sunset, config, is24) {
                        android.text.format.DateFormat.getTimeFormat(context).format(Date(sunset))
                    }
                    TodayChip(
                        icon = null,
                        leading = { color -> TodayIcon(hour = 17.6f, color = color, modifier = Modifier.size(18.dp)) },
                        text = "Sunset $time",
                        detail = null,
                        onClick = { openWeather(context) }
                    )
                }
                for (birthday in birthdays) {
                    val first = birthday.name.substringBefore(' ')
                    TodayChip(
                        icon = Symbols.Outlined.Cake,
                        text = birthday.turning?.let { "$first turns $it" } ?: "$first's birthday",
                        detail = "Say hi",
                        onClick = { openGlanceItem(context, GlanceItem.Birthday(birthday)) }
                    )
                }
            }
        }
    }
}

/** Isolates minute-level sun arc updates so [Greeting] only recomposes on greeting or day boundaries. */
@Composable
private fun GreetingSun(
    now: () -> Long,
    zone: ZoneId,
    color: Color,
    sunColor: Color,
    rise: Boolean,
    pulse: Boolean,
    modifier: Modifier = Modifier
) {
    val hour by remember(now, zone) { derivedStateOf { hourOfDay(now(), zone) } }
    TodayIcon(
        hour = hour,
        color = color,
        sunColor = sunColor,
        rise = rise,
        pulse = pulse,
        modifier = modifier
    )
}

/**
 * Opt-in Discover Day Modes switcher (Workday / Evening / Weekend).
 * Rendered strictly in Edit Mode (to turn Day Modes on/off and customize each mode's layout) or
 * while browsing once the user explicitly enables Day Modes (zero pixels in default layouts).
 */
@Composable
private fun DiscoverDayModesBar(
    state: DayModesState,
    editing: Boolean,
    onToggleEnabled: (Boolean) -> Unit,
    onToggleAuto: (Boolean) -> Unit,
    onSelectMode: (DiscoverDayMode) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(scheme.surfaceContainer.copy(alpha = CARD_ALPHA))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (editing) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                DialPillButton(
                    label = if (state.enabled) "Day Modes On" else "Enable Day Modes",
                    icon = Symbols.Outlined.Schedule,
                    emphasized = state.enabled
                ) { onToggleEnabled(!state.enabled) }
                if (state.enabled) {
                    DialPillButton(
                        label = "Auto by Time",
                        toggledOn = state.autoSwitch
                    ) { onToggleAuto(!state.autoSwitch) }
                }
            }
        }
        if (state.enabled) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                for (mode in DiscoverDayMode.entries) {
                    val isSelected = state.activeMode == mode
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .bouncyClickable(
                                shape = RoundedCornerShape(16.dp),
                                role = androidx.compose.ui.semantics.Role.Tab
                            ) { onSelectMode(mode) }
                            .semantics {
                                contentDescription = "${mode.label} layout"
                                selected = isSelected
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 34.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(if (isSelected) scheme.primaryContainer else scheme.surfaceContainerHigh)
                                .padding(horizontal = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = mode.label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (isSelected) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.clearAndSetSemantics {}
                            )
                        }
                    }
                }
            }
        }
    }
}
