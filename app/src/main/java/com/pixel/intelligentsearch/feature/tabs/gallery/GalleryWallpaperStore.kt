package com.pixel.intelligentsearch.feature.tabs.gallery

import androidx.core.graphics.scale
import android.app.WallpaperColors
import android.app.WallpaperManager
import android.os.Parcel
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import com.pixel.intelligentsearch.core.theme.mcu.DynamicScheme
import com.pixel.intelligentsearch.core.theme.mcu.Hct
import com.pixel.intelligentsearch.core.theme.mcu.QuantizerCelebi
import com.pixel.intelligentsearch.core.theme.mcu.SchemeTonalSpot
import com.pixel.intelligentsearch.core.theme.mcu.Score
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/*
 * Where Gallery's wallpapers live once drawn.
 *
 * Each is drawn on the phone at the screen's own size, on a background thread, and kept as WebP in the
 * app's cache folder, so it is drawn once. Three sizes of each are used:
 * - a small one of the whole picture, drawn in a few milliseconds and kept in memory: what shows first;
 * - the band a card's window looks at, at full sharpness (drawn alone: a third of the work);
 * - the whole screen, for the full preview.
 * The wider picture the home screen can slide across is drawn only when the owner sets it as the phone's wallpaper.
 */

/** Bump when any wallpaper's drawing changes: pictures cached by an older build are dropped. */
internal const val WALLPAPER_VERSION = 1

/** How much of the picture's height a card's band holds. */
private const val CARD_SHARE = 0.34f

/** The small picture's height as a share of the screen's. */
private const val THUMB_SHARE = 1f / 6f

/** The screen the wallpapers are for: [width] by [height] px, and [fullWidth] px with the part the home screen slides to. */
@Immutable
internal data class WallpaperSize(
    val width: Int,
    val height: Int,
    val fullWidth: Int = width,
    val logicalWidth: Int = width
) {
    val cardHeight: Int get() = (height * CARD_SHARE).roundToInt()

    /** The top of the band a card shows, for a picture whose interest sits at [focus]; on a multiple of 8 px, so wide blurs line up. */
    fun cardTop(focus: Float): Int = ((focus * height - cardHeight / 2f).roundToInt().coerceIn(0, height - cardHeight) / 8) * 8

    /**
     * Where the whole picture lies when a window [windowWidth] by [windowHeight] looks at its band: as wide as the
     * window, the band centered. Left, top, and the scale from picture px to window px.
     */
    fun placeIn(windowWidth: Float, windowHeight: Float, focus: Float): FloatArray {
        val scale = max(windowWidth / width, windowHeight / cardHeight)
        val center = cardTop(focus) + cardHeight / 2f
        return floatArrayOf((windowWidth - width * scale) / 2f, windowHeight / 2f - center * scale, scale)
    }

    /**
     * The wider wallpaper width Android asks for (home-screen parallax slack), resolved lazily off-thread so
     * composition never performs a [WallpaperManager.getDesiredMinimumWidth] Binder IPC on the main thread.
     */
    fun resolveFullWidth(context: Context): Int {
        if (fullWidth > width) return fullWidth
        val asked = runCatching { WallpaperManager.getInstance(context).desiredMinimumWidth }.getOrDefault(0)
        return if (asked <= 0) width else (asked.toFloat() / logicalWidth.coerceAtLeast(1) * width).roundToInt().coerceIn(width, width * 5 / 2)
    }

    companion object {
        /**
         * The phone's screen at its sharpest setting (a Pixel set to draw at a lower resolution still gets a
         * wallpaper for the panel's real one), upright, computed synchronously from WindowMetrics without
         * WallpaperManager Binder IPC.
         */
        fun of(context: Context): WallpaperSize {
            val wm = context.getSystemService(WindowManager::class.java)
            val bounds = wm.maximumWindowMetrics.bounds
            val nowW = min(bounds.width(), bounds.height()).coerceAtLeast(1)
            val nowH = max(bounds.width(), bounds.height()).coerceAtLeast(1)
            var w = nowW
            var h = nowH
            // Only a screen's own context knows its display; any other leaves the size as the window reports it.
            val modes = runCatching { context.display.supportedModes }.getOrNull() ?: emptyArray()
            for (mode in modes) {
                val mw = min(mode.physicalWidth, mode.physicalHeight)
                val mh = max(mode.physicalWidth, mode.physicalHeight)
                // The same panel at a finer setting: same shape, more pixels.
                if (mw > w && kotlin.math.abs(mw.toFloat() / mh - nowW.toFloat() / nowH) < 0.01f) {
                    w = mw
                    h = mh
                }
            }
            return WallpaperSize(w, h, fullWidth = w, logicalWidth = nowW)
        }
    }
}

