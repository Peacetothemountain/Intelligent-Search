package com.pixel.intelligentsearch.core.data

import android.content.Context
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject

/**
 * The device data search pulls in: installed and recent apps, app usage, contacts, files and web suggestions.
 * Injected rather than called statically, so the search ViewModel and the index can be tested with stand-ins.
 */
interface DeviceSearchSources {
    suspend fun allApps(forceRefresh: Boolean = false): List<AppItem>
    /** Drops the cached app list so the next [allApps] re-reads the device. */
    fun invalidateAppsCache()
    fun appUsage(): Map<String, SystemDataProvider.AppUsage>
    suspend fun allContacts(): List<ContactItem>
    suspend fun recentFiles(limit: Int, includeHidden: Boolean): List<FileItem>
    suspend fun recentApps(hiddenApps: Set<String>): List<AppItem>
    suspend fun contextAwareQuickApps(hiddenApps: Set<String>): List<AppItem>
    suspend fun contacts(query: String): List<ContactItem>
    /** Suggestions already fetched for [query], or null when none are cached. */
    fun cachedWebSuggestions(query: String, engine: String): List<WebSuggestion>?
    suspend fun webSuggestions(query: String, engine: String): List<WebSuggestion>
    /** Searchable upcoming/recent calendar events when READ_CALENDAR is granted; defaults empty in fakes. */
    suspend fun calendarEvents(): List<CalendarEvent> = emptyList()
    /** Searchable app shortcuts from LauncherApps or verified curated actions; defaults empty in fakes. */
    suspend fun appShortcuts(apps: List<AppItem>, hiddenApps: Set<String>): List<AppShortcutItem> = emptyList()
}

/**
 * Asks the search engine for live suggestions, over the network. Injected on its own so that a test which builds the
 * real [DeviceSearchSourcesImpl] never sends what it types to the engine unless it means to.
 */
fun interface WebSuggestionService {
    suspend fun suggestions(query: String, engine: String): List<WebSuggestion>
}

/** The real device, through the existing providers. */
class DeviceSearchSourcesImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val web: WebSuggestionService
) : DeviceSearchSources {
    override suspend fun allApps(forceRefresh: Boolean): List<AppItem> = SystemDataProvider.getAllApps(context, forceRefresh)
    override fun invalidateAppsCache() = SystemDataProvider.invalidateAppsCache()
    override fun appUsage(): Map<String, SystemDataProvider.AppUsage> = SystemDataProvider.getAppUsage(context)
    override suspend fun allContacts(): List<ContactItem> = SystemDataProvider.getAllContacts(context)
    override suspend fun recentFiles(limit: Int, includeHidden: Boolean): List<FileItem> =
        SystemDataProvider.getAllRecentFiles(context, limit = limit, includeHidden = includeHidden)
    override suspend fun recentApps(hiddenApps: Set<String>): List<AppItem> = SystemDataProvider.getRecentApps(context, hiddenApps)
    override suspend fun contextAwareQuickApps(hiddenApps: Set<String>): List<AppItem> = SystemDataProvider.getContextAwareQuickApps(context, hiddenApps)
    override suspend fun contacts(query: String): List<ContactItem> = SystemDataProvider.getContacts(context, query)
    override fun cachedWebSuggestions(query: String, engine: String): List<WebSuggestion>? = WebSearchProvider.getCachedSuggestions(query, engine)
    override suspend fun webSuggestions(query: String, engine: String): List<WebSuggestion> = web.suggestions(query, engine)
    override suspend fun calendarEvents(): List<CalendarEvent> = SystemDataProvider.getSearchableEvents(context)
    override suspend fun appShortcuts(apps: List<AppItem>, hiddenApps: Set<String>): List<AppShortcutItem> =
        AppShortcutProvider.loadShortcuts(context, apps, hiddenApps)
}

@Module
@InstallIn(SingletonComponent::class)
abstract class DeviceSearchSourcesModule {
    @Binds
    abstract fun bindDeviceSearchSources(impl: DeviceSearchSourcesImpl): DeviceSearchSources
}

@Module
@InstallIn(SingletonComponent::class)
object WebSuggestionServiceModule {
    @Provides
    fun provideWebSuggestionService(): WebSuggestionService =
        WebSuggestionService { query, engine -> WebSearchProvider.getWebSuggestions(query, engine) }
}
