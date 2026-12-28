package com.pixel.intelligentsearch.feature.tabs

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.core.wellbeing.AppDay
import com.pixel.intelligentsearch.core.wellbeing.DaySummary
import com.pixel.intelligentsearch.core.wellbeing.WellbeingPrefs
import com.pixel.intelligentsearch.feature.tabs.gallery.BUILT_IN_LOOKS
import com.pixel.intelligentsearch.feature.tabs.gallery.BarColors
import com.pixel.intelligentsearch.feature.tabs.gallery.BarShape
import com.pixel.intelligentsearch.feature.tabs.gallery.ColorModeFilter
import com.pixel.intelligentsearch.feature.tabs.gallery.Design
import com.pixel.intelligentsearch.feature.tabs.gallery.DesignFilter
import com.pixel.intelligentsearch.feature.tabs.gallery.FAN_ORDER
import com.pixel.intelligentsearch.feature.tabs.gallery.GalleryDisk
import com.pixel.intelligentsearch.feature.tabs.gallery.GalleryFilterState
import com.pixel.intelligentsearch.feature.tabs.gallery.GalleryKept
import com.pixel.intelligentsearch.feature.tabs.gallery.GalleryLive
import com.pixel.intelligentsearch.feature.tabs.gallery.GalleryLookCardExport
import com.pixel.intelligentsearch.feature.tabs.gallery.GalleryQrCode
import com.pixel.intelligentsearch.feature.tabs.gallery.GalleryState
import com.pixel.intelligentsearch.feature.tabs.gallery.IconAccents
import com.pixel.intelligentsearch.feature.tabs.gallery.LookCode
import com.pixel.intelligentsearch.feature.tabs.gallery.MAX_SAVED_LOOKS
import com.pixel.intelligentsearch.feature.tabs.gallery.PreviewPill
import com.pixel.intelligentsearch.feature.tabs.gallery.SurfaceToneFilter
import com.pixel.intelligentsearch.feature.tabs.gallery.barHeight
import com.pixel.intelligentsearch.feature.tabs.gallery.fanLook
import com.pixel.intelligentsearch.feature.tabs.gallery.of
import com.pixel.intelligentsearch.feature.tabs.gallery.weekLabel
import com.pixel.intelligentsearch.feature.tabs.ui.Symbols
import com.pixel.intelligentsearch.feature.tabs.wellbeing.model.Fmt
import com.pixel.intelligentsearch.feature.tabs.wellbeing.model.Glyph
import com.pixel.intelligentsearch.feature.tabs.wellbeing.model.History
import com.pixel.intelligentsearch.feature.tabs.wellbeing.model.Period
import com.pixel.intelligentsearch.feature.tabs.wellbeing.model.Range
import com.pixel.intelligentsearch.feature.tabs.wellbeing.model.WellbeingModel
import com.pixel.intelligentsearch.feature.tabs.wellbeing.ui.HeatmapLevel
import com.pixel.intelligentsearch.feature.tabs.wellbeing.ui.monthHeatmapLevel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.time.DayOfWeek
import java.time.LocalDate
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GalleryAndWellbeingWave5UxTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val today: LocalDate = LocalDate.of(2026, 10, 21) // Wednesday

    @Before
    fun setUp() {
        GalleryLive.prefs(context).edit(commit = true) { clear() }
        context.getSharedPreferences("wellbeing", Context.MODE_PRIVATE).edit(commit = true) { clear() }
    }

    @After
    fun tearDown() {
        GalleryLive.prefs(context).edit(commit = true) { clear() }
        context.getSharedPreferences("wellbeing", Context.MODE_PRIVATE).edit(commit = true) { clear() }
    }

    // ------------------------------------------------------------------ Gallery filtering & search

    @Test
    fun galleryMultiFacetFilteringPartitionsAndCombinesCleanly() {
        val catalog = FAN_ORDER.map { fanLook(it) }
        assertEquals(40, catalog.size)

        val dynamic = GalleryFilterState(colorMode = ColorModeFilter.Dynamic).filterLooks(catalog)
        val fixed = GalleryFilterState(colorMode = ColorModeFilter.Fixed).filterLooks(catalog)
        assertTrue(dynamic.isNotEmpty())
        assertTrue(fixed.isNotEmpty())
        assertEquals(catalog.size, dynamic.size + fixed.size)
        assertTrue(dynamic.all { it.dyn })
        assertTrue(fixed.all { !it.dyn })

        val systemLooks = GalleryFilterState(design = DesignFilter.System).filterLooks(catalog)
        val materialLooks = GalleryFilterState(design = DesignFilter.Material).filterLooks(catalog)
        assertEquals(catalog.size, systemLooks.size + materialLooks.size)
        assertTrue(systemLooks.all { it.hero == Design.SYSTEM })
        assertTrue(materialLooks.all { it.hero == Design.MATERIAL })

        val darkLooks = GalleryFilterState(surfaceTone = SurfaceToneFilter.Dark).filterLooks(catalog)
        val lightLooks = GalleryFilterState(surfaceTone = SurfaceToneFilter.Light).filterLooks(catalog)
        val glassLooks = GalleryFilterState(surfaceTone = SurfaceToneFilter.Glass).filterLooks(catalog)
        assertTrue(darkLooks.any { it.id == "ink" } && darkLooks.any { it.id == "neon" })
        assertTrue(lightLooks.any { it.id == "paper" } && lightLooks.any { it.id == "pastel" })
        assertTrue(glassLooks.any { it.id == "glass" } && glassLooks.any { it.id == "bare" })

        val combined = GalleryFilterState(
            colorMode = ColorModeFilter.Fixed,
            surfaceTone = SurfaceToneFilter.Dark,
            design = DesignFilter.Material
        ).filterLooks(catalog)
        assertTrue(combined.any { it.id == "neon" })
        assertTrue(combined.any { it.id == "ember" })
        assertTrue(combined.none { it.id == "ink" }) // Dynamic + System
        assertTrue(combined.none { it.id == "pastel" }) // Light
    }

    @Test
    fun gallerySearchMatchesNamesDescriptionsTagsSeasonsAndFacets() {
        val catalog = FAN_ORDER.map { fanLook(it) }

        val byNameAndDesc = GalleryFilterState(query = "violet neon").filterLooks(catalog)
        assertEquals(listOf("neon"), byNameAndDesc.map { it.id })

        val byDescKeyword = GalleryFilterState(query = "cherry").filterLooks(catalog)
        assertEquals(listOf("bloom"), byDescKeyword.map { it.id })

        val bySeason = GalleryFilterState(query = "winter").filterLooks(catalog)
        assertTrue(bySeason.any { it.id == "frost" })
        assertTrue(bySeason.any { it.id == "aurora" })

        val byFacetWords = GalleryFilterState(query = "glass dynamic").filterLooks(catalog)
        assertTrue(byFacetWords.isNotEmpty())
        assertTrue(byFacetWords.all { it.dyn && GalleryFilterState.isGlassTone(it) })

        val cleared = GalleryFilterState(query = "   ").filterLooks(catalog)
        assertEquals(catalog.size, cleared.size)
    }

    @Test
    fun barHeightRespectsDesignOverride() {
        val ink = BUILT_IN_LOOKS.first { it.id == "ink" }
        assertEquals(Design.SYSTEM, ink.hero)
        val systemH = barHeight(ink, Design.SYSTEM)
        val materialH = barHeight(ink, Design.MATERIAL)
        assertNotEquals(systemH, materialH)
        assertEquals(barHeight(ink), systemH)
    }

    // ------------------------------------------------------------------ Saved-look cap >= 20 & reordering

    @Test
    fun savedLookCapIsAtLeast20AndPersistsAndReordersCleanly() {
        assertTrue("Saved-look cap must be >= 20", MAX_SAVED_LOOKS >= 20)
        assertEquals(24, MAX_SAVED_LOOKS)

        val state = GalleryState(today)
        val sourceLooks = BUILT_IN_LOOKS.take(MAX_SAVED_LOOKS)
        sourceLooks.forEachIndexed { idx, look ->
            assertFalse("Should not be full at $idx", state.savedFull)
            state.store(look, "Saved ${idx + 1}")
        }
        assertTrue("Should be full at $MAX_SAVED_LOOKS", state.savedFull)
        assertEquals(MAX_SAVED_LOOKS, state.saved.size)

        // Reorder saved looks by index and by ID.
        val firstId = state.saved[0].id
        val secondId = state.saved[1].id
        assertTrue(state.moveSaved(0, 2))
        assertEquals(secondId, state.saved[0].id)
        assertEquals(firstId, state.saved[2].id)
        assertTrue(state.moveSavedById(firstId, -1))
        assertEquals(firstId, state.saved[1].id)
        assertFalse(state.moveSaved(0, 0))
        assertFalse(state.moveSaved(-1, 2))

        // GalleryDisk must round-trip all 24 saved looks without truncating at 5.
        val prefs = GalleryLive.prefs(context)
        val json = GalleryDisk.json(GalleryKept(null, null, state.saved.toList(), seq = MAX_SAVED_LOOKS, row = 5))
        GalleryDisk.put(prefs, json)
        val readBack = GalleryDisk.read(prefs)
        assertNotNull(readBack)
        assertEquals(MAX_SAVED_LOOKS, readBack!!.saved.size)
        assertEquals(state.saved.map { it.id }, readBack.saved.map { it.id })
    }

    // ------------------------------------------------------------------ Pure-Kotlin QR encoder & Look Card

    @Test
    fun qrCodeEncoderProducesValidSpecMatricesForLookCodes() {
        val samplePayloads = buildList {
            add("IS2.TEST")
            BUILT_IN_LOOKS.take(6).forEach { add(LookCode.encode(it)) }
            add(LookCode.encode(BUILT_IN_LOOKS.first { it.id == "neon" }))
            add("IS2." + "A".repeat(320)) // Forces higher QR version (v11..v20)
        }

        for (payload in samplePayloads) {
            val matrix = GalleryQrCode.encode(payload)
            assertNotNull("Payload of length ${payload.length} must encode", matrix)
            val m = matrix!!
            assertTrue("QR version must be 1..20", m.version in 1..20)
            assertEquals("QR dimension must equal 17 + 4 * version", 17 + 4 * m.version, m.size)

            // Determinism check
            val second = GalleryQrCode.encode(payload)!!
            assertEquals(m.size, second.size)
            for (r in 0 until m.size) {
                for (c in 0 until m.size) {
                    assertEquals(m[r, c], second[r, c])
                }
            }

            // Three 7x7 finder patterns at (row=0,col=0), (row=0,col=size-7), (row=size-7,col=0)
            assertFinderPattern(m, 0, 0)
            assertFinderPattern(m, 0, m.size - 7)
            assertFinderPattern(m, m.size - 7, 0)

            // Alternating timing patterns on row 6 and col 6 between finders
            for (i in 8 until m.size - 8) {
                val expected = (i % 2 == 0)
                assertEquals("Horizontal timing at (6, $i)", expected, m[6, i])
                assertEquals("Vertical timing at ($i, 6)", expected, m[i, 6])
            }

            // Fixed dark module at (row = 4 * version + 9, col = 8)
            assertTrue("Dark module must be dark", m[4 * m.version + 9, 8])
        }

        // Verify Reed-Solomon ECC remainder produces zero syndrome when re-divided by generator
        val testData = byteArrayOf(0x40, 0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77)
        val ec = GalleryQrCode.rsRemainder(testData, 10)
        assertEquals(10, ec.size)
        val codewordWithEc = testData + ec
        val syndrome = GalleryQrCode.rsRemainder(codewordWithEc, 10)
        assertTrue("Valid RS codeword must have zero remainder", syndrome.all { it == 0.toByte() })

        // Verify ISO/IEC 18004 format & version bit vectors (Annex C & D)
        assertEquals(0x5412, GalleryQrCode.formatBits(GalleryQrCode.EccLevel.M, 0))
        assertEquals(0x07C94, GalleryQrCode.versionBits(7))
    }

    @Test
    fun lookCardExportRendersNonBlankVisualCardWithQrCode() {
        val look = BUILT_IN_LOOKS.first { it.id == "neon" }
        val code = LookCode.encode(look)
        val bmp = GalleryLookCardExport.renderLookCard(
            look = look,
            code = code,
            surfaceColor = Color(0xFF141218),
            containerColor = Color(0xFF211F26),
            onSurfaceColor = Color(0xFFE6E0E9),
            onSurfaceVariantColor = Color(0xFFCAC4D0),
            primaryColor = Color(0xFFD0BCFF),
            barColors = BarColors(
                backdropAlpha = 1f,
                rim = Color(0xFF9C4DFF),
                pill = PreviewPill(Color(0xFF0D0718), isLight = false),
                accentPrimary = Color(0xFFD0BCFF),
                materialIconAccents = IconAccents(0xFFD0BCFF.toInt(), 0xFFCCC2DC.toInt(), 0xFFEFB8C8.toInt()),
                systemIconTint = Color.White,
                usesMaterialYouIcons = true,
                lockDark = true
            ),
            barShape = BarShape.of(look.heroStyle, isMaterialDesign = true),
            isMaterial = true
        )
        try {
            assertEquals(1080, bmp.width)
            assertEquals(1350, bmp.height)
            // Verify QR region has both dark and light modules rendered (not a blank fill).
            var darkPx = 0
            var lightPx = 0
            for (y in 660 until 1060 step 4) {
                for (x in 340 until 740 step 4) {
                    val c = bmp.getPixel(x, y)
                    if (android.graphics.Color.alpha(c) < 200) continue
                    val lum = ((c shr 16) and 0xFF) + ((c shr 8) and 0xFF) + (c and 0xFF)
                    if (lum < 150) darkPx++ else if (lum > 600) lightPx++
                }
            }
            assertTrue("QR area must contain dark modules", darkPx > 50)
            assertTrue("QR area must contain light modules", lightPx > 50)
        } finally {
            bmp.recycle()
        }
    }

    private fun assertFinderPattern(m: GalleryQrCode.Matrix, topRow: Int, leftCol: Int) {
        for (dr in 0 until 7) {
            for (dc in 0 until 7) {
                val border = dr == 0 || dr == 6 || dc == 0 || dc == 6
                val center = dr in 2..4 && dc in 2..4
                val expected = border || center
                assertEquals("Finder ($topRow,$leftCol)+($dr,$dc)", expected, m[topRow + dr, leftCol + dc])
            }
        }
    }

    // ------------------------------------------------------------------ Wellbeing Daily Goal, Streak, Heatmap & Any-Week Recap

    @Test
    fun wellbeingPrefsClampsPersistsAndClearsDailyGoal() {
        assertNull(WellbeingPrefs.dailyGoalMinutes(context))

        WellbeingPrefs.setDailyGoalMinutes(context, 180)
        assertEquals(180, WellbeingPrefs.dailyGoalMinutes(context))

        WellbeingPrefs.setDailyGoalMinutes(context, 5)
        assertEquals(WellbeingPrefs.MIN_DAILY_GOAL_MIN, WellbeingPrefs.dailyGoalMinutes(context))

        WellbeingPrefs.setDailyGoalMinutes(context, 999)
        assertEquals(WellbeingPrefs.MAX_DAILY_GOAL_MIN, WellbeingPrefs.dailyGoalMinutes(context))

        WellbeingPrefs.setDailyGoalMinutes(context, null)
        assertNull(WellbeingPrefs.dailyGoalMinutes(context))
    }

    @Test
    fun wellbeingDailyGoalAndUnderGoalStreakAndConsistentHeatmapScale() {
        val days = LinkedHashMap<LocalDate, DaySummary>()
        // 10 complete days before today: days 1..2 under, day 3 over, days 4..7 under (4-day streak), day 8 over, days 9..10 under (2-day current streak)
        val secs = intArrayOf(6000, 7200, 14400, 5400, 6000, 9000, 10800, 13000, 4800, 7200)
        for (i in secs.indices) {
            val d = today.minusDays((secs.size - i).toLong())
            days[d] = simpleDay(d, secs[i], complete = true)
        }
        days[today] = simpleDay(today, 3600, complete = false)

        val historyNoGoal = History(days, today, nowMin = 12 * 60.0, labels = emptyMap(), weekStart = DayOfWeek.MONDAY, dailyGoalMin = null)
        val historyWithGoal = History(days, today, nowMin = 12 * 60.0, labels = emptyMap(), weekStart = DayOfWeek.MONDAY, dailyGoalMin = 180)
        val modelNoGoal = WellbeingModel(historyNoGoal)
        val model = WellbeingModel(historyWithGoal)

        assertFalse("Changing dailyGoalMin must invalidate history equivalence", modelNoGoal.hasEquivalentHistory(historyWithGoal))
        assertEquals(10_800, model.dailyGoalSec)

        val hero = model.hero(Period(Range.Day, today))
        assertEquals(10_800.0, hero.goalSec!!, 0.01)
        assertTrue(hero.captions.any { it.glyph == Glyph.Goal && it.label == "Daily Goal" && it.value == "3 hr" })

        val streak = model.goalStreak(days.keys.toList())
        assertNotNull(streak)
        assertEquals(8, streak!!.underDays)
        assertEquals(10, streak.totalFullDays)
        assertEquals(4, streak.bestStreak)
        assertEquals(2, streak.currentStreak)

        // Month heatmap scale is anchored consistently to Daily Goal (10,800s), independent of month max.
        assertEquals(HeatmapLevel.Empty, monthHeatmapLevel(0, 10_800.0))
        assertEquals(HeatmapLevel.Calm, monthHeatmapLevel(5_400, 10_800.0))
        assertEquals(HeatmapLevel.Moderate, monthHeatmapLevel(8_400, 10_800.0))
        assertEquals(HeatmapLevel.Usual, monthHeatmapLevel(10_800, 10_800.0))
        assertEquals(HeatmapLevel.Over, monthHeatmapLevel(14_400, 10_800.0))
    }

    @Test
    fun wellbeingUnlocksRecapForAnyCompletedPastWeek() {
        val thisWeekMon = LocalDate.of(2026, 10, 19) // Week of Wed Oct 21
        val weekMinus1 = thisWeekMon.minusWeeks(1)   // Oct 12..18
        val weekMinus2 = thisWeekMon.minusWeeks(2)   // Oct 5..11
        val weekMinus3 = thisWeekMon.minusWeeks(3)   // Sep 28..Oct 4

        val days = LinkedHashMap<LocalDate, DaySummary>()
        // Week -3: heavy days (4 hr/day = 14400s, lightest = Tue at 12000s)
        for (i in 0L until 7L) {
            val d = weekMinus3.plusDays(i)
            val sec = if (i == 1L) 12_000 else 14_400
            days[d] = simpleDay(d, sec, complete = true)
        }
        // Week -2: light days (2 hr/day = 7200s, lightest = Thu at 3600s)
        for (i in 0L until 7L) {
            val d = weekMinus2.plusDays(i)
            val sec = if (i == 3L) 3_600 else 7_200
            days[d] = simpleDay(d, sec, complete = true)
        }
        // Week -1: moderate days (3 hr/day = 10800s)
        for (i in 0L until 7L) {
            val d = weekMinus1.plusDays(i)
            days[d] = simpleDay(d, 10_800, complete = true)
        }
        // Current week: only Mon..Wed (incomplete week)
        days[thisWeekMon] = simpleDay(thisWeekMon, 9_000, complete = true)
        days[thisWeekMon.plusDays(1)] = simpleDay(thisWeekMon.plusDays(1), 9_000, complete = true)
        days[today] = simpleDay(today, 3_000, complete = false)

        val model = WellbeingModel(
            History(days, today, nowMin = 12 * 60.0, labels = emptyMap(), weekStart = DayOfWeek.MONDAY, dailyGoalMin = 180)
        )

        assertTrue(model.isWeekRecapReady(weekMinus1))
        assertTrue(model.isWeekRecapReady(weekMinus2))
        assertTrue(model.isWeekRecapReady(weekMinus3))
        assertFalse("Current in-progress week must not be recap-ready", model.isWeekRecapReady(thisWeekMon))

        val r1 = model.recap()
        val r2 = model.recap(weekMinus2.plusDays(2)) // Passing mid-week date normalizes to weekStart
        val r3 = model.recap(weekMinus3)

        assertEquals(weekMinus1, r1.weekDays.first())
        assertEquals(weekMinus2, r2.weekDays.first())
        assertEquals(weekMinus3, r3.weekDays.first())
        assertEquals(weekMinus2.plusDays(3), r2.lightest)
        assertEquals(weekMinus3.plusDays(1), r3.lightest)
        assertEquals(7, r2.underGoalDays)
        assertEquals(7, r2.goalStreak)
        assertEquals(0, r3.underGoalDays)
        assertTrue("Older recap name must reflect its own date range", r2.name != r1.name && r3.name != r2.name)
    }

    // ------------------------------------------------------------------ RTL autoMirror & Locale formatting

    @Test
    fun directionalSymbolsSetAutoMirrorForRtl() {
        assertTrue("ArrowBack must autoMirror in RTL", Symbols.ArrowBack.autoMirror)
        assertTrue("ArrowForward must autoMirror in RTL", Symbols.ArrowForward.autoMirror)
        assertTrue("ChevronLeft must autoMirror in RTL", Symbols.ChevronLeft.autoMirror)
        assertTrue("ChevronRight must autoMirror in RTL", Symbols.ChevronRight.autoMirror)

        assertFalse("Check must not mirror in RTL", Symbols.Check.autoMirror)
        assertFalse("Close must not mirror in RTL", Symbols.Close.autoMirror)
        assertFalse("Today must not mirror in RTL", Symbols.Today.autoMirror)
        assertFalse("QrCode must not mirror in RTL", Symbols.QrCode.autoMirror)
    }

    @Test
    fun formattersRespectDefaultLocaleInsteadOfHardcodingUs() {
        val original = Locale.getDefault()
        val mondayOct19 = LocalDate.of(2026, 10, 19)
        try {
            Locale.setDefault(Locale.US)
            assertEquals("12,345", Fmt.num(12345))
            assertEquals("Monday", Fmt.weekday(mondayOct19))
            assertEquals("October", Fmt.month(mondayOct19))
            val usWeek = weekLabel(mondayOct19)
            assertTrue("Expected US week label to start with Oct, got $usWeek", usWeek.startsWith("Oct"))

            Locale.setDefault(Locale.GERMANY)
            assertEquals("12.345", Fmt.num(12345))
            assertEquals("Montag", Fmt.weekday(mondayOct19))
            assertEquals("Oktober", Fmt.month(mondayOct19))
            val deWeek = weekLabel(mondayOct19)
            assertTrue("Expected German week label to start with Okt, got $deWeek", deWeek.startsWith("Okt"))
            assertNotEquals(usWeek, deWeek)
        } finally {
            Locale.setDefault(original)
        }
    }

    private fun simpleDay(date: LocalDate, totalSec: Int, complete: Boolean): DaySummary = DaySummary(
        date = date,
        totalSec = totalSec,
        hours = IntArray(24) { if (it == 12) totalSec else 0 },
        unlocks = IntArray(24) { if (it == 12) 10 else 0 },
        notifications = IntArray(24) { if (it == 12) 8 else 0 },
        apps = mapOf(
            "com.example.app" to AppDay(
                totalSec = totalSec,
                hours = IntArray(24) { if (it == 12) totalSec else 0 },
                opens = 5,
                longestSec = totalSec / 2,
                over15 = if (totalSec >= 900) 1 else 0,
                notifications = 8,
                followed = 3
            )
        ),
        unlocksAfterNotification = 3,
        firstAfterOwnUnlock = mapOf("com.example.app" to 5),
        firstUseMin = 480,
        firstApp = "com.example.app",
        lastUseMin = 1320,
        phoneDownStartMin = -60,
        awayStartMin = null,
        awayLenMin = null,
        notificationsWhileDown = 2,
        complete = complete
    )
}
