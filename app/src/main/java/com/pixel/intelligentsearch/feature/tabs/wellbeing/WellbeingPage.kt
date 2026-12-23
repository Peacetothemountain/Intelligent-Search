package com.pixel.intelligentsearch.feature.tabs.wellbeing

import androidx.core.net.toUri
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.provider.Settings
import com.pixel.intelligentsearch.core.data.settings.get
import com.pixel.intelligentsearch.core.util.resolveActivityCompat
import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.pixel.intelligentsearch.feature.tabs.PageChrome
import com.pixel.intelligentsearch.feature.tabs.rememberTabsSession
import com.pixel.intelligentsearch.feature.tabs.ui.Snack
import com.pixel.intelligentsearch.core.wellbeing.WellbeingCatchUp
import com.pixel.intelligentsearch.core.wellbeing.WellbeingPrefs
import com.pixel.intelligentsearch.core.wellbeing.WellbeingRepository
import com.pixel.intelligentsearch.feature.tabs.wellbeing.model.Fmt
import com.pixel.intelligentsearch.feature.tabs.wellbeing.model.History
import com.pixel.intelligentsearch.feature.tabs.wellbeing.model.Period
import com.pixel.intelligentsearch.feature.tabs.wellbeing.model.Range
import com.pixel.intelligentsearch.feature.tabs.wellbeing.model.WellbeingModel
import com.pixel.intelligentsearch.feature.tabs.wellbeing.ui.Load
import com.pixel.intelligentsearch.feature.tabs.wellbeing.ui.ViewState
import com.pixel.intelligentsearch.feature.tabs.wellbeing.ui.WellbeingActions
import com.pixel.intelligentsearch.feature.tabs.wellbeing.ui.WellbeingScreen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

/**
 * Cached PackageManager lookups for Digital Wellbeing and the system app-usage settings page, compared by value
 * fields rather than [Intent] reference identity so unchanged refreshes don't recreate [WellbeingActions].
 */
@Immutable
internal class ResolvedWellbeingTargets(
    val dwIntent: Intent?,
    val hasAppUsage: Boolean
) {
    private val action: String? = dwIntent?.action
    private val pkg: String? = dwIntent?.`package`
    private val component: ComponentName? = dwIntent?.component

    override fun equals(other: Any?): Boolean =
        other is ResolvedWellbeingTargets &&
            action == other.action &&
            pkg == other.pkg &&
            component == other.component &&
            hasAppUsage == other.hasAppUsage

    override fun hashCode(): Int {
        var result = action?.hashCode() ?: 0
        result = 31 * result + (pkg?.hashCode() ?: 0)
        result = 31 * result + (component?.hashCode() ?: 0)
        result = 31 * result + hasAppUsage.hashCode()
        return result
    }
}

/**
 * Wellbeing's part of the preview's session (TabsSession), kept above the tabs: the last data the page read, where
 * the person was on it (Day, Week or Month, the period, the open row, the recap), and the snackbar showing. Going back
 * to Wellbeing shows it at once, as it was left, and reads the phone's records again behind it.
 */
@Stable
internal class WellbeingSession(val scope: CoroutineScope) {
    var load by mutableStateOf<Load>(Load.Waiting)
    /** Where the person was on the page; after the activity is recreated, taken from what the screen saved. */
    var view = ViewState()
    /** Whether [view] has been matched with the screen's saved state since this session began. */
    var viewAdopted = false
    var snack by mutableStateOf<Snack?>(null)
    var targets by mutableStateOf<ResolvedWellbeingTargets?>(null)
        private set

    private val mutex = Mutex()
    private var targetsJob: Job? = null

    fun resolveTargets(app: Context) {
        targetsJob?.cancel()
        targetsJob = scope.launch {
            val resolved = withContext(Dispatchers.IO) { resolveWellbeingTargets(app) }
            if (targets != resolved) targets = resolved
        }
    }

    suspend fun refresh(app: Context, repo: WellbeingRepository, forceRefresh: Boolean = false): Boolean = mutex.withLock {
        refreshLocked(app, repo, forceRefresh)
    }

