package com.pixel.intelligentsearch.feature.tabs.gallery

import android.content.Context
import androidx.compose.runtime.snapshots.Snapshot
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.put
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.time.LocalDate
import java.util.Collections

@RunWith(RobolectricTestRunner::class)
class LookCodeAndGalleryStateTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val today: LocalDate = LocalDate.of(2026, 8, 12) // ISO week 33 (historically hit index 0 = "classic")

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

    @Test
    fun lookCodeRoundTripsCustomGIconLosslessly() {
        val original = Look(
            id = "s1",
            name = "My Custom G",
            dyn = false,
            hero = Design.MATERIAL,
            system = StyleSpec(subtheme = "Custom", gIcon = G_CUSTOM, hue = 210, saturation = 60, lightness = 40),
            material = StyleSpec(subtheme = "Custom", gIcon = G_CUSTOM, hue = 210, saturation = 75, lightness = 55, outline = 6),
            search = SearchLook(theme = ThemeChoice.Dark, blur = 70, transparency = 30),
            origin = Origin.Saved
        )

        val code = LookCode.encode(original)
        val decoded = LookCode.decode(code)

        assertNotNull("LookCode with G_CUSTOM must decode cleanly", decoded)
        assertEquals("My Custom G", decoded!!.name)
        assertEquals(Design.MATERIAL, decoded.hero)
        assertEquals(G_CUSTOM, decoded.system.gIcon)
        assertEquals(G_CUSTOM, decoded.material.gIcon)
        assertEquals("Custom", gName(G_CUSTOM))
    }

    @Test
    fun renameValidationAlignsWithShortNameSoRenamedLooksRoundTripWithoutFallback() {
        val state = GalleryState(today)
        val ink = BUILT_IN_LOOKS.first { it.id == "ink" }
        val saved = state.store(ink, "Night")

        // Names that shortName() rejects must also be rejected during rename so sharing never destroys them into "Shared look".
        val invalidNames = listOf("Night (OLED)", "Look!", "Blue/Green", "Tag #1", "A + B", "a".repeat(25), "   ")
        for (bad in invalidNames) {
            assertNotNull("Expected validation error for '$bad'", state.validateName(bad, except = saved.id))
            assertNotNull("Expected rename error for '$bad'", state.rename(saved.id, bad))
        }
        assertEquals("Night", state.saved.first().name)

        // Valid names normalize cleanly and survive LookCode encode -> decode verbatim.
        val validInputs = listOf(
            "O'Brien & Co. 2_a-b" to "O'Brien & Co. 2_a-b",
            "  My   Calm  Look  " to "My Calm Look"
        )
        for ((raw, expected) in validInputs) {
            assertNull("Expected '$raw' to be accepted", state.rename(saved.id, raw))
            val updated = state.saved.first()
            assertEquals(expected, updated.name)
            val decoded = LookCode.decode(LookCode.encode(updated))
            assertNotNull(decoded)
            assertEquals(expected, decoded!!.name)
        }
    }

    @Test
    fun corruptStoredEntryIsQuarantinedAndDoesNotFreezeFutureSaves() = runBlocking {
        val prefs = GalleryLive.prefs(context)
        val validKept = GalleryKept(
            current = null,
            before = null,
            saved = listOf(BUILT_IN_LOOKS.first { it.id == "ink" }.copy(id = "s1", name = "Good Ink", origin = Origin.Saved, base = "ink")),
            seq = 1,
            row = 5,
            hero = weekKey(today) to "neon"
        )
        val corruptedRoot = JSONObject(GalleryDisk.json(validKept)).apply {
            val savedArr = getJSONArray("saved")
            savedArr.put(JSONObject().put("corrupt", true))
            put("saved", savedArr)
        }
        prefs.edit(commit = true) { put(SettingsManager.GALLERY_LOOKS, corruptedRoot.toString()) }

        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val state = GalleryState(today)
            state.attach(context, scope)
            state.awaitInitialLoad()

            assertEquals(listOf("Good Ink"), state.saved.map { it.name })
            val quarantine = File(context.noBackupFilesDir, "gallery_looks.damaged.json")
            assertTrue("Corrupt raw payload should be quarantined", quarantine.isFile)

            // Future saves must persist instead of being frozen by keepStored.
            val paper = BUILT_IN_LOOKS.first { it.id == "paper" }
            state.store(paper, "Fresh Paper")
            Snapshot.sendApplyNotifications()

            withTimeout(3_000L) {
                while (GalleryDisk.read(prefs)?.saved?.any { it.name == "Fresh Paper" } != true) {
                    delay(20)
                }
            }
            val persisted = GalleryDisk.read(prefs)
            assertNotNull(persisted)
            assertFalse(persisted!!.partial)
            assertEquals(listOf("Good Ink", "Fresh Paper"), persisted.saved.map { it.name })
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun newerSchemaVersionStillPreventsOverwritingStoredData() = runBlocking {
        val prefs = GalleryLive.prefs(context)
        val futureJson = JSONObject()
            .put("version", SettingsManager.GALLERY_LOOKS_VERSION + 1)
            .put("saved", JSONArray())
            .toString()
        prefs.edit(commit = true) { put(SettingsManager.GALLERY_LOOKS, futureJson) }

        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val state = GalleryState(today)
            state.attach(context, scope)
            state.awaitInitialLoad()

            state.store(BUILT_IN_LOOKS.first { it.id == "ink" }, "Local Save")
            Snapshot.sendApplyNotifications()
            delay(150)

            assertEquals(futureJson, GalleryDisk.raw(prefs))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun commitAndUndoRunLiveApplyOffMainThreadInFifoOrder() = runBlocking {
        val mainThread = Thread.currentThread()
        val recorded = Collections.synchronizedList(ArrayList<Pair<Thread, String>>())
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val state = GalleryState(today)
            state.applyLive = { ctx, look ->
                recorded += Thread.currentThread() to look.id
                GalleryLive.applyOffMain(ctx, look)
            }
            state.attach(context, scope)
            state.awaitInitialLoad()

            val ink = BUILT_IN_LOOKS.first { it.id == "ink" }
            val result = state.commit(ink) {}
            assertTrue(result is Commit.Done)
            assertTrue(state.undo())
            state.awaitPendingApply()

            assertEquals(2, recorded.size)
            assertTrue("All GalleryLive writes must run off the main thread", recorded.all { it.first !== mainThread })
            assertEquals("ink", recorded[0].second)
            assertEquals(GalleryLive.LIVE_ID, recorded[1].second)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun undoAfterAutoSavingUnsavedLookDoesNotLeakMyLookSlot() {
        val state = GalleryState(today)
        val ink = BUILT_IN_LOOKS.first { it.id == "ink" }
        val neon = BUILT_IN_LOOKS.first { it.id == "neon" }

        assertEquals(Origin.Mine, state.current.origin)
        assertTrue(state.saved.isEmpty())

        repeat(5) { idx ->
            val target = if (idx % 2 == 0) ink else neon
            val commit = state.commit(target) {}
            assertTrue(commit is Commit.Done)
            assertEquals(1, state.saved.size)
            assertEquals(target.id, state.current.id)

            assertTrue(state.undo())
            assertTrue("Undo must reclaim the auto-saved My look slot", state.saved.isEmpty())
            assertEquals(Origin.Mine, state.current.origin)
            assertEquals(GalleryLive.LIVE_ID, state.current.id)
        }
    }

    @Test
    fun beforeRestoreMatchesStableIdAfterRenameOrResyncCopy() {
        val state = GalleryState(today)
        val ink = BUILT_IN_LOOKS.first { it.id == "ink" }
        val paper = BUILT_IN_LOOKS.first { it.id == "paper" }

        val stored = state.store(ink, "Evening Ink")
        state.commit(stored) {}
        state.commit(paper) {}
        val staleBeforeRef = state.before!!
        assertEquals(stored.id, staleBeforeRef.id)

        // Renaming replaces state.before with a new Look instance having the same id.
        assertNull(state.rename(stored.id, "Renamed Ink"))
        assertNotSame(staleBeforeRef, state.before)
        assertEquals("Renamed Ink", state.before!!.name)

        // Restoring with the stale instance must still take the restore path via stable id comparison.
        val restore = state.commit(staleBeforeRef, viaBefore = true) {}
        assertTrue(restore is Commit.Done)
        assertEquals(
            "Your look from before is back on your search bar and search page.",
            (restore as Commit.Done).snack.message
        )
        assertEquals(stored.id, state.current.id)
        assertEquals("Renamed Ink", state.current.name)
    }

    @Test
    fun lookOfTheWeekAlwaysResolvesToActiveCatalogLookAndRejectsOrphanClassic() = runBlocking {
        val catalog = ALL_CATALOG_ORDER.toHashSet()
        // Check every day across a full year (all 52/53 ISO weeks), including weeks where week % pool == 0.
        var d = LocalDate.of(2026, 1, 1)
        repeat(370) {
            val pick = lookOfTheWeek(d, currentId = "")
            assertTrue("Look of the Week '${pick.id}' on $d must be in ALL_CATALOG_ORDER", pick.id in catalog)
            assertTrue("Look of the Week must never be orphan 'classic'", pick.id != "classic")
            val skipped = lookOfTheWeek(d, currentId = pick.id)
            assertTrue(skipped.id in catalog)
            assertTrue(skipped.id != pick.id)
            assertTrue(skipped.id != "classic")
            d = d.plusDays(1)
        }

        // Stored hero "classic" from disk must also fall back to an existing catalog look.
        val prefs = GalleryLive.prefs(context)
        val orphanHeroJson = GalleryDisk.json(
            GalleryKept(current = null, before = null, saved = emptyList(), seq = 0, row = 5, hero = weekKey(today) to "classic")
        )
        prefs.edit(commit = true) { put(SettingsManager.GALLERY_LOOKS, orphanHeroJson) }

        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val state = GalleryState(today)
            state.attach(context, scope)
            state.awaitInitialLoad()

            assertTrue("Loaded hero '${state.hero.id}' must be in active catalog", state.hero.id in catalog)
            assertTrue("Loaded hero must not be orphan 'classic'", state.hero.id != "classic")
        } finally {
            scope.cancel()
        }
    }
}