/**
 * What a wallpaper gives: the theme color Android would take from it ([seed]), the color of the part on screen taken
 * as a whole ([main]), and whether its top, under the status bar, is light.
 */
@Immutable
internal class WallpaperPalette(val seed: Int, val main: Int, val lightTop: Boolean)

internal object WallpaperColorMath {
    /** WallpaperColors.MAX_WALLPAPER_EXTRACTION_AREA: Android looks at no more than this many pixels. */
    private const val MAX_AREA = 112 * 112

    /**
     * The theme color Android takes from [bitmap]. Android's own WallpaperColors reads the picture: it shrinks it and
     * gathers its colors into at most 128, each with how much of the picture it covers. The system theme then scores
     * those, by how much of the picture a hue covers and how colorful it is, and takes the best. Material's Score is
     * that scoring.
     */
    fun seed(bitmap: Bitmap): Int {
        val counts = runCatching { counts(WallpaperColors.fromBitmap(bitmap)) }.getOrNull() ?: gather(bitmap)
        return Score.score(counts).first() or 0xFF000000.toInt()
    }

    /**
     * Each color WallpaperColors found and how many pixels it stands for. Android hands these to the system theme but
     * has no public getter for them; they are in what it writes to a Parcel: its main colors, then pairs of color and
     * count, then its hints. Null if an Android writes anything else, and [gather] is used instead.
     */
    fun counts(colors: WallpaperColors): Map<Int, Int>? {
        val parcel = Parcel.obtain()
        try {
            colors.writeToParcel(parcel, 0)
            parcel.setDataPosition(0)
            val mains = parcel.readInt()
            if (mains !in 1..256) return null
            repeat(mains) { parcel.readInt() }
            val n = parcel.readInt()
            if (n !in 1..1024 || parcel.dataAvail() != (n * 2 + 1) * 4) return null
            val map = LinkedHashMap<Int, Int>(n)
            repeat(n) {
                val color = parcel.readInt()
                map[color] = parcel.readInt()
            }
            return if (map.values.all { it >= 0 } && map.values.any { it > 0 }) map else null
        } catch (_: RuntimeException) {
            return null
        } finally {
            parcel.recycle()
        }
    }

    /**
     * The same gathering done here, for an Android whose WallpaperColors can't be read as above: the picture shrunk
     * as WallpaperColors shrinks it, and Material's Celebi quantizer, the one WallpaperColors is built on.
     */
    fun gather(bitmap: Bitmap): Map<Int, Int> {
        val area = bitmap.width * bitmap.height
        val small = if (area > MAX_AREA) {
            val k = sqrt(MAX_AREA / area.toDouble())
            bitmap.scale((bitmap.width * k).toInt().coerceAtLeast(1), (bitmap.height * k).toInt().coerceAtLeast(1), false)
        } else bitmap
        val pixels = IntArray(small.width * small.height)
        try {
            small.getPixels(pixels, 0, small.width, 0, 0, small.width, small.height)
        } finally {
            if (small !== bitmap) small.recycle()
        }
        return QuantizerCelebi.quantize(pixels, 128)
    }

    fun palette(bitmap: Bitmap, screenShare: Float): WallpaperPalette {
        val w = (bitmap.width * screenShare).toInt().coerceIn(1, bitmap.width)
        val screen = IntArray(w * bitmap.height)
        bitmap.getPixels(screen, 0, w, 0, 0, w, bitmap.height)
        var r = 0L
        var g = 0L
        var b = 0L
        for (p in screen) {
            r += p shr 16 and 0xFF
            g += p shr 8 and 0xFF
            b += p and 0xFF
        }
        val n = screen.size
        val main = (0xFF shl 24) or ((r / n).toInt() shl 16) or ((g / n).toInt() shl 8) or (b / n).toInt()
        // Under the status bar: the top twentieth of the part that is on screen.
        val rows = (bitmap.height / 20).coerceAtLeast(1)
        var light = 0.0
        for (i in 0 until w * rows) light += Hct.fromInt(screen[i]).tone
        return WallpaperPalette(seed(bitmap), main, light / (w * rows) > 60.0)
    }

    /** The phone's colors for [seed]: Material's tonal spot scheme, the one Android builds from a wallpaper. */
    fun schemes(seed: Int): GallerySchemes {
        val source = Hct.fromInt(seed)
        val dark = SchemeTonalSpot(source, true, 0.0).compose(true)
        // As the app's theme: the light page is surfaceContainer.
        val light = SchemeTonalSpot(source, false, 0.0).compose(false).let { it.copy(background = it.surfaceContainer) }
        return GallerySchemes(dark, light)
    }

