package com.pixel.intelligentsearch.feature.search

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.graphics.ImageDecoder
import android.graphics.pdf.PdfRenderer
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.ParcelFileDescriptor
import android.util.LruCache
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.createBitmap
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.pixel.intelligentsearch.core.data.FileItem
import com.pixel.intelligentsearch.core.files.FileContentIndex
import com.pixel.intelligentsearch.core.files.FileTextExtractor
import com.pixel.intelligentsearch.core.system.launchSafeIntent
import com.pixel.intelligentsearch.core.ui.copyAnswerText
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import com.pixel.intelligentsearch.feature.search.today.DialPillButton
import com.pixel.intelligentsearch.feature.settings.bouncyClickable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/*
 * Inline Quick Look Drawer for Intelligent Search Overlay by NG Designs.
 *
 * Previews user-granted files directly inside the Search Overlay without launching external apps:
 * - PDF: Android PdfRenderer serialized behind a Mutex with deferred NonCancellable IO teardown,
 *   bounded 3-page LRU cache, matched FTS5 page jump, Prev/Next steppers, slider, and bounded pinch-zoom.
 * - Image: Off-Main ImageDecoder with automatic EXIF orientation & 1600px target cap + bounded pinch-zoom.
 * - Text / Markdown / JSON / CSV / DOCX: Off-Main extracted preview & off-Main highlight spans with
 *   SelectionContainer and 1-tap Copy.
 * - Audio: Off-Main MediaPlayer setup with USAGE_MEDIA AudioAttributes, AudioFocusRequest handling,
 *   conflict-free scrubbing, and guaranteed stop/release on ON_STOP and sheet dismissal.
 * - Footer: 1-tap Open in App and 1-tap Share (using Android 18-safe chooser ClipData).
 */

private enum class QuickLookMode { PDF, IMAGE, TEXT, AUDIO, UNSUPPORTED }

