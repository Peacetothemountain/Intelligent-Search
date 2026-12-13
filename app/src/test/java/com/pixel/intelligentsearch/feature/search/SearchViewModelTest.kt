package com.pixel.intelligentsearch.feature.search

import com.pixel.intelligentsearch.AppJob
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.os.Looper
import androidx.activity.compose.setContent
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.HiltTestActivity
import com.pixel.intelligentsearch.core.data.AppItem
import com.pixel.intelligentsearch.core.data.ContactItem
import com.pixel.intelligentsearch.core.data.DeviceSearchSources
import com.pixel.intelligentsearch.core.data.DeviceSearchSourcesModule
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.put
import com.pixel.intelligentsearch.core.theme.IntelligentSearchTheme
import com.pixel.intelligentsearch.installActivityFor
import com.pixel.intelligentsearch.settingsPage
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import dagger.hilt.components.SingletonComponent
import dagger.hilt.android.testing.UninstallModules
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import javax.inject.Inject
import javax.inject.Singleton

/** A device with three apps (or [apps]), one event and one contact, standing in for the real providers. */
class FakeDeviceSearchSources(val apps: List<AppItem> = DEFAULT_APPS) : DeviceSearchSources {
    companion object {
        private fun app(name: String, pkg: String) = AppItem(name, pkg, ColorDrawable(0))
        val DEFAULT_APPS = listOf(app("Calendar", "com.example.calendar"), app("Camera", "com.example.camera"), app("Hidden Thing", "com.example.hidden"))
    }
    var webSuggestions = listOf("weather today", "weather tomorrow")
    @Volatile var contactBook = listOf(ContactItem("Ada Lovelace", "+1 555 0100", "content://contacts/ada"))
    /** How many times app usage has been read for ranking. */
    val appUsageReads = java.util.concurrent.atomic.AtomicInteger()

    override suspend fun allApps(forceRefresh: Boolean) = apps
    override fun invalidateAppsCache() {}
    override fun appUsage(): Map<String, com.pixel.intelligentsearch.core.data.SystemDataProvider.AppUsage> {
        appUsageReads.incrementAndGet()
        return emptyMap()
    }
    override suspend fun allContacts() = contacts("")
    override suspend fun recentFiles(limit: Int, includeHidden: Boolean) = emptyList<com.pixel.intelligentsearch.core.data.FileItem>()
    override suspend fun recentApps(hiddenApps: Set<String>) = apps.filter { it.packageName !in hiddenApps }
    override suspend fun contextAwareQuickApps(hiddenApps: Set<String>) = recentApps(hiddenApps)
    override suspend fun contacts(query: String) = contactBook.filter { it.name.contains(query, ignoreCase = true) }
    /** When set, the local search waits here (on its own thread) until a test lets it go on. */
    @Volatile var holdCachedSuggestionLookup: java.util.concurrent.CountDownLatch? = null
    override fun cachedWebSuggestions(query: String, engine: String): List<com.pixel.intelligentsearch.core.data.WebSuggestion>? {
        holdCachedSuggestionLookup?.await(10, java.util.concurrent.TimeUnit.SECONDS)
        return null
    }
    /** Every query web suggestions were asked for, in order. */
    val suggestionRequests: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())
    override suspend fun webSuggestions(query: String, engine: String): List<com.pixel.intelligentsearch.core.data.WebSuggestion> {
        suggestionRequests += query
        return webSuggestions.filter { it.startsWith(query) }.map { com.pixel.intelligentsearch.core.data.WebSuggestion(it) }
    }
}

/**
 * The search ViewModel against a stand-in device: what it loads, filters and remembers. The stand-in replaces the
 * real sources for this test only; the screenshot tests keep rendering the real device.
 */
@HiltAndroidTest
@UninstallModules(DeviceSearchSourcesModule::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class)
class SearchViewModelTest {

    @Module
    @InstallIn(SingletonComponent::class)
    object FakeSourcesModule {
        @Provides
        @Singleton
        fun provideSources(): DeviceSearchSources = FakeDeviceSearchSources()
    }

    @get:Rule val hilt = HiltAndroidRule(this)

    @Inject lateinit var sources: DeviceSearchSources
    private val device get() = sources as FakeDeviceSearchSources

    private var scenario: ActivityScenario<HiltTestActivity>? = null
    private lateinit var viewModel: SearchViewModel
    private val prefs get() = ApplicationProvider.getApplicationContext<Context>()
        .getSharedPreferences(SettingsManager.PREFS_NAME, Context.MODE_PRIVATE)

    @Before
    fun setUp() {
        hilt.inject()
        prefs.edit().clear().commit()
    }

    @After
    fun tearDown() {
        scenario?.close()
        scenario = null
        ShadowChoreographer.setPaused(false)
    }

    /** Creates the ViewModel the way the overlay does, after the test has set its settings. */
    private fun start() {
        scenario?.close()
        val launched = ActivityScenario.launch(HiltTestActivity::class.java)
        scenario = launched
        launched.onActivity { viewModel = ViewModelProvider(it)[SearchViewModel::class.java] }
    }

