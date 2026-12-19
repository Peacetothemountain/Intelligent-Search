package com.pixel.intelligentsearch.core.answers

import java.io.File
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicLong

/**
 * Answers fetched from the web, kept for [ttlMs]: the last [memoryEntries] in memory (least recently used dropped
 * first) and, when [disk] is given, the raw responses on disk too, so a definition looked up yesterday shows at once
 * and offline. [now] says what time it is, so tests can move it.
 */
class AnswerCache<V : Any>(
    private val ttlMs: Long,
    private val memoryEntries: Int,
    private val disk: DiskAnswerCache? = null,
    private val now: () -> Long = System::currentTimeMillis
) {
    private class Entry<V>(val value: V, val savedAtMs: Long)

    private val memory = object : LinkedHashMap<String, Entry<V>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry<V>>?): Boolean = size > memoryEntries
    }
    private val diskLock = Any()
    private val clearGeneration = AtomicLong(0L)

    /** Monotonic counter incremented on every [clear]; callers pass it to [put]/[putInMemory] to avoid stale writes. */
    fun generation(): Long = clearGeneration.get()

    /** The value saved under [key] in memory while it is fresh; never touches the disk, so it is safe on any thread. */
    fun peek(key: String): V? = synchronized(memory) {
        val entry = memory[key] ?: return null
        if (now() - entry.savedAtMs !in 0 until ttlMs) {
            memory.remove(key)
            return null
        }
        entry.value
    }

    /**
     * The fresh value under [key]: from memory, else read from disk with [decode] (off the main thread only), else
     * null. A disk copy that no longer decodes is dropped.
     */
    fun get(key: String, decode: (String) -> V?): V? {
        peek(key)?.let { return it }
        val gen = clearGeneration.get()
        val stored = disk?.read(key, ttlMs, now()) ?: return null
        val value = decode(stored.body)
        if (value == null) {
            disk.remove(key)
            return null
        }
        synchronized(memory) {
            if (clearGeneration.get() == gen) {
                memory[key] = Entry(value, stored.savedAtMs)
            }
        }
        return value
    }

    /** Keeps [value] under [key], with the [body] it was decoded from on disk when there is a disk cache. */
    fun put(key: String, value: V, body: String? = null, expectedGeneration: Long? = null) {
        val at = now()
        synchronized(memory) {
            if (expectedGeneration != null && clearGeneration.get() != expectedGeneration) return
            memory[key] = Entry(value, at)
        }
        if (body != null && disk != null) {
            synchronized(diskLock) {
                if (expectedGeneration != null && clearGeneration.get() != expectedGeneration) return
                disk.write(key, body, at)
            }
        }
    }

    /** Deletes the disk copies older than [ttlMs], which would never be used again. Touches the disk. */
    fun pruneExpired() {
        synchronized(diskLock) {
            disk?.pruneExpired(ttlMs, now())
        }
    }

    /** Forgets everything kept, in memory and on disk. Touches the disk: call off the main thread. */
    fun clear() {
        synchronized(memory) {
            clearGeneration.incrementAndGet()
            memory.clear()
        }
        synchronized(diskLock) {
            disk?.clear()
        }
    }

    /** Keeps [value] in memory only: a "nothing found" that shouldn't be asked again while typing. */
    fun putInMemory(key: String, value: V, expectedGeneration: Long? = null) {
        synchronized(memory) {
            if (expectedGeneration != null && clearGeneration.get() != expectedGeneration) return
            memory[key] = Entry(value, now())
        }
    }
}

/**
 * Small text responses in their own folder, one file per key (named by a hash of it, so what was looked up isn't in
 * the file name), each starting with the time it was saved. At most [maxEntries] files are kept, oldest removed
 * first, and files past their cache's lifetime are deleted ([pruneExpired]) rather than left behind. Writes go to a
 * temporary file renamed over the old one, so a reader never sees half a response.
 */
class DiskAnswerCache(private val dir: File, private val maxEntries: Int, private val maxBytes: Int = 256 * 1024) {

    class Stored(val body: String, val savedAtMs: Long)

    private val indexLock = Any()

    /**
     * In-memory set of existing cache filenames in [dir], lazily populated once on first access so misses
     * return null in O(1) without touching the filesystem before debounce.
     */
    @Volatile
    private var existingNames: MutableSet<String>? = null

    private fun ensureIndex(): MutableSet<String> {
        existingNames?.let { return it }
        synchronized(indexLock) {
            existingNames?.let { return it }
            val names = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
            dir.list()?.forEach { name ->
                if (name.endsWith(SUFFIX)) names.add(name)
            }
            existingNames = names
            return names
        }
    }

