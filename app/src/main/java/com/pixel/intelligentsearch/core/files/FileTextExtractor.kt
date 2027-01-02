package com.pixel.intelligentsearch.core.files

import android.content.Context
import android.net.Uri
import android.util.Xml
import androidx.core.net.toUri
import com.pixel.intelligentsearch.core.data.FileItem
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.zip.Inflater
import java.util.zip.ZipException
import java.util.zip.ZipInputStream

/*
 * Pure-Kotlin, zero-native-lib document text extractor for Intelligent Search's FTS5 content index
 * and inline Quick Look text viewer by NG Designs.
 *
 * Extracts searchable page-aware text from:
 * 1. Plain text, Markdown, CSV, JSON, XML, YAML, logs, and source code files
 * 2. DOCX archives via bounded ZipInputStream + Android's built-in XmlPullParser (word/document.xml)
 * 3. PDF documents through Android's own PDF reader in an isolated process ([IsolatedPdfExtractor]) where the
 *    phone has it, else via FlateDecode Inflater + per-font /ToUnicode CMap + BT..ET operator parsing
 *
 * Strictly enforces compressed-input, cumulative-decompression, entry, and page ceilings so
 * malformed, encrypted, or zip-bomb files can never OOM or stall background indexing.
 */

data class ExtractedPage(
    val pageNumber: Int,
    val text: String
)

data class ExtractedDocument(
    val pages: List<ExtractedPage>,
    val truncated: Boolean = false
)

/** What reading one document came to, so the index knows which files are done and which are worth another try. */
sealed interface ExtractionResult {
    data class Text(val document: ExtractedDocument) : ExtractionResult
    /** Read, with no text in it. */
    data object Empty : ExtractionResult
    /** Encrypted, corrupt, a format not read, or over a safety limit: not worth another try until the file changes. */
    data object Unsupported : ExtractionResult
    /** The provider failed, timed out or memory ran out: worth another try later. */
    data object TransientFailure : ExtractionResult
}

object FileTextExtractor {

    const val MAX_INDEXABLE_BYTES: Long = 10L * 1024L * 1024L // 10 MB safety ceiling

    /** The largest PDF handed to Android's own PDF reader ([IsolatedPdfExtractor]), which reads it in place. */
    const val MAX_PDF_PLATFORM_BYTES: Long = 50L * 1024L * 1024L
    private const val MAX_PLAIN_READ_BYTES = 256 * 1024
    private const val MAX_DOCX_COMPRESSED_BYTES = 10L * 1024L * 1024L
    private const val MAX_DOCX_DECOMPRESSED_TOTAL_BYTES = 4L * 1024L * 1024L
    private const val MAX_DOCX_XML_BYTES = 1024 * 1024
    private const val MAX_PDF_READ_BYTES = 6 * 1024 * 1024
    private const val MAX_STREAM_INFLATE_BYTES = 512 * 1024
    private const val MAX_TOTAL_PDF_INFLATED_BYTES = 4 * 1024 * 1024
    private const val MAX_EXTRACTED_CHARS = 120_000
    private const val MAX_PREVIEW_CHARS = 32_000
    private const val MAX_PAGES = 64
    private const val PLAIN_CHUNK_CHARS = 3_600

    private val PLAIN_EXTENSIONS = setOf(
        "txt", "md", "markdown", "csv", "tsv", "json", "xml", "yaml", "yml",
        "log", "ini", "conf", "cfg", "properties", "kt", "kts", "java", "py",
        "js", "ts", "tsx", "jsx", "html", "htm", "css", "sql", "sh", "gradle", "toml"
    )

    private const val MIME_PDF = "application/pdf"
    private const val MIME_DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"

    private class ExtractionLimitExceededException : IOException("Extraction safety limit exceeded")

    /** InputStream wrapper enforcing a hard compressed-byte read cap and interruption check. */
    private class BoundedInputStream(
        input: InputStream,
        private val maxBytes: Long
    ) : FilterInputStream(input) {
        private var bytesRead = 0L

        override fun read(): Int {
            if (Thread.currentThread().isInterrupted) throw ExtractionLimitExceededException()
            if (bytesRead >= maxBytes) throw ExtractionLimitExceededException()
            val b = super.read()
            if (b >= 0) bytesRead++
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (Thread.currentThread().isInterrupted) throw ExtractionLimitExceededException()
            val remaining = maxBytes - bytesRead
            if (remaining <= 0L) throw ExtractionLimitExceededException()
            val toRead = minOf(len.toLong(), remaining).toInt()
            val n = super.read(b, off, toRead)
            if (n > 0) bytesRead += n
            return n
        }
    }