    /**
     * Shows the real overlay on that ViewModel. Its animations never end, so frames run only when asked for (these
     * tests check what is loaded, not what is drawn); otherwise the looper would never go idle.
     */
    private fun showOverlay() {
        com.pixel.intelligentsearch.feature.settings.TutorialManager.completeTutorial(prefs)
        start()
        ShadowChoreographer.setPaused(true)
        checkNotNull(scenario).onActivity { activity ->
            activity.setContent {
                IntelligentSearchTheme(darkTheme = false) {
                    SearchOverlayScreen(onOpenSettings = {}, onLaunchApp = { _, _, _, _ -> true }, viewModel = viewModel, isKeyboardDisabled = true)
                }
            }
        }
    }

    /** The user leaves the overlay for another app and comes back to it. */
    private fun leaveAndReturn() {
        val active = checkNotNull(scenario)
        active.moveToState(Lifecycle.State.CREATED)
        active.moveToState(Lifecycle.State.RESUMED)
    }

    private fun await(what: String, condition: (SearchUiState) -> Boolean) = viewModel.awaitState(what, condition)

    @Test
    fun initialLoadListsAppsAndRecentsWithoutHiddenApps() {
        prefs.edit().put(SettingsManager.HIDDEN_APPS, setOf("com.example.hidden")).commit()
        start()
        viewModel.loadInitialData()
        // Calendar events are no longer the search's: At a Glance reads them, only with Calendar Events on.
        val state = await("initial data") { it.allApps.isNotEmpty() && it.recentApps.isNotEmpty() }
        assertEquals(listOf("Calendar", "Camera", "Hidden Thing"), state.allApps.map { it.name })
        // Launcher predictions (real here) may add apps; the device's recents must be there and hidden apps never.
        val recents = state.recentApps.map { it.name }
        assertTrue("recents were $recents", recents.containsAll(listOf("Calendar", "Camera")))
        assertTrue("recents were $recents", "Hidden Thing" !in recents)
    }

    @Test
    fun aQueryFetchesWebSuggestionsAndClearingForgetsThem() {
        prefs.edit().put(SettingsManager.SEARCH_WEB, true).put(SettingsManager.SEARCH_WEB_SUGGESTIONS, true).commit()
        start()
        viewModel.onQueryChanged("weather")
        assertEquals(listOf("weather today", "weather tomorrow"), await("web suggestions") { it.webSuggestions.isNotEmpty() }.webSuggestions.map { it.query })

        viewModel.onQueryChanged("")
        val cleared = await("cleared") { it.query.isEmpty() && it.webSuggestions.isEmpty() }
        assertEquals("", cleared.query)
    }

    @Test
    fun aQueryWithABangAsksForNoWebSuggestions() {
        // The engine read "!w android" as "with android": its suggestions searched it, not the bang's site.
        prefs.edit().put(SettingsManager.SEARCH_WEB, true).put(SettingsManager.SEARCH_WEB_SUGGESTIONS, true).commit()
        device.webSuggestions = listOf("!w android phone", "android", "android auto")
        start()
        viewModel.onQueryChanged("!w android")
        awaitLocalResults()
        finishBackgroundWork()
        assertEquals(emptyList<String>(), device.suggestionRequests.toList())
        assertEquals(emptyList<String>(), viewModel.uiState.value.webSuggestions.map { it.query })

        // Without the bang the same words are asked for as usual.
        viewModel.onQueryChanged("android")
        assertEquals(listOf("android", "android auto"), await("web suggestions") { it.webSuggestions.isNotEmpty() }.webSuggestions.map { it.query })
        assertEquals(listOf("android"), device.suggestionRequests.toList())
    }

    @Test
    fun aHandedInQueryIsSearchedOnThePhoneOnlyUntilTheUserPressesEnter() {
        prefs.edit().put(SettingsManager.SEARCH_WEB, true).put(SettingsManager.SEARCH_WEB_SUGGESTIONS, true).commit()
        start()
        // Selected text, a share or another app's search, as MainActivity hands it in.
        viewModel.seedQuery("weather")
        val local = awaitLocalResults()
        finishBackgroundWork()
        assertEquals(false, viewModel.queryConfirmed.value)
        // The tap-through weather card is the phone's own; the forecast and the suggestions would ask a server.
        assertEquals("weather", local.instantAnswer?.iconType)
        assertEquals(emptyList<String>(), viewModel.uiState.value.webSuggestions.map { it.query })
        assertNull(viewModel.uiState.value.liveAnswer)

        // A cursor move hands the same text back; it is no edit.
        viewModel.onQueryChanged("weather")
        finishBackgroundWork()
        assertEquals(false, viewModel.queryConfirmed.value)
        assertEquals(emptyList<String>(), viewModel.uiState.value.webSuggestions.map { it.query })

        viewModel.confirmQuery()
        assertEquals(listOf("weather today", "weather tomorrow"), await("web suggestions") { it.webSuggestions.isNotEmpty() }.webSuggestions.map { it.query })
        // No location is set or allowed here, so the forecast asks for one rather than going out.
        assertEquals(com.pixel.intelligentsearch.core.answers.LiveAnswer.WeatherNeedsLocation("weather"), await("forecast") { it.liveAnswer != null }.liveAnswer)
    }

