package com.pixel.intelligentsearch.core.search

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.core.data.ContactItem
import com.pixel.intelligentsearch.core.data.FileItem
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.put
import com.pixel.intelligentsearch.core.profile.MultiProfileManager
import com.pixel.intelligentsearch.core.system.SystemToggleManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SearchRecallAndMathGateTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()

    private fun coordinator(): UnifiedSearchCoordinator {
        val settings = SettingsManager(context)
        settings.prefs.edit().put(SettingsManager.SEARCH_CONTACTS, true).commit()
        return UnifiedSearchCoordinator(
            context,
            SystemActionRouter(context, SystemToggleManager(context)),
            MultiProfileManager(context),
            settings
        )
    }

    @Test
    fun multiTokenContactSearchFindsMatchBeyondFirstTenNamesakes() {
        val contacts = buildList {
            for (i in 1..30) {
                add(ContactItem("John Member$i", "+1 555 000 ${1000 + i}", "content://contacts/john_$i"))
            }
            for (i in 1..30) {
                add(ContactItem("Member$i Smith", "+1 555 100 ${1000 + i}", "content://contacts/smith_$i"))
            }
            add(ContactItem("John Smith", "+1 555 999 0000", "content://contacts/john_smith"))
        }
        val coordinator = coordinator().apply { replaceContacts(contacts) }

        val found = coordinator.executeSearchSync("john smith").contacts
        assertTrue("Expected John Smith to be recalled despite >30 Johns and >30 Smiths", found.any { it.name == "John Smith" })
        assertEquals("John Smith", found.first().name)
    }

    @Test
    fun multiTokenFileSearchFindsMatchBeyondFirstTenSharedTokens() {
        val files = buildList {
            for (i in 1..30) {
                add(
                    FileItem(
                        name = "report 2025 item$i.pdf",
                        path = "/storage/emulated/0/Documents/report 2025 item$i.pdf",
                        mimeType = "application/pdf",
                        uri = "content://files/$i",
                        lastModifiedMs = 1_700_000_000_000L + i * 1_000L
                    )
                )
            }
            add(
                FileItem(
                    name = "report 2025 budget.pdf",
                    path = "/storage/emulated/0/Documents/report 2025 budget.pdf",
                    mimeType = "application/pdf",
                    uri = "content://files/budget",
                    lastModifiedMs = 1_600_000_000_000L
                )
            )
        }
        val coordinator = coordinator().apply { replaceFiles(files) }

        val found = coordinator.executeSearchSync("2025 budget").files
        assertTrue("Expected older budget file to be recalled among >30 newer 2025 reports", found.any { it.name == "report 2025 budget.pdf" })
    }

    @Test
    fun folderTokensIndexAndScoreFilesIncludingFolderOnlyPath() {
        val safStyleFile = FileItem(
            name = "invoice.pdf",
            path = "Documents/Tax 2025",
            mimeType = "application/pdf",
            uri = "content://files/saf_invoice",
            lastModifiedMs = 1_700_000_000_000L
        )
        val mediaStoreFile = FileItem(
            name = "receipt.jpg",
            path = "/storage/emulated/0/Pictures/Receipts/receipt.jpg",
            mimeType = "image/jpeg",
            uri = "content://files/ms_receipt",
            lastModifiedMs = 1_700_000_000_000L
        )
        val coordinator = coordinator().apply { replaceFiles(listOf(safStyleFile, mediaStoreFile)) }

        assertTrue(coordinator.executeSearchSync("tax").files.any { it.uri == safStyleFile.uri })
        assertTrue(coordinator.executeSearchSync("tax invoice").files.any { it.uri == safStyleFile.uri })
        assertTrue(coordinator.executeSearchSync("receipts").files.any { it.uri == mediaStoreFile.uri })
        assertTrue(coordinator.executeSearchSync("receipts receipt").files.any { it.uri == mediaStoreFile.uri })
    }

    @Test
    fun contactEmailAndAlternateNumbersAreSearchableWithoutSmearingPrimaryDigits() {
        val jordan = ContactItem(
            name = "Jordan Lee",
            phoneNumber = "+1 415 555 1234",
            lookupUri = "content://contacts/jordan",
            email = "sales2025@acme.io",
            alternateNumbers = listOf("+1 212 555 9876")
        )
        val coordinator = coordinator().apply { replaceContacts(listOf(jordan)) }

        assertEquals(listOf(jordan), coordinator.executeSearchSync("acme").contacts)
        assertEquals(listOf(jordan), coordinator.executeSearchSync("sales2025@acme.io").contacts)
        assertEquals(listOf(jordan), coordinator.executeSearchSync("jordan acme").contacts)
        assertEquals(listOf(jordan), coordinator.executeSearchSync("2125559876").contacts)
        assertEquals(listOf(jordan), coordinator.executeSearchSync("jordan 212").contacts)
        assertEquals(listOf(jordan), coordinator.executeSearchSync("4155551234").contacts)
        // Digit boundaries between primary and alternate numbers must not smear together.
        assertTrue(coordinator.executeSearchSync("12341212").contacts.isEmpty())
    }

    @Test
    fun callIntentResolvesUniqueNamedContactAndRejectsAmbiguousNamesakes() {
        val contacts = buildList {
            for (i in 1..30) {
                add(ContactItem("Alex Person$i", "+1 555 200 ${1000 + i}", "content://contacts/alex_$i"))
            }
            add(ContactItem("Sarah Connor", "+1 415 555 0101", "content://contacts/sarah_c"))
            add(ContactItem("Sarah Lee", "+1 415 555 0102", "content://contacts/sarah_l"))
            add(ContactItem("Dad", "+1 415 555 0103", "content://contacts/dad"))
            add(ContactItem("Dad Work", "+1 415 555 0104", "content://contacts/dad_work"))
            add(ContactItem("José O'Connor", "+1 415 555 0105", "content://contacts/jose"))
        }
        val coordinator = coordinator().apply { replaceContacts(contacts) }

        val sarahC = coordinator.executeSearchSync("call sarah c").parsedIntent as? NaturalLanguageIntentParser.ParsedIntent.PhoneCall
        assertNotNull(sarahC)
        assertEquals("Sarah Connor", sarahC?.contactNameOrNumber)

        val ambiguousSarah = coordinator.executeSearchSync("call sarah").parsedIntent
        assertNull("Ambiguous 'call sarah' should not pick a contact", ambiguousSarah)

        val exactDad = coordinator.executeSearchSync("call dad").parsedIntent as? NaturalLanguageIntentParser.ParsedIntent.PhoneCall
        assertNotNull(exactDad)
        assertEquals("Dad", exactDad?.contactNameOrNumber)

        val accented = coordinator.executeSearchSync("call jose").parsedIntent as? NaturalLanguageIntentParser.ParsedIntent.PhoneCall
        assertNotNull(accented)
        assertEquals("José O'Connor", accented?.contactNameOrNumber)
    }

    @Test
    fun mathFastGateRejectsOrdinaryEnglishButPreservesDigitFreeConversions() {
        val nonMathPhrases = listOf(
            "how to cook pasta",
            "steps to reset router",
            "places to visit in paris",
            "sign in to account",
            "walk into the park",
            "go to settings"
        )
        for (phrase in nonMathPhrases) {
            assertFalse("Expected fast-reject for '$phrase'", MathematicalExpressionEngine.mayBeMathOrConversion(phrase))
            assertNull("Expected null math evaluation for '$phrase'", MathematicalExpressionEngine.evaluate(phrase))
        }

        val validDigitFreeConversions = listOf(
            "usd to eur",
            "ff in decimal",
            "five miles to km",
            "cup to tbsp",
            "teaspoons to ml"
        )
        for (expr in validDigitFreeConversions) {
            assertTrue("Expected fast-gate to accept '$expr'", MathematicalExpressionEngine.mayBeMathOrConversion(expr))
            assertNotNull("Expected evaluation result for '$expr'", MathematicalExpressionEngine.evaluate(expr))
        }
    }
}
