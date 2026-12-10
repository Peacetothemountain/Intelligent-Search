package com.pixel.intelligentsearch.feature.search.today.cards.site

import android.app.Application
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * Verifies [AndroidSiteCards.clearBitmaps] drops decoded website card bitmaps from memory and [AndroidSiteCards.sites],
 * while [AndroidSiteCards.refresh] reloads cached WebP bitmaps from disk on demand without network access.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AndroidSiteCardsBitmapCacheTest {

    private lateinit var tempRoot: File

    @Before
    fun setUp() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        tempRoot = File(app.cacheDir, "site-cards-test-${System.nanoTime()}").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        tempRoot.deleteRecursively()
    }

    private fun imageHashName(url: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(url.toByteArray(Charsets.UTF_8))
        return digest.take(16).joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') } + ".webp"
    }

    private fun writeCachedSite(url: String, title: String, readAt: Long): File {
        val dir = File(tempRoot, "discover_sites").apply { mkdirs() }
        val fileName = imageHashName(url)
        val bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }
        val encoded = requireNotNull(encodeSiteImage(bitmap))
        bitmap.recycle()
        val imageFile = File(dir, fileName)
        imageFile.writeBytes(encoded)

        val indexArray = JSONArray().put(
            JSONObject().apply {
                put("url", url)
                put("domain", "example.com")
                put("title", title)
                put("description", "Saved summary")
                put("image", fileName)
                put("accent", 0xFF0B57D0.toInt())
                put("readAt", readAt)
                put("failed", false)
            }
        )
        File(dir, "index.json").writeText(indexArray.toString())
        return imageFile
    }

    @Test
    fun clearBitmapsDropsImagesFromStateAndRefreshReloadsFromDisk() = runBlocking {
        val url = "https://example.com/"
        val readAt = 1_700_000_000_000L
        writeCachedSite(url, "Example", readAt)

        val app = ApplicationProvider.getApplicationContext<Application>()
        val isolatedContext = object : ContextWrapper(app) {
            override fun getNoBackupFilesDir(): File = tempRoot
        }
        val cards = AndroidSiteCards.createForTest(isolatedContext, now = { readAt + 1_000L })

        val loaded = withTimeout(5_000L) { cards.sites.first { it.containsKey(url) } }
        assertNotNull("initial cache load should decode saved site image", loaded[url]?.image)
        assertEquals("Example", loaded[url]?.title)

        cards.clearBitmaps()
        val cleared = cards.sites.value[url]
        assertNotNull("clearing bitmaps must keep site metadata", cleared)
        assertNull("clearing bitmaps must drop ImageBitmap from StateFlow", cleared?.image)
        assertEquals("Example", cleared?.title)

        cards.refresh(listOf(url))
        val reloaded = withTimeout(5_000L) { cards.sites.first { it[url]?.image != null } }
        assertNotNull("refresh must reload disk-cached bitmap on demand", reloaded[url]?.image)
    }

    @Test
    fun clearSiteCardBitmapsIsSafeWhenCalledDirectly() {
        clearSiteCardBitmaps()
    }

    @Test
    fun decodeSiteImageFromFileDecodesSavedWebp() {
        val file = writeCachedSite("https://example.org/", "Org", 1_700_000_000_000L)
        val decoded = decodeSiteImage(file)
        assertNotNull(decoded)
        assertEquals(64, decoded?.width)
        assertEquals(64, decoded?.height)
        decoded?.recycle()
    }
}
