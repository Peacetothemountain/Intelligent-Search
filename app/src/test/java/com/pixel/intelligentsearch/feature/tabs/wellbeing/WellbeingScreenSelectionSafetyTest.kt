package com.pixel.intelligentsearch.feature.tabs.wellbeing

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import com.pixel.intelligentsearch.core.wellbeing.AppDay
import com.pixel.intelligentsearch.core.wellbeing.DaySummary
import com.pixel.intelligentsearch.feature.tabs.PageChrome
import com.pixel.intelligentsearch.feature.tabs.wellbeing.model.History
import com.pixel.intelligentsearch.feature.tabs.wellbeing.model.Period
import com.pixel.intelligentsearch.feature.tabs.wellbeing.model.Range
import com.pixel.intelligentsearch.feature.tabs.wellbeing.model.WellbeingModel
import com.pixel.intelligentsearch.feature.tabs.wellbeing.ui.ChartCard
import com.pixel.intelligentsearch.feature.tabs.wellbeing.ui.Load
import com.pixel.intelligentsearch.feature.tabs.wellbeing.ui.ViewState
import com.pixel.intelligentsearch.feature.tabs.wellbeing.ui.WellbeingActions
import com.pixel.intelligentsearch.feature.tabs.wellbeing.ui.WellbeingScreen
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
class WellbeingScreenSelectionSafetyTest {

    @get:Rule val compose = createComposeRule()

    private val chrome = PageChrome(
        contentPadding = PaddingValues(0.dp),
        onBack = {},
        setCovered = {}
    )

    private fun sampleDay(date: LocalDate, complete: Boolean = false): DaySummary {
        val hours = IntArray(24) { if (it == 10) 900 else 0 }
        return DaySummary(
            date = date,
            totalSec = 900,
            hours = hours,
            unlocks = IntArray(24) { if (it == 10) 3 else 0 },
            notifications = IntArray(24) { if (it == 10) 2 else 0 },
            apps = mapOf("com.example.reader" to AppDay(900, hours.copyOf(), 2, 600, 0, 2, 1)),
            unlocksAfterNotification = 1,
            firstAfterOwnUnlock = mapOf("com.example.reader" to 2),
            firstUseMin = 600,
            firstApp = "com.example.reader",
            lastUseMin = 615,
            phoneDownStartMin = null,
            awayStartMin = null,
            awayLenMin = null,
            notificationsWhileDown = 0,
            complete = complete
        )
    }

    private fun modelFor(today: LocalDate, vararg dates: LocalDate): WellbeingModel {
        val days = dates.associateWith { sampleDay(it, complete = it.isBefore(today)) } +
            (today to sampleDay(today, complete = false))
        return WellbeingModel(
            History(
                days = days,
                today = today,
                nowMin = 11 * 60.0,
                labels = mapOf("com.example.reader" to "Reader")
            )
        )
    }

    @Test
    fun midnightRolloverFromJanuaryDay31SelectionToFebruaryDoesNotCrash() {
        val jan31 = LocalDate.of(2026, 1, 31)
        val feb1 = LocalDate.of(2026, 2, 1)
        var load: Load by mutableStateOf(Load.Ready(modelFor(jan31), fresh = false))
        val view = ViewState(range = Range.Month, day = jan31, sel = 30, lastToday = jan31)

        compose.setContent {
            MaterialTheme {
                WellbeingScreen(load = load, chrome = chrome, actions = WellbeingActions(), view = view)
            }
        }
        compose.waitForIdle()

        // Midnight rolls from Jan 31 (31 days, sel = 30) to Feb 1 (28 days): must not throw before LaunchedEffect clears sel.
        compose.runOnIdle {
            load = Load.Ready(modelFor(feb1, jan31), fresh = false)
        }
        compose.waitForIdle()

        assertNull(view.sel)
    }

    @Test
    fun clearHistoryFallbackFromHighMonthSelectionToDayDoesNotCrash() {
        val today = LocalDate.of(2026, 10, 31)
        val futureDay = today.plusDays(1)
        // Simulate a stale period falling back synchronously to Day(today) while view.sel is 30 (> 23 hours).
        val view = ViewState(range = Range.Month, day = futureDay, sel = 30, lastToday = today)
        val load = Load.Ready(modelFor(today), fresh = false)

        compose.setContent {
            MaterialTheme {
                WellbeingScreen(load = load, chrome = chrome, actions = WellbeingActions(), view = view)
            }
        }
        compose.waitForIdle()

        assertNull(view.sel)
    }

    @Test
    fun chartCardGuardsOutOfRangeSelectionAcrossDayWeekAndMonth() {
        val feb = LocalDate.of(2026, 2, 15)
        val model = modelFor(feb, feb.minusDays(1))

        compose.setContent {
            MaterialTheme {
                Column {
                    ChartCard(model, Period(Range.Day, feb), ViewState(range = Range.Day, day = feb, sel = 30), intro = false)
                    ChartCard(model, Period(Range.Week, feb), ViewState(range = Range.Week, day = feb, sel = 20), intro = false)
                    ChartCard(model, Period(Range.Month, feb), ViewState(range = Range.Month, day = feb, sel = 30), intro = false)
                }
            }
        }
        compose.waitForIdle()
    }
}