    @Test
    fun editingAHandedInQueryMakesItTheUsersOwn() {
        prefs.edit().put(SettingsManager.SEARCH_WEB, true).put(SettingsManager.SEARCH_WEB_SUGGESTIONS, true).commit()
        start()
        viewModel.seedQuery("weather")
        awaitLocalResults()
        finishBackgroundWork()
        assertEquals(emptyList<String>(), viewModel.uiState.value.webSuggestions.map { it.query })

        viewModel.onQueryChanged("weather t")
        assertEquals(true, viewModel.queryConfirmed.value)
        assertEquals(listOf("weather today", "weather tomorrow"), await("web suggestions") { it.webSuggestions.isNotEmpty() }.webSuggestions.map { it.query })
    }

    @Test
    fun aHandedInQueryStillGetsThePhonesOwnResults() {
        start()
        viewModel.seedQuery("cal")
        assertEquals("Calendar", await("app results") { it.filteredApps.isNotEmpty() }.filteredApps.first().name)
        viewModel.seedQuery("translate hello to spanish")
        // Translations are handed to Google Translate only when tapped, so the card shows at once.
        assertEquals(
            com.pixel.intelligentsearch.core.answers.LiveAnswer.Translation("translate hello to spanish", "hello", null, "es"),
            await("translation") { it.liveAnswer != null }.liveAnswer
        )
    }

    @Test
    fun suggestionsThatArriveBeforeTheLocalResultsAreKept() {
        prefs.edit().put(SettingsManager.SEARCH_WEB, true).put(SettingsManager.SEARCH_WEB_SUGGESTIONS, true).commit()
        // The local search is held at its cached-suggestion lookup until the engine's answer has landed.
        val localSearch = java.util.concurrent.CountDownLatch(1)
        device.holdCachedSuggestionLookup = localSearch
        start()
        viewModel.onQueryChanged("weather")
        await("web suggestions") { it.webSuggestions.isNotEmpty() }
        localSearch.countDown()

        val local = await("local results") { it.instantAnswer != null }
        assertEquals(listOf("weather today", "weather tomorrow"), local.webSuggestions.map { it.query })
    }

    @Test
    fun typingFindsAnIndexedApp() {
        start()
        viewModel.onQueryChanged("cal")
        val apps = await("app results") { it.filteredApps.isNotEmpty() }.filteredApps.map { it.name }
        // The instant results are prefix matches only; the full search may add a near miss ("Camera", one letter
        // off) once the index is ready, which is when a slow machine first sees results. The match ranks first either way.
        assertEquals("apps were $apps", "Calendar", apps.first())
    }

    @Test
    fun arithmeticIsAnsweredInline() {
        start()
        viewModel.onQueryChanged("12*12")
        val result = await("math") { it.mathResult != null }.mathResult!!
        assertTrue("math result was $result", result.contains("144"))
    }

    @Test
    fun ansCarriesOnFromTheLastCalculationOnceItsQueryEnds() {
        prefs.edit().put(SettingsManager.SEARCH_WEB, true).put(SettingsManager.SEARCH_WEB_SUGGESTIONS, true).commit()
        start()
        assertTrue(search("12*4+7").mathResult!!.contains("55"))
        // A result is kept when its query ends (the field is cleared), not on every keystroke.
        search("")
        val next = search("ans/5")
        assertEquals("11", next.mathResult)
        assertEquals("ans = 55", next.mathAns)
        assertEquals(listOf("55"), next.earlierResults.map { it.shown })
        // "ans" is the calculator's word, so the sum is not sent off for web suggestions ("and 5 letter words").
        finishBackgroundWork()
        assertFalse(device.suggestionRequests.toList().toString(), "ans/5" in device.suggestionRequests)
        // A sum without "ans" doesn't mention it, and the one before has joined the earlier results.
        search("")
        val plain = search("2+2")
        assertEquals(null, plain.mathAns)
        assertEquals(listOf("11", "55"), plain.earlierResults.map { it.shown })
    }

    @Test
    fun aSumBeingTypedKeepsItsCardAndTheEarlierResults() {
        start()
        search("12*4+7")
        search("")
        // The next sum, before its second number: the total so far, with 55 ready to tap in.
        val typing = search("120 +")
        assertEquals("120", typing.mathResult)
        assertEquals(listOf("55"), typing.earlierResults.map { it.shown })
        assertEquals("55", search("12*4+7+").mathResult)
    }

    @Test
    fun aNumberAndAnOperatorAloneStayASearchUntilThereIsSomethingToAdd() {
        start()
        assertEquals(null, search("5-").mathResult)
    }