private fun resolveQuickLookMode(file: FileItem): QuickLookMode {
    val ext = file.name.substringAfterLast('.', "").lowercase(Locale.ROOT)
    val mime = file.mimeType.lowercase(Locale.ROOT)
    return when {
        FileTextExtractor.isPdf(mime, ext) -> QuickLookMode.PDF
        mime.startsWith("image/") || ext in FileTextExtractor.IMAGE_EXTENSIONS -> QuickLookMode.IMAGE
        mime.startsWith("audio/") || ext in FileTextExtractor.AUDIO_EXTENSIONS -> QuickLookMode.AUDIO
        FileTextExtractor.isDocx(mime, ext) || FileTextExtractor.isPlainText(mime, ext) -> QuickLookMode.TEXT
        else -> QuickLookMode.UNSUPPORTED
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun OverlayQuickLookSheet(
    file: FileItem,
    highlightQuery: String,
    prefs: SharedPreferences,
    onDismiss: () -> Unit,
    onCopiedText: (String) -> Unit = {},
    onRecordOpened: () -> Unit = {},
    onOpenInApp: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
    )
    val mode = remember(file.uri, file.mimeType) { resolveQuickLookMode(file) }
    var copiedSnippet by remember(file.uri) { mutableStateOf(false) }

    LaunchedEffect(copiedSnippet) {
        if (copiedSnippet) {
            delay(1_800L)
            copiedSnippet = false
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        sheetMaxWidth = 640.dp,
        containerColor = scheme.surfaceContainerHigh,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 18.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                val badgeIcon = when (mode) {
                    QuickLookMode.PDF -> Symbols.Outlined.PictureAsPdf
                    QuickLookMode.IMAGE -> Symbols.Outlined.Image
                    QuickLookMode.AUDIO -> Symbols.Outlined.AudioFile
                    QuickLookMode.TEXT, QuickLookMode.UNSUPPORTED -> Symbols.Outlined.Description
                }
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(scheme.primaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(badgeIcon, contentDescription = null, tint = scheme.onPrimaryContainer, modifier = Modifier.size(20.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = file.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = scheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val subtitle = buildString {
                        append(fileLocationLabel(file))
                        if (file.matchedPage > 0) append(" · Matched on page ${file.matchedPage}")
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .bouncyClickable(shape = RoundedCornerShape(16.dp), role = Role.Button, onClick = onDismiss)
                        .semantics { contentDescription = "Close Quick Look" },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Symbols.Filled.Close, contentDescription = null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                }
            }

            // Inline Preview Stage
            when (mode) {
                QuickLookMode.PDF -> PdfQuickLookBody(file = file)
                QuickLookMode.IMAGE -> ImageQuickLookBody(file = file)
                QuickLookMode.TEXT -> TextQuickLookBody(
                    file = file,
                    highlightQuery = highlightQuery,
                    onCopiedText = onCopiedText
                )
                QuickLookMode.AUDIO -> AudioQuickLookBody(file = file)
                QuickLookMode.UNSUPPORTED -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(120.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(scheme.surfaceContainerLow),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Preview unavailable for this file type.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = scheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Unified 1-tap footer actions
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                DialPillButton(
                    label = "Open in App",
                    icon = Symbols.AutoMirrored.Outlined.OpenInNew,
                    emphasized = true
                ) {
                    if (onOpenInApp != null) {
                        onOpenInApp()
                    } else {
                        onRecordOpened()
                        onDismiss()
                        openFileResult(context, prefs, file)
                    }
                }
                DialPillButton(
                    label = "Share",
                    icon = Symbols.Outlined.Share
                ) {
                    onRecordOpened()
                    shareGrantedFile(context, file)
                }
                val snippet = file.contentSnippet
                if (!snippet.isNullOrBlank()) {
                    DialPillButton(
                        label = if (copiedSnippet) "Copied" else "Copy Match",
                        icon = if (copiedSnippet) Symbols.Filled.Check else Symbols.Filled.ContentCopy
                    ) {
                        val plain = snippet
                            .replace(FileContentIndex.SNIPPET_MARK_START.toString(), "")
                            .replace(FileContentIndex.SNIPPET_MARK_END.toString(), "")
                        if (copyAnswerText(context, plain, "Matched Passage")) {
                            onCopiedText(plain)
                            copiedSnippet = true
                        }
                    }
                }
            }
        }
    }
}

private fun shareGrantedFile(context: Context, file: FileItem) {
    val chooser = runCatching {
        shareFileIntent(file).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }.getOrNull()
    if (chooser == null || !launchSafeIntent(context, chooser)) {
        Toast.makeText(context, "Couldn't share ${file.name}.", Toast.LENGTH_SHORT).show()
    }
}

/**
 * Shared pinch-to-zoom + bounded pan modifier that ONLY consumes pointer events during multi-touch
 * pinch gestures or when already zoomed in (`zoom > 1.02f`), allowing 1-finger vertical drags at
 * 1× zoom to pass cleanly through to [ModalBottomSheet] drag-to-dismiss.
 */
private fun Modifier.sheetFriendlyPinchZoom(
    key1: Any?,
    key2: Any? = Unit,
    maxZoom: Float,
    getZoom: () -> Float,
    getPan: () -> Offset,
    getStageSize: () -> IntSize,
    onTransform: (zoom: Float, pan: Offset) -> Unit
): Modifier = pointerInput(key1, key2) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false)
        var pastTouchSlop = false
        var zoomAccum = 1f
        var panAccum = Offset.Zero
        val touchSlop = viewConfiguration.touchSlop
        do {
            val event = awaitPointerEvent()
            val pressedCount = event.changes.count { it.pressed }
            val currentZoom = getZoom()
            val activeTransform = pressedCount > 1 || currentZoom > 1.02f
            if (!activeTransform) continue

            val zoomChange = event.calculateZoom()
            val panChange = event.calculatePan()
            if (!pastTouchSlop) {
                zoomAccum *= zoomChange
                panAccum += panChange
                val centroidSize = event.calculateCentroidSize(useCurrent = false)
                val zoomMotion = abs(1f - zoomAccum) * centroidSize
                val panMotion = panAccum.getDistance()
                if (zoomMotion > touchSlop || panMotion > touchSlop || pressedCount > 1) {
                    pastTouchSlop = true
                }
            }
            if (pastTouchSlop) {
                val nextZoom = (currentZoom * zoomChange).coerceIn(1f, maxZoom)
                val nextPan = if (nextZoom <= 1.02f) {
                    Offset.Zero
                } else {
                    val stage = getStageSize()
                    val maxPanX = (stage.width * (nextZoom - 1f) * 0.5f).coerceAtLeast(0f)
                    val maxPanY = (stage.height * (nextZoom - 1f) * 0.5f).coerceAtLeast(0f)
                    val raw = getPan() + panChange
                    Offset(
                        x = raw.x.coerceIn(-maxPanX, maxPanX),
                        y = raw.y.coerceIn(-maxPanY, maxPanY)
                    )
                }
                onTransform(nextZoom, nextPan)
                event.changes.forEach { if (it.positionChanged()) it.consume() }
            }
        } while (event.changes.any { it.pressed })
    }
}

// -------------------------------------------------------------------------------------------------
// PDF Renderer Body (Mutex-serialized PdfRenderer + safe NonCancellable IO close + 3-page LRU cache)
// -------------------------------------------------------------------------------------------------

private val quickLookCloseScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

private class PdfSessionHolder(
    private val pfd: ParcelFileDescriptor,
    private val renderer: PdfRenderer
) {
    private val mutex = Mutex()
    private val cache = LruCache<Int, Bitmap>(3)
    /** Cached once off-Main during construction so composition never performs JNI or throws after close. */
    val pageCount: Int = renderer.pageCount

    @Volatile
    private var closing = false
    private var closed = false

    suspend fun renderPage(index: Int, targetWidthPx: Int): Bitmap? = mutex.withLock {
        if (closing || closed || index !in 0 until pageCount) return@withLock null
        cache.get(index)?.let { return@withLock it }
        runCatching {
            renderer.openPage(index).use { page ->
                val maxW = targetWidthPx.coerceIn(320, 1440).toFloat()
                val maxH = 1920f
                val pageW = page.width.takeIf { it > 0 }?.toFloat() ?: 612f
                val pageH = page.height.takeIf { it > 0 }?.toFloat() ?: 792f
                val scale = minOf(maxW / pageW, maxH / pageH)
                val safeW = (pageW * scale).roundToInt().coerceAtLeast(1)
                val safeH = (pageH * scale).roundToInt().coerceAtLeast(1)
                val bmp = createBitmap(safeW, safeH, Bitmap.Config.ARGB_8888)
                bmp.eraseColor(AndroidColor.WHITE)
                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                cache.put(index, bmp)
                bmp
            }
        }.getOrNull()
    }

    /**
     * Marks this session closing immediately and schedules native `PdfRenderer` + `ParcelFileDescriptor`
     * teardown on `Dispatchers.IO` under [mutex], guaranteeing zero concurrent close-vs-render races
     * and zero Main-thread blocking.
     */
    fun closeAsync() {
        closing = true
        quickLookCloseScope.launch(NonCancellable) {
            mutex.withLock {
                if (closed) return@withLock
                closed = true
                cache.evictAll()
                runCatching { renderer.close() }
                runCatching { pfd.close() }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PdfQuickLookBody(file: FileItem) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val windowSize = LocalWindowInfo.current.containerSize
    val windowHeightDp = with(density) { windowSize.height.toDp().value }.let { if (it > 0f) it else 800f }
    val windowWidthDp = with(density) { windowSize.width.toDp().value }
    val maxStageHeight = remember(windowHeightDp, windowWidthDp) {
        val cap = if (windowWidthDp >= 600f) 480f else 400f
        (windowHeightDp * 0.48f).coerceIn(190f, cap).dp
    }

    var session by remember(file.uri) { mutableStateOf<PdfSessionHolder?>(null) }
    var failed by remember(file.uri) { mutableStateOf(false) }
    var pageIndex by remember(file.uri, file.matchedPage) {
        mutableIntStateOf((file.matchedPage - 1).coerceAtLeast(0))
    }
    var pageBitmap by remember(file.uri) { mutableStateOf<Bitmap?>(null) }
    var pageFailed by remember(file.uri, pageIndex) { mutableStateOf(false) }
    var zoom by remember(file.uri, pageIndex) { mutableFloatStateOf(1f) }
    var pan by remember(file.uri, pageIndex) { mutableStateOf(Offset.Zero) }
    var stageSize by remember(file.uri) { mutableStateOf(IntSize.Zero) }

    LaunchedEffect(file.uri) {
        // Track the opened holder inside an AtomicReference written inside Dispatchers.IO so even if
        // cancellation hits while withContext(Dispatchers.IO) is resuming back to Main, finally{} closes it.
        val openedRef = java.util.concurrent.atomic.AtomicReference<PdfSessionHolder?>(null)
        try {
            withContext(Dispatchers.IO) {
                runCatching {
                    val pfd = context.contentResolver.openFileDescriptor(file.uri.toUri(), "r") ?: return@runCatching
                    try {
                        val r = PdfRenderer(pfd)
                        openedRef.set(PdfSessionHolder(pfd, r))
                    } catch (t: Throwable) {
                        runCatching { pfd.close() }
                        throw t
                    }
                }
            }
            val opened = openedRef.getAndSet(null)
            if (!isActive) {
                opened?.closeAsync()
                return@LaunchedEffect
            }
            if (opened == null || opened.pageCount <= 0) {
                opened?.closeAsync()
                failed = true
            } else {
                session = opened
                pageIndex = pageIndex.coerceIn(0, opened.pageCount - 1)
            }
        } finally {
            openedRef.getAndSet(null)?.closeAsync()
        }
    }

    // Key on file.uri and read live `session` inside onDispose so even a same-frame dismissal right after
    // `session = opened` (before the next Compose recomposition frame) always closes PdfRenderer + PFD.
    DisposableEffect(file.uri) {
        onDispose { session?.closeAsync() }
    }

    LaunchedEffect(session, pageIndex, windowSize.width) {
        val holder = session ?: return@LaunchedEffect
        pageFailed = false
        val targetW = (if (windowSize.width > 0) windowSize.width else 1080).coerceIn(540, 1280)
        val rendered = withContext(Dispatchers.IO) { holder.renderPage(pageIndex, targetW) }
        if (rendered == null) {
            pageBitmap = null
            pageFailed = true
        } else {
            pageBitmap = rendered
        }
    }

    val latestZoom by rememberUpdatedState(zoom)
    val latestPan by rememberUpdatedState(pan)
    val latestStageSize by rememberUpdatedState(stageSize)

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 180.dp, max = maxStageHeight)
                .clip(RoundedCornerShape(20.dp))
                .background(scheme.surfaceContainerLow)
                .onSizeChanged { stageSize = it }
                .pointerInput(file.uri, pageIndex) {
                    detectTapGestures(onDoubleTap = {
                        if (latestZoom > 1.1f) {
                            zoom = 1f
                            pan = Offset.Zero
                        } else {
                            zoom = 2f
                        }
                    })
                }
                .sheetFriendlyPinchZoom(
                    key1 = file.uri,
                    key2 = pageIndex,
                    maxZoom = 3f,
                    getZoom = { latestZoom },
                    getPan = { latestPan },
                    getStageSize = { latestStageSize },
                    onTransform = { nextZ, nextP ->
                        zoom = nextZ
                        pan = nextP
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            val bmp = pageBitmap
            when {
                failed -> Text("Couldn't open PDF preview.", style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
                pageFailed -> Text("Couldn't render page ${pageIndex + 1}.", style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
                bmp == null -> CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 3.dp)
                else -> Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = "PDF page ${pageIndex + 1}",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .graphicsLayer {
                            scaleX = zoom
                            scaleY = zoom
                            translationX = pan.x
                            translationY = pan.y
                        }
                )
            }
        }

        val count = session?.pageCount ?: 0
        if (count > 0) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                DialPillButton(
                    label = "Prev",
                    icon = Symbols.Outlined.ChevronLeft,
                    enabled = pageIndex > 0
                ) {
                    if (pageIndex > 0) pageIndex--
                }
                Text(
                    text = if (file.matchedPage > 0 && pageIndex + 1 == file.matchedPage) {
                        "Page ${pageIndex + 1} of $count · Match"
                    } else {
                        "Page ${pageIndex + 1} of $count"
                    },
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = scheme.onSurface,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                DialPillButton(
                    label = "Next",
                    icon = Symbols.Outlined.ChevronRight,
                    enabled = pageIndex < count - 1
                ) {
                    if (pageIndex < count - 1) pageIndex++
                }
            }
            if (count > 2) {
                // Use discrete ticks up to 26 pages, and continuous 0-step scrubbing above 26 pages so
                // every single page on long PDFs stays reachable without SliderState tick quantization skips.
                val steps = if (count <= 26) (count - 2).coerceAtLeast(0) else 0
                val pageSliderState = remember(file.uri, count) {
                    SliderState(pageIndex.toFloat(), steps, 0f..(count - 1).toFloat())
                }
                LaunchedEffect(pageIndex) {
                    val target = pageIndex.toFloat()
                    if (abs(pageSliderState.value - target) >= 0.5f) pageSliderState.value = target
                }
                Slider(
                    state = pageSliderState,
                    onValueChange = { next ->
                        val clampedIdx = next.roundToInt().coerceIn(0, count - 1)
                        pageSliderState.value = next.coerceIn(0f, (count - 1).toFloat())
                        pageIndex = clampedIdx
                    },
                    modifier = Modifier.semantics {
                        contentDescription = "PDF page"
                        stateDescription = "Page ${pageIndex + 1} of $count"
                    }
                )
            }
        }
    }
}

// -------------------------------------------------------------------------------------------------
// Image Viewer Body (Off-Main EXIF-aware ImageDecoder + Bounded Pinch-Zoom & Double-Tap)
// -------------------------------------------------------------------------------------------------

@Composable
private fun ImageQuickLookBody(file: FileItem) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val windowSize = LocalWindowInfo.current.containerSize
    val windowHeightDp = with(density) { windowSize.height.toDp().value }.let { if (it > 0f) it else 800f }
    val windowWidthDp = with(density) { windowSize.width.toDp().value }
    val maxStageHeight = remember(windowHeightDp, windowWidthDp) {
        val cap = if (windowWidthDp >= 600f) 480f else 400f
        (windowHeightDp * 0.48f).coerceIn(190f, cap).dp
    }

    var bitmap by remember(file.uri) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(file.uri) { mutableStateOf(false) }
    var zoom by remember(file.uri) { mutableFloatStateOf(1f) }
    var pan by remember(file.uri) { mutableStateOf(Offset.Zero) }
    var stageSize by remember(file.uri) { mutableStateOf(IntSize.Zero) }

    LaunchedEffect(file.uri) {
        val loaded = withContext(Dispatchers.IO) { decodeExifAwareBitmap(context, file.uri, maxEdgePx = 1600) }
        if (loaded == null) failed = true else bitmap = loaded
    }

    val latestZoom by rememberUpdatedState(zoom)
    val latestPan by rememberUpdatedState(pan)
    val latestStageSize by rememberUpdatedState(stageSize)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 180.dp, max = maxStageHeight)
            .clip(RoundedCornerShape(20.dp))
            .background(scheme.surfaceContainerLow)
            .onSizeChanged { stageSize = it }
            .pointerInput(file.uri) {
                detectTapGestures(onDoubleTap = {
                    if (latestZoom > 1.1f) {
                        zoom = 1f
                        pan = Offset.Zero
                    } else {
                        zoom = 2.2f
                    }
                })
            }
            .sheetFriendlyPinchZoom(
                key1 = file.uri,
                maxZoom = 4f,
                getZoom = { latestZoom },
                getPan = { latestPan },
                getStageSize = { latestStageSize },
                onTransform = { nextZ, nextP ->
                    zoom = nextZ
                    pan = nextP
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        val bmp = bitmap
        when {
            failed -> Text("Couldn't load image preview.", style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
            bmp == null -> CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 3.dp)
            else -> Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = file.name,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        scaleX = zoom
                        scaleY = zoom
                        translationX = pan.x
                        translationY = pan.y
                    }
            )
        }
    }
}

