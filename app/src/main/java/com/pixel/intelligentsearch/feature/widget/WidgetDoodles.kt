package com.pixel.intelligentsearch.feature.widget

import com.pixel.intelligentsearch.core.util.isRobolectricTest
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import com.pixel.intelligentsearch.AppJob
import com.pixel.intelligentsearch.WidgetPaletteWatch
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.get
import com.pixel.intelligentsearch.core.data.widget.WidgetDesign
import com.pixel.intelligentsearch.core.data.widget.WidgetSettingsStore
import com.pixel.intelligentsearch.core.occasion.Occasion
import com.pixel.intelligentsearch.core.occasion.OccasionCalendar
import com.pixel.intelligentsearch.core.theme.ThemeMode
import java.time.Duration
import java.time.ZonedDateTime
import java.util.EnumSet
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/**
 * The doodle the widgets draw around their G (see [Occasion]) and keeping it current: the widgets are redrawn just
 * after the midnight a doodle day starts or ends, and on days when multiple occasions share the date they rotate
 * randomly across them every four hours during waking hours so every overlapping doodle gets airtime. Everything is
 * decided on the phone; nothing is fetched.
 */
object WidgetDoodles {

    /** A doodle Developer Settings is previewing on the widgets, whatever the date. Never backed up (debug_ key). */
    const val PREVIEW_KEY = "debug_doodle_preview"

    internal const val ROTATION_SALT_KEY = "widget_doodle_rotation_salt"

    private const val ROTATION_HOURS = 4
    private const val OVERNIGHT_RESUME_HOUR = 6
    private val AFTER_BOUNDARY_MS = TimeUnit.SECONDS.toMillis(30)
    private val saltLock = Any()

    /** Optional test override for multi-occasion day rotation; when null, the persisted salt in [SharedPreferences] is used. */
    @Volatile
    internal var rotationSalt: Long? = null

    /**
     * Returns the persistent random salt for multi-occasion day rotation, generating and saving it once on first use
     * so round-robin doodle order survives process restarts instead of resetting on every cold start.
     */
    internal fun resolveRotationSalt(prefs: SharedPreferences): Long {
        rotationSalt?.let { return it }
        if (prefs.contains(ROTATION_SALT_KEY)) {
            val existing = runCatching { prefs.getLong(ROTATION_SALT_KEY, 0L) }.getOrNull()
            if (existing != null) return existing
        }
        return synchronized(saltLock) {
            rotationSalt?.let { return@synchronized it }
            if (prefs.contains(ROTATION_SALT_KEY)) {
                val existing = runCatching { prefs.getLong(ROTATION_SALT_KEY, 0L) }.getOrNull()
                if (existing != null) return@synchronized existing
            }
            val generated = Random.nextLong()
            prefs.edit { putLong(ROTATION_SALT_KEY, generated) }
            generated
        }
    }

    /** The doodle to draw now: the one being previewed, else today's (rotating randomly when several share the day). */
    fun current(prefs: SharedPreferences): Occasion? {
        previewing(prefs)?.let { return it }
        val now = OccasionCalendar.now()
        val todays = OccasionCalendar.allOn(now.toLocalDate(), now.zone, OccasionCalendar.region())
        val salt = if (todays.size > 1) resolveRotationSalt(prefs) else 0L
        return pickForMoment(todays, now, salt)
    }

    /**
     * Picks which of [todays] plays at [now]. Single-occasion days stay fixed all day; multi-occasion days shuffle
     * each round of [ROTATION_HOURS]-hour slots with a random seed per day and round so all overlapping doodles play
     * throughout the day in unpredictable order while staying synchronized across every widget during a slot.
     */
    internal fun pickForMoment(
        todays: List<Occasion>,
        now: ZonedDateTime,
        salt: Long = rotationSalt ?: 0L
    ): Occasion? = when (todays.size) {
        0 -> null
        1 -> todays[0]
        else -> {
            val slot = now.hour / ROTATION_HOURS
            val round = slot / todays.size
            val pos = slot % todays.size
            val seed = salt xor (now.toLocalDate().toEpochDay() * 0x9E3779B97F4A7C15UL.toLong()) xor (round * 31L)
            todays.shuffled(Random(seed))[pos]
        }
    }

    /**
     * When the active doodle next changes: the next [ROTATION_HOURS]-hour boundary on shared days (skipping overnight
     * slots between 00:00 and 06:00), else next midnight change.
     */
    internal fun nextChangeAt(now: ZonedDateTime, region: String): ZonedDateTime {
        val todays = OccasionCalendar.allOn(now.toLocalDate(), now.zone, region)
        if (todays.size > 1) {
            val rawNextHour = ((now.hour / ROTATION_HOURS) + 1) * ROTATION_HOURS
            val nextSlotHour = if (rawNextHour in 1..5) OVERNIGHT_RESUME_HOUR else rawNextHour
            if (nextSlotHour < 24) {
                return now.toLocalDate().atTime(nextSlotHour, 0).atZone(now.zone)
            }
        }
        return OccasionCalendar.nextChangeFrom(now, region, todays)
    }

    fun previewing(prefs: SharedPreferences): Occasion? =
        prefs.getString(PREVIEW_KEY, null)?.let { name -> Occasion.entries.firstOrNull { it.name == name } }