    /**
     * ZipInputStream subclass enforcing a cumulative decompressed-byte ceiling across ALL entries,
     * including internal `closeEntry()` skips of preceding non-matching entries (defeating ZIP bombs).
     */
    private class BoundedZipInputStream(
        input: InputStream,
        private val maxTotalDecompressedBytes: Long
    ) : ZipInputStream(input) {
        private var totalDecompressed = 0L

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (Thread.currentThread().isInterrupted) throw ExtractionLimitExceededException()
            val n = super.read(b, off, len)
            if (n > 0) {
                totalDecompressed += n
                if (totalDecompressed > maxTotalDecompressedBytes) {
                    throw ExtractionLimitExceededException()
                }
            }
            return n
        }
    }

    /** Whether [file] is a document format supported for on-device FTS5 text extraction. */
    fun isIndexable(file: FileItem): Boolean {
        val ext = file.name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val mime = file.mimeType.lowercase(Locale.ROOT)
        return isPdf(mime, ext) || isDocx(mime, ext) || isPlainText(mime, ext)
    }

    /** Whether [file] can be previewed inline inside the Quick Look sheet. */
    fun isQuickLookSupported(file: FileItem): Boolean {
        val ext = file.name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val mime = file.mimeType.lowercase(Locale.ROOT)
        return isPdf(mime, ext) ||
            isDocx(mime, ext) ||
            isPlainText(mime, ext) ||
            mime.startsWith("image/") ||
            ext in IMAGE_EXTENSIONS ||
            mime.startsWith("audio/") ||
            ext in AUDIO_EXTENSIONS
    }

    internal val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif")
    internal val AUDIO_EXTENSIONS = setOf("mp3", "m4a", "wav", "ogg", "opus", "aac", "flac")

    internal fun isPdf(mime: String, ext: String): Boolean =
        mime == MIME_PDF || ext == "pdf"

    /** Whether [file] is a PDF, by its MIME type or its `.pdf` name. */
    fun isPdfFile(file: FileItem): Boolean = isPdf(
        file.mimeType.lowercase(Locale.ROOT),
        file.name.substringAfterLast('.', "").lowercase(Locale.ROOT)
    )

    internal fun isDocx(mime: String, ext: String): Boolean =
        mime == MIME_DOCX || ext == "docx"

    internal fun isPlainText(mime: String, ext: String): Boolean =
        ext in PLAIN_EXTENSIONS ||
            mime.startsWith("text/") ||
            mime == "application/json" ||
            mime == "application/xml" ||
            mime == "application/javascript"

    /** Extracts page-chunked searchable text from [file] off the Main thread; null for anything but text. */
    fun extract(context: Context, file: FileItem): ExtractedDocument? =
        (extractResult(context, file) as? ExtractionResult.Text)?.document

    /**
     * Extracts page-chunked searchable text from [file] off the Main thread, telling a document with no text or one
     * that can't be read from a failure worth retrying.
     */
    fun extractResult(context: Context, file: FileItem): ExtractionResult {
        val ext = file.name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val mime = file.mimeType.lowercase(Locale.ROOT)
        val uri = runCatching { file.uri.toUri() }.getOrNull() ?: return ExtractionResult.Unsupported
        return try {
            when {
                isPdf(mime, ext) -> extractPdfResult(context, uri)
                isDocx(mime, ext) -> extractDocx(context, uri).toResult()
                isPlainText(mime, ext) -> extractPlainText(context, uri).toResult()
                else -> ExtractionResult.Unsupported
            }
        } catch (_: ExtractionLimitExceededException) {
            // Also thrown when the reading thread is interrupted, which is a stop, not a verdict on the file.
            if (Thread.currentThread().isInterrupted) ExtractionResult.TransientFailure else ExtractionResult.Unsupported
        } catch (_: ZipException) {
            ExtractionResult.Unsupported // before IOException, which it extends: a corrupt archive
        } catch (_: IOException) {
            ExtractionResult.TransientFailure
        } catch (_: SecurityException) {
            ExtractionResult.TransientFailure
        } catch (_: OutOfMemoryError) {
            ExtractionResult.TransientFailure
        } catch (_: Exception) {
            ExtractionResult.Unsupported // a parser choking on a malformed file
        }
    }

    private fun ExtractedDocument?.toResult(): ExtractionResult =
        if (this == null || pages.isEmpty()) ExtractionResult.Empty else ExtractionResult.Text(this)

    /**
     * A PDF through Android's own reader in an isolated process where the phone has one; the Kotlin parser below only
     * where it doesn't, so untrusted PDFs are never opened by native code in this app's own process.
     */
    private fun extractPdfResult(context: Context, uri: Uri): ExtractionResult =
        when (val platform = IsolatedPdfExtractor.extract(context, uri, MAX_PAGES, MAX_EXTRACTED_CHARS)) {
            is IsolatedPdfExtractor.Result.Text -> ExtractionResult.Text(platform.document)
            IsolatedPdfExtractor.Result.Empty -> ExtractionResult.Empty
            IsolatedPdfExtractor.Result.Unsupported -> ExtractionResult.Unsupported
            IsolatedPdfExtractor.Result.TransientFailure -> ExtractionResult.TransientFailure
            IsolatedPdfExtractor.Result.PlatformUnavailable -> extractPdfKotlin(context, uri)
        }

    /** Extracts a readable text preview (up to [MAX_PREVIEW_CHARS]) for Quick Look text/DOCX sheets. */
    fun extractPreviewText(context: Context, file: FileItem): String? {
        val ext = file.name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val mime = file.mimeType.lowercase(Locale.ROOT)
        val uri = runCatching { file.uri.toUri() }.getOrNull() ?: return null
        return runCatching {
            when {
                isPlainText(mime, ext) -> extractPlainTextRaw(context, uri, MAX_PREVIEW_CHARS)?.first
                isDocx(mime, ext) -> extractDocxRaw(context, uri, MAX_PREVIEW_CHARS)?.first
                isPdf(mime, ext) -> {
                    val doc = (extractPdfResult(context, uri) as? ExtractionResult.Text)?.document ?: return@runCatching null
                    if (doc.pages.isEmpty()) return@runCatching null
                    val sb = StringBuilder()
                    for (p in doc.pages) {
                        if (sb.isNotEmpty()) sb.append("\n\n")
                        val remaining = MAX_PREVIEW_CHARS - sb.length
                        if (remaining <= 0) break
                        if (p.text.length <= remaining) sb.append(p.text) else sb.append(p.text, 0, remaining)
                    }
                    sb.toString().trim().takeIf { it.isNotEmpty() }
                }
                else -> null
            }
        }.getOrNull()
    }

    // -------------------------------------------------------------------------
    // Plain text / Markdown / JSON / CSV / Code
    // -------------------------------------------------------------------------

    private fun extractPlainTextRaw(context: Context, uri: Uri, maxChars: Int): Pair<String, Boolean>? {
        val bytes = readCapped(context, uri, MAX_PLAIN_READ_BYTES)
        if (bytes.isEmpty() || looksBinary(bytes)) return null
        val text = String(bytes, StandardCharsets.UTF_8).replace("\r\n", "\n").replace('\r', '\n').trim()
        if (text.isEmpty()) return null
        val clipped = if (text.length > maxChars) text.substring(0, maxChars) else text
        val truncated = bytes.size >= MAX_PLAIN_READ_BYTES || text.length > maxChars
        return clipped to truncated
    }

    private fun extractPlainText(context: Context, uri: Uri): ExtractedDocument? {
        val (clipped, truncated) = extractPlainTextRaw(context, uri, MAX_EXTRACTED_CHARS) ?: return null
        val pages = chunkBySize(clipped, PLAIN_CHUNK_CHARS)
        return ExtractedDocument(pages = pages, truncated = truncated)
    }

    private fun looksBinary(bytes: ByteArray): Boolean {
        val sample = minOf(bytes.size, 512)
        var nonPrintable = 0
        for (i in 0 until sample) {
            val b = bytes[i].toInt() and 0xFF
            if (b == 0) return true
            if (b < 0x09 || (b in 0x0E..0x1F)) nonPrintable++
        }
        return sample > 32 && nonPrintable > sample / 8
    }

    // -------------------------------------------------------------------------
    // DOCX (Bounded ZIP word/document.xml via Android XmlPullParser)
    // -------------------------------------------------------------------------

    private fun extractDocxRaw(context: Context, uri: Uri, maxChars: Int): Pair<String, Boolean>? {
        var xmlTruncated = false
        // No stream is a provider failure, and going over the archive's limits throws: extractResult tells them apart.
        val stream = context.contentResolver.openInputStream(uri) ?: throw FileNotFoundException("No stream")
        val xmlBytes = stream.use { raw ->
            val boundedRaw = BoundedInputStream(raw, MAX_DOCX_COMPRESSED_BYTES)
            BoundedZipInputStream(boundedRaw, MAX_DOCX_DECOMPRESSED_TOTAL_BYTES).use { zis ->
                var entriesScanned = 0
                var found: ByteArray? = null
                while (entriesScanned < 128) {
                    if (Thread.currentThread().isInterrupted) return null
                    val entry = zis.nextEntry ?: break
                    entriesScanned++
                    if (entry.name.equals("word/document.xml", ignoreCase = true)) {
                        val bytes = readStreamCapped(zis, MAX_DOCX_XML_BYTES + 1)
                        if (bytes.size > MAX_DOCX_XML_BYTES) {
                            xmlTruncated = true
                            found = bytes.copyOf(MAX_DOCX_XML_BYTES)
                        } else {
                            found = bytes
                        }
                        break
                    }
                }
                found
            }
        } ?: return null

        val sb = StringBuilder(minOf(xmlBytes.size / 2, maxChars))
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        // Disable DTD/DOCDECL processing so crafted <!ENTITY> chains ("Billion Laughs") cannot OOM KXmlParser.
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
        parser.setInput(xmlBytes.inputStream(), "UTF-8")
        // Truncating large word/document.xml at 1 MB naturally ends mid-element; catch XmlPullParserException
        // cleanly so all paragraphs collected before the byte ceiling are preserved.
        try {
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT && sb.length < maxChars) {
                if (Thread.currentThread().isInterrupted) return null
                when (event) {
                    XmlPullParser.START_TAG -> {
                        val tag = parser.name.substringAfter(':')
                        when (tag) {
                            "t" -> {
                                val txt = parser.nextText()
                                if (txt.isNotEmpty()) {
                                    val room = maxChars - sb.length
                                    if (txt.length <= room) sb.append(txt) else sb.append(txt, 0, room)
                                }
                            }
                            "tab" -> sb.append(' ')
                            "br", "cr" -> sb.append('\n')
                        }
                    }
                    XmlPullParser.END_TAG -> {
                        val tag = parser.name.substringAfter(':')
                        if (tag == "p" && sb.isNotEmpty() && sb[sb.length - 1] != '\n') {
                            sb.append('\n')
                        }
                    }
                }
                event = parser.next()
            }
        } catch (_: XmlPullParserException) {
            xmlTruncated = true
        } catch (_: IOException) {
            xmlTruncated = true
        }
        val cleaned = sb.toString().trim()
        if (cleaned.isEmpty()) return null
        return cleaned to (xmlTruncated || sb.length >= maxChars)
    }

    private fun extractDocx(context: Context, uri: Uri): ExtractedDocument? {
        val (cleaned, truncated) = extractDocxRaw(context, uri, MAX_EXTRACTED_CHARS) ?: return null
        return ExtractedDocument(
            pages = chunkBySize(cleaned, PLAIN_CHUNK_CHARS),
            truncated = truncated
        )
    }

    // -------------------------------------------------------------------------
    // Pure-Kotlin Lightweight PDF Text Stream Extractor (Page-Aware + Per-Font ToUnicode)
    // -------------------------------------------------------------------------

    private val PDF_ENCRYPT_REGEX = Regex("/Encrypt\\s*(?:\\d{1,7}\\s+\\d{1,4}\\s+R|<<)")
    private val OBJ_HEADER_REGEX = Regex("(\\d{1,7})\\s+\\d{1,4}\\s+obj\\b")
    private val PAGE_OBJ_REGEX = Regex("/Type\\s*/Page\\b(?!s)")
    private val CONTENTS_SINGLE_REGEX = Regex("/Contents\\s+(\\d{1,7})\\s+\\d{1,4}\\s+R")
    private val CONTENTS_ARRAY_REGEX = Regex("/Contents\\s*\\[([^\\]]{1,512})\\]")
    private val REF_REGEX = Regex("(\\d{1,7})\\s+\\d{1,4}\\s+R")
    private val TO_UNICODE_REF_REGEX = Regex("/ToUnicode\\s+(\\d{1,7})\\s+\\d{1,4}\\s+R")
    private val FONT_DICT_REF_REGEX = Regex("/([A-Za-z0-9_+.-]{1,24})\\s+(\\d{1,7})\\s+\\d{1,4}\\s+R")
    private val OBJSTM_N_REGEX = Regex("/N\\s+(\\d{1,4})\\b")
    private val OBJSTM_FIRST_REGEX = Regex("/First\\s+(\\d{1,7})\\b")

    /** The Kotlin parser's verdict: text, nothing found, or a file it won't read (not a PDF, or encrypted). */
    private fun extractPdfKotlin(context: Context, uri: Uri): ExtractionResult {
        val raw = readCapped(context, uri, MAX_PDF_READ_BYTES)
        if (raw.size < 16 || !startsWithAscii(raw, "%PDF-")) return ExtractionResult.Unsupported
        if (PDF_ENCRYPT_REGEX.containsMatchIn(String(raw, StandardCharsets.ISO_8859_1))) return ExtractionResult.Unsupported
        return parsePdf(raw).toResult()
    }

    private fun parsePdf(raw: ByteArray): ExtractedDocument? {
        if (raw.size < 16 || !startsWithAscii(raw, "%PDF-")) return null
        // Latin-1 preserves 1:1 byte-to-char offsets so binary stream boundaries stay exact.
        val latin = String(raw, StandardCharsets.ISO_8859_1)

        // Never extract or index encrypted / password-protected PDFs (their streams and /Info strings are ciphertext).
        if (PDF_ENCRYPT_REGEX.containsMatchIn(latin)) return null

        // 1. Collect stream payloads, compressed /Type /ObjStm dictionaries & ToUnicode CMaps keyed by PDF object number,
        //    with a strict cumulative inflated-byte ceiling so multi-stream PDFs can never OOM.
        val objStreams = LinkedHashMap<Int, ByteArray>()
        val orderedStreams = ArrayList<Pair<Int, ByteArray>>()
        val cmapByObj = HashMap<Int, Map<Int, String>>()
        val objStmReconstructed = StringBuilder()
        val maxObjStmChars = MAX_TOTAL_PDF_INFLATED_BYTES / 2

        var pos = 0
        var streamCount = 0
        var totalInflatedBytes = 0
        var inflatedLimitReached = false
        while (pos < latin.length && streamCount < 512 && totalInflatedBytes < MAX_TOTAL_PDF_INFLATED_BYTES) {
            if (Thread.currentThread().isInterrupted) return null
            val streamIdx = latin.indexOf("stream", pos)
            if (streamIdx < 0) break
            val prevOk = streamIdx == 0 || latin[streamIdx - 1].isWhitespace() || latin[streamIdx - 1] == '>'
            var dataStart = streamIdx + 6
            if (dataStart < latin.length && latin[dataStart] == '\r') dataStart++
            val lfOk = dataStart < latin.length && latin[dataStart] == '\n'
            if (!prevOk || !lfOk) {
                pos = streamIdx + 6
                continue
            }
            dataStart++ // skip '\n'
            val endStreamIdx = latin.indexOf("endstream", dataStart)
            if (endStreamIdx < 0) break
            streamCount++

            // Clamp dictionary header strictly to the current PDF object (never cross a preceding endobj/endstream).
            val minHeaderStart = (streamIdx - 1024).coerceAtLeast(0)
            val prevEndObj = latin.lastIndexOf("endobj", streamIdx)
            val prevEndStream = latin.lastIndexOf("endstream", streamIdx)
            val boundary = maxOf(
                if (prevEndObj >= minHeaderStart) prevEndObj + 6 else minHeaderStart,
                if (prevEndStream >= minHeaderStart) prevEndStream + 9 else minHeaderStart
            )
            val header = latin.substring(boundary, streamIdx)
            val isImageOrFont = "/Subtype /Image" in header || "/Subtype/Image" in header ||
                "/Length1 " in header || "/Length1/" in header || "/FontFile" in header
            if (!isImageOrFont) {
                val objNum = parseObjectNumber(header)
                val isFlate = "/FlateDecode" in header || "/Fl " in header || "/Fl/" in header || "/Fl]" in header
                val isObjStm = "/Type /ObjStm" in header || "/Type/ObjStm" in header
                var dataEnd = endStreamIdx
                while (dataEnd > dataStart && (raw[dataEnd - 1] == '\n'.code.toByte() || raw[dataEnd - 1] == '\r'.code.toByte())) {
                    dataEnd--
                }
                val sliceLen = (dataEnd - dataStart).coerceAtLeast(0)
                val budgetLeft = MAX_TOTAL_PDF_INFLATED_BYTES - totalInflatedBytes
                val maxThisStream = minOf(MAX_STREAM_INFLATE_BYTES, budgetLeft)
                if (sliceLen in 1..MAX_STREAM_INFLATE_BYTES && maxThisStream > 0) {
                    val decoded = if (isFlate) {
                        inflateCapped(raw, dataStart, sliceLen, maxThisStream)
                    } else if (sliceLen <= maxThisStream) {
                        raw.copyOfRange(dataStart, dataEnd)
                    } else {
                        inflatedLimitReached = true
                        null
                    }
                    if (decoded != null && decoded.isNotEmpty()) {
                        totalInflatedBytes += decoded.size
                        if (totalInflatedBytes >= MAX_TOTAL_PDF_INFLATED_BYTES) inflatedLimitReached = true
                        val decodedStr = String(decoded, StandardCharsets.ISO_8859_1)
                        if (isObjStm && objStmReconstructed.length < maxObjStmChars) {
                            appendObjStmObjects(header, decodedStr, objStmReconstructed, maxObjStmChars)
                        } else if ("begincmap" in decodedStr || "beginbfchar" in decodedStr || "beginbfrange" in decodedStr) {
                            parseToUnicodeCMap(decodedStr)?.let { map ->
                                if (objNum > 0) cmapByObj[objNum] = map
                                else cmapByObj[-cmapByObj.size - 1] = map
                            }
                        } else if ("BT" in decodedStr && ("Tj" in decodedStr || "TJ" in decodedStr || "'" in decodedStr)) {
                            if (objNum > 0) objStreams[objNum] = decoded
                            orderedStreams.add(objNum to decoded)
                        }
                    }
                }
            }
            pos = endStreamIdx + 9
        }

        // Combine top-level objects with reconstructed PDF 1.5+ /ObjStm dictionaries for font/page resolution.
        val structureText = if (objStmReconstructed.isEmpty()) latin else "$latin\n$objStmReconstructed"

        // 2. Resolve per-font resource name -> ToUnicode CMap (/F1 -> fontObj -> /ToUnicode obj) so
        //    multi-font PDFs never clobber glyph IDs across subsetted fonts and standard WinAnsi fonts stay untouched.
        val fontNameToCMap = buildFontResourceCMaps(structureText, cmapByObj)
        val singleCMapFallback: Map<Int, String>? = if (cmapByObj.size == 1) cmapByObj.values.first() else null

        // 3. Map /Type /Page objects -> /Contents object refs preserving real 1-based page indices
        //    (including blank or scanned cover pages so matchedPage matches PdfRenderer 1:1).
        val pageStreamOrder = extractPageContentOrder(structureText, objStreams)
        val pages = ArrayList<ExtractedPage>()
        var totalChars = 0

        if (pageStreamOrder.any { it.isNotEmpty() }) {
            for ((idx, streamRefs) in pageStreamOrder.withIndex()) {
                if (pages.size >= MAX_PAGES || totalChars >= MAX_EXTRACTED_CHARS) break
                if (streamRefs.isEmpty()) continue
                val pageSb = StringBuilder()
                for (ref in streamRefs) {
                    val bytes = objStreams[ref] ?: continue
                    val chunk = parsePdfTextOperators(
                        content = String(bytes, StandardCharsets.ISO_8859_1),
                        fontCMaps = fontNameToCMap,
                        singleCMapFallback = singleCMapFallback
                    )
                    if (chunk.isNotEmpty()) {
                        if (pageSb.isNotEmpty()) pageSb.append('\n')
                        pageSb.append(chunk)
                    }
                }
                val txt = normalizeSpaces(pageSb.toString())
                if (txt.isNotEmpty()) {
                    val clipped = txt.take(MAX_EXTRACTED_CHARS - totalChars)
                    pages.add(ExtractedPage(pageNumber = idx + 1, text = clipped))
                    totalChars += clipped.length
                }
            }
        }

        // Fallback for linearized / compressed-XRef PDFs where /Type /Page dictionaries live inside /ObjStm
        if (pages.isEmpty() && orderedStreams.isNotEmpty()) {
            var pageIdx = 1
            for ((_, bytes) in orderedStreams) {
                if (pages.size >= MAX_PAGES || totalChars >= MAX_EXTRACTED_CHARS) break
                val txt = normalizeSpaces(
                    parsePdfTextOperators(
                        content = String(bytes, StandardCharsets.ISO_8859_1),
                        fontCMaps = fontNameToCMap,
                        singleCMapFallback = singleCMapFallback
                    )
                )
                if (txt.length >= 4) {
                    val clipped = txt.take(MAX_EXTRACTED_CHARS - totalChars)
                    pages.add(ExtractedPage(pageNumber = pageIdx++, text = clipped))
                    totalChars += clipped.length
                }
            }
        }

        // Also capture PDF Info metadata (/Title, /Subject) if body text was sparse (e.g. scanned PDF with title),
        // skipping truncated >=6 MB PDFs whose trailer/Encrypt dictionary may lie beyond MAX_PDF_READ_BYTES.
        if (pages.isEmpty() && (raw.size < MAX_PDF_READ_BYTES || "%%EOF" in latin || "trailer" in latin)) {
            val meta = extractPdfInfoMetadata(latin)
            if (meta.isNotBlank()) {
                pages.add(ExtractedPage(pageNumber = 1, text = meta))
            }
        }

        return if (pages.isEmpty()) null
        else ExtractedDocument(pages = pages, truncated = inflatedLimitReached || totalChars >= MAX_EXTRACTED_CHARS)
    }

    /**
     * Maps PDF font resource names (e.g. `"F1"`, `"TT0"`) to their specific `/ToUnicode` CMap by
     * joining `/Font << /F1 12 0 R ... >>` entries with font objects containing `/ToUnicode 15 0 R`.
     */
    private fun buildFontResourceCMaps(
        latin: String,
        cmapByObj: Map<Int, Map<Int, String>>
    ): Map<String, Map<Int, String>> {
        if (cmapByObj.isEmpty()) return emptyMap()
        // Step A: Find fontObjNum -> toUnicodeObjNum
        val fontObjToCMap = HashMap<Int, Map<Int, String>>()
        for (m in TO_UNICODE_REF_REGEX.findAll(latin)) {
            if (Thread.currentThread().isInterrupted) break
            val cmapObj = m.groupValues[1].toIntOrNull() ?: continue
            val map = cmapByObj[cmapObj] ?: continue
            val searchStart = (m.range.first - 1024).coerceAtLeast(0)
            // Only what lies just before counts, so only that is searched, not the whole file back to its start.
            val before = latin.substring(searchStart, m.range.first)
            val prevEndObj = before.lastIndexOf("endobj")
            val fontObj = parseObjectNumber(if (prevEndObj >= 0) before.substring(prevEndObj + 6) else before)
            if (fontObj > 0) fontObjToCMap[fontObj] = map
        }
        if (fontObjToCMap.isEmpty()) return emptyMap()

        // Step B: Find /Font << /Name fontObj 0 R ... >> (inline) AND /Font dictObj 0 R (indirect) bindings
        val nameToCMap = HashMap<String, Map<Int, String>>()
        val indirectFontDictObjs = HashSet<Int>()
        var pos = 0
        while (pos < latin.length && !Thread.currentThread().isInterrupted) {
            val idx = latin.indexOf("/Font", pos)
            if (idx < 0) break
            pos = idx + 5
            // Ensure "/Font" is a key name (not /FontDescriptor, /FontFile, /FontBBox, etc.)
            if (pos < latin.length && (latin[pos].isLetterOrDigit() || latin[pos] == '_')) continue
            var p = pos
            while (p < latin.length && latin[p].isWhitespace()) p++
            if (p + 1 < latin.length && latin[p] == '<' && latin[p + 1] == '<') {
                val dict = latin.substring(p + 2, (p + 2050).coerceAtMost(latin.length))
                val length = dict.indexOf(">>")
                if (length >= 0) {
                    parseFontDictBindings(dict.substring(0, length), fontObjToCMap, nameToCMap)
                    pos = p + 2 + length + 2
                }
            } else if (p < latin.length && latin[p].isDigit()) {
                val sliceEnd = (p + 24).coerceAtMost(latin.length)
                val refMatch = REF_REGEX.matchAt(latin, p) ?: REF_REGEX.find(latin.substring(p, sliceEnd))
                if (refMatch != null) {
                    refMatch.groupValues[1].toIntOrNull()?.let { indirectFontDictObjs.add(it) }
                }
            }
        }
        // Resolve any indirect `/Font N 0 R` resource dictionaries in a single O(N) pass over OBJ_HEADER_REGEX.
        if (indirectFontDictObjs.isNotEmpty()) {
            val remaining = HashSet<Int>(minOf(indirectFontDictObjs.size, 256))
            for (id in indirectFontDictObjs) {
                if (remaining.size >= 256) break
                remaining.add(id)
            }
            for (objMatch in OBJ_HEADER_REGEX.findAll(latin)) {
                if (remaining.isEmpty() || Thread.currentThread().isInterrupted) break
                val startIdx = objMatch.range.first
                if (startIdx > 0 && latin[startIdx - 1].isDigit()) continue
                val objNum = objMatch.groupValues[1].toIntOrNull() ?: continue
                if (!remaining.remove(objNum)) continue
                val searchEnd = (objMatch.range.last + 2048).coerceAtMost(latin.length)
                val objEnd = latin.indexOf("endobj", objMatch.range.last).let {
                    if (it in objMatch.range.last..searchEnd) it else searchEnd
                }
                val open = latin.indexOf("<<", objMatch.range.last)
                if (open in objMatch.range.last until objEnd) {
                    val close = latin.indexOf(">>", open + 2)
                    if (close in (open + 2)..objEnd) {
                        parseFontDictBindings(latin.substring(open + 2, close), fontObjToCMap, nameToCMap)
                    }
                }
            }
        }
        return nameToCMap
    }

    /**
     * Unpacks ISO 32000-1 §7.5.7 compressed `/Type /ObjStm` objects into synthetic `N 0 obj ... endobj`
     * blocks so PDF 1.5+ `/Font` and `/Type /Page` dictionaries resolve cleanly.
     */
    private fun appendObjStmObjects(
        header: String,
        decodedStr: String,
        out: StringBuilder,
        maxChars: Int
    ) {
        val count = OBJSTM_N_REGEX.find(header)?.groupValues?.get(1)?.toIntOrNull() ?: return
        val first = OBJSTM_FIRST_REGEX.find(header)?.groupValues?.get(1)?.toIntOrNull() ?: return
        if (count !in 1..1024 || first !in 1..decodedStr.length) return
        val indexTokens = decodedStr.substring(0, first).trim().split(Regex("\\s+"))
        if (indexTokens.size < count * 2) return
        val entries = ArrayList<Pair<Int, Int>>(count)
        for (i in 0 until count) {
            val objNum = indexTokens[i * 2].toIntOrNull() ?: return
            val relOffset = indexTokens[i * 2 + 1].toIntOrNull() ?: return
            if (objNum <= 0 || relOffset < 0 || first + relOffset > decodedStr.length) return
            entries.add(objNum to (first + relOffset))
        }
        for (i in entries.indices) {
            if (out.length >= maxChars) break
            val (objNum, start) = entries[i]
            val end = if (i + 1 < entries.size) entries[i + 1].second else decodedStr.length
            if (end <= start || end > decodedStr.length) continue
            val body = decodedStr.substring(start, end)
            // Keep only objects relevant to font/page/ToUnicode structure to stay compact and fast.
            if ("/Font" !in body && "/ToUnicode" !in body && "/Page" !in body && "/Contents" !in body) continue
            val needed = body.length + 24
            if (out.length + needed > maxChars) break
            out.append(objNum).append(" 0 obj\n").append(body).append("\nendobj\n")
        }
    }

    private fun parseFontDictBindings(
        dictBody: String,
        fontObjToCMap: Map<Int, Map<Int, String>>,
        out: MutableMap<String, Map<Int, String>>
    ) {
        for (entry in FONT_DICT_REF_REGEX.findAll(dictBody)) {
            val name = entry.groupValues[1]
            val refObj = entry.groupValues[2].toIntOrNull() ?: continue
            val map = fontObjToCMap[refObj]
            if (map != null && name !in out) {
                out[name] = map
            }
        }
    }

    private fun isPdfDelimiterOrWs(ch: Char): Boolean =
        ch.isWhitespace() || ch in "()<>[]{}/%"

    private fun parseObjectNumber(headerSlice: String): Int {
        var last = -1
        for (m in OBJ_HEADER_REGEX.findAll(headerSlice)) {
            last = m.groupValues[1].toIntOrNull() ?: last
        }
        return last
    }

    private fun extractPageContentOrder(latin: String, objStreams: Map<Int, ByteArray>): List<List<Int>> {
        if (objStreams.isEmpty()) return emptyList()
        val result = ArrayList<List<Int>>()
        for (m in PAGE_OBJ_REGEX.findAll(latin)) {
            if (result.size >= MAX_PAGES) break
            val minStart = (m.range.first - 512).coerceAtLeast(0)
            val prevEndObj = latin.lastIndexOf("endobj", m.range.first)
            val start = if (prevEndObj >= minStart) prevEndObj + 6 else minStart
            val end = (m.range.last + 700).coerceAtMost(latin.length)
            val window = latin.substring(start, end)
            val objEnd = window.indexOf("endobj", (m.range.first - start).coerceAtLeast(0))
            val scope = if (objEnd > 0) window.substring(0, objEnd) else window
            val refs = ArrayList<Int>()
            val single = CONTENTS_SINGLE_REGEX.find(scope)
            if (single != null) {
                single.groupValues[1].toIntOrNull()?.takeIf { it in objStreams }?.let(refs::add)
            } else {
                val arr = CONTENTS_ARRAY_REGEX.find(scope)
                if (arr != null) {
                    for (r in REF_REGEX.findAll(arr.groupValues[1])) {
                        r.groupValues[1].toIntOrNull()?.takeIf { it in objStreams }?.let(refs::add)
                    }
                }
            }
            // Always append a slot per /Type /Page (even if empty, e.g. image-only cover page)
            // so 1-based pageNumber never drifts ahead of PdfRenderer page indices.
            result.add(refs)
        }
        return result
    }

    private fun parseToUnicodeCMap(cmap: String): Map<Int, String>? {
        val map = HashMap<Int, String>(128)
        val bfCharRegex = Regex("<([0-9A-Fa-f]{2,4})>\\s*<([0-9A-Fa-f]{2,16})>")
        var pos = 0
        while (pos < cmap.length) {
            val s = cmap.indexOf("beginbfchar", pos)
            if (s < 0) break
            val e = cmap.indexOf("endbfchar", s)
            if (e < 0) break
            for (m in bfCharRegex.findAll(cmap.substring(s + 11, e))) {
                val code = m.groupValues[1].toIntOrNull(16) ?: continue
                val decoded = decodeUtf16Hex(m.groupValues[2])
                if (decoded.isNotEmpty()) map[code] = decoded
            }
            pos = e + 9
        }
        val bfRangeRegex = Regex("<([0-9A-Fa-f]{2,4})>\\s*<([0-9A-Fa-f]{2,4})>\\s*<([0-9A-Fa-f]{2,8})>")
        pos = 0
        while (pos < cmap.length) {
            val s = cmap.indexOf("beginbfrange", pos)
            if (s < 0) break
            val e = cmap.indexOf("endbfrange", s)
            if (e < 0) break
            for (m in bfRangeRegex.findAll(cmap.substring(s + 12, e))) {
                val startCode = m.groupValues[1].toIntOrNull(16) ?: continue
                val endCode = m.groupValues[2].toIntOrNull(16) ?: continue
                val dstStart = m.groupValues[3].toIntOrNull(16) ?: continue
                val span = (endCode - startCode).coerceIn(0, 256)
                for (i in 0..span) {
                    val cp = dstStart + i
                    if (cp in 0x20..0xFFFF) map[startCode + i] = cp.toChar().toString()
                }
            }
            pos = e + 10
        }
        return map.takeIf { it.isNotEmpty() }
    }

    private fun decodeUtf16Hex(hex: String): String {
        if (hex.length < 2) return ""
        val sb = StringBuilder(hex.length / 4 + 1)
        if (hex.length % 4 == 0) {
            var i = 0
            while (i + 4 <= hex.length) {
                val cp = hex.substring(i, i + 4).toIntOrNull(16) ?: 0
                if (cp >= 0x20 && cp != 0xFEFF) sb.append(cp.toChar())
                i += 4
            }
        } else {
            var i = 0
            while (i + 2 <= hex.length) {
                val cp = hex.substring(i, i + 2).toIntOrNull(16) ?: 0
                if (cp >= 0x20) sb.append(cp.toChar())
                i += 2
            }
        }
        return sb.toString()
    }

    private fun parsePdfTextOperators(
        content: String,
        fontCMaps: Map<String, Map<Int, String>>,
        singleCMapFallback: Map<Int, String>?
    ): String {
        val out = StringBuilder(minOf(content.length / 2, 16_384))
        var i = 0
        val n = content.length
        var inText = false
        var dictDepth = 0
        var lastFontName: String? = null
        var activeFontCMap: Map<Int, String> = emptyMap()

        while (i < n && out.length < 32_000) {
            val ch = content[i]
            if (!inText) {
                // Track /Name and Tf outside BT..ET too (ISO 32000-1 §9.3 allows setting text font before BT).
                if (ch == '/') {
                    val nameStart = i + 1
                    var j = nameStart
                    while (j < n && !isPdfDelimiterOrWs(content[j])) j++
                    if (j > nameStart) lastFontName = content.substring(nameStart, j)
                    i = j
                    continue
                }
                if (ch == 'T' && i + 1 < n && content[i + 1] == 'f' &&
                    (i == 0 || isPdfDelimiterOrWs(content[i - 1])) &&
                    (i + 2 >= n || isPdfDelimiterOrWs(content[i + 2]))
                ) {
                    val name = lastFontName
                    activeFontCMap = if (name != null) fontCMaps[name].orEmpty() else emptyMap()
                    i += 2
                    continue
                }
                if (ch == 'B' && i + 1 < n && content[i + 1] == 'T' &&
                    (i == 0 || isPdfDelimiterOrWs(content[i - 1])) &&
                    (i + 2 >= n || isPdfDelimiterOrWs(content[i + 2]))
                ) {
                    inText = true
                    dictDepth = 0
                    i += 2
                    continue
                }
                i++
                continue
            }

            // Inside BT ... ET block
            if (dictDepth > 0) {
                if (ch == '<' && i + 1 < n && content[i + 1] == '<') {
                    dictDepth++
                    i += 2
                } else if (ch == '>' && i + 1 < n && content[i + 1] == '>') {
                    dictDepth--
                    i += 2
                } else if (ch == '(') {
                    // Skip literal strings inside tagged-PDF marked-content property dictionaries (/Lang (en-US))
                    i = readPdfLiteralString(content, i, maxChars = 1024).second
                } else {
                    i++
                }
                continue
            }

            if (ch == 'E' && i + 1 < n && content[i + 1] == 'T' &&
                (i == 0 || isPdfDelimiterOrWs(content[i - 1])) &&
                (i + 2 >= n || isPdfDelimiterOrWs(content[i + 2]))
            ) {
                inText = false
                if (out.isNotEmpty() && out[out.length - 1] != '\n') out.append('\n')
                i += 2
                continue
            }

            when (ch) {
                '/' -> {
                    // Capture PDF name tokens so `/F1 12 Tf` switches the active font's ToUnicode CMap.
                    val nameStart = i + 1
                    var j = nameStart
                    while (j < n && !isPdfDelimiterOrWs(content[j])) j++
                    if (j > nameStart) lastFontName = content.substring(nameStart, j)
                    i = j
                }
                '(' -> {
                    val parsed = readPdfLiteralString(content, i, maxChars = 4096)
                    i = parsed.second
                    // Apply ONLY the active font's explicit ToUnicode CMap; standard WinAnsi fonts use emptyMap().
                    appendPdfDecoded(out, parsed.first, activeFontCMap)
                }
                '<' -> {
                    if (i + 1 < n && content[i + 1] == '<') {
                        dictDepth = 1
                        i += 2
                    } else {
                        val end = content.indexOf('>', i + 1)
                        if (end > i) {
                            val hex = content.substring(i + 1, end)
                            val hexCMap = activeFontCMap.ifEmpty { singleCMapFallback.orEmpty() }
                            appendPdfHexDecoded(out, hex, hexCMap)
                            i = end + 1
                        } else {
                            i++
                        }
                    }
                }
                '[' -> {
                    // TJ array: strings & kerning numbers (large negative kerning inserts a word space!)
                    i++
                    while (i < n && content[i] != ']') {
                        when (content[i]) {
                            '(' -> {
                                val parsed = readPdfLiteralString(content, i, maxChars = 4096)
                                i = parsed.second
                                appendPdfDecoded(out, parsed.first, activeFontCMap)
                            }
                            '<' -> {
                                val end = content.indexOf('>', i + 1)
                                if (end > i) {
                                    val hexCMap = activeFontCMap.ifEmpty { singleCMapFallback.orEmpty() }
                                    appendPdfHexDecoded(out, content.substring(i + 1, end), hexCMap)
                                    i = end + 1
                                } else {
                                    i++
                                }
                            }
                            '-', in '0'..'9' -> {
                                val numStart = i
                                if (content[i] == '-') i++
                                while (i < n && (content[i].isDigit() || content[i] == '.')) i++
                                val kern = content.substring(numStart, i).toFloatOrNull() ?: 0f
                                if (kern <= -160f && out.isNotEmpty() && !out[out.length - 1].isWhitespace()) {
                                    out.append(' ')
                                }
                            }
                            else -> i++
                        }
                    }
                    if (i < n && content[i] == ']') i++
                }
                'T' -> {
                    if (i + 1 < n && content[i + 1] == 'f' &&
                        (i == 0 || isPdfDelimiterOrWs(content[i - 1])) &&
                        (i + 2 >= n || isPdfDelimiterOrWs(content[i + 2]))
                    ) {
                        val name = lastFontName
                        activeFontCMap = if (name != null) fontCMaps[name].orEmpty() else emptyMap()
                        i += 2
                    } else if (i + 1 < n &&
                        (content[i + 1] == 'd' || content[i + 1] == 'D' || content[i + 1] == '*' || content[i + 1] == 'm') &&
                        (i == 0 || isPdfDelimiterOrWs(content[i - 1])) &&
                        (i + 2 >= n || isPdfDelimiterOrWs(content[i + 2]))
                    ) {
                        if (out.isNotEmpty() && !out[out.length - 1].isWhitespace()) out.append(' ')
                        i += 2
                    } else {
                        i++
                    }
                }
                '\'' -> {
                    if (out.isNotEmpty() && out[out.length - 1] != '\n') out.append('\n')
                    i++
                }
                else -> i++
            }
        }
        return out.toString()
    }

    private fun readPdfLiteralString(src: String, openParenIdx: Int, maxChars: Int = 4096): Pair<String, Int> {
        val sb = StringBuilder()
        var i = openParenIdx + 1
        val n = src.length
        var depth = 1
        while (i < n && depth > 0) {
            val c = src[i]
            if (c == '\\' && i + 1 < n) {
                val next = src[i + 1]
                when (next) {
                    'n' -> { if (sb.length < maxChars) sb.append('\n'); i += 2 }
                    'r' -> { if (sb.length < maxChars) sb.append('\r'); i += 2 }
                    't' -> { if (sb.length < maxChars) sb.append('\t'); i += 2 }
                    'b' -> { if (sb.length < maxChars) sb.append(' '); i += 2 }
                    'f' -> { if (sb.length < maxChars) sb.append(' '); i += 2 }
                    '(', ')', '\\' -> { if (sb.length < maxChars) sb.append(next); i += 2 }
                    '\r' -> { i += if (i + 2 < n && src[i + 2] == '\n') 3 else 2 }
                    '\n' -> { i += 2 }
                    in '0'..'7' -> {
                        var oct = 0
                        var digits = 0
                        var j = i + 1
                        while (j < n && digits < 3 && src[j] in '0'..'7') {
                            oct = oct * 8 + (src[j] - '0')
                            j++
                            digits++
                        }
                        if (sb.length < maxChars) sb.append((oct and 0xFF).toChar())
                        i = j
                    }
                    else -> { if (sb.length < maxChars) sb.append(next); i += 2 }
                }
            } else if (c == '(') {
                depth++
                if (sb.length < maxChars) sb.append(c)
                i++
            } else if (c == ')') {
                depth--
                if (depth > 0 && sb.length < maxChars) sb.append(c)
                i++
            } else {
                if (sb.length < maxChars) sb.append(c)
                i++
            }
            if (sb.length >= maxChars && i - openParenIdx > maxChars * 2) break
        }
        return sb.toString() to i
    }

    private fun appendPdfDecoded(out: StringBuilder, raw: String, cmap: Map<Int, String>) {
        if (raw.isEmpty()) return
        // UTF-16BE BOM check
        if (raw.length >= 2 && raw[0].code == 0xFE && raw[1].code == 0xFF) {
            var i = 2
            while (i + 1 < raw.length) {
                val ch = ((raw[i].code and 0xFF) shl 8) or (raw[i + 1].code and 0xFF)
                if (ch >= 0x20 && ch != 0xFEFF) out.append(ch.toChar())
                i += 2
            }
            return
        }
        for (ch in raw) {
            val code = ch.code and 0xFF
            val mapped = cmap[code]
            if (mapped != null) {
                out.append(mapped)
            } else if (code in 0x20..0x7E || code >= 0xA0) {
                out.append(ch)
            } else if (ch == '\n' || ch == '\t') {
                out.append(' ')
            }
        }
    }

    private fun appendPdfHexDecoded(out: StringBuilder, rawHex: String, cmap: Map<Int, String>) {
        val hex = buildString(rawHex.length) {
            for (c in rawHex) if (c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F') append(c)
        }
        if (hex.length < 2) return
        // UTF-16BE BOM (<FEFF...>) takes precedence over CMap or single-byte fallback
        if (hex.length >= 8 && hex.length % 4 == 0 && hex.startsWith("FEFF", ignoreCase = true)) {
            var i = 4
            while (i + 4 <= hex.length) {
                val cp = hex.substring(i, i + 4).toIntOrNull(16) ?: 0
                if (cp >= 0x20 && cp != 0xFEFF) out.append(cp.toChar())
                i += 4
            }
            return
        }
        // Try 2-byte CID CMap decoding first when a font CMap is available and stride is 4 hex chars
        if (cmap.isNotEmpty() && hex.length % 4 == 0) {
            var matched = 0
            val tmp = StringBuilder(hex.length / 4)
            var i = 0
            while (i + 4 <= hex.length) {
                val code = hex.substring(i, i + 4).toIntOrNull(16) ?: 0
                val m = cmap[code]
                if (m != null) {
                    tmp.append(m)
                    matched++
                } else if (code in 0x20..0x7E) {
                    tmp.append(code.toChar())
                }
                i += 4
            }
            if (matched > 0) {
                out.append(tmp)
                return
            }
        }
        // Single-byte hex codes
        var i = 0
        while (i + 2 <= hex.length) {
            val code = hex.substring(i, i + 2).toIntOrNull(16) ?: 0
            val m = cmap[code]
            if (m != null) {
                out.append(m)
            } else if (code in 0x20..0x7E || code >= 0xA0) {
                out.append(code.toChar())
            }
            i += 2
        }
    }

    private fun extractPdfInfoMetadata(latin: String): String {
        val parts = ArrayList<String>(2)
        for (key in arrayOf("/Title", "/Subject")) {
            val idx = latin.indexOf(key)
            if (idx < 0) continue
            var p = idx + key.length
            while (p < latin.length && latin[p].isWhitespace()) p++
            if (p < latin.length && latin[p] == '(') {
                val rawLit = readPdfLiteralString(latin, p, maxChars = 512).first
                val sb = StringBuilder(rawLit.length)
                appendPdfDecoded(sb, rawLit, emptyMap())
                val txt = normalizeSpaces(sb.toString())
                if (txt.isNotEmpty()) parts.add(txt)
            } else if (p < latin.length && latin[p] == '<' && (p + 1 >= latin.length || latin[p + 1] != '<')) {
                val end = latin.indexOf('>', p + 1)
                if (end > p && end - p <= 1024) {
                    val sb = StringBuilder()
                    appendPdfHexDecoded(sb, latin.substring(p + 1, end), emptyMap())
                    val txt = normalizeSpaces(sb.toString())
                    if (txt.isNotEmpty()) parts.add(txt)
                }
            }
        }
        return parts.joinToString(" · ")
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private fun inflateCapped(src: ByteArray, offset: Int, length: Int, maxOut: Int): ByteArray? {
        val inflater = Inflater()
        return try {
            inflater.setInput(src, offset, length)
            val baos = ByteArrayOutputStream(minOf(length * 2, maxOut))
            val buf = ByteArray(8192)
            while (!inflater.finished() && baos.size() < maxOut) {
                if (Thread.currentThread().isInterrupted) return null
                val count = inflater.inflate(buf)
                if (count > 0) {
                    val take = minOf(count, maxOut - baos.size())
                    baos.write(buf, 0, take)
                } else if (inflater.needsInput() || inflater.needsDictionary()) {
                    break
                }
            }
            baos.toByteArray()
        } catch (_: Exception) {
            null
        } finally {
            inflater.end()
        }
    }

    /** The first [maxBytes] of [uri]; a provider that hands out no stream is a failure worth retrying. */
    private fun readCapped(context: Context, uri: Uri, maxBytes: Int): ByteArray =
        context.contentResolver.openInputStream(uri)?.use { stream ->
            readStreamCapped(stream, maxBytes)
        } ?: throw FileNotFoundException("No stream")

    private fun readStreamCapped(stream: InputStream, maxBytes: Int): ByteArray {
        val baos = ByteArrayOutputStream(minOf(16_384, maxBytes))
        val buf = ByteArray(8192)
        var total = 0
        while (total < maxBytes) {
            if (Thread.currentThread().isInterrupted) break
            val n = stream.read(buf, 0, minOf(buf.size, maxBytes - total))
            if (n <= 0) break
            baos.write(buf, 0, n)
            total += n
        }
        return baos.toByteArray()
    }

    private fun startsWithAscii(bytes: ByteArray, prefix: String): Boolean {
        if (bytes.size < prefix.length) return false
        for (i in prefix.indices) {
            if (bytes[i].toInt().toChar() != prefix[i]) return false
        }
        return true
    }

    internal fun normalizeSpaces(text: String): String {
        val sb = StringBuilder(text.length)
        var prevSpace = false
        for (ch in text) {
            when {
                ch == '\n' -> {
                    if (sb.isNotEmpty() && sb[sb.length - 1] != '\n') sb.append('\n')
                    prevSpace = false
                }
                ch.isWhitespace() -> {
                    if (sb.isNotEmpty() && !prevSpace && sb[sb.length - 1] != '\n') {
                        sb.append(' ')
                        prevSpace = true
                    }
                }
                else -> {
                    sb.append(ch)
                    prevSpace = false
                }
            }
        }
        return sb.toString().trim()
    }

    private fun chunkBySize(text: String, chunkChars: Int): List<ExtractedPage> {
        if (text.length <= chunkChars) return listOf(ExtractedPage(1, text))
        val pages = ArrayList<ExtractedPage>()
        var start = 0
        var idx = 1
        while (start < text.length && pages.size < MAX_PAGES) {
            var end = minOf(start + chunkChars, text.length)
            if (end < text.length) {
                val brk = text.lastIndexOf('\n', end)
                if (brk > start + chunkChars / 2) end = brk
                else {
                    val sp = text.lastIndexOf(' ', end)
                    if (sp > start + chunkChars / 2) end = sp
                }
            }
            val slice = text.substring(start, end).trim()
            if (slice.isNotEmpty()) pages.add(ExtractedPage(idx++, slice))
            start = if (end <= start) start + chunkChars else end
            while (start < text.length && text[start].isWhitespace()) start++
        }
        return pages
    }
}