    @Test
    fun withPreviousSearchesOffNoCalculationIsKept() {
        prefs.edit().putBoolean(SettingsManager.SEARCH_PREVIOUS_SEARCHES.name, false).commit()
        start()
        search("12*4+7")
        search("")
        assertEquals(null, search("ans/5").mathResult)
        assertEquals(emptyList<String>(), search("2+2").earlierResults.map { it.shown })
    }

    @Test
    fun clearingRecentSearchesForgetsTheCalculations() {
        start()
        search("12*4+7")
        search("")
        viewModel.clearSearchHistory()
        assertEquals(null, search("ans/5").mathResult)
    }

    @Test
    fun aCurrencyAnswerSaysWhereItsRatesComeFrom() {
        start()
        viewModel.onQueryChanged("100 usd to eur")
        // Nothing has been fetched here, so the built-in rates answer and the card says so.
        val answer = await("currency answer") { it.instantAnswer != null }.instantAnswer!!
        assertEquals("currency", answer.iconType)
        // Money is written with its currency's decimals.
        assertEquals("100 USD ≈ 92.00 EUR", answer.title)
        assertEquals("Built-in rates", answer.subtitle)
    }

    @Test
    fun aDateQuestionIsAnsweredInline() {
        start()
        viewModel.onQueryChanged("how many days between 2026-03-01 and 2026-06-30")
        val answer = await("date answer") { it.instantAnswer != null }.instantAnswer!!
        assertEquals("date", answer.iconType)
        assertEquals("121 days", answer.title)
        assertEquals("Between Sunday, March 1, 2026 and Tuesday, June 30, 2026", answer.subtitle)
    }

    /** Waits until the latest query's local results, instant answer included, have been published. */
    private fun awaitLocalResults(): SearchUiState {
        var done = false
        viewModel.viewModelScope.launch { viewModel.awaitSearch(); done = true }
        return await("local results") { done }
    }

    private fun pending(job: AppJob) = job.isPending(ApplicationProvider.getApplicationContext())

    @Test
    fun aTimeInAnotherZoneIsAnsweredOnTheClockCard() {
        start()
        viewModel.onQueryChanged("time in jst")
        val answer = await("time answer") { it.instantAnswer != null }.instantAnswer!!
        assertEquals("time", answer.iconType)
        assertTrue(answer.subtitle, answer.subtitle.startsWith("Current time in JST"))
    }

    @Test
    fun aCoinFlipIsAnsweredInline() {
        start()
        viewModel.onQueryChanged("flip a coin")
        val answer = await("coin answer") { it.instantAnswer != null }.instantAnswer!!
        assertEquals("random", answer.iconType)
        assertTrue(answer.title, answer.title == "Heads" || answer.title == "Tails")
    }

    @Test
    fun chanceAnswersFollowTheCalculatorSwitch() {
        prefs.edit().put(SettingsManager.SEARCH_CALCULATOR, false).commit()
        start()
        viewModel.onQueryChanged("roll a die")
        assertNull(awaitLocalResults().instantAnswer)
    }

    @Test
    fun eventReminderAndAlarmRowsSayWhenTheyAreSet() {
        // The rows said only "call mom", "Meeting" and "7:00 AM": not the day Enter would set them for. The day and time
        // come first, so a long task or large text cuts the task, never when.
        start()
        fun row(query: String, title: String): DirectAction {
            viewModel.onQueryChanged(query)
            return await(title) { state -> state.directActions.any { it.title == title } }.directActions.first { it.title == title }
        }
        assertEquals("Tomorrow, 9:00 AM · call mom", row("remind me to call mom tomorrow at 9am", "Set Reminder").subtitle)
        assertEquals("Tomorrow, 3:00 PM · Meeting", row("meeting tomorrow at 3pm", "Add Calendar Event").subtitle)
        val alarm = row("set alarm for 7am", "Set Alarm").subtitle
        assertTrue(alarm, alarm == "Today, 7:00 AM" || alarm == "Tomorrow, 7:00 AM")
    }

    @Test
    fun playOffersAMediaAction() {
        start()
        viewModel.onQueryChanged("play jazz on spotify")
        val action = await("media action") { state -> state.directActions.any { it.iconType == "media" } }
            .directActions.first { it.iconType == "media" }
        assertEquals("Play jazz", action.title)
        assertEquals("Spotify", action.subtitle)
        assertEquals("com.spotify.music", action.intent?.`package`)
        assertNull(action.fallbackIntent?.`package`)
    }

    @Test
    fun dateAnswersFollowTheCalculatorSwitch() {
        prefs.edit().put(SettingsManager.SEARCH_CALCULATOR, false).commit()
        start()
        viewModel.onQueryChanged("how many days between 2026-03-01 and 2026-06-30")
        assertNull(awaitLocalResults().instantAnswer)
    }

    @Test
    fun aCurrencyAnswerStartsTheRatesDownload() {
        start()
        viewModel.onQueryChanged("100 usd to eur")
        assertEquals("currency", awaitLocalResults().instantAnswer?.iconType)
        assertTrue(pending(AppJob.CURRENCY_FIRST_FETCH))
        assertTrue(pending(AppJob.CURRENCY_DAILY))
    }

