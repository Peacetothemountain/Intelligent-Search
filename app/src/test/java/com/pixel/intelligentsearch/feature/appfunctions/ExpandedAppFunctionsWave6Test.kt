package com.pixel.intelligentsearch.feature.appfunctions

import android.app.Application
import android.app.KeyguardManager
import android.content.Intent
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.core.data.AppItem
import com.pixel.intelligentsearch.core.data.FileItem
import com.pixel.intelligentsearch.core.data.IntelligentSearchSettings
import com.pixel.intelligentsearch.core.data.ProfileType
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.UserGrantedFiles
import com.pixel.intelligentsearch.core.search.AndroidSettingsCatalog
import com.pixel.intelligentsearch.core.search.AndroidSettingsSearch
import com.pixel.intelligentsearch.installActivityFor
import com.pixel.intelligentsearch.settingsPage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class ExpandedAppFunctionsWave6Test {

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        shadowOf(app.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(false)
        shadowOf(app.getSystemService(UserManager::class.java)).setUserUnlocked(true)
    }

    private fun installAllAndroidSettingsPages(): AndroidSettingsSearch {
        AndroidSettingsCatalog.pages.forEach { installActivityFor(Intent(it.action), settingsPage) }
        return AndroidSettingsSearch(app)
    }

    @Test
    fun searchFilesRequiresBothFileSearchAndExplicitAssistantOptIn() = runBlocking {
        assertFalse("Assistant file sharing must default to off", SettingsManager.APP_FUNCTIONS_SHARE_FILES.default)
        assertTrue(SettingsManager.APP_FUNCTIONS_SHARE_FILES in SettingsManager.ALL)

        val files = listOf(
            FileItem(
                name = "Invoice_2026.pdf",
                path = "Documents/Taxes/Invoice_2026.pdf",
                mimeType = "application/pdf",
                uri = "content://com.android.externalstorage.documents/tree/primary/document/1",
                lastModifiedMs = 2_000L
            ),
            FileItem(
                name = "Vacation.jpg",
                path = UserGrantedFiles.PICKED_MEDIA_LOCATION,
                mimeType = "image/jpeg",
                uri = "content://media/picker/0/10",
                lastModifiedMs = 3_000L
            ),
            FileItem(
                name = "monthly_invoice_summary.pdf",
                path = "Invoices/monthly_invoice_summary.pdf",
                mimeType = "application/pdf",
                uri = "content://com.android.externalstorage.documents/tree/primary/document/2",
                lastModifiedMs = 1_000L
            )
        )

        assertEquals(
            emptyList<FileSearchResult>(),
            fileSearchResults(app, searchFiles = false, shareFilesWithAssistants = true, query = "invoice", limit = 10) { files }
        )
        assertEquals(
            emptyList<FileSearchResult>(),
            fileSearchResults(app, searchFiles = true, shareFilesWithAssistants = false, query = "invoice", limit = 10) { files }
        )

        val matches = fileSearchResults(app, searchFiles = true, shareFilesWithAssistants = true, query = "invoice", limit = 10) { files }
        assertEquals(
            listOf(
                FileSearchResult(name = "Invoice_2026.pdf", mimeType = "application/pdf", folderName = "Taxes"),
                FileSearchResult(name = "monthly_invoice_summary.pdf", mimeType = "application/pdf", folderName = "Invoices")
            ),
            matches
        )

        val mediaMatches = fileSearchResults(app, searchFiles = true, shareFilesWithAssistants = true, query = "vacation", limit = 5) { files }
        assertEquals(
            listOf(
                FileSearchResult(
                    name = "Vacation.jpg",
                    mimeType = "image/jpeg",
                    folderName = UserGrantedFiles.PICKED_MEDIA_LOCATION
                )
            ),
            mediaMatches
        )
    }

    @Test
    fun searchFilesFailsClosedWhenKeyguardOrDirectBootLocked() = runBlocking {
        val files = listOf(
            FileItem("Budget.pdf", "Documents/Budget.pdf", "application/pdf", "content://files/1", 1_000L)
        )

        shadowOf(app.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(true)
        assertEquals(
            emptyList<FileSearchResult>(),
            fileSearchResults(app, searchFiles = true, shareFilesWithAssistants = true, query = "budget", limit = 5) { files }
        )

        shadowOf(app.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(false)
        shadowOf(app.getSystemService(UserManager::class.java)).setUserUnlocked(false)
        assertEquals(
            emptyList<FileSearchResult>(),
            fileSearchResults(app, searchFiles = true, shareFilesWithAssistants = true, query = "budget", limit = 5) { files }
        )

        shadowOf(app.getSystemService(UserManager::class.java)).setUserUnlocked(true)
        assertEquals(
            1,
            fileSearchResults(app, searchFiles = true, shareFilesWithAssistants = true, query = "budget", limit = 5) { files }.size
        )
    }

    @Test
    fun searchAndroidSettingsMatchesCatalogClampsLimitAndExcludesInternalRoutes() {
        val settingsSearch = installAllAndroidSettingsPages()

        val wifi = androidSettingsSearchResults(app, "wifi", limit = 5, settingsSearch = settingsSearch)
        assertEquals("Wi-Fi", wifi.firstOrNull()?.title)
        assertEquals("Network & Internet", wifi.firstOrNull()?.category)
        assertEquals(Settings.ACTION_WIFI_SETTINGS, wifi.firstOrNull()?.action)

        val battery = androidSettingsSearchResults(app, "battery", limit = 1, settingsSearch = settingsSearch)
        assertEquals(1, battery.size)
        assertEquals("Battery", battery.first().title)
        assertEquals("Battery", battery.first().category)
        assertEquals(Intent.ACTION_POWER_USAGE_SUMMARY, battery.first().action)

        val bluetooth = androidSettingsSearchResults(app, "bluetooth", limit = 5, settingsSearch = settingsSearch)
        assertEquals("Bluetooth", bluetooth.firstOrNull()?.title)
        assertEquals("Connected Devices", bluetooth.firstOrNull()?.category)
        assertEquals(Settings.ACTION_BLUETOOTH_SETTINGS, bluetooth.firstOrNull()?.action)

        // Internal Intelligent Search app settings routes (appRoute != null) must never be returned as Android settings.
        assertEquals(
            emptyList<AndroidSettingSearchResult>(),
            androidSettingsSearchResults(app, "manage hidden apps", limit = 5, settingsSearch = settingsSearch)
        )
    }

    @Test
    fun searchAndroidSettingsFailsClosedWhenKeyguardOrDirectBootLocked() {
        val settingsSearch = installAllAndroidSettingsPages()

        shadowOf(app.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(true)
        assertEquals(
            emptyList<AndroidSettingSearchResult>(),
            androidSettingsSearchResults(app, "wifi", limit = 5, settingsSearch = settingsSearch)
        )

        shadowOf(app.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(false)
        shadowOf(app.getSystemService(UserManager::class.java)).setUserUnlocked(false)
        assertEquals(
            emptyList<AndroidSettingSearchResult>(),
            androidSettingsSearchResults(app, "wifi", limit = 5, settingsSearch = settingsSearch)
        )
    }

    @Test
    fun openAppRejectsLockedDisabledHiddenNonPersonalInvalidAndUnlaunchableTargets() = runBlocking {
        val personalHandle = Process.myUserHandle()
        val foreignHandle = UserHandle.getUserHandleForUid(10 * 100_000)
        val apps = listOf(
            AppItem("Maps", "com.example.maps", userHandle = personalHandle, profileType = ProfileType.PERSONAL),
            AppItem("Secret Vault", "com.example.vault", userHandle = personalHandle, profileType = ProfileType.PERSONAL),
            AppItem("Work Mail", "com.example.workmail", userHandle = foreignHandle, profileType = ProfileType.WORK),
            AppItem("Private Notes", "com.example.privatenotes", userHandle = foreignHandle, profileType = ProfileType.PRIVATE, isPrivateProfile = true),
            AppItem("No Launcher", "com.example.nolauncher", userHandle = personalHandle, profileType = ProfileType.PERSONAL)
        )
        val settings = IntelligentSearchSettings(searchApps = true, hiddenApps = setOf("com.example.vault"))
        var launchCount = 0
        val launcher: (Intent) -> Unit = { launchCount++ }
        val intentProvider: (String) -> Intent? = { pkg ->
            if (pkg == "com.example.nolauncher") null else Intent(Intent.ACTION_MAIN).setPackage(pkg)
        }

        // Hidden app rejected without revealing its name.
        val hidden = openAppResult(app, settings, "com.example.vault", { apps }, intentProvider, launcher)
        assertFalse(hidden.opened)
        assertEquals("", hidden.appName)

        // Work and Private Space apps rejected.
        assertFalse(openAppResult(app, settings, "com.example.workmail", { apps }, intentProvider, launcher).opened)
        assertFalse(openAppResult(app, settings, "com.example.privatenotes", { apps }, intentProvider, launcher).opened)

        // Invalid package syntax rejected.
        assertFalse(openAppResult(app, settings, "../bad", { apps }, intentProvider, launcher).opened)
        assertFalse(openAppResult(app, settings, "", { apps }, intentProvider, launcher).opened)

        // Unlaunchable package (null getLaunchIntentForPackage) rejected.
        assertFalse(openAppResult(app, settings, "com.example.nolauncher", { apps }, intentProvider, launcher).opened)

        // Disabled app search switch and null settings rejected.
        assertFalse(
            openAppResult(app, IntelligentSearchSettings(searchApps = false), "com.example.maps", { apps }, intentProvider, launcher).opened
        )
        assertFalse(openAppResult(app, null, "com.example.maps", { apps }, intentProvider, launcher).opened)

        // Keyguard locked and Direct Boot locked fail closed.
        shadowOf(app.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(true)
        assertFalse(openAppResult(app, settings, "com.example.maps", { apps }, intentProvider, launcher).opened)
        shadowOf(app.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(false)
        shadowOf(app.getSystemService(UserManager::class.java)).setUserUnlocked(false)
        assertFalse(openAppResult(app, settings, "com.example.maps", { apps }, intentProvider, launcher).opened)

        assertEquals("No rejected openApp call may launch an activity", 0, launchCount)
    }

    @Test
    fun openAppLaunchesValidPersonalProfileAppWithNewTaskFlag() = runBlocking {
        val personalHandle = Process.myUserHandle()
        val apps = listOf(
            AppItem("Maps", "com.example.maps", userHandle = personalHandle, profileType = ProfileType.PERSONAL)
        )
        val settings = IntelligentSearchSettings(searchApps = true)
        var launchedIntent: Intent? = null

        val result = openAppResult(
            context = app,
            settings = settings,
            packageName = "com.example.maps",
            allApps = { apps },
            launchIntentForPackage = { pkg -> Intent(Intent.ACTION_MAIN).setPackage(pkg) },
            startLauncherActivity = { launchedIntent = it }
        )

        assertTrue(result.opened)
        assertEquals("Maps", result.appName)
        assertEquals("com.example.maps", result.packageName)
        assertEquals("Opened Maps.", result.message)
        val captured = requireNotNull(launchedIntent) { "Valid personal-profile app must launch an Intent" }
        assertEquals("com.example.maps", captured.`package`)
        assertTrue(
            "Launch intent must include FLAG_ACTIVITY_NEW_TASK",
            (captured.flags and Intent.FLAG_ACTIVITY_NEW_TASK) != 0
        )
    }
}
