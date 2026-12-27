package com.pixel.intelligentsearch.feature.search.today

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pixel.intelligentsearch.core.answers.HighLow
import com.pixel.intelligentsearch.core.answers.WeatherCodes
import com.pixel.intelligentsearch.core.answers.WeatherReport
import com.pixel.intelligentsearch.core.glance.GlanceBirthday
import com.pixel.intelligentsearch.core.glance.GlanceItem
import com.pixel.intelligentsearch.core.theme.LocalThemeMode
import com.pixel.intelligentsearch.core.ui.FestiveChristmasTree
import com.pixel.intelligentsearch.core.ui.FestiveHollySprig
import com.pixel.intelligentsearch.core.ui.christmasCountdownText
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import com.pixel.intelligentsearch.core.ui.rememberAnimationsEnabled
import com.pixel.intelligentsearch.feature.search.openGlanceItem
import com.pixel.intelligentsearch.feature.settings.bouncyClickable
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Isolates greeting state reads (weather, sunset, birthdays) from notifications and media ticks. */
@Composable
internal fun GreetingHost(state: TodayPageState, warm: Color) {
    Greeting(
        now = state.readNow,
        weather = state.weather,
        sunset = state.sunset,
        birthdays = state.birthdaysToday,
        warm = warm,
        active = state.active
    )
}

/** The page's greeting at [hour] of the day (0 to 23). */
internal fun dayGreeting(hour: Int): String = when (hour) {
    in 5..11 -> "Good morning"
    in 12..17 -> "Good afternoon"
    else -> "Good evening"
}

/** The date, a greeting for the time of day, weather chip (showing both High & Low), sunset, and birthday chips. */
@Composable
internal fun Greeting(now: () -> Long, weather: WeatherReport?, sunset: Long?, birthdays: List<GlanceBirthday>, warm: Color, active: Boolean) {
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
