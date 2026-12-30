package com.pixel.intelligentsearch.feature.search.today

import android.appwidget.AppWidgetManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.pixel.intelligentsearch.core.answers.AndroidDeviceLocation
import com.pixel.intelligentsearch.core.answers.TemperatureUnit
import com.pixel.intelligentsearch.core.answers.WeatherReport
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.SystemDataProvider
import com.pixel.intelligentsearch.core.data.settings.rememberSetting
import com.pixel.intelligentsearch.core.glance.AndroidGlanceSource
import com.pixel.intelligentsearch.core.glance.GlanceSnapshot
import com.pixel.intelligentsearch.core.glance.GlanceToggles
import com.pixel.intelligentsearch.core.glance.IndexedNotification
import com.pixel.intelligentsearch.core.glance.NotificationAccess
import com.pixel.intelligentsearch.core.security.NetworkPolicy
import com.pixel.intelligentsearch.core.theme.LocalThemeMode
import com.pixel.intelligentsearch.core.ui.FestiveNordicCabinDiorama
import com.pixel.intelligentsearch.core.ui.FestiveSnowfallOverlay
import com.pixel.intelligentsearch.core.ui.FestiveStringLights
import com.pixel.intelligentsearch.core.ui.rememberAnimationsEnabled
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import com.pixel.intelligentsearch.di.appEntryPoint
import com.pixel.intelligentsearch.feature.search.LocalGlanceClock
import com.pixel.intelligentsearch.feature.search.LocalGlanceSource
import com.pixel.intelligentsearch.feature.search.rememberCalendarAllowed
import com.pixel.intelligentsearch.feature.search.rememberNotificationAccessGranted
import com.pixel.intelligentsearch.feature.search.today.cards.AppCardState
import com.pixel.intelligentsearch.feature.search.today.cards.CardForm
import com.pixel.intelligentsearch.feature.search.today.cards.CardKind
import com.pixel.intelligentsearch.feature.search.today.cards.CardMode
import com.pixel.intelligentsearch.feature.search.today.cards.CardSpec
import com.pixel.intelligentsearch.feature.search.today.cards.DayModesState
import com.pixel.intelligentsearch.feature.search.today.cards.DiscoverDayMode
import com.pixel.intelligentsearch.feature.search.today.cards.DiscoverLayout
import com.pixel.intelligentsearch.feature.search.today.cards.grid.CardAccess
import com.pixel.intelligentsearch.feature.search.today.cards.grid.DiscoverEditChrome
import com.pixel.intelligentsearch.feature.search.today.cards.grid.DiscoverEditState
import com.pixel.intelligentsearch.feature.search.today.cards.grid.DiscoverGrid
import com.pixel.intelligentsearch.feature.search.today.cards.grid.EditSheet
import com.pixel.intelligentsearch.feature.search.today.cards.grid.PartStatus
import com.pixel.intelligentsearch.feature.search.today.cards.grid.cardLayoutStore
import com.pixel.intelligentsearch.feature.search.today.cards.grid.rememberDiscoverEditState
import com.pixel.intelligentsearch.feature.search.today.cards.isDefaultArrangement
import com.pixel.intelligentsearch.feature.search.today.cards.leadCard
import com.pixel.intelligentsearch.feature.search.today.cards.shape.ProvideAmbientBudget
import com.pixel.intelligentsearch.feature.search.today.cards.site.siteCards
import com.pixel.intelligentsearch.feature.search.today.cards.widget.androidWidgetCards
import com.pixel.intelligentsearch.feature.search.today.cards.widget.appCardIcon
import com.pixel.intelligentsearch.feature.search.today.cards.widget.rememberWidgetAdder
import com.pixel.intelligentsearch.feature.search.today.cards.widget.rememberWidgetSetup
import com.pixel.intelligentsearch.feature.search.today.cards.widget.widgetCards
import com.pixel.intelligentsearch.feature.search.today.cards.DayPage
import com.pixel.intelligentsearch.feature.search.today.cards.grid.SMALL_CARD_DP
import androidx.compose.ui.platform.LocalWindowInfo
import com.pixel.intelligentsearch.feature.settings.NotificationAccessDialog
import com.pixel.intelligentsearch.feature.settings.bouncyClickable
import com.pixel.intelligentsearch.feature.settings.rememberCalendarRequest
import com.pixel.intelligentsearch.feature.settings.rememberNotificationAccessRequest
import com.pixel.intelligentsearch.feature.settings.rememberPermissionState
import com.pixel.intelligentsearch.feature.settings.rememberTodayLocationRequest
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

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

