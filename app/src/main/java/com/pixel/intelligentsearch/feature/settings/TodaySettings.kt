package com.pixel.intelligentsearch.feature.settings

import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.BooleanSetting
import com.pixel.intelligentsearch.core.data.settings.rememberSetting
import com.pixel.intelligentsearch.core.glance.NotificationAccess
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import com.pixel.intelligentsearch.feature.search.rememberCalendarAllowed
import com.pixel.intelligentsearch.feature.search.rememberNotificationAccessGranted
import com.pixel.intelligentsearch.feature.search.today.TodayIcon
import com.pixel.intelligentsearch.feature.search.today.cards.CardKind
import com.pixel.intelligentsearch.feature.search.today.cards.grid.cardLayoutStore

/**
 * Search Behavior's Discover Overlay card: the switch for the button in the search bar that opens the
 * Discover Overlay (the Today page), then, while it is on, one switch per part of the page. Switches stay in sync
 * with Discover Edit Mode's hidden cards so turning a hidden card back on in Settings works in a single tap.
 */
internal fun SettingsSegmentScope.todaySettingsSegments(button: Boolean) {
    item {
        DiscoverOverlaySwitchRow(showDivider = false)
    }
    attached(visible = button) {
        item {
            val context = androidx.compose.ui.platform.LocalContext.current
            val store = remember(context) { cardLayoutStore(context.applicationContext) }
            val layout by store.layout.collectAsStateWithLifecycle()
            var upNext by rememberSetting(SettingsManager.TODAY_UP_NEXT)
            val calendarAllowed = rememberCalendarAllowed()
            val kinds = remember { setOf(CardKind.UP_NEXT, CardKind.REST_OF_DAY) }
            val hasAlternateOnPage = layout.cards.any { it.kind == CardKind.DAY_ARC_DIAL }
            val calendarRequest = rememberCalendarRequest {
                upNext = true
                if (!hasAlternateOnPage) store.unhideKinds(kinds)
            }
            val visibleInLayout = kinds.any { it !in layout.hidden } || hasAlternateOnPage
            SettingsRowToggle(
                title = "Up Next and Rest of Your Day",
                subtitle = "Next event, directions, and remaining schedule (uses calendar access)",
                icon = Symbols.Outlined.Event,
                isChecked = upNext && calendarAllowed && visibleInLayout,
                onCheckedChange = { on ->
                    when {
                        !on -> upNext = false
                        calendarAllowed -> {
                            upNext = true
                            if (!hasAlternateOnPage) store.unhideKinds(kinds)
                        }
                        else -> calendarRequest.request()
                    }
                },
                showDivider = false
            )
        }
        item {
            val searchWeb by rememberSetting(SettingsManager.SEARCH_WEB)
            val searchEngine by rememberSetting(SettingsManager.SEARCH_ENGINE)
            val leaveByBlock = com.pixel.intelligentsearch.core.security.NetworkPolicy.aiBlock(searchWeb, searchEngine)
            var leaveBy by rememberSetting(SettingsManager.TODAY_LEAVE_BY)
            val locationAllowed = rememberPermissionState { com.pixel.intelligentsearch.core.answers.AndroidDeviceLocation(it).permitted() }
            val locationRequest = rememberTodayLocationRequest { leaveBy = true }
            val baseSubtitle = "Departure alerts and travel estimates for upcoming events (uses approximate location and web search)"
            SettingsRowToggle(
                title = "Leave-By Time",
                subtitle = if (leaveByBlock != null) {
                    com.pixel.intelligentsearch.core.security.NetworkPolicy.blockSubtitle(leaveByBlock)
                } else {
                    baseSubtitle
                },
                icon = Symbols.Outlined.Schedule,
                enabled = leaveByBlock == null,
                isChecked = leaveBy && locationAllowed && leaveByBlock == null,
                onCheckedChange = { on ->
                    when {
                        !on -> leaveBy = false
                        locationAllowed -> leaveBy = true
                        else -> locationRequest.request()
                    }
                },
                showDivider = false
            )
        }
        item {
            val searchWeb by rememberSetting(SettingsManager.SEARCH_WEB)
            val searchWebSuggestions by rememberSetting(SettingsManager.SEARCH_WEB_SUGGESTIONS)
            val searchEngine by rememberSetting(SettingsManager.SEARCH_ENGINE)
            val weatherBlock = com.pixel.intelligentsearch.core.security.NetworkPolicy.webAnswersBlock(
                web = searchWeb,
                webSuggestions = searchWebSuggestions,
                engine = searchEngine
            )
            PartRow(
                SettingsManager.TODAY_WEATHER,
                "Weather",
                if (weatherBlock != null) {
                    com.pixel.intelligentsearch.core.security.NetworkPolicy.blockSubtitle(weatherBlock)
                } else {
                    "Current conditions, hourly forecast, and tomorrow's outlook (requires Web Suggestions)"
                },
                Symbols.Filled.WbSunny,
                kinds = setOf(CardKind.WEATHER),
                alternateKinds = setOf(CardKind.WEATHER_DIAL),
                enabled = weatherBlock == null,
                last = true
            )
        }
        item {
            val context = androidx.compose.ui.platform.LocalContext.current
            val store = remember(context) { cardLayoutStore(context.applicationContext) }
            val layout by store.layout.collectAsStateWithLifecycle()
            var catchUp by rememberSetting(SettingsManager.TODAY_CATCH_UP)
            val notificationsAllowed = rememberNotificationAccessGranted()
            val kinds = remember { setOf(CardKind.CATCH_UP) }
            val notificationsRequest = rememberNotificationAccessRequest { granted ->
                if (granted) {
                    catchUp = true
                    store.unhideKinds(kinds)
                    NotificationAccess.start(context)
                }
            }
            NotificationAccessDialog(notificationsRequest)
            SettingsRowToggle(
                title = "Catch Up",
                subtitle = "Missed calls, messages, emails, and active deliveries (uses notification access)",
                icon = Symbols.Outlined.Notifications,
                isChecked = catchUp && notificationsAllowed && CardKind.CATCH_UP !in layout.hidden,
                onCheckedChange = { on ->
                    when {
                        !on -> catchUp = false
                        notificationsAllowed -> {
                            catchUp = true
                            store.unhideKinds(kinds)
                        }
                        else -> notificationsRequest.request()
                    }
                },
                showDivider = false
            )
        }
        item {
            PartRow(
                SettingsManager.TODAY_CONTROLS,
                "Quick Controls",
                "Customizable device toggles including Do Not Disturb, Internet, and Auto-Rotate",
                Symbols.Outlined.Tune,
                kinds = setOf(CardKind.CONTROLS),
                last = true
            )
        }
        item {
            PartRow(
                SettingsManager.TODAY_PHONE,
                "Your Phone Today",
                "Battery status and daily screen time summary",
                Symbols.Outlined.Speed,
                kinds = setOf(CardKind.PHONE),
                last = true
            )
        }
        item {
            PartRow(
                SettingsManager.TODAY_LEFT_OFF,
                "Pick Up Where You Left Off",
                "Recent searches ready to rerun in one tap",
                Symbols.Outlined.History,
                kinds = setOf(CardKind.LEFT_OFF),
                last = true
            )
        }
        item {
            PartRow(
                SettingsManager.TODAY_EXTRAS,
                "Word of the Day and Countdown",
                "Daily vocabulary highlight and countdown to the next holiday",
                Symbols.Outlined.Spellcheck,
                kinds = setOf(CardKind.WORD, CardKind.YEAR),
                last = true
            )
        }
    }
}

