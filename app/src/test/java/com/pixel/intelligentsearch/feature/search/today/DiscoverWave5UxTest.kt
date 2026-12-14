package com.pixel.intelligentsearch.feature.search.today

import android.Manifest
import android.app.Application
import android.app.KeyguardManager
import android.app.Notification
import android.appwidget.AppWidgetManager
import android.bluetooth.BluetoothAdapter
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.location.LocationManager
import android.net.wifi.WifiManager
import android.nfc.NfcAdapter
import android.os.Binder
import android.os.Parcel
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.core.answers.ForecastDay
import com.pixel.intelligentsearch.core.answers.ScreenTimeReport
import com.pixel.intelligentsearch.core.answers.TemperatureUnit
import com.pixel.intelligentsearch.core.answers.WeatherHour
import com.pixel.intelligentsearch.core.answers.WeatherReport
import com.pixel.intelligentsearch.core.data.CalendarEvent
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.put
import com.pixel.intelligentsearch.core.glance.GlanceSnapshot
import com.pixel.intelligentsearch.core.glance.GlanceSource
import com.pixel.intelligentsearch.core.glance.IndexedNotification
import com.pixel.intelligentsearch.core.theme.IntelligentSearchTheme
import com.pixel.intelligentsearch.feature.search.DiscoverActivity
import com.pixel.intelligentsearch.feature.search.GlanceClock
import com.pixel.intelligentsearch.feature.search.LocalGlanceClock
import com.pixel.intelligentsearch.feature.search.LocalGlanceSource
import com.pixel.intelligentsearch.feature.search.today.cards.CARD_SHAPES
import com.pixel.intelligentsearch.feature.search.today.cards.CardForm
import com.pixel.intelligentsearch.feature.search.today.cards.CardKind
import com.pixel.intelligentsearch.feature.search.today.cards.CardSpec
import com.pixel.intelligentsearch.feature.search.today.cards.DiscoverLayout
import com.pixel.intelligentsearch.feature.search.today.cards.DiscoverLayoutPreset
import com.pixel.intelligentsearch.feature.search.today.cards.SiteData
import com.pixel.intelligentsearch.feature.search.today.cards.grid.DiscoverEditState
import com.pixel.intelligentsearch.feature.search.today.cards.grid.PartStatus
import com.pixel.intelligentsearch.feature.search.today.cards.grid.buildWebsitePreviewData
import com.pixel.intelligentsearch.feature.search.today.cards.grid.cardLayoutStore
import com.pixel.intelligentsearch.feature.search.today.cards.grid.normalizedLayout
import com.pixel.intelligentsearch.feature.search.today.cards.grid.shouldUseCompactForm
import com.pixel.intelligentsearch.feature.search.today.cards.shape.formatAgo
import com.pixel.intelligentsearch.feature.search.today.cards.shape.rememberAgo
import com.pixel.intelligentsearch.installActivityFor
import com.pixel.intelligentsearch.screenshots.disableHandRolledAnimations
import com.pixel.intelligentsearch.screenshots.settle
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowBinder
import org.robolectric.shadows.ShadowLooper

/**
 * Verifies Discover Wave 5 UX improvements: Bento default layout and presets, collapsible quiet-cards pill,
 * `-1` [DiscoverOverlayService] gesture lock / physics / pre-warm / state preservation / handoff extras,
 * live `rememberAgo` timestamps, pre-fetch website URL deduplication, compact card transitions,
 * live [QuickControls] broadcasts, and interactive `RestOfDay`, `WeatherAhead`, `CatchUp`, and `WordOfTheDay` cards.
 */
@HiltAndroidTest
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, qualifiers = "w412dp-h2000dp-xhdpi")
class DiscoverWave5UxTest {

    @get:Rule(order = 0) val hilt = HiltAndroidRule(this)
    @get:Rule(order = 1) val compose = createComposeRule()

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val savedZone = TimeZone.getDefault()

    private class TestLifecycleOwner : LifecycleOwner {
        val registry = LifecycleRegistry.createUnsafe(this).apply {
            currentState = Lifecycle.State.RESUMED
        }
        override val lifecycle: Lifecycle get() = registry
    }

    private class StubSources(
        private val weatherResult: Pair<WeatherReport, WeatherReport?>? = null,
        private val notificationsFlow: Flow<List<IndexedNotification>> = flowOf(emptyList())
    ) : TodaySources {
        override suspend fun weather(): Pair<WeatherReport, WeatherReport?>? = weatherResult
        override fun battery(): Flow<TodayBattery?> = flowOf(TodayBattery(level = 78, charging = false))
        override fun screenTime(): ScreenTimeReport? = null
        override fun notifications(): Flow<List<IndexedNotification>> = notificationsFlow
        override fun countdown(today: LocalDate): TodayCountdown? = null
        override val controls = object : TodayControls {
            override fun doNotDisturb(): Flow<Boolean> = flowOf(false)
            override fun setDoNotDisturb(on: Boolean): Intent? = null
            override fun flashlight(): Flow<Boolean>? = null
            override fun setFlashlight(on: Boolean) {}
            override fun batterySaver(): Flow<Boolean> = flowOf(false)
        }
    }