    @Test
    fun withTheCalculatorOffACurrencyQueryNeverStartsTheRatesDownload() {
        prefs.edit().put(SettingsManager.SEARCH_CALCULATOR, false).commit()
        start()
        viewModel.onQueryChanged("100 usd to eur")
        assertNull(awaitLocalResults().instantAnswer)
        assertFalse(pending(AppJob.CURRENCY_FIRST_FETCH))
        assertFalse(pending(AppJob.CURRENCY_DAILY))
    }

    @Test
    fun searchHistoryIsRememberedAndCanBeRemoved() {
        start()
        viewModel.addSearchHistory("first")
        viewModel.addSearchHistory("second")
        assertEquals(listOf("second", "first"), await("history") { it.recentSearches.size == 2 }.recentSearches)
        viewModel.removeSearchHistory("second")
        assertEquals(listOf("first"), await("removal") { it.recentSearches.size == 1 }.recentSearches)
    }

    /** Makes the Battery page open, as the Settings app would on a phone. */
    private fun batteryPageResolves() {
        installActivityFor(android.content.Intent(android.content.Intent.ACTION_POWER_USAGE_SUMMARY), settingsPage)
    }

    @Test
    fun aSettingsPageIsOfferedAlongsideTheQuickToggle() {
        batteryPageResolves()
        start()
        viewModel.onQueryChanged("battery")
        val state = await("settings results") { it.androidSettings.isNotEmpty() }
        assertEquals("Battery", state.androidSettings.first().title)
        // The Battery Saver quick toggle is still there: settings pages complement it.
        assertEquals("battery", state.systemToggle?.id)
    }

    /** Makes [intent] open a Settings activity. */
    private fun opens(intent: android.content.Intent) {
        installActivityFor(intent, settingsPage)
    }

    private fun appDetailsOpens() = opens(
        com.pixel.intelligentsearch.core.search.AndroidSettingsSearch.appDetailsIntent(ApplicationProvider.getApplicationContext<Context>().packageName)
    )

    /** Types [query] and waits until its search has finished. */
    private fun search(query: String): SearchUiState {
        viewModel.onQueryChanged(query)
        kotlinx.coroutines.runBlocking { viewModel.awaitSearch() }
        return await("results for $query") { it.query == query }
    }

    private fun appInfoTitles(state: SearchUiState) = state.androidSettings.filter { it.app != null }.map { it.title }

    @Test
    fun appInfoLeavesOutHiddenApps() {
        appDetailsOpens()
        prefs.edit().put(SettingsManager.HIDDEN_APPS, setOf("com.example.hidden")).commit()
        start()
        // A visible app's App Info is found, so the app index is ready...
        viewModel.onQueryChanged("app info camera")
        assertEquals(listOf("Camera App Info"), appInfoTitles(await("camera app info") { appInfoTitles(it).isNotEmpty() }))
        // ...and the hidden app's isn't.
        assertEquals(emptyList<String>(), appInfoTitles(search("app info hidden thing")))
        assertEquals(emptyList<String>(), appInfoTitles(search("hidden thing")))
    }

    @Test
    fun appInfoNeedsTheAppsSourceToo() {
        appDetailsOpens()
        start()
        // With both sources on, asking for an app's settings finds its App Info.
        viewModel.onQueryChanged("calendar settings")
        assertEquals(listOf("Calendar App Info"), appInfoTitles(await("calendar app info") { appInfoTitles(it).isNotEmpty() }))

        prefs.edit().put(SettingsManager.SEARCH_APPS, false).commit()
        shadowOf(Looper.getMainLooper()).idle()
        val state = search("app info camera")
        assertEquals(emptyList<String>(), appInfoTitles(state))
        assertEquals(emptyList<String>(), appInfoTitles(search("camera")))
    }

    /** What a quick toggle card shows, without its callbacks (which compare by identity). */
    private fun shown(state: SearchUiState): List<Any?> {
        val toggle = state.systemToggle
        return listOf(
            toggle?.id, toggle?.title, toggle?.subtitle, toggle?.iconType, toggle?.isEnabled, toggle?.isActionOnly,
            state.filteredApps.map { it.name }, state.directActions.map { it.title }, state.mathResult, state.instantAnswer
        )
    }