    private fun DynamicScheme.compose(dark: Boolean): ColorScheme {
        val s = this
        fun c(argb: Int) = Color(argb or 0xFF000000.toInt())
        return (if (dark) darkColorScheme() else lightColorScheme()).copy(
            primary = c(s.primary), onPrimary = c(s.onPrimary), primaryContainer = c(s.primaryContainer), onPrimaryContainer = c(s.onPrimaryContainer),
            inversePrimary = c(s.inversePrimary),
            secondary = c(s.secondary), onSecondary = c(s.onSecondary), secondaryContainer = c(s.secondaryContainer), onSecondaryContainer = c(s.onSecondaryContainer),
            tertiary = c(s.tertiary), onTertiary = c(s.onTertiary), tertiaryContainer = c(s.tertiaryContainer), onTertiaryContainer = c(s.onTertiaryContainer),
            background = c(s.background), onBackground = c(s.onBackground),
            surface = c(s.surface), onSurface = c(s.onSurface), surfaceVariant = c(s.surfaceVariant), onSurfaceVariant = c(s.onSurfaceVariant),
            surfaceTint = c(s.primary), inverseSurface = c(s.inverseSurface), inverseOnSurface = c(s.inverseOnSurface),
            error = c(s.error), onError = c(s.onError), errorContainer = c(s.errorContainer), onErrorContainer = c(s.onErrorContainer),
            outline = c(s.outline), outlineVariant = c(s.outlineVariant), scrim = c(s.scrim),
            surfaceBright = c(s.surfaceBright), surfaceDim = c(s.surfaceDim),
            surfaceContainer = c(s.surfaceContainer), surfaceContainerHigh = c(s.surfaceContainerHigh), surfaceContainerHighest = c(s.surfaceContainerHighest),
            surfaceContainerLow = c(s.surfaceContainerLow), surfaceContainerLowest = c(s.surfaceContainerLowest)
        )
    }
}

/** The Your Colors looks of the fan: they take the owner's wallpaper and its colors, as Yours Now does. */
internal val ON_YOUR_WALLPAPER = setOf("square", "tide", "clay", "meadow")

/**
 * The wallpaper [look] comes with: a built-in look's own, or the one of the look a saved copy was made from. With
 * [dark] false, its twin for the light theme where it has one. Null for a look the owner made: that has none.
 */
internal fun wallpaperOf(look: Look, dark: Boolean = true): Wallpaper? {
    // Your Colors are shown on the owner's own wallpaper, in its colors: they have no picture of their own.
    if (look.id in ON_YOUR_WALLPAPER || look.base in ON_YOUR_WALLPAPER) return null
    val own = WALLPAPERS[look.id] ?: look.base?.let { WALLPAPERS[it] } ?: return null
    return if (dark) own else WALLPAPERS[own.id + ".light"] ?: own
}

/**
 * Draws, keeps and hands out the wallpapers for one screen size. The maps are Compose state, read while drawing and
 * written on the main thread only; visible full/card/strip requests run on a dedicated urgent thread while thumbs,
 * palettes, and strip prefills run on a low-priority background thread.
 */
