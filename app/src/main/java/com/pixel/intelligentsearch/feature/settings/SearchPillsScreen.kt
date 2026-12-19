package com.pixel.intelligentsearch.feature.settings

import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import androidx.activity.compose.BackHandler
import com.pixel.intelligentsearch.core.theme.pageTrack
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import com.pixel.intelligentsearch.core.data.settings.SearchPillProfiles
import android.content.Context
import android.content.SharedPreferences
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.flow.first
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.core.graphics.createBitmap
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText

// SEARCH PILLS SCREEN
// -----------------------------------------------------------------------------------------
private val nativeAppIconCache = com.pixel.intelligentsearch.core.ui.imageBitmapLruCache<String>(heapDivisor = 32)

internal fun clearNativeAppIconCache() {
    nativeAppIconCache.evictAll()
}

fun peekNativeAppIcon(packageName: String): androidx.compose.ui.graphics.ImageBitmap? = nativeAppIconCache.get(packageName)

fun getNativeAppIcon(context: Context, packageName: String): androidx.compose.ui.graphics.ImageBitmap? {
    val cached = nativeAppIconCache.get(packageName)
    if (cached != null) return cached
    return try {
        val pm = context.packageManager
        val drawable = pm.getApplicationIcon(packageName)
        val bitmap = if (drawable is android.graphics.drawable.BitmapDrawable && drawable.bitmap != null) {
            drawable.bitmap
        } else {
            val d = drawable.mutate()
            val width = (if (d.intrinsicWidth > 0) d.intrinsicWidth else 96).coerceIn(1, 192)
            val height = (if (d.intrinsicHeight > 0) d.intrinsicHeight else 96).coerceIn(1, 192)
            val bmp = createBitmap(
                width,
                height,
                android.graphics.Bitmap.Config.ARGB_8888
            )
            val canvas = android.graphics.Canvas(bmp)
            d.setBounds(0, 0, canvas.width, canvas.height)
            d.draw(canvas)
            bmp
        }
        val imgBitmap = bitmap.asImageBitmap()
        nativeAppIconCache.put(packageName, imgBitmap)
        imgBitmap
    } catch (e: Exception) {
        null
    }
}

data class AppPickerItem(
    val packageName: String,
    val label: String
)