    @Test
    fun quickTogglesShowAlongsideTheirSettingsPages() {
        opens(android.content.Intent(android.provider.Settings.ACTION_WIFI_SETTINGS))
        opens(android.content.Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS))
        opens(android.content.Intent(android.provider.Settings.ACTION_AIRPLANE_MODE_SETTINGS))
        start()
        val toggles = listOf("wifi" to "Wi-Fi", "bluetooth" to "Bluetooth", "flashlight" to "Flashlight", "airplane mode" to "Airplane Mode")
        val withPages = toggles.map { (query, title) ->
            val state = search(query)
            assertEquals("toggle for \"$query\"", title, state.systemToggle?.title)
            // Wi-Fi, Bluetooth and Airplane Mode also have a Settings page; the flashlight has none.
            assertEquals("pages for \"$query\"", query != "flashlight", state.androidSettings.isNotEmpty())
            shown(state)
        }
        // Every query kept its own toggle.
        assertEquals(toggles.map { it.second }, withPages.map { it[1] })
    }

    /** Installs a browser for https links. */
    private fun installBrowser() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val component = android.content.ComponentName("org.example.browser", "org.example.browser.Main")
        val pm = shadowOf(context.packageManager)
        pm.addActivityIfNotPresent(component)
        pm.addIntentFilterForActivity(component, android.content.IntentFilter(Intent.ACTION_VIEW).apply {
            addCategory(Intent.CATEGORY_DEFAULT)
            addDataScheme("https")
        })
    }

    private fun copy(text: String) {
        ApplicationProvider.getApplicationContext<Context>().getSystemService(ClipboardManager::class.java)
            .setPrimaryClip(ClipData.newPlainText("copied", text))
    }

    @Test
    fun copiedTextIsSearchedWithTheChosenEngine() {
        prefs.edit().put(SettingsManager.SEARCH_ENGINE, "DuckDuckGo").put(SettingsManager.SMART_CLIPBOARD_SUGGESTIONS, true).commit()
        installBrowser()
        copy("cats")
        start()
        // What the overlay does as its window gains focus.
        kotlinx.coroutines.runBlocking { viewModel.refreshClipboardActions() }
        val search = viewModel.uiState.value.directActions.single { it.title == "Search Copied Text" }
        // Never the system web search, which would hand the copied text to Google whatever the chosen engine.
        assertEquals(Intent.ACTION_VIEW, search.intent?.action)
        assertEquals("duckduckgo.com", search.intent?.data?.host)
    }

    /** Serves a contact card as text to whoever opens it, as the Contacts provider does for an app allowed to read it. */
    class CardProvider : android.content.ContentProvider() {
        override fun onCreate() = true
        override fun getType(uri: android.net.Uri) = "text/x-vcard"
        override fun openTypedAssetFile(uri: android.net.Uri, mimeTypeFilter: String, opts: android.os.Bundle?): android.content.res.AssetFileDescriptor {
            val card = java.io.File.createTempFile("card", ".vcf").apply { writeText("BEGIN:VCARD FN:Ada Lovelace TEL:+15550100 END:VCARD") }
            val descriptor = android.os.ParcelFileDescriptor.open(card, android.os.ParcelFileDescriptor.MODE_READ_ONLY)
            return android.content.res.AssetFileDescriptor(descriptor, 0, android.content.res.AssetFileDescriptor.UNKNOWN_LENGTH)
        }
        override fun query(uri: android.net.Uri, projection: Array<String>?, selection: String?, selectionArgs: Array<String>?, sortOrder: String?) = null
        override fun insert(uri: android.net.Uri, values: android.content.ContentValues?) = null
        override fun delete(uri: android.net.Uri, selection: String?, selectionArgs: Array<String>?) = 0
        override fun update(uri: android.net.Uri, values: android.content.ContentValues?, selection: String?, selectionArgs: Array<String>?) = 0
    }

    @Test
    fun aCopiedContentAddressIsNeverReadThroughTheApp() {
        prefs.edit().put(SettingsManager.SMART_CLIPBOARD_SUGGESTIONS, true).put(SettingsManager.SEARCH_ENGINE, "DuckDuckGo").commit()
        installBrowser()
        org.robolectric.Robolectric.setupContentProvider(CardProvider::class.java, "com.example.cards")
        // Another app's clip pointing at a contact's card, which this app could open with its own permission.
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(
            ClipData.newUri(context.contentResolver, "contact", android.net.Uri.parse("content://com.example.cards/ada"))
        )
        start()
        kotlinx.coroutines.runBlocking { viewModel.refreshClipboardActions() }
        assertEquals(emptyList<DirectAction>(), viewModel.uiState.value.directActions)
    }

    @Test
    fun aLongClipIsCutLikeAnyQuery() {
        prefs.edit().put(SettingsManager.SMART_CLIPBOARD_SUGGESTIONS, true).put(SettingsManager.SEARCH_ENGINE, "DuckDuckGo").commit()
        installBrowser()
        copy("cats ".repeat(1_000))
        start()
        kotlinx.coroutines.runBlocking { viewModel.refreshClipboardActions() }
        val search = viewModel.uiState.value.directActions.single { it.title == "Search Copied Text" }
        assertTrue("was ${search.subtitle.length}", search.subtitle.length <= MAX_CLIP_CHARS)
        assertTrue(search.subtitle.startsWith("cats cats"))

        // A link cut short would open some other page, so a link longer than that is not offered as one.
        copy("https://example.com/" + "a".repeat(MAX_CLIP_CHARS))
        kotlinx.coroutines.runBlocking { viewModel.refreshClipboardActions() }
        assertTrue(viewModel.uiState.value.directActions.none { it.title == "Open Link" })
    }

    @Test
    fun aDismissedClipboardSuggestionStaysDismissedWhenTheOverlayComesBack() {
        prefs.edit().put(SettingsManager.SMART_CLIPBOARD_SUGGESTIONS, true).commit()
        copy("cats")
        start()
        kotlinx.coroutines.runBlocking { viewModel.refreshClipboardActions() }
        val suggestion = viewModel.uiState.value.directActions.single { it.subtitle == "cats" }

        viewModel.dismissDirectAction(suggestion)
        // The window gains focus again on the way back, and the same clip is read again.
        kotlinx.coroutines.runBlocking { viewModel.refreshClipboardActions() }
        assertEquals(emptyList<DirectAction>(), viewModel.uiState.value.directActions)

        // Something new copied is offered.
        copy("dogs")
        kotlinx.coroutines.runBlocking { viewModel.refreshClipboardActions() }
        assertEquals(listOf("dogs"), viewModel.uiState.value.directActions.map { it.subtitle })
    }

    @Test
    fun comingBackToTheOverlayRefreshesAppUsageWithFileSearchOff() {
        prefs.edit().put(SettingsManager.SEARCH_FILES, false).commit()
        showOverlay()
        await("first usage read") { device.appUsageReads.get() > 0 }
        val reads = device.appUsageReads.get()

        // Usage is re-read at most every five minutes.
        ShadowSystemClock.advanceBy(Duration.ofMinutes(6))
        leaveAndReturn()

        await("usage re-read") { device.appUsageReads.get() > reads }
    }

    @Test
    fun reloadOnResumeRefreshesAiOfferAfterSettingsChanges() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vaultPrefs = context.getSharedPreferences(
            com.pixel.intelligentsearch.core.security.AiKeyVault.PREFS_FILE,
            Context.MODE_PRIVATE
        )
        vaultPrefs.edit().clear().commit()
        prefs.edit()
            .put(SettingsManager.AI_ANSWERS_ENABLED, false)
            .put(SettingsManager.AI_PROVIDER, com.pixel.intelligentsearch.core.ai.AiProvider.ANTHROPIC.id)
            .commit()

        start()
        viewModel.onQueryChanged("how tall is everest?")
        assertNull(awaitLocalResults().aiOffer)

        // Returning from Settings after turning AI Answers on and adding a Claude key surfaces the Ask row.
        prefs.edit().put(SettingsManager.AI_ANSWERS_ENABLED, true).commit()
        vaultPrefs.edit()
            .putString("ai_key_${com.pixel.intelligentsearch.core.ai.AiProvider.ANTHROPIC.id}_cipher", "stored_cipher")
            .commit()
        viewModel.reloadOnResume()
        assertEquals(com.pixel.intelligentsearch.core.ai.AiProvider.ANTHROPIC, viewModel.uiState.value.aiOffer)

        // Switching provider in Settings updates aiOffer to the new provider on resume.
        vaultPrefs.edit()
            .putString("ai_key_${com.pixel.intelligentsearch.core.ai.AiProvider.OPENAI.id}_cipher", "stored_openai")
            .commit()
        prefs.edit().put(SettingsManager.AI_PROVIDER, com.pixel.intelligentsearch.core.ai.AiProvider.OPENAI.id).commit()
        viewModel.reloadOnResume()
        assertEquals(com.pixel.intelligentsearch.core.ai.AiProvider.OPENAI, viewModel.uiState.value.aiOffer)

        // Removing the key in Settings clears aiOffer immediately on resume.
        vaultPrefs.edit().remove("ai_key_${com.pixel.intelligentsearch.core.ai.AiProvider.OPENAI.id}_cipher").commit()
        viewModel.reloadOnResume()
        assertNull(viewModel.uiState.value.aiOffer)

        // Re-adding key restores offer, and toggling AI Answers off clears it on resume.
        vaultPrefs.edit()
            .putString("ai_key_${com.pixel.intelligentsearch.core.ai.AiProvider.OPENAI.id}_cipher", "stored_openai")
            .commit()
        viewModel.reloadOnResume()
        assertEquals(com.pixel.intelligentsearch.core.ai.AiProvider.OPENAI, viewModel.uiState.value.aiOffer)

        prefs.edit().put(SettingsManager.AI_ANSWERS_ENABLED, false).commit()
        viewModel.reloadOnResume()
        assertNull(viewModel.uiState.value.aiOffer)

        vaultPrefs.edit().clear().commit()
    }

    @Test
    fun streamingAiTokensEmitOnAiAnswerStateWithoutCopyingUiStatePerChunk() {
        prefs.edit().put(SettingsManager.SEARCH_WEB_SUGGESTIONS, false).commit()
        start()
        val query = "why is the sky blue?"
        viewModel.onQueryChanged(query)
        awaitLocalResults()
        finishBackgroundWork()

        val uiEmissions = java.util.Collections.synchronizedList(mutableListOf<SearchUiState>())
        val aiEmissions = java.util.Collections.synchronizedList(mutableListOf<com.pixel.intelligentsearch.core.ai.AiAnswerState?>())
        val uiCollector = viewModel.viewModelScope.launch { viewModel.uiState.collect { uiEmissions += it } }
        val aiCollector = viewModel.viewModelScope.launch { viewModel.aiAnswerState.collect { aiEmissions += it } }
        shadowOf(Looper.getMainLooper()).idle()

        val stream = kotlinx.coroutines.flow.MutableSharedFlow<com.pixel.intelligentsearch.core.ai.AiAnswerState>(extraBufferCapacity = 16)
        viewModel.startAiAnswerStream(
            query = query,
            provider = { com.pixel.intelligentsearch.core.ai.AiProvider.ANTHROPIC },
            stream = { stream }
        )
        shadowOf(Looper.getMainLooper()).idle()

        val asking = com.pixel.intelligentsearch.core.ai.AiAnswerState.Asking(com.pixel.intelligentsearch.core.ai.AiProvider.ANTHROPIC, query)
        assertTrue(stream.tryEmit(asking))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(asking, viewModel.aiAnswerState.value)
        assertEquals(asking, viewModel.uiState.value.aiAnswer)
        val uiCountAfterAsking = uiEmissions.size

        // Mid-stream 30fps token deltas must emit ONLY on aiAnswerState and never copy SearchUiState.
        val chunks = listOf("Ray", "Rayleigh ", "Rayleigh scat", "Rayleigh scatter", "Rayleigh scattering")
        for (chunk in chunks) {
            val delta = com.pixel.intelligentsearch.core.ai.AiAnswerState.Answer(
                provider = com.pixel.intelligentsearch.core.ai.AiProvider.ANTHROPIC,
                question = query,
                text = chunk,
                done = false
            )
            assertTrue(stream.tryEmit(delta))
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(delta, viewModel.aiAnswerState.value)
            assertEquals("Mid-stream chunk '$chunk' must not emit SearchUiState", uiCountAfterAsking, uiEmissions.size)
        }

        // Terminal Done state syncs cleanly to both aiAnswerState and uiState.aiAnswer.
        val done = com.pixel.intelligentsearch.core.ai.AiAnswerState.Answer(
            provider = com.pixel.intelligentsearch.core.ai.AiProvider.ANTHROPIC,
            question = query,
            text = "Rayleigh scattering.",
            done = true
        )
        assertTrue(stream.tryEmit(done))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(done, viewModel.aiAnswerState.value)
        assertEquals(done, viewModel.uiState.value.aiAnswer)
        assertEquals(uiCountAfterAsking + 1, uiEmissions.size)
        assertTrue(
            "aiAnswerState must have emitted Asking, all 5 deltas, and Done",
            aiEmissions.filterNotNull().size >= 1 + chunks.size + 1
        )

        // Clearing the query resets both flows cleanly back to idle (null).
        viewModel.onQueryChanged("")
        shadowOf(Looper.getMainLooper()).idle()
        assertNull(viewModel.aiAnswerState.value)
        assertNull(viewModel.uiState.value.aiAnswer)

        uiCollector.cancel()
        aiCollector.cancel()
    }

    @Test
    fun failedAiAnswerSyncsTerminalFailureAndClearsOnResumeWhenFixableInSettings() {
        prefs.edit().put(SettingsManager.SEARCH_WEB_SUGGESTIONS, false).commit()
        start()
        val query = "how tall is everest?"
        viewModel.onQueryChanged(query)
        awaitLocalResults()
        finishBackgroundWork()

        val stream = kotlinx.coroutines.flow.MutableSharedFlow<com.pixel.intelligentsearch.core.ai.AiAnswerState>(extraBufferCapacity = 8)
        viewModel.startAiAnswerStream(
            query = query,
            provider = { com.pixel.intelligentsearch.core.ai.AiProvider.OPENAI },
            stream = { stream }
        )
        shadowOf(Looper.getMainLooper()).idle()

        val asking = com.pixel.intelligentsearch.core.ai.AiAnswerState.Asking(com.pixel.intelligentsearch.core.ai.AiProvider.OPENAI, query)
        val chunk = com.pixel.intelligentsearch.core.ai.AiAnswerState.Answer(
            provider = com.pixel.intelligentsearch.core.ai.AiProvider.OPENAI,
            question = query,
            text = "About ",
            done = false
        )
        val failed = com.pixel.intelligentsearch.core.ai.AiAnswerState.Failed(
            provider = com.pixel.intelligentsearch.core.ai.AiProvider.OPENAI,
            question = query,
            problem = com.pixel.intelligentsearch.core.ai.AiProblem.BAD_KEY
        )
        assertTrue(stream.tryEmit(asking))
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(stream.tryEmit(chunk))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(chunk, viewModel.aiAnswerState.value)
        assertEquals(asking, viewModel.uiState.value.aiAnswer)

        assertTrue(stream.tryEmit(failed))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(failed, viewModel.aiAnswerState.value)
        assertEquals(failed, viewModel.uiState.value.aiAnswer)

        viewModel.reloadOnResume()
        shadowOf(Looper.getMainLooper()).idle()
        assertNull(viewModel.aiAnswerState.value)
        assertNull(viewModel.uiState.value.aiAnswer)
    }
}