@Stable
internal class WallpaperStore(
    private val dir: File,
    val size: WallpaperSize,
    private val appContext: Context? = null,
    private val resolveFullWidth: (WallpaperSize, Context?) -> Int = { s, c -> c?.let { s.resolveFullWidth(it) } ?: s.width }
) {
    val thumbs = mutableStateMapOf<String, ImageBitmap>()
    val cards = mutableStateMapOf<String, ImageBitmap>()
    val fulls = mutableStateMapOf<String, ImageBitmap>()
    /** The whole picture, small: what a strip of the swatch fan shows (most of the picture, at a strip's width). */
    val strips = mutableStateMapOf<String, ImageBitmap>()
    val palettes = mutableStateMapOf<String, WallpaperPalette>()

    private enum class BgTier { THUMB, PALETTE, FILL }

    private val main = Handler(Looper.getMainLooper())
    private val lock = ReentrantLock()
    private val urgentWork = lock.newCondition()
    private val bgWork = lock.newCondition()
    /** Urgent foreground lane: full-screen previews ahead of visible cards/strips, never blocked by background work. */
    private val fullJobs = ArrayDeque<Pair<String, () -> Unit>>()
    private val visibleJobs = ArrayDeque<Pair<String, () -> Unit>>()
    /** Low-priority background lane: per-item thumbs, then palettes, then Swatch Fan strip prefills. */
    private val bgThumbJobs = ArrayDeque<Pair<String, () -> Unit>>()
    private val bgPaletteJobs = ArrayDeque<Pair<String, () -> Unit>>()
    private val bgFillJobs = ArrayDeque<Pair<String, () -> Unit>>()
    private val waiting = HashSet<String>()
    private var urgentWorker: Thread? = null
    private var bgWorker: Thread? = null

    /** How many windows show each picture now ("card:ink"), and the ones nobody shows, oldest first. */
    private val users = HashMap<String, Int>()
    private val spare = ArrayDeque<String>()
    private val schemes = HashMap<Int, GallerySchemes>()
    private val startedIds = HashSet<String>()
    private var startSeq = 0
    /** Incremented on main thread by [trimIdle] so stale in-flight thumb publishes don't repopulate after trim. */
    private var trimEpoch = 0
    @Volatile private var pruned = false
    /** Background-lane cache of palettes read from/written to disk; accessed only on [bgWorker] (or inline). */
    private var paletteDisk: MutableMap<String, WallpaperPalette>? = null
    private var paletteDiskDirtyCount = 0
    @Volatile private var resolvedFullWidth = if (size.fullWidth > size.width) size.fullWidth else 0

    /** Set when the screen changed size and another store took over: nothing more is drawn or written for this one. */
    @Volatile private var closed = false

    /** Stops this store: the pictures still waiting aren't drawn, and its worker threads end. */
    fun close() {
        closed = true
        lock.withLock {
            fullJobs.clear()
            visibleJobs.clear()
            bgThumbJobs.clear()
            bgPaletteJobs.clear()
            bgFillJobs.clear()
            waiting.clear()
            urgentWork.signalAll()
            bgWork.signalAll()
        }
    }

    private val drawnCount = AtomicInteger(0)

    /** How many times a picture has been drawn rather than read back (tests check that a second ask draws nothing). */
    val drawn: Int get() = drawnCount.get()

    private fun file(id: String, kind: String) = File(dir, "v$WALLPAPER_VERSION-$id-${size.width}x${size.height}-$kind.webp")

    private fun pngFile(id: String, kind: String) = File(dir, "v$WALLPAPER_VERSION-$id-${size.width}x${size.height}-$kind.png")

    private fun paletteCacheFile(fullWidth: Int = exportFullWidth()) =
        File(dir, "v$WALLPAPER_VERSION-palettes-${size.width}x${size.height}-$fullWidth.json")

    private fun readPalettes(): MutableMap<String, WallpaperPalette> {
        val f = paletteCacheFile()
        if (!f.isFile) return HashMap()
        return runCatching {
            val obj = JSONObject(f.readText())
            val out = HashMap<String, WallpaperPalette>(obj.length())
            val it = obj.keys()
            while (it.hasNext()) {
                val id = it.next()
                val entry = obj.optJSONObject(id) ?: continue
                if (entry.has("s") && entry.has("m") && entry.has("l")) {
                    out[id] = WallpaperPalette(entry.getInt("s"), entry.getInt("m"), entry.getBoolean("l"))
                }
            }
            out
        }.getOrElse {
            f.delete()
            HashMap()
        }
    }

    private fun writePalettes(map: Map<String, WallpaperPalette>) {
        if (closed) return
        runCatching {
            dir.mkdirs()
            val obj = JSONObject()
            for ((id, p) in map) {
                obj.put(id, JSONObject().put("s", p.seed).put("m", p.main).put("l", p.lightTop))
            }
            val part = File.createTempFile("v$WALLPAPER_VERSION-${size.width}x${size.height}-", ".part", dir)
            try {
                part.writeText(obj.toString())
                if (closed || !part.renameTo(paletteCacheFile())) part.delete()
            } catch (t: Throwable) {
                part.delete()
                throw t
            }
        }
    }

    private fun publish(action: () -> Unit) {
        if (closed) return
        if (inline || Looper.myLooper() == Looper.getMainLooper()) action() else main.post(action)
    }

    private fun submitUrgent(key: String, isFull: Boolean, job: () -> Unit) {
        if (closed) return
        if (inline) return job()
        lock.withLock {
            if (closed) return
            if (!waiting.add(key)) {
                // Already waiting: promote a re-requested visible item to the front of its queue.
                val q = if (isFull) fullJobs else visibleJobs
                q.firstOrNull { it.first == key }?.let { q.remove(it); q.addFirst(it) }
                return
            }
            if (isFull) fullJobs.addLast(key to job) else visibleJobs.addFirst(key to job)
            if (urgentWorker == null) {
                urgentWorker = Thread({ urgentLoop() }, "gallery-wallpapers-fg").apply {
                    isDaemon = true
                    priority = Thread.NORM_PRIORITY
                    start()
                }
            }
            urgentWork.signalAll()
        }
    }

    private fun urgentLoop() {
        while (!closed) {
            val job = lock.withLock {
                while (fullJobs.isEmpty() && visibleJobs.isEmpty() && !closed) urgentWork.await()
                if (closed) return
                if (fullJobs.isNotEmpty()) fullJobs.removeFirst() else visibleJobs.removeFirst()
            }
            try {
                runCatching { job.second() }
            } finally {
                lock.withLock { waiting.remove(job.first) }
            }
        }
    }

    private fun bgQueue(tier: BgTier) = when (tier) {
        BgTier.THUMB -> bgThumbJobs
        BgTier.PALETTE -> bgPaletteJobs
        BgTier.FILL -> bgFillJobs
    }

    private fun submitBg(key: String, tier: BgTier, job: () -> Unit) {
        if (closed) return
        if (inline) return job()
        lock.withLock {
            if (closed) return
            if (!waiting.add(key)) return
            bgQueue(tier).addLast(key to job)
            if (bgWorker == null) {
                bgWorker = Thread({ bgLoop() }, "gallery-wallpapers-bg").apply {
                    isDaemon = true
                    priority = Thread.NORM_PRIORITY - 2
                    start()
                }
            }
            bgWork.signalAll()
        }
    }

    private fun bgLoop() {
        while (!closed) {
            val job = lock.withLock {
                while (bgThumbJobs.isEmpty() && bgPaletteJobs.isEmpty() && bgFillJobs.isEmpty() && !closed) bgWork.await()
                if (closed) return
                when {
                    bgThumbJobs.isNotEmpty() -> bgThumbJobs.removeFirst()
                    bgPaletteJobs.isNotEmpty() -> bgPaletteJobs.removeFirst()
                    else -> bgFillJobs.removeFirst()
                }
            }
            try {
                runCatching { job.second() }
            } finally {
                lock.withLock { waiting.remove(job.first) }
            }
        }
    }

    private fun read(file: File): Bitmap? {
        if (!file.isFile) return null
        val bitmap = runCatching { BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }) }.getOrNull()
        if (bitmap == null) file.delete()
        return bitmap
    }

    /** Written beside the file and moved into place, so a half-written picture is never read back. */
    private fun write(
        file: File,
        bitmap: Bitmap,
        format: Bitmap.CompressFormat = Bitmap.CompressFormat.WEBP_LOSSY,
        quality: Int = PREVIEW_WEBP_QUALITY
    ) {
        if (closed) return
        runCatching {
            dir.mkdirs()
            val part = File.createTempFile("v$WALLPAPER_VERSION-${size.width}x${size.height}-", ".part", dir)
            try {
                val ok = BufferedOutputStream(part.outputStream(), WRITE_BUFFER_BYTES).use {
                    bitmap.compress(format, quality, it)
                }
                if (!ok || closed || !part.renameTo(file)) part.delete()
            } catch (t: Throwable) {
                part.delete()
                throw t
            }
        }
    }

    private fun draw(wallpaper: Wallpaper, region: Rect?, scale: Float = 1f, fullWidth: Int = size.width): Bitmap {
        drawnCount.incrementAndGet()
        return WallpaperRenderer.render(wallpaper.design, size.width, size.height, fullWidth, region, scale)
    }

    private fun cardRegion(wallpaper: Wallpaper): Rect {
        val top = size.cardTop(wallpaper.focus)
        return Rect(0, top, size.width, top + size.cardHeight)
    }

    /** Reads [kind] of [wallpaper] back from the cache folder, or draws it and puts it there. */
    private fun obtain(wallpaper: Wallpaper, kind: String, onReady: (Bitmap) -> Unit) {
        if (closed) return
        val file = file(wallpaper.id, kind)
        val cached = read(file)
        if (cached != null) return onReady(cached)
        if (closed) return
        val bitmap = when (kind) {
            "card" -> draw(wallpaper, cardRegion(wallpaper))
            "strip" -> draw(wallpaper, null, STRIP_SHARE)
            else -> draw(wallpaper, null)
        }
        onReady(bitmap)
        write(file, bitmap)
    }

    private fun pruneIfNeeded() {
        if (pruned) return
        synchronized(pruneLock) {
            if (!pruned && !closed) {
                val stale = System.currentTimeMillis() - 60_000
                val mine = "-${size.width}x${size.height}-"
                dir.listFiles()?.forEach {
                    if (closed) return@synchronized
                    val name = it.name
                    val legacyPngCache = name.endsWith("-thumb.png") || name.endsWith("-strip.png") || name.endsWith("-card.png")
                    if (!name.startsWith("v$WALLPAPER_VERSION-") || !name.contains(mine) || legacyPngCache || (name.endsWith(".part") && it.lastModified() < stale)) it.delete()
                }
                if (!closed) pruned = true
            }
        }
    }

    /**
     * Called once the page shows: drops pictures an older build left, loads or draws the small pictures and palettes
     * as individual per-item background jobs (persisted to disk so repeat cold visits skip software rendering and
     * Celebi quantization), then pre-fills strip bitmaps for Swatch Fan items only. Card and full-resolution bitmaps
     * render lazily on demand on the urgent lane.
     */
    fun start(ids: List<String>) {
        val active = ids.mapNotNull { WALLPAPERS[it] }.filter { startedIds.add(it.id) }
        if (active.isEmpty()) return
        val seq = ++startSeq
        val epoch = trimEpoch
        // Individual per-item thumb jobs on the low-priority lane: read from disk cache when present.
        for (w in active) {
            if (thumbs.containsKey(w.id)) continue
            submitBg("thumb:$epoch:${w.id}", BgTier.THUMB) {
                if (closed) return@submitBg
                val thumbFile = file(w.id, "thumb")
                val cached = read(thumbFile)
                val raw = cached ?: draw(w, null, THUMB_SHARE)
                if (closed) {
                    raw.recycle()
                    return@submitBg
                }
                val bitmap = raw.asImageBitmap()
                publish { if (!closed && trimEpoch == epoch) thumbs[w.id] = bitmap }
                if (cached == null) write(thumbFile, raw)
            }
        }
        val needPalettes = active.filter { !palettes.containsKey(it.id) }
        if (!pruned || needPalettes.isNotEmpty()) {
            submitBg("palettes:init:$seq", BgTier.PALETTE) {
                if (closed) return@submitBg
                // Pictures an older build left, pictures for another screen size (a foldable's other screen: the app
                // draws them again if it goes back to it), and any that were cut off half written.
                pruneIfNeeded()
                if (closed || needPalettes.isEmpty()) return@submitBg
                val disk = paletteDisk ?: readPalettes().also { paletteDisk = it }
                val hits = ArrayList<Pair<String, WallpaperPalette>>()
                val missing = ArrayList<Wallpaper>()
                for (w in needPalettes) {
                    val p = disk[w.id]
                    if (p != null) hits.add(w.id to p) else missing.add(w)
                }
                if (hits.isNotEmpty()) {
                    publish {
                        if (!closed) {
                            for ((id, p) in hits) palettes[id] = p
                        }
                    }
                }
                if (missing.isEmpty()) return@submitBg
                for (w in missing) {
                    submitBg("palette:${w.id}", BgTier.PALETTE) {
                        if (closed) return@submitBg
                        val currentDisk = paletteDisk ?: readPalettes().also { paletteDisk = it }
                        val existing = currentDisk[w.id]
                        val p = existing ?: run {
                            val computed = palette(w)
                            if (closed) return@submitBg
                            currentDisk[w.id] = computed
                            paletteDiskDirtyCount++
                            if (paletteDiskDirtyCount >= PALETTE_FLUSH_BATCH) {
                                writePalettes(currentDisk)
                                paletteDiskDirtyCount = 0
                            }
                            computed
                        }
                        publish { if (!closed) palettes[w.id] = p }
                    }
                }
                submitBg("palettes:flush:$seq", BgTier.PALETTE) {
                    if (closed) return@submitBg
                    val currentDisk = paletteDisk ?: return@submitBg
                    if (paletteDiskDirtyCount > 0) {
                        writePalettes(currentDisk)
                        paletteDiskDirtyCount = 0
                    }
                }
            }
        }
        if (inline) return
        // Pre-fill strip caches for Swatch Fan items only; card and full-screen bitmaps render lazily on demand.
        for (w in active) {
            if (w.id.substringBefore('.') !in fanLookIds) continue
            submitBg("fill:strip:${w.id}", BgTier.FILL) {
                if (closed) return@submitBg
                val file = file(w.id, "strip")
                if (!file.isFile) {
                    val bitmap = draw(w, null, STRIP_SHARE)
                    try {
                        write(file, bitmap)
                    } finally {
                        bitmap.recycle()
                    }
                }
            }
        }
    }

    /**
     * The colors Android would take from [wallpaper]: from the whole picture it would be handed, slide-to part and
     * all, drawn small (Android shrinks what it is given before it looks).
     */
    fun palette(wallpaper: Wallpaper): WallpaperPalette {
        val fullWidth = exportFullWidth()
        val small = draw(wallpaper, null, 256f / size.height, fullWidth)
        return try {
            WallpaperColorMath.palette(small, size.width.toFloat() / fullWidth)
        } finally {
            small.recycle()
        }
    }

    fun schemes(seed: Int): GallerySchemes = synchronized(schemes) { schemes.getOrPut(seed) { WallpaperColorMath.schemes(seed) } }

    /** The colors for [wallpaper]: worked out from its picture once that is done, the reference screen's until then. */
    fun schemes(wallpaper: Wallpaper): GallerySchemes = schemes(palettes[wallpaper.id]?.seed ?: wallpaper.seed)

    private fun map(kind: String) = when (kind) {
        "card" -> cards
        "strip" -> strips
        else -> fulls
    }

    /** A window starts showing [kind] ("card", "strip", or "full") of [id]: it is read or drawn on the urgent lane if not in memory. */
    fun retain(kind: String, id: String) {
        val key = "$kind:$id"
        users[key] = (users[key] ?: 0) + 1
        spare.remove(key)
        val wallpaper = WALLPAPERS[id] ?: return
        if (map(kind).containsKey(id)) return
        submitUrgent(key, isFull = kind == "full") {
            if (closed) return@submitUrgent
            obtain(wallpaper, kind) { bitmap ->
                val image = bitmap.asImageBitmap()
                publish { if (!closed && (users.containsKey(key) || spare.contains(key))) map(kind)[id] = image }
            }
        }
    }

    /** The window is gone. A few pictures nobody shows are kept for coming back to; older ones leave memory. */
    fun release(kind: String, id: String) {
        val key = "$kind:$id"
        val n = (users[key] ?: 0) - 1
        if (n > 0) {
            users[key] = n
            return
        }
        users.remove(key)
        spare.addLast(key)
        val keep = when (kind) {
            "card" -> SPARE_CARDS
            "strip" -> SPARE_STRIPS
            else -> SPARE_FULLS
        }
        while (spare.count { it.startsWith("$kind:") } > keep) {
            val old = spare.first { it.startsWith("$kind:") }
            spare.remove(old)
            map(kind).remove(old.substringAfter(':'))
            // Swiped past before its turn came: not drawn, so the one on screen doesn't wait for it.
            lock.withLock { if (fullJobs.removeAll { it.first == old }) waiting.remove(old) }
        }
    }

    /** Evicts idle bitmaps and thumbs so backgrounded processes release native heap; safe to call from any thread. */
    fun trimIdle() = publish {
        trimEpoch++
        while (spare.isNotEmpty()) {
            val old = spare.removeFirst()
            if (!users.containsKey(old)) {
                map(old.substringBefore(':')).remove(old.substringAfter(':'))
            }
        }
        val retainedIds = users.keys.mapTo(HashSet(users.size)) { it.substringAfter(':') }
        thumbs.keys.removeAll { it !in retainedIds }
        startedIds.clear()
        lock.withLock {
            for (job in bgThumbJobs) waiting.remove(job.first)
            bgThumbJobs.clear()
            for (job in bgFillJobs) waiting.remove(job.first)
            bgFillJobs.clear()
        }
    }

    /** Whether [kind] of [id] is currently retained by at least one started UI consumer. */
    internal fun isRetained(kind: String, id: String): Boolean = users.containsKey("$kind:$id")

    /** Whether [kind] of [id] is already in the cache folder. */
    fun cached(kind: String, id: String): Boolean = file(id, kind).isFile

    /**
     * Full export width including home-screen parallax slack, queried lazily off-thread from
     * [WallpaperManager.getDesiredMinimumWidth] so composition never performs main-thread Binder IPC.
     */
    fun exportFullWidth(context: Context? = appContext): Int {
        if (size.fullWidth > size.width) return size.fullWidth
        val cached = resolvedFullWidth
        if (cached > 0) return cached
        val full = resolveFullWidth(size, context).coerceAtLeast(size.width)
        resolvedFullWidth = full
        return full
    }

    /**
     * The picture to hand Android as the phone's wallpaper, as a lossless PNG file: the screen's part on the left,
     * and to its right the part the home screen can slide to. Drawn on first use; call off the main thread.
     */
    fun wallpaperFile(wallpaper: Wallpaper, context: Context? = appContext): File {
        if (closed) throw IOException("Wallpaper store closed")
        val fullWidth = exportFullWidth(context)
        val isWide = fullWidth > size.width
        val file = pngFile(wallpaper.id, if (isWide) "wide$fullWidth" else "full")
        if (!file.isFile) {
            val bitmap = draw(wallpaper, null, fullWidth = fullWidth)
            try {
                write(file, bitmap, Bitmap.CompressFormat.PNG, 100)
            } finally {
                bitmap.recycle()
            }
            pruneExportedPngs(file)
        }
        if (!file.isFile) throw IOException("Wallpaper file unavailable")
        return file
    }

    private fun pruneExportedPngs(keep: File) {
        val exported = dir.listFiles { f ->
            f.isFile && (f.name.endsWith("-full.png") || f.name.contains("-wide") && f.name.endsWith(".png"))
        } ?: return
        if (exported.size <= MAX_EXPORTED_PNGS) return
        val toRemove = exported.filterNot { it == keep }.sortedByDescending { it.lastModified() }.drop(MAX_EXPORTED_PNGS - 1)
        for (old in toRemove) {
            runCatching { old.delete() }
        }
    }

    companion object {
        private val pruneLock = Any()
        private const val WRITE_BUFFER_BYTES = 16 * 1024
        private const val PREVIEW_WEBP_QUALITY = 92
        private const val PALETTE_FLUSH_BATCH = 8
        private const val SPARE_CARDS = 6
        private const val SPARE_FULLS = 1
        private const val SPARE_STRIPS = 8
        private const val MAX_EXPORTED_PNGS = 4
        /** A strip's picture: the whole wallpaper at this share of the screen's resolution (a strip is about a third of its width). */
        const val STRIP_SHARE = 0.36f
        private val fanLookIds: Set<String> by lazy { ALL_CATALOG_ORDER.toHashSet() }

        /** Tests draw on the calling thread, so a screenshot never waits on a background one. */
        @Volatile var inline = false

        private val stores = HashMap<WallpaperSize, WallpaperStore>()

        /**
         * The store for [size]: one at a time, for the screen the app is on now. Asked for another size (the phone was
         * unfolded or folded), the old one leaves memory and its pictures leave the cache folder once the new one starts.
         */
        fun get(context: Context, size: WallpaperSize): WallpaperStore = synchronized(stores) {
            val app = context.applicationContext
            stores.keys.filter { it != size }.forEach { stores.remove(it)?.close() }
            stores.getOrPut(size) { WallpaperStore(File(app.cacheDir, "gallery_wallpapers"), size, app) }
        }

        /** Drops cached wallpaper bitmaps no open screen is showing, freeing memory while backgrounded. */
        fun trimIdle() {
            val active = synchronized(stores) { stores.values.toList() }
            active.forEach { it.trimIdle() }
        }

        /** Tests start from nothing in memory. */
        fun forget() = synchronized(stores) { stores.clear() }
    }
}