/**
 * The switch for the Discover button in the search bar. One row for both places it shows, Appearance and the
 * tutorial's Discover step, so the tutorial teaches the setting by its own name.
 */
@Composable
internal fun DiscoverOverlaySwitchRow(showDivider: Boolean) {
    var button by rememberSetting(SettingsManager.TODAY_BUTTON)
    val scheme = MaterialTheme.colorScheme
    SettingsRowToggle(
        title = "Discover Overlay",
        subtitle = "Show a shortcut in the search bar to open your daily overview",
        customIcon = {
            // A still afternoon sun: the row names the button, it needn't tell the time.
            TodayIcon(hour = 14.5f, color = scheme.onSurfaceVariant, modifier = Modifier.size(24.dp))
        },
        isChecked = button,
        onCheckedChange = { button = it },
        showDivider = showDivider
    )
}

@Composable
private fun PartRow(
    key: BooleanSetting,
    title: String,
    subtitle: String,
    icon: Any,
    kinds: Set<CardKind> = emptySet(),
    alternateKinds: Set<CardKind> = emptySet(),
    enabled: Boolean = true,
    last: Boolean = false
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val store = remember(context) { cardLayoutStore(context.applicationContext) }
    val layout by store.layout.collectAsStateWithLifecycle()
    var on by rememberSetting(key)
    val hasAlternateOnPage = alternateKinds.isNotEmpty() && layout.cards.any { it.kind in alternateKinds }
    val visibleInLayout = kinds.isEmpty() || hasAlternateOnPage || kinds.any { it !in layout.hidden }
    SettingsRowToggle(
        title = title,
        subtitle = subtitle,
        icon = icon,
        enabled = enabled,
        isChecked = on && visibleInLayout && enabled,
        onCheckedChange = { next ->
            on = next
            if (next && kinds.isNotEmpty() && !hasAlternateOnPage) {
                store.unhideKinds(kinds)
            }
        },
        showDivider = !last
    )
}

/** Whether [allowed] says yes, read again each time the page resumes (the user can change it in Android's settings). */
@Composable
internal fun rememberPermissionState(allowed: (android.content.Context) -> Boolean): Boolean {
    val context = androidx.compose.ui.platform.LocalContext.current
    var granted by androidx.compose.runtime.remember(context) { androidx.compose.runtime.mutableStateOf(allowed(context)) }
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(owner, context) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) granted = allowed(context)
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    return granted
}
