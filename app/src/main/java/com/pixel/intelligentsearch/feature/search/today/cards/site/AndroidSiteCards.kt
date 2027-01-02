package com.pixel.intelligentsearch.feature.search.today.cards.site

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.AtomicFile
import android.util.Log
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.net.HttpsCall
import com.pixel.intelligentsearch.core.net.withHttpsCall
import com.pixel.intelligentsearch.core.security.NetworkPolicy
import com.pixel.intelligentsearch.feature.search.today.cards.SiteCards
import com.pixel.intelligentsearch.feature.search.today.cards.SiteData
import java.io.File
import java.net.IDN
import java.security.MessageDigest
import java.util.Locale
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/*
 * NG Designs
 */

/** Discover's website cards, one for the whole process (the page and anything else that shows them share its cache). */
internal fun siteCards(context: Context): SiteCards = AndroidSiteCards.get(context)

/** Releases decoded Discover website card bitmaps when UI is hidden or memory is tight; safe from any thread. */
internal fun clearSiteCardBitmaps() {
    AndroidSiteCards.clearBitmapsIfCreated()
}

/**
 * A site card couldn't be added or read. Its [message] is written for the user, in the app's plain words, and says what
 * to do; it never carries a technical cause.
 */
internal class SiteCardException(message: String) : Exception(message)

/**
 * Discover's website cards, read by [SiteFetcher] (https only, address-pinned, header only, within time and size
 * limits) and kept in a small app-private cache: `noBackupFilesDir/discover_sites`, holding `index.json` (each card's
 * text, color and read time) and one WebP picture per card, named by a hash of its url. Nothing there is backed up,
 * and a card's picture is deleted with it.
 *
 * [sites] starts empty and fills from the cache as soon as it has loaded off the main thread. [refresh] re-reads a card
 * once its last good read is a day old; a read that fails keeps what the card had and marks it [SiteData.failed], and
 * isn't tried again for [RETRY_AFTER_MS]. Reads never happen while the phone is offline, nor while Tor is the search
 * engine or Web is off ([NetworkPolicy.siteBlock]). Every change to the cache is
 * made under one lock, so a [remove] can't be undone by a read finishing late.
 */
