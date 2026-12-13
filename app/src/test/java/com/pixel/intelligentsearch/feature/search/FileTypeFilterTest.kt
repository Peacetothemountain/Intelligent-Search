package com.pixel.intelligentsearch.feature.search

import android.content.Context
import android.os.Looper
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.HiltTestActivity
import com.pixel.intelligentsearch.core.data.DeviceSearchSources
import com.pixel.intelligentsearch.core.data.DeviceSearchSourcesModule
import com.pixel.intelligentsearch.core.data.FileItem
import com.pixel.intelligentsearch.core.data.FileTypeGroup
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.put
import com.pixel.intelligentsearch.core.search.CorpusIndexManager
import com.pixel.intelligentsearch.core.search.UnifiedSearchCoordinator
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import dagger.hilt.android.testing.UninstallModules
import dagger.hilt.components.SingletonComponent
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import javax.inject.Inject
import javax.inject.Singleton

/** A device whose only files are a few documents, for searches that name a file type. */
class FileTypeSources : DeviceSearchSources by FakeDeviceSearchSources() {
    /** Per-invocation latch pair so tests can observe arrival and release deterministically. */
    class HeldLookup {
        val arrived = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
    }

    override suspend fun recentFiles(limit: Int, includeHidden: Boolean) = FILES

    /** When set, the Nth lookup matching [heldQuery] signals arrival and waits for release on the Nth [HeldLookup]. */
    @Volatile var heldQuery: String? = null
    @Volatile var heldLookups: List<HeldLookup> = emptyList()
    /** How many matching local searches have looked up cached suggestions while [heldLookups] was set. */
    val lookups = java.util.concurrent.atomic.AtomicInteger()
    override fun cachedWebSuggestions(query: String, engine: String): List<com.pixel.intelligentsearch.core.data.WebSuggestion>? {
        val target = heldQuery
        val held = heldLookups
        if (target != null && query == target && held.isNotEmpty()) {
            val gate = held.getOrNull(lookups.getAndIncrement())
            if (gate != null) {
                gate.arrived.countDown()
                gate.release.await(10, java.util.concurrent.TimeUnit.SECONDS)
            }
        }
        return null
    }

    companion object {
        private fun file(name: String, mime: String, id: Int, modified: Long) =
            FileItem(name, "/storage/emulated/0/Documents/$name", mime, "content://media/external/file/$id", modified)

        val INVOICE_PDF = file("Invoice March.pdf", "application/pdf", 1, 3_000)
        val INVOICE_DOC = file("Invoice March.docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", 2, 2_000)
        val TAX_PDF = file("Tax Return 2025.pdf", "application/pdf", 3, 1_000)
        val FILES = listOf(INVOICE_PDF, INVOICE_DOC, TAX_PDF)
    }
}

/** A query that starts with a file type ("pdf invoice") limits file results to that type until its chip is removed. */
@HiltAndroidTest
@UninstallModules(DeviceSearchSourcesModule::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class)
class FileTypeFilterTest {

    @Module
    @InstallIn(SingletonComponent::class)
    object FileSourcesModule {
        @Provides
        @Singleton
        fun provideSources(): DeviceSearchSources = FileTypeSources()
    }

    @get:Rule val hilt = HiltAndroidRule(this)

    @Inject lateinit var coordinator: UnifiedSearchCoordinator
    @Inject lateinit var corpusIndexManager: CorpusIndexManager
    @Inject lateinit var sources: DeviceSearchSources

    private var scenario: ActivityScenario<HiltTestActivity>? = null
    private lateinit var viewModel: SearchViewModel
    private val prefs get() = ApplicationProvider.getApplicationContext<Context>()
        .getSharedPreferences(SettingsManager.PREFS_NAME, Context.MODE_PRIVATE)

    @Before
    fun setUp() {
        hilt.inject()
        prefs.edit().clear().put(SettingsManager.SEARCH_FILES, true).commit()
        val launched = ActivityScenario.launch(HiltTestActivity::class.java)
        scenario = launched
        launched.onActivity { viewModel = ViewModelProvider(it)[SearchViewModel::class.java] }
        waitFor("initial corpus index to finish") { corpusIndexManager.isIndexReady.value }
        finishBackgroundWork()
        coordinator.replaceFiles(FileTypeSources.FILES)
    }

    @After
    fun tearDown() {
        scenario?.close()
        scenario = null
    }