@Composable
fun SearchPillsScreen(
    prefs: SharedPreferences,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val profiles = remember(prefs) { SearchPillProfiles(prefs) }
    var activeProfile by remember { mutableIntStateOf(profiles.activeProfile) }
    // Resolve installed default pills once off-main so opening, switching profiles, and resetting never block on IPC.
    val installedDefaultsState = produceState<Set<String>?>(initialValue = null, context) {
        value = withContext(Dispatchers.IO) { installedDefaultPills(context) }
    }
    fun shown(pills: List<String>, installed: Set<String>? = installedDefaultsState.value): List<String> =
        if (installed == null) pills.filter { it !in DEFAULT_PILL_SET }
        else pills.filter { pkg -> pkg !in DEFAULT_PILL_SET || pkg in installed }
    val rawPillListState = remember { mutableStateOf(profiles.pills()) }
    // One state object, so drag handlers never write a stale copy.
    val localPillList by remember {
        derivedStateOf { shown(rawPillListState.value, installedDefaultsState.value) }
    }
    val waitingForDefaultCheck = installedDefaultsState.value == null && rawPillListState.value.any { it in DEFAULT_PILL_SET }
    var resetCounter by remember { mutableIntStateOf(0) }
    // Pills Reset brought back, each with how many times: a new key gives each a fresh card that slides in.
    var revived by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }

    fun persistPills(newPills: List<String>) {
        rawPillListState.value = newPills
        profiles.setPills(newPills)
    }

    // Pills swiped away and still flying off screen: gone as far as the user is concerned, saved once clear of the
    // edge, or at once if the list goes first (the page closes, the picker opens, the profile changes).
    val leavingPills = remember { mutableStateListOf<String>() }
    fun finishLeaving(packageName: String) {
        if (leavingPills.remove(packageName)) persistPills(localPillList - packageName)
    }
    fun flushLeaving() {
        if (leavingPills.isEmpty()) return
        val gone = leavingPills.toSet()
        leavingPills.clear()
        persistPills(localPillList - gone)
    }

    // Pills to slide in from the right when next shown (after Reset, or added from the picker), each with its place
    // in the ripple. Asked for under [enterRound]; anything not shown soon after (scrolled out of view) just appears.
    var enteringPills by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    var enterRound by remember { mutableIntStateOf(0) }
    fun slideIn(packages: List<String>) {
        enteringPills = packages.withIndex().associate { (i, pkg) -> pkg to i }
        enterRound++
    }

    // In-flight reorder drop animation: cancelled or committed before profile switches, resets or opening the picker
    // so a delayed commit can never write into the wrong profile.
    var dropJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var dropProfileId by remember { mutableIntStateOf(-1) }
    var commitPendingDrop by remember { mutableStateOf<(() -> Unit)?>(null) }
    var clearDragState by remember { mutableStateOf<(() -> Unit)?>(null) }
    fun flushPendingDrop(commit: Boolean) {
        dropJob?.cancel()
        dropJob = null
        val pendingCommit = commitPendingDrop
        val pendingProfile = dropProfileId
        commitPendingDrop = null
        dropProfileId = -1
        if (commit && pendingCommit != null && pendingProfile == activeProfile) {
            pendingCommit()
        }
        clearDragState?.invoke()
    }

    fun switchProfile(id: Int) {
        if (id == activeProfile) return
        flushPendingDrop(commit = true)
        flushLeaving()
        enteringPills = emptyMap()
        rawPillListState.value = profiles.switchTo(id)
        activeProfile = id
        resetCounter++
    }

    // TalkBack's way to reorder: moves a pill one place, as dragging it over its neighbour does.
    fun movePill(packageName: String, by: Int): Boolean {
        val from = localPillList.indexOf(packageName)
        val to = from + by
        if (from == -1 || to !in localPillList.indices) return false
        persistPills(localPillList.toMutableList().apply { add(to, removeAt(from)) })
        return true
    }

    var showAppPicker by remember { mutableStateOf(false) }
    var installedApps by remember { mutableStateOf<List<AppPickerItem>>(emptyList()) }
    var isAppsLoading by remember { mutableStateOf(false) }
    var multiSelectMode by remember { mutableStateOf(false) }
    var selectedApps by remember { mutableStateOf(setOf<String>()) }
    var showMaxWarning by remember { mutableStateOf(false) }
    // The picker's search, opened from the magnifier into a pill at the bottom; leaving the picker closes and clears it.
    var pickerSearching by remember { mutableStateOf(false) }
    val appSearchField = remember { TextFieldState() }
    val appSearchQuery = appSearchField.text.toString()
    LaunchedEffect(showAppPicker) {
        if (!showAppPicker) {
            pickerSearching = false
            appSearchField.clearText()
        }
    }

    LaunchedEffect(showAppPicker) {
        if (showAppPicker && installedApps.isEmpty()) {
            isAppsLoading = true
            try {
                val apps = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val pm = context.packageManager
                    val intent = android.content.Intent(android.content.Intent.ACTION_MAIN, null).apply {
                        addCategory(android.content.Intent.CATEGORY_LAUNCHER)
                    }
                    val resolveInfoList = pm.queryIntentActivities(intent, 0)
                    // Labels only: icons are drawn per row as it comes into view, so the list doesn't wait for all of them.
                    resolveInfoList.asSequence()
                        .distinctBy { it.activityInfo.packageName }
                        .map { AppPickerItem(packageName = it.activityInfo.packageName, label = it.loadLabel(pm).toString()) }
                        // Installed AI assistants lead the list: their pills ask them the search.
                        .sortedWith(compareBy({ com.pixel.intelligentsearch.core.bangs.AiAssistants.forPackage(it.packageName) == null }, { it.label.lowercase() }))
                        .toList()
                }
                installedApps = apps
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("IntelligentSearch", "Unexpected error", e)
            } finally {
                isAppsLoading = false
            }
        }
    }

    LaunchedEffect(Unit) { profiles.ensureDefaultSaved() }

    // System back steps out of multi-select, then out of the picker, as the toolbar's back button does.
    BackHandler(enabled = showAppPicker) {
        if (multiSelectMode) {
            multiSelectMode = false
            selectedApps = emptySet()
        } else {
            showAppPicker = false
        }
    }
    // Back closes the picker's search first.
    BackHandler(enabled = showAppPicker && pickerSearching) {
        pickerSearching = false
        appSearchField.clearText()
    }

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            SettingsTopBar(
                when {
                    showAppPicker && multiSelectMode -> "${selectedApps.size} Selected"
                    showAppPicker -> "Add Applications"
                    else -> "Quick Panel Apps"
                },
                onBack = {
                    if (showAppPicker && multiSelectMode) {
                        multiSelectMode = false
                        selectedApps = emptySet()
                    } else if (showAppPicker) {
                        showAppPicker = false
                    } else {
                        onBack()
                    }
                },
                backIcon = if (showAppPicker && multiSelectMode) Symbols.Outlined.Close else Symbols.AutoMirrored.Outlined.ArrowBack,
                actions = {
                    if (showAppPicker && multiSelectMode) {
                        IconButton(
                            enabled = installedDefaultsState.value != null,
                            onClick = {
                                if (installedDefaultsState.value == null) return@IconButton
                                val currentList = localPillList.toMutableList()
                            val newApps = selectedApps.filter { !currentList.contains(it) }
                            if (currentList.size + newApps.size > SearchPillProfiles.MAX_PILLS) {
                                showMaxWarning = true
                            } else {
                                currentList.addAll(newApps)
                                resetCounter++
                                persistPills(currentList)
                                slideIn(newApps)
                                multiSelectMode = false
                                selectedApps = emptySet()
                                showAppPicker = false
                            }
                        }) {
                            Icon(Symbols.Outlined.Check, contentDescription = "Add Selected")
                        }
                    } else if (showAppPicker) {
                        SearchToggleButton(open = pickerSearching, onToggle = {
                            if (pickerSearching) appSearchField.clearText()
                            pickerSearching = !pickerSearching
                        })
                    } else {
                        ProfileStateActions(
                            profile = activeProfile,
                            enabled = !waitingForDefaultCheck,
                            onReset = {
                                flushPendingDrop(commit = false)
                                // Reset puts back the saved list, so a pill still flying off stays. Only the pills
                                // that were missing (swiped away, or still flying off) slide back in; the rest stay put.
                                val visibleBefore = (localPillList - leavingPills.toSet()).toSet()
                                leavingPills.clear()
                                val resetRaw = profiles.resetToSaved()
                                val saved = shown(resetRaw)
                                val missing = saved.filter { it !in visibleBefore }
                                revived = revived + missing.associateWith { (revived[it] ?: 0) + 1 }
                                rawPillListState.value = resetRaw
                                slideIn(missing)
                            },
                            // A pill flying off is already gone: it isn't part of what's saved.
                            onSave = {
                                flushPendingDrop(commit = true)
                                profiles.saveState(localPillList - leavingPills.toSet())
                            }
                        )
                        IconButton(
                            enabled = !waitingForDefaultCheck,
                            onClick = {
                                if (waitingForDefaultCheck) return@IconButton
                                flushPendingDrop(commit = true)
                                if (localPillList.size - leavingPills.size >= SearchPillProfiles.MAX_PILLS) {
                                    showMaxWarning = true
                                } else {
                                    showAppPicker = true
                                }
                            }
                        ) {
                            Icon(Symbols.Outlined.Add, contentDescription = "Add Pill")
                        }
                    }
                }
            )
        }
    ) { padding ->
        if (showMaxWarning) {
            AlertDialog(
                onDismissRequest = { showMaxWarning = false },
                properties = com.pixel.intelligentsearch.core.ui.rememberBlurredDialogProperties(),
                title = { Text("Quick App Panel Is Full", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge) },
                text = { Text("It holds up to ${SearchPillProfiles.MAX_PILLS} apps. Remove one to add another.", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.verticalScroll(rememberScrollState())) },
                confirmButton = {
                    TextButton(onClick = { showMaxWarning = false }) {
                        Text("OK", style = MaterialTheme.typography.labelLarge)
                    }
                }
            )
        }

        if (showAppPicker) {
            val filteredApps = remember(installedApps, appSearchQuery) {
                if (appSearchQuery.isBlank()) installedApps
                else installedApps.filter {
                    it.label.contains(appSearchQuery, ignoreCase = true) ||
                    it.packageName.contains(appSearchQuery, ignoreCase = true)
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
            Column(modifier = Modifier.fillMaxSize()) {
                if (isAppsLoading) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        com.pixel.intelligentsearch.core.ui.expressive.ExpressiveLoadingIndicator(modifier = Modifier.testTag(com.pixel.intelligentsearch.core.ui.LOADING_INDICATOR_TAG))
                    }
                } else {
                    // The same container and rows as Manage Hidden Apps, without the switch: tapping an app adds it.
                    com.pixel.intelligentsearch.core.ui.expressive.MatteShell(
                        shape = RoundedCornerShape(24.dp),
                        containerColor = MaterialTheme.colorScheme.pageTrack(0.5f),
                        border = null,
                        modifier = Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp)
                    ) {
                    val localPillSet = remember(localPillList) { localPillList.toSet() }
                    androidx.compose.foundation.lazy.LazyColumn(
                        modifier = Modifier.fillMaxSize().padding(vertical = 8.dp).underBottomSearch(pickerSearching),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = if (pickerSearching) PILL_CLEARANCE else 0.dp),
                        // Rows (and their icons) are made a little ahead of a scroll and kept a little behind it.
                        cacheWindow = remember { androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow(ahead = AppListAhead, behind = AppListBehind) }
                    ) {
                        items(filteredApps.size, key = { filteredApps[it].packageName }, contentType = { "picker_app" }) { index ->
                            val appItem = filteredApps[index]
                            val packageName = appItem.packageName
                            val isSelected = selectedApps.contains(packageName)
                            val isAlreadyAdded = localPillSet.contains(packageName)
                            // Cached icons show at once; others are rasterized off the main thread.
                            val appIcon by produceState(peekNativeAppIcon(packageName), packageName) {
                                value = withContext(Dispatchers.IO) { getNativeAppIcon(context, packageName) }
                            }

                            SettingsAppRow(
                                title = appItem.label,
                                subtitle = when {
                                    isAlreadyAdded -> "Already Added."
                                    com.pixel.intelligentsearch.core.bangs.AiAssistants.forPackage(packageName) != null -> "AI Assistant. Its Pill Asks It Your Search."
                                    // An app without a label of its own is already titled by its package name.
                                    appItem.label == packageName -> ""
                                    else -> packageName.breakableAtDots()
                                },
                                icon = appIcon ?: Symbols.Outlined.Apps,
                                selected = isSelected,
                                onClick = {
                                    if (multiSelectMode) {
                                        if (!isAlreadyAdded) {
                                            selectedApps = if (isSelected) selectedApps - packageName else selectedApps + packageName
                                            if (selectedApps.isEmpty()) multiSelectMode = false
                                        }
                                    } else if (installedDefaultsState.value != null) {
                                        if (!isAlreadyAdded) {
                                            if (localPillList.size >= SearchPillProfiles.MAX_PILLS) {
                                                showMaxWarning = true
                                            } else {
                                                val updated = localPillList + packageName
                                                resetCounter++
                                                persistPills(updated)
                                                slideIn(listOf(packageName))
                                                showAppPicker = false
                                            }
                                        } else {
                                            showAppPicker = false
                                        }
                                    }
                                },
                                onLongClick = {
                                    if (!multiSelectMode && !isAlreadyAdded) {
                                        multiSelectMode = true
                                        selectedApps = setOf(packageName)
                                    }
                                },
                                // Nor over the selected row below it.
                                showDivider = index < filteredApps.size - 1 &&
                                    filteredApps[index + 1].packageName !in selectedApps
                            )
                        }
                        if (filteredApps.isEmpty() && appSearchQuery.isNotBlank()) {
                            item(key = "no_match", contentType = "empty") { NoAppsMatch(appSearchQuery) }
                        }
                    }
                    }
                }
            }
            BottomSearchPill(
                open = pickerSearching,
                query = appSearchField,
                placeholder = "Search Apps",
                modifier = Modifier.align(Alignment.BottomCenter)
            )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                // Segmented Profile Bar: each profile's outlined icon, filled while it is the active one.
                ProfileSelector(
                    count = SearchPillProfiles.PROFILE_COUNT,
                    selected = activeProfile,
                    onSelect = { id -> switchProfile(id) },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                )

                if (waitingForDefaultCheck) {
                    Box(modifier = Modifier.weight(1f).fillMaxWidth())
                } else if (localPillList.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                    ) {
                        com.pixel.intelligentsearch.core.ui.expressive.MatteShell(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            shape = RoundedCornerShape(24.dp),
                            containerColor = MaterialTheme.colorScheme.pageTrack(0.4f),
                            border = null
                        ) {
                            Column(
                                modifier = Modifier.padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(
                                    Symbols.Outlined.AccountCircle,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(48.dp)
                                )
                                Text(
                                    "Profile $activeProfile Is Empty",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    "Tap + to Add Apps to Profile $activeProfile. Changes Apply Right Away.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontFamily = com.pixel.intelligentsearch.core.theme.GoogleSansFlex,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                )
                                Button(
                                    onClick = {
                                        flushPendingDrop(commit = true)
                                        if (localPillList.size >= SearchPillProfiles.MAX_PILLS) {
                                            showMaxWarning = true
                                        } else {
                                            showAppPicker = true
                                        }
                                    },
                                    shape = RoundedCornerShape(16.dp)
                                ) {
                                    Icon(Symbols.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Add Applications")
                                }
                            }
                        }
                    }
                } else {
                    val view = LocalView.current
                    val hapticEngine = remember(context) { com.pixel.intelligentsearch.core.haptics.PixelHapticEngine.get(context) }
                    var draggingPackage by remember { mutableStateOf<String?>(null) }
                    var dragStartIndex by remember { mutableIntStateOf(-1) }
                    var targetSlotIndex by remember { mutableIntStateOf(-1) }
                    var itemDragOffset by remember { mutableFloatStateOf(0f) }
                    // Where the dragged row was placed when picked up, how far the list has scrolled under it since, and
                    // where the list places it now. In view these agree; scrolled out of view, the list keeps the row
                    // just past its edge instead, and the card is drawn from where its place really is.
                    var dragStartRowTop by remember { mutableFloatStateOf(0f) }
                    var dragScrolled by remember { mutableFloatStateOf(0f) }
                    var draggedRowTop by remember { mutableFloatStateOf(0f) }
                    var isDropping by remember { mutableStateOf(false) }
                    var wasReordered by remember { mutableStateOf(false) }
                    val density = LocalDensity.current
                    val defaultItemHeight = with(density) { 86.dp.toPx() }
                    var measuredItemHeight by remember { mutableFloatStateOf(defaultItemHeight) }
                    var autoScrollVelocity by remember { mutableFloatStateOf(0f) }
                    val listState = rememberLazyListState()
                    val coroutineScope = rememberCoroutineScope()
                    val animationsOn by com.pixel.intelligentsearch.core.ui.rememberAnimationsEnabled()

                    SideEffect {
                        clearDragState = {
                            autoScrollVelocity = 0f
                            draggingPackage = null
                            dragStartIndex = -1
                            targetSlotIndex = -1
                            itemDragOffset = 0f
                            isDropping = false
                        }
                    }

                    // The list going away (page closed, picker opened) saves any pill still dropping or flying off.
                    DisposableEffect(Unit) {
                        onDispose {
                            flushPendingDrop(commit = true)
                            clearDragState = null
                            flushLeaving()
                        }
                    }

                    // Pills added below the fold scroll into view to slide in; a slide-in not shown within a moment
                    // (the pill was out of view) is dropped, so it can't play later on a scroll.
                    LaunchedEffect(enterRound) {
                        if (enteringPills.isEmpty()) return@LaunchedEffect
                        val first = localPillList.indexOfFirst { it in enteringPills }
                        // Coming back from the picker, the list may not be laid out yet: wait for its first layout.
                        val visible = kotlinx.coroutines.withTimeoutOrNull(500) {
                            androidx.compose.runtime.snapshotFlow { listState.layoutInfo.visibleItemsInfo }.first { it.isNotEmpty() }
                        }.orEmpty().map { it.index }
                        if (first >= 0 && visible.isNotEmpty() && first !in visible) listState.animateScrollToItem(first)
                        kotlinx.coroutines.delay(1_500)
                        enteringPills = emptyMap()
                    }

                    LaunchedEffect(wasReordered) {
                        if (wasReordered) {
                            kotlinx.coroutines.delay(50)
                            wasReordered = false
                        }
                    }

                    LaunchedEffect(draggingPackage, autoScrollVelocity) {
                        if (draggingPackage != null && autoScrollVelocity != 0f) {
                            while (isActive && draggingPackage != null && autoScrollVelocity != 0f) {
                                val canScroll = if (autoScrollVelocity < 0f) listState.canScrollBackward else listState.canScrollForward
                                if (!canScroll) break
                                val scrolled = listState.scrollBy(autoScrollVelocity)
                                itemDragOffset += scrolled
                                dragScrolled += scrolled
                                if (dragStartIndex != -1 && localPillList.isNotEmpty()) {
                                    val currentHeight = if (measuredItemHeight > 10f) measuredItemHeight else defaultItemHeight
                                    val rawDelta = kotlin.math.round(itemDragOffset / currentHeight).toInt()
                                    val newTarget = (dragStartIndex + rawDelta).coerceIn(0, localPillList.lastIndex)
                                    if (newTarget != targetSlotIndex) {
                                        hapticEngine.performPredictiveBackHaptic(view)
                                        targetSlotIndex = newTarget
                                    }
                                }
                                kotlinx.coroutines.delay(16)
                            }
                        }
                    }

                    var pillAppLabels by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
                    LaunchedEffect(localPillList) {
                        withContext(Dispatchers.IO) {
                            val pm = context.packageManager
                            val map = pillAppLabels.toMutableMap()
                            var changed = false
                            localPillList.forEach { pkg ->
                                if (!map.containsKey(pkg)) {
                                    try {
                                        val info = pm.getApplicationInfo(pkg, 0)
                                        map[pkg] = pm.getApplicationLabel(info).toString()
                                        getNativeAppIcon(context, pkg)
                                    } catch (_: Exception) {
                                        map[pkg] = pkg
                                    }
                                    changed = true
                                }
                            }
                            if (changed || pillAppLabels.isEmpty()) {
                                withContext(Dispatchers.Main) {
                                    pillAppLabels = map
                                }
                            }
                        }
                    }

                    val isReordering = draggingPackage != null || isDropping

                    androidx.compose.foundation.lazy.LazyColumn(
                        state = listState,
                        userScrollEnabled = !isReordering,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        contentPadding = PaddingValues(top = 4.dp, bottom = 16.dp)
                    ) {
                        itemsIndexed(localPillList, key = { _, pkg -> pkg }, contentType = { _, _ -> "pill" }) { itemIndex, packageName ->
                            val isDragging = draggingPackage == packageName

                            // The dragged row stays in the list for as long as it is dragged or dropping: auto-scroll
                            // can take its place out of view, and a row the list let go of would take the drag with it.
                            val pinnableRow = androidx.compose.ui.layout.LocalPinnableContainer.current
                            DisposableEffect(isDragging, pinnableRow) {
                                val pin = if (isDragging) pinnableRow?.pin() else null
                                onDispose { pin?.release() }
                            }
                            // Where the list last placed this row.
                            val rowTop = remember { floatArrayOf(0f) }

                            val itemShiftAnim = remember(packageName) { androidx.compose.animation.core.Animatable(0f) }

                            val targetShiftY = when {
                                isDragging -> 0f
                                draggingPackage != null && dragStartIndex != -1 && targetSlotIndex != -1 && measuredItemHeight > 10f -> {
                                    val startIdx = dragStartIndex
                                    val targetIdx = targetSlotIndex
                                    if (startIdx < targetIdx && itemIndex in (startIdx + 1)..targetIdx) {
                                        -measuredItemHeight
                                    } else if (startIdx > targetIdx && itemIndex in targetIdx until startIdx) {
                                        measuredItemHeight
                                    } else {
                                        0f
                                    }
                                }
                                else -> 0f
                            }

                            LaunchedEffect(targetShiftY, isReordering) {
                                if (!isReordering) {
                                    itemShiftAnim.snapTo(0f)
                                } else {
                                    itemShiftAnim.animateTo(
                                        targetValue = targetShiftY,
                                        animationSpec = androidx.compose.animation.core.spring(
                                            stiffness = 850f,
                                            dampingRatio = 0.70f
                                        )
                                    )
                                }
                            }


                            val itemModifier = if (isDragging) {
                                Modifier
                                    .zIndex(10f)
                                    .graphicsLayer {
                                        translationY = dragStartRowTop - dragScrolled + itemDragOffset - draggedRowTop
                                    }
                            } else {
                                Modifier
                                    .then(
                                        if (isReordering || wasReordered) {
                                            Modifier
                                        } else {
                                            Modifier.animateItem(
                                                fadeInSpec = null,
                                                fadeOutSpec = null,
                                                placementSpec = androidx.compose.animation.core.spring(
                                                    stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow,
                                                    dampingRatio = androidx.compose.animation.core.Spring.DampingRatioLowBouncy
                                                )
                                            )
                                        }
                                    )
                                    .zIndex(0f)
                                    .graphicsLayer {
                                        // Read here, in the draw phase, so the shift animation doesn't recompose the row.
                                        translationY = if (isReordering) itemShiftAnim.value else 0f
                                    }
                            }

                            Box(
                                modifier = Modifier
                                    .onPlaced { coordinates ->
                                        val top = coordinates.positionInParent().y
                                        rowTop[0] = top
                                        if (draggingPackage == packageName) draggedRowTop = top
                                    }
                                    .then(itemModifier)
                            ) {
                                key(packageName, resetCounter, revived[packageName] ?: 0) {
                                    // Swiped toward a wall, the card presses into it, springs off, comes back through
                                    // the middle and leaves past the other edge; after Reset or an add it slides in
                                    // from the right and settles with a small bounce.
                                    val enterPlace = remember { enteringPills[packageName] }
                                    val bounce = rememberWallBounce(
                                        gap = 16.dp,
                                        entering = enterPlace != null && animationsOn,
                                        animate = { animationsOn },
                                        onThreshold = { past ->
                                            if (past) hapticEngine.performPredictiveBackHaptic(view)
                                            else hapticEngine.performPredictiveBackCancelHaptic(view)
                                        },
                                        onCommit = { if (packageName !in leavingPills) leavingPills.add(packageName) },
                                        onExited = { finishLeaving(packageName) }
                                    )
                                    // Scrolled out of view (or the list gone) mid-flight: it would never come back.
                                    DisposableEffect(bounce) {
                                        onDispose { if (bounce.phase == WallBouncePhase.Exiting) finishLeaving(packageName) }
                                    }
                                    LaunchedEffect(bounce) {
                                        if (enterPlace != null) {
                                            enteringPills = enteringPills - packageName
                                            bounce.enter(WallBounce.enterDelay(enterPlace))
                                        }
                                    }

                                    Box(modifier = Modifier.wallBounce(bounce, enabled = !isReordering)) {
                                        val appName = pillAppLabels[packageName] ?: packageName
                                        // Cached icons show at once; others are rasterized off the main thread.
                                        val appIcon by produceState(peekNativeAppIcon(packageName), packageName) {
                                            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                                getNativeAppIcon(context, packageName)
                                            }
                                        }

                                        val containerBg = MaterialTheme.colorScheme.pageTrack(0.6f)
                                            .compositeOver(MaterialTheme.colorScheme.background)

                                        com.pixel.intelligentsearch.core.ui.expressive.MatteShell(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                // A keyboard can't swipe or drag it either: Ctrl+Up, Ctrl+Down and Delete.
                                                .reorderKeys(
                                                    up = if (itemIndex > 0) ({ movePill(packageName, -1) }) else null,
                                                    down = if (itemIndex < localPillList.lastIndex) ({ movePill(packageName, 1) }) else null,
                                                    remove = { bounce.dismiss(-1f) },
                                                    ownFocus = RoundedCornerShape(24.dp)
                                                )
                                                // TalkBack can't swipe or drag the row, so removing and moving it are actions on it.
                                                .semantics(mergeDescendants = true) {
                                                    customActions = buildList {
                                                        add(CustomAccessibilityAction("Remove") { bounce.dismiss(-1f); true })
                                                        if (itemIndex > 0) add(CustomAccessibilityAction("Move up") { movePill(packageName, -1) })
                                                        if (itemIndex < localPillList.lastIndex) add(CustomAccessibilityAction("Move down") { movePill(packageName, 1) })
                                                    }
                                                },
                                            containerColor = containerBg,
                                            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)),
                                            shape = RoundedCornerShape(24.dp)
                                        ) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(16.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    modifier = Modifier.weight(1f)
                                                ) {
                                                    val icon = appIcon
                                                    if (icon != null) {
                                                        Image(
                                                            bitmap = icon,
                                                            contentDescription = null,
                                                            modifier = Modifier.size(36.dp)
                                                        )
                                                        Spacer(modifier = Modifier.width(16.dp))
                                                    }
                                                    Column {
                                                        Text(
                                                            text = appName.breakableAtDots(),
                                                            style = MaterialTheme.typography.titleMedium,
                                                            fontFamily = com.pixel.intelligentsearch.core.theme.GoogleSansFlex,
                                                            fontWeight = FontWeight.Medium,
                                                            color = MaterialTheme.colorScheme.onSurface
                                                        )
                                                        // Without a label (the app's gone) the title is already the
                                                        // package name, so it isn't repeated under it.
                                                        if (appName != packageName) {
                                                            Text(
                                                                text = packageName.breakableAtDots(),
                                                                style = MaterialTheme.typography.bodySmall,
                                                                fontFamily = com.pixel.intelligentsearch.core.theme.GoogleSansFlex,
                                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                                            )
                                                        }
                                                    }
                                                }

                                                val currentPkg by rememberUpdatedState(packageName)
                                                Box(
                                                    modifier = Modifier
                                                        .size(48.dp)
                                                        .pointerInput(currentPkg, localPillList.size) {
                                                            awaitEachGesture {
                                                                val down = awaitFirstDown(requireUnconsumed = false)
                                                                // Not while a pill is still flying off: its place in the list is about to go.
                                                                if (leavingPills.isNotEmpty()) return@awaitEachGesture

                                                                dropJob?.cancel()
                                                                dropJob = null
                                                                if (isDropping && draggingPackage != null && dragStartIndex != -1 && targetSlotIndex != -1 && dragStartIndex != targetSlotIndex) {
                                                                    val currentList = localPillList.toMutableList()
                                                                    if (dragStartIndex in currentList.indices) {
                                                                        val item = currentList.removeAt(dragStartIndex)
                                                                        val safeTarget = targetSlotIndex.coerceIn(0, currentList.size)
                                                                        currentList.add(safeTarget, item)
                                                                        persistPills(currentList)
                                                                    }
                                                                }
                                                                isDropping = false

                                                                val startIdx = localPillList.indexOf(currentPkg)
                                                                if (startIdx == -1) return@awaitEachGesture

                                                                down.consume()

                                                                val info = listState.layoutInfo.visibleItemsInfo.find {
                                                                    it.key == currentPkg || it.key.toString().endsWith(currentPkg)
                                                                }
                                                                val spacing = listState.layoutInfo.mainAxisItemSpacing.toFloat()
                                                                if (info != null && info.size > 0) {
                                                                    measuredItemHeight = info.size.toFloat() + spacing
                                                                }

                                                                dragStartRowTop = rowTop[0]
                                                                draggedRowTop = rowTop[0]
                                                                dragScrolled = 0f
                                                                draggingPackage = currentPkg
                                                                dragStartIndex = startIdx
                                                                targetSlotIndex = startIdx
                                                                itemDragOffset = 0f
                                                                autoScrollVelocity = 0f
                                                                hapticEngine.performPredictiveBackHaptic(view)

                                                                // Where the card is in the list's window: where its row was when
                                                                // picked up plus how far the finger has gone. Scrolling moves the row
                                                                // and the offset by the same amount, so it needs no reading back.
                                                                val startTop = info?.offset?.toFloat()
                                                                val cardSize = info?.size ?: 0
                                                                var fingerTravel = 0f
                                                                var lifted = false
                                                                val pointerId = down.id
                                                                try {
                                                                while (true) {
                                                                    val event = awaitPointerEvent()
                                                                    val dragChange = event.changes.firstOrNull { it.id == pointerId } ?: break
                                                                    if (!dragChange.pressed) {
                                                                        dragChange.consume()
                                                                        break
                                                                    }

                                                                    val deltaY = dragChange.positionChange().y
                                                                    dragChange.consume()
                                                                    itemDragOffset += deltaY
                                                                    fingerTravel += deltaY

                                                                    val currentHeight = if (measuredItemHeight > 10f) measuredItemHeight else defaultItemHeight
                                                                    val totalSlots = localPillList.size
                                                                    val rawDelta = kotlin.math.round(itemDragOffset / currentHeight).toInt()
                                                                    val newTarget = (startIdx + rawDelta).coerceIn(0, totalSlots - 1)
                                                                    if (newTarget != targetSlotIndex) {
                                                                        hapticEngine.performPredictiveBackHaptic(view)
                                                                        targetSlotIndex = newTarget
                                                                    }

                                                                    if (startTop != null) {
                                                                        val currentItemTop = startTop + fingerTravel
                                                                        val currentItemBottom = currentItemTop + cardSize
                                                                        val viewportHeight = listState.layoutInfo.viewportSize.height.toFloat()
                                                                        val hotZonePx = with(density) { 72.dp.toPx() }

                                                                        if (currentItemTop < hotZonePx && listState.canScrollBackward) {
                                                                            val proximity = (1f - (currentItemTop / hotZonePx).coerceIn(0f, 1f))
                                                                            autoScrollVelocity = -22f * proximity
                                                                        } else if (currentItemBottom > viewportHeight - hotZonePx && listState.canScrollForward) {
                                                                            val distanceFromEdge = viewportHeight - currentItemBottom
                                                                            val proximity = (1f - (distanceFromEdge / hotZonePx).coerceIn(0f, 1f))
                                                                            autoScrollVelocity = 22f * proximity
                                                                        } else {
                                                                            autoScrollVelocity = 0f
                                                                        }
                                                                    }
                                                                }
                                                                lifted = true
                                                                } finally {
                                                                    // Cut off before the finger lifted (the page or the list changed
                                                                    // under it): nothing is dropped, and the list is itself again.
                                                                    if (!lifted) {
                                                                        autoScrollVelocity = 0f
                                                                        draggingPackage = null
                                                                        dragStartIndex = -1
                                                                        targetSlotIndex = -1
                                                                        itemDragOffset = 0f
                                                                        isDropping = false
                                                                    }
                                                                }

                                                                // GESTURE FINISHED (Finger lifted)
                                                                autoScrollVelocity = 0f
                                                                val activePkg = draggingPackage
                                                                val sIdx = dragStartIndex
                                                                val tIdx = targetSlotIndex
                                                                val currentHeight = if (measuredItemHeight > 10f) measuredItemHeight else defaultItemHeight

                                                                if (activePkg != null && sIdx != -1 && tIdx != -1 && sIdx != tIdx && currentHeight > 10f) {
                                                                    val startedProfile = activeProfile
                                                                    val commitDrop: () -> Unit = {
                                                                        if (activeProfile == startedProfile) {
                                                                            wasReordered = true
                                                                            val currentList = localPillList.toMutableList()
                                                                            if (sIdx in currentList.indices) {
                                                                                val item = currentList.removeAt(sIdx)
                                                                                val safeTarget = tIdx.coerceIn(0, currentList.size)
                                                                                currentList.add(safeTarget, item)
                                                                                persistPills(currentList)
                                                                            }
                                                                        }
                                                                    }
                                                                    dropProfileId = startedProfile
                                                                    commitPendingDrop = commitDrop
                                                                    dropJob = coroutineScope.launch {
                                                                        isDropping = true
                                                                        val settleTargetOffset = (tIdx - sIdx) * currentHeight
                                                                        androidx.compose.animation.core.Animatable(itemDragOffset).animateTo(
                                                                            targetValue = settleTargetOffset,
                                                                            animationSpec = androidx.compose.animation.core.spring(
                                                                                stiffness = 850f,
                                                                                dampingRatio = 0.70f
                                                                            )
                                                                        ) {
                                                                            itemDragOffset = value
                                                                        }
                                                                        hapticEngine.performPredictiveBackHaptic(view)
                                                                        commitPendingDrop = null
                                                                        dropProfileId = -1
                                                                        dropJob = null
                                                                        commitDrop()
                                                                        draggingPackage = null
                                                                        dragStartIndex = -1
                                                                        targetSlotIndex = -1
                                                                        itemDragOffset = 0f
                                                                        isDropping = false
                                                                    }
                                                                } else if (activePkg != null) {
                                                                    dropProfileId = activeProfile
                                                                    commitPendingDrop = null
                                                                    dropJob = coroutineScope.launch {
                                                                        isDropping = true
                                                                        if (kotlin.math.abs(itemDragOffset) > 1f) {
                                                                            androidx.compose.animation.core.Animatable(itemDragOffset).animateTo(
                                                                                targetValue = 0f,
                                                                                animationSpec = androidx.compose.animation.core.spring(
                                                                                    stiffness = 850f,
                                                                                    dampingRatio = 0.70f
                                                                                )
                                                                            ) {
                                                                                itemDragOffset = value
                                                                            }
                                                                        }
                                                                        dropProfileId = -1
                                                                        dropJob = null
                                                                        draggingPackage = null
                                                                        dragStartIndex = -1
                                                                        targetSlotIndex = -1
                                                                        itemDragOffset = 0f
                                                                        isDropping = false
                                                                    }
                                                                } else {
                                                                    draggingPackage = null
                                                                    dragStartIndex = -1
                                                                    targetSlotIndex = -1
                                                                    itemDragOffset = 0f
                                                                    isDropping = false
                                                                }
                                                            }
                                                        },
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Icon(
                                                        imageVector = Symbols.Outlined.DragHandle,
                                                        contentDescription = "Drag to reorder",
                                                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        item(key = "bottom_spacer", contentType = "spacer") {
                            Spacer(modifier = Modifier.height(16.dp))
                        }
                    }
                }
            }
        }
    }
}

private val DEFAULT_PILL_SET: Set<String> = SearchPillProfiles.DEFAULT_PILLS.split(",").toSet()

private fun installedDefaultPills(context: Context): Set<String> {
    val pm = context.packageManager
    return DEFAULT_PILL_SET.filterTo(HashSet(DEFAULT_PILL_SET.size)) { pkg ->
        runCatching { pm.getApplicationInfo(pkg, 0) }.isSuccess
    }
}

/**
 * [pills] without the default apps (Profile 1's starting pills) this phone doesn't have. Those are the app's
 * suggestions, not the user's picks, so one that isn't installed would only show as a bare package name with no icon.
 * An app the user added stays listed even once it's gone, so they can see it and remove it.
 */
internal fun withoutMissingDefaults(context: Context, pills: List<String>): List<String> {
    val pm = context.packageManager
    return pills.filter { pkg -> pkg !in DEFAULT_PILL_SET || runCatching { pm.getApplicationInfo(pkg, 0) }.isSuccess }
}

/** A package name that may wrap after any dot (zero-width spaces), so narrow screens never split it mid-word. */
internal fun String.breakableAtDots(): String = replace(".", ".\u200B")
