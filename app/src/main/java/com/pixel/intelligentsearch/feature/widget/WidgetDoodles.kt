package com.pixel.intelligentsearch.feature.widget

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.pixel.intelligentsearch.AppJob
import com.pixel.intelligentsearch.core.occasion.Occasion
import com.pixel.intelligentsearch.core.occasion.OccasionCalendar
import java.time.Duration
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/**
 * The doodle the widgets draw around their G (see [Occasion]) and keeping it current: the widgets are redrawn just
 * after the midnight a doodle day starts or ends, and on days when multiple occasions share the date they rotate
 * randomly across them every two hours so every overlapping doodle gets airtime. Everything is decided on the phone;
 * nothing is fetched.
 */
object WidgetDoodles {

    /** A doodle Developer Settings is previewing on the widgets, whatever the date. Never backed up (debug_ key). */
    const val PREVIEW_KEY = "debug_doodle_preview"

    private const val ROTATION_HOURS = 2
    private val AFTER_BOUNDARY_MS = TimeUnit.SECONDS.toMillis(30)

    /** Per-process random salt for multi-occasion day rotation. Tests may replace it for deterministic checks. */
    @Volatile
    internal var rotationSalt: Long = Random.nextLong()

    /** The doodle to draw now: the one being previewed, else today's (rotating randomly when several share the day). */
    fun current(prefs: SharedPreferences): Occasion? {
        previewing(prefs)?.let { return it }
        val now = OccasionCalendar.now()
        val todays = OccasionCalendar.allOn(now.toLocalDate(), now.zone, OccasionCalendar.region())
        return pickForMoment(todays, now)
    }

    /**
     * Picks which of [todays] plays at [now]. Single-occasion days stay fixed all day; multi-occasion days shuffle
     * each round of [ROTATION_HOURS]-hour slots with a random seed per day and round so all overlapping doodles play
     * throughout the day in unpredictable order while staying synchronized across every widget during a slot.
     */
    internal fun pickForMoment(todays: List<Occasion>, now: ZonedDateTime): Occasion? = when (todays.size) {
        0 -> null
        1 -> todays[0]
        else -> {
            val slot = now.hour / ROTATION_HOURS
            val round = slot / todays.size
            val pos = slot % todays.size
            val seed = rotationSalt xor (now.toLocalDate().toEpochDay() * 0x9E3779B97F4A7C15UL.toLong()) xor (round * 31L)
            todays.shuffled(Random(seed))[pos]
        }
    }

    /** When the active doodle next changes: the next [ROTATION_HOURS]-hour boundary on shared days, else next midnight change. */
    internal fun nextChangeAt(now: ZonedDateTime, region: String): ZonedDateTime {
        val todays = OccasionCalendar.allOn(now.toLocalDate(), now.zone, region)
        if (todays.size > 1) {
            val nextSlotHour = ((now.hour / ROTATION_HOURS) + 1) * ROTATION_HOURS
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

    /**
     * Arranges the redraw for the next time the doodle changes, replacing any arranged before, or with [keepExisting]
     * leaving one already arranged as it is.
     */
    fun scheduleNextChange(context: Context, keepExisting: Boolean = false) {
        if (keepExisting && runCatching { AppJob.DOODLE_CHANGE.isPending(context) }.getOrDefault(false)) return
        val now = OccasionCalendar.now()
        val delayMs = Duration.between(now, nextChangeAt(now, OccasionCalendar.region())).toMillis() + AFTER_BOUNDARY_MS
        // Replacing it from inside the run that is redrawing ends that run; its work is already done.
        AppJob.DOODLE_CHANGE.schedule(context, keepExisting) {
            setMinimumLatency(delayMs)
            setPersisted(true)
        }
    }

    /** Redraws the widgets at a doodle day's start, slot swap or end, then arranges the next one. */
    suspend fun changeNow(context: Context) {
        if (!com.pixel.intelligentsearch.WidgetPaletteWatch.anyPlaced(context)) {
            AppJob.DOODLE_CHANGE.cancel(context)
            return
        }
        SearchWidgetProvider.updateAllWidgetsSuspend(context)
        scheduleNextChange(context)
    }
}