/** The store while Gallery shows each look on its own wallpaper; null on "Your wallpaper" and "Colors only". */
internal val LocalWallpaperStore = staticCompositionLocalOf<WallpaperStore?> { null }

/** Screenshot tests fix the wallpaper's size (a tall capture's screen is not a phone's). */
internal val LocalGalleryWallpaperSize = staticCompositionLocalOf<WallpaperSize?> { null }

/**
 * The store for the screen the app is on now. Keyed on the window's size, so unfolding or folding the phone (which
 * doesn't restart the app) gets wallpapers drawn for the new screen, sharp, rather than the old screen's scaled up.
 */
@Composable
internal fun rememberWallpaperStore(): WallpaperStore {
    val context = LocalContext.current
    val fixed = LocalGalleryWallpaperSize.current
    val window = LocalWindowInfo.current.containerSize
    val configuration = LocalConfiguration.current
    return remember(context, fixed, window, configuration.densityDpi) {
        WallpaperStore.get(context, fixed ?: WallpaperSize.of(context))
    }
}

/** Keeps [kind] of [wallpaper] in memory while this is on screen and started (releases on ON_STOP so [WallpaperStore.trimIdle] can reclaim). */
@Composable
internal fun KeepWallpaper(store: WallpaperStore, wallpaper: Wallpaper, kind: String) {
    LifecycleStartEffect(store, wallpaper.id, kind) {
        store.retain(kind, wallpaper.id)
        onStopOrDispose { store.release(kind, wallpaper.id) }
    }
}

/**
 * The colors [look] is drawn in: with its own wallpaper behind it, the colors the phone would take from that
 * wallpaper, through the same rules the phone uses; otherwise the phone's colors as they are now.
 */
@Composable
internal fun rememberLookSchemes(look: Look, darkOverride: Boolean? = null): GallerySchemes {
    val store = LocalWallpaperStore.current
    val effectiveDark = darkOverride ?: look.appDark(MaterialTheme.colorScheme.dark)
    val wallpaper = if (store != null) wallpaperOf(look, effectiveDark) else null
    if (store == null || wallpaper == null) return rememberGallerySchemes()
    return store.schemes(wallpaper)
}
