package com.pixel.intelligentsearch.core.glance

import android.Manifest
import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.CalendarContract
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.ContextCompat
import androidx.core.graphics.get
import androidx.core.graphics.scale
import com.pixel.intelligentsearch.core.data.CalendarEvent
import com.pixel.intelligentsearch.core.data.SystemDataProvider
import com.pixel.intelligentsearch.core.system.MediaSessionAccess
import com.pixel.intelligentsearch.core.system.openPendingOrApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart

/** Where At a Glance reads from; the screen collects it only while the search is on screen. Tests hand in fixed data. */
fun interface GlanceSource {
    fun snapshots(toggles: GlanceToggles, hiddenApps: Set<String>): Flow<GlanceSnapshot>
}

/**
 * At a Glance from the phone: the next alarm (AlarmManager), media sessions (MediaSessionManager, which Android opens
 * only to an app with notification access), the next day's calendar events and contacts' birthdays (each with its
 * permission), and the timers in the [index]. Only what [GlanceToggles] allows is read, every receiver and listener
 * is removed when collection stops, and nothing touches the network or the disk beyond the calendar and contacts
 * providers.
 */
class AndroidGlanceSource(private val context: Context, private val index: NotificationIndex) : GlanceSource {

    /** Today's birthdays from the last look, shown at once while the contacts are read again. */
    private val birthdayCache = Birthdays.DayCache()
    @Volatile
    private var lastContactsGranted = false
    private val appLabels = java.util.concurrent.ConcurrentHashMap<String, String>()

    override fun snapshots(toggles: GlanceToggles, hiddenApps: Set<String>): Flow<GlanceSnapshot> {
        if (!toggles.anyOn) return flowOf(GlanceSnapshot.EMPTY)
        val birthdays = if (toggles.birthdaysOn) {
            val granted = context.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
            if (granted != lastContactsGranted) {
                lastContactsGranted = granted
                birthdayCache.invalidate()
            }
            Birthdays.upcoming({ Birthdays.load(context) }, birthdayCache).flowOn(Dispatchers.IO)
        } else flowOf(emptyList())
        val timers = if (toggles.timersOn) timerFlow(hiddenApps) else flowOf(emptyList())
        val alarm = if (toggles.alarmOn) alarmFlow() else flowOf(null)
        val media = if (toggles.mediaOn) mediaFlow(hiddenApps) else flowOf(null)
        val events = if (toggles.calendarOn) eventFlow() else flowOf(emptyList())
        return combine(alarm, media, events, birthdays, timers) { a, m, e, days, t ->
            GlanceSnapshot(alarm = a, timers = t, media = m, events = e, birthdays = days)
        }
    }