    fun read(key: String, ttlMs: Long, nowMs: Long): Stored? = try {
        val name = fileNameFor(key)
        val index = ensureIndex()
        if (name !in index) return null
        val file = File(dir, name)
        if (!file.isFile) {
            index.remove(name)
            null
        } else if (file.length() > maxBytes) {
            runCatching { file.delete() }
            index.remove(name)
            null
        } else {
            val bytes = file.readBytes()
            val text = if (bytes.size <= maxBytes) decodeUtf8Strict(bytes) else null
            if (text == null) {
                runCatching { file.delete() }
                index.remove(name)
                return null
            }
            val newline = text.indexOf('\n')
            val savedAt = if (newline > 0) text.substring(0, newline).toLongOrNull() else null
            val body = if (newline > 0) text.substring(newline + 1) else ""
            if (savedAt == null || nowMs - savedAt !in 0 until ttlMs || body.isEmpty()) {
                runCatching { file.delete() }
                index.remove(name)
                null
            } else Stored(body, savedAt)
        }
    } catch (_: Exception) {
        null
    }

    fun write(key: String, body: String, nowMs: Long) {
        if (body.isEmpty()) return
        val payload = encodeUtf8Strict("$nowMs\n$body") ?: return
        if (payload.size > maxBytes) return
        var temp: File? = null
        try {
            val name = fileNameFor(key)
            dir.mkdirs()
            temp = File.createTempFile("answer", ".tmp", dir)
            temp.writeBytes(payload)
            val target = File(dir, name).toPath()
            try {
                Files.move(temp.toPath(), target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temp.toPath(), target, StandardCopyOption.REPLACE_EXISTING)
            }
            val index = ensureIndex()
            index.add(name)
            if (index.size > maxEntries) {
                prune(index)
            }
        } catch (_: Exception) {
            temp?.delete()
        }
    }

    fun remove(key: String) {
        val name = fileNameFor(key)
        existingNames?.remove(name)
        runCatching { File(dir, name).delete() }
    }

    /** Everything saved, for when the user turns the feature off. */
    fun clear() {
        synchronized(indexLock) {
            existingNames?.clear()
        }
        dir.listFiles()?.forEach { it.delete() }
    }

    private fun prune(index: MutableSet<String>) {
        val files = dir.listFiles { file -> file.name.endsWith(SUFFIX) } ?: return
        if (files.size <= maxEntries) return
        val stamped = ArrayList<Pair<File, Long>>(files.size)
        for (file in files) {
            stamped.add(file to file.lastModified())
        }
        stamped.sortBy { it.second }
        val dropCount = stamped.size - maxEntries
        for (i in 0 until dropCount) {
            val file = stamped[i].first
            file.delete()
            index.remove(file.name)
        }
    }

    /**
     * Deletes every saved response older than [ttlMs] (by the time it was saved), every unreadable one, and any
     * temporary file a write left behind.
     */
    fun pruneExpired(ttlMs: Long, nowMs: Long) {
        val files = dir.listFiles() ?: return
        val surviving = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        for (file in files) {
            runCatching {
                if (!file.name.endsWith(SUFFIX)) {
                    if (file.name.endsWith(".tmp")) {
                        val ageMs = nowMs - file.lastModified()
                        if (ageMs >= TMP_MAX_AGE_MS || ageMs < -TMP_CLOCK_SKEW_MS) file.delete()
                    }
                    return@runCatching
                }
                if (file.length() > maxBytes) {
                    file.delete()
                    return@runCatching
                }
                val text = decodeUtf8Strict(file.readBytes())
                val newline = text?.indexOf('\n') ?: -1
                val savedAt = if (text != null && newline > 0) text.substring(0, newline).toLongOrNull() else null
                val hasBody = text != null && newline > 0 && newline + 1 < text.length
                if (savedAt == null || !hasBody || nowMs - savedAt !in 0 until ttlMs) {
                    file.delete()
                } else {
                    surviving.add(file.name)
                }
            }
        }
        synchronized(indexLock) {
            existingNames = surviving
        }
    }

    private fun decodeUtf8Strict(bytes: ByteArray): String? = try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (_: CharacterCodingException) {
        null
    }

    private fun encodeUtf8Strict(text: String): ByteArray? = try {
        val encoded = Charsets.UTF_8.newEncoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .encode(CharBuffer.wrap(text))
        ByteArray(encoded.remaining()).also { encoded.get(it) }
    } catch (_: CharacterCodingException) {
        null
    }

    private fun fileNameFor(key: String): String {
        val md = SHA256.get() ?: MessageDigest.getInstance("SHA-256")
        md.reset()
        val digest = md.digest(key.toByteArray(Charsets.UTF_8))
        val chars = CharArray(40 + SUFFIX.length)
        for (i in 0 until 20) {
            val b = digest[i].toInt() and 0xFF
            chars[i * 2] = HEX_CHARS[b ushr 4]
            chars[i * 2 + 1] = HEX_CHARS[b and 0x0F]
        }
        SUFFIX.toCharArray(chars, 40)
        return String(chars)
    }

    private companion object {
        const val SUFFIX = ".answer"
        const val TMP_MAX_AGE_MS = 60_000L
        const val TMP_CLOCK_SKEW_MS = 5_000L
        val HEX_CHARS = charArrayOf('0', '1', '2', '3', '4', '5', '6', '7', '8', '9', 'a', 'b', 'c', 'd', 'e', 'f')
        val SHA256 = object : ThreadLocal<MessageDigest>() {
            override fun initialValue(): MessageDigest = MessageDigest.getInstance("SHA-256")
        }
    }
}