    /** Shows [doodle] on the widgets whatever the date, or with null ends the preview so they show today's again. */
    fun preview(
        context: Context,
        doodle: Occasion?,
        prefs: SharedPreferences = com.pixel.intelligentsearch.core.data.SettingsManager.storedPrefs(context),
        redraw: () -> Unit = { SearchWidgetProvider.updateAllWidgets(context) }
    ) {
        prefs.edit { if (doodle == null) remove(PREVIEW_KEY) else putString(PREVIEW_KEY, doodle.name) }
        redraw()
    }

    private fun placedDesigns(
        context: Context,
        placed: WidgetPaletteWatch.PlacedWidgets,
        prefs: SharedPreferences
    ): Set<WidgetDesign> {
        val designs = EnumSet.noneOf(WidgetDesign::class.java)
        val widgetThemeStyle = prefs[SettingsManager.WIDGET_THEME_STYLE]
        val searchBoxIsMaterial = SearchWidgetProvider.isMaterialStyle(widgetThemeStyle)
        if (placed.systemIds.isNotEmpty()) {
            val manager = runCatching { AppWidgetManager.getInstance(context) }.getOrNull()
            for (id in placed.systemIds) {
                val isMaterial = SearchWidgetProvider.resolveIsMaterialYou(manager, id, null, widgetThemeStyle)
                designs.add(if (isMaterial) WidgetDesign.MATERIAL else WidgetDesign.SYSTEM)
            }
        }
        if (placed.hasMaterial) {
            designs.add(WidgetDesign.MATERIAL)
        }
        if (placed.hasSearchBox) {
            designs.add(if (searchBoxIsMaterial) WidgetDesign.MATERIAL else WidgetDesign.SYSTEM)
        }
        return designs
    }

    /**
     * Arranges the redraw for the next time the doodle changes, replacing any arranged before, or with [keepExisting]
     * leaving one already arranged as it is. Cancels any pending job when no widgets are placed or when neither
     * doodles nor seasonal festive theme expiration require a wakeup.
     */
    fun scheduleNextChange(context: Context, keepExisting: Boolean = false) {
        val placed = WidgetPaletteWatch.placed(context)
        if (!placed.anyPlaced) {
            AppJob.DOODLE_CHANGE.cancel(context)
            return
        }
        val prefs = SettingsManager.storedPrefs(context)
        val store = WidgetSettingsStore(prefs)
        val needsDoodle = placedDesigns(context, placed, prefs).any { store.showsDoodle(it) }
        val now = OccasionCalendar.now()
        // If a seasonal holiday theme is active without the debug override, also wake right after Jan 1 00:00 EST
        // so users in timezones west of EST revert cleanly on schedule without needing to open the app.
        val debugHoliday = prefs.getBoolean(SettingsManager.DEBUG_INCLUDE_HOLIDAY_THEMES.name, false)
        val seasonEnd = if (!debugHoliday && ThemeMode.from(prefs.getString(SettingsManager.THEME.name, null)).isFestive) {
            ThemeMode.nextHolidaySeasonEnd(now.toInstant())
        } else {
            null
        }
        if (!needsDoodle && seasonEnd == null) {
            AppJob.DOODLE_CHANGE.cancel(context)
            return
        }
        if (keepExisting && runCatching { AppJob.DOODLE_CHANGE.isPending(context) }.getOrDefault(false)) return
        val nextAt = when {
            needsDoodle && seasonEnd != null -> {
                val doodleAt = nextChangeAt(now, OccasionCalendar.region()).toInstant()
                if (seasonEnd.isBefore(doodleAt)) seasonEnd else doodleAt
            }
            needsDoodle -> nextChangeAt(now, OccasionCalendar.region()).toInstant()
            else -> seasonEnd!!
        }
        val delayMs = Duration.between(now.toInstant(), nextAt).toMillis().coerceAtLeast(0L) + AFTER_BOUNDARY_MS
        // Replacing it from inside the run that is redrawing ends that run; its work is already done.
        AppJob.DOODLE_CHANGE.schedule(context, keepExisting) {
            setMinimumLatency(delayMs)
            setPersisted(true)
        }
    }

    private val scheduleScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Re-evaluates [AppJob.DOODLE_CHANGE] after toggling doodles, changing widget design/theme style,
     * or switching app/holiday themes so the wakeup job is scheduled when needed and cancelled when not.
     */
    fun onSettingsChanged(context: Context) {
        if (isRobolectricTest) {
            runCatching { scheduleNextChange(context, keepExisting = false) }
            return
        }
        val appContext = context.applicationContext ?: context
        scheduleScope.launch {
            runCatching { scheduleNextChange(appContext, keepExisting = false) }
        }
    }

    /** Redraws the widgets at a doodle day's start, slot swap or end, then arranges the next one. */
    suspend fun changeNow(context: Context) {
        if (!WidgetPaletteWatch.anyPlaced(context)) {
            AppJob.DOODLE_CHANGE.cancel(context)
            return
        }
        SearchWidgetProvider.updateAllWidgetsSuspend(context)
        scheduleNextChange(context)
    }
}
