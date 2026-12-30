package com.pixel.intelligentsearch.feature.search.today

import android.content.Context
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import com.pixel.intelligentsearch.core.answers.WeatherReport
import com.pixel.intelligentsearch.core.data.CalendarEvent
import com.pixel.intelligentsearch.core.glance.GLANCE_EVENT_WINDOW_MS
import com.pixel.intelligentsearch.core.glance.GlanceAlarm
import com.pixel.intelligentsearch.core.glance.GlanceBirthday
import com.pixel.intelligentsearch.core.glance.GlanceMedia
import com.pixel.intelligentsearch.core.glance.GlanceSnapshot
import com.pixel.intelligentsearch.core.glance.GlanceTimer
import com.pixel.intelligentsearch.core.glance.IndexedNotification
import com.pixel.intelligentsearch.feature.search.today.cards.AppCardData
import com.pixel.intelligentsearch.feature.search.today.cards.CardForm
import com.pixel.intelligentsearch.feature.search.today.cards.CardKind
import com.pixel.intelligentsearch.feature.search.today.cards.CardMode
import com.pixel.intelligentsearch.feature.search.today.cards.CardSpec
import com.pixel.intelligentsearch.feature.search.today.cards.ShapedContent
import com.pixel.intelligentsearch.feature.search.today.cards.SiteData
import com.pixel.intelligentsearch.feature.search.today.cards.grid.PartStatus
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Per-card isolated reactive state holder for [TodayPage]. Keeps rapidly changing feeds (notifications, media progress,
 * widget snapshots, site data, private-card reveal set) out of [TodayPage]'s top-level composition scope so updates
 * recompose only the affected card slot instead of the entire page tree.
 */
@Stable
internal class TodayPageState(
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
        CardKind.SEARCH -> true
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
        CardKind.APP, CardKind.SITE, CardKind.SEARCH -> true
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
            CardKind.SEARCH -> spec.query?.takeIf { it.isNotBlank() }?.let { ShapedContent.SavedSearch(query = it) }
            CardKind.CONTROLS -> null
        }
    }

    private companion object {
        val DEFAULT_STATUS = PartStatus("Has nothing to show right now")
    }
}
