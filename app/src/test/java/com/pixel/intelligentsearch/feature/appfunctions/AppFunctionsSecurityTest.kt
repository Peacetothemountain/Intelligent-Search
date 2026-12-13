package com.pixel.intelligentsearch.feature.appfunctions

import android.Manifest
import android.app.Application
import android.app.KeyguardManager
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.core.data.AppItem
import com.pixel.intelligentsearch.core.data.ContactDefaultsTest
import com.pixel.intelligentsearch.core.data.ContactEmailsTest.FakeContacts
import com.pixel.intelligentsearch.core.data.IntelligentSearchSettings
import com.pixel.intelligentsearch.core.data.ProfileType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

@RunWith(RobolectricTestRunner::class)
class AppFunctionsSecurityTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        shadowOf(app).grantPermissions(Manifest.permission.READ_CONTACTS)
        shadowOf(app.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(false)
        shadowOf(app.getSystemService(UserManager::class.java)).setUserUnlocked(true)
    }

    @Test
    fun keyguardLockedFailsClosedForAppAndContactSearch() = runBlocking {
        Robolectric.setupContentProvider(FakeContacts::class.java, "com.android.contacts")
        val apps = listOf(AppItem("Maps", "com.example.maps"))
        val settings = IntelligentSearchSettings(searchApps = true)

        shadowOf(app.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(true)

        assertFalse(isDeviceUnlockedForAssistant(app))
        assertEquals(emptyList<AppSearchResult>(), appSearchResults(app, settings, "map", 5) { apps })
        assertEquals(emptyList<ContactSearchResult>(), contactSearchResults(app, "a", 10))

        shadowOf(app.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(false)

        assertTrue(isDeviceUnlockedForAssistant(app))
        assertEquals(listOf(AppSearchResult("Maps", "com.example.maps")), appSearchResults(app, settings, "map", 5) { apps })
        assertEquals(2, contactSearchResults(app, "a", 10).size)
    }

    @Test
    fun directBootLockedUserFailsClosed() = runBlocking {
        Robolectric.setupContentProvider(FakeContacts::class.java, "com.android.contacts")
        val apps = listOf(AppItem("Maps", "com.example.maps"))
        val settings = IntelligentSearchSettings(searchApps = true)

        shadowOf(app.getSystemService(UserManager::class.java)).setUserUnlocked(false)

        assertFalse(isDeviceUnlockedForAssistant(app))
        assertEquals(emptyList<AppSearchResult>(), appSearchResults(app, settings, "map", 5) { apps })
        assertEquals(emptyList<ContactSearchResult>(), contactSearchResults(app, "a", 10))
    }

    @Test
    fun workClonePrivateAndForeignProfileAppsAreExcluded() = runBlocking {
        val personalHandle = Process.myUserHandle()
        val foreignHandle = UserHandle.getUserHandleForUid(10 * 100_000)
        assertFalse(personalHandle == foreignHandle)

        val apps = listOf(
            AppItem("Mail Personal Null", "com.example.mail.null", userHandle = null, profileType = ProfileType.PERSONAL),
            AppItem("Mail Personal Self", "com.example.mail.self", userHandle = personalHandle, profileType = ProfileType.PERSONAL),
            AppItem("Mail Work", "com.example.mail.work", userHandle = foreignHandle, profileType = ProfileType.WORK),
            AppItem("Mail Clone", "com.example.mail.clone", userHandle = foreignHandle, profileType = ProfileType.CLONE),
            AppItem("Mail Private", "com.example.mail.private", userHandle = foreignHandle, profileType = ProfileType.PRIVATE, isPrivateProfile = true),
            AppItem("Mail Foreign Personal", "com.example.mail.foreign", userHandle = foreignHandle, profileType = ProfileType.PERSONAL)
        )

        val results = appSearchResults(IntelligentSearchSettings(searchApps = true), "mail", 20) { apps }
        assertEquals(
            listOf(
                AppSearchResult("Mail Personal Null", "com.example.mail.null"),
                AppSearchResult("Mail Personal Self", "com.example.mail.self")
            ),
            results
        )
    }

    @Test
    fun contactSearchResultsPreferSuperPrimaryThenPrimaryPhoneNumber() = runBlocking {
        ContactDefaultsTest.SqlContacts.open()
        try {
            Robolectric.setupContentProvider(ContactDefaultsTest.SqlContacts::class.java, "com.android.contacts")
            val results = contactSearchResults(app, "Example", 10)
            assertEquals(
                listOf(
                    ContactSearchResult("Kim Example", "+1 202-555-0172"),
                    ContactSearchResult("Lee Example", "+1 202-555-0180"),
                    ContactSearchResult("Robin Example", "+1 202-555-0100"),
                    ContactSearchResult("Sam Example", "+1 202-555-0161")
                ),
                results
            )
        } finally {
            ContactDefaultsTest.SqlContacts.close()
        }
    }

    @Test
    fun manifestDeclaresUserControlPropertyDirectlyUnderApplicationNotService() {
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        val doc = factory.newDocumentBuilder().parse(File("src/main/AndroidManifest.xml"))
        val androidNs = "http://schemas.android.com/apk/res/android"
        val propName = "android.app.appfunctions.PROPERTY_SUPPORTS_APP_FUNCTION_USER_CONTROL"

        val application = doc.getElementsByTagName("application").item(0) as Element
        val directApplicationProps = (0 until application.childNodes.length)
            .map { application.childNodes.item(it) }
            .filterIsInstance<Element>()
            .filter { it.tagName == "property" && it.getAttributeNS(androidNs, "name") == propName }
        assertEquals(1, directApplicationProps.size)
        assertEquals("true", directApplicationProps.single().getAttributeNS(androidNs, "value"))

        val services = doc.getElementsByTagName("service")
        for (i in 0 until services.length) {
            val service = services.item(i) as Element
            val serviceProps = service.getElementsByTagName("property")
            for (j in 0 until serviceProps.length) {
                val prop = serviceProps.item(j) as Element
                assertFalse(
                    "PROPERTY_SUPPORTS_APP_FUNCTION_USER_CONTROL must be directly under <application>, not <service>",
                    prop.getAttributeNS(androidNs, "name") == propName
                )
            }
        }
    }
}