internal class AndroidSiteCards private constructor(
    private val context: Context,
    private val fetcher: SiteFetcher = SiteFetcher(
        allowNetwork = { NetworkPolicy.siteBlock(SettingsManager.storedPrefs(context)) == null }
    ),
    private val now: () -> Long = System::currentTimeMillis
) : SiteCards {

    /** One card as the index keeps it; [image] is its picture's file name, if it has one. */
    private data class Entry(
        val url: String,
        val domain: String,
        val title: String,
        val description: String,
        val image: String?,
        val accent: Int,
        val readAt: Long,
        val failed: Boolean
    )

    /** What one read found, ready to store: the cleaned text, the picture (decoded and encoded for the cache) and the color. */
    private class PageRead(
        val domain: String,
        val title: String,
        val description: String,
        val bitmap: Bitmap?,
        val encoded: ByteArray?,
        val accent: Int
    )

    // A read that fails in a way nobody foresaw only loses that read, never the app.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, _ -> })
    private val lock = Mutex()
    private val loaded = CompletableDeferred<Unit>()
    private val reads = Semaphore(MAX_PARALLEL_READS)

    /** The cache's folder. Looked up off the main thread: the platform creates it on first use. */
    private val dir: File by lazy { File(context.noBackupFilesDir, DIR).apply { mkdirs() } }
    private val index: AtomicFile by lazy { AtomicFile(File(dir, INDEX)) }

    /** The index as stored, guarded by [lock]. */
    private val entries = LinkedHashMap<String, Entry>()

    private val state = MutableStateFlow<Map<String, SiteData>>(emptyMap())
    override val sites: StateFlow<Map<String, SiteData>> = state.asStateFlow()

    /** Guards [bitmaps], [bitmapGen], and [clearingBitmaps]; never held across disk or network I/O. */
    private val bitmapLock = Any()

    @Volatile
    private var bitmapGen = 0L

    private var clearingBitmaps = 0

    /** Bounded cache of decoded website card bitmaps (in KiB); cleared on hide/trim and reloaded on [refresh]. */
    private val bitmaps = object : LruCache<String, ImageBitmap>(BITMAP_CACHE_MAX_KIB) {
        override fun sizeOf(key: String, value: ImageBitmap): Int =
            ((value.width.toLong() * value.height.toLong() * 4L) / 1024L).toInt().coerceAtLeast(1)

        override fun entryRemoved(evicted: Boolean, key: String, oldValue: ImageBitmap, newValue: ImageBitmap?) {
            if (evicted && newValue == null && clearingBitmaps == 0) {
                state.update { current ->
                    val existing = current[key]
                    if (existing != null && existing.image === oldValue) {
                        current + (key to existing.copy(image = null))
                    } else {
                        current
                    }
                }
            }
        }
    }

    /** Reads in flight by url, and when each url was last tried; guarded by itself. */
    private val running = HashMap<String, Job>()
    private val lastTried = HashMap<String, Long>()

    init {
        scope.launch {
            try {
                load()
            } finally {
                loaded.complete(Unit)
            }
        }
    }

    /** Drops all decoded website card bitmaps from memory; disk copies stay and reload on the next [refresh]. */
    internal fun clearBitmaps() {
        synchronized(bitmapLock) {
            bitmapGen++
            clearingBitmaps++
            try {
                bitmaps.evictAll()
            } finally {
                clearingBitmaps--
            }
            state.update { current ->
                var changed = false
                val cleared = LinkedHashMap<String, SiteData>(current.size)
                for ((url, data) in current) {
                    if (data.image != null) {
                        changed = true
                        cleared[url] = data.copy(image = null)
                    } else {
                        cleared[url] = data
                    }
                }
                if (changed) cleared else current
            }
        }
    }

    override fun refresh(urls: Collection<String>) {
        refreshInternal(urls, force = false)
    }

    override fun forceRefresh(urls: Collection<String>) {
        refreshInternal(urls, force = true)
    }

    private fun refreshInternal(urls: Collection<String>, force: Boolean) {
        val asked = urls.toList()
        scope.launch {
            loaded.await()
            restoreBitmaps(asked)
            if (blocked() != null || !isOnline()) return@launch
            val time = now()
            for (url in asked.distinct()) {
                val known = state.value[url]
                // A read from the future (the clock was ahead then) is stale, or it would never be read again.
                if (!force && known != null && time - known.readAt in 0 until REFRESH_AFTER_MS) continue
                if (force) {
                    synchronized(running) { lastTried.remove(url) }
                }
                val address = (normalizeSiteAddress(url) as? SiteAddressResult.Ok)?.address ?: continue
                startRead(url, address, time)
            }
        }
    }

    /** Reloads disk-cached WebP bitmaps for [urls] whose images were dropped from memory by [clearBitmaps] or LRU trim. */
    private suspend fun restoreBitmaps(urls: Collection<String>) {
        val distinct = urls.distinct()
        if (distinct.isEmpty()) return
        val gen = bitmapGen
        val toDecode = ArrayList<Pair<String, String>>()
        var hasCachedMissingFromState = false
        lock.withLock {
            val current = state.value
            synchronized(bitmapLock) {
                if (bitmapGen != gen) return
                for (url in distinct) {
                    val entry = entries[url] ?: continue
                    val fileName = entry.image ?: continue
                    if (current[url]?.image != null) continue
                    if (bitmaps.get(url) != null) {
                        hasCachedMissingFromState = true
                    } else {
                        toDecode += url to fileName
                    }
                }
            }
        }
        if (toDecode.isEmpty() && !hasCachedMissingFromState) return

        val decoded = ArrayList<Triple<String, String, ImageBitmap>>(toDecode.size)
        for ((url, fileName) in toDecode) {
            if (bitmapGen != gen) return
            val image = runCatching { decodeSiteImage(File(dir, fileName)) }.getOrNull()?.asImageBitmap()
            if (image != null) decoded += Triple(url, fileName, image)
        }
        if (bitmapGen != gen) return

        lock.withLock {
            synchronized(bitmapLock) {
                if (bitmapGen != gen) return
                clearingBitmaps++
                try {
                    for ((url, fileName, image) in decoded) {
                        if (entries[url]?.image == fileName) {
                            bitmaps.put(url, image)
                        }
                    }
                } finally {
                    clearingBitmaps--
                }
                val cached = bitmaps.snapshot()
                state.update { current ->
                    var changed = false
                    val updated = LinkedHashMap<String, SiteData>(current.size)
                    for ((url, data) in current) {
                        val cachedImage = cached[url]
                        if (data.image !== cachedImage) {
                            changed = true
                            updated[url] = data.copy(image = cachedImage)
                        } else {
                            updated[url] = data
                        }
                    }
                    if (changed) updated else current
                }
            }
        }
    }

    /** Starts a read of the card at [url] unless one is running or it was tried within [RETRY_AFTER_MS]. */
    private fun startRead(url: String, address: SiteAddress, time: Long) {
        val job = synchronized(running) {
            val busy = running[url]?.isActive == true
            val tried = lastTried[url]
            if (busy || (tried != null && time - tried < RETRY_AFTER_MS)) return
            scope.launch(start = CoroutineStart.LAZY) { reads.withPermit { reread(url, address) } }.also {
                running[url] = it
                lastTried[url] = time
            }
        }
        job.invokeOnCompletion { synchronized(running) { if (running[url] === job) running.remove(url) } }
        job.start()
    }

    /** Reads [address] again for the card at [url], storing what it finds or marking the card failed. */
    private suspend fun reread(url: String, address: SiteAddress) {
        // Reads wait their turn; Tor chosen or Web turned off meanwhile stops the ones not yet sent.
        if (blocked() != null) return
        val gen = bitmapGen
        val result = withHttpsCall { call -> safeRead(address, call) }
        lock.withLock {
            // A remove() cancels this read under the same lock, so a late answer can't bring the card back.
            coroutineContext.ensureActive()
            result.fold(onSuccess = { store(url, it, expectedGen = gen) }, onFailure = { markFailed(url, address) })
        }
    }

    override suspend fun add(input: String): Result<SiteData> {
        val address = when (val normalized = normalizeSiteAddress(input)) {
            is SiteAddressResult.Ok -> normalized.address
            is SiteAddressResult.Refused -> return failure(messageFor(normalized.reason))
        }
        loaded.await()
        when (blocked()) {
            NetworkPolicy.Block.TOR -> return failure(TOR_ON)
            NetworkPolicy.Block.WEB_OFF -> return failure(WEB_OFF)
            else -> Unit
        }
        if (!isOnline()) return failure(OFFLINE)
        val gen = synchronized(bitmapLock) { bitmapGen }
        val read = withHttpsCall { call -> safeRead(address, call) }
        val page = read.getOrElse { return Result.failure(it) }
        // The image and the index are written to disk: never on the caller's (the main) thread.
        val data = withContext(Dispatchers.IO) { lock.withLock { store(address.url, page, expectedGen = gen) } }
        synchronized(running) { lastTried[address.url] = now() }
        return Result.success(data)
    }

    override fun remove(url: String) {
        synchronized(running) {
            running.remove(url)?.cancel()
            lastTried.remove(url)
        }
        synchronized(bitmapLock) {
            bitmaps.remove(url)
            state.update { it - url }
        }
        scope.launch {
            loaded.await()
            lock.withLock {
                entries.remove(url)
                runCatching { File(dir, imageName(url)).delete() }
                save()
                synchronized(bitmapLock) {
                    bitmaps.remove(url)
                    state.update { it - url }
                }
            }
        }
    }

    // -----------------------------------------------------------------------------------------------------------------
    // Reading

    /**
     * Reads the page at [address] into a card: its header's title, description and picture, cleaned to plain text, and
     * its color. Blocking (run inside [withHttpsCall]); a failure carries the user's message.
     */
    private fun safeRead(address: SiteAddress, call: HttpsCall): Result<PageRead> =
        try {
            readSite(address, call)
        } catch (e: RuntimeException) {
            // A page the parser can't take (anything it didn't foresee) is a page that couldn't be read.
            failure(UNREACHABLE)
        }

    private fun readSite(address: SiteAddress, call: HttpsCall): Result<PageRead> {
        val page = when (val fetched = fetcher.fetch(address, SiteFetcher.Kind.PAGE, call)) {
            is SiteFetch.Ok -> fetched
            is SiteFetch.Refused -> return failure(messageFor(fetched.reason))
            SiteFetch.Unreachable -> return failure(UNREACHABLE)
        }
        val contentType = page.headers["content-type"]
        val mime = contentType?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (mime.isNotEmpty() && mime !in PAGE_TYPES) return failure(NOT_A_PAGE)

        val head = parseSiteHead(decodeSitePage(page.body, contentType))
        val domain = displayDomain(address.host)
        val siteName = cleanSiteText(head.siteName, SITE_TITLE_MAX)
        val title = cleanSiteText(head.title, SITE_TITLE_MAX).ifEmpty { siteName }.ifEmpty { domain }
        val description = cleanSiteText(head.description, SITE_DESCRIPTION_MAX)

        var bitmap: Bitmap? = null
        var encoded: ByteArray? = null
        val imageAddress = head.image?.let { (resolveSiteAddress(page.address, it) as? SiteAddressResult.Ok)?.address }
        if (imageAddress != null && !call.isCancelled && blocked() == null) {
            val image = fetcher.fetch(imageAddress, SiteFetcher.Kind.IMAGE, call)
            if (image is SiteFetch.Ok && isImageType(image.headers["content-type"])) {
                bitmap = runCatching { decodeSiteImage(image.body) }.getOrNull()
                encoded = bitmap?.let { runCatching { encodeSiteImage(it) }.getOrNull() }
                if (encoded == null) bitmap = null
            }
        }
        val accent = bitmap?.let(::imageAccent) ?: domainAccent(address.host)
        return Result.success(PageRead(domain, title, description, bitmap, encoded, accent))
    }

    private fun isImageType(contentType: String?): Boolean {
        val mime = contentType?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT).orEmpty()
        return mime.isEmpty() || mime.startsWith("image/") || mime == "application/octet-stream"
    }

    /** [host] as the card shows it: international names in their own letters, without "www.". */
    private fun displayDomain(host: String): String {
        val unicode = runCatching { IDN.toUnicode(host, IDN.USE_STD3_ASCII_RULES) }.getOrDefault(host)
        return cleanSiteText(unicode.removePrefix("www."), SITE_TITLE_MAX).ifEmpty { host }
    }

    /** Why no website may be read now (Tor as the engine, or Web off), or null when one may. */
    private fun blocked(): NetworkPolicy.Block? = NetworkPolicy.siteBlock(SettingsManager.storedPrefs(context))

    private fun isOnline(): Boolean = runCatching {
        val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return@runCatching true
        val network = connectivity.activeNetwork ?: return@runCatching false
        connectivity.getNetworkCapabilities(network)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ?: false
    }.getOrDefault(true)

    // -----------------------------------------------------------------------------------------------------------------
    // The cache. Every function below runs under [lock], off the main thread.

    /** Saves [page] as the card at [url]: its picture file (or none), its index entry, and [sites]. */
    private fun store(url: String, page: PageRead, expectedGen: Long? = null): SiteData {
        val name = imageName(url)
        val file = File(dir, name)
        val image = page.encoded?.let { bytes ->
            runCatching {
                val atomic = AtomicFile(file)
                val out = atomic.startWrite()
                try {
                    out.write(bytes)
                    atomic.finishWrite(out)
                } catch (e: Exception) {
                    atomic.failWrite(out)
                    throw e
                }
                name
            }.getOrNull()
        }
        if (image == null) runCatching { file.delete() }
        val entry = Entry(url, page.domain, page.title, page.description, image, page.accent, now(), failed = false)
        entries[url] = entry
        save()
        return synchronized(bitmapLock) {
            val keepBitmap = expectedGen == null || bitmapGen == expectedGen
            val decoded = if (keepBitmap && image != null) page.bitmap?.asImageBitmap() else null
            if (decoded != null) {
                bitmaps.put(url, decoded)
            } else {
                bitmaps.remove(url)
            }
            val storedImage = if (decoded != null) bitmaps.get(url) else null
            val data = entry.toData(storedImage)
            state.update { it + (url to data) }
            data
        }
    }

    /** Marks the card at [url] failed, keeping what it had; a card never read gets a plain one with its domain. */
    private fun markFailed(url: String, address: SiteAddress) {
        val entry = entries[url]?.copy(failed = true)
            ?: Entry(url, displayDomain(address.host), displayDomain(address.host), "", null, domainAccent(address.host), 0L, failed = true)
        entries[url] = entry
        save()
        synchronized(bitmapLock) {
            state.update { current -> current + (url to (current[url]?.copy(failed = true) ?: entry.toData(null))) }
        }
    }

    /** Fills [entries] and [sites] from the index, decoding cached WebP bitmaps off [lock], and deletes unused picture files. */
    private suspend fun load() {
        val gen = bitmapGen
        val loadedEntries = runCatching {
            if (!index.baseFile.exists()) return@runCatching emptyList()
            val array = JSONArray(String(index.readFully(), Charsets.UTF_8))
            (0 until array.length()).mapNotNull { array.optJSONObject(it)?.toEntry() }
        }.onFailure { Log.w(TAG, "Couldn't read the site cards' cache; starting fresh") }.getOrDefault(emptyList())

        val decoded = ArrayList<Pair<Entry, ImageBitmap?>>(loadedEntries.size)
        for (entry in loadedEntries) {
            val imageName = entry.image
            if (imageName == null) {
                decoded += entry to null
                continue
            }
            if (bitmapGen != gen) {
                // Bitmaps were cleared mid-load; keep the file reference so a later refresh can reload it.
                decoded += entry to null
                continue
            }
            val bitmap = runCatching { decodeSiteImage(File(dir, imageName)) }.getOrNull()
            val kept = if (bitmap == null) entry.copy(image = null) else entry
            decoded += kept to bitmap?.asImageBitmap()
        }

        val used = HashSet<String>(decoded.size + 1)
        lock.withLock {
            for ((kept, _) in decoded) {
                entries.putIfAbsent(kept.url, kept)
            }
            for (entry in entries.values) entry.image?.let { used += it }
            used += INDEX
            synchronized(bitmapLock) {
                if (bitmapGen == gen) {
                    clearingBitmaps++
                    try {
                        for ((kept, image) in decoded) {
                            if (image != null && entries[kept.url]?.image == kept.image && bitmaps.get(kept.url) == null) {
                                bitmaps.put(kept.url, image)
                            }
                        }
                    } finally {
                        clearingBitmaps--
                    }
                }
                val cached = bitmaps.snapshot()
                state.update { current ->
                    val merged = LinkedHashMap<String, SiteData>(decoded.size + current.size)
                    for ((kept, _) in decoded) {
                        if (kept.url !in current) {
                            merged[kept.url] = kept.toData(cached[kept.url])
                        }
                    }
                    for ((url, existing) in current) {
                        val cachedImage = cached[url]
                        merged[url] = if (existing.image !== cachedImage) existing.copy(image = cachedImage) else existing
                    }
                    merged
                }
            }
        }
        dir.listFiles()?.forEach { file -> if (file.name !in used && !file.name.startsWith(INDEX)) runCatching { file.delete() } }
    }

    /** Writes [entries] to the index, atomically, so a crash mid-write leaves the old index whole. */
    private fun save() {
        runCatching {
            val array = JSONArray()
            for (entry in entries.values) array.put(entry.toJson())
            val out = index.startWrite()
            try {
                out.write(array.toString().toByteArray(Charsets.UTF_8))
                index.finishWrite(out)
            } catch (e: Exception) {
                index.failWrite(out)
                throw e
            }
        }.onFailure { Log.w(TAG, "Couldn't save the site cards' cache") }
    }

    private fun Entry.toData(image: ImageBitmap?) = SiteData(
        url = url,
        domain = domain,
        title = title,
        description = description,
        image = image,
        accent = accent,
        readAt = readAt,
        failed = failed
    )

    private fun Entry.toJson() = JSONObject().apply {
        put("url", url)
        put("domain", domain)
        put("title", title)
        put("description", description)
        if (image != null) put("image", image)
        put("accent", accent)
        put("readAt", readAt)
        put("failed", failed)
    }

    /** An entry from the index, its text cleaned again (the file is ours, but nothing read from disk is trusted). */
    private fun JSONObject.toEntry(): Entry? {
        val url = optString("url").takeIf { normalizeSiteAddress(it) is SiteAddressResult.Ok } ?: return null
        val image = optString("image").takeIf { it == imageName(url) }
        return Entry(
            url = url,
            domain = cleanSiteText(optString("domain"), SITE_TITLE_MAX),
            title = cleanSiteText(optString("title"), SITE_TITLE_MAX),
            description = cleanSiteText(optString("description"), SITE_DESCRIPTION_MAX),
            image = image,
            accent = optInt("accent", 0) or (0xFF shl 24),
            readAt = optLong("readAt", 0L),
            failed = optBoolean("failed", false)
        )
    }

    /** A card's picture file name: a hash of its url, so the name says nothing about the site. */
    private fun imageName(url: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(url.toByteArray(Charsets.UTF_8))
        return digest.take(16).joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') } + ".webp"
    }

    private fun <T> failure(message: String): Result<T> = Result.failure(SiteCardException(message))

    private fun messageFor(reason: SiteRefusal): String = when (reason) {
        SiteRefusal.NOT_AN_ADDRESS -> NOT_AN_ADDRESS
        SiteRefusal.NOT_SECURE -> NOT_SECURE
        SiteRefusal.NOT_PUBLIC -> NOT_PUBLIC
    }

    companion object {
        private const val TAG = "SiteCards"
        private const val DIR = "discover_sites"
        private const val INDEX = "index.json"

        /** A card is read again once its last good read is this old. */
        const val REFRESH_AFTER_MS = 24 * 60 * 60 * 1000L

        /** A url whose read failed (or just ran) isn't tried again for this long, however often Discover opens. */
        const val RETRY_AFTER_MS = 15 * 60 * 1000L

        private const val MAX_PARALLEL_READS = 3

        /** Maximum memory held by decoded website card bitmaps (in KiB). */
        private const val BITMAP_CACHE_MAX_KIB = 8 * 1024
        private val PAGE_TYPES = setOf("text/html", "application/xhtml+xml")

        // The messages a failed add shows, in the app's plain words.
        const val NOT_AN_ADDRESS = "Type a website address, like example.com."
        const val NOT_SECURE = "Only secure (https) sites can be added."
        const val NOT_PUBLIC = "Only public websites can be added."
        const val UNREACHABLE = "That site couldn't be reached. Check the address and try again."
        const val NOT_A_PAGE = "That address isn't a web page. Try the site's main address."
        const val OFFLINE = "You're offline. Connect to the internet and try again."
        const val TOR_ON = "Website cards can't be added while Tor is your search engine."
        const val WEB_OFF = "Turn on Web in Search Sources to add a website card."

        @SuppressLint("StaticFieldLeak") // the application context, which lives as long as the process
        @Volatile
        private var instance: AndroidSiteCards? = null

        /** The process's one instance; creating it only starts the cache's load in the background. */
        fun get(context: Context): AndroidSiteCards =
            instance ?: synchronized(this) { instance ?: AndroidSiteCards(context.applicationContext ?: context).also { instance = it } }

        /** Releases decoded bitmaps on the process singleton if already created; safe from any thread. */
        fun clearBitmapsIfCreated() {
            instance?.clearBitmaps()
        }

        /** Creates an isolated instance for unit tests without touching the process singleton. */
        internal fun createForTest(
            context: Context,
            fetcher: SiteFetcher = SiteFetcher(),
            now: () -> Long = System::currentTimeMillis
        ): AndroidSiteCards = AndroidSiteCards(context, fetcher, now)
    }
}
