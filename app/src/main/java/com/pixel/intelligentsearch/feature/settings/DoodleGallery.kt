package com.pixel.intelligentsearch.feature.settings

import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import android.widget.Toast
import com.pixel.intelligentsearch.core.theme.isDark
import com.pixel.intelligentsearch.core.theme.pageContainer
import com.pixel.intelligentsearch.core.ui.expressive.expressivePress
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.FilledTonalToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.pixel.intelligentsearch.R
import com.pixel.intelligentsearch.core.occasion.DoodleCatalog
import com.pixel.intelligentsearch.core.occasion.Occasion
import com.pixel.intelligentsearch.core.occasion.OccasionCalendar
import com.pixel.intelligentsearch.core.ui.LOADING_INDICATOR_TAG
import com.pixel.intelligentsearch.feature.widget.SearchWidgetProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** Developer Settings' doodle gallery, full screen over the settings. */
@Composable
internal fun DoodleGalleryDialog(previewing: Occasion?, onPreview: (Occasion?) -> Unit, onDismiss: () -> Unit) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        DoodleGallery(previewing = previewing, onPreview = onPreview, onClose = onDismiss)
    }
}

/**
 * Every 2027 holiday doodle, each playing around the G as it does on the widget. The doodle picked plays large at the
 * top, with when it next shows and where; from there it can be shown on the widgets (whatever the date) or tapped as
 * the widget's would be. While the widgets are previewing, they follow whichever doodle is picked.
 *
 * Doodles can be searched (by name, group or country), filtered by group or to the ones coming up here, stepped
 * through, shuffled, or found by date with the calendar, which picks the doodle that day gets on this phone.
 */