    private suspend fun refreshLocked(app: Context, repo: WellbeingRepository, forceRefresh: Boolean = false): Boolean {
        if (!withContext(Dispatchers.IO) { repo.hasAccess() }) {
            load = Load.NoAccess
            return false
        }
        val before = load
        val latestDone = AtomicInteger(0)
        val latestTotal = AtomicInteger(0)
        var finished = false
        // A first read takes about a second: show the catch-up card only if it isn't done in a moment,
        // starting with whatever progress has already arrived.
        val slow = scope.launch {
            delay(250)
            if (!finished && load !is Load.Ready) {
                load = Load.Loading(latestDone.get(), latestTotal.get(), true)
            }
        }
        val data = try {
            repo.load(forceRefresh = forceRefresh) { done, total ->
                latestDone.set(done)
                latestTotal.set(total)
                scope.launch(Dispatchers.Main) {
                    if (!finished && load is Load.Loading) {
                        load = Load.Loading(latestDone.get(), latestTotal.get(), true)
                    }
                }
            }
        } finally {
            finished = true
            slow.cancel()
        }
        // From here on the summary is kept up to date about once a day, opened or not (set up once; see WellbeingCatchUp).
        if (data == null) {
            load = Load.NoAccess
            return false
        }
        withContext(Dispatchers.IO) { WellbeingCatchUp.schedule(app) }
        val (dailyGoalMin, hiddenApps) = withContext(Dispatchers.IO) {
            val goal = WellbeingPrefs.dailyGoalMinutes(app)
            val hidden = com.pixel.intelligentsearch.core.data.SettingsManager.storedPrefs(app)[
                com.pixel.intelligentsearch.core.data.SettingsManager.HIDDEN_APPS
            ]
            goal to hidden
        }
        val previousModel = (before as? Load.Ready)?.model
        val rawPeriod = view.period
        val lastToday = view.lastToday
        val sel = view.sel
        val leastFollowed = view.leastFollowed
        // Carry over historical caches, skip unchanged updates, and pre-warm the active period off the main thread.
        val updatedModel = withContext(Dispatchers.Default) {
            val is24 = DateFormat.is24HourFormat(app)
            val weekStart = firstDayOfWeek()
            // Today is always there to show, even before it has any record (just after midnight, or on a phone with none yet).
            val newHistory = History(
                data.days.withToday(data.today), data.today, data.nowMin, data.labels, is24, weekStart, data.zone,
                dailyGoalMin = dailyGoalMin,
                hiddenApps = hiddenApps
            )
            if (previousModel != null && previousModel.hasEquivalentHistory(newHistory)) {
                return@withContext null
            }
            val model = WellbeingModel(newHistory)
            if (previousModel != null) model.copyHistoricalCachesFrom(previousModel)
            val activePeriod = when {
                rawPeriod == null -> Period(Range.Day, model.today)
                lastToday != null && lastToday != model.today && rawPeriod.day == lastToday ->
                    Period(rawPeriod.range, model.today)
                rawPeriod.day.isAfter(model.today) || (rawPeriod.range == Range.Day && !model.h.has(rawPeriod.day)) ->
                    Period(Range.Day, model.today)
                else -> rawPeriod
            }
            val activeSel = if (activePeriod == rawPeriod) sel else null
            model.warm(activePeriod, sel = activeSel, leastFollowed = leastFollowed)
            model
        }
        if (updatedModel != null) {
            load = Load.Ready(updatedModel, fresh = before !is Load.Ready)
        }
        return true
    }

    fun launchRefresh(app: Context, repo: WellbeingRepository, forceRefresh: Boolean = false): Job =
        scope.launch { refresh(app, repo, forceRefresh = forceRefresh) }

    fun clearAndRefresh(app: Context, repo: WellbeingRepository) {
        scope.launch {
            mutex.withLock { repo.clearHistory() }
            // After Clear history: everything the phone still keeps is read again, then said so.
            if (refresh(app, repo)) {
                snack = Snack("Wellbeing history cleared. The days your phone still keeps are back.")
            }
        }
    }