    /** Searches [query] and waits for its local results. */
    private fun search(query: String): SearchUiState {
        viewModel.onQueryChanged(query)
        var done = false
        viewModel.viewModelScope.launch { viewModel.awaitSearch(); done = true }
        return await(query) { done && it.query == query }
    }

    private fun await(what: String, condition: (SearchUiState) -> Boolean) = viewModel.awaitState(what, condition)

    @Test
    fun aTypeWordLimitsFilesToThatTypeAndShowsItsChip() {
        val state = search("pdf invoice")
        assertEquals(FileTypeGroup.PDF, state.fileTypeFilter)
        assertEquals(listOf(FileTypeSources.INVOICE_PDF), state.files)

        val docs = search("doc invoice")
        assertEquals(FileTypeGroup.DOCUMENTS, docs.fileTypeFilter)
        assertEquals(listOf(FileTypeSources.INVOICE_DOC), docs.files)

        // Without a type word every type is searched.
        val plain = search("invoice")
        assertNull(plain.fileTypeFilter)
        assertEquals(setOf(FileTypeSources.INVOICE_PDF, FileTypeSources.INVOICE_DOC), plain.files.toSet())
    }

    @Test
    fun aTypeAloneListsItsLatestFiles() {
        assertEquals(listOf(FileTypeSources.INVOICE_PDF, FileTypeSources.TAX_PDF), search("pdfs").files)
    }

    @Test
    fun removingTheChipSearchesEveryTypeUntilTheQueryNamesATypeAfresh() {
        assertEquals(FileTypeGroup.PDF, search("pdf invoice").fileTypeFilter)

        viewModel.clearFileTypeFilter()
        val cleared = await("chip removed") { it.fileTypeFilter == null }
        assertEquals("pdf invoice", cleared.query)

        // Typing on keeps it removed...
        assertNull(search("pdf invoice m").fileTypeFilter)
        // ...until the query stops naming that type and then names one again.
        assertNull(search("pd").fileTypeFilter)
        val again = search("pdf tax")
        assertEquals(FileTypeGroup.PDF, again.fileTypeFilter)
        assertEquals(listOf(FileTypeSources.TAX_PDF), again.files)
    }

    /**
     * Removing the chip re-runs the search and cancels the one in flight. A caller already waiting for that search
     * must wait for the re-run, not come back on the cancelled run with the chip still showing.
     */
    @Test
    fun awaitSearchWaitsForTheRunThatReplacedTheOneItWasWaitingFor() {
        // Web suggestions on (Google), so each local search looks the query up in the suggestion cache.
        prefs.edit().put(SettingsManager.SEARCH_WEB, true).put(SettingsManager.SEARCH_WEB_SUGGESTIONS, true).commit()
        assertEquals(FileTypeGroup.PDF, search("pdf invoice").fileTypeFilter)

        val fake = sources as FileTypeSources
        val first = FileTypeSources.HeldLookup()
        val rerun = FileTypeSources.HeldLookup()
        fake.lookups.set(0)
        fake.heldQuery = "pdf invoice x"
        fake.heldLookups = listOf(first, rerun)
        try {
            viewModel.onQueryChanged("pdf invoice x")
            waitFor("the first search to reach the cache") { first.arrived.count == 0L }
            var returnedWith: SearchUiState? = null
            viewModel.viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                viewModel.awaitSearch()
                returnedWith = viewModel.uiState.value
            }
            viewModel.clearFileTypeFilter()
            waitFor("the re-run to reach the cache") { rerun.arrived.count == 0L }

            // The cancelled search ends while the re-run is still going: awaitSearch keeps waiting.
            first.release.countDown()
            finishBackgroundWork(held = 1)
            assertNull("awaitSearch came back on the cancelled search", returnedWith)

            rerun.release.countDown()
            await("awaitSearch to come back") { returnedWith != null }
            assertNull(returnedWith!!.fileTypeFilter)
            assertEquals("pdf invoice x", returnedWith.query)
        } finally {
            fake.heldQuery = null
            fake.heldLookups = emptyList()
            first.release.countDown()
            rerun.release.countDown()
        }
    }

    private fun waitFor(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (true) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            if (System.currentTimeMillis() > deadline) throw AssertionError("timed out waiting for $what")
            Thread.sleep(10)
        }
    }

    @Test
    fun withFileSearchOffNothingIsFiltered() {
        prefs.edit().put(SettingsManager.SEARCH_FILES, false).commit()
        val state = search("pdf invoice")
        assertNull(state.fileTypeFilter)
        assertEquals(emptyList<FileItem>(), state.files)
    }
}