@Composable
internal fun DoodleGallery(
    previewing: Occasion?,
    onPreview: (Occasion?) -> Unit,
    onClose: () -> Unit,
    today: LocalDate = remember { OccasionCalendar.now().toLocalDate() },
    zone: ZoneId = remember { OccasionCalendar.now().zone },
    region: String = remember { OccasionCalendar.region() }
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val catalog by produceState<Map<Occasion, DoodleCatalog.Entry>?>(null, today, zone, region) {
        value = withContext(Dispatchers.Default) { DoodleCatalog.entries(today, zone, region).associateBy { it.occasion } }
    }
    val todays = remember(today, zone, region) { OccasionCalendar.on(today, zone, region) }

    var selectedName by rememberSaveable { mutableStateOf((previewing ?: todays ?: Occasion.entries.first()).name) }
    val selected = Occasion.entries.firstOrNull { it.name == selectedName } ?: Occasion.entries.first()
    val queryState = rememberTextFieldState()
    val query = queryState.text.toString()
    var filter by rememberSaveable { mutableStateOf(FILTER_ALL) }
    val darkTheme = MaterialTheme.colorScheme.background.luminance() < 0.5f
    var lightPill by rememberSaveable { mutableStateOf(!darkTheme) }
    var pickingDate by remember { mutableStateOf(false) }

    val titles = remember(resources) { Occasion.entries.associateWith { resources.getString(it.title) } }
    val shown = remember(catalog, query, filter, titles) {
        val needle = query.trim()
        Occasion.entries
            .filter { occasion ->
                when (filter) {
                    FILTER_ALL -> true
                    FILTER_SOON -> catalog?.get(occasion)?.nextHere != null
                    else -> DoodleCatalog.kind(occasion).name == filter
                }
            }
            .filter { needle.isEmpty() || matches(it, needle, titles.getValue(it), catalog?.get(it)) }
            .let { list -> if (filter == FILTER_SOON) list.sortedBy { catalog?.get(it)?.nextHere } else list }
    }

    val grid = rememberLazyGridState()
    var pendingScrollTo by remember { mutableStateOf<Occasion?>(null) }
    var gridHeaderItems by remember { mutableIntStateOf(0) }

    LaunchedEffect(pendingScrollTo, shown, gridHeaderItems) {
        val target = pendingScrollTo ?: return@LaunchedEffect
        val index = shown.indexOf(target)
        if (index >= 0) {
            pendingScrollTo = null
            if (grid.layoutInfo.visibleItemsInfo.none { it.key == target.name }) {
                grid.animateScrollToItem(index + gridHeaderItems)
            }
        }
    }

    fun pick(occasion: Occasion) {
        selectedName = occasion.name
        // Bring its card into view when it's off screen (picked by stepping, shuffling or date).
        val index = shown.indexOf(occasion)
        if (index >= 0) {
            pendingScrollTo = null
            if (grid.layoutInfo.visibleItemsInfo.none { it.key == occasion.name }) {
                scope.launch { grid.animateScrollToItem(index + gridHeaderItems) }
            }
        } else {
            pendingScrollTo = occasion
        }
        // While the widgets are previewing, they follow the doodle picked here.
        if (previewing != null && previewing != occasion) onPreview(occasion)
    }

    fun step(by: Int) {
        val list = shown.ifEmpty { Occasion.entries }
        val at = list.indexOf(selected)
        pick(list[if (at < 0) 0 else Math.floorMod(at + by, list.size)])
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            SettingsTopBar(
                "2027 Doodle Gallery",
                onBack = onClose,
                backIcon = Symbols.Outlined.Close,
                backDescription = "Close",
                smallTitle = true,
                actions = {
                    IconButton(onClick = { lightPill = !lightPill }) {
                        Icon(Symbols.Outlined.Contrast, contentDescription = if (lightPill) "Show on a Dark Pill" else "Show on a Light Pill")
                    }
                    IconButton(onClick = { pickingDate = true }) {
                        Icon(Symbols.Outlined.CalendarMonth, contentDescription = "Find the Doodle for a Date")
                    }
                    IconButton(onClick = {
                        (shown.filter { it != selected }.ifEmpty { Occasion.entries - selected }).randomOrNull()?.let(::pick)
                    }) {
                        Icon(Symbols.Outlined.Shuffle, contentDescription = "Pick a Random Doodle")
                    }
                }
            )
        }
    ) { padding ->
        val filters = remember(catalog) {
            listOf(FILTER_ALL to "All ${Occasion.entries.size}") +
                listOf(FILTER_SOON to "Coming Up${catalog?.let { c -> " ${c.values.count { it.nextHere != null }}" }.orEmpty()}") +
                DoodleCatalog.Kind.entries.map { kind ->
                    kind.name to "${kind.label} ${Occasion.entries.count { DoodleCatalog.kind(it) == kind }}"
                }
        }
        val filterContext = LocalContext.current
        val filterView = androidx.compose.ui.platform.LocalView.current
        val mockColors = rememberDoodleMockColors(light = lightPill)

        val stageContent: @Composable (Modifier) -> Unit = { stageModifier ->
            DoodleStage(
                occasion = selected,
                title = titles.getValue(selected),
                entry = catalog?.get(selected),
                today = today,
                region = region,
                lightPill = lightPill,
                mockColors = mockColors,
                onWidgets = previewing == selected,
                onShowOnWidgets = { onPreview(if (previewing == selected) null else selected) },
                onTestTap = {
                    val prefs = com.pixel.intelligentsearch.core.data.SettingsManager.storedPrefs(context)
                    runCatching {
                        context.startActivity(
                            SearchWidgetProvider.doodleSearchIntent(context, prefs, 0, selected)
                                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }.onFailure { Toast.makeText(context, "Couldn't open the doodle's search.", Toast.LENGTH_SHORT).show() }
                },
                onPrevious = { step(-1) },
                onNext = { step(1) },
                modifier = stageModifier
            )
        }

        val searchFieldContent: @Composable (Modifier) -> Unit = { fieldModifier ->
            OutlinedTextField(
                state = queryState,
                modifier = fieldModifier,
                lineLimits = TextFieldLineLimits.SingleLine,
                placeholder = { Text("Search 2027 Doodles, Groups or Countries") },
                leadingIcon = { Icon(Symbols.Outlined.Search, contentDescription = null) },
                trailingIcon = if (query.isNotEmpty()) {
                    { IconButton(onClick = { queryState.clearText() }) { Icon(Symbols.Outlined.Close, contentDescription = "Clear Search") } }
                } else null,
                shape = CircleShape
            )
        }

        val filterRowContent: @Composable () -> Unit = {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(filters, key = { it.first }, contentType = { "filter_chip" }) { (key, label) ->
                    val checked = filter == key
                    FilledTonalToggleButton(
                        checked = checked,
                        onCheckedChange = {
                            com.pixel.intelligentsearch.core.haptics.PixelHapticEngine.playButtonTap(filterContext, filterView)
                            filter = key
                        },
                        shapes = ToggleButtonDefaults.shapesFor(ToggleButtonDefaults.MinHeight)
                    ) {
                        Text(label)
                    }
                }
            }
        }

        BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
            val compactHeight = maxHeight < 480.dp
            val twoPaneLandscape = compactHeight && maxWidth >= 600.dp
            val scrollsAsOne = compactHeight && !twoPaneLandscape
            SideEffect { gridHeaderItems = if (scrollsAsOne) 3 else 0 }

            when {
                twoPaneLandscape -> {
                    Row(Modifier.fillMaxSize()) {
                        Column(
                            Modifier
                                .weight(0.46f)
                                .fillMaxHeight()
                                .verticalScroll(rememberScrollState())
                                .padding(bottom = 16.dp)
                        ) {
                            stageContent(Modifier.padding(start = 16.dp, end = 8.dp))
                        }
                        Column(Modifier.weight(0.54f).fillMaxHeight()) {
                            searchFieldContent(Modifier.fillMaxWidth().padding(start = 8.dp, end = 16.dp))
                            filterRowContent()
                            Box(Modifier.weight(1f).fillMaxWidth()) {
                                LazyVerticalGrid(
                                    columns = GridCells.Adaptive(minSize = 108.dp),
                                    state = grid,
                                    contentPadding = PaddingValues(start = 8.dp, end = 16.dp, bottom = 24.dp),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    if (shown.isEmpty()) {
                                        item(span = { GridItemSpan(maxLineSpan) }) {
                                            Text(
                                                "No Doodles Match.",
                                                style = MaterialTheme.typography.bodyLarge,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                textAlign = TextAlign.Center,
                                                modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp)
                                            )
                                        }
                                    }
                                    items(shown, key = { it.name }, contentType = { "doodle_card" }) { occasion ->
                                        DoodleCard(
                                            occasion = occasion,
                                            title = titles.getValue(occasion),
                                            whenText = catalog?.get(occasion)?.let { shortWhen(it, today) },
                                            selected = occasion == selected,
                                            onWidgets = occasion == previewing,
                                            lightPill = lightPill,
                                            mockColors = mockColors,
                                            onClick = { pick(occasion) }
                                        )
                                    }
                                }
                                if (catalog == null) Box(Modifier.size(1.dp).testTag(LOADING_INDICATOR_TAG))
                            }
                        }
                    }
                }
                scrollsAsOne -> {
                    Box(Modifier.fillMaxSize()) {
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(minSize = 108.dp),
                            state = grid,
                            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            item(key = "header_stage", span = { GridItemSpan(maxLineSpan) }) {
                                stageContent(Modifier)
                            }
                            item(key = "header_search", span = { GridItemSpan(maxLineSpan) }) {
                                searchFieldContent(Modifier.fillMaxWidth().padding(top = 2.dp))
                            }
                            item(key = "header_filters", span = { GridItemSpan(maxLineSpan) }) {
                                LazyRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    items(filters, key = { it.first }, contentType = { "filter_chip" }) { (key, label) ->
                                        val checked = filter == key
                                        FilledTonalToggleButton(
                                            checked = checked,
                                            onCheckedChange = {
                                                com.pixel.intelligentsearch.core.haptics.PixelHapticEngine.playButtonTap(filterContext, filterView)
                                                filter = key
                                            },
                                            shapes = ToggleButtonDefaults.shapesFor(ToggleButtonDefaults.MinHeight)
                                        ) {
                                            Text(label)
                                        }
                                    }
                                }
                            }
                            if (shown.isEmpty()) {
                                item(span = { GridItemSpan(maxLineSpan) }) {
                                    Text(
                                        "No Doodles Match.",
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp)
                                    )
                                }
                            }
                            items(shown, key = { it.name }, contentType = { "doodle_card" }) { occasion ->
                                DoodleCard(
                                    occasion = occasion,
                                    title = titles.getValue(occasion),
                                    whenText = catalog?.get(occasion)?.let { shortWhen(it, today) },
                                    selected = occasion == selected,
                                    onWidgets = occasion == previewing,
                                    lightPill = lightPill,
                                    mockColors = mockColors,
                                    onClick = { pick(occasion) }
                                )
                            }
                        }
                        if (catalog == null) Box(Modifier.size(1.dp).testTag(LOADING_INDICATOR_TAG))
                    }
                }
                else -> {
                    Column(Modifier.fillMaxSize()) {
                        stageContent(Modifier.padding(horizontal = 16.dp))
                        searchFieldContent(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp))
                        filterRowContent()
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            LazyVerticalGrid(
                                columns = GridCells.Adaptive(minSize = 108.dp),
                                state = grid,
                                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                if (shown.isEmpty()) {
                                    item(span = { GridItemSpan(maxLineSpan) }) {
                                        Text(
                                            "No Doodles Match.",
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            textAlign = TextAlign.Center,
                                            modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp)
                                        )
                                    }
                                }
                                items(shown, key = { it.name }, contentType = { "doodle_card" }) { occasion ->
                                    DoodleCard(
                                        occasion = occasion,
                                        title = titles.getValue(occasion),
                                        whenText = catalog?.get(occasion)?.let { shortWhen(it, today) },
                                        selected = occasion == selected,
                                        onWidgets = occasion == previewing,
                                        lightPill = lightPill,
                                        mockColors = mockColors,
                                        onClick = { pick(occasion) }
                                    )
                                }
                            }
                            // Screenshot tests wait while this is on screen, until the dates have been worked out.
                            if (catalog == null) Box(Modifier.size(1.dp).testTag(LOADING_INDICATOR_TAG))
                        }
                    }
                }
            }
        }
    }

    if (pickingDate) {
        val picker = rememberDatePickerState(
            initialSelectedDateMillis = today.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        )
        DatePickerDialog(
            onDismissRequest = { pickingDate = false },
            properties = com.pixel.intelligentsearch.core.ui.rememberBlurredDialogProperties(usePlatformDefaultWidth = false),
            confirmButton = {
                TextButton(onClick = {
                    pickingDate = false
                    val millis = picker.selectedDateMillis ?: return@TextButton
                    val date = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()
                    val doodle = OccasionCalendar.on(date, zone, region)
                    if (doodle != null) {
                        filter = FILTER_ALL
                        queryState.clearText()
                        selectedName = doodle.name
                        pendingScrollTo = doodle
                        if (previewing != null && previewing != doodle) onPreview(doodle)
                    } else {
                        scope.launch { snackbar.showSnackbar("No Doodle on ${date.format(LONG_DATE)} Here.") }
                    }
                }) { Text("Show") }
            },
            dismissButton = { TextButton(onClick = { pickingDate = false }) { Text("Cancel") } }
        ) { DatePicker(state = picker) }
    }
}