/** How old the weather may get before opening or resuming the page reads it again. */
internal const val REFRESH_MS = 15 * 60_000L

/** How long after Discover opens its lead card may still change, and how near an event always leads. */
internal const val LEAD_SETTLES_MS = 3_000L
internal const val LEAD_EVENT_MS = 60 * 60_000L

/** The largest text size at which small cards still share a row cleanly. */
private const val SMALL_FONT_MOST = 1.3f

/** The page's look: Up Next on the primary container, other cards on the container colors, round 24 to 28 dp corners. */
internal val CardShape = RoundedCornerShape(24.dp)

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
        fun turnOn(on: () -> Unit) = PartStatus("Turned off", "Tap to turn on", "Turn on", on)
        fun askNotifications(kind: CardKind) = PartStatus(
            "Needs notification access",
            "Tap to allow",
            "Allow notification access",
            access = CardAccess.NOTIFICATIONS,
            fix = {
                notificationsFor = kind.key
                notificationsRequest.request()
            }
        )
        val calendarNeeded = PartStatus(
            "Needs calendar access",
            "Tap to allow",
            "Allow calendar access",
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
                        "Allow location",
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
                CardKind.TILES -> if (!notificationsOk) askNotifications(kind) else PartStatus("Shows with a timer, an alarm within a day, or a package on its way while Catch up is on")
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
                CardKind.APP, CardKind.SITE, CardKind.SEARCH -> PartStatus("Has nothing to show right now")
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
                if (cardStore.layout.value.cards.any { it.kind == CardKind.SEARCH }) {
                    context.appEntryPoint.corpusIndexManager().forceReindexFiles()
                }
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
                                    query = null,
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
                    // Clean up seen-timestamps if a non-edit widget replacement replaced a Saved Search card.
                    val replacedOld = cardLayout.cards.firstOrNull { it.id == replaceCardId }
                    if (replacedOld?.kind == CardKind.SEARCH) {
                        forgetSavedSearch(context, replacedOld.query.orEmpty(), cardStore.allReferencedSavedQueries())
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
    // The bar and Edit button step aside while the page scrolls down, so they never cover what is being read. They are
    // back on the way up, at either end, and where there is nothing to scroll.
    var readingDown by remember { mutableStateOf(false) }
    val talkBack = remember(context) { context.getSystemService(android.view.accessibility.AccessibilityManager::class.java) }
    fun readSpokenActive(): Boolean = talkBack?.getEnabledAccessibilityServiceList(
        android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_SPOKEN
    )?.isNotEmpty() == true
    var touchExploration by remember(talkBack) { mutableStateOf(talkBack?.isTouchExplorationEnabled == true) }
    var spokenActive by remember(talkBack) { mutableStateOf(readSpokenActive()) }
    DisposableEffect(talkBack) {
        if (talkBack == null) return@DisposableEffect onDispose {}
        val touchListener = android.view.accessibility.AccessibilityManager.TouchExplorationStateChangeListener { enabled ->
            touchExploration = enabled
            if (enabled) readingDown = false
        }
        val stateListener = android.view.accessibility.AccessibilityManager.AccessibilityStateChangeListener {
            val spoken = readSpokenActive()
            spokenActive = spoken
            if (spoken) readingDown = false
        }
        val servicesListener = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            android.view.accessibility.AccessibilityManager.AccessibilityServicesStateChangeListener {
                val spoken = readSpokenActive()
                spokenActive = spoken
                if (spoken) readingDown = false
            }
        } else null
        talkBack.addTouchExplorationStateChangeListener(touchListener)
        talkBack.addAccessibilityStateChangeListener(stateListener)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU && servicesListener != null) {
            talkBack.addAccessibilityServicesStateChangeListener(servicesListener)
        }
        touchExploration = talkBack.isTouchExplorationEnabled
        spokenActive = readSpokenActive()
        onDispose {
            talkBack.removeTouchExplorationStateChangeListener(touchListener)
            talkBack.removeAccessibilityStateChangeListener(stateListener)
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU && servicesListener != null) {
                talkBack.removeAccessibilityServicesStateChangeListener(servicesListener)
            }
        }
    }
    LaunchedEffect(scroll, active, touchExploration, spokenActive) {
        if (!active || touchExploration || spokenActive) {
            readingDown = false
            return@LaunchedEffect
        }
        val slop = with(density) { 24.dp.toPx() }.toInt()
        var turned = scroll.value
        snapshotFlow { Triple(scroll.value, scroll.maxValue, editState.editing) }.collect { (at, maxVal, isEditing) ->
            when {
                isEditing || at <= slop || maxVal <= slop || at >= maxVal - slop -> {
                    readingDown = false
                    turned = at
                }
                readingDown -> if (at > turned) turned = at else if (turned - at > slop) { readingDown = false; turned = at }
                else -> if (at < turned) turned = at else if (at - turned > slop) { readingDown = true; turned = at }
            }
        }
    }

    // The default arrangement is shown with the card that matters most now first; saved, it stays in its usual order.
    val arranged by cardStore.arranged.collectAsStateWithLifecycle()
    val dayModes by cardStore.dayModes.collectAsStateWithLifecycle()
    val followsDay = !arranged && !dayModes.enabled && remember(cardLayout) { cardLayout.isDefaultArrangement() }
    fun pickLead(): CardKind? {
        val now = pageState.readNow()
        return leadCard(
            now = Instant.ofEpochMilli(now).atZone(pageState.zone).toLocalDateTime(),
            eventSoon = pageState.upNext?.let { it.beginMillis - now < LEAD_EVENT_MS } == true
        ) { kind ->
            val kindReady = when (kind) {
                CardKind.WEATHER, CardKind.WEATHER_DIAL -> pageState.weather != null
                CardKind.DAY_ARC_DIAL -> pageState.dayArcEvents.any { event ->
                    event.endMillis > now &&
                        Instant.ofEpochMilli(event.beginMillis).atZone(pageState.zone).toLocalDate() == pageState.today
                }
                else -> true
            }
            kindReady && cardLayout.cards.any {
                it.kind == kind &&
                    it.form == CardForm.CARD &&
                    (!it.kind.optIn || it.frame == com.pixel.intelligentsearch.feature.search.today.cards.CardFrame()) &&
                    pageState.baseShown(it) &&
                    pageState.hasContent(it)
            }
        }
    }
    var lead by remember(pageState) { mutableStateOf(pickLead()) }
    LaunchedEffect(pageState, active, cardsLoaded) {
        if (!active) return@LaunchedEffect
        // What the cards read arrives over the first moments. After that, or once the user scrolls, nothing moves.
        withTimeoutOrNull(LEAD_SETTLES_MS) {
            snapshotFlow { if (editState.editing || scroll.value != 0) lead else pickLead() }.collect { lead = it }
        }
    }
    // The cards that hold one small fact now share rows, where two fit. While editing, nothing changes places by itself.
    val screenTimeOff by produceState(false, pageState, active, pageState.refreshToken) {
        if (active) value = withContext(Dispatchers.IO) { !pageState.sources.screenTimeAllowed() }
    }
    val pageWidth = with(density) { LocalWindowInfo.current.containerSize.width.toDp() } - 28.dp
    // Unfolded, the page is laid out in two halves, which place their cards themselves.
    val smallFit = density.fontScale <= SMALL_FONT_MOST && pageWidth >= (2 * SMALL_CARD_DP + 10).dp && pageWidth < 680.dp
    val smallNow by remember(pageState, cardLayout, smallFit) {
        derivedStateOf<Set<CardKind>> {
            if (!smallFit) emptySet() else buildSet {
                if (pageState.hasCountdown) add(CardKind.YEAR)
                if (pageState.hasTomorrow) add(CardKind.TOMORROW)
                if (screenTimeOff && pageState.hasBattery) add(CardKind.PHONE)
                if (listOfNotNull(pageState.timer, pageState.alarm, pageState.delivery).size == 1) add(CardKind.TILES)
            }.filterTo(HashSet()) { kind -> kind != lead && cardLayout.cards.any { it.kind == kind && pageState.baseShown(it) } }
        }
    }
    val heldSmall = remember(pageState) { arrayOf(smallNow) }
    if (!editState.editing) heldSmall[0] = smallNow
    val small = heldSmall[0]
    val dayPage = remember(lead, small) { DayPage(lead, small, smallHeight = 0f) }
    val pageLayout = remember(cardLayout, followsDay, dayPage) { if (followsDay) dayPage.show(cardLayout) else cardLayout }
    val savePage: (DiscoverLayout) -> Unit = { new ->
        // Undone, or with only a card added, it is still the default arrangement.
        val plain = dayPage.plain(new, cardLayout)
        if (plain != null && !(arranged && dayPage.plain(cardLayout) != null)) {
            cardStore.update(plain, arranged = false)
        } else {
            cardStore.update(new, arranged = true)
        }
    }
    SideEffect { editState.dayPage = dayPage }
    // Up Next and opt-in tactile dials draw their own accent palettes; without them, the lead card does, else Word of the day.
    val accent by remember(pageState, cardLayout, lead) {
        derivedStateOf {
            fun shows(kind: CardKind) = cardLayout.cards.any { it.kind == kind && pageState.baseShown(it) && pageState.hasContent(it) }
            val currentLead = lead
            if (shows(CardKind.UP_NEXT) || (currentLead != null && currentLead.optIn && shows(currentLead))) {
                null
            } else {
                listOf(currentLead, CardKind.WORD).firstOrNull { it != null && shows(it) }
            }
        }
    }
    SideEffect { editState.accent = accent }
    val cardMotion = remember(pageState) { CardMotion() }
    LaunchedEffect(cardMotion, active) { if (!active) cardMotion.touched = null }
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
                            val cardIds = remember(pageLayout.cards) { pageLayout.cards.map { it.id } }
                            val turns = remember(cardIds) {
                                cardIds.withIndex().associate { (i, id) -> id to (1 + i) }
                            }
                            val firstShown by remember(pageLayout.cards, shownInGrid) {
                                derivedStateOf { pageLayout.cards.firstOrNull(shownInGrid)?.id }
                            }
                            cardMotion.lead = firstShown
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
                                editState.onLayoutChange = savePage
                                editState.shown = shownInGrid
                                editState.minShape = discoverMinShape
                                editState.label = discoverLabel
                                editState.scroll = scroll
                                if (!editState.editing && editState.layout != pageLayout) {
                                    editState.layout = pageLayout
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
                                    val visibleCards by remember(pageLayout.cards, shownInGrid) {
                                        derivedStateOf { pageLayout.cards.filter(shownInGrid).distinctBy { it.id } }
                                    }
                                    DiscoverFoldableTwoPaneBody(
                                        split = browseTwoPaneSplit,
                                        cards = visibleCards,
                                        turns = turns,
                                        motion = cardMotion,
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
                                            layout = pageLayout,
                                            onLayoutChange = savePage,
                                            shown = shownInGrid,
                                            minShape = discoverMinShape,
                                            label = discoverLabel,
                                            scroll = scroll,
                                            compactCard = { spec, cardModifier ->
                                                EnterCard(spec.id, turns[spec.id] ?: 1, cardMotion, parts, immediate = immediateEntrance || editState.editing) {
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
                                            EnterCard(spec.id, turns[spec.id] ?: 1, cardMotion, parts, immediate = immediateEntrance || editState.editing) {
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
            // Solid by the time it reaches the buttons, so no words show through behind them.
            val bottomFade = remember(scheme.surface) { Brush.verticalGradient(0f to Color.Transparent, 0.45f to scheme.surface.copy(alpha = 0.94f), 1f to scheme.surface) }
            val fade by animateFloatAsState(if (readingDown) 0f else 1f, if (animate) MaterialTheme.motionScheme.defaultEffectsSpec() else snap(), label = "discover_bottom_fade")
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(132.dp)
                    .graphicsLayer { alpha = fade }
                    .background(bottomFade)
            )
        }
        TodayBar(
            onBack = onBack,
            onOpenSettings = onOpenSettings,
            visible = !editState.editing && !readingDown,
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
            visible = !editState.editing && !readingDown,
            onClick = { editState.enter(null) },
            modifier = Modifier.align(Alignment.BottomEnd).navigationBarsPadding()
        )
        DiscoverEditChrome(
            state = editState,
            layout = pageLayout,
            onLayoutChange = savePage,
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
                                                query = null,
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
                                val replacedOld = cardLayout.cards.firstOrNull { it.id == replaceCardId }
                                if (replacedOld?.kind == CardKind.SEARCH) {
                                    forgetSavedSearch(context, replacedOld.query.orEmpty(), cardStore.allReferencedSavedQueries())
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
                if (it.kind == CardKind.SEARCH) forgetSavedSearch(context, it.query.orEmpty(), cardStore.allReferencedSavedQueries())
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

/** Loads app-card icons off-main inside its own scope so widget updates never recompose [TodayPage]. */
@Composable
internal fun AppIconsObserver(state: TodayPageState, context: Context) {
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
internal fun EditBottomClearanceSpacer(editState: DiscoverEditState, animate: Boolean) {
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

/** Isolates the permission-prompt [AccessCard] from unrelated per-card updates. */
@Composable
internal fun AccessCardHost(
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

/**
 * The time now as a [State], updated every [periodMs] while [enabled] and started so callers can defer reads
 * into [derivedStateOf] checks and narrow leaf composables instead of recomposing the whole page.
 */
@Composable
internal fun rememberTodayNowState(periodMs: Long, enabled: Boolean): State<Long> {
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
internal fun LiveCatchUpCard(entries: List<IndexedNotification>, now: () -> Long) {
    CatchUp(entries, now())
}

/** Returns notification state as a [State] so [TodayPage] itself doesn't subscribe to notification ticks. */
@Composable
internal fun rememberNotificationsState(sources: TodaySources, active: Boolean, enabled: Boolean): State<List<IndexedNotification>> {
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
internal fun rememberTodaySnapshotState(hiddenApps: Set<String>, active: Boolean, refreshToken: Int): State<GlanceSnapshot> {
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
 * Opt-in Discover Day Modes switcher (Workday / Evening / Weekend).
 * Rendered strictly in Edit Mode (to turn Day Modes on/off and customize each mode's layout) or
 * while browsing once the user explicitly enables Day Modes (zero pixels in default layouts).
 */
@Composable
internal fun DiscoverDayModesBar(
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
                    label = if (state.enabled) "Day modes on" else "Enable day modes",
                    icon = Symbols.Outlined.Schedule,
                    emphasized = state.enabled
                ) { onToggleEnabled(!state.enabled) }
                if (state.enabled) {
                    DialPillButton(
                        label = "Auto by time",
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
