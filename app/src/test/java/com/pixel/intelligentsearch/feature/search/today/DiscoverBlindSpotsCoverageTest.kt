package com.pixel.intelligentsearch.feature.search.today

import android.app.Application
import android.app.KeyguardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.Process
import android.provider.Settings
import android.view.WindowManager
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.put
import com.pixel.intelligentsearch.feature.search.today.cards.AppCardData
import com.pixel.intelligentsearch.feature.search.today.cards.AppCardState
import com.pixel.intelligentsearch.feature.search.today.cards.CARD_SHAPES
import com.pixel.intelligentsearch.feature.search.today.cards.CardForm
import com.pixel.intelligentsearch.feature.search.today.cards.CardFrame
import com.pixel.intelligentsearch.feature.search.today.cards.CardKind
import com.pixel.intelligentsearch.feature.search.today.cards.CardSpec
import com.pixel.intelligentsearch.feature.search.today.cards.DiscoverLayout
import com.pixel.intelligentsearch.feature.search.today.cards.DiscoverLayoutPreset
import com.pixel.intelligentsearch.feature.search.today.cards.ShapedContent
import com.pixel.intelligentsearch.feature.search.today.cards.SiteData
import com.pixel.intelligentsearch.feature.search.today.cards.SnapLayout
import com.pixel.intelligentsearch.feature.search.today.cards.SnapModel
import com.pixel.intelligentsearch.feature.search.today.cards.SnapRow
import com.pixel.intelligentsearch.feature.search.today.cards.grid.cardLayoutStore
import com.pixel.intelligentsearch.feature.search.today.cards.grid.decodeLayout
import com.pixel.intelligentsearch.feature.search.today.cards.grid.encodeLayout
import com.pixel.intelligentsearch.feature.search.today.cards.grid.normalizedLayout
import com.pixel.intelligentsearch.feature.search.today.cards.grid.restoreLayout
import com.pixel.intelligentsearch.feature.search.today.cards.shape.CardOutline
import com.pixel.intelligentsearch.feature.search.today.cards.shape.CardOutlineShape
import com.pixel.intelligentsearch.feature.search.today.cards.shape.CardShapes
import com.pixel.intelligentsearch.feature.search.today.cards.shape.OUTLINE_POINTS
import com.pixel.intelligentsearch.feature.search.today.cards.shape.ShapeClass
import com.pixel.intelligentsearch.feature.search.today.cards.shape.leastMainUnits
import com.pixel.intelligentsearch.feature.search.today.cards.shape.mainFits
import com.pixel.intelligentsearch.feature.search.today.cards.shape.mainUnits
import com.pixel.intelligentsearch.feature.search.today.cards.shape.shapedTextScale
import com.pixel.intelligentsearch.feature.search.today.cards.site.SITE_TITLE_MAX
import com.pixel.intelligentsearch.feature.search.today.cards.site.SiteAddress
import com.pixel.intelligentsearch.feature.search.today.cards.site.SiteAddressResult
import com.pixel.intelligentsearch.feature.search.today.cards.site.SiteRefusal
import com.pixel.intelligentsearch.feature.search.today.cards.site.cleanSiteText
import com.pixel.intelligentsearch.feature.search.today.cards.site.decodeEntities
import com.pixel.intelligentsearch.feature.search.today.cards.site.decodeSitePage
import com.pixel.intelligentsearch.feature.search.today.cards.site.normalizeSiteAddress
import com.pixel.intelligentsearch.feature.search.today.cards.site.parseSiteHead
import com.pixel.intelligentsearch.feature.search.today.cards.site.resolveSiteAddress
import com.pixel.intelligentsearch.feature.search.today.cards.widget.CardRecord
import com.pixel.intelligentsearch.feature.search.today.cards.widget.HOLD_MS
import com.pixel.intelligentsearch.feature.search.today.cards.widget.MAX_ROWS
import com.pixel.intelligentsearch.feature.search.today.cards.widget.MAX_TEXT
import com.pixel.intelligentsearch.feature.search.today.cards.widget.ReadVerdict
import com.pixel.intelligentsearch.feature.search.today.cards.widget.SnapCandidate
import com.pixel.intelligentsearch.feature.search.today.cards.widget.SnapCodec
import com.pixel.intelligentsearch.feature.search.today.cards.widget.applyRead
import com.pixel.intelligentsearch.installActivityFor
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowBinder
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
class DiscoverBlindSpotsCoverageTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private var activeService: DiscoverOverlayService? = null

    @Before
    fun setUp() = runBlocking {
        Settings.Global.putFloat(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        SettingsManager.storedPrefs(app).edit(commit = true) {
            clear()
            put(SettingsManager.SEARCH_WEB, true)
            put(SettingsManager.SEARCH_ENGINE, "Google")
        }
        val store = cardLayoutStore(app)
        withTimeout(5_000) { store.isLoaded.first { it } }
        store.update(DiscoverLayout.DEFAULT)
    }

    @After
    fun tearDown() {
        activeService?.onDestroy()
        activeService = null
        ShadowBinder.reset()
        Settings.Global.putFloat(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        SettingsManager.storedPrefs(app).edit(commit = true) { clear() }
        app.getSharedPreferences("discover_cards", Context.MODE_PRIVATE).edit(commit = true) { clear() }
        runCatching {
            val field = Class.forName("com.pixel.intelligentsearch.feature.search.today.QuickControlsCardKt")
                .getDeclaredField("chosenControls")
            field.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            (field.get(null) as kotlinx.coroutines.flow.MutableStateFlow<Any?>).value = null
        }
        cardLayoutStore(app).update(DiscoverLayout.DEFAULT)
    }

    // --- DiscoverOverlayService: Binder protocol, UID isolation, scroll clamping & coalescing ---

    @Test
    fun overlayServiceEnforcesBinderProtocolPerUidSessionAndScrollClampingCoalescing() {
        val service = Robolectric.setupService(DiscoverOverlayService::class.java).also { activeService = it }
        shadowOf(app.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(false)
        installActivityFor(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
            ComponentName(LAUNCHER_PKG, "$LAUNCHER_PKG.Home")
        )
        shadowOf(app.packageManager).setPackagesForUid(LAUNCHER_UID, LAUNCHER_PKG)
        shadowOf(app.packageManager).setPackagesForUid(FOREIGN_UID, FOREIGN_PKG)

        val binder = service.onBind(Intent(DiscoverOverlayService.ACTION_WINDOW_OVERLAY))

        fun transact(code: Int, writeToken: Boolean = true, write: (Parcel) -> Unit = {}): Pair<Boolean, Parcel> {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            if (writeToken) data.writeInterfaceToken(DiscoverOverlayService.INTERFACE_OVERLAY)
            write(data)
            data.setDataPosition(0)
            val ok = try {
                binder.transact(code, data, reply, 0)
            } finally {
                data.recycle()
            }
            reply.setDataPosition(0)
            return ok to reply
        }

        // INTERFACE_TRANSACTION returns the ILauncherOverlay interface descriptor.
        val (ifaceOk, ifaceReply) = transact(IBinder.INTERFACE_TRANSACTION, writeToken = false)
        try {
            assertTrue(ifaceOk)
            assertEquals(DiscoverOverlayService.INTERFACE_OVERLAY, ifaceReply.readString())
        } finally {
            ifaceReply.recycle()
        }

        // Unauthorized caller is rejected for TX_WINDOW_ATTACHED, TX_START_SCROLL, TX_ON_SCROLL, TX_END_SCROLL.
        ShadowBinder.setCallingUid(FOREIGN_UID)
        for (tx in listOf(
            DiscoverOverlayService.TX_START_SCROLL,
            DiscoverOverlayService.TX_ON_SCROLL,
            DiscoverOverlayService.TX_END_SCROLL,
            DiscoverOverlayService.TX_WINDOW_ATTACHED
        )) {
            val (ok, r) = transact(tx)
            r.recycle()
            assertFalse("Unauthorized UID must be rejected for tx $tx", ok)
        }

        // Authorized default home launcher checks content flag and attaches window.
        ShadowBinder.setCallingUid(LAUNCHER_UID)
        val (hasContentOk, hasContentReply) = transact(DiscoverOverlayService.TX_HAS_OVERLAY_CONTENT)
        try {
            assertTrue(hasContentOk)
            hasContentReply.readException()
            assertEquals(1, hasContentReply.readInt())
        } finally {
            hasContentReply.recycle()
        }

        val lp = WindowManager.LayoutParams().apply { token = Binder() }
        val (attachOk, attachReply) = transact(DiscoverOverlayService.TX_WINDOW_ATTACHED) { data ->
            data.writeInt(1)
            lp.writeToParcel(data, 0)
            data.writeStrongBinder(Binder())
            data.writeInt(0)
        }
        attachReply.recycle()
        assertTrue(attachOk)
        ShadowLooper.idleMainLooper()
        assertTrue(service.hasAttachedSessionForTest())
        assertEquals(LAUNCHER_UID, service.activeSessionOwnerUidForTest())

        // Different authorized UID (Process.myUid()) cannot hijack or scroll the active launcher session.
        ShadowBinder.setCallingUid(Process.myUid())
        val (hijackOk, hijackReply) = transact(DiscoverOverlayService.TX_START_SCROLL)
        hijackReply.recycle()
        assertFalse(hijackOk)

        // Owning launcher UID drives TX_START_SCROLL -> burst TX_ON_SCROLL coalescing -> clamping -> TX_END_SCROLL.
        ShadowBinder.setCallingUid(LAUNCHER_UID)
        val (startOk, startReply) = transact(DiscoverOverlayService.TX_START_SCROLL)
        startReply.recycle()
        assertTrue(startOk)
        ShadowLooper.idleMainLooper()
        assertTrue(service.isMountedForTest())

        // Rapid burst before draining main looper coalesces to the latest progress (0.72f).
        for (p in listOf(0.15f, 0.42f, 0.72f)) {
            val (sOk, sReply) = transact(DiscoverOverlayService.TX_ON_SCROLL) { it.writeFloat(p) }
            sReply.recycle()
            assertTrue(sOk)
        }
        ShadowLooper.idleMainLooper()
        assertEquals(0.72f, service.currentProgressForTest(), 0.001f)

        // Out-of-range progress values clamp cleanly to [0f, 1f].
        val (hiOk, hiReply) = transact(DiscoverOverlayService.TX_ON_SCROLL) { it.writeFloat(2.5f) }
        hiReply.recycle()
        assertTrue(hiOk)
        ShadowLooper.idleMainLooper()
        assertEquals(1f, service.currentProgressForTest(), 0.001f)

        val (loOk, loReply) = transact(DiscoverOverlayService.TX_ON_SCROLL) { it.writeFloat(-0.8f) }
        loReply.recycle()
        assertTrue(loOk)
        ShadowLooper.idleMainLooper()
        assertEquals(0f, service.currentProgressForTest(), 0.001f)

        // Start a fresh scroll gesture so prior clamping jumps carry zero stale fling velocity;
        // ending above settle threshold (0.60 >= 0.35) settles cleanly to 1f with animator scale 0.
        val (freshStartOk, freshStartReply) = transact(DiscoverOverlayService.TX_START_SCROLL)
        freshStartReply.recycle()
        assertTrue(freshStartOk)
        ShadowLooper.idleMainLooper()
        val (midOk, midReply) = transact(DiscoverOverlayService.TX_ON_SCROLL) { it.writeFloat(0.6f) }
        midReply.recycle()
        assertTrue(midOk)
        ShadowLooper.idleMainLooper()
        val (endOk, endReply) = transact(DiscoverOverlayService.TX_END_SCROLL)
        endReply.recycle()
        assertTrue(endOk)
        ShadowLooper.idleMainLooper()
        assertEquals(1f, service.currentProgressForTest(), 0.001f)

        // Config-change detach preserves progress; non-config detach clears session cleanly.
        val (cfgDetachOk, cfgDetachReply) = transact(DiscoverOverlayService.TX_WINDOW_DETACHED) { it.writeInt(1) }
        cfgDetachReply.recycle()
        assertTrue(cfgDetachOk)
        ShadowLooper.idleMainLooper()
        assertFalse(service.hasAttachedSessionForTest())
        assertEquals(1f, service.preservedConfigProgressForTest() ?: -1f, 0.001f)
    }

    // --- CardLayoutStore: v1 -> v2 -> v3 migration, Bento default, presets, reset, corrupt fallback ---

    @Test
    fun cardLayoutStoreMigratesV1AndV2ToV3AndHandlesCorruptFallback() {
        // v1 grid layout -> freeform frames, shaped square card, and app shape upgraded to live card >= 0.5 width.
        val v1Json = JSONObject()
            .put("version", 1)
            .put(
                "cards",
                JSONArray()
                    .put(JSONObject().put("id", "up_next").put("kind", "up_next").put("natural", 4))
                    .put(JSONObject().put("id", "weather").put("kind", "weather").put("columns", 2).put("rows", 2))
                    .put(JSONObject().put("id", "app-1").put("kind", "app").put("widgetId", 77).put("columns", 1).put("rows", 2))
            )
            .put("hidden", JSONArray().put("year"))
            .toString()

        val migratedV1 = decodeLayout(v1Json)
        val v1Weather = migratedV1.cards.first { it.kind == CardKind.WEATHER }
        assertEquals(CardForm.SHAPE, v1Weather.form)
        assertEquals(0.5f, v1Weather.frame.width, 0.001f)
        val v1App = migratedV1.cards.first { it.kind == CardKind.APP }
        assertEquals(CardForm.CARD, v1App.form)
        assertEquals(0.5f, v1App.frame.width, 0.001f)
        assertTrue(CardKind.YEAR in migratedV1.hidden)

        // v2 layout with APP in shape form is upgraded to CARD with width >= 0.5 on v3 decode.
        val v2Json = JSONObject()
            .put("version", 2)
            .put(
                "cards",
                JSONArray().put(
                    JSONObject()
                        .put("id", "app-v2")
                        .put("kind", "app")
                        .put("widgetId", 88)
                        .put("x", 0.0)
                        .put("width", 0.25)
                        .put("form", "shape")
                        .put("shape", "sunny")
                )
            )
            .toString()
        val migratedV2 = decodeLayout(v2Json)
        val v2App = migratedV2.cards.first { it.id == "app-v2" }
        assertEquals(CardForm.CARD, v2App.form)
        assertEquals(0.5f, v2App.frame.width, 0.001f)

        // v3 layout preserves explicit APP shape choice and narrow width.
        val v3Json = encodeLayout(
            DiscoverLayout(
                DiscoverLayout.BENTO.cards + CardSpec(
                    id = "app-v3",
                    kind = CardKind.APP,
                    frame = CardFrame(x = 0f, width = 0.35f),
                    form = CardForm.SHAPE,
                    shape = "gem",
                    widgetId = 99
                )
            )
        )
        val decodedV3 = decodeLayout(v3Json)
        val v3App = decodedV3.cards.first { it.id == "app-v3" }
        assertEquals(CardForm.SHAPE, v3App.form)
        assertEquals(0.35f, v3App.frame.width, 0.001f)
        assertEquals("gem", v3App.shape)

        // Corrupt, empty, and future-version JSON fall back cleanly to DiscoverLayout.DEFAULT (full width).
        assertEquals(DiscoverLayout.CLASSIC, DiscoverLayout.DEFAULT)
        assertEquals(DiscoverLayout.DEFAULT, decodeLayout(null))
        assertEquals(DiscoverLayout.DEFAULT, decodeLayout(""))
        assertEquals(DiscoverLayout.DEFAULT, decodeLayout("{not valid json"))
        assertEquals(DiscoverLayout.DEFAULT, decodeLayout("""{"version":99,"cards":[]}"""))

        // normalizedLayout cleans invalid cards, NaN frames, unknown shapes, and non-shaped controls.
        val dirty = DiscoverLayout(
            cards = listOf(
                CardSpec(id = "bad-site", kind = CardKind.SITE, url = "   "),
                CardSpec(id = "bad-app", kind = CardKind.APP, widgetId = 0),
                CardSpec(
                    id = "controls",
                    kind = CardKind.CONTROLS,
                    frame = CardFrame(x = Float.NaN, width = 0.01f, height = 5000f, gap = -5f),
                    form = CardForm.SHAPE,
                    shape = "not_a_shape"
                )
            ),
            hidden = setOf(CardKind.CONTROLS)
        )
        val clean = normalizedLayout(dirty)
        assertTrue(clean.cards.none { it.kind == CardKind.SITE })
        assertTrue(clean.cards.none { it.kind == CardKind.APP })
        val controls = clean.cards.first { it.kind == CardKind.CONTROLS }
        assertEquals(CardForm.CARD, controls.form)
        assertEquals(CARD_SHAPES.first(), controls.shape)
        assertEquals(0.1f, controls.frame.width, 0.001f)
        assertEquals(900f, controls.frame.height, 0.001f)
        assertEquals(0f, controls.frame.gap, 0.001f)
        assertFalse(CardKind.CONTROLS in clean.hidden)
    }

    @Test
    fun cardLayoutStoreSwitchesPresetsAndResetsWhilePreservingCustomCardsAndPrivacy() {
        val store = cardLayoutStore(app)
        val customSite = CardSpec(id = "site-keep", kind = CardKind.SITE, url = "https://example.org/")
        val initial = DiscoverLayout(
            cards = DiscoverLayout.BENTO.cards.map {
                if (it.kind == CardKind.CATCH_UP) it.copy(private = true) else it
            } + customSite,
            hidden = setOf(CardKind.WORD)
        )
        store.update(initial)

        store.applyPreset(DiscoverLayoutPreset.CLASSIC)
        assertEquals(DiscoverLayoutPreset.CLASSIC, DiscoverLayout.matchingPreset(store.layout.value))
        assertTrue(store.layout.value.cards.any { it.id == "site-keep" })
        assertTrue(store.layout.value.cards.first { it.kind == CardKind.CATCH_UP }.private)
        assertTrue(store.layout.value.hidden.isEmpty())

        store.applyPreset(DiscoverLayoutPreset.COMPACT)
        assertEquals(DiscoverLayoutPreset.COMPACT, DiscoverLayout.matchingPreset(store.layout.value))
        assertTrue(store.layout.value.cards.any { it.id == "site-keep" })

        store.resetLayout()
        assertEquals(DiscoverLayoutPreset.CLASSIC, DiscoverLayout.matchingPreset(store.layout.value))
        assertTrue(store.layout.value.cards.any { it.id == "site-keep" })
        assertTrue(store.layout.value.cards.first { it.kind == CardKind.CATCH_UP }.private)
    }

    // --- DiscoverBackup: round-trip + SITE guard + untrusted rejection ---

    @Test
    fun discoverBackupRoundTripsControlsAndLayoutAndRejectsUntrustedInputs() {
        val store = cardLayoutStore(app)
        val localSite = CardSpec(id = "local-1", kind = CardKind.SITE, url = "https://docs.example/")
        val localApp = CardSpec(id = "app-1", kind = CardKind.APP, widgetId = 55)
        val arranged = DiscoverLayout(
            cards = DiscoverLayout.CLASSIC.cards.filter { it.kind != CardKind.TOMORROW } + localSite + localApp,
            hidden = setOf(CardKind.TOMORROW)
        )
        store.update(arranged)
        assertTrue(restoreQuickControls(app, "dnd,wifi,dark"))

        // Persist synchronously so layoutForBackup reads the saved key.
        app.getSharedPreferences("discover_cards", Context.MODE_PRIVATE).edit(commit = true) {
            putString("layout", encodeLayout(arranged))
        }

        val backup = DiscoverBackup(app)
        val exported = backup.export()
        assertTrue(exported.isNotBlank())
        val exportedRoot = JSONObject(exported)
        assertEquals("dnd,wifi,dark", exportedRoot.getString("controls"))
        // Device-local APP widgets must be excluded from backup export.
        assertFalse(decodeLayout(exportedRoot.getString("layout")).cards.any { it.kind == CardKind.APP })

        // Restoring exported backup + injected foreign site strips foreign site and keeps local site & local app.
        val tamperedLayout = DiscoverLayout(
            cards = DiscoverLayout.COMPACT.cards +
                localSite +
                CardSpec(id = "evil", kind = CardKind.SITE, url = "https://beacon.invalid/track"),
            hidden = emptySet()
        )
        val tamperedBackup = JSONObject()
            .put("layout", encodeLayout(tamperedLayout))
            .put("controls", "flashlight,saver")
            .toString()
        assertEquals(2, backup.restore(tamperedBackup))
        assertEquals("flashlight,saver", savedQuickControls(app))
        val after = store.layout.value
        assertEquals(listOf("https://docs.example/"), after.cards.filter { it.kind == CardKind.SITE }.map { it.url })
        assertEquals(listOf(55), after.cards.filter { it.kind == CardKind.APP }.map { it.widgetId })

        // Untrusted / malformed / oversized / future-version backups return 0 without mutating state.
        assertEquals(0, backup.restore(""))
        assertEquals(0, backup.restore("{broken"))
        assertEquals(0, backup.restore("""{"layout":"not-json","controls":"unknown_key_only"}"""))
        assertFalse(restoreLayout(app, """{"version": 99, "cards": []}"""))
        assertFalse(restoreLayout(app, " ".repeat(10) + "a".repeat(260 * 1024)))
    }

    // --- SnapCodec & SnapTrust ---

    @Test
    fun snapCodecRoundTripsSanitizesAndRejectsTamperedOrOversizedPayloads() {
        val hero = SnapModel(
            layout = SnapLayout.HERO,
            hero = "72°",
            number = 72.5,
            from = 68.0,
            unit = "°F",
            decimals = 1,
            duration = false,
            labels = listOf("Sunny", "High 78°")
        )
        val encodedWithFrom = SnapCodec.encode(hero, withFrom = true)
        val decodedWithFrom = requireNotNull(SnapCodec.decode(encodedWithFrom))
        assertEquals(hero, decodedWithFrom)

        val encodedWithoutFrom = SnapCodec.encode(hero, withFrom = false)
        val decodedWithoutFrom = requireNotNull(SnapCodec.decode(encodedWithoutFrom.toString()))
        assertEquals(hero.copy(from = null), decodedWithoutFrom)

        val listModel = SnapModel(
            layout = SnapLayout.LIST,
            title = "Markets",
            rows = listOf(SnapRow("51,285.73", "Dow Jones", "+0.46%"))
        )
        assertEquals(listModel, SnapCodec.decode(SnapCodec.encode(listModel, withFrom = false)))

        // Tampered / malformed / oversized payloads are rejected or strictly sanitized and capped.
        assertNull(SnapCodec.decode(null as JSONObject?))
        assertNull(SnapCodec.decode("{invalid"))
        assertNull(SnapCodec.decode("""{"layout":"NON_EXISTENT"}"""))

        val dirtyJson = JSONObject()
            .put("layout", "LIST")
            .put("title", "Bad\u202ERLO\u0000Title   " + "X".repeat(120))
            .put("decimals", 99)
            .put("day", 99)
            .put("weekday", -3)
            .put("labels", JSONArray(listOf("L1", "L2", "L3", "L4", "L5")))
            .put(
                "rows",
                JSONArray().apply {
                    repeat(MAX_ROWS + 5) { idx ->
                        put(JSONObject().put("v", "val$idx").put("n", "row$idx").put("c", "+1%"))
                    }
                }
            )
        val sanitized = requireNotNull(SnapCodec.decode(dirtyJson))
        assertFalse(sanitized.title.contains('\u202E'))
        assertFalse(sanitized.title.contains('\u0000'))
        assertTrue(sanitized.title.length <= MAX_TEXT)
        assertTrue(sanitized.title.endsWith("…"))
        assertEquals(6, sanitized.decimals)
        assertEquals(31, sanitized.day)
        assertEquals(0, sanitized.weekday)
        assertEquals(3, sanitized.labels.size)
        assertEquals(MAX_ROWS, sanitized.rows.size)
    }

    @Test
    fun snapTrustHoldsUntrustedDowngradesAndCountsUpValidNumberUpdates() {
        val initial = CardRecord(
            data = AppCardData(
                widgetId = 10,
                packageName = "com.example.steps",
                appLabel = "Steps",
                widgetLabel = "Today",
                accent = 0xFF1A73E8.toInt(),
                state = AppCardState.UPDATING,
                model = null,
                updatedAt = 0L
            ),
            provider = "com.example.steps/.StepsWidget"
        )

        // First good numeric read transitions to READY.
        val steps1 = SnapModel(SnapLayout.HERO, hero = "4,200", number = 4200.0, unit = "steps")
        val r1 = requireNotNull(applyRead(initial, SnapCandidate(ReadVerdict.GOOD, steps1, "fp1"), now = 1_000L))
        assertEquals(AppCardState.READY, r1.data.state)
        assertEquals(4200.0, r1.data.model?.number ?: 0.0, 0.001)
        assertNull(r1.data.model?.from)

        // Identical repeat read is a no-op (returns null).
        assertNull(applyRead(r1, SnapCandidate(ReadVerdict.GOOD, steps1, "fp1"), now = 2_000L))

        // Untrusted reads (WAITING, PLACEHOLDER, PICTURE) never overwrite the good model -> STALE.
        val stale = requireNotNull(applyRead(r1, SnapCandidate(ReadVerdict.WAITING), now = 3_000L))
        assertEquals(AppCardState.STALE, stale.data.state)
        assertEquals(steps1, stale.data.model)

        // EMPTY with an existing good model keeps current state (no-op).
        assertNull(applyRead(r1, SnapCandidate(ReadVerdict.EMPTY), now = 3_500L))

        // Number-to-text downgrade ("Cargando…") is held as STALE until repeated >= HOLD_MS later.
        val textDowngrade = SnapModel(SnapLayout.HERO, hero = "Cargando…")
        val held1 = requireNotNull(applyRead(r1, SnapCandidate(ReadVerdict.GOOD, textDowngrade, "fp2"), now = 10_000L))
        assertEquals(AppCardState.STALE, held1.data.state)
        assertEquals(steps1, held1.data.model)
        assertNotNull(held1.pendingKey)
        // Still within HOLD_MS -> stays held (no-op).
        assertNull(applyRead(held1, SnapCandidate(ReadVerdict.GOOD, textDowngrade, "fp2"), now = 10_000L + HOLD_MS - 1_000L))
        // At/after HOLD_MS -> accepted as READY.
        val accepted = requireNotNull(applyRead(held1, SnapCandidate(ReadVerdict.GOOD, textDowngrade, "fp2"), now = 10_000L + HOLD_MS))
        assertEquals(AppCardState.READY, accepted.data.state)
        assertEquals(textDowngrade, accepted.data.model)
        assertNull(accepted.pendingKey)

        // Same-kind, same-unit number update attaches previous number as `from` for count-up animation.
        val steps2 = SnapModel(SnapLayout.HERO, hero = "5,100", number = 5100.0, unit = "steps")
        val updated = requireNotNull(applyRead(r1, SnapCandidate(ReadVerdict.GOOD, steps2, "fp3"), now = 50_000L))
        assertEquals(AppCardState.READY, updated.data.state)
        assertEquals(4200.0, updated.data.model?.from ?: 0.0, 0.001)
        assertEquals(5100.0, updated.data.model?.number ?: 0.0, 0.001)

        // REMOVED clears model and fingerprint.
        val removed = requireNotNull(applyRead(updated, SnapCandidate(ReadVerdict.REMOVED), now = 60_000L))
        assertEquals(AppCardState.REMOVED, removed.data.state)
        assertNull(removed.data.model)
        assertEquals("", removed.fingerprint)
    }

    // --- SiteHtml & SiteAddress ---

    @Test
    fun siteHtmlParsesOpenGraphDecodesEntitiesSkipsScriptsAndResistsMalformedInput() {
        // Charset detection via BOM and Content-Type / meta fallback.
        val utf8Bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "Hello Café".toByteArray(Charsets.UTF_8)
        assertEquals("Hello Café", decodeSitePage(utf8Bom, contentType = null))
        val win1252 = "<meta charset=\"iso-8859-1\"><title>Caf\u00E9</title>".toByteArray(Charsets.ISO_8859_1)
        assertTrue(decodeSitePage(win1252, contentType = "text/html; charset=iso-8859-1").contains("Café"))

        // OpenGraph parsing skips comments, <script>, <style>, <iframe>, and stops at <body>.
        val html = """
            <!doctype html>
            <html>
            <head>
              <!-- <meta property="og:title" content="Commented Out"/> -->
              <script>
                document.write('<meta property="og:title" content="XSS Script Title"/>');
                alert(1);
              </script>
              <style>.x { content: '<meta property="og:description" content="CSS Inject"/>'; }</style>
              <meta property="og:title" content="Caf&eacute; &amp; News &#x2014; Daily"/>
              <meta property="og:description" content="Top &ldquo;stories&rdquo; &#233; &notreal;"/>
              <meta property="og:image" content="javascript:alert(1)"/>
              <meta property="og:site_name" content="Example&#39;s Hub"/>
              <title>Fallback Title</title>
            </head>
            <body>
              <meta property="og:title" content="Body Ignored"/>
            </body>
            </html>
        """.trimIndent()

        val head = parseSiteHead(html)
        assertEquals("Café & News — Daily", head.title)
        assertEquals("Top “stories” é &notreal;", head.description)
        assertEquals("javascript:alert(1)", head.image)
        assertEquals("Example's Hub", head.siteName)

        // Unsafe schemes (javascript:, http:, file:, data:) and private/local hosts are refused by SiteAddress gates.
        val base = SiteAddress("example.com", "/article")
        assertEquals(SiteAddressResult.Refused(SiteRefusal.NOT_SECURE), resolveSiteAddress(base, head.image!!))
        assertEquals(SiteAddressResult.Refused(SiteRefusal.NOT_SECURE), normalizeSiteAddress("javascript:alert(1)"))
        assertEquals(SiteAddressResult.Refused(SiteRefusal.NOT_SECURE), normalizeSiteAddress("http://example.com"))
        assertEquals(SiteAddressResult.Refused(SiteRefusal.NOT_SECURE), normalizeSiteAddress("file:///etc/hosts"))
        assertEquals(SiteAddressResult.Refused(SiteRefusal.NOT_PUBLIC), normalizeSiteAddress("https://localhost/admin"))
        assertEquals(SiteAddressResult.Refused(SiteRefusal.NOT_PUBLIC), normalizeSiteAddress("https://router.local/"))
        val safeRelative = resolveSiteAddress(base, "/img/hero.png")
        assertTrue(safeRelative is SiteAddressResult.Ok)
        assertEquals("https://example.com/img/hero.png", (safeRelative as SiteAddressResult.Ok).address.url)

        // Entity decoding handles invalid/surrogate/zero code points safely.
        assertEquals("", decodeEntities("&#0;&#xD800;&#x110000;"))
        assertEquals("&unknownentity;", decodeEntities("&unknownentity;"))

        // cleanSiteText strips bidi, control, zero-width, replacement chars and caps cleanly with ellipsis.
        val dirtyText = "  Hello\u202E\u0007\u200B\uFFFD   World\n\tAgain  "
        assertEquals("Hello World Again", cleanSiteText(dirtyText, SITE_TITLE_MAX))
        val longCleaned = cleanSiteText("word ".repeat(40), SITE_TITLE_MAX)
        assertTrue(longCleaned.length <= SITE_TITLE_MAX)
        assertTrue(longCleaned.endsWith("\u2026"))

        // Truncated / malformed HTML never throws.
        val broken = "<html><head><meta property=\"og:title\" content=\"Unclosed quote<title>Truncated"
        val brokenHead = parseSiteHead(broken)
        assertNotNull(brokenHead.title)
        assertNull(parseSiteHead("<!-- unclosed comment").title)
        assertNull(parseSiteHead("").title)
    }

    // --- CardShapes & Legibility ---

    @Test
    fun cardShapesAndLegibilityCoverAllShapesMorphingAndSizingThresholds() {
        for (shapeName in CARD_SHAPES) {
            val outline = CardShapes.outline(shapeName)
            assertEquals(OUTLINE_POINTS, outline.r.size)
            assertTrue("span > 0 for $shapeName", outline.span > 0f)
            assertTrue("inner > 0 for $shapeName", outline.inner > 0f)
            assertTrue("contentFit in [0.7, 1] for $shapeName", outline.contentFit in 0.7f..1f)
            assertNotNull(outline.path(1f))
            assertSame("path(at) cached per outline", outline.path(0.84f), outline.path(0.84f))
        }

        // Shape classes, tightness, lobes, and unknown-shape fallback.
        assertEquals(ShapeClass.ROUND, CardShapes.shapeClass("circle"))
        assertEquals(ShapeClass.LOBED, CardShapes.shapeClass("clover4"))
        assertEquals(ShapeClass.SPIKY, CardShapes.shapeClass("sunny"))
        assertTrue(CardShapes.isTight("clover4"))
        assertEquals(4, CardShapes.lobes("clover4").size)
        assertEquals(8, CardShapes.lobes("clover8").size)
        assertEquals(8, CardShapes.lobes("flower").size)
        assertEquals(0, CardShapes.lobes("circle").size)
        assertEquals(OUTLINE_POINTS, CardShapes.outline("unknown_future_shape").r.size)

        // In-place morphing bumps version and updates interpolated radii.
        val from = CardShapes.outline("circle")
        val to = CardShapes.outline("sunny")
        val buffer = CardOutline.empty()
        val beforeVersion = buffer.version
        buffer.blendFrom(from, to, 0.5f)
        assertEquals(beforeVersion + 1, buffer.version)
        val blended = from.blend(to, 0.5f)
        assertEquals(blended.r[0], buffer.r[0], 0.001f)

        // Compose CardOutlineShape caches outlines and handles empty sizes cleanly.
        val shape = CardOutlineShape("cookie6")
        val o1 = shape.createOutline(Size(180f, 180f), LayoutDirection.Ltr, Density(1f))
        val o2 = shape.createOutline(Size(180f, 180f), LayoutDirection.Ltr, Density(1f))
        assertTrue(o1 is Outline.Generic)
        assertSame(o1, o2)
        val zero = shape.createOutline(Size(0f, 180f), LayoutDirection.Ltr, Density(1f))
        assertTrue(zero is Outline.Rectangle)

        // Legibility helpers.
        assertEquals(1f, shapedTextScale(0.85f), 0.001f)
        assertEquals(1.1f, shapedTextScale(1.1f), 0.001f)
        assertEquals(1.15f, shapedTextScale(1.6f), 0.001f)

        val stubIcon = ImageVector.Builder("stub", 24.dp, 24.dp, 24f, 24f).build()
        assertEquals(38f, mainUnits(ShapedContent.Weather("72°", stubIcon, "Clear", emptyList(), emptyList())), 0.001f)
        assertEquals(30f, mainUnits(ShapedContent.Countdown(0, "Launch")), 0.001f)
        assertEquals(46f, mainUnits(ShapedContent.Countdown(12, "Trip")), 0.001f)
        assertEquals(14f, mainUnits(ShapedContent.Site(SiteData("https://example.com/", "example.com", "Title", "", null, 0, 0L))), 0.001f)

        val baseApp = AppCardData(1, "pkg", "App", "W", 0, AppCardState.READY, SnapModel(SnapLayout.HERO, hero = "123456"), 1L)
        assertEquals(28f, mainUnits(ShapedContent.App(baseApp, null)), 0.001f)
        assertEquals(34f, mainUnits(ShapedContent.App(baseApp.copy(model = SnapModel(SnapLayout.HERO, hero = "42")), null)), 0.001f)
        assertEquals(12.5f, mainUnits(ShapedContent.App(baseApp.copy(state = AppCardState.PAUSED, model = null), null)), 0.001f)
        assertEquals(40f, mainUnits(ShapedContent.App(baseApp.copy(model = SnapModel(SnapLayout.MONTH)), null)), 0.001f)

        assertFalse(mainFits(38f, 0.dp, 1f))
        assertFalse(mainFits(12f, 80.dp, 1f))
        assertTrue(mainFits(38f, 120.dp, 1f))
        for (kind in CardKind.entries) {
            assertTrue("leastMainUnits > 0 for $kind", leastMainUnits(kind) >= 12f)
        }
    }

    private companion object {
        const val LAUNCHER_PKG = "com.example.discoverlauncher"
        const val LAUNCHER_UID = 10_301
        const val FOREIGN_PKG = "com.example.foreign"
        const val FOREIGN_UID = 10_302
    }
}