    fun updateDailyGoal(app: Context, repo: WellbeingRepository, minutes: Int?) {
        val sanitized = WellbeingPrefs.sanitizeGoalMinutes(minutes)
        scope.launch {
            mutex.withLock {
                withContext(Dispatchers.IO) { WellbeingPrefs.setDailyGoalMinutes(app, sanitized) }
                val ready = load as? Load.Ready
                if (ready != null) {
                    val prev = ready.model
                    val rawPeriod = view.period
                    val sel = view.sel
                    val leastFollowed = view.leastFollowed
                    val updated = withContext(Dispatchers.Default) {
                        val h = prev.h
                        val nextHistory = History(
                            h.days, h.today, h.nowMin, h.labels, h.is24, h.weekStart, h.zone,
                            dailyGoalMin = sanitized,
                            hiddenApps = h.hiddenApps
                        )
                        WellbeingModel(nextHistory).also { m ->
                            m.copyHistoricalCachesFrom(prev)
                            val p = rawPeriod ?: Period(Range.Day, m.today)
                            m.warm(p, sel = sel, leastFollowed = leastFollowed)
                        }
                    }
                    load = Load.Ready(updated, fresh = false)
                } else {
                    refreshLocked(app, repo)
                }
            }
            snack = if (sanitized != null) {
                Snack("Daily screen time goal set to ${Fmt.dur(sanitized * 60)}.")
            } else {
                Snack("Daily screen time goal removed.")
            }
        }
    }
}

/**
 * The Wellbeing tab: screen time, unlocks, notifications and AI apps from the phone's own usage records, worked out
 * on the phone. Reads them when the page opens and each time it comes back to the front.
 */
@Composable
fun WellbeingPage(chrome: PageChrome, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val session = rememberTabsSession().wellbeing
    // The page's place (Day, Week or Month, the period, the scroll and the rest) is saved with the screen, so it comes
    // back when Android recreates the activity; within one session the session's own copy is kept as it is.
    val saved = rememberSaveable(saver = ViewState.Saver) { session.view }
    if (!session.viewAdopted) { session.view = saved; session.viewAdopted = true }
    val view = session.view
    val repo = remember(appContext) { WellbeingRepository(appContext) }
    val pageScope = rememberCoroutineScope()

    LifecycleResumeEffect(context, session, repo) {
        session.resolveTargets(appContext)
        val ticker = pageScope.launch {
            session.launchRefresh(appContext, repo).join()
            // While the page is open: read again as each minute turns, so today's numbers keep up with the phone (this
            // page is on screen too) and a new day shows as today just after midnight. Only what is new is read.
            while (true) {
                delay(60_000L - System.currentTimeMillis() % 60_000L + 1_000L)
                session.launchRefresh(appContext, repo).join()
            }
        }
        // The clock, the date or the time zone changed: "today" may be another day now.
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) { session.launchRefresh(appContext, repo, forceRefresh = true) }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_DATE_CHANGED)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        onPauseOrDispose {
            ticker.cancel()
            context.unregisterReceiver(receiver)
        }
    }

    val targets = session.targets
    val actions = remember(context, targets, session, repo) {
        val dwIntent = targets?.dwIntent
        val hasAppUsage = targets?.hasAppUsage == true
        WellbeingActions(
            grantAccess = {
                context.launch(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).setData("package:${context.packageName}".toUri()))
                    || context.launch(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            },
            // Digital Wellbeing (timers, Bedtime, Focus), where the card's limits are: the first of the phone's that
            // opens. With none, the card isn't shown, rather than a button that does nothing.
            openDigitalWellbeing = dwIntent?.let { intent -> { context.launch(Intent(intent)) } },
            // A timer for one app is set on the phone's own app-usage page; where there is none, in Digital Wellbeing,
            // and with neither the button isn't shown.
            openTimer = when {
                hasAppUsage ->
                    { pkg -> context.launch(Intent(Settings.ACTION_APP_USAGE_SETTINGS).putExtra(Intent.EXTRA_PACKAGE_NAME, pkg)) }
                else -> dwIntent?.let { intent -> { _: String -> context.launch(Intent(intent)) } }
            },
            openNotifications = { pkg -> context.launch(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, pkg)) },
            clearHistory = { session.clearAndRefresh(appContext, repo) },
            setDailyGoal = { minutes -> session.updateDailyGoal(appContext, repo, minutes) }
        )
    }
    WellbeingScreen(session.load, chrome, actions, modifier, view = view, snack = session.snack, onSnackDone = { session.snack = null })
}

