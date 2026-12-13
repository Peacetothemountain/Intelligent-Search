package com.pixel.intelligentsearch.core.profile

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.core.data.AppItem
import com.pixel.intelligentsearch.core.data.ContactItem
import com.pixel.intelligentsearch.core.data.DeviceSearchSources
import com.pixel.intelligentsearch.core.data.FileItem
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.SystemDataProvider
import com.pixel.intelligentsearch.core.data.WebSuggestion
import com.pixel.intelligentsearch.core.search.CorpusIndexManager
import com.pixel.intelligentsearch.core.search.SystemActionRouter
import com.pixel.intelligentsearch.core.search.UnifiedSearchCoordinator
import com.pixel.intelligentsearch.core.system.SystemToggleManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.util.ReflectionHelpers
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Verifies Private Space and Work Profile availability/accessibility broadcasts emit profile-change
 * events from [MultiProfileManager] and trigger background app corpus reindexing in [CorpusIndexManager].
 */
@RunWith(RobolectricTestRunner::class)
class ProfileBroadcastReindexTest {

    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val scope = CoroutineScope(SupervisorJob())

    @After
    fun tearDown() = scope.cancel()

    private class MutableAppSources(initial: List<AppItem>) : DeviceSearchSources {
        val currentApps = AtomicReference(initial)
        val forceRefreshCount = AtomicInteger(0)

        override suspend fun allApps(forceRefresh: Boolean): List<AppItem> {
            if (forceRefresh) forceRefreshCount.incrementAndGet()
            return currentApps.get()
        }

        override fun invalidateAppsCache() {}
        override fun appUsage(): Map<String, SystemDataProvider.AppUsage> = emptyMap()
        override suspend fun allContacts(): List<ContactItem> = emptyList()
        override suspend fun recentFiles(limit: Int, includeHidden: Boolean): List<FileItem> = emptyList()
        override suspend fun recentApps(hiddenApps: Set<String>): List<AppItem> = emptyList()
        override suspend fun contextAwareQuickApps(hiddenApps: Set<String>): List<AppItem> = emptyList()
        override suspend fun contacts(query: String): List<ContactItem> = emptyList()
        override fun cachedWebSuggestions(query: String, engine: String): List<WebSuggestion>? = null
        override suspend fun webSuggestions(query: String, engine: String): List<WebSuggestion> = emptyList()
    }

    private fun createCoordinator(profiles: MultiProfileManager) = UnifiedSearchCoordinator(
        context,
        SystemActionRouter(context, SystemToggleManager(context)),
        profiles,
        SettingsManager(context)
    )

    @Test
    fun accessibleInaccessibleAndManagedProfileBroadcastsEmitAndReindexApps() {
        val profiles = MultiProfileManager(context)
        val receivedEvents = Collections.synchronizedList(mutableListOf<MultiProfileManager.ProfileChangeEvent>())
        scope.launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
            profiles.profileChanges.collect { receivedEvents.add(it) }
        }

        val personalApp = AppItem("Camera", "com.example.camera")
        val privateApp = AppItem("Vault", "com.example.vault")
        val workApp = AppItem("WorkMail", "com.example.workmail")
        val sources = MutableAppSources(listOf(personalApp))
        val coordinator = createCoordinator(profiles)
        val manager = CorpusIndexManager(context, sources, coordinator, scope, profiles)

        manager.initialize()
        runBlocking { withTimeout(5_000) { manager.isAppsReady.first { it } } }
        assertTrue(coordinator.executeSearchSync("Vault").apps.isEmpty())

        // Private Space becomes accessible -> app corpus reindexes in the background.
        sources.currentApps.set(listOf(personalApp, privateApp))
        context.sendBroadcast(Intent(Intent.ACTION_PROFILE_ACCESSIBLE))
        shadowOf(Looper.getMainLooper()).idle()
        runBlocking {
            withTimeout(5_000) {
                while (coordinator.executeSearchSync("Vault").apps.isEmpty()) delay(15)
            }
        }
        assertTrue(receivedEvents.any {
            it.action == Intent.ACTION_PROFILE_ACCESSIBLE &&
                it.kind == MultiProfileManager.ProfileChangeKind.AVAILABLE
        })

