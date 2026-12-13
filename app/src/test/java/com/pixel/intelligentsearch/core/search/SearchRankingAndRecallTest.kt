package com.pixel.intelligentsearch.core.search

import android.content.Context
import android.graphics.drawable.ColorDrawable
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.core.data.AppItem
import com.pixel.intelligentsearch.core.data.ContactItem
import com.pixel.intelligentsearch.core.data.FileItem
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.profile.MultiProfileManager
import com.pixel.intelligentsearch.core.system.SystemToggleManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
class SearchRankingAndRecallTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()

    private fun coordinator() = UnifiedSearchCoordinator(
        context,
        SystemActionRouter(context, SystemToggleManager(context)),
        MultiProfileManager(context),
        SettingsManager(context)
    )

    private fun app(name: String, pkg: String) =
        AppItem(name = name, packageName = pkg, icon = ColorDrawable(), activityName = "$pkg.Main")

    @Test
    fun secondaryContactMatchesNeverEvictPrimaryDisplayName() {
        val surnames = (1..20).map { i ->
            ContactItem(
                name = "Person$i Chen",
                phoneNumber = "+1 555 000 ${1000 + i}",
                lookupUri = "content://contacts/chen_$i",
                starred = i <= 10
            )
        }
        val emails = (1..15).map { i ->
            ContactItem(
                name = "User$i Lee",
                phoneNumber = "+1 555 100 ${1000 + i}",
                lookupUri = "content://contacts/email_$i",
                email = "ch$i@acme.io",
                nickname = "Chief$i",
                organization = "Chase Labs",
                starred = i <= 10
            )
        }
        val chris = ContactItem(
            name = "Chris",
            phoneNumber = "+1 555 999 0000",
            lookupUri = "content://contacts/chris",
            starred = false
        )
        val coordinator = coordinator().apply { replaceContacts(surnames + emails + chris) }

        val fullResults = coordinator.executeSearchSync("ch").contacts
        assertTrue("Expected Chris not to be evicted by 35 secondary 'ch' contacts", fullResults.any { it.name == "Chris" })
        assertEquals("Chris", fullResults.first().name)
        assertEquals("Chris", coordinator.searchContacts("ch").first().name)
        assertTrue(
            "Expected nickname and organization metadata to remain searchable",
            coordinator.executeSearchSync("chief1").contacts.any { it.name == "User1 Lee" }
        )
        assertTrue(
            "Expected organization token to remain searchable",
            coordinator.executeSearchSync("chase").contacts.any { it.name == "User1 Lee" }
        )

        // Even 35 starred prefix matches must not evict an unstarred exact primary display-name match.
        val starredPrefixContacts = (1..35).map { i ->
            ContactItem(
                name = "Chris Member$i",
                phoneNumber = "+1 555 200 ${1000 + i}",
                lookupUri = "content://contacts/chris_m_$i",
                starred = true
            )
        }
        coordinator.replaceContacts(starredPrefixContacts + chris)
        val exactResults = coordinator.executeSearchSync("chris").contacts
        assertTrue("Expected exact match Chris among >32 starred Chris prefixes", exactResults.any { it.name == "Chris" })
        assertEquals("Chris", exactResults.first().name)
    }

    @Test
    fun documentsFolderEntriesNeverEvictPrimaryFilenameMatch() {
        val now = System.currentTimeMillis()
        val documentsFolderFiles = (1..35).map { i ->
            FileItem(
                name = "budget_$i.pdf",
                path = "/storage/emulated/0/Documents/budget_$i.pdf",
                mimeType = "application/pdf",
                uri = "content://files/docs_budget_$i",
                lastModifiedMs = now - i * 1_000L
            )
        }
        val doctorNotes = FileItem(
            name = "Doctor_Notes.pdf",
            path = "/storage/emulated/0/Downloads/Doctor_Notes.pdf",
            mimeType = "application/pdf",
            uri = "content://files/doctor_notes",
            lastModifiedMs = now - 30L * 24 * 60 * 60 * 1000
        )
        val coordinator = coordinator().apply { replaceFiles(documentsFolderFiles + doctorNotes) }

        val found = coordinator.executeSearchSync("doc").files
        assertTrue("Expected Doctor_Notes.pdf not to be evicted by 35 Documents/ files", found.any { it.name == "Doctor_Notes.pdf" })
        assertEquals("Doctor_Notes.pdf", found.first().name)
    }

    @Test
    fun boundedFuzzyRecallMatchesOneEditTyposOnContactsAndFiles() {
        val david = ContactItem("David Park", "+1 555 010 1003", "content://contacts/david_park")
        val doctorNotes = FileItem(
            name = "Doctor_Notes.pdf",
            path = "/storage/emulated/0/Downloads/Doctor_Notes.pdf",
            mimeType = "application/pdf",
            uri = "content://files/doc_notes",
            lastModifiedMs = 1_700_000_000_000L
        )
        val taxInvoice = FileItem(
            name = "Tax_Invoice.pdf",
            path = "/storage/emulated/0/Downloads/Tax_Invoice.pdf",
            mimeType = "application/pdf",
            uri = "content://files/tax_invoice",
            lastModifiedMs = 1_700_000_000_000L
        )
        val numericFile = FileItem(
            name = "2048.pdf",
            path = "/storage/emulated/0/Downloads/2048.pdf",
            mimeType = "application/pdf",
            uri = "content://files/2048",
            lastModifiedMs = 1_700_000_000_000L
        )
        val coordinator = coordinator().apply {
            replaceContacts(listOf(david))
            replaceFiles(listOf(doctorNotes, taxInvoice, numericFile))
        }

        // 1-edit typos whose Double Metaphone differs from the target prove bounded fuzzy recall works.
        assertEquals(listOf(david), coordinator.executeSearchSync("davik").contacts)
        assertEquals(listOf(david), coordinator.executeSearchSync("parl").contacts)
        assertEquals(listOf(david), coordinator.searchContacts("davik"))
        assertTrue("2-edit typo should not pass maxDistance=1 contact fuzzy bound", coordinator.executeSearchSync("dxvik").contacts.isEmpty())

        assertEquals(listOf(doctorNotes), coordinator.executeSearchSync("docotr").files)
        assertEquals(listOf(taxInvoice), coordinator.executeSearchSync("invocie").files)
        assertTrue("Pure digit queries must not fuzzy-match numeric filenames", coordinator.executeSearchSync("210").files.isEmpty())
        assertTrue("2+ edit typo should not pass maxDistance=1 file fuzzy bound", coordinator.executeSearchSync("inxxcie").files.isEmpty())
    }

    @Test
    fun multiWordPhoneticRecallMatchesTransposedAndPartialNames() {
        val johnSmith = ContactItem("John Smith", "+1 555 999 0000", "content://contacts/john_smith")
        val distractors = (1..25).map { i ->
            ContactItem("John Doe$i", "+1 555 200 ${1000 + i}", "content://contacts/john_doe_$i")
        }
        val raymond = ContactItem("Serena Raymond", "+1 555 300 0001", "content://contacts/raymond")
        val coordinator = coordinator().apply { replaceContacts(distractors + johnSmith + raymond) }

        assertEquals(listOf(johnSmith), coordinator.executeSearchSync("smyth jon").contacts)
        assertEquals(listOf(johnSmith), coordinator.searchContacts("smyth jon"))
        assertEquals(listOf(johnSmith), coordinator.executeSearchSync("jon smyth").contacts)
        assertEquals(listOf(johnSmith), coordinator.executeSearchSync("jon sm").contacts)
        assertEquals(listOf(johnSmith), coordinator.executeSearchSync("sm jon").contacts)
        assertTrue(
            "Unrelated multi-word phrase must not match a single sounding word",
            coordinator.executeSearchSync("remind me").contacts.isEmpty()
        )
    }

    @Test
    fun noisyAppPhoneticCollisionsDoNotDisableAppFuzzySearch() {
        val fColliders = listOf(
            "Fabit", "Febit", "Fibit", "Fobit", "Fubit",
            "Fapit", "Fepit", "Fipit", "Fopit", "Fupit"
        ).mapIndexed { idx, name -> app(name, "com.example.f$idx") }
        val viber = app("Viber", "com.viber.voip")

        val pColliders = (1..10).map { i -> app("Part$i", "com.example.p$i") }
        val brave = app("Brave", "com.brave.browser")

        val coordinator = coordinator().apply {
            bulkIndexApps(fColliders + viber + pColliders + brave)
        }

        // "vibet" (metaphone FPT, first sound 'v') collides phonetically with all 10 F*it apps (FPT, 'f');
        // sound-mask gating must drop those collisions so fuzzy search still finds "Viber" (1 edit away).
        val viberResults = coordinator.executeSearchSync("vibet").apps
        assertEquals(listOf(viber), viberResults)

        // "brate" (metaphone PRT, first sound 'b') collides phonetically with all 10 Part* apps (PRT, 'p');
        // sound-mask gating must drop those collisions so fuzzy search still finds "Brave" (1 edit away).
        val braveResults = coordinator.executeSearchSync("brate").apps
        assertEquals(listOf(brave), braveResults)
    }

    @Test
    fun turkishLocaleSafeLowercasingAndDiacriticAcronyms() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag("tr-TR"))
        try {
            val instagram = app("Instagram", "com.instagram.android")
            val eclair = app("Éclair Studio", "com.example.eclair")
            val istanbul = app("İstanbul Studio", "com.example.istanbul")
            val isikApp = app("Işık Maps", "com.example.isik")
            val isikContact = ContactItem("Işık Yılmaz", "+90 555 123 4567", "content://contacts/isik")
            val istanbulGuide = FileItem(
                name = "İstanbul_Guide.pdf",
                path = "/storage/emulated/0/Downloads/İstanbul_Guide.pdf",
                mimeType = "application/pdf",
                uri = "content://files/istanbul_guide",
                lastModifiedMs = 1_700_000_000_000L
            )

            val coordinator = coordinator().apply {
                bulkIndexApps(listOf(instagram, eclair, istanbul, isikApp))
                replaceContacts(listOf(isikContact))
                replaceFiles(listOf(istanbulGuide))
            }

            assertEquals("Instagram", coordinator.executeSearchSync("INSTAGRAM").apps.first().name)
            assertEquals("Instagram", coordinator.executeSearchSync("Instagram").apps.first().name)

            assertEquals("Éclair Studio", coordinator.executeSearchSync("es").apps.first().name)
            assertEquals("Éclair Studio", coordinator.executeTier0Search("es").apps.first().name)
            assertEquals("Éclair Studio", coordinator.executeSearchSync("ec").apps.first().name)
            assertEquals("Éclair Studio", coordinator.executeSearchSync("eclair").apps.first().name)

            val acronymScore = SearchScoringEngine.evaluateScore(
                query = "es",
                targetTitle = "Éclair Studio",
                metadata = SearchScoringEngine.ScoringMetadata(domain = SearchScoringEngine.EntityDomain.APPLICATION)
            )
            assertTrue("Expected acronym score >= 400 for 'es' -> 'Éclair Studio', got ${acronymScore.matchScore}", acronymScore.matchScore >= 400f)

            val isApps = coordinator.executeSearchSync("is").apps.map { it.name }
            assertTrue("Expected İstanbul Studio for 'is'", "İstanbul Studio" in isApps)
            assertTrue("Expected Işık Maps for 'is'", "Işık Maps" in isApps)

            val upperIsApps = coordinator.executeSearchSync("IS").apps.map { it.name }
            assertTrue("Expected İstanbul Studio for 'IS' under tr-TR", "İstanbul Studio" in upperIsApps)
            assertTrue("Expected Işık Maps for 'IS' under tr-TR", "Işık Maps" in upperIsApps)

            assertTrue(
                "Expected İstanbul Studio for 'İS' under tr-TR",
                coordinator.executeSearchSync("İS").apps.any { it.name == "İstanbul Studio" }
            )
            assertEquals("İstanbul Studio", coordinator.executeSearchSync("istanbul").apps.first().name)
            assertEquals("İstanbul Studio", coordinator.executeSearchSync("ıstanbul").apps.first().name)
            assertEquals("İstanbul_Guide.pdf", coordinator.executeSearchSync("istanbul").files.first().name)

            assertEquals(listOf(isikContact), coordinator.executeSearchSync("isik").contacts)
            assertEquals(listOf(isikContact), coordinator.executeSearchSync("ışık").contacts)
            assertEquals(listOf(isikContact), coordinator.executeSearchSync("yilmaz").contacts)
        } finally {
            Locale.setDefault(previousLocale)
        }
    }
}