private const val DW = "com.google.android.apps.wellbeing"
private const val DW_DASHBOARD = "com.google.android.apps.wellbeing.action.APP_USAGE_DASHBOARD"
private const val DW_HOME = "com.google.android.apps.wellbeing.action.HOME"
/** Samsung's Digital Wellbeing, which Galaxy phones have in place of Google's. */
private const val SAMSUNG_DW = "com.samsung.android.forest"

private fun resolveWellbeingTargets(context: Context): ResolvedWellbeingTargets {
    val dwIntent = digitalWellbeingIntent(context)
    val hasAppUsage = context.opens(
        Intent(Settings.ACTION_APP_USAGE_SETTINGS).putExtra(Intent.EXTRA_PACKAGE_NAME, context.packageName)
    )
    return ResolvedWellbeingTargets(dwIntent, hasAppUsage)
}

/**
 * The phone's Digital Wellbeing: Google's home, else its usage list, else Samsung's or Google's app as its icon opens
 * it; null when the phone has none of them.
 */
private fun digitalWellbeingIntent(context: Context): Intent? =
    sequenceOf(
        { Intent(DW_HOME).setPackage(DW) },
        { Intent(DW_DASHBOARD).setPackage(DW) },
        { context.packageManager.getLaunchIntentForPackage(SAMSUNG_DW) },
        { context.packageManager.getLaunchIntentForPackage(DW) }
    ).mapNotNull { runCatching(it).getOrNull() }.firstOrNull(context::opens)

/** Whether something on the phone opens [intent]. */
private fun Context.opens(intent: Intent): Boolean =
    runCatching { packageManager.resolveActivityCompat(intent) != null }.getOrDefault(false)

/**
 * The phone's first day of the week, as Digital Wellbeing uses it: the first-day setting in Settings > System >
 * Languages > Regional preferences (Android 14 and later, carried in the locale as "fw"), else the region's own (Sunday
 * in the US, Monday in most of Europe).
 */
private fun firstDayOfWeek(): DayOfWeek {
    val locale = Locale.getDefault(Locale.Category.FORMAT)
    when (locale.getUnicodeLocaleType("fw")) {
        "mon" -> return DayOfWeek.MONDAY; "tue" -> return DayOfWeek.TUESDAY; "wed" -> return DayOfWeek.WEDNESDAY
        "thu" -> return DayOfWeek.THURSDAY; "fri" -> return DayOfWeek.FRIDAY; "sat" -> return DayOfWeek.SATURDAY
        "sun" -> return DayOfWeek.SUNDAY
    }
    // ICU counts Sunday as 1 to Saturday as 7; java.time counts Monday as 1 to Sunday as 7.
    val icu = android.icu.util.Calendar.getInstance(android.icu.util.ULocale.forLocale(locale)).firstDayOfWeek
    return DayOfWeek.of((icu + 5) % 7 + 1)
}

/** Starts [intent]; false when nothing on the phone opens it. */
private fun Context.launch(intent: Intent): Boolean = try {
    startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
} catch (_: ActivityNotFoundException) { false } catch (_: SecurityException) { false }

private fun Map<java.time.LocalDate, com.pixel.intelligentsearch.core.wellbeing.DaySummary>.withToday(today: java.time.LocalDate) =
    if (containsKey(today)) this else this + (today to com.pixel.intelligentsearch.core.wellbeing.DaySummary.empty(today))
