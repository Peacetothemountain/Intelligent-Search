package com.pixel.intelligentsearch.core.search

import android.Manifest
import android.app.Application
import android.content.Context
import android.graphics.drawable.ColorDrawable
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.HiltTestActivity
import com.pixel.intelligentsearch.core.data.AppItem
import com.pixel.intelligentsearch.core.data.ContactItem
import com.pixel.intelligentsearch.core.data.DeviceSearchSources
import com.pixel.intelligentsearch.core.data.DeviceSearchSourcesModule
import com.pixel.intelligentsearch.core.data.FileItem
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.SystemDataProvider
import com.pixel.intelligentsearch.core.data.WebSuggestion
import com.pixel.intelligentsearch.core.data.settings.put
import com.pixel.intelligentsearch.feature.search.SearchUiState
import com.pixel.intelligentsearch.feature.search.SearchViewModel
import com.pixel.intelligentsearch.feature.search.awaitState
import com.pixel.intelligentsearch.feature.search.finishBackgroundWork
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import dagger.hilt.android.testing.UninstallModules
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Verifies that once [CorpusIndexManager.isContactsReady] is true, [SearchViewModel] never fires
 * live ContactsContract fallback IPCs even while slow file indexing keeps [CorpusIndexManager.isFilesReady]
 * and [CorpusIndexManager.isIndexReady] false.
 */
@HiltAndroidTest
@UninstallModules(DeviceSearchSourcesModule::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class)
class PerDomainReadinessViewModelTest {

    class GatedFilesSources : DeviceSearchSources {
        val filesGate = CompletableDeferred<Unit>()
        val liveContactFallbackCalls = AtomicInteger(0)

        private val apps = listOf(AppItem("Camera", "com.example.camera", ColorDrawable(0)))
        private val book = listOf(ContactItem("Ada Lovelace", "+1 555-0100", "content://contacts/ada"))

        override suspend fun allApps(forceRefresh: Boolean) = apps
        override fun invalidateAppsCache() {}
        override fun appUsage(): Map<String, SystemDataProvider.AppUsage> = emptyMap()
        override suspend fun allContacts() = book
        override suspend fun recentFiles(limit: Int, includeHidden: Boolean): List<FileItem> {
            filesGate.await()
            return emptyList()
        }
        override suspend fun recentApps(hiddenApps: Set<String>) = apps.filter { it.packageName !in hiddenApps }
        override suspend fun contextAwareQuickApps(hiddenApps: Set<String>) = recentApps(hiddenApps)
        override suspend fun contacts(query: String): List<ContactItem> {
            liveContactFallbackCalls.incrementAndGet()
            return book.filter { it.name.contains(query, ignoreCase = true) }
        }
        override fun cachedWebSuggestions(query: String, engine: String): List<WebSuggestion>? = null
        override suspend fun webSuggestions(query: String, engine: String): List<WebSuggestion> = emptyList()
    }

    @Module
    @InstallIn(SingletonComponent::class)
    object GatedSourcesModule {
        @Provides
        @Singleton
        fun provideSources(): DeviceSearchSources = GatedFilesSources()
    }

    @get:Rule val hilt = HiltAndroidRule(this)

    @Inject lateinit var sources: DeviceSearchSources
    @Inject lateinit var corpusIndexManager: CorpusIndexManager

    private val gatedSources get() = sources as GatedFilesSources
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val prefs get() = context.getSharedPreferences(SettingsManager.PREFS_NAME, Context.MODE_PRIVATE)
    private var scenario: ActivityScenario<HiltTestActivity>? = null
    private lateinit var viewModel: SearchViewModel

    @Before
    fun setUp() {
        hilt.inject()
        prefs.edit()
            .clear()
            .put(SettingsManager.SEARCH_CONTACTS, true)
            .put(SettingsManager.SEARCH_FILES, true)
            .put(SettingsManager.SEARCH_WEB, false)
            .commit()
        shadowOf(context as Application).grantPermissions(Manifest.permission.READ_CONTACTS)
    }

    @After
    fun tearDown() {
        gatedSources.filesGate.complete(Unit)
        scenario?.close()
    }

    private fun awaitLocalResults(): SearchUiState {
        var done = false
        viewModel.viewModelScope.launch {
            viewModel.awaitSearch()
            done = true
        }
        return viewModel.awaitState("local results") { done }
    }

    @Test
    fun contactsReadyPreventsLiveContactsFallbacksWhileFilesAreStillIndexing() {
        val launched = ActivityScenario.launch(HiltTestActivity::class.java)
        scenario = launched
        launched.onActivity { viewModel = ViewModelProvider(it)[SearchViewModel::class.java] }

        runBlocking {
            withTimeout(5_000) {
                corpusIndexManager.isAppsReady.first { it }
                corpusIndexManager.isContactsReady.first { it }
            }
        }
        assertTrue(corpusIndexManager.isContactsReady.value)
        assertFalse(corpusIndexManager.isFilesReady.value)
        assertFalse(corpusIndexManager.isIndexReady.value)

        // Regular query with no contact match: must not hit live ContactsContract fallback.
        viewModel.onQueryChanged("zzzzunknown")
        awaitLocalResults()
        finishBackgroundWork()
        assertEquals(0, gatedSources.liveContactFallbackCalls.get())

        // Contacts-scoped query with no match: must not hit live ContactsContract fallback.
        viewModel.onQueryChanged("@zzzzunknown")
        awaitLocalResults()
        finishBackgroundWork()
        assertEquals(0, gatedSources.liveContactFallbackCalls.get())

        // Call intent query with unresolved name: must not hit live ContactsContract fallback.
        viewModel.onQueryChanged("call zzzzunknown")
        awaitLocalResults()
        finishBackgroundWork()
        assertEquals(0, gatedSources.liveContactFallbackCalls.get())

        // Matching contact still resolves purely from the ready in-memory contacts index.
        viewModel.onQueryChanged("Ada")
        val matched = awaitLocalResults()
        assertEquals(listOf("Ada Lovelace"), matched.contacts.map { it.name })
        assertEquals(0, gatedSources.liveContactFallbackCalls.get())
    }
}