    /**
     * Events to the end of tomorrow, read as the search comes into view and again whenever the calendar changes while it is
     * on screen (an event synced or edited), so the card never shows one the user has just moved.
     */
    private fun eventFlow(): Flow<List<CalendarEvent>> = callbackFlow {
        val changes = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                trySend(Unit)
            }
        }
        // Android refuses to watch a provider the phone doesn't have (no calendar installed); the first read stands.
        val watching = runCatching {
            context.contentResolver.registerContentObserver(CalendarContract.CONTENT_URI, true, changes)
        }.isSuccess
        trySend(Unit)
        awaitClose { if (watching) context.contentResolver.unregisterContentObserver(changes) }
    }.conflate().map { SystemDataProvider.getUpcomingEvents(context) }.distinctUntilChanged().flowOn(Dispatchers.IO)

    private fun timerFlow(hiddenApps: Set<String>): Flow<List<GlanceTimer>> = index.entries
        .onStart {
            // Access revoked since the last look: forget what was read before showing anything.
            NotificationAccess.syncIndex(context, index)
            // Granted: make sure Android has the listener connected (it can drop it, after an update say).
            NotificationAccess.start(context)
        }
        .map { all -> timersFrom(all.filterNot { it.packageName in hiddenApps }) }
        .distinctUntilChanged()
        .flowOn(Dispatchers.Default)

    private fun alarmFlow(): Flow<GlanceAlarm?> = callbackFlow {
        val alarms = context.getSystemService(AlarmManager::class.java)
        fun read() = runCatching { alarms?.nextAlarmClock?.let { GlanceAlarm(it.triggerTime, it.showIntent) } }.getOrNull()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                trySend(read())
            }
        }
        ContextCompat.registerReceiver(
            context, receiver, IntentFilter(AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED
        )
        trySend(read())
        awaitClose { runCatching { context.unregisterReceiver(receiver) } }
    }.distinctUntilChanged().flowOn(Dispatchers.Default)

    /** The media session At a Glance shows ([MediaSessionAccess.pickedSnapshot]), with its artwork and controls. */
    private fun mediaFlow(hiddenApps: Set<String>): Flow<GlanceMedia?> {
        val artworks = ArtworkCache()
        return MediaSessionAccess.pickedSnapshot(
            MediaSessionAccess.sessionSnapshots(context)
                .map { found -> found.filterNot { it.controller.packageName in hiddenApps } }
        )
            .map { picked -> picked?.let { glanceMedia(it, artworks) } }
            .distinctUntilChanged()
            .flowOn(Dispatchers.Default)
    }

    private fun appLabelOf(packageName: String): String = appLabels.getOrPut(packageName) {
        runCatching {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
        }.getOrDefault("")
    }

    private fun glanceMedia(snapshot: MediaSessionAccess.SessionSnapshot, artworks: ArtworkCache): GlanceMedia? {
        val controller = snapshot.controller
        val metadata = snapshot.metadata ?: return null
        val title = MediaSessionAccess.titleOf(metadata) ?: return null
        val playback = snapshot.playbackState
        val playing = MediaSessionAccess.playingState(playback?.state, playback?.lastPositionUpdateTime, SystemClock.elapsedRealtime()) == true
        val artist = glanceArtistOf(metadata)
        val appLabel = appLabelOf(controller.packageName)
        return GlanceMedia(
            title = title,
            artist = artist,
            appLabel = appLabel,
            packageName = controller.packageName,
            isPlaying = playing,
            artwork = artworks.artwork(controller.packageName, title, metadata),
            controls = SessionControls(controller),
            progress = MediaSessionAccess.progressOf(metadata, playback)
        )
    }

    /** The last artwork scaled down, so state changes (play, pause) don't scale the same picture again. */
    private class ArtworkCache {
        private var key: String? = null
        private var image: androidx.compose.ui.graphics.ImageBitmap? = null

        fun artwork(packageName: String, title: String, metadata: MediaMetadata): androidx.compose.ui.graphics.ImageBitmap? {
            val bitmap = metadata.getBitmap(MediaMetadata.METADATA_KEY_ART)
                ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
            val album = metadata.getString(MediaMetadata.METADATA_KEY_ALBUM).orEmpty()
            val newKey = if (bitmap != null && !bitmap.isRecycled && bitmap.config == Bitmap.Config.HARDWARE) {
                "$packageName|$title|$album|${bitmap.width}x${bitmap.height}:HARDWARE"
            } else {
                "$packageName|$title|$album|${bitmap?.let(::artworkFingerprint)}"
            }
            if (newKey == key) return image
            key = newKey
            image = bitmap?.let { scaledGlanceArtwork(it, ARTWORK_PX) }?.asImageBitmap()
            return image
        }

        private fun artworkFingerprint(bitmap: Bitmap): String {
            if (bitmap.isRecycled) return "recycled"
            val w = bitmap.width
            val h = bitmap.height
            if (w <= 0 || h <= 0) return "0x0"
            val sampleHash = if (bitmap.config == Bitmap.Config.HARDWARE) {
                bitmap.generationId
            } else {
                runCatching {
                    var hash = 17
                    hash = 31 * hash + w
                    hash = 31 * hash + h
                    val steps = 8
                    for (sy in 0 until steps) {
                        val y = (sy * (h - 1)) / (steps - 1)
                        for (sx in 0 until steps) {
                            val x = (sx * (w - 1)) / (steps - 1)
                            hash = 31 * hash + bitmap[x, y]
                        }
                    }
                    hash
                }.getOrDefault(bitmap.generationId)
            }
            return "${w}x${h}:${bitmap.config?.name}:$sampleHash"
        }
    }

    /** A session's transport controls; equal for the same session. */
    private class SessionControls(private val controller: MediaController) : MediaControls {
        override fun play() = controller.transportControls.play()
        override fun pause() = controller.transportControls.pause()
        override fun next() = controller.transportControls.skipToNext()
        override fun previous() = controller.transportControls.skipToPrevious()
        override fun seekTo(positionMs: Long) = MediaSessionAccess.seekTo(controller, positionMs)
        override fun open(from: Context) {
            openPendingOrApp(from, controller.sessionActivity, controller.packageName)
        }
        override fun equals(other: Any?) = other is SessionControls && other.controller.sessionToken == controller.sessionToken
        override fun hashCode() = controller.sessionToken.hashCode()
    }

    companion object {
        /** Artwork is shown at 40 dp; this covers the densest screens without holding a full-size cover. */
        private const val ARTWORK_PX = 160
    }
}

/** Who the media card credits: the artist, else the album's, else whatever subtitle the app gave. */
internal fun glanceArtistOf(metadata: MediaMetadata): String =
    (metadata.getString(MediaMetadata.METADATA_KEY_ARTIST)
        ?: metadata.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
        ?: metadata.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE))?.trim().orEmpty()

/** [bitmap] with its short side at most [maxSide], keeping its shape; the same picture when it's already small enough. */
internal fun scaledGlanceArtwork(bitmap: Bitmap, maxSide: Int): Bitmap? = runCatching {
    val side = minOf(bitmap.width, bitmap.height)
    if (side <= 0) return@runCatching null
    if (side <= maxSide) bitmap else bitmap.scale(bitmap.width * maxSide / side, bitmap.height * maxSide / side)
}.getOrNull()