/** The picked doodle playing large, what it is, when and where it shows, and what can be done with it. */
@Composable
private fun DoodleStage(
    occasion: Occasion,
    title: String,
    entry: DoodleCatalog.Entry?,
    today: LocalDate,
    region: String,
    lightPill: Boolean,
    mockColors: DoodleMockColors,
    onWidgets: Boolean,
    onShowOnWidgets: () -> Unit,
    onTestTap: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.pageContainer
    ) {
        Column(Modifier.padding(16.dp)) {
            DoodleWidgetMock(occasion, scale = 2f, light = lightPill, colors = mockColors, full = true, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Spacer(Modifier.width(8.dp))
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer) {
                    Text(
                        DoodleCatalog.kind(occasion).label,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
            Text(
                entry?.let { longWhen(it, today, region) } ?: "Working Out Dates…",
                style = MaterialTheme.typography.bodyMedium,
                color = if (entry?.nextHere == today) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(top = 2.dp)
            )
            Text(
                entry?.let { whereText(it, region) } ?: " ",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                IconButton(onClick = onPrevious) { Icon(Symbols.Outlined.ChevronLeft, contentDescription = "Previous Doodle") }
                if (onWidgets) {
                    FilledTonalButton(onClick = onShowOnWidgets, modifier = Modifier.weight(1f)) {
                        Text("Stop Widget Preview", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                } else {
                    Button(onClick = onShowOnWidgets, modifier = Modifier.weight(1f)) {
                        Icon(Symbols.Outlined.Widgets, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Show on Widgets", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                IconButton(onClick = onTestTap) {
                    Icon(Symbols.AutoMirrored.Outlined.OpenInNew, contentDescription = "Tap the Doodle")
                }
                IconButton(onClick = onNext) { Icon(Symbols.Outlined.ChevronRight, contentDescription = "Next Doodle") }
            }
        }
    }
}

/** One doodle in the grid: playing around the G on the end of a widget, with its name and when it next shows. */
@Composable
private fun DoodleCard(
    occasion: Occasion,
    title: String,
    whenText: String?,
    selected: Boolean,
    onWidgets: Boolean,
    lightPill: Boolean,
    mockColors: DoodleMockColors,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val cardContext = LocalContext.current
    val cardView = androidx.compose.ui.platform.LocalView.current
    val interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val cardShape = RoundedCornerShape(20.dp)
    val containerColor = if (selected) colors.secondaryContainer else if (colors.isDark) colors.surfaceContainerLow else colors.pageContainer
    Box(
        modifier = Modifier
            .expressivePress(interactionSource, cardShape)
            .background(containerColor)
            .then(if (selected) Modifier.border(2.dp, colors.primary, cardShape) else Modifier)
            .clickable(
                interactionSource = interactionSource,
                indication = androidx.compose.material3.ripple(bounded = true),
                role = androidx.compose.ui.semantics.Role.Button,
                onClick = {
                    com.pixel.intelligentsearch.core.haptics.PixelHapticEngine.playButtonTap(cardContext, cardView)
                    onClick()
                }
            )
            .semantics {
                this.selected = selected
                contentDescription = listOfNotNull(title, whenText, "On Your Widgets".takeIf { onWidgets }).joinToString(", ")
            }
    ) {
        Box {
            Column(Modifier.fillMaxWidth().padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                DoodleWidgetMock(occasion, scale = 1f, light = lightPill, colors = mockColors, full = false, modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp))
                Spacer(Modifier.height(4.dp))
                Text(
                    title,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (selected) colors.onSecondaryContainer else colors.onSurface,
                    textAlign = TextAlign.Center,
                    minLines = 2,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    whenText ?: " ",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (whenText == "Today") colors.primary else colors.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (onWidgets) {
                Box(
                    Modifier.align(Alignment.TopEnd).padding(6.dp).size(22.dp).background(colors.primary, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Symbols.Outlined.Widgets, contentDescription = null, tint = colors.onPrimary, modifier = Modifier.size(14.dp))
                }
            }
        }
    }
}

@androidx.compose.runtime.Immutable
private data class DoodleMockColors(
    val rim: Color,
    val pill: Color,
    val gPrimary: Color,
    val gSecondary: Color,
    val gTertiary: Color
)

@Composable
private fun rememberDoodleMockColors(light: Boolean): DoodleMockColors {
    val context = LocalContext.current
    val themeMode = com.pixel.intelligentsearch.core.theme.LocalThemeMode.current
    val dynamicColor = remember(context) {
        com.pixel.intelligentsearch.core.theme.DynamicThemeDetector.isDynamicColorActive(context)
    }
    return remember(context, light, themeMode, dynamicColor) {
        val scheme = if (light) androidx.compose.material3.dynamicLightColorScheme(context)
        else androidx.compose.material3.dynamicDarkColorScheme(context)
        val rim = scheme.primaryContainer.copy(alpha = 0.72f)
        val pill = Color(com.pixel.intelligentsearch.core.theme.DynamicThemeDetector.resolveWidgetColors(context, isDark = !light).lockedPill)
        val accents = com.pixel.intelligentsearch.core.theme.SearchIconColors.themeAccents(
            context = context,
            isLight = light,
            themeMode = themeMode,
            dynamicColor = dynamicColor
        )
        DoodleMockColors(
            rim = rim,
            pill = pill,
            gPrimary = Color(accents.primary),
            gSecondary = Color(accents.secondary),
            gTertiary = Color(accents.tertiary)
        )
    }
}

/**
 * A mock-up of the Material design widget as it comes (accent rim, Material You G, and the theme's own solid pill:
 * black in the dark, its light twin in the light,
 * [com.pixel.intelligentsearch.core.theme.DynamicThemeDetector.ResolvedWidgetColors.lockedPill]), [scale]
 * times the widget's size, with [occasion] playing around the G exactly where the widget plays it. With [full] it has
 * the voice search button and the round search button too; without, just the G's end of the bar.
 */
@Composable
private fun DoodleWidgetMock(
    occasion: Occasion,
    scale: Float,
    light: Boolean,
    colors: DoodleMockColors,
    full: Boolean,
    modifier: Modifier = Modifier
) {
    val rim = colors.rim
    val pill = colors.pill
    val gPrimary = colors.gPrimary
    val gSecondary = colors.gSecondary
    val gTertiary = colors.gTertiary
    Row(
        modifier = modifier
            .background(rim, RoundedCornerShape(32.dp * scale))
            .padding(8.dp * scale),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .height(48.dp * scale)
                .background(pill, CircleShape)
                .padding(horizontal = 16.dp * scale),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.size(24.dp * scale), contentAlignment = Alignment.Center) {
                ComposeGIcon(
                    modifier = Modifier.size(24.dp * scale),
                    primaryColor = gPrimary,
                    secondaryColor = gSecondary,
                    tertiaryColor = gTertiary,
                    isPillLight = light
                )
                WidgetDoodleOverlay(occasion, size = 48.dp * scale)
            }
            if (full) {
                Spacer(Modifier.weight(1f))
                ComposeThemedShortcutIcon(
                    resId = R.drawable.ic_mic,
                    contentDescription = "Voice Search",
                    primaryColor = gPrimary,
                    secondaryColor = gSecondary,
                    tertiaryColor = gTertiary,
                    isMaterialTheme = true,
                    modifier = Modifier.size(24.dp * scale),
                    isPillLight = light
                )
            }
        }
        if (full) {
            Spacer(Modifier.width(8.dp * scale))
            Box(
                Modifier.size(48.dp * scale).background(pill, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                ComposeActionIcon(
                    iconType = "Search",
                    modifier = Modifier.size(24.dp * scale),
                    primaryColor = gPrimary,
                    secondaryColor = gSecondary,
                    tertiaryColor = gTertiary,
                    isMaterialTheme = true,
                    isPillLight = light
                )
            }
        }
    }
}

private const val FILTER_ALL = "all"
private const val FILTER_SOON = "soon"

private val LONG_DATE = DateTimeFormatter.ofPattern("EEEE, MMMM d, yyyy", Locale.US)
private val SHORT_DATE = DateTimeFormatter.ofPattern("MMM d", Locale.US)
private val SHORT_DATE_YEAR = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US)

private fun countryName(code: String): String =
    Locale.Builder().setRegion(code).build().getDisplayCountry(Locale.US).ifEmpty { code }

private fun matches(occasion: Occasion, needle: String, title: String, entry: DoodleCatalog.Entry?): Boolean =
    title.contains(needle, ignoreCase = true) ||
        DoodleCatalog.kind(occasion).label.contains(needle, ignoreCase = true) ||
        entry?.regions.orEmpty().any { it.equals(needle, ignoreCase = true) || countryName(it).contains(needle, ignoreCase = true) }

private fun inDays(date: LocalDate, today: LocalDate): String = when (val days = ChronoUnit.DAYS.between(today, date)) {
    0L -> "Today"
    1L -> "Tomorrow"
    else -> "in $days Days"
}

/** A card's one line: how soon it shows here, or where it shows instead. */
internal fun shortWhen(entry: DoodleCatalog.Entry, today: LocalDate): String {
    val next = entry.nextHere
    return when {
        next == null && entry.regions.size == 1 -> "${countryName(entry.regions.first())} Only"
        next == null -> if (entry.regions.isEmpty()) "Not in Sight" else "Not Shown Here"
        ChronoUnit.DAYS.between(today, next) <= 99 -> inDays(next, today).replaceFirstChar { it.uppercase() }
        next.year == today.year -> next.format(SHORT_DATE)
        else -> next.format(SHORT_DATE_YEAR)
    }
}

/** The stage's date line: when it next shows here, or that it doesn't and when it next shows somewhere. */
internal fun longWhen(entry: DoodleCatalog.Entry, today: LocalDate, region: String): String {
    entry.nextHere?.let { next ->
        return if (next == today) "Showing Today" else "Next ${next.format(LONG_DATE)}, ${inDays(next, today)}"
    }
    val here = if (region.isEmpty()) "Your Region" else countryName(region)
    return entry.nextElsewhere?.let { (date, where) ->
        "Not Shown in $here. Next in ${countryName(where)} ${date.format(LONG_DATE)}."
    } ?: "Not Shown in the Next ${DoodleCatalog.HORIZON_YEARS} Years."
}

/** The stage's region line. */
internal fun whereText(entry: DoodleCatalog.Entry, region: String): String {
    if (entry.everywhere) return "Shown Everywhere"
    if (entry.regions.isEmpty()) return "Not Shown in This Time Zone"
    // This phone's region first, then the rest alphabetically by name.
    val names = entry.regions.sortedWith(compareBy<String> { it != region }.thenBy { countryName(it) }).map(::countryName)
    return when (names.size) {
        1 -> "Shown in ${names[0]}"
        2 -> "Shown in ${names[0]} and ${names[1]}"
        3 -> "Shown in ${names[0]}, ${names[1]} and ${names[2]}"
        else -> "Shown in ${names[0]}, ${names[1]} and ${names.size - 2} More Countries"
    }
}
