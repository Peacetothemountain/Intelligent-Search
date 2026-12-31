package com.pixel.intelligentsearch.feature.tabs.gallery

import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusProperties
import com.pixel.intelligentsearch.feature.tabs.ui.*
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import com.pixel.intelligentsearch.feature.settings.TutorialManager
import com.pixel.intelligentsearch.feature.settings.tutorialSpot
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.CompositionLocalProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.runtime.saveable.Saver
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.pixel.intelligentsearch.core.ui.PAGE_GLOW_FRAME_GAP_MS
import com.pixel.intelligentsearch.core.ui.pageGlow
import com.pixel.intelligentsearch.core.ui.rememberMeshClock
import com.pixel.intelligentsearch.feature.tabs.PageChrome
import androidx.compose.runtime.snapshotFlow
import com.pixel.intelligentsearch.feature.tabs.rememberTabsSession
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.unit.Dp

/** Screenshot tests fix the date (the look of the week and the season follow it). */
internal val LocalGalleryToday = androidx.compose.runtime.staticCompositionLocalOf<LocalDate?> { null }

/** Screenshot tests open the full preview on a look straight away (look id, and Search instead of Home screen). */
internal val LocalGalleryOpenPreview = androidx.compose.runtime.staticCompositionLocalOf<Pair<String, Boolean>?> { null }

/**
 * Gallery: complete ready-made looks for the search bar widget and the search page, each previewed on a wallpaper made
 * for it (or on the person's own wallpaper, or its colors), one tap to try full screen, one tap to apply, with an undo
 * that lasts. Apply changes the real widget and search page through the app's own settings (GalleryLive); it doesn't
 * change. The one thing that does change the phone is Set wallpaper in the full preview, and only once its sheet is
 * confirmed.
 *
 * The page is a stencil: its opaque parts are painted here, and a preview is either a window with the look's own
 * wallpaper drawn in it, or a window cleared through the page to what is behind the app's window (the real wallpaper,
 * drawn by Android) or to a mesh of the wallpaper's colors.
 */