    @Before
    fun setUp() {
        hilt.inject()
        disableHandRolledAnimations()
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR)
        app.getSharedPreferences("discover_cards", Context.MODE_PRIVATE).edit(commit = true) {
            remove("bar_hint_shown")
        }
        SettingsManager.storedPrefs(app).edit(commit = true) {
            put(SettingsManager.SEARCH_WEB, true)
            put(SettingsManager.SEARCH_WEB_SUGGESTIONS, true)
            put(SettingsManager.SEARCH_ENGINE, "Google")
            put(SettingsManager.TODAY_WEATHER, true)
            put(SettingsManager.TODAY_UP_NEXT, true)
            put(SettingsManager.TODAY_CATCH_UP, true)
            put(SettingsManager.TODAY_CONTROLS, true)
            put(SettingsManager.TODAY_PHONE, true)
            put(SettingsManager.TODAY_LEFT_OFF, true)
            put(SettingsManager.TODAY_EXTRAS, true)
            put(SettingsManager.WEATHER_HOME_LOCATION, "")
        }
        runBlocking {
            val store = cardLayoutStore(app)
            withTimeout(5_000L) { store.isLoaded.first { it } }
            store.update(DiscoverLayout.DEFAULT)
        }
    }

    @After
    fun tearDown() {
        ShadowBinder.reset()
        app.getSharedPreferences("discover_cards", Context.MODE_PRIVATE).edit(commit = true) {
            remove("bar_hint_shown")
        }
        runBlocking {
            val store = cardLayoutStore(app)
            withTimeout(5_000L) { store.isLoaded.first { it } }
            store.update(DiscoverLayout.DEFAULT)
        }
        TimeZone.setDefault(savedZone)
    }

    @Test
    fun fullWidthDefaultLayoutAndPresetsPreserveCustomCardsAndPrivacy() {
        // Half-width presets leave a hole beside a part with nothing to show, so the default stays full width.
        assertEquals(DiscoverLayout.CLASSIC, DiscoverLayout.DEFAULT)
        assertEquals(CardKind.PAGE_ORDER, DiscoverLayout.DEFAULT.cards.map { it.kind })
        assertTrue(DiscoverLayout.DEFAULT.cards.all { it.form == CardForm.CARD && it.frame.width == 1f })

        val bentoCards = DiscoverLayout.BENTO.cards
        val upNext = bentoCards.first { it.kind == CardKind.UP_NEXT }
        assertEquals(CardForm.CARD, upNext.form)
        assertEquals(1f, upNext.frame.width, 0.001f)

        val weather = bentoCards.first { it.kind == CardKind.WEATHER }
        val phone = bentoCards.first { it.kind == CardKind.PHONE }
        assertEquals(CardForm.SHAPE, weather.form)
        assertEquals(0.5f, weather.frame.width, 0.001f)
        assertEquals(CardForm.SHAPE, phone.form)
        assertEquals(0.5f, phone.frame.width, 0.001f)

        for (spec in bentoCards.filter { it.form == CardForm.SHAPE }) {
            assertTrue("shape ${spec.shape} must exist in CARD_SHAPES", spec.shape in CARD_SHAPES)
        }
        assertEquals(DiscoverLayout.DEFAULT, normalizedLayout(DiscoverLayout.DEFAULT))
        assertEquals(DiscoverLayout.BENTO, normalizedLayout(DiscoverLayout.BENTO))

        val classic = DiscoverLayout.preset(DiscoverLayoutPreset.CLASSIC)
        assertTrue(classic.cards.all { it.form == CardForm.CARD && it.frame.width == 1f })

        val compact = DiscoverLayout.preset(DiscoverLayoutPreset.COMPACT)
        assertTrue(compact.cards.filter { it.kind.shaped }.all { it.form == CardForm.SHAPE && it.frame.width == 0.5f })

        assertEquals(DiscoverLayoutPreset.BENTO, DiscoverLayout.matchingPreset(DiscoverLayout.BENTO))
        assertEquals(DiscoverLayoutPreset.CLASSIC, DiscoverLayout.matchingPreset(classic))
        assertEquals(DiscoverLayoutPreset.COMPACT, DiscoverLayout.matchingPreset(compact))

        val customSite = CardSpec(id = "site-1", kind = CardKind.SITE, url = "https://example.com/")
        val customApp = CardSpec(id = "app-1", kind = CardKind.APP, widgetId = 77, provider = "com.example/.W")
        val customized = DiscoverLayout(
            cards = classic.cards.map { if (it.kind == CardKind.WORD) it.copy(private = true) else it }
                .filterNot { it.kind == CardKind.YEAR } + customSite + customApp,
            hidden = setOf(CardKind.YEAR)
        )
        assertNull(DiscoverLayout.matchingPreset(customized))

        val applied = DiscoverLayout.applyPreset(customized, DiscoverLayoutPreset.BENTO)
        assertTrue("hidden built-ins should be restored", applied.hidden.isEmpty())
        assertTrue("private flag on built-in must survive preset switch", applied.cards.first { it.kind == CardKind.WORD }.private)
        assertTrue("custom site card must be preserved", applied.cards.any { it.id == "site-1" })
        assertTrue("custom app card must be preserved", applied.cards.any { it.id == "app-1" })
        assertEquals(DiscoverLayoutPreset.BENTO, DiscoverLayout.matchingPreset(applied))
    }

    @Test
    fun editResetRevertsToSavedLayoutEvenAfterPreviewingPresets() {
        val customSaved = DiscoverLayout(
            cards = DiscoverLayout.CLASSIC.cards.reversed().mapIndexed { index, spec ->
                if (index == 0) spec.copy(private = true) else spec
            },
            hidden = setOf(CardKind.WORD)
        )
        var current = customSaved
        val state = DiscoverEditState(
            view = View(app),
            vibration = mutableStateOf(false),
            animations = mutableStateOf(false),
            scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
        ).apply {
            layout = current
            onLayoutChange = {
                current = it
                layout = it
            }
        }

        state.enter(null)
        // Previewing Bento, Classic, and Compact presets must not lose the user's saved layout.
        state.applyPreset(DiscoverLayoutPreset.BENTO)
        assertEquals(DiscoverLayoutPreset.BENTO, DiscoverLayout.matchingPreset(current))
        state.applyPreset(DiscoverLayoutPreset.COMPACT)
        assertEquals(DiscoverLayoutPreset.COMPACT, DiscoverLayout.matchingPreset(current))
        state.applyPreset(DiscoverLayoutPreset.CLASSIC)
        assertEquals(DiscoverLayoutPreset.CLASSIC, DiscoverLayout.matchingPreset(current))

        // Reset reverts back to the exact saved layout the user had on entering Edit mode.
        state.resetLayout()
        assertEquals(customSaved, current)
        state.exit()
    }

    @Test
    fun quietEmptyCardsCollapseIntoExpandablePillAndEditButtonAppearsAfterBarMorph() {
        val quietSpec = CardSpec(id = CardKind.NOW_PLAYING.key, kind = CardKind.NOW_PLAYING)
        val siteSpec = CardSpec(id = "site-1", kind = CardKind.SITE, url = "https://example.com/")
        assertTrue(isQuietEmptyCard(quietSpec, hasContent = false, status = PartStatus("Shows while playing")))
        assertFalse(isQuietEmptyCard(quietSpec, hasContent = true, status = PartStatus("Shows while playing")))
        assertFalse(isQuietEmptyCard(quietSpec, hasContent = false, status = PartStatus("Unavailable", "Tap", "Retry", fix = {})))
        assertFalse(isQuietEmptyCard(siteSpec, hasContent = false, status = PartStatus("Empty")))

        assertEquals("Quiet right now · 1 card", quietCardsPillText(1))
        assertEquals("Quiet right now · 5 cards", quietCardsPillText(5))

        compose.mainClock.autoAdvance = false
        compose.setContent {
            IntelligentSearchTheme(darkTheme = false) {
                CompositionLocalProvider(
                    LocalGlanceClock provides GlanceClock({ FIXED_NOW }, ticks = false, elapsed = { 0L }),
                    LocalGlanceSource provides GlanceSource { _, _ -> flowOf(GlanceSnapshot.EMPTY) },
                    LocalTodaySources provides StubSources()
                ) {
                    TodayPage(
                        active = true,
                        hiddenApps = emptySet(),
                        onBack = {},
                        onOpenSettings = {}
                    )
                }
            }
        }
        compose.settle()

        // TodayBar opens full-width with "Back to Search", then morphs compact after 1.5s revealing Edit Discover.
        compose.mainClock.advanceTimeBy(1_700L)
        compose.settle()
        compose.onNodeWithContentDescription("Edit Discover").assertExists()

        // Empty quiet built-in cards collapse into the expandable pill during normal browsing.
        compose.onNodeWithTag(QUIET_CARDS_PILL_TAG).performScrollTo().performClick()
        compose.settle()
        compose.onNodeWithText("Shows when tomorrow has an alarm, an event or a forecast").assertExists()
        compose.onNodeWithText("Shows after your first search").assertExists()
    }

    @Test
    fun weatherRetryCardOffersExplicitRetryAction() {
        var retryCount = 0
        compose.setContent {
            IntelligentSearchTheme(darkTheme = false) {
                WeatherRetryCard(onRetry = { retryCount++ })
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Retry").performClick()
        compose.waitForIdle()
        assertEquals(1, retryCount)
    }

    @Test
    fun overlayGestureLockTouchSlopSubtractionBackdropAndSpringPhysics() {
        val lock = OverlayGestureLock()
        assertFalse(lock.isBlockedAt(100f, 100f, isRtl = false))

        lock.editing = true
        assertTrue(lock.isBlockedAt(100f, 100f, isRtl = false))
        lock.editing = false
        assertFalse(lock.isBlockedAt(100f, 100f, isRtl = false))

        lock.acquireScrubber()
        assertTrue(lock.isBlockedAt(100f, 100f, isRtl = false))
        lock.releaseScrubber()
        assertFalse(lock.isBlockedAt(100f, 100f, isRtl = false))

        var canScroll = true
        val region = OverlayGestureLock.HorizontalScrollRegion(
            boundsInWindow = { Rect(20f, 400f, 380f, 520f) },
            canScrollTowardHome = { canScroll }
        )
        lock.registerHorizontalRegion(region)
        assertTrue(lock.isBlockedAt(200f, 450f, isRtl = false))
        assertFalse(lock.isBlockedAt(200f, 200f, isRtl = false))
        canScroll = false
        assertFalse(lock.isBlockedAt(200f, 450f, isRtl = false))
        lock.unregisterHorizontalRegion(region)

        var blocked = true
        val progressEvents = ArrayList<Float>()
        val container = DiscoverOverlayService.OverlayContainer(
            context = app,
            isOpen = { true },
            isSwipeBackBlocked = { _, _, _ -> blocked },
            onBackPressed = {},
            onDragProgress = { progressEvents += it },
            onDragEnd = { _, _ -> }
        )
        container.measure(
            View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(2000, View.MeasureSpec.EXACTLY)
        )
        container.layout(0, 0, 1000, 2000)

        val slop = ViewConfiguration.get(app).scaledTouchSlop.toFloat()
        val t0 = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, 600f, 500f, 0)
        val movePastSlop = MotionEvent.obtain(t0, t0 + 16L, MotionEvent.ACTION_MOVE, 600f - slop - 20f, 500f, 0)
        assertFalse(container.onInterceptTouchEvent(down))
        assertFalse("blocked gesture must not be intercepted", container.onInterceptTouchEvent(movePastSlop))
        down.recycle()
        movePastSlop.recycle()

        blocked = false
        val down2 = MotionEvent.obtain(t0 + 40L, t0 + 40L, MotionEvent.ACTION_DOWN, 600f, 500f, 0)
        val interceptMove = MotionEvent.obtain(t0 + 40L, t0 + 56L, MotionEvent.ACTION_MOVE, 600f - slop - 24f, 500f, 0)
        val dragNext = MotionEvent.obtain(t0 + 40L, t0 + 72L, MotionEvent.ACTION_MOVE, 600f - slop - 34f, 500f, 0)
        val up = MotionEvent.obtain(t0 + 40L, t0 + 88L, MotionEvent.ACTION_UP, 600f - slop - 34f, 500f, 0)
        assertFalse(container.onInterceptTouchEvent(down2))
        assertTrue("unblocked swipe past touchSlop should intercept", container.onInterceptTouchEvent(interceptMove))
        assertTrue(container.onTouchEvent(dragNext))
        assertEquals(1, progressEvents.size)
        // Only the 10px moved after anchoring past slop is counted (10 / 1000 = 0.01 -> progress 0.99f, zero snap jump).
        assertEquals(0.99f, progressEvents.first(), 0.005f)
        assertTrue(container.onTouchEvent(up))
        down2.recycle()
        interceptMove.recycle()
        dragNext.recycle()
        up.recycle()

        container.applySlideVisuals(0f, 1000f, isRtl = false)
        assertEquals(0f, container.scrimView.alpha, 0.001f)
        assertEquals(0f, container.edgeShadowView.alpha, 0.001f)
        container.applySlideVisuals(0.5f, 1000f, isRtl = false)
        assertTrue(container.scrimView.alpha > 0.1f)
        assertTrue(container.edgeShadowView.alpha > 0.8f)
        container.applySlideVisuals(1f, 1000f, isRtl = false)
        assertTrue(container.scrimView.alpha > 0.35f)
        assertEquals(0f, container.edgeShadowView.alpha, 0.001f)

        assertEquals(0f, OverlaySpring.settleTarget(0.8f, -900f), 0.001f)
        assertEquals(1f, OverlaySpring.settleTarget(0.1f, 900f), 0.001f)
        assertEquals(1f, OverlaySpring.settleTarget(0.5f, 0f), 0.001f)
        assertEquals(0f, OverlaySpring.settleTarget(0.2f, 0f), 0.001f)
        val dur = OverlaySpring.durationNanos(0.4f, 1f, 2f)
        assertTrue(dur in 120_000_000L..900_000_000L)
        val mid = OverlaySpring.sample(dur / 2L, 0.4f, 1f, 2f)
        assertTrue("sampled spring value should advance within [0, 1]", mid in 0.4f..1f)
    }

    @Test
    fun overlayServicePrewarmsPreservesStateAndBuildsStructuredHandoffIntents() {
        val permIntent = DiscoverOverlayService.buildOverlayHandoffIntent(app, null, Manifest.permission.READ_CALENDAR)
        assertEquals(DiscoverActivity::class.java.name, permIntent.component?.className)
        assertEquals(DiscoverOverlayService.ACTION_PENDING_PERMISSION, permIntent.getStringExtra(DiscoverOverlayService.EXTRA_PENDING_ACTION))
        assertArrayEquals(
            arrayOf(Manifest.permission.READ_CALENDAR),
            permIntent.getStringArrayExtra(DiscoverOverlayService.EXTRA_PENDING_PERMISSIONS)
        )

        val provider = ComponentName("com.example.clock", "com.example.clock.ClockWidget")
        val bindInput = Intent(AppWidgetManager.ACTION_APPWIDGET_BIND).apply {
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 42)
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, provider)
        }
        val bindIntent = DiscoverOverlayService.buildOverlayHandoffIntent(app, null, bindInput)
        assertEquals(DiscoverOverlayService.ACTION_PENDING_ADD_WIDGET, bindIntent.getStringExtra(DiscoverOverlayService.EXTRA_PENDING_ACTION))
        assertEquals(42, bindIntent.getIntExtra(DiscoverOverlayService.EXTRA_PENDING_WIDGET_ID, 0))
        assertEquals(provider.flattenToString(), bindIntent.getStringExtra(DiscoverOverlayService.EXTRA_PENDING_WIDGET_PROVIDER))

        val configComponent = ComponentName("com.example.clock", "com.example.clock.ConfigActivity")
        val configInput = Intent(AppWidgetManager.ACTION_APPWIDGET_CONFIGURE).apply {
            component = configComponent
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 43)
        }
        val configIntent = DiscoverOverlayService.buildOverlayHandoffIntent(app, null, configInput)
        assertEquals(DiscoverOverlayService.ACTION_PENDING_CONFIGURE_WIDGET, configIntent.getStringExtra(DiscoverOverlayService.EXTRA_PENDING_ACTION))
        assertEquals(43, configIntent.getIntExtra(DiscoverOverlayService.EXTRA_PENDING_WIDGET_ID, 0))
        assertEquals(configComponent.flattenToString(), configIntent.getStringExtra(DiscoverOverlayService.EXTRA_PENDING_WIDGET_CONFIGURE))

        shadowOf(app.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(false)
        installActivityFor(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
            ComponentName(LAUNCHER_PKG, "$LAUNCHER_PKG.Home")
        )
        shadowOf(app.packageManager).setPackagesForUid(LAUNCHER_UID, LAUNCHER_PKG)
        ShadowBinder.setCallingUid(LAUNCHER_UID)

        val service = Robolectric.setupService(DiscoverOverlayService::class.java)
        try {
            val hoistedCache = service.sharedWeatherCache
            val binder = service.onBind(Intent(DiscoverOverlayService.ACTION_WINDOW_OVERLAY))

            fun transact(code: Int, write: (Parcel) -> Unit = {}): Boolean {
                val data = Parcel.obtain()
                val reply = Parcel.obtain()
                return try {
                    data.writeInterfaceToken(DiscoverOverlayService.INTERFACE_OVERLAY)
                    write(data)
                    data.setDataPosition(0)
                    binder.transact(code, data, reply, 0)
                } finally {
                    data.recycle()
                    reply.recycle()
                }
            }

            val lp = WindowManager.LayoutParams().apply { token = Binder() }
            assertTrue(
                transact(DiscoverOverlayService.TX_WINDOW_ATTACHED) { data ->
                    data.writeInt(1)
                    lp.writeToParcel(data, 0)
                    data.writeStrongBinder(Binder())
                    data.writeInt(0)
                }
            )
            ShadowLooper.idleMainLooper()
            assertTrue(service.hasAttachedSessionForTest())
            assertFalse("overlay should stay unmounted before first scroll", service.isMountedForTest())

            assertTrue(transact(DiscoverOverlayService.TX_START_SCROLL))
            ShadowLooper.idleMainLooper()
            assertTrue("TX_START_SCROLL must pre-warm composition immediately", service.isMountedForTest())

            assertTrue(transact(DiscoverOverlayService.TX_ON_SCROLL) { it.writeFloat(0.75f) })
            ShadowLooper.idleMainLooper()
            assertEquals(0.75f, service.currentProgressForTest(), 0.01f)

            assertTrue(transact(DiscoverOverlayService.TX_WINDOW_DETACHED) { it.writeInt(1) })
            ShadowLooper.idleMainLooper()
            assertFalse(service.hasAttachedSessionForTest())
            assertEquals(0.75f, requireNotNull(service.preservedConfigProgressForTest()), 0.01f)
            assertSame("hoisted weatherCache must survive detach", hoistedCache, service.sharedWeatherCache)

            assertTrue(
                transact(DiscoverOverlayService.TX_WINDOW_ATTACHED) { data ->
                    data.writeInt(1)
                    lp.writeToParcel(data, 0)
                    data.writeStrongBinder(Binder())
                    data.writeInt(0)
                }
            )
            ShadowLooper.idleMainLooper()
            assertEquals(0.75f, service.currentProgressForTest(), 0.01f)

            assertTrue(transact(DiscoverOverlayService.TX_WINDOW_DETACHED) { it.writeInt(0) })
            ShadowLooper.idleMainLooper()
            assertNull("non-config detach must clear preserved progress", service.preservedConfigProgressForTest())
        } finally {
            service.onDestroy()
        }
    }

    @Test
    fun rememberAgoUpdatesLiveAsClockAdvances() {
        val readAt = FIXED_NOW
        assertEquals("", formatAgo(0L, readAt))
        assertEquals("5 min ago", formatAgo(readAt, readAt + 5 * 60_000L))

        var now by mutableLongStateOf(readAt + 10_000L)
        compose.setContent {
            IntelligentSearchTheme(darkTheme = false) {
                CompositionLocalProvider(LocalTodayNow provides { now }) {
                    val ago = rememberAgo(readAt)
                    Text(ago)
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Now").assertExists()

        now = readAt + 5 * 60_000L
        compose.waitForIdle()
        compose.onNodeWithText("5 min ago").assertExists()
    }

    @Test
    fun siteUrlDeduplicatesBeforeFetchAndNarrowNaturalCardsTransitionToCompact() = runBlocking {
        val existing = listOf(newSiteCard("https://example.com/", CardForm.SHAPE, "flower"))
        val fetchCount = AtomicInteger(0)
        val duplicate = addNormalizedSiteCard(
            input = "HTTPS://EXAMPLE.COM",
            existingCards = { existing },
            addSite = {
                fetchCount.incrementAndGet()
                Result.success(SiteData(it, "example.com", "Example", "", null, 0, FIXED_NOW))
            },
            onCommit = {}
        )
        assertTrue(duplicate.isFailure)
        assertEquals(SITE_ALREADY_ADDED, duplicate.exceptionOrNull()?.message)
        assertEquals("duplicate URL must be rejected before invoking network fetch", 0, fetchCount.get())

        var committed: SiteData? = null
        val fresh = addNormalizedSiteCard(
            input = "weekend.recipes",
            existingCards = { existing },
            addSite = {
                fetchCount.incrementAndGet()
                Result.success(SiteData("https://weekend.recipes/", "weekend.recipes", "Weekend Recipes", "", null, 0, FIXED_NOW))
            },
            onCommit = { committed = it }
        )
        assertTrue(fresh.isSuccess)
        assertEquals(1, fetchCount.get())
        assertEquals("https://weekend.recipes/", committed?.url)

        val boxSite = newSiteCard("https://weekend.recipes/", form = CardForm.CARD, shape = "cookie9")
        assertEquals(CardForm.CARD, boxSite.form)
        assertEquals(1f, boxSite.frame.width, 0.001f)
        val shapedSite = newSiteCard("https://weekend.recipes/", form = CardForm.SHAPE, shape = "sunny")
        assertEquals(CardForm.SHAPE, shapedSite.form)
        assertEquals("sunny", shapedSite.shape)

        val preview = buildWebsitePreviewData("www.weekend.recipes", "https://www.weekend.recipes/")
        assertEquals("weekend.recipes", preview.domain)
        assertEquals("Weekend", preview.title)
        assertNotEquals(0, preview.accent)

        val naturalWeather = CardSpec(id = CardKind.WEATHER.key, kind = CardKind.WEATHER, form = CardForm.CARD)
        val naturalControls = CardSpec(id = CardKind.CONTROLS.key, kind = CardKind.CONTROLS, form = CardForm.CARD)
        assertTrue(shouldUseCompactForm(naturalWeather, widthDp = 150f))
        assertFalse(shouldUseCompactForm(naturalWeather, widthDp = 320f))
        assertFalse(shouldUseCompactForm(naturalControls, widthDp = 150f))
    }

    @Test
    fun weatherAheadDisplaysHeaderAndAdaptsLabelStride() {
        assertEquals(1, weatherLabelStride(hourCount = 6, availableWidthPx = 600f, minLabelSpacingPx = 80f))
        assertTrue(weatherLabelStride(hourCount = 6, availableWidthPx = 180f, minLabelSpacingPx = 80f) > 1)
        assertEquals(0, nearestWeatherHourIndex(touchX = 10f, left = 20f, right = 220f, hourCount = 6))
        assertEquals(5, nearestWeatherHourIndex(touchX = 230f, left = 20f, right = 220f, hourCount = 6))

        val startHour = ZonedDateTime.of(2027, 1, 15, 15, 0, 0, 0, ZoneId.of("UTC"))
        val report = WeatherReport(
            placeName = "Seattle",
            unit = TemperatureUnit.FAHRENHEIT,
            day = ForecastDay.TODAY,
            temperature = 64.0,
            feelsLike = 63.0,
            code = 1,
            isDay = true,
            high = 68.0,
            low = 51.0,
            hours = (0 until 6).map { i -> WeatherHour(startHour.plusHours(i.toLong()), 64.0 + i, 1, true, 10 * i) }
        )
        compose.setContent {
            IntelligentSearchTheme(darkTheme = false) {
                WeatherAhead(report)
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("WEATHER AHEAD", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Rain", substring = true, useUnmergedTree = true).assertExists()
    }

    @Test
    fun catchUpExpandsAndCollapsesInline() {
        val notifications = (1..5).map { idx ->
            IndexedNotification(
                key = "k$idx",
                packageName = "com.example.msg",
                appLabel = "Messages",
                title = "Sender $idx",
                text = "Hello $idx",
                newest = "Hello $idx",
                category = Notification.CATEGORY_MESSAGE,
                postedAt = FIXED_NOW - idx * 60_000L,
                contentIntent = null
            )
        }
        compose.setContent {
            IntelligentSearchTheme(darkTheme = false) {
                CatchUp(entries = notifications, now = FIXED_NOW)
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Sender 1").assertExists()
        compose.onNodeWithText("Sender 5").assertDoesNotExist()
        compose.onNodeWithText("Show all 5").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Sender 5").assertExists()
        compose.onNodeWithText("Show less").assertExists()
    }

    @Test
    fun restOfDayAvoidsDroppingLabelsAndInspectsSelectedEvent() {
        val (placed, overflow) = placeRestOfDayLabels(
            positions = listOf(0.50f, 0.51f, 0.52f, 0.53f),
            totalWidthDp = 180f,
            labelWidthDp = 92f
        )
        assertEquals(4, placed.size + overflow.size)
        assertTrue("tightly clustered events on narrow width should surface in overflow", overflow.isNotEmpty())
        assertEquals(2, nearestTimelineEventIndex(listOf(0.1f, 0.45f, 0.85f), touchFrac = 0.8f))

        val events = listOf(
            CalendarEvent("Design Review", "4:00 PM", 10L, FIXED_NOW + 60 * 60_000L, location = "Room 3B"),
            CalendarEvent("Dinner", "7:00 PM", 11L, FIXED_NOW + 4 * 60 * 60_000L)
        )
        compose.setContent {
            IntelligentSearchTheme(darkTheme = false) {
                RestOfDay(calendar = events, now = { FIXED_NOW }, sunset = null)
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Design Review").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Open").assertExists()
    }

    @Test
    fun todayWordsExpandedWithPhoneticsExamplesAndNextWordAction() {
        assertTrue("curated word bank should hold at least 100 entries", TODAY_WORDS.size >= 100)
        assertEquals("all curated words should be unique", TODAY_WORDS.size, TODAY_WORDS.map { it.word }.toSet().size)
        for (entry in TODAY_WORDS) {
            assertTrue("${entry.word} missing kind", entry.kind.isNotBlank())
            assertTrue("${entry.word} missing meaning", entry.meaning.isNotBlank())
            assertTrue("${entry.word} missing phonetic", entry.phonetic.isNotBlank())
            assertTrue("${entry.word} missing example", entry.example.isNotBlank())
        }

        val day = LocalDate.of(2027, 1, 15)
        val first = wordOfTheDay(day, offset = 0)
        val second = wordOfTheDay(day, offset = 1)
        assertNotEquals(first.word, second.word)
        assertEquals(first, wordOfTheDay(day, offset = TODAY_WORDS.size))

        compose.setContent {
            IntelligentSearchTheme(darkTheme = false) {
                WordOfTheDay(word = first, onSearch = {})
            }
        }
        compose.waitForIdle()
        compose.onNodeWithContentDescription(first.word).assertExists()
        compose.onNodeWithText(first.phonetic).assertExists()
        compose.onNodeWithText("“${first.example}”").assertExists()

        compose.onNodeWithText("Next word").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription(second.word).assertExists()
        compose.onNodeWithText(second.phonetic).assertExists()
    }

    @Test
    fun quickControlsObservesLiveBroadcastsWhileActiveAndStarted() {
        val owner = TestLifecycleOwner()
        var active by mutableStateOf(true)
        fun receiverCount(action: String): Int = shadowOf(app).registeredReceivers.count {
            it.intentFilter.hasAction(action)
        }

        compose.setContent {
            IntelligentSearchTheme(darkTheme = false) {
                CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                    QuickControls(controls = StubSources().controls, active = active)
                }
            }
        }
        compose.waitUntil(timeoutMillis = 3_000L) {
            receiverCount(WifiManager.WIFI_STATE_CHANGED_ACTION) == 1
        }
        assertEquals(1, receiverCount(BluetoothAdapter.ACTION_STATE_CHANGED))
        assertEquals(1, receiverCount(Intent.ACTION_AIRPLANE_MODE_CHANGED))
        assertEquals(1, receiverCount(LocationManager.MODE_CHANGED_ACTION))
        assertEquals(1, receiverCount(NfcAdapter.ACTION_ADAPTER_STATE_CHANGED))

        active = false
        compose.waitForIdle()
        assertEquals(0, receiverCount(WifiManager.WIFI_STATE_CHANGED_ACTION))
        assertEquals(0, receiverCount(BluetoothAdapter.ACTION_STATE_CHANGED))

        active = true
        compose.waitForIdle()
        compose.waitUntil(timeoutMillis = 3_000L) {
            receiverCount(WifiManager.WIFI_STATE_CHANGED_ACTION) == 1
        }
        compose.runOnUiThread { owner.registry.currentState = Lifecycle.State.CREATED }
        compose.waitForIdle()
        assertEquals(0, receiverCount(WifiManager.WIFI_STATE_CHANGED_ACTION))
    }

    @Test
    fun todayPageShowsGreetingHighAndLowAndUpdatesCatchUpLive() {
        val notificationFlow = MutableStateFlow(
            listOf(
                IndexedNotification(
                    key = "n1",
                    packageName = "com.example.chat",
                    appLabel = "Chat",
                    title = "Alex",
                    text = "See you at 5",
                    newest = "See you at 5",
                    category = Notification.CATEGORY_MESSAGE,
                    postedAt = FIXED_NOW - 120_000L,
                    contentIntent = null
                )
            )
        )
        val startHour = ZonedDateTime.of(2027, 1, 15, 15, 0, 0, 0, ZoneId.of("UTC"))
        val weather = WeatherReport(
            placeName = "Austin",
            unit = TemperatureUnit.FAHRENHEIT,
            day = ForecastDay.TODAY,
            temperature = 72.0,
            feelsLike = 71.0,
            code = 0,
            isDay = true,
            high = 76.0,
            low = 54.0,
            hours = (0 until 6).map { i -> WeatherHour(startHour.plusHours(i.toLong()), 72.0 + i, 0, true, 0) }
        )
        compose.mainClock.autoAdvance = false
        compose.setContent {
            IntelligentSearchTheme(darkTheme = false) {
                CompositionLocalProvider(
                    LocalGlanceClock provides GlanceClock({ FIXED_NOW }, ticks = false, elapsed = { 0L }),
                    LocalGlanceSource provides GlanceSource { _, _ -> flowOf(GlanceSnapshot.EMPTY) },
                    LocalTodaySources provides StubSources(notificationsFlow = notificationFlow)
                ) {
                    TodayPage(
                        active = true,
                        hiddenApps = emptySet(),
                        onBack = {},
                        onOpenSettings = {},
                        preloadedWeather = weather to null,
                        immediateEntrance = true
                    )
                }
            }
        }
        compose.settle()
        // The greeting's weather chip says both; the full-width Weather Ahead card repeats them, so there may be two.
        compose.onAllNodesWithText("High 76°, low 54°").onFirst().assertExists()
        compose.onNodeWithText("Alex").assertExists()

        notificationFlow.value = notificationFlow.value + IndexedNotification(
            key = "n2",
            packageName = "com.example.chat",
            appLabel = "Chat",
            title = "Sam",
            text = "On my way",
            newest = "On my way",
            category = Notification.CATEGORY_MESSAGE,
            postedAt = FIXED_NOW - 60_000L,
            contentIntent = null
        )
        compose.settle()
        compose.onNodeWithText("Sam").assertExists()
    }

    private companion object {
        const val LAUNCHER_PKG = "com.example.testlauncher"
        const val LAUNCHER_UID = 10421
        const val FIXED_NOW = 1_800_000_000_000L
    }
}
