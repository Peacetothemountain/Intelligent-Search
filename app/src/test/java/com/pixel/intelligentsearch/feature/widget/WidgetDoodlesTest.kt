package com.pixel.intelligentsearch.feature.widget

import android.app.job.JobScheduler
import android.appwidget.AppWidgetManager
import com.pixel.intelligentsearch.AppJob
import android.app.Activity
import android.app.SearchManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.core.net.toUri
import com.pixel.intelligentsearch.R
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.put
import com.pixel.intelligentsearch.core.occasion.Occasion
import com.pixel.intelligentsearch.core.occasion.OccasionCalendar
import com.pixel.intelligentsearch.installActivityFor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class WidgetDoodlesTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val prefs by lazy { context.getSharedPreferences("doodles_test", Context.MODE_PRIVATE) }
    private val defaultNow = OccasionCalendar.now
    private val defaultRegion = OccasionCalendar.region
    private val defaultSalt = WidgetDoodles.rotationSalt

    @After fun restoreClock() {
        OccasionCalendar.now = defaultNow
        OccasionCalendar.region = defaultRegion
        WidgetDoodles.rotationSalt = defaultSalt
    }

    private fun today(date: String) {
        OccasionCalendar.now = { LocalDate.parse(date).atTime(9, 0).atZone(ZoneId.of("America/New_York")) }
    }

    private fun placeWidget(id: Int = 1, provider: Class<*> = SearchWidgetProvider::class.java) {
        shadowOf(AppWidgetManager.getInstance(context)).bindAppWidgetId(id, ComponentName(context, provider))
    }

    @Test
    fun theWidgetsShowTodaysDoodle() {
        today("2026-10-31")
        assertEquals(Occasion.HALLOWEEN, WidgetDoodles.current(prefs))
        today("2026-11-01")
        assertNull(WidgetDoodles.current(prefs))
    }

    @Test
    fun aPreviewShowsAnyDoodleUntilItIsTurnedOff() {
        today("2026-11-01")
        var redraws = 0
        for (doodle in Occasion.entries) {
            WidgetDoodles.preview(context, doodle, prefs) { redraws++ }
            assertEquals(doodle, WidgetDoodles.current(prefs))
        }
        WidgetDoodles.preview(context, null, prefs) { redraws++ }

        assertEquals(Occasion.entries.size + 1, redraws) // the widgets are redrawn every time
        assertNull(WidgetDoodles.previewing(prefs))
        assertNull(WidgetDoodles.current(prefs))
    }

    @Test
    fun aPreviewWinsOverTodaysDoodle() {
        today("2026-10-31")
        WidgetDoodles.preview(context, Occasion.PI_DAY, prefs) {}
        assertEquals(Occasion.PI_DAY, WidgetDoodles.current(prefs))
    }

    @Test
    fun theNextRedrawIsArrangedForJustAfterTheNextChange() {
        placeWidget()
        val now = ZonedDateTime.of(2026, 10, 30, 23, 0, 0, 0, ZoneId.of("America/New_York"))
        OccasionCalendar.now = { now }

        WidgetDoodles.scheduleNextChange(context)

        val job = context.getSystemService(JobScheduler::class.java).getPendingJob(AppJob.DOODLE_CHANGE.id)
        assertNotNull(job)
        // Halloween starts in an hour; the redraw waits half a minute past midnight.
        assertEquals(TimeUnit.HOURS.toMillis(1) + TimeUnit.SECONDS.toMillis(30), job!!.minLatencyMillis)
    }

    @Test
    fun noJobIsScheduledWhenNoWidgetIsPlaced() {
        val now = ZonedDateTime.of(2026, 10, 30, 23, 0, 0, 0, ZoneId.of("America/New_York"))
        OccasionCalendar.now = { now }

        WidgetDoodles.scheduleNextChange(context)

        assertNull(context.getSystemService(JobScheduler::class.java).getPendingJob(AppJob.DOODLE_CHANGE.id))
    }

    @Test
    fun noJobIsScheduledWhenDoodlesAreDisabledOnPlacedWidgets() {
        placeWidget(id = 1, provider = SearchWidgetMaterialProvider::class.java)
        SettingsManager.storedPrefs(context).edit()
            .putBoolean("widget_material_design_saved", true)
            .putBoolean("widget_material_show_doodles", false)
            .commit()
        OccasionCalendar.now = { ZonedDateTime.of(2026, 10, 30, 23, 0, 0, 0, ZoneId.of("America/New_York")) }

        WidgetDoodles.scheduleNextChange(context)

        assertNull(context.getSystemService(JobScheduler::class.java).getPendingJob(AppJob.DOODLE_CHANGE.id))
    }

    @Test
    fun overlappingOccasionsRotateRandomlyAcrossFourHourSlotsThroughoutTheDay() {
        val zone = ZoneId.of("America/New_York")
        OccasionCalendar.region = { "US" }
        WidgetDoodles.rotationSalt = 42L
        // 2027-02-09 in the US is both Pizza Day and Mardi Gras.
        val seen = (0 until 24 step 4).map { hour ->
            OccasionCalendar.now = { ZonedDateTime.of(2027, 2, 9, hour, 15, 0, 0, zone) }
            WidgetDoodles.current(prefs)
        }
        assertEquals(setOf<Occasion?>(Occasion.PIZZA_DAY, Occasion.MARDI_GRAS), seen.toSet())
        // Within a single four-hour window, every redraw stays on the same doodle.
        OccasionCalendar.now = { ZonedDateTime.of(2027, 2, 9, 8, 5, 0, 0, zone) }
        val startOfSlot = WidgetDoodles.current(prefs)
        OccasionCalendar.now = { ZonedDateTime.of(2027, 2, 9, 11, 55, 0, 0, zone) }
        assertEquals(startOfSlot, WidgetDoodles.current(prefs))
    }

    @Test
    fun overlappingDaySchedulesNextRedrawAtNextFourHourBoundary() {
        placeWidget()
        val zone = ZoneId.of("America/New_York")
        OccasionCalendar.region = { "US" }
        // 2027-02-09 09:00 US has two doodles (Pizza Day & Mardi Gras) -> next swap at 12:00 + 30s.
        OccasionCalendar.now = { ZonedDateTime.of(2027, 2, 9, 9, 0, 0, 0, zone) }

        WidgetDoodles.scheduleNextChange(context)

        val job = context.getSystemService(JobScheduler::class.java).getPendingJob(AppJob.DOODLE_CHANGE.id)
        assertNotNull(job)
        assertEquals(TimeUnit.HOURS.toMillis(3) + TimeUnit.SECONDS.toMillis(30), job!!.minLatencyMillis)
    }

    @Test
    fun overlappingDaySkipsOvernightRotationSlotsUntilSixAm() {
        placeWidget()
        val zone = ZoneId.of("America/New_York")
        OccasionCalendar.region = { "US" }
        // 2027-02-09 00:30 US -> 04:00 slot is skipped, jumping straight to 06:00 + 30s.
        OccasionCalendar.now = { ZonedDateTime.of(2027, 2, 9, 0, 30, 0, 0, zone) }

        WidgetDoodles.scheduleNextChange(context)

        val job = context.getSystemService(JobScheduler::class.java).getPendingJob(AppJob.DOODLE_CHANGE.id)
        assertNotNull(job)
        assertEquals(TimeUnit.MINUTES.toMillis(330) + TimeUnit.SECONDS.toMillis(30), job!!.minLatencyMillis)
    }

    /** The doodle plays around the G, so a widget with its G hidden has none, even on a doodle day. */
    @Test
    fun aWidgetWithoutItsGHasNoDoodle() {
        today("2026-10-31")
        prefs.edit().putBoolean("widget_material_design_saved", true).putBoolean("widget_material_show_g_icon", false).commit()
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        for (size in listOf(SearchWidgetProvider.ULTRA_COMPACT_WIDTH, SearchWidgetProvider.EXPANDED_WIDTH)) {
            val widget = SearchWidgetProvider.buildResponsiveViews(context, appWidgetId = 7, isMaterialYou = true, prefs = prefs)
                .getValue(size)
                .apply(activity, FrameLayout(activity))
            assertEquals(0, widget.findViewById<ViewGroup>(R.id.widget_doodle).childCount)
            assertEquals(View.GONE, widget.findViewById<View>(R.id.widget_g_slot).visibility)
        }
    }

    /** Another app that answers the system web search, as this app does too. */
    private fun installWebSearchApp(): ComponentName {
        val other = ComponentName("org.example.search", "org.example.search.Main")
        shadowOf(context.packageManager).apply {
            addActivityIfNotPresent(other)
            addIntentFilterForActivity(other, IntentFilter(Intent.ACTION_WEB_SEARCH).apply { addCategory(Intent.CATEGORY_DEFAULT) })
        }
        return other
    }

    @Test
    fun tappingADoodleOpensTheDaysWebSearchStraightAway() {
        prefs.edit().put(SettingsManager.SEARCH_ENGINE, "Google").commit()
        // A phone with an app that searches the web: a web search never comes back to this app.
        val other = installWebSearchApp()
        val intent = SearchWidgetProvider.doodleSearchIntent(context, prefs, appWidgetId = 7, doodle = Occasion.HALLOWEEN)

        // No Google app here, so the system's own web search answers it, in the other app.
        assertEquals(Intent.ACTION_WEB_SEARCH, intent.action)
        assertEquals("Halloween", intent.getStringExtra(SearchManager.QUERY))
        assertEquals(other, intent.component)
    }

    @Test
    fun aDoodleWithNothingElseToSearchInNeverReopensTheSearchWithTheDay() {
        prefs.edit().put(SettingsManager.SEARCH_ENGINE, "Google").commit()
        // No Google app, no browser: only this app answers the system web search, which the tap opened.
        val intent = SearchWidgetProvider.doodleSearchIntent(context, prefs, appWidgetId = 7, doodle = Occasion.HALLOWEEN)

        assertEquals(WidgetActivity::class.java.name, intent.component?.className)
        assertEquals(ACTION_SEARCH_WEB, intent.action)
        assertEquals("Halloween", intent.getStringExtra(SearchManager.QUERY))
    }

    @Test
    fun aDoodleSearchesWithTheChosenEngine() {
        prefs.edit().put(SettingsManager.SEARCH_ENGINE, "DuckDuckGo").commit()
        installActivityFor(Intent(Intent.ACTION_VIEW, "https://duckduckgo.com/?q=Pi%20Day".toUri()), ComponentName("browser", "browser.Browser"))
        val intent = SearchWidgetProvider.doodleSearchIntent(context, prefs, appWidgetId = 7, doodle = Occasion.PI_DAY)

        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals("https://duckduckgo.com/?q=Pi%20Day", intent.dataString)
    }

    @Test
    fun withTorButNoTorBrowserADoodleOpensTheSearchBarInstead() {
        prefs.edit().put(SettingsManager.SEARCH_ENGINE, "Tor Browser").put(SettingsManager.SEARCH_OVERLAY_ENABLED, true).commit()
        val intent = SearchWidgetProvider.doodleSearchIntent(context, prefs, appWidgetId = 7, doodle = Occasion.FIRST_DAY_OF_SPRING)

        // Never a normal browser for a Tor user: the day is typed into the search bar.
        assertEquals(WidgetActivity::class.java.name, intent.component?.className)
        assertEquals("First Day of Spring", intent.getStringExtra(SearchManager.QUERY))
    }

    @Test
    fun rotationSaltIsGeneratedOnceAndPersistedInSharedPreferences() {
        WidgetDoodles.rotationSalt = null
        prefs.edit().remove(WidgetDoodles.ROTATION_SALT_KEY).commit()

        val first = WidgetDoodles.resolveRotationSalt(prefs)
        assertEquals(true, prefs.contains(WidgetDoodles.ROTATION_SALT_KEY))
        assertEquals(first, prefs.getLong(WidgetDoodles.ROTATION_SALT_KEY, 0L))

        val second = WidgetDoodles.resolveRotationSalt(prefs)
        assertEquals(first, second)

        // Multi-occasion day rotation uses the persisted salt deterministically across calls.
        val zone = ZoneId.of("America/New_York")
        OccasionCalendar.region = { "US" }
        OccasionCalendar.now = { ZonedDateTime.of(2027, 2, 9, 8, 15, 0, 0, zone) }
        val doodleBefore = WidgetDoodles.current(prefs)
        val doodleAfter = WidgetDoodles.current(prefs)
        assertNotNull(doodleBefore)
        assertEquals(doodleBefore, doodleAfter)
        assertEquals(first, prefs.getLong(WidgetDoodles.ROTATION_SALT_KEY, 0L))
    }

    @Test
    fun onSettingsChangedReschedulesAndCancelsJobWhenTogglingDoodlesAndWidgetTheme() {
        placeWidget(id = 7, provider = SearchBoxWidgetProvider::class.java)
        val stored = SettingsManager.storedPrefs(context)
        stored.edit()
            .putString(SettingsManager.WIDGET_THEME_STYLE.name, "System Default")
            .putBoolean("widget_system_design_saved", true)
            .putBoolean("widget_system_show_doodles", true)
            .putBoolean("widget_material_design_saved", true)
            .putBoolean("widget_material_show_doodles", false)
            .commit()
        OccasionCalendar.now = { ZonedDateTime.of(2026, 10, 30, 23, 0, 0, 0, ZoneId.of("America/New_York")) }

        WidgetDoodles.onSettingsChanged(context)
        assertNotNull(context.getSystemService(JobScheduler::class.java).getPendingJob(AppJob.DOODLE_CHANGE.id))

        // Switching the search box to Material (whose doodles are off) cancels the wakeup job.
        stored.edit().putString(SettingsManager.WIDGET_THEME_STYLE.name, "Material You (Minimal)").commit()
        WidgetDoodles.onSettingsChanged(context)
        assertNull(context.getSystemService(JobScheduler::class.java).getPendingJob(AppJob.DOODLE_CHANGE.id))

        // Re-enabling doodles on Material reschedules the wakeup job immediately.
        stored.edit().putBoolean("widget_material_show_doodles", true).commit()
        WidgetDoodles.onSettingsChanged(context)
        assertNotNull(context.getSystemService(JobScheduler::class.java).getPendingJob(AppJob.DOODLE_CHANGE.id))
    }
}