/** Decodes an image off-Main with automatic EXIF orientation/mirroring and strict [maxEdgePx] bounding. */
private fun decodeExifAwareBitmap(context: Context, uriString: String, maxEdgePx: Int): Bitmap? = runCatching {
    val source = ImageDecoder.createSource(context.contentResolver, uriString.toUri())
    ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val w = info.size.width
        val h = info.size.height
        val longest = max(w, h)
        if (longest > maxEdgePx && longest > 0) {
            val scale = maxEdgePx.toFloat() / longest.toFloat()
            decoder.setTargetSize(
                (w * scale).roundToInt().coerceAtLeast(1),
                (h * scale).roundToInt().coerceAtLeast(1)
            )
        }
    }
}.getOrNull()

// -------------------------------------------------------------------------------------------------
// Selectable Text / Markdown / JSON / CSV / DOCX Body (Off-Main Highlighting + # Scope Cleanup)
// -------------------------------------------------------------------------------------------------

@Composable
private fun TextQuickLookBody(
    file: FileItem,
    highlightQuery: String,
    onCopiedText: (String) -> Unit
) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val windowHeightDp = with(density) { LocalWindowInfo.current.containerSize.height.toDp().value }.let { if (it > 0f) it else 800f }
    val maxStageHeight = remember(windowHeightDp) {
        (windowHeightDp * 0.42f).coerceIn(160f, 340f).dp
    }

    var text by remember(file.uri) { mutableStateOf<String?>(null) }
    var blocks by remember(file.uri) { mutableStateOf<List<AnnotatedString>>(emptyList()) }
    var loading by remember(file.uri) { mutableStateOf(true) }
    var copiedAll by remember(file.uri) { mutableStateOf(false) }

    LaunchedEffect(copiedAll) {
        if (copiedAll) {
            delay(1_800L)
            copiedAll = false
        }
    }

    val terms = remember(highlightQuery) {
        val cleaned = highlightQuery.trim().removePrefix("#").trim()
        cleaned.split(Regex("\\s+")).filter { it.length >= 2 }.take(5)
    }

    val highlightBg = scheme.primaryContainer
    val highlightFg = scheme.onPrimaryContainer

    LaunchedEffect(file.uri, terms, highlightBg, highlightFg) {
        loading = true
        val extracted = text ?: kotlinx.coroutines.runInterruptible(Dispatchers.IO) {
            FileTextExtractor.extractPreviewText(context, file)
        }
        text = extracted
        blocks = if (extracted == null) {
            emptyList()
        } else {
            withContext(Dispatchers.Default) {
                splitPreviewBlocks(extracted).map { chunk ->
                    buildHighlightedText(chunk, terms, highlightBg, highlightFg)
                }
            }
        }
        loading = false
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 140.dp, max = maxStageHeight)
                .clip(RoundedCornerShape(20.dp))
                .background(scheme.surfaceContainerLow)
                .border(1.dp, scheme.outlineVariant.copy(alpha = 0.20f), RoundedCornerShape(20.dp))
                .padding(14.dp)
        ) {
            when {
                loading -> CircularProgressIndicator(modifier = Modifier.size(26.dp).align(Alignment.Center), strokeWidth = 3.dp)
                blocks.isEmpty() -> Text(
                    "Couldn't extract readable text from this file.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.Center)
                )
                else -> SelectionContainer {
                    androidx.compose.foundation.lazy.LazyColumn(
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        items(count = blocks.size, key = { it }) { idx ->
                            Text(
                                text = blocks[idx],
                                style = MaterialTheme.typography.bodySmall.copy(
                                    lineHeight = 19.sp
                                ),
                                color = scheme.onSurface,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            }
        }
        val raw = text
        if (!raw.isNullOrBlank()) {
            DialPillButton(
                label = if (copiedAll) "Copied Text" else "Copy Text",
                icon = if (copiedAll) Symbols.Filled.Check else Symbols.Filled.ContentCopy
            ) {
                val payload = raw.take(32_000)
                if (copyAnswerText(context, payload, file.name)) {
                    onCopiedText(payload)
                    copiedAll = true
                }
            }
        }
    }
}

/** Splits [body] along newline boundaries into ~28-line blocks so Compose lays out only visible preview lines. */
private fun splitPreviewBlocks(body: String, linesPerBlock: Int = 28): List<String> {
    val lines = body.split('\n')
    if (lines.size <= linesPerBlock) return listOf(body)
    val out = ArrayList<String>((lines.size + linesPerBlock - 1) / linesPerBlock)
    var i = 0
    while (i < lines.size) {
        val end = minOf(i + linesPerBlock, lines.size)
        out.add(lines.subList(i, end).joinToString("\n"))
        i = end
    }
    return out
}

/**
 * Highlights [terms] directly on [body] using `indexOf(ignoreCase = true)` so Unicode case-folding
 * expansions (like `İ` -> `i\u0307`) can never desynchronize UTF-16 indices or throw OOB.
 */
private fun buildHighlightedText(
    body: String,
    terms: List<String>,
    highlightBg: androidx.compose.ui.graphics.Color,
    highlightFg: androidx.compose.ui.graphics.Color
): AnnotatedString {
    if (terms.isEmpty()) return buildAnnotatedString { append(body) }
    val ranges = ArrayList<IntRange>()
    for (term in terms) {
        if (term.isEmpty()) continue
        var idx = body.indexOf(term, startIndex = 0, ignoreCase = true)
        var count = 0
        while (idx >= 0 && count < 40) {
            val endExclusive = (idx + term.length).coerceAtMost(body.length)
            if (endExclusive > idx) ranges.add(idx until endExclusive)
            idx = body.indexOf(term, startIndex = endExclusive, ignoreCase = true)
            count++
        }
    }
    if (ranges.isEmpty()) return buildAnnotatedString { append(body) }
    ranges.sortBy { it.first }
    return buildAnnotatedString {
        var cursor = 0
        for (r in ranges) {
            if (r.first < cursor) continue
            if (r.first > cursor) append(body.substring(cursor, r.first))
            withStyle(
                SpanStyle(
                    background = highlightBg,
                    color = highlightFg,
                    fontWeight = FontWeight.SemiBold
                )
            ) {
                append(body.substring(r.first, r.last + 1))
            }
            cursor = r.last + 1
        }
        if (cursor < body.length) append(body.substring(cursor))
    }
}

// -------------------------------------------------------------------------------------------------
// Inline Audio Scrubber Body (Off-Main MediaPlayer + AudioFocus + Conflict-Free Scrubbing)
// -------------------------------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AudioQuickLookBody(file: FileItem) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val lifecycleOwner = LocalLifecycleOwner.current
    val coroutineScope = rememberCoroutineScope()

    var player by remember(file.uri) { mutableStateOf<MediaPlayer?>(null) }
    var prepared by remember(file.uri) { mutableStateOf(false) }
    var failed by remember(file.uri) { mutableStateOf(false) }
    var playing by remember(file.uri) { mutableStateOf(false) }
    var durationMs by remember(file.uri) { mutableIntStateOf(0) }
    var positionMs by remember(file.uri) { mutableIntStateOf(0) }
    var isScrubbing by remember(file.uri) { mutableStateOf(false) }

    val audioManager = remember(context) { context.getSystemService(AudioManager::class.java) }
    val audioAttributes = remember {
        AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
    }
    val focusRequest = remember(file.uri, audioAttributes) {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(audioAttributes)
            .setOnAudioFocusChangeListener { change ->
                if (change == AudioManager.AUDIOFOCUS_LOSS ||
                    change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
                ) {
                    runCatching {
                        if (player?.isPlaying == true) player?.pause()
                    }
                    playing = false
                }
            }
            .build()
    }

    fun abandonFocus() {
        runCatching { audioManager?.abandonAudioFocusRequest(focusRequest) }
    }

    DisposableEffect(file.uri) {
        val disposed = java.util.concurrent.atomic.AtomicBoolean(false)
        var activePlayer: MediaPlayer? = null

        fun releasePlayer(mp: MediaPlayer?) {
            if (mp == null) return
            runCatching { if (mp.isPlaying) mp.stop() }
            runCatching { mp.release() }
        }

        val loadJob = coroutineScope.launch(Dispatchers.IO) {
            val mp = MediaPlayer()
            var handedOff = false
            try {
                val setupOk = runCatching {
                    mp.setAudioAttributes(audioAttributes)
                    mp.setDataSource(context, file.uri.toUri())
                    mp.setOnPreparedListener {
                        if (!disposed.get()) {
                            durationMs = it.duration.coerceAtLeast(1)
                            prepared = true
                        }
                    }
                    mp.setOnCompletionListener {
                        playing = false
                        positionMs = 0
                        runCatching { it.seekTo(0) }
                        abandonFocus()
                    }
                    mp.setOnErrorListener { _, _, _ ->
                        failed = true
                        playing = false
                        abandonFocus()
                        true
                    }
                    true
                }.getOrDefault(false)

                if (disposed.get() || !setupOk) {
                    if (!disposed.get()) {
                        withContext(Dispatchers.Main) { failed = true }
                    }
                    return@launch
                }
                withContext(Dispatchers.Main) {
                    if (!disposed.get()) {
                        activePlayer = mp
                        player = mp
                        handedOff = true
                        runCatching { mp.prepareAsync() }.onFailure {
                            failed = true
                            player = null
                            activePlayer = null
                            handedOff = false
                        }
                    }
                }
            } finally {
                // Guarantees release even if loadJob is cancelled while switching from IO to Main.
                if (!handedOff) releasePlayer(mp)
            }
        }

        onDispose {
            disposed.set(true)
            loadJob.cancel()
            val toRelease = activePlayer ?: player
            activePlayer = null
            player = null
            playing = false
            abandonFocus()
            if (toRelease != null) {
                runCatching {
                    toRelease.setOnPreparedListener(null)
                    toRelease.setOnCompletionListener(null)
                    toRelease.setOnErrorListener(null)
                }
                quickLookCloseScope.launch(NonCancellable) { releasePlayer(toRelease) }
            }
        }
    }

    DisposableEffect(lifecycleOwner, player) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                if (playing) {
                    runCatching {
                        if (player?.isPlaying == true) {
                            player?.pause()
                        }
                    }
                    playing = false
                }
                abandonFocus()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(player, playing, isScrubbing) {
        val mp = player ?: return@LaunchedEffect
        while (isActive && playing && !isScrubbing) {
            positionMs = runCatching { mp.currentPosition.coerceIn(0, durationMs) }.getOrDefault(positionMs)
            delay(250L)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(scheme.surfaceContainerLow)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        when {
            failed -> Text("Couldn't play this audio file inline.", style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
            !prepared -> Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.5.dp)
                Text("Loading audio…", style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
            }
            else -> {
                val maxDur = durationMs.coerceAtLeast(1).toFloat()
                val audioSliderState = remember(file.uri, durationMs) {
                    SliderState(positionMs.toFloat(), 0, 0f..maxDur)
                }
                LaunchedEffect(positionMs, isScrubbing) {
                    if (!isScrubbing) {
                        val target = positionMs.toFloat().coerceIn(0f, maxDur)
                        if (abs(audioSliderState.value - target) >= 1f) {
                            audioSliderState.value = target
                        }
                    }
                }
                Slider(
                    state = audioSliderState,
                    onValueChange = { next ->
                        isScrubbing = true
                        val clamped = next.roundToInt().coerceIn(0, durationMs)
                        // Material 3 1.5 SliderState delegates value updates to onValueChange when provided;
                        // update audioSliderState.value synchronously so thumb & active track track the finger at 120Hz.
                        audioSliderState.value = clamped.toFloat()
                        positionMs = clamped
                    },
                    onValueChangeFinished = {
                        val targetMs = positionMs.coerceIn(0, durationMs)
                        runCatching { player?.seekTo(targetMs) }
                        isScrubbing = false
                    },
                    modifier = Modifier.semantics {
                        contentDescription = "Audio playback position"
                        stateDescription = "${formatAudioMs(positionMs)} of ${formatAudioMs(durationMs)}"
                    }
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    DialPillButton(
                        label = if (playing) "Pause" else "Play",
                        icon = if (playing) Symbols.Filled.Pause else Symbols.Filled.PlayArrow,
                        emphasized = true
                    ) {
                        val mp = player ?: return@DialPillButton
                        if (playing) {
                            runCatching { mp.pause() }
                            playing = false
                            abandonFocus()
                        } else {
                            val granted = runCatching {
                                audioManager?.requestAudioFocus(focusRequest) != AudioManager.AUDIOFOCUS_REQUEST_FAILED
                            }.getOrDefault(true)
                            if (granted) {
                                val started = runCatching { mp.start(); true }.getOrDefault(false)
                                playing = started
                                if (!started) abandonFocus()
                            }
                        }
                    }
                    Text(
                        text = "${formatAudioMs(positionMs)} / ${formatAudioMs(durationMs)}",
                        style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                        color = scheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

private fun formatAudioMs(ms: Int): String {
    val totalSec = (ms / 1000).coerceAtLeast(0)
    val min = totalSec / 60
    val sec = totalSec % 60
    return String.format(Locale.US, "%d:%02d", min, sec)
}
