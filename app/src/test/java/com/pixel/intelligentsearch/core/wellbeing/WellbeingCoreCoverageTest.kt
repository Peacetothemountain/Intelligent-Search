package com.pixel.intelligentsearch.core.wellbeing

import android.app.AppOpsManager
import android.app.job.JobScheduler
import android.content.Context
import android.os.Process
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.AppJob
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
class WellbeingCoreCoverageTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val utc: ZoneId = ZoneId.of("UTC")
    private val date: LocalDate = LocalDate.of(2026, 6, 15)
    private val yesterday: LocalDate = date.minusDays(1)
    private val tomorrow: LocalDate = date.plusDays(1)
    private val hourStarts: LongArray = WellbeingRepository.hourStarts(date, utc)
    private val dayStart: Long = hourStarts[0]
    private val dayEnd: Long = hourStarts[24]
    private val prevDayStart: Long = yesterday.atStartOfDay(utc).toInstant().toEpochMilli()

    @After
    fun tearDown() {
        WellbeingCatchUp.cancel(context)
        File(context.filesDir, HistoryStore.FILE_NAME).delete()
        shadowOf(context.getSystemService(AppOpsManager::class.java)).setMode(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(),
            context.packageName,
            AppOpsManager.MODE_IGNORED
        )
        runBlocking {
            WellbeingRepository(context).clearHistory()
        }
    }

    private fun at(d: LocalDate, hour: Int, minute: Int, second: Int = 0): Long =
        d.atTime(LocalTime.of(hour, minute, second)).atZone(utc).toInstant().toEpochMilli()

    private fun clockMin(d: LocalDate): (Long) -> Int {
        val midnight = d.atStartOfDay(utc).toInstant().toEpochMilli()
        val epochDay = d.toEpochDay()
        return { t ->
            if (t == midnight) 0 else Instant.ofEpochMilli(t).atZone(utc).let {
                ((it.toLocalDate().toEpochDay() - epochDay) * 1440 + it.toLocalTime().toSecondOfDay() / 60).toInt()
            }
        }
    }

    private fun appSession(
        pkg: String,
        from: Long,
        to: Long,
        className: String = "MainActivity",
        instance: Int = 1,
        screenOffAtEnd: Boolean = true
    ): List<UsageEvent> = buildList {
        add(UsageEvent(pkg, EventKind.RESUMED, from, className, instance))
        add(UsageEvent(pkg, EventKind.PAUSED, to, className, instance))
        add(UsageEvent(pkg, EventKind.STOPPED, to, className, instance))
        if (screenOffAtEnd) add(UsageEvent("", EventKind.SCREEN_OFF, to))
    }

    // --- DayCalculator: activity state machine ---

    @Test
    fun activityStateMachineCountsUntilStopAndTracksMultipleInstances() {
        val events = listOf(
            // Paused activity stays counted until STOPPED.
            UsageEvent("com.example.docs", EventKind.RESUMED, at(date, 9, 0), "Editor", 10),
            UsageEvent("com.example.docs", EventKind.PAUSED, at(date, 9, 5), "Editor", 10),
            // Second instance of same class opens before first stops.
            UsageEvent("com.example.docs", EventKind.RESUMED, at(date, 9, 6), "Editor", 11),
            UsageEvent("com.example.docs", EventKind.STOPPED, at(date, 9, 8), "Editor", 10),
            // Still showing via instance 11 until destroyed at 9:15.
            UsageEvent("com.example.docs", EventKind.ACTIVITY_DESTROYED, at(date, 9, 15), "Editor", 11)
        )

        val spans = DayCalculator.spans(events, dayStart, dayEnd, { true })
        assertEquals(1, spans.size)
        assertEquals("com.example.docs", spans[0].key)
        assertEquals(15 * 60_000L, spans[0].length)
    }

    @Test
    fun activityStateMachineWithoutInstanceIdsUsesClassNames() {
        val events = listOf(
            UsageEvent("com.example.mail", EventKind.RESUMED, at(date, 10, 0), "Inbox", 0),
            UsageEvent("com.example.mail", EventKind.RESUMED, at(date, 10, 4), "Compose", 0),
            UsageEvent("com.example.mail", EventKind.STOPPED, at(date, 10, 6), "Inbox", 0),
            UsageEvent("com.example.mail", EventKind.STOPPED, at(date, 10, 12), "Compose", 0)
        )

        val spans = DayCalculator.spans(events, dayStart, dayEnd, { true })
        assertEquals(1, spans.size)
        assertEquals(12 * 60_000L, spans[0].length)
    }

    @Test
    fun splitScreenCountsPerAppAndUnionOnceInTotal() {
        val events = listOf(
            UsageEvent("com.example.video", EventKind.RESUMED, at(date, 14, 0), "Player", 1),
            UsageEvent("com.example.chat", EventKind.RESUMED, at(date, 14, 5), "Thread", 2),
            UsageEvent("com.example.chat", EventKind.STOPPED, at(date, 14, 15), "Thread", 2),
            UsageEvent("com.example.video", EventKind.STOPPED, at(date, 14, 20), "Player", 1)
        )

        val summary = DayCalculator.compute(
            date = date,
            events = events,
            hourStarts = hourStarts,
            nowMs = dayEnd,
            eventsFromMs = dayStart,
            packageCounts = { true },
            clockMinute = clockMin(date)
        )

        assertEquals(20 * 60, summary.totalSec)
        assertEquals(20 * 60, summary.apps.getValue("com.example.video").totalSec)
        assertEquals(10 * 60, summary.apps.getValue("com.example.chat").totalSec)
        assertEquals(20 * 60, summary.hours[14])
        assertEquals(DayCalculator.RULES, summary.rules)
        assertEquals(4, DayCalculator.RULES)
        assertTrue(summary.complete)
    }

    @Test
    fun screenOffShutdownAndStartupCrashRecoveryCloseOpenApps() {
        val events = listOf(
            // Closed cleanly by SCREEN_OFF.
            UsageEvent("com.example.a", EventKind.RESUMED, at(date, 8, 0), "Main", 1),
            UsageEvent("", EventKind.SCREEN_OFF, at(date, 8, 10)),
            // Closed by SHUTDOWN at the last non-notification event before shutdown (9:05, not 9:40).
            UsageEvent("com.example.b", EventKind.RESUMED, at(date, 9, 0), "Main", 2),
            UsageEvent("com.example.b", EventKind.PAUSED, at(date, 9, 5), "Main", 2),
            UsageEvent("com.example.b", EventKind.NOTIFICATION, at(date, 9, 30)),
            UsageEvent("", EventKind.SHUTDOWN, at(date, 9, 40)),
            // Left open across a crash; closed by STARTUP at the last seen event before boot cluster (11:03).
            UsageEvent("com.example.c", EventKind.RESUMED, at(date, 11, 0), "Main", 3),
            UsageEvent("com.example.c", EventKind.PAUSED, at(date, 11, 3), "Main", 3),
            UsageEvent("", EventKind.STARTUP, at(date, 12, 0))
        )

        val spans = DayCalculator.spans(events, dayStart, dayEnd, { true })
        val byKey = spans.associate { it.key to it.length }
        assertEquals(10 * 60_000L, byKey["com.example.a"])
        assertEquals(5 * 60_000L, byKey["com.example.b"])
        assertEquals(3 * 60_000L, byKey["com.example.c"])
    }

    // --- DayCalculator: midnight rollover & notifications/unlocks ---

    @Test
    fun midnightRolloverMarksInUseAtMidnightAndCapturesPastMidnightEnd() {
        val events = listOf(
            // Opened before midnight, stopped at 00:20 today.
            UsageEvent("com.example.reader", EventKind.RESUMED, at(yesterday, 23, 45), "Book", 1),
            UsageEvent("com.example.reader", EventKind.STOPPED, at(date, 0, 20), "Book", 1),
            // Late-evening notification at 23:55 followed at 00:02 tomorrow.
            UsageEvent("com.example.chat", EventKind.NOTIFICATION, at(date, 23, 55)),
            // Still open across end-of-day midnight.
            UsageEvent("com.example.video", EventKind.RESUMED, at(date, 23, 50), "Player", 2),
            UsageEvent("com.example.chat", EventKind.RESUMED, at(tomorrow, 0, 2), "Thread", 3),
            UsageEvent("com.example.video", EventKind.STOPPED, at(tomorrow, 0, 10), "Player", 2)
        )

        val summary = DayCalculator.compute(
            date = date,
            events = events,
            hourStarts = hourStarts,
            nowMs = at(tomorrow, 0, 30),
            eventsFromMs = prevDayStart,
            packageCounts = { true },
            clockMinute = clockMin(date)
        )

        assertTrue(summary.inUseAtMidnight)
        assertNull(summary.firstUseMin)
        assertEquals("com.example.reader", summary.firstApp)
        assertEquals(1440, summary.lastUseMin)
        assertEquals(20 * 60, summary.apps.getValue("com.example.reader").totalSec)
        assertEquals(10 * 60, summary.apps.getValue("com.example.video").totalSec)
        assertEquals(1, summary.apps.getValue("com.example.chat").notifications)
        assertEquals(1, summary.apps.getValue("com.example.chat").followed)
        assertEquals(1, summary.notificationTotal)
    }

    @Test
    fun unlocksTrackPromptedOwnFirstAppAndExcludeReturnedApp() {
        val events = listOf(
            // Session before screen off: maps is left on screen when screen turns off.
            UsageEvent("com.example.maps", EventKind.RESUMED, at(date, 10, 0), "Map", 1),
            UsageEvent("", EventKind.SCREEN_OFF, at(date, 10, 5)),
            // Unlock #1: no notification; maps comes back automatically -> must NOT count as firstAfterOwnUnlock.
            UsageEvent("", EventKind.SCREEN_ON, at(date, 10, 10)),
            UsageEvent("", EventKind.KEYGUARD_HIDDEN, at(date, 10, 10, 2)),
            UsageEvent("com.example.maps", EventKind.RESUMED, at(date, 10, 10, 4), "Map", 1),
            UsageEvent("com.example.maps", EventKind.STOPPED, at(date, 10, 12), "Map", 1),
            UsageEvent("", EventKind.SCREEN_OFF, at(date, 10, 13)),
            // Unlock #2: prompted by notification 20s before screen on.
            UsageEvent("com.example.chat", EventKind.NOTIFICATION, at(date, 11, 0)),
            UsageEvent("", EventKind.SCREEN_ON, at(date, 11, 0, 20)),
            UsageEvent("", EventKind.KEYGUARD_HIDDEN, at(date, 11, 0, 22)),
            UsageEvent("com.example.chat", EventKind.RESUMED, at(date, 11, 0, 25), "Inbox", 2),
            // Notification while chat is already in front -> NOT counted as followed.
            UsageEvent("com.example.chat", EventKind.NOTIFICATION, at(date, 11, 1)),
            UsageEvent("com.example.chat", EventKind.STOPPED, at(date, 11, 5), "Inbox", 2),
            UsageEvent("", EventKind.SCREEN_OFF, at(date, 11, 6)),
            // Unlock #3: unprompted, user opens notes within 15s (and notes wasn't showing at screen off).
            UsageEvent("", EventKind.SCREEN_ON, at(date, 12, 0)),
            UsageEvent("", EventKind.KEYGUARD_HIDDEN, at(date, 12, 0, 2)),
            UsageEvent("com.example.notes", EventKind.RESUMED, at(date, 12, 0, 6), "List", 3),
            UsageEvent("com.example.notes", EventKind.STOPPED, at(date, 12, 20), "List", 3)
        )

        val summary = DayCalculator.compute(
            date = date,
            events = events,
            hourStarts = hourStarts,
            nowMs = dayEnd,
            eventsFromMs = dayStart,
            packageCounts = { true },
            clockMinute = clockMin(date)
        )

        assertEquals(3, summary.unlockTotal)
        assertEquals(1, summary.unlocksAfterNotification)
        assertEquals(mapOf("com.example.notes" to 1), summary.firstAfterOwnUnlock)
        assertEquals(2, summary.apps.getValue("com.example.chat").notifications)
        assertEquals(1, summary.apps.getValue("com.example.chat").followed)
        assertEquals(1, summary.apps.getValue("com.example.notes").over15)
    }

    @Test
    fun sessionMergingRespects30SecondThreshold() {
        val events = listOf(
            // Two stretches 20s apart -> merged into 1 open.
            UsageEvent("com.example.app", EventKind.RESUMED, at(date, 9, 0, 0), "A", 1),
            UsageEvent("com.example.app", EventKind.STOPPED, at(date, 9, 1, 0), "A", 1),
            UsageEvent("com.example.app", EventKind.RESUMED, at(date, 9, 1, 20), "A", 2),
            UsageEvent("com.example.app", EventKind.STOPPED, at(date, 9, 2, 0), "A", 2),
            // Next stretch 45s later -> separate open.
            UsageEvent("com.example.app", EventKind.RESUMED, at(date, 9, 2, 45), "A", 3),
            UsageEvent("com.example.app", EventKind.STOPPED, at(date, 9, 3, 45), "A", 3)
        )

        val summary = DayCalculator.compute(
            date = date,
            events = events,
            hourStarts = hourStarts,
            nowMs = dayEnd,
            eventsFromMs = dayStart,
            packageCounts = { true },
            clockMinute = clockMin(date)
        )

        val appDay = summary.apps.getValue("com.example.app")
        assertEquals(2, appDay.opens)
        assertEquals(120, appDay.longestSec)
        assertEquals(160, appDay.totalSec)
    }

    // --- Attribution & Gemini ---

    @Test
    fun geminiActivitiesInsideGoogleAppAttributeToGemini() {
        assertTrue(Attribution.isGeminiActivity(Attribution.GOOGLE_APP, "com.google.android.apps.search.assistant.Main"))
        assertTrue(Attribution.isGeminiActivity(Attribution.GOOGLE_APP, "com.google.android.apps.search.robin.FloatyActivity"))
        assertTrue(Attribution.isGeminiActivity(Attribution.GOOGLE_APP, "com.google.BARD.Overlay"))
        assertFalse(Attribution.isGeminiActivity(Attribution.GOOGLE_APP, "com.google.android.apps.search.SearchActivity"))
        assertFalse(Attribution.isGeminiActivity("com.example.other", "com.example.robin.Main"))
        assertFalse(Attribution.isGeminiActivity(Attribution.GOOGLE_APP, null))

        val robinEvent = UsageEvent(Attribution.GOOGLE_APP, EventKind.RESUMED, at(date, 10, 0), "x.robin.FloatyActivity", 1)
        val searchEvent = UsageEvent(Attribution.GOOGLE_APP, EventKind.RESUMED, at(date, 10, 10), "x.SearchActivity", 2)
        assertEquals(Attribution.GEMINI, Attribution.keyOf(robinEvent))
        assertEquals(Attribution.GOOGLE_APP, Attribution.keyOf(searchEvent))

        assertTrue(Attribution.counts(Attribution.GEMINI) { it == Attribution.GOOGLE_APP })
        assertTrue(Attribution.counts(Attribution.GEMINI) { it == Attribution.GEMINI })
        assertFalse(Attribution.counts(Attribution.GEMINI) { it == "com.other" })

        val events = listOf(
            robinEvent,
            UsageEvent(Attribution.GOOGLE_APP, EventKind.STOPPED, at(date, 10, 6), "x.robin.FloatyActivity", 1),
            searchEvent,
            UsageEvent(Attribution.GOOGLE_APP, EventKind.STOPPED, at(date, 10, 14), "x.SearchActivity", 2)
        )
        val summary = DayCalculator.compute(
            date = date,
            events = events,
            hourStarts = hourStarts,
            nowMs = dayEnd,
            eventsFromMs = dayStart,
            packageCounts = { it == Attribution.GOOGLE_APP },
            clockMinute = clockMin(date)
        )

        assertEquals(6 * 60, summary.apps.getValue(Attribution.GEMINI).totalSec)
        assertEquals(4 * 60, summary.apps.getValue(Attribution.GOOGLE_APP).totalSec)
        assertEquals(10 * 60, summary.totalSec)
    }

    // --- DayCalculator: overnight sleep & pickups (RULES=4) ---

    @Test
    fun overnightSleepBridgesEveningAndMorningSleepInPickupsAndCountsNotificationsWhileDown() {
        val events = buildList {
            // Put phone down at 9:30 PM yesterday.
            addAll(appSession("com.example.video", at(yesterday, 21, 0), at(yesterday, 21, 30)))
            // Brief 2-min evening pickup at 10:45 PM (1h15m after 9:30 PM, within EVENING_MS=3h before midnight).
            addAll(appSession("com.example.chat", at(yesterday, 22, 45), at(yesterday, 22, 47)))
            // Notifications received overnight after midnight while down.
            add(UsageEvent("com.example.chat", EventKind.NOTIFICATION, at(date, 2, 15)))
            add(UsageEvent("com.example.mail", EventKind.NOTIFICATION, at(date, 5, 30)))
            // Brief 3-min morning check at 7:00 AM, followed by 2h30m more rest until 9:33 AM (before noon).
            addAll(appSession("com.example.mail", at(date, 7, 0), at(date, 7, 3)))
            // Real wake-up use at 9:33 AM.
            addAll(appSession("com.example.maps", at(date, 9, 33), at(date, 9, 50)))
        }

        val summary = DayCalculator.compute(
            date = date,
            events = events,
            hourStarts = hourStarts,
            nowMs = dayEnd,
            eventsFromMs = prevDayStart,
            packageCounts = { true },
            clockMinute = clockMin(date)
        )

        assertEquals(-150, summary.phoneDownStartMin)
        assertEquals(9 * 60 + 33, summary.firstUseMin)
        assertEquals("com.example.maps", summary.firstApp)
        assertEquals(12 * 60 + 3, summary.phoneDownLenMin)
        assertEquals(2, summary.nightPickups)
        assertEquals(5 * 60, summary.nightUseSec)
        assertEquals(2, summary.notificationsWhileDown)
    }

    // --- DayCalculator: orphan & edge events ---

    @Test
    fun orphanPauseAndStopRespectEventsFromMsAndFirstDark() {
        // When events begin at window start, an orphan PAUSED/STOPPED means the app was already open at startMs.
        val orphanFromStart = listOf(
            UsageEvent("com.example.reader", EventKind.PAUSED, at(date, 0, 8), "Main", 1),
            UsageEvent("com.example.reader", EventKind.STOPPED, at(date, 0, 12), "Main", 1)
        )
        val spansStart = DayCalculator.spans(orphanFromStart, dayStart, dayEnd, { true }, eventsFromMs = dayStart)
        assertEquals(1, spansStart.size)
        assertEquals(12 * 60_000L, spansStart[0].length)

        // When events begin a full day earlier, an orphan PAUSED/STOPPED is ignored (would have had a RESUMED).
        val spansFromEarlier = DayCalculator.spans(orphanFromStart, dayStart, dayEnd, { true }, eventsFromMs = prevDayStart)
        assertTrue(spansFromEarlier.isEmpty())

        // Orphan STOPPED after SCREEN_OFF caps at firstDark.
        val orphanAfterDark = listOf(
            UsageEvent("", EventKind.SCREEN_OFF, at(date, 0, 5)),
            UsageEvent("com.example.reader", EventKind.STOPPED, at(date, 0, 20), "Main", 1)
        )
        val spansDarkCapped = DayCalculator.spans(orphanAfterDark, dayStart, dayEnd, { true }, eventsFromMs = dayStart)
        assertEquals(1, spansDarkCapped.size)
        assertEquals(5 * 60_000L, spansDarkCapped[0].length)
    }

    @Test
    fun orphanPauseBeforeMidnightTriggersExactDayFallbackInCompute() {
        // Orphan PAUSED at prevDayStart + 30m crosses midnight; wideFrom has fromStartWide=true while dayStart has fromStartDay=false.
        val events = listOf(
            UsageEvent("com.example.ghost", EventKind.PAUSED, at(yesterday, 0, 30), "Ghost", 1),
            UsageEvent("com.example.real", EventKind.RESUMED, at(date, 8, 0), "Main", 2),
            UsageEvent("com.example.real", EventKind.STOPPED, at(date, 8, 10), "Main", 2)
        )

        val summary = DayCalculator.compute(
            date = date,
            events = events,
            hourStarts = hourStarts,
            nowMs = dayEnd,
            eventsFromMs = prevDayStart,
            packageCounts = { true },
            clockMinute = clockMin(date)
        )

        assertFalse("orphan pre-midnight pause must not bleed into today", summary.apps.containsKey("com.example.ghost"))
        assertEquals(10 * 60, summary.totalSec)
        assertEquals(10 * 60, summary.apps.getValue("com.example.real").totalSec)
    }

    @Test
    fun daySummaryEmptyAndNotWholePreserveInvariants() {
        val empty = DaySummary.empty(date)
        assertEquals(date, empty.date)
        assertEquals(0, empty.totalSec)
        assertEquals(0, empty.unlockTotal)
        assertEquals(0, empty.notificationTotal)
        assertFalse(empty.complete)

        val full = sampleCompleteDay(date, totalSec = 1800)
        val partial = full.notWhole()
        assertFalse(partial.complete)
        assertEquals(full.totalSec, partial.totalSec)
        assertEquals(full.phoneDownLenMin, partial.phoneDownLenMin)
        assertEquals(full.nightPickups, partial.nightPickups)
        assertEquals(full.longestOnEndMin, partial.longestOnEndMin)
        assertEquals(full.awayEndMin, partial.awayEndMin)
        assertEquals(full.rules, partial.rules)
    }

    // --- HistoryStore ---

    @Test
    fun historyStoreEmptyMissingFileReturnsDefaults() {
        val store = HistoryStore(File(tempFolder.root, "missing_history.json"))
        val contents = store.read()
        assertTrue(contents.days.isEmpty())
        assertTrue(contents.labels.isEmpty())
        assertFalse(contents.changed)
        assertEquals(HistoryStore.VERSION, contents.version)
    }

    @Test
    fun historyStoreSaveLoadRoundTripExcludesTodayAndIncompleteAndPrunesUnusedLabels() {
        val file = File(tempFolder.root, HistoryStore.FILE_NAME)
        val store = HistoryStore(file)
        val today = LocalDate.of(2026, 6, 15)
        val pastComplete = sampleCompleteDay(today.minusDays(1), totalSec = 3600)
        val pastIncomplete = sampleCompleteDay(today.minusDays(2), totalSec = 900).notWhole()
        val todayComplete = sampleCompleteDay(today, totalSec = 1200)
        val futureComplete = sampleCompleteDay(today.plusDays(1), totalSec = 600)

        val labels = mapOf(
            "com.example.maps" to "Maps",
            "com.example.chat" to "Chat",
            "com.example.unused" to "Unused App"
        )
        store.write(listOf(pastComplete, pastIncomplete, todayComplete, futureComplete), labels, today)

        val read = store.read()
        assertFalse(read.changed)
        assertEquals(HistoryStore.VERSION, read.version)
        assertEquals(setOf(today.minusDays(1), today.plusDays(1)), read.days.keys)
        assertEquals(mapOf("com.example.maps" to "Maps", "com.example.chat" to "Chat"), read.labels)

        val restored = read.days.getValue(today.minusDays(1))
        assertEquals(pastComplete.totalSec, restored.totalSec)
        assertArrayEquals(pastComplete.hours, restored.hours)
        assertArrayEquals(pastComplete.unlocks, restored.unlocks)
        assertArrayEquals(pastComplete.notifications, restored.notifications)
        assertEquals(pastComplete.unlocksAfterNotification, restored.unlocksAfterNotification)
        assertEquals(pastComplete.firstAfterOwnUnlock, restored.firstAfterOwnUnlock)
        assertEquals(pastComplete.firstUseMin, restored.firstUseMin)
        assertEquals(pastComplete.firstApp, restored.firstApp)
        assertEquals(pastComplete.lastUseMin, restored.lastUseMin)
        assertEquals(pastComplete.phoneDownStartMin, restored.phoneDownStartMin)
        assertEquals(pastComplete.phoneDownLenMin, restored.phoneDownLenMin)
        assertEquals(pastComplete.awayStartMin, restored.awayStartMin)
        assertEquals(pastComplete.awayLenMin, restored.awayLenMin)
        assertEquals(pastComplete.awayEndMin, restored.awayEndMin)
        assertEquals(pastComplete.notificationsWhileDown, restored.notificationsWhileDown)
        assertEquals(pastComplete.nightPickups, restored.nightPickups)
        assertEquals(pastComplete.nightUseSec, restored.nightUseSec)
        assertEquals(pastComplete.longestOnStartMin, restored.longestOnStartMin)
        assertEquals(pastComplete.longestOnLenMin, restored.longestOnLenMin)
        assertEquals(pastComplete.longestOnEndMin, restored.longestOnEndMin)
        assertEquals(pastComplete.rules, restored.rules)
        assertTrue(restored.complete)

        val restoredApp = restored.apps.getValue("com.example.maps")
        assertEquals(2400, restoredApp.totalSec)
        assertEquals(3, restoredApp.opens)
        assertEquals(1200, restoredApp.longestSec)
        assertEquals(1, restoredApp.over15)
        assertEquals(2, restoredApp.notifications)
        assertEquals(1, restoredApp.followed)
        assertEquals(2400, restoredApp.hours[9])
    }

    @Test
    fun historyStoreCapsAt400MostRecentDays() {
        val file = File(tempFolder.root, HistoryStore.FILE_NAME)
        val store = HistoryStore(file)
        val today = LocalDate.of(2026, 6, 15)
        val days = (1..425).map { offset ->
            sampleCompleteDay(today.minusDays(offset.toLong()), totalSec = offset * 10)
        }

        store.write(days, mapOf("com.example.maps" to "Maps"), today)
        val read = store.read()

        assertEquals(HistoryStore.KEEP_DAYS, read.days.size)
        assertEquals(400, HistoryStore.KEEP_DAYS)
        assertTrue(read.days.containsKey(today.minusDays(1)))
        assertTrue(read.days.containsKey(today.minusDays(400)))
        assertFalse(read.days.containsKey(today.minusDays(401)))
    }

    @Test
    fun historyStoreQuarantinesUnreadableAndTruncatedJsonAndClearRemovesAsides() {
        val dir = tempFolder.newFolder("corrupt_store")
        val file = File(dir, HistoryStore.FILE_NAME)
        file.writeText("{ \"v\": 2, \"days\": [ { truncated")

        val store = HistoryStore(file)
        val read = store.read()

        assertTrue(read.days.isEmpty())
        assertTrue(read.labels.isEmpty())
        assertFalse(file.exists())
        val asides = dir.listFiles()?.filter { it.name.contains(".unreadable-") }.orEmpty()
        assertEquals(1, asides.size)

        // Writing new data after quarantine works cleanly.
        val today = LocalDate.of(2026, 6, 15)
        store.write(listOf(sampleCompleteDay(today.minusDays(1), 600)), mapOf("com.example.maps" to "Maps"), today)
        assertEquals(1, store.read().days.size)

        // clear() deletes both active file and unreadable aside copies.
        store.clear()
        assertFalse(file.exists())
        assertTrue(dir.listFiles().orEmpty().none { it.name.contains(".unreadable-") })
    }

    @Test
    fun historyStoreSalvagesGoodDaysFromPartiallyDamagedJson() {
        val dir = tempFolder.newFolder("damaged_store")
        val file = File(dir, HistoryStore.FILE_NAME)
        val goodDay = HistoryStore.toJson(sampleCompleteDay(LocalDate.of(2026, 6, 10), 1500))
        val raw = """
            {
              "v": 2,
              "labels": {"com.example.maps": "Maps", "com.example.empty": ""},
              "days": [
                $goodDay,
                {"d": "not-a-valid-date", "t": 100},
                "not-an-object"
              ]
            }
        """.trimIndent()
        file.writeText(raw)

        val store = HistoryStore(file)
        val read = store.read()

        assertTrue(read.changed)
        assertEquals(1, read.days.size)
        assertNotNull(read.days[LocalDate.of(2026, 6, 10)])
        assertEquals(mapOf("com.example.maps" to "Maps"), read.labels)
        val damagedCopies = dir.listFiles()?.filter { it.name.contains(".damaged-") }.orEmpty()
        assertEquals(1, damagedCopies.size)
    }

    // --- WellbeingCatchUp & AiApps ---

    @Test
    fun wellbeingCatchUpScheduleCancelAndSyncScheduleFollowAccessAndHistoryFile() {
        val scheduler = context.getSystemService(JobScheduler::class.java)
        val historyFile = File(context.filesDir, HistoryStore.FILE_NAME)
        val appOps = shadowOf(context.getSystemService(AppOpsManager::class.java))

        // Direct schedule and cancel.
        WellbeingCatchUp.schedule(context)
        assertTrue(AppJob.WELLBEING_CATCH_UP.isPending(context))
        val jobInfo = requireNotNull(scheduler.getPendingJob(AppJob.WELLBEING_CATCH_UP.id))
        assertTrue(jobInfo.isPeriodic)
        assertTrue(jobInfo.isRequireBatteryNotLow)

        // syncSchedule without Usage Access cancels existing job even if history exists.
        historyFile.writeText("{}")
        appOps.setMode(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName, AppOpsManager.MODE_IGNORED)
        WellbeingCatchUp.syncSchedule(context)
        assertFalse(AppJob.WELLBEING_CATCH_UP.isPending(context))

        // syncSchedule with Usage Access but without history file does not schedule.
        historyFile.delete()
        appOps.setMode(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName, AppOpsManager.MODE_ALLOWED)
        WellbeingCatchUp.syncSchedule(context)
        assertFalse(AppJob.WELLBEING_CATCH_UP.isPending(context))

        // syncSchedule with Usage Access and history file schedules the catch-up job.
        historyFile.writeText("{}")
        WellbeingCatchUp.syncSchedule(context)
        assertTrue(AppJob.WELLBEING_CATCH_UP.isPending(context))

        // run() without Usage Access self-cancels cleanly without throwing.
        appOps.setMode(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName, AppOpsManager.MODE_IGNORED)
        runBlocking { WellbeingCatchUp.run(context) }
        assertFalse(AppJob.WELLBEING_CATCH_UP.isPending(context))
    }

    @Test
    fun aiAppsClassifiesAssistantsAndCompanionsAndExcludesRegularApps() {
        assertEquals(AiApps.assistants.keys + AiApps.companions.keys, AiApps.all)
        assertTrue((AiApps.assistants.keys intersect AiApps.companions.keys).isEmpty())

        assertTrue(AiApps.isAi("com.openai.chatgpt"))
        assertTrue(AiApps.isAi(Attribution.GEMINI))
        assertTrue(AiApps.isAi("com.anthropic.claude"))
        assertTrue(AiApps.isAi("ai.perplexity.app.android"))
        assertTrue(AiApps.isAi("com.microsoft.copilot"))
        assertTrue(AiApps.isAi("ai.character.app"))
        assertTrue(AiApps.isAi("ai.replika.app"))

        assertFalse(AiApps.isAi(Attribution.GOOGLE_APP))
        assertFalse(AiApps.isAi("com.android.chrome"))
        assertFalse(AiApps.isAi(""))

        for (pkg in AiApps.all) {
            assertTrue("expected $pkg to be classified as AI", AiApps.isAi(pkg))
            val label = AiApps.assistants[pkg] ?: AiApps.companions[pkg]
            assertTrue("expected non-blank label for $pkg", !label.isNullOrBlank())
        }
    }

    private fun sampleCompleteDay(d: LocalDate, totalSec: Int): DaySummary {
        val hours = IntArray(24).apply { this[9] = totalSec }
        val unlocks = IntArray(24).apply { this[8] = 2; this[9] = 3 }
        val notifications = IntArray(24).apply { this[9] = 2 }
        val mapsHours = IntArray(24).apply { this[9] = 2400 }
        return DaySummary(
            date = d,
            totalSec = totalSec,
            hours = hours,
            unlocks = unlocks,
            notifications = notifications,
            apps = mapOf(
                "com.example.maps" to AppDay(
                    totalSec = 2400,
                    hours = mapsHours,
                    opens = 3,
                    longestSec = 1200,
                    over15 = 1,
                    notifications = 2,
                    followed = 1
                )
            ),
            unlocksAfterNotification = 1,
            firstAfterOwnUnlock = mapOf("com.example.maps" to 2),
            firstUseMin = 8 * 60 + 15,
            firstApp = "com.example.chat",
            lastUseMin = 22 * 60 + 40,
            phoneDownStartMin = -75,
            awayStartMin = 13 * 60,
            awayLenMin = 120,
            notificationsWhileDown = 3,
            complete = true,
            inUseAtMidnight = false,
            phoneDownLenMin = 570,
            nightPickups = 1,
            nightUseSec = 90,
            longestOnStartMin = 9 * 60,
            longestOnLenMin = 40,
            rules = DayCalculator.RULES,
            longestOnEndMin = 9 * 60 + 40,
            awayEndMin = 15 * 60
        )
    }
}
