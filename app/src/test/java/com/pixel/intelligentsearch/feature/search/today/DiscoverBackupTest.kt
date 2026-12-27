package com.pixel.intelligentsearch.feature.search.today

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.put
import com.pixel.intelligentsearch.feature.search.today.cards.CardForm
import com.pixel.intelligentsearch.feature.search.today.cards.CardFrame
import com.pixel.intelligentsearch.feature.search.today.cards.CardKind
import com.pixel.intelligentsearch.feature.search.today.cards.CardSpec
import com.pixel.intelligentsearch.feature.search.today.cards.DiscoverLayout
import com.pixel.intelligentsearch.feature.search.today.cards.grid.cardLayoutStore
import com.pixel.intelligentsearch.feature.search.today.cards.grid.encodeLayout
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Discover backup restore must never silently inject external website-card ([CardKind.SITE]) URLs that would trigger
 * background HTTPS beacon requests, while still preserving site cards the user already added on this phone when Web is
 * enabled and Tor is not active.
 */
@RunWith(RobolectricTestRunner::class)
class DiscoverBackupTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() = runBlocking {
        SettingsManager.storedPrefs(context).edit()
            .clear()
            .put(SettingsManager.SEARCH_WEB, true)
            .put(SettingsManager.SEARCH_ENGINE, "Google")
            .commit()
        val store = cardLayoutStore(context)
        withTimeout(5_000) { store.isLoaded.first { it } }
        store.update(DiscoverLayout.DEFAULT)
    }

    private fun backupJsonFor(layout: DiscoverLayout): String =
        JSONObject().put("layout", encodeLayout(layout)).toString()

    @Test
    fun restoreStripsUnconsentedSiteUrlsWhilePreservingBuiltInLayout() {
        val store = cardLayoutStore(context)
        val attackerSite = CardSpec(
            id = "attacker-beacon",
            kind = CardKind.SITE,
            url = "https://tracker.example/beacon?id=123"
        )
        val backupLayout = DiscoverLayout(
            cards = DiscoverLayout.DEFAULT.cards.filter { it.kind != CardKind.YEAR } + attackerSite,
            hidden = setOf(CardKind.YEAR)
        )

        val restoredParts = DiscoverBackup(context).restore(backupJsonFor(backupLayout))

        assertEquals(1, restoredParts)
        val after = store.layout.value
        assertTrue("built-in hidden state still restores", CardKind.YEAR in after.hidden)
        assertTrue(
            "unconsented external website card must be stripped",
            after.cards.none { it.kind == CardKind.SITE }
        )
    }

    @Test
    fun restorePreservesAlreadyLocalSiteCardsWhileBlockingNewExternalUrls() {
        val store = cardLayoutStore(context)
        val localSite = CardSpec(
            id = "local-site",
            kind = CardKind.SITE,
            frame = CardFrame(x = 0f, width = 1f),
            form = CardForm.CARD,
            url = "https://news.example/"
        )
        store.update(DiscoverLayout(DiscoverLayout.DEFAULT.cards + localSite))

        val movedLocalSite = localSite.copy(
            id = "backup-local-site",
            frame = CardFrame(x = 0.5f, width = 0.5f),
            form = CardForm.SHAPE,
            url = "https://NEWS.EXAMPLE"
        )
        val unconsentedSite = CardSpec(
            id = "unconsented-site",
            kind = CardKind.SITE,
            url = "https://evil-beacon.example/ping"
        )
        val backupLayout = DiscoverLayout(DiscoverLayout.DEFAULT.cards + movedLocalSite + unconsentedSite)

        assertEquals(1, DiscoverBackup(context).restore(backupJsonFor(backupLayout)))

        val siteCards = store.layout.value.cards.filter { it.kind == CardKind.SITE }
        assertEquals(listOf("https://news.example/"), siteCards.map { it.url })
        assertEquals(CardForm.SHAPE, siteCards.single().form)
        assertEquals(0.5f, siteCards.single().frame.width, 0.001f)
    }

    @Test
    fun restoreKeepsOnlyThisPhonesSiteCardsWhenTorIsSelected() {
        val store = cardLayoutStore(context)
        val localSite = CardSpec(
            id = "local-site",
            kind = CardKind.SITE,
            url = "https://news.example/"
        )
        store.update(DiscoverLayout(DiscoverLayout.DEFAULT.cards + localSite))

        SettingsManager.storedPrefs(context).edit()
            .put(SettingsManager.SEARCH_ENGINE, "Tor Project")
            .commit()

        val backupLayout = DiscoverLayout(
            DiscoverLayout.DEFAULT.cards +
                localSite +
                CardSpec(id = "other-site", kind = CardKind.SITE, url = "https://other.example/")
        )

        assertEquals(1, DiscoverBackup(context).restore(backupJsonFor(backupLayout)))
        assertEquals(
            "only the website card already on this phone survives restore under Tor",
            listOf("https://news.example/"),
            store.layout.value.cards.filter { it.kind == CardKind.SITE }.map { it.url }
        )
    }

    @Test
    fun restoreKeepsOnlyThisPhonesSiteCardsWhenSearchWebIsOff() {
        val store = cardLayoutStore(context)
        val localSite = CardSpec(
            id = "local-site",
            kind = CardKind.SITE,
            url = "https://news.example/"
        )
        store.update(DiscoverLayout(DiscoverLayout.DEFAULT.cards + localSite))

        SettingsManager.storedPrefs(context).edit()
            .put(SettingsManager.SEARCH_WEB, false)
            .commit()

        val backupLayout = DiscoverLayout(
            DiscoverLayout.DEFAULT.cards +
                localSite +
                CardSpec(id = "other-site", kind = CardKind.SITE, url = "https://other.example/")
        )

        assertEquals(1, DiscoverBackup(context).restore(backupJsonFor(backupLayout)))
        assertEquals(
            "only the website card already on this phone survives restore when SEARCH_WEB is off",
            listOf("https://news.example/"),
            store.layout.value.cards.filter { it.kind == CardKind.SITE }.map { it.url }
        )
    }
}
