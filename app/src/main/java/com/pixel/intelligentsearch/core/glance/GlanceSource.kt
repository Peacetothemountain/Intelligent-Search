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
import kotlinx.coroutines.delay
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
import kotlinx.coroutines.launch
import java.time.ZonedDateTime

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
class AndroidGlanceSource(
    private val context: Context,
    private val index: NotificationIndex,
    private val nowTime: () -> ZonedDateTime = ZonedDateTime::now
) : GlanceSource {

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
            Birthdays.upcoming({ Birthdays.load(context) }, birthdayCache, nowTime).flowOn(Dispatchers.IO)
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
     * Events to the end of tomorrow, read as the search comes into view and again whenever the calendar changes,
     * the local day rolls over at midnight, or the date/time zone changes while it is on screen.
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
        val dateReceiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                trySend(Unit)
            }
        }
        val dateFilter = IntentFilter().apply {
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        val watchingDate = runCatching {
            ContextCompat.registerReceiver(context, dateReceiver, dateFilter, ContextCompat.RECEIVER_NOT_EXPORTED)
        }.isSuccess
        val midnightJob = launch {
            while (true) {
                delay(Birthdays.untilNextDay(nowTime()))
                trySend(Unit)
            }
        }
        trySend(Unit)
        awaitClose {
            midnightJob.cancel()
            if (watching) runCatching { context.contentResolver.unregisterContentObserver(changes) }
            if (watchingDate) runCatching { context.unregisterReceiver(dateReceiver) }
        }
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
                .map { found ->
                    found.filterNot {
                        val pkg = runCatching { it.controller.packageName }.getOrNull()
                        pkg != null && pkg in hiddenApps
                    }
                }
        )
            .map { picked -> picked?.let { glanceMedia(it, artworks) } }
            .distinctUntilChanged()
            .flowOn(Dispatchers.Default)
    }

    private fun appLabelOf(packageName: String): String {
        appLabels[packageName]?.let { return it }
        val label = runCatching {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
        }.getOrDefault("")
        if (label.isNotEmpty()) appLabels[packageName] = label
        return label
    }

    private fun glanceMedia(snapshot: MediaSessionAccess.SessionSnapshot, artworks: ArtworkCache): GlanceMedia? {
        val controller = snapshot.controller
        val metadata = snapshot.metadata ?: return null
        val title = MediaSessionAccess.titleOf(metadata) ?: return null
        val packageName = runCatching { controller.packageName }.getOrNull() ?: return null
        val playback = snapshot.playbackState
        val playing = MediaSessionAccess.playingState(playback?.state, playback?.lastPositionUpdateTime, SystemClock.elapsedRealtime()) == true
        val artist = glanceArtistOf(metadata)
        val appLabel = appLabelOf(packageName)
        val (artworkImg, accentArgb) = artworks.artworkAndAccent(packageName, title, metadata)
        return GlanceMedia(
            title = title,
            artist = artist,
            appLabel = appLabel,
            packageName = packageName,
            isPlaying = playing,
            artwork = artworkImg,
            controls = SessionControls(controller),
            progress = MediaSessionAccess.progressOf(metadata, playback),
            accentArgb = accentArgb
        )
    }

    /** The last artwork scaled down + its dominant HCT accent, computed once off-Main per cover. */
    private class ArtworkCache {
        private var key: String? = null
        private var image: androidx.compose.ui.graphics.ImageBitmap? = null
        private var accentArgb: Int? = null

        fun artworkAndAccent(
            packageName: String,
            title: String,
            metadata: MediaMetadata
        ): Pair<androidx.compose.ui.graphics.ImageBitmap?, Int?> {
            val bitmap = metadata.getBitmap(MediaMetadata.METADATA_KEY_ART)
                ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
            val album = metadata.getString(MediaMetadata.METADATA_KEY_ALBUM).orEmpty()
            val newKey = if (bitmap != null && !bitmap.isRecycled && bitmap.config == Bitmap.Config.HARDWARE) {
                "$packageName|$title|$album|${bitmap.width}x${bitmap.height}:HARDWARE"
            } else {
                "$packageName|$title|$album|${bitmap?.let(::artworkFingerprint)}"
            }
            if (newKey == key) return image to accentArgb
            key = newKey
            val scaled = bitmap?.let { scaledGlanceArtwork(it, ARTWORK_PX) }
            accentArgb = scaled?.let(::extractGlanceArtworkAccent)
            image = scaled?.asImageBitmap()
            return image to accentArgb
        }

        private fun extractGlanceArtworkAccent(bitmap: Bitmap): Int? = runCatching {
            if (bitmap.isRecycled || bitmap.width < 4 || bitmap.height < 4 || bitmap.config == Bitmap.Config.HARDWARE) {
                return@runCatching null
            }
            val w = bitmap.width
            val h = bitmap.height
            var bestHue = -1.0
            var bestChroma = 0.0
            val steps = 8
            for (sy in 0 until steps) {
                val y = ((sy + 0.5f) * h / steps).toInt().coerceIn(0, h - 1)
                for (sx in 0 until steps) {
                    val x = ((sx + 0.5f) * w / steps).toInt().coerceIn(0, w - 1)
                    val px = bitmap[x, y]
                    if ((px ushr 24) >= 180) {
                        val hct = com.pixel.intelligentsearch.core.theme.mcu.Hct.fromInt(px)
                        if (hct.tone in 18.0..88.0 && hct.chroma > bestChroma) {
                            bestChroma = hct.chroma
                            bestHue = hct.hue
                        }
                    }
                }
            }
            if (bestHue >= 0.0 && bestChroma >= 18.0) {
                com.pixel.intelligentsearch.core.theme.mcu.Hct.from(bestHue, bestChroma.coerceIn(32.0, 62.0), 74.0).toInt()
            } else null
        }.getOrNull()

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

    /** A session's transport controls; equal for the same session. All binder IPC calls are guarded against dead sessions. */
    internal class SessionControls internal constructor(
        private val sessionKey: Any?,
        private val doPlay: () -> Unit,
        private val doPause: () -> Unit,
        private val doNext: () -> Unit,
        private val doPrevious: () -> Unit,
        private val doSeekTo: (Long) -> Unit,
        private val doOpen: (Context) -> Unit
    ) : MediaControls {
        constructor(controller: MediaController) : this(
            sessionKey = runCatching { controller.sessionToken }.getOrNull(),
            doPlay = { controller.transportControls.play() },
            doPause = { controller.transportControls.pause() },
            doNext = { controller.transportControls.skipToNext() },
            doPrevious = { controller.transportControls.skipToPrevious() },
            doSeekTo = { positionMs -> MediaSessionAccess.seekTo(controller, positionMs) },
            doOpen = { from ->
                val activity = runCatching { controller.sessionActivity }.getOrNull()
                val pkg = runCatching { controller.packageName }.getOrNull()
                if (pkg != null) openPendingOrApp(from, activity, pkg)
            }
        )

        override fun play() { runCatching { doPlay() } }
        override fun pause() { runCatching { doPause() } }
        override fun next() { runCatching { doNext() } }
        override fun previous() { runCatching { doPrevious() } }
        override fun seekTo(positionMs: Long) { runCatching { doSeekTo(positionMs) } }
        override fun open(from: Context) { runCatching { doOpen(from) } }
        override fun equals(other: Any?) = other is SessionControls && other.sessionKey == sessionKey
        override fun hashCode() = sessionKey.hashCode()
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

/**
 * [bitmap] with its short side at most [maxSide], keeping its shape; the same picture when it's already small enough.
 * Copies [Bitmap.Config.HARDWARE] bitmaps into software [Bitmap.Config.ARGB_8888] before any scaling/Canvas work so
 * hardware-backed MediaMetadata covers never fail with IllegalArgumentException and silently disappear.
 */
internal fun scaledGlanceArtwork(
    bitmap: Bitmap,
    maxSide: Int,
    isHardware: (Bitmap) -> Boolean = { it.config == Bitmap.Config.HARDWARE },
    copySoftware: (Bitmap) -> Bitmap? = { it.copy(Bitmap.Config.ARGB_8888, false) }
): Bitmap? = runCatching {
    if (bitmap.isRecycled) return@runCatching null
    val side = minOf(bitmap.width, bitmap.height)
    if (side <= 0) return@runCatching null
    val hardware = isHardware(bitmap)
    if (side <= maxSide) {
        return@runCatching if (hardware) copySoftware(bitmap) ?: bitmap else bitmap
    }
    val source = if (hardware) {
        copySoftware(bitmap) ?: return@runCatching null
    } else {
        bitmap
    }
    val scaled = source.scale(source.width * maxSide / side, source.height * maxSide / side)
    if (source !== bitmap && scaled !== source) source.recycle()
    scaled
}.getOrNull()
