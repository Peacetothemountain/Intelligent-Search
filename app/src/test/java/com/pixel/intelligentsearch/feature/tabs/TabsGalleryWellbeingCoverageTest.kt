package com.pixel.intelligentsearch.feature.tabs

import android.content.Context
import android.util.Base64
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.wellbeing.AiApps
import com.pixel.intelligentsearch.core.wellbeing.AppDay
import com.pixel.intelligentsearch.core.wellbeing.DaySummary
import com.pixel.intelligentsearch.feature.tabs.gallery.BUILT_IN_LOOKS
import com.pixel.intelligentsearch.feature.tabs.gallery.Commit
import com.pixel.intelligentsearch.feature.tabs.gallery.Design
import com.pixel.intelligentsearch.feature.tabs.gallery.G_ACCENTED
import com.pixel.intelligentsearch.feature.tabs.gallery.G_CUSTOM
import com.pixel.intelligentsearch.feature.tabs.gallery.GalleryDisk
import com.pixel.intelligentsearch.feature.tabs.gallery.GalleryKept
import com.pixel.intelligentsearch.feature.tabs.gallery.GalleryLive
import com.pixel.intelligentsearch.feature.tabs.gallery.GalleryState
import com.pixel.intelligentsearch.feature.tabs.gallery.IconAccents
import com.pixel.intelligentsearch.feature.tabs.gallery.LOCKED_PILL
import com.pixel.intelligentsearch.feature.tabs.gallery.Look
import com.pixel.intelligentsearch.feature.tabs.gallery.LookCode
import com.pixel.intelligentsearch.feature.tabs.gallery.MAX_SAVED_LOOKS
import com.pixel.intelligentsearch.feature.tabs.gallery.Origin
import com.pixel.intelligentsearch.feature.tabs.gallery.PreviewTheme
import com.pixel.intelligentsearch.feature.tabs.gallery.SearchLook
import com.pixel.intelligentsearch.feature.tabs.gallery.Season
import com.pixel.intelligentsearch.feature.tabs.gallery.StyleSpec
import com.pixel.intelligentsearch.feature.tabs.gallery.ThemeChoice
import com.pixel.intelligentsearch.feature.tabs.gallery.WidgetRules
import com.pixel.intelligentsearch.feature.tabs.gallery.WidgetThemeColors
import com.pixel.intelligentsearch.feature.tabs.gallery.barColors
import com.pixel.intelligentsearch.feature.tabs.gallery.facts
import com.pixel.intelligentsearch.feature.tabs.gallery.lookOfTheWeek
import com.pixel.intelligentsearch.feature.tabs.gallery.spoken
import com.pixel.intelligentsearch.feature.tabs.gallery.widgetThemeColors
import com.pixel.intelligentsearch.feature.tabs.wellbeing.model.Dir
import com.pixel.intelligentsearch.feature.tabs.wellbeing.model.History
import com.pixel.intelligentsearch.feature.tabs.wellbeing.model.Period
import com.pixel.intelligentsearch.feature.tabs.wellbeing.model.Range
import com.pixel.intelligentsearch.feature.tabs.wellbeing.model.WellbeingModel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.util.zip.CRC32

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TabsGalleryWellbeingCoverageTest {

    @get:Rule
    val compose = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val today: LocalDate = LocalDate.of(2026, 10, 21)

    @Before
    fun setUp() {
        GalleryLive.prefs(context).edit(commit = true) { clear() }
        GalleryLive.liveG.clear()
        GalleryLive.liveButtons.clear()
        File(context.noBackupFilesDir, "gallery_looks.damaged.json").delete()
    }

    @After
    fun tearDown() {
        GalleryLive.prefs(context).edit(commit = true) { clear() }
        GalleryLive.liveG.clear()
        GalleryLive.liveButtons.clear()
        File(context.noBackupFilesDir, "gallery_looks.damaged.json").delete()
    }

    // --- GalleryDisk ---

    @Test
    fun galleryDiskRoundTripsVersionedStateAndPreservesMultiLookOrder() {
        val prefs = GalleryLive.prefs(context)
        val builtIn = BUILT_IN_LOOKS.first { it.id == "neon" }
        val customA = Look(
            id = "s1",
            name = "Ocean Breeze",
            desc = "Cool teal.",
            dyn = false,
            hero = Design.MATERIAL,
            tags = setOf("bold", "dark"),
            system = StyleSpec(subtheme = "Custom", gIcon = G_CUSTOM, hue = 195, saturation = 72, lightness = 42, corner = 18),
            material = StyleSpec(subtheme = "Custom", gIcon = G_ACCENTED, outline = 8, lockBlack = true, lockedPill = 0xFF102030.toInt()),
            search = SearchLook(theme = ThemeChoice.Dark, wallpaper = false, blur = 65, transparency = 35, pillOpacity = 85, stars = false, clock = "square"),
            origin = Origin.Saved
        )
        val customB = customA.copy(id = "s2", name = "Amber Dusk", hero = Design.SYSTEM, base = "sunset")
        val kept = GalleryKept(
            current = builtIn,
            before = customA,
            saved = listOf(customB, customA, builtIn),
            seq = 7,
            row = 3,
            hero = "2026-W43" to "meadow",
            undoTo = customA
        )

        val raw = GalleryDisk.json(kept)
        GalleryDisk.put(prefs, raw)
        assertEquals(raw, GalleryDisk.raw(prefs))
        assertFalse(GalleryDisk.isNewerVersion(prefs))

        val loaded = requireNotNull(GalleryDisk.read(prefs))
        assertFalse(loaded.partial)
        assertEquals("neon", loaded.current?.id)
        assertEquals("s1", loaded.before?.id)
        assertEquals("s1", loaded.undoTo?.id)
        assertEquals(7, loaded.seq)
        assertEquals(3, loaded.row)
        assertEquals("2026-W43" to "meadow", loaded.hero)
        assertEquals(listOf("s2", "s1", "neon"), loaded.saved.map { it.id })
        assertEquals(G_CUSTOM, loaded.saved[1].system.gIcon)
        assertEquals("square", loaded.saved[1].search.clock)
        assertEquals(0xFF102030.toInt(), loaded.saved[1].material.lockedPill)
    }

    @Test
    fun galleryDiskHandlesCorruptNewerVersionAndQuarantinesPartialPayload() {
        val prefs = GalleryLive.prefs(context)

        // Unreadable JSON returns null without crashing.
        GalleryDisk.put(prefs, "{ broken json")
        assertNull(GalleryDisk.read(prefs))
        assertFalse(GalleryDisk.isNewerVersion(prefs))

        // Newer schema version is detected and not parsed by older code.
        GalleryDisk.put(prefs, """{"version": ${SettingsManager.GALLERY_LOOKS_VERSION + 1}, "saved": []}""")
        assertTrue(GalleryDisk.isNewerVersion(prefs))
        assertNull(GalleryDisk.read(prefs))

        // Partially damaged saved array keeps valid looks, flags partial=true, and quarantines raw once.
        val partialRaw = """
            {
              "version": ${SettingsManager.GALLERY_LOOKS_VERSION},
              "saved": [
                {"ref": "ink"},
                {"ref": "nonexistent_future_look"},
                {"ref": "paper"}
              ],
              "seq": 4,
              "row": 99
            }
        """.trimIndent()
        GalleryDisk.put(prefs, partialRaw)
        val loaded = requireNotNull(GalleryDisk.read(prefs))
        assertTrue(loaded.partial)
        assertEquals(listOf("ink", "paper"), loaded.saved.map { it.id })
        assertEquals(5, loaded.row)

        GalleryDisk.quarantineDamaged(context, partialRaw)
        val quarantineFile = File(context.noBackupFilesDir, "gallery_looks.damaged.json")
        assertTrue(quarantineFile.exists())
        assertEquals(partialRaw, quarantineFile.readText())
        // Second quarantine does not overwrite the original raw copy.
        GalleryDisk.quarantineDamaged(context, "overwrite_attempt")
        assertEquals(partialRaw, quarantineFile.readText())
    }

    // --- GalleryLooks & LookCode ---

    @Test
    fun builtInLooksHaveUniqueValidIdsAndMetadata() {
        assertEquals(40, BUILT_IN_LOOKS.size)
        val ids = BUILT_IN_LOOKS.map { it.id }
        assertEquals("All built-in look IDs must be unique", ids.size, ids.toSet().size)

        for (look in BUILT_IN_LOOKS) {
            assertTrue("Non-blank id", look.id.isNotBlank())
            assertNotNull("Valid name for ${look.id}", LookCode.normalizeName(look.name))
            assertTrue("Non-blank description for ${look.id}", look.desc.isNotBlank())
            val sys = look.style(Design.SYSTEM)
            val mat = look.style(Design.MATERIAL)
            assertTrue(sys.cornerRadius in 0..40)
            assertTrue(mat.cornerRadius in 0..40)
            assertTrue(look.facts(phoneDark = true, today = today).isNotEmpty())
            assertTrue(look.spoken(on = false, phoneDark = false, today = today).endsWith("."))
        }

        assertEquals(Season.WINTER, Season.of(LocalDate.of(2026, 1, 15)))
        assertEquals(Season.SPRING, Season.of(LocalDate.of(2026, 4, 15)))
        assertEquals(Season.SUMMER, Season.of(LocalDate.of(2026, 7, 15)))
        assertEquals(Season.FALL, Season.of(LocalDate.of(2026, 10, 15)))

        val firstPick = lookOfTheWeek(today, currentId = "none")
        val skipped = lookOfTheWeek(today, currentId = firstPick.id)
        assertNotEquals("Look of the week must skip current look", firstPick.id, skipped.id)
    }

    @Test
    fun lookCodeRoundTripsCustomGIconAndNormalizesNamesAndRejectsMalformedInput() {
        val customLook = Look(
            id = "mine",
            name = "My Custom_Look-1",
            dyn = false,
            hero = Design.MATERIAL,
            system = StyleSpec(subtheme = "Custom", gIcon = G_CUSTOM, hue = 210, saturation = 65, lightness = 50, colorOpacity = 90, transparency = 15, outline = 3, corner = 20),
            material = StyleSpec(subtheme = "Custom", gIcon = G_CUSTOM, hue = 210, saturation = 80, lightness = 55, outline = 10, corner = 24, lockBlack = true, lockedPill = 0xFF1A2B3C.toInt()),
            search = SearchLook(theme = ThemeChoice.Dark, wallpaper = false, blur = 75, transparency = 25, pillOpacity = 80, stars = false, clock = "digital")
        )

        val code = LookCode.encode(customLook)
        assertTrue(code.startsWith("IS2."))

        // Case-insensitive prefix wrapped in surrounding text decodes identically.
        val decoded = requireNotNull(LookCode.decode("Check this out: ${code.replaceFirst("IS2.", "is2.")} !"))
        assertEquals(Origin.Shared, decoded.origin)
        assertEquals("My Custom_Look-1", decoded.name)
        assertEquals(Design.MATERIAL, decoded.hero)
        assertFalse(decoded.dyn)
        assertEquals(G_CUSTOM, decoded.system.gIcon)
        assertEquals(G_CUSTOM, decoded.material.gIcon)
        assertEquals(0xFF1A2B3C.toInt(), decoded.material.lockedPill)
        assertEquals(ThemeChoice.Dark, decoded.search.theme)
        assertEquals("digital", decoded.search.clock)
        assertEquals(75, decoded.search.blur)
        assertFalse(decoded.search.wallpaper)

        // normalizeName & shortName checks.
        assertEquals("Soft Blue", LookCode.normalizeName("  Soft   Blue  "))
        assertEquals("Alex's Bar & 2.0", LookCode.normalizeName("Alex's Bar & 2.0"))
        assertNull(LookCode.normalizeName("   "))
        assertNull(LookCode.normalizeName("A".repeat(25)))
        assertNull(LookCode.normalizeName("Bad<script>Name"))
        assertEquals("Very Long Autumn Sunset", LookCode.shortName("Very Long Autumn Sunset Glow"))

        // Malformed codes rejected safely without throwing.
        assertNull(LookCode.decode(""))
        assertNull(LookCode.decode("IS1.abcdef123456"))
        assertNull(LookCode.decode("IS2." + "A".repeat(17_000)))
        assertNull(LookCode.decode("IS2.short"))
        assertNull(LookCode.decode("IS2.!!!!!!!!!!"))

        // Tampered CRC byte rejected.
        val rawCodeBytes = Base64.decode(code.removePrefix("IS2."), Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        rawCodeBytes[rawCodeBytes.lastIndex] = (rawCodeBytes[rawCodeBytes.lastIndex].toInt() xor 0xFF).toByte()
        val tamperedCrc = "IS2." + Base64.encodeToString(rawCodeBytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        assertNull(LookCode.decode(tamperedCrc))

        // Uncompressed v0 payload with out-of-range hue or bad design rejected.
        fun packV0(json: String): String {
            val raw = json.toByteArray(Charsets.UTF_8)
            val crc = CRC32().apply { update(raw) }.value
            val out = ByteArray(raw.size + 5)
            out[0] = 0
            System.arraycopy(raw, 0, out, 1, raw.size)
            for (i in 0 until 4) out[raw.size + 1 + i] = ((crc shr (24 - 8 * i)) and 0xFF).toByte()
            return "IS2." + Base64.encodeToString(out, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        }
        assertNull(LookCode.decode(packV0("""{"name":"Bad","design":"UNKNOWN","SYSTEM":{},"MATERIAL":{}}""")))
        assertNull(LookCode.decode(packV0("""{"name":"Bad","design":"SYSTEM","SYSTEM":{"custom_hue":999},"MATERIAL":{}}""")))
        assertNull(LookCode.decode(packV0("""{"name":"Bad","design":"SYSTEM","SYSTEM":{"lock_pill_color":"not-hex"},"MATERIAL":{}}""")))
        assertNull(LookCode.decode(packV0("""{"name":"Bad","design":"SYSTEM","SYSTEM":{},"MATERIAL":{},"search":{"clock":"broken"}}""")))
    }

    // --- GalleryState ---

    @Test
    fun galleryStateHandlesApplyUndoBeforeCapAndReordering() {
        val state = GalleryState(today)
        val ink = BUILT_IN_LOOKS.first { it.id == "ink" }
        val paper = BUILT_IN_LOOKS.first { it.id == "paper" }
        val originalMineId = state.current.id

        // Applying a look while current is unsaved auto-saves the hand-made look.
        val firstCommit = state.commit(ink, onUndo = {})
        assertTrue(firstCommit is Commit.Done)
        assertEquals("ink", state.current.id)
        assertEquals(1, state.saved.size)
        assertEquals("My look", state.saved[0].name)
        assertEquals(state.saved[0].id, state.before?.id)

        // Committing the already-active look is a no-op.
        assertEquals(Commit.Nothing, state.commit(ink, onUndo = {}))

        // Immediate undo restores the original unsaved look and reclaims the auto-saved slot.
        assertTrue(state.undo())
        assertEquals(originalMineId, state.current.id)
        assertTrue(state.saved.isEmpty())
        assertEquals("ink", state.before?.id)

        // Applying again then restoring viaBefore restores previous look cleanly.
        assertTrue(state.commit(paper, onUndo = {}) is Commit.Done)
        val beforeLook = requireNotNull(state.before)
        val viaBefore = state.commit(beforeLook, viaBefore = true, onUndo = {})
        assertTrue(viaBefore is Commit.Done)
        assertEquals(beforeLook.id, state.current.id)
        assertEquals("paper", state.before?.id)

        // Fill up to MAX_SAVED_LOOKS and verify AskKeep guard + force bypass.
        state.saved.clear()
        val mine = Look(GalleryLive.LIVE_ID, "Your design", origin = Origin.Mine, hero = Design.SYSTEM)
        state.current = mine
        repeat(MAX_SAVED_LOOKS) { idx ->
            state.store(BUILT_IN_LOOKS[idx % BUILT_IN_LOOKS.size], "Slot ${idx + 1}")
        }
        assertTrue(state.savedFull)
        assertEquals(Commit.AskKeep, state.commit(ink, force = false, onUndo = {}))
        assertTrue(state.commit(ink, force = true, onUndo = {}) is Commit.Done)
        assertEquals(MAX_SAVED_LOOKS, state.saved.size)

        // Reordering and renaming saved looks.
        val id0 = state.saved[0].id
        val id1 = state.saved[1].id
        assertTrue(state.moveSaved(0, 1))
        assertEquals(id1, state.saved[0].id)
        assertEquals(id0, state.saved[1].id)
        assertTrue(state.moveSavedById(id0, -1))
        assertEquals(id0, state.saved[0].id)
        assertFalse(state.moveSavedById("missing", 1))

        assertNotNull(state.validateName(""))
        assertNotNull(state.validateName("Slot 2"))
        assertNull(state.validateName("Slot 1", except = state.saved[0].id))
        assertNull(state.rename(state.saved[0].id, "Renamed Look"))
        assertEquals("Renamed Look", state.saved[0].name)
    }

    // --- GalleryWidgetColors ---

    @Test
    fun galleryWidgetColorsMapsLightDarkAndCustomLooksAccurately() {
        val lightScheme = lightColorScheme()
        val darkScheme = darkColorScheme()
        val lightWidget = lightScheme.widgetThemeColors(dark = false)
        val darkWidget = darkScheme.widgetThemeColors(dark = true)
        assertEquals(LOCKED_PILL, darkWidget.lockedPill)
        assertNotEquals(LOCKED_PILL, lightWidget.lockedPill)

        val accents: (Boolean) -> IconAccents = { isLight ->
            if (isLight) IconAccents(0xFF1A73E8.toInt(), 0xFF188038.toInt(), 0xFFD93025.toInt())
            else IconAccents(0xFF8AB4F8.toInt(), 0xFF81C995.toInt(), 0xFFF28B82.toInt())
        }
        val widgetProvider: (Boolean) -> WidgetThemeColors =
            { isDark -> if (isDark) darkWidget else lightWidget }

        // Light look (Paper, System design).
        val paper = BUILT_IN_LOOKS.first { it.id == "paper" }
        val paperColors = barColors(
            draft = paper.style(Design.SYSTEM),
            isMaterialDesign = false,
            theme = PreviewTheme(lightScheme.primary, lightScheme.primaryContainer, lightScheme.surfaceContainer, appDark = false),
            iconAccents = accents,
            widgetColors = widgetProvider
        )
        assertTrue(paperColors.pill.isLight)
        assertFalse(paperColors.lockDark)
        assertEquals(1f, paperColors.backdropAlpha, 0.001f)

        // Dark look (Ink, Material design with dark locked pill).
        val ink = BUILT_IN_LOOKS.first { it.id == "ink" }
        val inkColors = barColors(
            draft = ink.style(Design.MATERIAL),
            isMaterialDesign = true,
            theme = PreviewTheme(darkScheme.primary, darkScheme.primaryContainer, darkScheme.surfaceContainer, appDark = true),
            iconAccents = accents,
            widgetColors = widgetProvider
        )
        assertFalse(inkColors.pill.isLight)
        assertTrue(inkColors.lockDark)
        assertEquals(Color.White, inkColors.systemIconTint)

        // Custom look (Neon, Material design & System design).
        val neon = BUILT_IN_LOOKS.first { it.id == "neon" }
        val neonMaterial = barColors(
            draft = neon.style(Design.MATERIAL),
            isMaterialDesign = true,
            theme = PreviewTheme(darkScheme.primary, darkScheme.primaryContainer, darkScheme.surfaceContainer, appDark = true),
            iconAccents = accents,
            widgetColors = widgetProvider
        )
        assertFalse(neonMaterial.pill.isLight)
        assertTrue(neonMaterial.lockDark)
        assertNotEquals(neonMaterial.pill.fill, neonMaterial.accentPrimary)

        val customBar = WidgetRules.customBarColors(neon.style(Design.SYSTEM), isMaterialDesign = false, theme = darkWidget)
        assertFalse(customBar.darkIcons)
        assertNotEquals(customBar.background, customBar.accent)
        assertNotEquals(customBar.background, customBar.plainIcon)

        val customAlphas = WidgetRules.backdropAlphas(
            StyleSpec(subtheme = "Custom", colorOpacity = 80, transparency = 25, lockBlack = true).resolve(Design.MATERIAL),
            isMaterialDesign = true
        )
        assertEquals(1f, customAlphas.backdrop, 0.001f)
        assertEquals(0.6f, customAlphas.rim, 0.01f)
    }

    // --- WellbeingModel ---

    @Test
    fun wellbeingModelAggregatesDayWeekMonthDstTodayOnlyAppsAndAnyWeekRecap() {
        val ny = ZoneId.of("America/New_York")
        // Spring-forward: 2026-03-08 01:30 EST + 60 min -> 03:30 EDT (210 min from midnight).
        assertEquals(210, WellbeingModel.endClockMinute(LocalDate.of(2026, 3, 8), startMin = 90, lenMin = 60, zone = ny))
        // Fall-back: 2026-11-01 01:30 EDT + 90 min -> 02:00 EST (120 min from midnight).
        assertEquals(120, WellbeingModel.endClockMinute(LocalDate.of(2026, 11, 1), startMin = 90, lenMin = 90, zone = ny))

        // Build 3 completed past weeks + current week (today = Wed Oct 21, 2026) with AI apps, senders, and a today-only app.
        val thisMon = LocalDate.of(2026, 10, 19)
        val weekMinus1 = thisMon.minusWeeks(1)
        val weekMinus2 = thisMon.minusWeeks(2)
        val days = LinkedHashMap<LocalDate, DaySummary>()

        for (offset in 21 downTo 1) {
            val d = today.minusDays(offset.toLong())
            val isWeekend = d.dayOfWeek == DayOfWeek.SATURDAY || d.dayOfWeek == DayOfWeek.SUNDAY
            val baseSec = if (d in weekMinus2..weekMinus2.plusDays(6)) 5_400 else if (isWeekend) 14_400 else 9_000
            val apps = mapOf(
                "com.example.browser" to makeAppDay(baseSec - 1800, opens = 6, notifications = 4, followed = 2),
                "com.openai.chatgpt" to makeAppDay(1800, opens = 3, over15 = 1, notifications = 0, followed = 0)
            )
            days[d] = makeDay(d, baseSec, apps, complete = true, longestOnStartMin = 90, longestOnLenMin = 60, longestOnEndMin = null)
        }

        // Today (incomplete): includes a today-only app ("com.example.brandnew") with 180s (3 min).
        // Across 3 days in current week, average = 60s, or even with 120s (avg 40s < 60s), total >= 60s so it must NOT vanish!
        val todayApps = mapOf(
            "com.example.browser" to makeAppDay(3_600, opens = 4, notifications = 6, followed = 2),
            "com.example.brandnew" to makeAppDay(120, opens = 1, notifications = 0, followed = 0)
        )
        days[today] = makeDay(today, 3_720, todayApps, complete = false)

        val history = History(
            days = days,
            today = today,
            nowMin = 12 * 60.0,
            labels = mapOf("com.example.browser" to "Browser", "com.example.brandnew" to "Brand New"),
            weekStart = DayOfWeek.MONDAY,
            zone = ny
        )
        val model = WellbeingModel(history)

        // Day, Week, and Month periods & warm() cache population.
        val dayPeriod = Period(Range.Day, today)
        val weekPeriod = Period(Range.Week, today)
        val monthPeriod = Period(Range.Month, today)
        model.warm(dayPeriod)
        model.warm(weekPeriod)
        model.warm(monthPeriod)

        assertEquals(3_720, model.hero(dayPeriod).valueSec)
        assertTrue(model.hero(weekPeriod).valueSec > 0)
        assertTrue(model.hero(monthPeriod).valueSec > 0)
        assertEquals(Dir.None, model.hero(monthPeriod).dir) // Current month never compares against its own usual.

        // Today-only app must remain visible in Week & Month app lists (not filtered out when fullAvg < 60s).
        val weekApps = model.apps(weekPeriod, sel = null)
        val brandNewRow = weekApps.rows.firstOrNull { it.key == "com.example.brandnew" }
        assertNotNull("Today-only app must stay visible in Week view", brandNewRow)
        assertEquals(120, brandNewRow!!.totalSec)
        assertEquals(Dir.New, brandNewRow.delta?.dir)

        val monthApps = model.apps(monthPeriod, sel = null)
        assertTrue(monthApps.rows.any { it.key == "com.example.brandnew" })

        // AI aggregation includes ChatGPT on week view.
        val weekAi = model.ai(Period(Range.Week, weekMinus1))
        assertNotNull(weekAi)
        assertTrue(AiApps.isAi(weekAi!!.rows.first().key))
        assertEquals(7 * 1800, weekAi.totalSec)

        // Any-week recap(weekStart) works for both weekMinus1 and older weekMinus2.
        assertTrue(model.isWeekRecapReady(weekMinus1))
        assertTrue(model.isWeekRecapReady(weekMinus2))
        val recap1 = model.recap(weekMinus1)
        val recap2 = model.recap(weekMinus2.plusDays(3))
        assertEquals(weekMinus1, recap1.weekDays.first())
        assertEquals(weekMinus2, recap2.weekDays.first())
        assertTrue(recap1.avgSec > recap2.avgSec)
        assertEquals(Dir.More, recap1.cmp.dir)

        // DST fallback inside moments() when longestOnEndMin is null on spring-forward day.
        val dstDate = LocalDate.of(2026, 3, 8)
        val dstHistory = History(
            days = mapOf(dstDate to makeDay(dstDate, 3600, emptyMap(), complete = true, longestOnStartMin = 90, longestOnLenMin = 60, longestOnEndMin = null)),
            today = dstDate.plusDays(1),
            nowMin = 600.0,
            labels = emptyMap(),
            is24 = true,
            zone = ny
        )
        val dstMoments = WellbeingModel(dstHistory).moments(Period(Range.Day, dstDate))
        val stretch = dstMoments.firstOrNull { it.label == "Longest Stretch on Screen" }
        assertNotNull(stretch)
        assertTrue("Expected spring-forward end 03:30 in '${stretch!!.note}'", stretch.note.contains("03:30"))
    }

    // --- PageSwap ---

    private class TestFrameClock : MonotonicFrameClock {
        private var nanos = 0L
        override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
            nanos += 16_000_000L
            yield()
            return onFrame(nanos)
        }
    }

    @Test
    fun pageSwapEnforcesGenerationTokensAndComputesOffsetsAndShares() = runBlocking {
        withContext(TestFrameClock()) {
            val swap = PageSwap(SettingsTab.Settings)
            assertEquals(1f, swap.shareOf(SettingsTab.Settings), 0.001f)
            assertEquals(0f, swap.offsetOf(SettingsTab.Settings), 0.001f)

            val staleToken = swap.begin(SettingsTab.Gallery, direction = +1)
            swap.seek(0.25f, staleToken)
            assertEquals(SettingsTab.Settings, swap.visible)
            assertEquals(0.75f, swap.offsetOf(SettingsTab.Gallery), 0.001f)
            assertEquals(-0.25f, swap.offsetOf(SettingsTab.Settings), 0.001f)
            assertEquals(0.25f, swap.shareOf(SettingsTab.Gallery), 0.001f)
            assertEquals(0.75f, swap.shareOf(SettingsTab.Settings), 0.001f)

            // Superseded by a new transition to Wellbeing.
            val activeToken = swap.begin(SettingsTab.Wellbeing, direction = +1)
            // Stale seek, settle, and revert must all be ignored.
            swap.seek(0.8f, staleToken)
            swap.settle(staleToken)
            swap.revert(staleToken)
            assertEquals(SettingsTab.Wellbeing, swap.front)
            assertEquals(SettingsTab.Settings, swap.behind)
            assertEquals(0f, swap.progress.value, 0.001f)

            // Active revert puts Settings back cleanly.
            swap.seek(0.4f, activeToken)
            swap.revert(activeToken)
            assertEquals(SettingsTab.Settings, swap.front)
            assertNull(swap.behind)
            assertEquals(1f, swap.progress.value, 0.001f)
        }
    }

    // --- FloatingPill (Compose UI test) ---

    @Test
    fun floatingPillSwitchesTabsExposesSelectedSemanticsAndHasNoFocusTrap() {
        val tabs = listOf(
            PillTab("Settings", PillSymbols.Settings, PillSymbols.SettingsFilled),
            PillTab("Gallery", PillSymbols.Style, PillSymbols.StyleFilled),
            PillTab("Wellbeing", PillSymbols.Spa, PillSymbols.SpaFilled)
        )
        var selected by mutableIntStateOf(0)
        val beforeRequester = FocusRequester()
        var afterFocused = false
        var focusManager: FocusManager? = null
        var inputModeManager: InputModeManager? = null

        compose.setContent {
            MaterialTheme {
                focusManager = LocalFocusManager.current
                inputModeManager = LocalInputModeManager.current
                Column {
                    Button(
                        onClick = {},
                        modifier = Modifier.focusRequester(beforeRequester)
                    ) { Text("Before") }

                    FloatingPill(
                        tabs = tabs,
                        selected = selected,
                        indicator = { selected.toFloat() },
                        onSelect = { selected = it },
                        largeText = false,
                        modifier = Modifier
                            .width(360.dp)
                            .height(PILL_HEIGHT)
                    )

                    Button(
                        onClick = {},
                        modifier = Modifier.onFocusChanged { if (it.isFocused) afterFocused = true }
                    ) { Text("After") }
                }
            }
        }
        compose.waitForIdle()

        // Verify Tab role and initial selection semantics.
        compose.onNodeWithContentDescription("Settings")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
            .assertIsSelected()
        compose.onNodeWithContentDescription("Gallery")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
            .assertIsNotSelected()
        compose.onNodeWithContentDescription("Wellbeing")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
            .assertIsNotSelected()

        // Clicking Wellbeing updates selected state and semantics.
        compose.onNodeWithContentDescription("Wellbeing").performClick()
        compose.waitForIdle()
        assertEquals(2, selected)
        compose.onNodeWithContentDescription("Wellbeing").assertIsSelected()
        compose.onNodeWithContentDescription("Settings").assertIsNotSelected()

        // Clicking Gallery updates selected state and semantics.
        compose.onNodeWithContentDescription("Gallery").performClick()
        compose.waitForIdle()
        assertEquals(1, selected)
        compose.onNodeWithContentDescription("Gallery").assertIsSelected()

        // Switch into keyboard input mode so selectable/clickable focus targets participate in focus traversal.
        compose.runOnIdle {
            requireNotNull(inputModeManager).requestInputMode(InputMode.Keyboard)
            beforeRequester.requestFocus()
            val fm = requireNotNull(focusManager)
            repeat(10) {
                if (!afterFocused) fm.moveFocus(FocusDirection.Next)
            }
        }
        compose.waitForIdle()
        assertTrue("Focus must traverse through FloatingPill to following control without trapping", afterFocused)
    }

    @Test
    fun floatingPillLargeTextModePreservesTabDescriptionsAndSelection() {
        val tabs = listOf(
            PillTab("Settings", PillSymbols.Settings, PillSymbols.SettingsFilled),
            PillTab("Gallery", PillSymbols.Style, PillSymbols.StyleFilled),
            PillTab("Wellbeing", PillSymbols.Spa, PillSymbols.SpaFilled)
        )
        var selected by mutableIntStateOf(0)

        compose.setContent {
            MaterialTheme {
                FloatingPill(
                    tabs = tabs,
                    selected = selected,
                    indicator = { selected.toFloat() },
                    onSelect = { selected = it },
                    largeText = true,
                    modifier = Modifier
                        .width(420.dp)
                        .height(PILL_HEIGHT)
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithContentDescription("Settings").assertIsSelected()
        compose.onNodeWithContentDescription("Gallery").performClick()
        compose.waitForIdle()
        assertEquals(1, selected)
        compose.onNodeWithContentDescription("Gallery").assertIsSelected()
    }

    private fun makeAppDay(
        totalSec: Int,
        opens: Int = 2,
        over15: Int = 0,
        notifications: Int = 0,
        followed: Int = 0
    ): AppDay = AppDay(
        totalSec = totalSec,
        hours = IntArray(24) { if (it == 10) totalSec else 0 },
        opens = opens,
        longestSec = totalSec,
        over15 = over15,
        notifications = notifications,
        followed = followed
    )

    private fun makeDay(
        date: LocalDate,
        totalSec: Int,
        apps: Map<String, AppDay>,
        complete: Boolean,
        longestOnStartMin: Int? = 600,
        longestOnLenMin: Int? = 30,
        longestOnEndMin: Int? = 630
    ): DaySummary = DaySummary(
        date = date,
        totalSec = totalSec,
        hours = IntArray(24) { if (it == 10) totalSec else 0 },
        unlocks = IntArray(24) { if (it == 10) 8 else 0 },
        notifications = IntArray(24) { if (it == 10) 4 else 0 },
        apps = apps,
        unlocksAfterNotification = 2,
        firstAfterOwnUnlock = mapOf("com.example.browser" to 3),
        firstUseMin = 480,
        firstApp = "com.example.browser",
        lastUseMin = 1320,
        phoneDownStartMin = -60,
        awayStartMin = null,
        awayLenMin = null,
        notificationsWhileDown = 1,
        complete = complete,
        longestOnStartMin = longestOnStartMin,
        longestOnLenMin = longestOnLenMin,
        longestOnEndMin = longestOnEndMin
    )
}
