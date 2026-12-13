package com.pixel.intelligentsearch.core.glance

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.os.DeadObjectException
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What At a Glance's media card shows for what the playing app reports. */
@RunWith(RobolectricTestRunner::class)
class GlanceMediaCardTest {

    private fun metadata(artist: String? = null, albumArtist: String? = null, subtitle: String? = null) =
        MediaMetadata.Builder().apply {
            artist?.let { putString(MediaMetadata.METADATA_KEY_ARTIST, it) }
            albumArtist?.let { putString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST, it) }
            subtitle?.let { putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, it) }
        }.build()

    @Test
    fun theArtistComesFirstThenTheAlbumsThenTheSubtitle() {
        assertEquals("M83", glanceArtistOf(metadata("M83", "Various", "Podcast")))
        assertEquals("Various", glanceArtistOf(metadata(null, "Various", "Podcast")))
        assertEquals("Podcast", glanceArtistOf(metadata(null, null, "Podcast")))
    }

    @Test
    fun noArtistIsBlankAndSpacesAreTrimmed() {
        assertEquals("", glanceArtistOf(metadata()))
        assertEquals("M83", glanceArtistOf(metadata("  M83 ")))
    }

    @Test
    fun largeArtworkShrinksToItsShortSideKeepingItsShape() {
        val scaled = scaledGlanceArtwork(Bitmap.createBitmap(800, 400, Bitmap.Config.ARGB_8888), 100)!!
        assertEquals(200, scaled.width)
        assertEquals(100, scaled.height)
    }

    @Test
    fun smallArtworkIsLeftAlone() {
        val small = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        assertSame(small, scaledGlanceArtwork(small, 100))
    }

    @Test
    fun hardwareArtworkIsCopiedToSoftwareBeforeScaling() {
        val original = Bitmap.createBitmap(800, 400, Bitmap.Config.ARGB_8888)
        var copyCount = 0
        var temporaryCopy: Bitmap? = null
        val scaled = scaledGlanceArtwork(
            bitmap = original,
            maxSide = 100,
            isHardware = { true },
            copySoftware = {
                copyCount++
                it.copy(Bitmap.Config.ARGB_8888, false).also { copied -> temporaryCopy = copied }
            }
        )
        assertNotNull(scaled)
        assertEquals(1, copyCount)
        assertEquals(200, scaled!!.width)
        assertEquals(100, scaled.height)
        assertEquals(Bitmap.Config.ARGB_8888, scaled.config)
        assertFalse(scaled.isRecycled)
        assertFalse("original bitmap must not be recycled", original.isRecycled)
        assertTrue("intermediate full-size copy should be recycled after scaling", temporaryCopy!!.isRecycled)
    }

    @Test
    fun hardwareArtworkFallsBackGracefullyWhenSoftwareCopyReturnsNull() {
        val large = Bitmap.createBitmap(800, 400, Bitmap.Config.ARGB_8888)
        assertNull(
            scaledGlanceArtwork(
                bitmap = large,
                maxSide = 100,
                isHardware = { true },
                copySoftware = { null }
            )
        )

        val small = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        assertSame(
            small,
            scaledGlanceArtwork(
                bitmap = small,
                maxSide = 100,
                isHardware = { true },
                copySoftware = { null }
            )
        )
    }

    @Test
    fun recycledArtworkReturnsNull() {
        val bitmap = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888)
        bitmap.recycle()
        assertNull(scaledGlanceArtwork(bitmap, 100))
    }

    @Test
    fun sessionControlsSwallowsDeadSessionAndSecurityExceptions() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val deadControls = AndroidGlanceSource.SessionControls(
            sessionKey = "token-1",
            doPlay = { throw DeadObjectException("remote media process died") },
            doPause = { throw SecurityException("permission revoked") },
            doNext = { throw RuntimeException("binder failed") },
            doPrevious = { throw DeadObjectException("remote media process died") },
            doSeekTo = { throw IllegalStateException("session destroyed") },
            doOpen = { throw SecurityException("activity unavailable") }
        )

        deadControls.play()
        deadControls.pause()
        deadControls.next()
        deadControls.previous()
        deadControls.seekTo(42_000L)
        deadControls.open(context)

        val sameSession = AndroidGlanceSource.SessionControls(
            sessionKey = "token-1",
            doPlay = {}, doPause = {}, doNext = {}, doPrevious = {}, doSeekTo = {}, doOpen = {}
        )
        val otherSession = AndroidGlanceSource.SessionControls(
            sessionKey = "token-2",
            doPlay = {}, doPause = {}, doNext = {}, doPrevious = {}, doSeekTo = {}, doOpen = {}
        )
        assertEquals(deadControls, sameSession)
        assertEquals(deadControls.hashCode(), sameSession.hashCode())
        assertNotEquals(deadControls, otherSession)
    }
}