@Composable
fun GalleryPage(chrome: PageChrome, modifier: Modifier = Modifier) {
    val pinnedToday = LocalGalleryToday.current
    val initialToday = pinnedToday ?: remember { LocalDate.now() }
    // Kept above the tabs (TabsSession): a tab switch or a recreated screen finds Gallery as it was left.
    val session = rememberTabsSession().gallery(initialToday)
    val state = session.state
    val pv = session.pv
    SideEffect {
        if (pinnedToday != null) {
            state.syncPinnedDate(pinnedToday)
        } else {
            state.pinToday = false
        }
    }
    val today = pinnedToday ?: state.today
    val appContext = LocalContext.current.applicationContext
    // The looks are kept on the phone: loaded once off the main thread, written back as they change.
    val justAttached = remember(session, appContext) { state.attach(appContext, session.scope) }
    val skipFirstResync = remember(session) { booleanArrayOf(justAttached) }
    LaunchedEffect(state.loaded) {
        if (state.loaded && session.finishPendingRestore()) {
            pv.snapOpen()
        }
    }
    // The phone's own wallpaper. It changes only from the sheet Set wallpaper opens, and can be put back when the
    // phone let the old one be copied first.
    var keptWallpaper by remember { mutableStateOf(false) }
    // Back on the page: the look that is on may have been changed meanwhile in Widget Customization or Appearance,
    // and the phone's wallpaper may have been changed outside the app.
    androidx.lifecycle.compose.LifecycleResumeEffect(state, appContext) {
        val isInitialResume = skipFirstResync[0]
        skipFirstResync[0] = false
        val resumeSync = session.scope.launch {
            if (isInitialResume) state.awaitInitialLoad() else state.resync()
            // An open preview (Customize from Yours Now, then Save and Back) shows the looks as they are now, not the ones it
            // took when it opened: Yours Now is the settings as they are, and the look that is on may have changed.
            if (pv.open && !pv.closing) {
                val shown = pv.look
                val fresh = when {
                    pv.context == "shared" || pv.context == "grid" || pv.context == "rack" || shown == null -> pv.list.map { state.find(it.id) ?: it }
                    else -> state.previewList(pv.context, state.find(shown.id) ?: shown)
                }
                val at = fresh.indexOfFirst { it.id == shown?.id }
                pv.endStack()
                pv.list = fresh
                pv.index = if (at >= 0) at else pv.index.coerceIn(0, (fresh.size - 1).coerceAtLeast(0))
            }
        }
        val wallpaperCheck = session.scope.launch {
            keptWallpaper = withContext(Dispatchers.IO) { PhoneWallpaper.kept(appContext) }
        }
        onPauseOrDispose {
            resumeSync.cancel()
            wallpaperCheck.cancel()
        }
    }
    // The fan's place, a pasted look and the open preview are kept in the screen's saved state, so Android closing the app
    // in the background (or rebuilding the screen) brings Gallery back as it was left.
    rememberSaveable(saver = Saver<GallerySession, android.os.Bundle>(save = { it.saveUi() }, restore = { session.restoreUi(it); session })) { session }
    session.uiSettled = true
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val scheme = MaterialTheme.colorScheme
    val phoneDark = scheme.dark
    val fontScale = density.fontScale
    val lg = fontScale >= 1.3f
    val xl = fontScale >= 1.6f
    val override = LocalGalleryBackdropOverride.current
    var backdropName by rememberSaveable { mutableStateOf((override ?: Backdrop.LookWallpaper).name) }
    val backdrop = Backdrop.valueOf(backdropName)
    val store = if (backdrop == Backdrop.LookWallpaper) rememberWallpaperStore() else null
    // Screenshot tests have no wallpaper behind the window; the mesh stands in for it.
    val standIn = LocalGalleryWallpaperColors.current != null
    // In split screen, a desktop window or picture-in-picture Android draws no wallpaper behind the window: there the
    // windows look through to the mesh of its colors, as with Colors only, rather than onto black.
    val wallpaperBehind = com.pixel.intelligentsearch.feature.tabs.rememberWallpaperShowsBehind()
    val meshBehind = backdrop == Backdrop.ColorsOnly || standIn || !wallpaperBehind
    val blurAvailable by rememberSystemBlurEnabled()
    val blurOn = rememberProgressiveBlurOn()
    val wallInfo = rememberSystemWallpaperInfo()
    val wallColors = wallInfo.colors
    val gallerySchemes = rememberGallerySchemes()
    val isDynamicColorActive = rememberIsDynamicColorActive()
    var pop by remember { mutableStateOf<Pop?>(null) }
    // The number picker stands by the counter where it was when it opened; once the window turns or changes size (a
    // rotation, a fold, a split's divider) the counter is somewhere else, so the picker closes rather than float apart.
    val windowSize = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize
    LaunchedEffect(windowSize) { if (pop is Pop.Picker) pop = null }
    var snack by session::snack
    val listState = rememberLazyListState()
    var rootCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val scenes = remember { HashMap<String, LayoutCoordinates>() }
    val bars = remember { HashMap<String, LayoutCoordinates>() }
    // The pill stays away while anything is over the page: the full preview, a menu, a dialog or a sheet.
    LaunchedEffect(pv.open, pop != null) { chrome.setCovered(pv.open || pop != null) }
    // The preview or a popup opening (or preview buttons going away) takes focus off what is now covered, so Tab starts on what shows.
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    LaunchedEffect(pv.open, pv.bare, pop != null) { if (pv.open || pop != null) focusManager.clearFocus(force = true) }
    DisposableEffect(Unit) { onDispose { chrome.setCovered(false) } }
    // Back on a recreated screen: a preview that was opening is shown open, one that was closing is closed.
    LaunchedEffect(Unit) {
        if (pv.closing) {
            pv.closing = false
            pv.open = false
        } else if (pv.open) {
            pv.snapOpen()
        }
    }

    val statusTop = chrome.contentPadding.calculateTopPadding()
    val bottomPad = chrome.contentPadding.calculateBottomPadding()
    val appBarHeight = statusTop + 64.dp
    var listHeight by remember { mutableIntStateOf(0) }

    fun show(s: Snack) { snack = s }
    // The page is pictured as it leaves (the back gesture shows that picture), so the menu goes first and the page is
    // drawn without it before Widget Customization opens.
    fun customize() {
        pop = null
        scope.launch {
            withFrameNanos { }
            withFrameNanos { }
            chrome.openWidgetSettings()
        }
    }

    fun boundsOf(map: Map<String, LayoutCoordinates>, key: String): Rect? {
        val root = rootCoords ?: return null
        val c = map[key]?.takeIf { it.isAttached } ?: return null
        return root.localBoundingBoxOf(c, clipBounds = false)
    }

    fun decorOf(key: String?, look: Look): Decor {
        val on = look.id == state.current.id
        return when {
            key == null || key == "paste" -> Decor.None
            key.startsWith("hero:") -> if (on) Decor.Badge else Decor.None
            key.startsWith("yours:") -> if (on) Decor.SmallBadge else Decor.None
            else -> if (on) Decor.Badge else Decor.None
        }
    }

    fun openPreview(
        look: Look,
        context: String,
        sceneKey: String?,
        fromRect: Rect? = null,
        fromBarRect: Rect? = null,
        customList: List<Look>? = null
    ) {
        if (pv.open) return
        val list = customList?.takeIf { it.isNotEmpty() } ?: state.previewList(context, look)
        state.opens++
        pv.list = list
        pv.index = list.indexOfFirst { it.id == look.id }.coerceAtLeast(0)
        pv.context = context
        pv.search = false
        pv.bare = false
        pv.applied = false
        pv.noHint = false
        pv.designOverride = null
        pv.peekDark = null
        pv.comparing = false
        val from = fromRect ?: sceneKey?.let { boundsOf(scenes, it) }
        val root = rootCoords
        pv.from = from ?: Rect(Offset((root?.size?.width ?: 0) / 2f, (root?.size?.height ?: 0) / 2f), 0f)
        pv.fromRadius = with(density) { 28.dp.toPx() }
        pv.fromBar = fromBarRect ?: sceneKey?.let { boundsOf(bars, it) }
        pv.decor = if (from != null) decorOf(sceneKey, look) else Decor.None
        pop = null
        snack = null
        scope.launch {
            pv.snapClosed()
            pv.open = true
            launch { pv.bounds.animateTo(1f, Springs.damped()) }
            launch { pv.barTravel.animateTo(1f, Springs.spatial()) }
            delay(60)
            pv.chrome.animateTo(1f, Springs.spatial())
        }
    }

    fun undo() {
        if (state.undo()) show(Snack("Back to your look."))
    }

    fun askKeep(onReplace: () -> Unit, onAnyway: () -> Unit) {
        pop = Pop.Dialog(
            "Keep Your Current Look?",
            "Your saved looks are full. Applying replaces your current search bar and search page. You can still undo right after.",
            listOf(
                DialogAction("Replace a Saved Look", ButtonKind.Filled) { onReplace(); false },
                DialogAction("Apply Anyway", ButtonKind.Tonal) { onAnyway(); true },
                DialogAction("Cancel")
            ),
            stacked = true
        )
    }

    fun pickSlot(look: Look, after: (Look) -> Unit) {
        pop = Pop.Dialog(
            "Saved Looks Are Full", "You can keep up to $MAX_SAVED_LOOKS looks. Replace one to save another.", listOf(DialogAction("Cancel")),
            picks = state.saved.toList(),
            onPick = { k ->
                val old = state.saved[k]
                pop = Pop.Dialog(
                    "Replace “${old.name}”?", null,
                    listOf(DialogAction("Cancel"), DialogAction("Replace", ButtonKind.Filled) { after(state.store(look, state.defaultName(look), k)); true })
                )
            }
        )
    }

    fun save(look: Look) {
        if (state.isSaved(look)) return show(Snack("Saved to Yours."))
        if (state.savedFull) return pickSlot(look) { show(Snack("Saved to Yours.")) }
        pop = Pop.Dialog(
            "Name This Look", null, listOf(DialogAction("Cancel"), DialogAction("Save", ButtonKind.Filled)),
            input = state.defaultName(look),
            onInput = { name ->
                state.validateName(name) ?: run {
                    state.store(look, LookCode.normalizeName(name)!!)
                    show(Snack("Saved to Yours."))
                    null
                }
            }
        )
    }

    fun applyLook(look: Look, asBefore: Boolean = false, force: Boolean = false, onDone: (Commit) -> Unit = { r -> if (r is Commit.Done) show(r.snack) }) {
        val r = state.commit(look, force, asBefore) { undo() }
        if (r == Commit.AskKeep) {
            askKeep(
                onReplace = { pickSlot(state.current) { applyLook(look, asBefore, true, onDone) } },
                onAnyway = { applyLook(look, asBefore, true, onDone) }
            )
        } else onDone(r)
    }

    fun share(look: Look) { pop = Pop.Share(look) }

    fun restoreWallpaper() {
        session.scope.launch {
            val (back, kept) = withContext(Dispatchers.IO) {
                PhoneWallpaper.restore(appContext) to PhoneWallpaper.kept(appContext)
            }
            keptWallpaper = kept
            show(Snack(if (back) "Your wallpaper from before is back." else "Your wallpaper from before couldn't be brought back."))
        }
    }

    fun askWallpaper(look: Look) {
        val wallpaper = wallpaperOf(look, look.appDark(phoneDark)) ?: return
        val from = store ?: return
        if (!PhoneWallpaper.allowed(appContext)) return show(Snack("The wallpaper can't be changed from here on this phone."))
        scope.launch {
            // Found out first, so the sheet can say whether there is an undo before anything is set.
            val canUndo = withContext(Dispatchers.IO) { PhoneWallpaper.canUndo(appContext) }
            var sheet: Pop.Wallpaper? = null
            sheet = Pop.Wallpaper(look, canUndo) { where ->
                // On the session's scope: Android may recreate the screen for the new wallpaper's colors while (or
                // just after) it is set, and the confirmation must still show.
                session.scope.launch {
                    val (result, kept) = withContext(Dispatchers.IO) {
                        val r = runCatching {
                            val picture = from.wallpaperFile(wallpaper, appContext)
                            // The left of the picture is the screen; the rest is for the home screen to slide to.
                            val fullWidth = from.exportFullWidth(appContext)
                            val screen = if (fullWidth > from.size.width) android.graphics.Rect(0, 0, from.size.width, from.size.height) else null
                            PhoneWallpaper.set(appContext, picture, screen, where, canUndo)
                        }
                        r to PhoneWallpaper.kept(appContext)
                    }
                    if (pop === sheet) pop = null
                    keptWallpaper = kept
                    val undo = result.getOrNull() == true
                    show(
                        when {
                            result.isFailure -> Snack("The wallpaper couldn't be set.")
                            undo -> Snack("Wallpaper set on your ${where.words}.", "Undo") { restoreWallpaper() }
                            canUndo -> Snack("Wallpaper set on your ${where.words}. Your old one couldn't be kept, so there is no undo.")
                            else -> Snack("Wallpaper set on your ${where.words}.")
                        }
                    )
                }
            }
            pop = sheet
        }
    }

    fun paste() {
        pop = Pop.Dialog(
            "Paste a Code", "Got a look from a friend? Paste it here and it's yours.", listOf(DialogAction("Cancel"), DialogAction("Try It", ButtonKind.Filled)),
            input = "", inputHint = "IS2.…",
            onInput = { text ->
                val look = LookCode.decode(text)
                if (look == null) {
                    // A widget setup code is a code too, for another screen: say which.
                    if (text.contains("IS1.", ignoreCase = true) && !text.contains("IS2.", ignoreCase = true)) "That's a widget setup code. Paste it in Widget Customization."
                    else "That isn't a look code, or part of it is missing."
                }
                else {
                    state.shared = look
                    scope.launch { delay(16); openPreview(look, "shared", "paste") }
                    null
                }
            }
        )
    }

    fun tileMenu(anchor: Rect, kind: String, look: Look) {
        val items = mutableListOf<MenuItem>()
        fun rename(l: Look) = MenuItem(Symbols.Edit, "Rename") {
            pop = Pop.Dialog("Rename", null, listOf(DialogAction("Cancel"), DialogAction("Save", ButtonKind.Filled)), input = l.name, onInput = { n ->
                state.rename(l.id, n)
            })
        }
        when (kind) {
            "now" -> {
                if (state.saved.any { it.id == state.current.id }) items += rename(state.current)
                else if (!state.isSaved(state.current)) items += MenuItem(Symbols.BookmarkAdd, "Save") { save(state.current) }
                items += MenuItem(Symbols.IosShare, "Share Look Code") { share(state.current) }
                items += MenuItem(Symbols.Tune, "Customize") { customize() }
            }
            "before" -> {
                items += MenuItem(Symbols.Undo, "Restore") { state.before?.let { applyLook(it, asBefore = true) } }
                state.before?.let { b -> if (!state.isSaved(b)) items += MenuItem(Symbols.BookmarkAdd, "Save") { save(b) } }
            }
            else -> {
                items += rename(look)
                val savedIdx = state.saved.indexOfFirst { it.id == look.id }
                if (state.saved.size > 1 && savedIdx > 0) {
                    items += MenuItem(Symbols.ChevronLeft, "Move Earlier") { state.moveSavedById(look.id, -1) }
                }
                if (state.saved.size > 1 && savedIdx in 0 until state.saved.lastIndex) {
                    items += MenuItem(Symbols.ChevronRight, "Move Later") { state.moveSavedById(look.id, 1) }
                }
                if (!state.isSaved(state.current)) items += MenuItem(Symbols.SwapHoriz, "Replace with Current Look") {
                    val k = state.saved.indexOfFirst { it.id == look.id }
                    if (k >= 0) pop = Pop.Dialog("Replace “${look.name}”?", null, listOf(DialogAction("Cancel"), DialogAction("Replace", ButtonKind.Filled) {
                        state.store(state.current, look.name, k); show(Snack("Saved to Yours.")); true
                    }))
                }
                items += MenuItem(Symbols.IosShare, "Share Look Code") { share(look) }
                items += MenuItem(Symbols.Delete, "Delete") {
                    val k = state.saved.indexOfFirst { it.id == look.id }
                    if (k >= 0) {
                        state.markMutated()
                        state.saved.removeAt(k)
                        val detached = if (state.current.id == look.id) {
                            state.current.copy(id = GalleryLive.LIVE_ID, origin = Origin.Mine).also { state.current = it }
                        } else null
                        show(Snack("“${look.name}” deleted.", "Undo") {
                            if (state.saved.size < MAX_SAVED_LOOKS && state.saved.none { it.id == look.id }) {
                                state.markMutated()
                                val restored = look.copy(name = state.freeName(look.name))
                                state.saved.add(k.coerceAtMost(state.saved.size), restored)
                                if (detached != null && state.current == detached) state.current = restored
                                if (state.before?.id == look.id) state.before = restored
                            }
                        })
                    }
                }
            }
        }
        pop = Pop.Menu(anchor, items)
    }

    fun info() {
        pop = Pop.Info(
            backdrop,
            onBackdrop = { backdropName = it.name },
            putBack = state.before?.let { b -> { applyLook(b, asBefore = true) } },
            // The lasting undo for a wallpaper set from here, while the old one is kept.
            bringBack = if (keptWallpaper) ({ restoreWallpaper() }) else null
        )
    }

    // The page's item order, so the preview can scroll a card back into view before shrinking into it.
    val season = Season.of(today)
    val inSeason = remember(today, session.suggestionOffset, state.hero.id) {
        suggestedLooks(today, offset = session.suggestionOffset, excludeIds = setOf(state.hero.id))
    }
    val rackLooks = remember(today) { fullRack(today) }
    val activeWallpaperIds = remember(rackLooks, phoneDark) {
        rackLooks.mapNotNull { wallpaperOf(it, it.appDark(phoneDark))?.id }.distinct()
    }
    LaunchedEffect(store, activeWallpaperIds) {
        store?.start(activeWallpaperIds)
    }
    androidx.lifecycle.compose.LifecycleResumeEffect(store, activeWallpaperIds) {
        store?.start(activeWallpaperIds)
        onPauseOrDispose {}
    }
    // Fan / Grid browse mode and multi-facet search/filter state.
    var browseModeName by rememberSaveable { mutableStateOf(GalleryBrowseMode.Fan.name) }
    val browseMode = GalleryBrowseMode.valueOf(browseModeName)
    var filterQuery by rememberSaveable { mutableStateOf("") }
    var filterCategory by rememberSaveable { mutableStateOf<String?>(null) }
    var filterColorName by rememberSaveable { mutableStateOf(ColorModeFilter.Any.name) }
    var filterToneName by rememberSaveable { mutableStateOf(SurfaceToneFilter.Any.name) }
    var filterDesignName by rememberSaveable { mutableStateOf(DesignFilter.Any.name) }
    val filterState = GalleryFilterState(
        query = filterQuery,
        category = filterCategory,
        colorMode = ColorModeFilter.valueOf(filterColorName),
        surfaceTone = SurfaceToneFilter.valueOf(filterToneName),
        design = DesignFilter.valueOf(filterDesignName)
    )
    fun updateFilter(next: GalleryFilterState) {
        filterQuery = next.query
        filterCategory = next.category
        filterColorName = next.colorMode.name
        filterToneName = next.surfaceTone.name
        filterDesignName = next.design.name
        if (next.isActive && browseModeName == GalleryBrowseMode.Fan.name) {
            browseModeName = GalleryBrowseMode.Grid.name
        }
    }
    val liveNow = GalleryLive.now
    val catalogLooks = remember(liveNow) { ALL_CATALOG_ORDER.map { fanLook(it) } }
    val filteredLooks = remember(catalogLooks, filterState) { filterState.filterLooks(catalogLooks) }
    val showGrid = browseMode == GalleryBrowseMode.Grid || filterState.isActive
    val posture = com.pixel.intelligentsearch.core.ui.rememberEffectiveFoldablePosture()
    val windowWidthDp = with(density) { windowSize.width.toDp() }
    val gridColumns = when {
        windowWidthDp >= 840.dp || (posture.hasVerticalHinge && windowWidthDp >= 640.dp) -> 4
        windowWidthDp >= 600.dp -> 3
        else -> 2
    }
    val gridTwoPaneSplit = if (gridColumns == 4 && posture.hasVerticalHinge) {
        posture.verticalSplit(
            containerWidthDp = (windowWidthDp - GalleryGutter * 2).coerceAtLeast(0.dp),
            containerStartOffsetDp = GalleryGutter,
            minGapDp = if (posture.isBookPosture) 24.dp else 18.dp,
            minLeftDp = 240.dp,
            minRightDp = 240.dp,
            allowWithoutHinge = false
        )
    } else {
        null
    }
    val gridRows = remember(filteredLooks, gridColumns) { filteredLooks.chunked(gridColumns) }

    // Android's wallpaper behind the window (and the offscreen compositing layer for BlendMode.Clear holes)
    // only while a window that actually clears through to it is visible on screen: always outside LookWallpaper
    // mode; in LookWallpaper mode only while a visible popup, active preview look/compare/transition, or visible
    // Hero/Yours/Grid row holds a look without its own wallpaper. Never when the mesh stands in behind.
    val hasClearHoles by remember(backdrop, state, pv, listState, gridRows, inSeason) {
        derivedStateOf {
            if (backdrop != Backdrop.LookWallpaper) return@derivedStateOf true
            val currentPop = pop
            if (currentPop is Pop.Share && wallpaperOf(currentPop.look) == null) return@derivedStateOf true
            if (currentPop is Pop.Dialog && currentPop.picks?.any { wallpaperOf(it) == null } == true) return@derivedStateOf true
            if (pv.open) {
                if (pv.comparing && wallpaperOf(state.current) == null) return@derivedStateOf true
                val activeLook = pv.look
                if (activeLook != null && wallpaperOf(activeLook) == null) return@derivedStateOf true
                val off = pv.pageOffset.value
                if (off != 0f) {
                    val neighborDir = if (off > 0f) -1 else 1
                    val neighbor = pv.list.getOrNull(pv.index + neighborDir)
                    if (neighbor != null && wallpaperOf(neighbor) == null) return@derivedStateOf true
                }
                if (pv.stack.any { wallpaperOf(it.look) == null }) return@derivedStateOf true
                if (pv.covering) return@derivedStateOf false
            }
            val visibleItems = listState.layoutInfo.visibleItemsInfo
            val heroVisible = visibleItems.isEmpty() || visibleItems.any { it.key == "hero" }
            if (heroVisible && wallpaperOf(state.hero) == null) return@derivedStateOf true
            val yoursVisible = visibleItems.isEmpty() || visibleItems.any { it.key == "yours" }
            if (yoursVisible && (
                    wallpaperOf(state.current) == null ||
                        state.before?.let { wallpaperOf(it) == null } == true ||
                        state.saved.any { wallpaperOf(it) == null }
                    )
            ) return@derivedStateOf true
            val seasonVisible = visibleItems.any { it.key == "season" }
            if (seasonVisible && inSeason.any { wallpaperOf(it) == null }) return@derivedStateOf true
            for (info in visibleItems) {
                val itemKey = info.key as? String ?: continue
                if (itemKey.startsWith("gridRow:")) {
                    val rowIdx = itemKey.removePrefix("gridRow:").toIntOrNull() ?: continue
                    if (gridRows.getOrNull(rowIdx)?.any { wallpaperOf(it) == null } == true) {
                        return@derivedStateOf true
                    }
                }
            }
            false
        }
    }
    val holes = !meshBehind && hasClearHoles
    LaunchedEffect(holes) { chrome.showWallpaper(holes) }
    ShowWallpaperBehindWindow(holes)

    // The tutorial's Gallery step: All Looks comes to the top, with the fan under it in the step's spotlight.
    val tourHere = TutorialManager.liveStep == TutorialManager.GALLERY_STEP
    val hasSeason = inSeason.isNotEmpty()
    val keys = remember(hasSeason, showGrid, gridRows.size) {
        buildList {
            add("title"); add("hero"); add("yoursHead"); add("yours")
            if (hasSeason) add("season")
            add("allHead")
            if (showGrid) {
                add("facets")
                if (gridRows.isEmpty()) add("gridEmpty")
                else for (r in gridRows.indices) add("gridRow:$r")
            } else {
                add("filters")
                add("fan")
            }
            add("foot")
        }
    }
    LaunchedEffect(tourHere) {
        if (tourHere) {
            browseModeName = GalleryBrowseMode.Fan.name
            updateFilter(GalleryFilterState())
            keys.indexOf("allHead").takeIf { it >= 0 }?.let { listState.animateScrollToItem(it) }
        }
    }

    // All Looks: three curated swatch decks on an invisible lazy Susan, plus the fan and its frame clock.
    // The active deck and upright strip persist in the session across tab switches and screen recreations.
    val decks = remember(today) { fanDecks(today) }
    val susan = rememberLazySusanController(initialDeck = session.activeDeck.coerceIn(0, decks.lastIndex))
    val clock = remember { MotionClock() }
    val fan = remember {
        val startDeck = decks[session.activeDeck.coerceIn(0, decks.lastIndex)]
        val startLook = session.fanAt.coerceIn(0, startDeck.ids.lastIndex)
        FanEngine(clock, start = startDeck.ids.size - 1 - startLook, initialIds = startDeck.ids)
    }
    SideEffect {
        susan.onSwapDeck = { deckIdx, startLookIdx ->
            val targetDeck = decks[deckIdx.coerceIn(0, decks.lastIndex)]
            fan.setDeck(targetDeck.ids, startLookIdx)
        }
    }
    LaunchedEffect(decks) {
        val curDeck = decks[susan.activeDeck.coerceIn(0, decks.lastIndex)]
        if (fan.deckIds != curDeck.ids) {
            val curId = fan.lookIdOfStrip(fan.top)
            val keepIdx = curDeck.ids.indexOf(curId).coerceAtLeast(0)
            fan.setDeck(curDeck.ids, keepIdx)
        }
    }
    LaunchedEffect(fan) { clock.run { fan.layout() } }
    LaunchedEffect(fan) { snapshotFlow { fan.deckVersion to fan.dest }.collect { (_, d) -> session.fanAt = fan.lookOfStrip(d) } }
    LaunchedEffect(susan) { snapshotFlow { susan.activeDeck }.collect { session.activeDeck = it } }
    val activeDeckObj = decks[susan.activeDeck.coerceIn(0, decks.lastIndex)]
    val chip by remember(fan) { derivedStateOf { fanGroupOf(fan.lookIdOfStrip(fan.dest)).f } }
    // Where a strip's picture and bar lie on the page (set by the fan).
    val fanRects = remember { arrayOfNulls<(Int) -> Pair<Rect, Rect?>?>(1) }
    // Once the preview has closed, the strip it came out of drops back into its slot.
    LaunchedEffect(pv.open) { if (!pv.open && fan.raised >= 0) fan.raise(false) }
    // The same actions for as long as the fan is here: new ones each time the page composed (a preview opening or
    // closing) had every strip of the fan paint its picture again, a hitch of tens of milliseconds.
    val fanOpen by rememberUpdatedState<(Look, Rect, Rect?) -> Unit> { look, pic, bar ->
        val i = fan.stripOfLookId(look.id)
        if (!pv.open && i >= 0) {
            susan.ghostAngle = 0f
            fan.raise(true, i)
            openPreview(
                look, "rack", "rack:${look.id}",
                fromRect = pic, fromBarRect = bar,
                customList = fan.deckIds.map { fanLook(it) }
            )
        }
    }
    val fanActions = remember(fan, pv) {
        FanActions(
            onOpen = { look, pic, bar -> fanOpen(look, pic, bar) },
            isRaisedHidden = { i -> pv.open && pv.context == "rack" && fan.raised == i },
            rects = fanRects
        )
    }

    // Remembered across recompositions so GalleryPreview isn't invalidated on unrelated page updates.
    val hostState = remember(state, fan, fanRects, listState, scenes, bars, density) {
        object : PreviewHost {
            override val hostScope: kotlinx.coroutines.CoroutineScope get() = scope
            override val state = state
            override var phoneDark by mutableStateOf(phoneDark)
            override var backdrop by mutableStateOf(backdrop)
            override var meshBehind by mutableStateOf(meshBehind)
            override var popOpen by mutableStateOf(pop != null)
            var onSetWallpaper: (Look) -> Unit = {}
            var onApply: (Look, Boolean, (Commit) -> Unit) -> Unit = { _, _, _ -> }
            var onSave: (Look) -> Unit = {}
            var onShare: (Look) -> Unit = {}
            var onCustomize: () -> Unit = {}
            var onSnack: (Snack) -> Unit = {}
            var onTarget: suspend (Look, String) -> PreviewTarget? = { _, _ -> null }
            override fun setWallpaper(look: Look) = onSetWallpaper(look)
            override fun apply(look: Look, asBefore: Boolean, onDone: (Commit) -> Unit) = onApply(look, asBefore, onDone)
            override fun save(look: Look) = onSave(look)
            override fun share(look: Look) = onShare(look)
            override fun customize() = onCustomize()
            override fun snack(s: Snack) = onSnack(s)
            override suspend fun target(look: Look, context: String): PreviewTarget? = onTarget(look, context)
        }
    }
    hostState.phoneDark = phoneDark
    hostState.backdrop = backdrop
    hostState.meshBehind = meshBehind
    hostState.popOpen = pop != null
    hostState.onSetWallpaper = ::askWallpaper
    hostState.onApply = { look, asBefore, onDone -> applyLook(look, asBefore, onDone = onDone) }
    hostState.onSave = ::save
    hostState.onShare = ::share
    hostState.onCustomize = ::customize
    hostState.onSnack = ::show
    hostState.onTarget = target@{ look, context ->
        val key = when (context) {
            "hero" -> if (look.id == state.hero.id) "hero:${look.id}" else "rack:${look.id}"
            "yours" -> "yours:${look.id}"
            "season" -> if (look in inSeason) "season:${look.id}" else "rack:${look.id}"
            "grid" -> "grid:${look.id}"
            "shared" -> "paste"
            else -> "rack:${look.id}"
        }
        // Closing on a look of the fan goes home to its own strip: if the look belongs to another lazy-Susan deck,
        // snap cleanly to that deck while the preview still covers the page, then hold the strip raised for shrink-back.
        if (key.startsWith("rack:")) {
            var i = fan.stripOfLookId(look.id)
            if (i < 0) {
                val targetDeckIdx = deckIndexOf(decks, look.id, preferred = susan.activeDeck)
                if (targetDeckIdx in decks.indices) {
                    val targetDeck = decks[targetDeckIdx]
                    val lookIdx = targetDeck.ids.indexOf(look.id).coerceAtLeast(0)
                    susan.snapTo(targetDeckIdx)
                    fan.setDeck(targetDeck.ids, lookIdx)
                    i = fan.stripOfLook(lookIdx)
                }
            }
            if (i >= 0) {
                fan.toFront(i)
                fan.raise(true, i, now = true)
                val viewTop0 = with(density) { appBarHeight.toPx() }
                val viewBottom0 = (rootCoords?.size?.height ?: 0) - with(density) { bottomPad.toPx() }
                withFrameNanos { }
                var rr = fanRects[0]?.invoke(i)
                if (rr == null || rr.first.top < viewTop0 || rr.first.bottom > viewBottom0) {
                    listState.scrollToItem(keys.indexOf("allHead"))
                    withFrameNanos { }
                    withFrameNanos { }
                    rr = fanRects[0]?.invoke(i)
                }
                if (rr != null) return@target PreviewTarget(rr.first, rr.second, Decor.None)
            }
        }
        val viewTop = with(density) { appBarHeight.toPx() }
        val viewBottom = (rootCoords?.size?.height ?: 0) - with(density) { bottomPad.toPx() }
        fun visible(r: Rect?) = r != null && r.top >= viewTop && r.bottom <= viewBottom
        withFrameNanos { }
        var r = boundsOf(scenes, key)
        if (!visible(r) && context != "shared") {
            // Scroll the card under the preview into view first (the preview still covers the page).
            val targetKey = when {
                context == "yours" -> "yours"
                key.startsWith("season:") -> "season"
                key.startsWith("hero:") -> "hero"
                key.startsWith("grid:") -> {
                    val rowIdx = gridRows.indexOfFirst { row -> row.any { it.id == look.id } }
                    if (rowIdx >= 0) "gridRow:$rowIdx" else "allHead"
                }
                else -> "allHead"
            }
            val idx = keys.indexOf(targetKey).takeIf { it >= 0 }
            if (idx != null) {
                listState.scrollToItem(idx, if (key.startsWith("rack:")) 0 else -with(density) { 200.dp.roundToPx() })
                withFrameNanos { }
                withFrameNanos { }
                r = boundsOf(scenes, key)
            }
        }
        if (r == null) null else PreviewTarget(r, boundsOf(bars, key), decorOf(key, look))
    }
    val host: PreviewHost = hostState

    val showTitle by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > with(density) { 56.dp.toPx() } } }
    // The blur under the top bar comes in over the first 40 dp of scroll; its tint comes down with the small title.
    val topBlurState = remember(density, listState) {
        derivedStateOf {
            if (listState.firstVisibleItemIndex > 0) 1f
            else (listState.firstVisibleItemScrollOffset / with(density) { TOP_BLUR_RAMP.toPx() }).coerceIn(0f, 1f)
        }
    }
    val titleIn = remember { Animatable(if (showTitle) 1f else 0f) }
    LaunchedEffect(showTitle) { titleIn.animateTo(if (showTitle) 1f else 0f, Springs.spatial()) }
    // Behind the number picker and How Looks Work: a light blur of the page and a faint scrim, coming in with the card
    // or the sheet. The last popup's strengths stay while it goes.
    val popBlur = remember { Animatable(0f) }
    val popScrim = when (pop) {
        is Pop.Picker -> PICKER_SCRIM
        is Pop.Info -> SHEET_SCRIM
        else -> null
    }
    var lastPopScrim by remember { mutableStateOf(PICKER_SCRIM) }
    if (popScrim != null) lastPopScrim = popScrim
    val popBlurSigma = lastPopScrim.sigma
    val popScrimAlpha = if (phoneDark) lastPopScrim.dark else lastPopScrim.light
    LaunchedEffect(popScrim != null, blurOn) {
        if (!blurOn) popBlur.snapTo(0f)
        else if (popScrim != null) popBlur.animateTo(1f, Springs.spatial())
        // The picker goes at once; the sheet slides away on the same spring it came in on.
        else popBlur.animateTo(0f, if (lastPopScrim === SHEET_SCRIM) Springs.spatial() else Springs.effects())
    }
    // At the very top of the page the pill always shows, however the page got there (the title's scroll to the top, a
    // chip): the shell only hears scrolls a finger makes.
    LaunchedEffect(listState) { snapshotFlow { listState.canScrollBackward }.collect { if (!it) chrome.revealPill() } }
    // The page glow drifts only while the top of the page is in sight; scrolled down, the page can rest.
    val glowAway by remember { derivedStateOf { listState.firstVisibleItemIndex > 1 } }
    // Read through a derived state: pv.covering reads the window's bounds, and the page read straight from them
    // composed again on every frame of an opening, which painted the fan's strips again each time.
    val coveringState = remember(pv) { derivedStateOf { pv.covering } }
    val covering by coveringState
    val glowClock = rememberMeshClock(isPaused = glowAway || covering, frameGapMs = PAGE_GLOW_FRAME_GAP_MS)

    // Open the preview straight away (screenshot tests).
    val openOnStart = LocalGalleryOpenPreview.current
    LaunchedEffect(openOnStart) {
        val (id, search) = openOnStart ?: return@LaunchedEffect
        val look = state.find(id) ?: return@LaunchedEffect
        openPreview(look, "rack", null)
        delay(700)
        if (search) { pv.search = true; pv.searchReveal.snapTo(1f) }
    }

    CompositionLocalProvider(
        LocalWallpaperStore provides store,
        LocalGalleryBackdrop provides backdrop,
        LocalSystemWallpaperInfo provides wallInfo,
        LocalGallerySchemes provides gallerySchemes,
        LocalGalleryDynamicColorActive provides isDynamicColorActive
    ) {
        Box(modifier.fillMaxSize().onGloballyPositioned { rootCoords = it }) {
            // Colors only: the mesh the windows look through to, drawn behind the page (the real wallpaper needs nothing:
            // Android draws it behind the window). Skipped while a full-screen preview covers it with its own opaque wallpaper.
            if (meshBehind && (!covering || hasClearHoles)) {
                val backdropBlurCache = remember { GalleryBlurEffectCache() }
                WallMesh(
                    wallColors,
                    Modifier.fillMaxSize().graphicsLayer {
                        renderEffect = backdropBlurCache.forRadius(pv.backdropBlur)
                    }
                )
            }
            // Offscreen compositing layer only while a visible window clears its shape (BlendMode.Clear); skipped otherwise.
            Box(
                Modifier
                    .fillMaxSize()
                    .then(
                        if (hasClearHoles) Modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                        else Modifier
                    )
            ) {
                // The top bar: back, the small title once the big one has scrolled away, and How Looks Work.
                val topBar = @Composable { m: Modifier ->
                    GalleryTopBar(
                        showTitle,
                        onBack = chrome.onBack,
                        onTitle = { scope.launch { scrollToTop(listState) } },
                        more = { TopBarAction(Symbols.Info, "How Looks Work", { info() }) },
                        modifier = m.padding(top = statusTop).semantics { isTraversalGroup = true; traversalIndex = -2f }
                    )
                }
                // While the system blurs, the list runs on under the top bar.
                val listTop = if (blurOn) appBarHeight else 0.dp
                val listTopPx = with(density) { listTop.roundToPx() }
                val list = @Composable { m: Modifier ->
                    LazyColumn(
                        state = listState,
                        modifier = m.fillMaxWidth().onSizeChanged { listHeight = it.height - listTopPx },
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(
                            start = GalleryGutter, end = GalleryGutter, top = listTop, bottom = bottomPad + 16.dp
                        )
                    ) {
                        items(keys, key = { it }, contentType = { if (it.startsWith("gridRow:")) "gridRow" else it }) { key ->
                            when (key) {
                                "title" -> DisplayTitle()
                                "hero" -> HeroB(
                                    state.hero, state, phoneDark, today,
                                    registerScene = { scenes["hero:${state.hero.id}"] = it }, registerBar = { bars["hero:${state.hero.id}"] = it },
                                    onOpen = { openPreview(state.hero, "hero", "hero:${state.hero.id}") },
                                    onApply = { applyLook(state.hero) }, onCustomize = ::customize
                                )
                                "yoursHead" -> SectionTitle("Yours", count = state.saved.size.takeIf { it > 0 }) {
                                    Box(Modifier.onGloballyPositioned { scenes["paste"] = it; bars.remove("paste") }) {
                                        TonalIconButton("Paste a Code", Symbols.ContentPaste, ::paste)
                                    }
                                }
                                "yours" -> YoursRowB(
                                    state, phoneDark,
                                    register = { id, c -> scenes["yours:$id"] = c }, registerBar = { id, c -> bars["yours:$id"] = c },
                                    onOpen = { look -> openPreview(look, "yours", "yours:${look.id}") },
                                    onMenu = { anchor, kind, look -> tileMenu(anchor, kind, look) },
                                    onSaveCurrent = { save(state.current) },
                                    rootCoords = { rootCoords },
                                    onMoveSaved = { id, delta -> state.moveSavedById(id, delta) }
                                )
                                "season" -> SeasonSection(
                                    season, inSeason, state, phoneDark,
                                    register = { k, c -> scenes[k] = c }, registerBar = { k, c -> bars[k] = c },
                                    onOpen = { look -> openPreview(look, "season", "season:${look.id}") },
                                    onApply = { look -> applyLook(look) }, onCustomize = ::customize,
                                    onShuffle = { session.suggestionOffset++ }
                                )
                                // The counter says where the fan is in the active set; the toggle switches between Fan and Grid views.
                                "allHead" -> SectionTitle(
                                    title = "All Looks",
                                    count = if (showGrid) filteredLooks.size else null,
                                    badge = if (showGrid) null else ({
                                        FanCounter(fan, { rootCoords }) { anchor ->
                                            pop = Pop.Picker(anchor, fan.lookOfStrip(fan.dest), fan.deckIds) { k ->
                                                fan.show(fan.stripOfLook(k))
                                                scope.launch { listState.animateScrollToItem(keys.indexOf("allHead")) }
                                            }
                                        }
                                    }),
                                    trailing = {
                                        GalleryBrowseModeToggle(
                                            mode = if (showGrid) GalleryBrowseMode.Grid else GalleryBrowseMode.Fan,
                                            onMode = { nextMode ->
                                                browseModeName = nextMode.name
                                                if (nextMode == GalleryBrowseMode.Fan && filterState.isActive) {
                                                    updateFilter(filterState.clear())
                                                }
                                            }
                                        )
                                    }
                                )
                                "filters" -> FanChips(
                                    selected = if (showGrid) filterState.category else chip,
                                    onPick = { f ->
                                        if (showGrid) {
                                            updateFilter(filterState.copy(category = if (filterState.category == f) null else f))
                                        } else {
                                            val localGroup = activeDeckObj.groups.firstOrNull { it.f == f }
                                            if (localGroup != null && localGroup.ids.isNotEmpty()) {
                                                val targetStrip = fan.stripOfLookId(localGroup.ids[0])
                                                if (targetStrip >= 0) fan.show(targetStrip)
                                            } else {
                                                val curIdx = susan.activeDeck
                                                val targetDeckIdx = (1..decks.size)
                                                    .map { (curIdx + it) % decks.size }
                                                    .firstOrNull { idx -> decks[idx].groups.any { it.f == f && it.ids.isNotEmpty() } }
                                                if (targetDeckIdx != null) {
                                                    val targetDeck = decks[targetDeckIdx]
                                                    val firstId = targetDeck.groups.first { it.f == f }.ids[0]
                                                    val startLookIdx = targetDeck.ids.indexOf(firstId).coerceAtLeast(0)
                                                    susan.spinTo(targetDeckIdx, direction = +1, startLookIndex = startLookIdx, byHand = false)
                                                }
                                            }
                                            scope.launch { listState.animateScrollToItem(keys.indexOf("allHead")) }
                                        }
                                    }
                                )
                                "facets" -> GallerySearchAndFacets(
                                    filter = filterState,
                                    resultCount = filteredLooks.size,
                                    totalCount = catalogLooks.size,
                                    onChange = ::updateFilter
                                )
                                "gridEmpty" -> GalleryEmptyGrid(onClear = { updateFilter(filterState.clear()) })
                                "fan" -> Column(
                                    modifier = Modifier.fillMaxWidth().tutorialSpot(TutorialManager.GALLERY_STEP),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    val fanRoom = if (listHeight > 0) {
                                        val avail = with(density) { listHeight.toDp() } -
                                            (bottomPad - com.pixel.intelligentsearch.feature.tabs.PILL_HEIGHT - com.pixel.intelligentsearch.feature.tabs.PILL_BOTTOM_GAP) - 112.dp
                                        if (avail > 0.dp) avail else Dp.Unspecified
                                    } else Dp.Unspecified
                                    Box(Modifier.fillMaxWidth().lazySusanStage(susan)) {
                                        SwatchFan(
                                            fan, phoneDark, GalleryGutter, wallColors,
                                            fanActions,
                                            rootCoords = { rootCoords },
                                            room = fanRoom,
                                            deckLabel = activeDeckObj.name,
                                            onNextDeck = { susan.stepDeck(+1, byHand = true) },
                                            onPrevDeck = { susan.stepDeck(-1, byHand = true) }
                                        )
                                    }
                                    LazySusanHandle(
                                        controller = susan,
                                        decks = decks,
                                        engine = fan,
                                        hintPaused = pv.open || pop != null
                                    )
                                }
                                "foot" -> Footer()
                                else -> if (key.startsWith("gridRow:")) {
                                    val rowIndex = key.removePrefix("gridRow:").toIntOrNull()
                                    val rowLooks = if (rowIndex != null) gridRows.getOrNull(rowIndex) else null
                                    if (rowLooks != null) {
                                        GalleryGridRow(
                                            rowLooks = rowLooks,
                                            columns = gridColumns,
                                            state = state,
                                            phoneDark = phoneDark,
                                            register = { k, c -> scenes[k] = c },
                                            registerBar = { k, c -> bars[k] = c },
                                            onOpen = { look -> openPreview(look, "grid", "grid:${look.id}", customList = filteredLooks) },
                                            split = gridTwoPaneSplit
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                // The page (not drawn while the full preview covers it), with the page glow at its top.
                val popupBlurCache = remember { GalleryPopupBlurCache() }
                Box(
                    Modifier
                        .fillMaxSize()
                        .then(if (covering || pop != null) Modifier.clearAndSetSemantics { } else Modifier)
                        // Under the open preview or a popup a keyboard can't reach the page either (Tab went on to its buttons
                        // unseen, and Enter opened How Looks Work over the preview).
                        .focusProperties { onEnter = { if (pv.open || pop != null) cancelFocusChange() } }
                        .focusGroup()
                        .drawWithContent {
                            // Covered, it shows nothing but stays drawn: the fan's strips keep their pictures, so the
                            // first frame of a close doesn't paint them all again.
                            if (covering) clipRect(0f, 0f, 0f, 0f) { this@drawWithContent.drawContent() }
                            else drawContent()
                        }
                        // Behind the number picker and How Looks Work everything on the page blurs as they come in.
                        // Skipped while the page is occluded by the full preview.
                        .then(
                            if (blurOn) {
                                Modifier.graphicsLayer {
                                    renderEffect = if (coveringState.value) {
                                        null
                                    } else {
                                        popupBlurCache.forPopup(popBlurSigma, popBlur.value, density)
                                    }
                                }
                            } else Modifier
                        )
                ) {
                    if (blurOn) {
                        val pillBlur = LocalPillBlur.current
                        // Fade out the inner top/bottom band blurs as the full-screen popup blur takes over so we never
                        // stack a full-screen blurBands pass underneath popupBlurEffect.
                        val topStrength = remember(coveringState, topBlurState, popBlur) {
                            {
                                val popFade = (1f - popBlur.value).coerceIn(0f, 1f)
                                if (coveringState.value || popFade <= 0.01f) 0f else topBlurState.value * popFade
                            }
                        }
                        val bottomBlur = remember(pillBlur, coveringState, popBlur) {
                            pillBlur?.let {
                                PillBlur(it.height) {
                                    val popFade = (1f - popBlur.value).coerceIn(0f, 1f)
                                    if (coveringState.value || popFade <= 0.01f) 0f else it.strength() * popFade
                                }
                            }
                        }
                        // The page runs on under the top bar and the pill, and softens into a blur there.
                        Box(
                            Modifier
                                .fillMaxSize()
                                .blurBands(top = appBarHeight + BLUR_SHARP_GAP, topStrength = topStrength, bottom = bottomBlur)
                                .background(scheme.background)
                                .pageGlow(clock = glowClock)
                        ) { list(Modifier.fillMaxSize()) }
                        Box(Modifier.fillMaxWidth().height(appBarHeight + BLUR_SHARP_GAP).topBarTint(appBarHeight, appBarHeight + BLUR_SHARP_GAP, { if (coveringState.value) 0f else titleIn.value }, slide = true))
                        topBar(Modifier)
                    } else {
                        Column(Modifier.fillMaxSize().background(scheme.background).pageGlow(clock = glowClock)) {
                            topBar(Modifier)
                            list(Modifier.weight(1f))
                        }
                    }
                }

                // The full preview: a window grown from the card to the whole screen.
                BoxWithConstraints(
                    Modifier
                        .fillMaxSize()
                        .then(if (pop != null) Modifier.clearAndSetSemantics { } else Modifier)
                        .focusProperties { onEnter = { if (pop != null) cancelFocusChange() } }
                        .focusGroup()
                ) {
                    val w = constraints.maxWidth.toFloat()
                    val h = constraints.maxHeight.toFloat()
                    GalleryPreview(pv, host, blurAvailable, w, h)
                }

                // Over the page, above the pill. Over the full preview, on whichever side of the bar has more room: just
                // under the top row, or (the bar moved up there) just over the notes and buttons at the bottom, so it never
                // covers the bar being previewed, the top row or the buttons.
                val snackFromTop = pv.open && pv.barTop - pv.topEnd >= pv.notesTop - pv.barBottom
                PreviewSnackbar(
                    snack,
                    bottom = if (pv.open) with(density) { pv.lowReach.toDp() } + 8.dp else bottomPad + 8.dp,
                    top = if (snackFromTop) with(density) { pv.topEnd.toDp() } + 8.dp else null,
                    onDismiss = { snack = null },
                    modifier = Modifier.align(if (snackFromTop) Alignment.TopCenter else Alignment.BottomCenter)
                )

                if (blurOn) Box(Modifier.fillMaxSize().drawBehind { drawRect(Color.Black, alpha = popScrimAlpha * popBlur.value.coerceIn(0f, 1f)) })
                PopLayer(pop, phoneDark, onClose = { pop = null }, snack = ::show, sheetDims = !blurOn)
            }
        }
    }
}

/** What shows behind a popup while the system blurs: the page blurred this much, under a black scrim this strong. */
private class PopScrim(val sigma: Dp, val dark: Float, val light: Float)

private val PICKER_SCRIM = PopScrim(6.dp, dark = 0.10f, light = 0.05f)
private val SHEET_SCRIM = PopScrim(10.dp, dark = 0.20f, light = 0.11f)

/** Caches a [BlurEffect] by pixel radius so draw-phase layer evaluations do not allocate per frame. */
internal class GalleryBlurEffectCache {
    private var lastRadius = Float.NaN
    private var cached: androidx.compose.ui.graphics.RenderEffect? = null

    fun forRadius(radiusPx: Float): androidx.compose.ui.graphics.RenderEffect? {
        if (radiusPx <= 0.5f) {
            lastRadius = 0f
            cached = null
            return null
        }
        val quantized = (radiusPx * 2f).toInt() * 0.5f
        if (quantized == lastRadius) return cached
        lastRadius = quantized
        cached = BlurEffect(quantized, quantized, TileMode.Clamp)
        return cached
    }
}

/** Caches [popupBlurEffect] across steady frames while popup sigma and progress remain unchanged. */
private class GalleryPopupBlurCache {
    private var lastSigma = Dp.Unspecified
    private var lastProgress = Float.NaN
    private var lastDensity = Float.NaN
    private var cached: androidx.compose.ui.graphics.RenderEffect? = null

    fun forPopup(sigma: Dp, progress: Float, density: androidx.compose.ui.unit.Density): androidx.compose.ui.graphics.RenderEffect? {
        if (progress <= 0.004f) {
            lastProgress = 0f
            cached = null
            return null
        }
        val clamped = progress.coerceAtMost(1f)
        if (sigma == lastSigma && clamped == lastProgress && density.density == lastDensity) return cached
        lastSigma = sigma
        lastProgress = clamped
        lastDensity = density.density
        cached = popupBlurEffect(sigma, clamped, density)
        return cached
    }
}