        // Private Space becomes inaccessible -> app corpus drops private apps via background reindex.
        val refreshesBeforeLock = sources.forceRefreshCount.get()
        sources.currentApps.set(listOf(personalApp))
        context.sendBroadcast(Intent(Intent.ACTION_PROFILE_INACCESSIBLE))
        shadowOf(Looper.getMainLooper()).idle()
        runBlocking {
            withTimeout(5_000) {
                while (sources.forceRefreshCount.get() <= refreshesBeforeLock ||
                    coordinator.executeSearchSync("Vault").apps.isNotEmpty()
                ) delay(15)
            }
        }
        assertTrue(receivedEvents.any {
            it.action == Intent.ACTION_PROFILE_INACCESSIBLE &&
                it.kind == MultiProfileManager.ProfileChangeKind.UNAVAILABLE
        })

        // Work Profile available / unlocked / unavailable broadcasts all emit and trigger app reindexing.
        for (action in listOf(
            Intent.ACTION_MANAGED_PROFILE_AVAILABLE,
            Intent.ACTION_MANAGED_PROFILE_UNLOCKED,
            Intent.ACTION_MANAGED_PROFILE_UNAVAILABLE
        )) {
            val refreshesBefore = sources.forceRefreshCount.get()
            val expectedKind = if (action == Intent.ACTION_MANAGED_PROFILE_UNAVAILABLE) {
                MultiProfileManager.ProfileChangeKind.UNAVAILABLE
            } else {
                MultiProfileManager.ProfileChangeKind.AVAILABLE
            }
            sources.currentApps.set(
                if (expectedKind == MultiProfileManager.ProfileChangeKind.AVAILABLE) {
                    listOf(personalApp, workApp)
                } else {
                    listOf(personalApp)
                }
            )
            context.sendBroadcast(Intent(action))
            shadowOf(Looper.getMainLooper()).idle()
            runBlocking {
                withTimeout(5_000) {
                    while (sources.forceRefreshCount.get() <= refreshesBefore) delay(15)
                }
            }
            assertTrue("Expected event for $action", receivedEvents.any {
                it.action == action && it.kind == expectedKind
            })
        }
    }

    @Test
    fun api35ProfileAvailableAndUnavailableBroadcastsTriggerBackgroundReindex() {
        val previousSdk = Build.VERSION.SDK_INT
        ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", Build.VERSION_CODES.VANILLA_ICE_CREAM)
        try {
            val profiles = MultiProfileManager(context)
            val receivedEvents = Collections.synchronizedList(mutableListOf<MultiProfileManager.ProfileChangeEvent>())
            scope.launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
                profiles.profileChanges.collect { receivedEvents.add(it) }
            }

            val personalApp = AppItem("Camera", "com.example.camera")
            val privateApp = AppItem("SecretNotes", "com.example.secretnotes")
            val sources = MutableAppSources(listOf(personalApp))
            val coordinator = createCoordinator(profiles)
            val manager = CorpusIndexManager(context, sources, coordinator, scope, profiles)

            manager.initialize()
            runBlocking { withTimeout(5_000) { manager.isAppsReady.first { it } } }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                sources.currentApps.set(listOf(personalApp, privateApp))
                context.sendBroadcast(Intent(Intent.ACTION_PROFILE_AVAILABLE))
                shadowOf(Looper.getMainLooper()).idle()
                runBlocking {
                    withTimeout(5_000) {
                        while (coordinator.executeSearchSync("SecretNotes").apps.isEmpty()) delay(15)
                    }
                }
                assertEquals(
                    MultiProfileManager.ProfileChangeKind.AVAILABLE,
                    receivedEvents.last { it.action == Intent.ACTION_PROFILE_AVAILABLE }.kind
                )

                val refreshesBeforeUnavailable = sources.forceRefreshCount.get()
                sources.currentApps.set(listOf(personalApp))
                context.sendBroadcast(Intent(Intent.ACTION_PROFILE_UNAVAILABLE))
                shadowOf(Looper.getMainLooper()).idle()
                runBlocking {
                    withTimeout(5_000) {
                        while (sources.forceRefreshCount.get() <= refreshesBeforeUnavailable ||
                            coordinator.executeSearchSync("SecretNotes").apps.isNotEmpty()
                        ) delay(15)
                    }
                }
                assertEquals(
                    MultiProfileManager.ProfileChangeKind.UNAVAILABLE,
                    receivedEvents.last { it.action == Intent.ACTION_PROFILE_UNAVAILABLE }.kind
                )
            } else {
                throw AssertionError("Expected Build.VERSION.SDK_INT >= VANILLA_ICE_CREAM")
            }
        } finally {
            ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", previousSdk)
        }
    }
}
