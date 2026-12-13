package com.pixel.intelligentsearch.core.search

import android.Manifest
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Looper
import android.os.SystemClock
import android.provider.ContactsContract
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.core.data.AppItem
import com.pixel.intelligentsearch.core.data.ContactItem
import com.pixel.intelligentsearch.core.data.DeviceSearchSources
import com.pixel.intelligentsearch.core.data.FileItem
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.SystemDataProvider
import com.pixel.intelligentsearch.core.profile.MultiProfileManager
import com.pixel.intelligentsearch.core.system.SystemToggleManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import java.util.concurrent.atomic.AtomicInteger

/** Building the search index from the device sources when the app starts. */
@RunWith(RobolectricTestRunner::class)
class CorpusIndexManagerTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val scope = CoroutineScope(SupervisorJob())

    @After fun stop() = scope.cancel()

    private fun coordinator() = UnifiedSearchCoordinator(
        context,
        SystemActionRouter(context, SystemToggleManager(context)),
        MultiProfileManager(context),
        SettingsManager(context)
    )

    /** A device with one recent file and nothing else. */
    private class OneFileSources : DeviceSearchSources {
        override suspend fun allApps(forceRefresh: Boolean) = emptyList<AppItem>()
        override fun invalidateAppsCache() {}
        override fun appUsage() = emptyMap<String, SystemDataProvider.AppUsage>()
        override suspend fun allContacts() = emptyList<ContactItem>()
        override suspend fun recentFiles(limit: Int, includeHidden: Boolean) =
            listOf(FileItem("report.pdf", "/storage/emulated/0/Download/report.pdf", "application/pdf", "content://media/external/file/1"))
        override suspend fun recentApps(hiddenApps: Set<String>) = emptyList<AppItem>()
        override suspend fun contextAwareQuickApps(hiddenApps: Set<String>) = emptyList<AppItem>()
        override suspend fun contacts(query: String) = emptyList<ContactItem>()
        override fun cachedWebSuggestions(query: String, engine: String): List<com.pixel.intelligentsearch.core.data.WebSuggestion>? = null
        override suspend fun webSuggestions(query: String, engine: String) = emptyList<com.pixel.intelligentsearch.core.data.WebSuggestion>()
    }

    /** A device with one contact that, like the real provider, reads back only once READ_CONTACTS is granted. */
    private class OneContactSources(private val context: Context) : DeviceSearchSources by OneFileSources() {
        override suspend fun allContacts() =
            if (context.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) {
                listOf(ContactItem("Alex", "(415) 555-2671", "content://contacts/alex"))
            } else {
                emptyList()
            }
    }

    @Test
    fun filesAreIndexedOnTheFirstPassRightAfterBoot() {
        context.getSharedPreferences(SettingsManager.PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(SettingsManager.SEARCH_FILES.name, true).commit()
        // Shortly after boot the uptime clock is below the two-minute refresh interval, so "never indexed" (0)
        // used to read as "indexed moments ago" and the first pass skipped files.
        assertTrue(SystemClock.elapsedRealtime() < 2 * 60 * 1000L)

        val coordinator = coordinator()
        val manager = CorpusIndexManager(context, OneFileSources(), coordinator, scope)
        manager.initialize()
        runBlocking { withTimeout(10_000) { manager.isIndexReady.first { it } } }

        assertEquals(listOf("report.pdf"), coordinator.executeSearchSync("report").files.map { it.name })
    }

    @Test
    fun contactsAreReadOnceThePermissionIsGrantedRightAfterBoot() {
        context.getSharedPreferences(SettingsManager.PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(SettingsManager.SEARCH_CONTACTS.name, true).commit()
        // The first pass runs before READ_CONTACTS is granted, so it records no read (0). Shortly after boot the
        // uptime clock is below the one-minute refresh interval, so that 0 used to read as "read moments ago".
        assertTrue(SystemClock.elapsedRealtime() < 60 * 1000L)

        val coordinator = coordinator()
        val manager = CorpusIndexManager(context, OneContactSources(context), coordinator, scope)
        manager.initialize()
        runBlocking { withTimeout(10_000) { manager.isIndexReady.first { it } } }
        assertTrue(coordinator.executeSearchSync("Alex").contacts.isEmpty())

        shadowOf(context as Application).grantPermissions(Manifest.permission.READ_CONTACTS)
        manager.reindexContactsIfStale()

        runBlocking {
            withTimeout(5_000) { while (coordinator.executeSearchSync("Alex").contacts.isEmpty()) delay(10) }
        }
    }

    @Test
    fun perDomainReadinessFlipsAppsAndContactsWhileSlowFilesAreStillBlocked() {
        context.getSharedPreferences(SettingsManager.PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(SettingsManager.SEARCH_FILES.name, true)
            .putBoolean(SettingsManager.SEARCH_CONTACTS.name, true)
            .commit()
        shadowOf(context as Application).grantPermissions(Manifest.permission.READ_CONTACTS)

        val filesGate = CompletableDeferred<Unit>()
        val gatedSources = object : DeviceSearchSources by OneFileSources() {
            override suspend fun allApps(forceRefresh: Boolean) =
                listOf(AppItem("Camera", "com.example.camera"))

            override suspend fun allContacts() =
                listOf(ContactItem("Alex", "+1 415-555-2671", "content://contacts/alex"))

            override suspend fun recentFiles(limit: Int, includeHidden: Boolean): List<FileItem> {
                filesGate.await()
                return listOf(
                    FileItem("report.pdf", "/storage/emulated/0/Download/report.pdf", "application/pdf", "content://media/external/file/1")
                )
            }
        }

        val coordinator = coordinator()
        val manager = CorpusIndexManager(context, gatedSources, coordinator, scope)
        try {
            manager.initialize()
            runBlocking {
                withTimeout(5_000) {
                    manager.isAppsReady.first { it }
                    manager.isContactsReady.first { it }
                }
            }

            assertTrue(manager.isAppsReady.value)
            assertTrue(manager.isContactsReady.value)
            assertFalse(manager.isFilesReady.value)
            assertFalse(manager.isIndexReady.value)
            assertEquals(listOf("Camera"), coordinator.executeSearchSync("Camera").apps.map { it.name })
            assertEquals(listOf("Alex"), coordinator.executeSearchSync("Alex").contacts.map { it.name })

            filesGate.complete(Unit)
            runBlocking {
                withTimeout(5_000) {
                    manager.isFilesReady.first { it }
                    manager.isIndexReady.first { it }
                }
            }
            assertEquals(listOf("report.pdf"), coordinator.executeSearchSync("report").files.map { it.name })
        } finally {
            filesGate.complete(Unit)
        }
    }

    @Test
    fun contactsWatermarkSkipsRedundantReloadWhenUnchangedAndReloadsOnChange() {
        context.getSharedPreferences(SettingsManager.PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(SettingsManager.SEARCH_CONTACTS.name, true)
            .commit()
        shadowOf(context as Application).grantPermissions(Manifest.permission.READ_CONTACTS)

        WatermarkContactsProvider.timestamps = listOf(1000L, 2000L)
        Robolectric.setupContentProvider(WatermarkContactsProvider::class.java, "com.android.contacts")

        val allContactsReads = AtomicInteger(0)
        val countingSources = object : DeviceSearchSources by OneFileSources() {
            override suspend fun allContacts(): List<ContactItem> {
                allContactsReads.incrementAndGet()
                return listOf(ContactItem("Alex", "+1 415-555-2671", "content://contacts/alex"))
            }
        }

        val coordinator = coordinator()
        val manager = CorpusIndexManager(context, countingSources, coordinator, scope)
        manager.initialize()
        runBlocking { withTimeout(5_000) { manager.isContactsReady.first { it } } }
        assertEquals(1, allContactsReads.get())

        // Past the 60s refresh window with unchanged count + max timestamp: full reload must be skipped.
        ShadowSystemClock.advanceBy(Duration.ofSeconds(65))
        manager.reindexContactsIfStale()
        runBlocking { delay(150) }
        assertEquals(1, allContactsReads.get())

        // Timestamp bump invalidates watermark -> triggers full reload.
        WatermarkContactsProvider.timestamps = listOf(1000L, 3500L)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(65))
        manager.reindexContactsIfStale()
        runBlocking {
            withTimeout(5_000) { while (allContactsReads.get() < 2) delay(10) }
        }
        assertEquals(2, allContactsReads.get())

        // Row count change invalidates watermark -> triggers full reload.
        WatermarkContactsProvider.timestamps = listOf(1000L, 3500L, 3500L)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(65))
        manager.reindexContactsIfStale()
        runBlocking {
            withTimeout(5_000) { while (allContactsReads.get() < 3) delay(10) }
        }
        assertEquals(3, allContactsReads.get())
    }

    @Test
    fun profileAvailabilityBroadcastTriggersBackgroundAppReindexing() {
        val profiles = MultiProfileManager(context)
        val coordinator = UnifiedSearchCoordinator(
            context,
            SystemActionRouter(context, SystemToggleManager(context)),
            profiles,
            SettingsManager(context)
        )
        val currentApps = java.util.concurrent.atomic.AtomicReference(
            listOf(AppItem("Camera", "com.example.camera"))
        )
        val forceRefreshes = AtomicInteger(0)
        val sources = object : DeviceSearchSources by OneFileSources() {
            override suspend fun allApps(forceRefresh: Boolean): List<AppItem> {
                if (forceRefresh) forceRefreshes.incrementAndGet()
                return currentApps.get()
            }
        }

        val manager = CorpusIndexManager(context, sources, coordinator, scope, profiles)
        manager.initialize()
        runBlocking { withTimeout(5_000) { manager.isAppsReady.first { it } } }
        assertEquals(listOf("Camera"), coordinator.executeSearchSync("Camera").apps.map { it.name })
        assertTrue(coordinator.executeSearchSync("Vault").apps.isEmpty())

        currentApps.set(
            listOf(
                AppItem("Camera", "com.example.camera"),
                AppItem("Vault", "com.example.vault")
            )
        )
        context.sendBroadcast(Intent(Intent.ACTION_PROFILE_ACCESSIBLE))
        shadowOf(Looper.getMainLooper()).idle()

        runBlocking {
            withTimeout(5_000) {
                while (coordinator.executeSearchSync("Vault").apps.isEmpty()) delay(15)
            }
        }
        assertTrue(forceRefreshes.get() >= 1)
    }

    /** Minimal contacts provider exposing only row count + CONTACT_LAST_UPDATED_TIMESTAMP for watermark tests. */
    class WatermarkContactsProvider : ContentProvider() {
        companion object {
            @Volatile
            var timestamps: List<Long> = emptyList()
        }

        override fun onCreate() = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): Cursor {
            val cols = projection ?: arrayOf(ContactsContract.Contacts.CONTACT_LAST_UPDATED_TIMESTAMP)
            val cursor = MatrixCursor(cols)
            for (ts in timestamps) {
                cursor.addRow(cols.map { col ->
                    if (col == ContactsContract.Contacts.CONTACT_LAST_UPDATED_TIMESTAMP) ts else null
                })
            }
            return cursor
        }

        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
    }
}
