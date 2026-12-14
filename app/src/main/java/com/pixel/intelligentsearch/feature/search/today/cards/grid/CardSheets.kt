package com.pixel.intelligentsearch.feature.search.today.cards.grid

import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.LruCache
import android.view.View
import android.widget.FrameLayout
import android.widget.RemoteViews
import androidx.core.graphics.get
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.runtime.derivedStateOf
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toBitmap
import com.pixel.intelligentsearch.core.ui.LOADING_INDICATOR_TAG
import com.pixel.intelligentsearch.core.ui.expressive.ExpressiveLoadingIndicator
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import com.pixel.intelligentsearch.feature.search.today.AndroidTodaySources
import com.pixel.intelligentsearch.feature.search.today.ChooseControlsSheet
import com.pixel.intelligentsearch.feature.search.today.LocalTodaySources
import com.pixel.intelligentsearch.feature.search.today.cards.CARD_SHAPES
import com.pixel.intelligentsearch.feature.search.today.cards.CardForm
import com.pixel.intelligentsearch.feature.search.today.cards.CardKind
import com.pixel.intelligentsearch.feature.search.today.cards.DiscoverLayout
import com.pixel.intelligentsearch.feature.search.today.cards.ShapedContent
import com.pixel.intelligentsearch.feature.search.today.cards.SiteData
import com.pixel.intelligentsearch.feature.search.today.cards.WidgetChoice
import com.pixel.intelligentsearch.feature.search.today.cards.shape.CardShapes
import com.pixel.intelligentsearch.feature.search.today.cards.shape.ShapeSwatch
import com.pixel.intelligentsearch.feature.search.today.cards.shape.ShapedCard
import com.pixel.intelligentsearch.feature.search.today.cards.shape.SiteCardBox
import com.pixel.intelligentsearch.feature.search.today.cards.site.SiteAddressResult
import com.pixel.intelligentsearch.feature.search.today.cards.site.SiteRefusal
import com.pixel.intelligentsearch.feature.search.today.cards.site.domainAccent
import com.pixel.intelligentsearch.feature.search.today.cards.site.normalizeSiteAddress
import com.pixel.intelligentsearch.feature.settings.Button
import com.pixel.intelligentsearch.feature.settings.IconButton
import com.pixel.intelligentsearch.feature.settings.bouncyClickable
import java.net.IDN
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * Edit mode's sheets: Add to Discover (segmented Built-in | Widgets | Website tabs backed by LazyColumn with API 31+
 * previewLayout rendering and live Website preview), and every edit of the selected card as a plain button for TalkBack,
 * Switch Access and keyboards.
 *
 * NG Designs
 */

/** Tabs in the Add to Discover bottom sheet. */
internal enum class AddSheetTab(val label: String) {
    BUILT_IN("Built-in"),
    WIDGETS("Widgets"),
    WEBSITE("Website")
}

/** Bounded LRU cache of rendered widget preview bitmaps (4 MiB max) so opening groups stays instantaneous. */
private const val PREVIEW_CACHE_MAX_KIB = 4 * 1024

private val previewCache = object : LruCache<ComponentName, ImageBitmap>(PREVIEW_CACHE_MAX_KIB) {
    override fun sizeOf(key: ComponentName, value: ImageBitmap): Int =
        ((value.width.toLong() * value.height.toLong() * 4L) / 1024L).toInt().coerceAtLeast(1)
}

/** Releases cached widget picker preview bitmaps (for memory trim or isolated tests). */
internal fun clearWidgetPreviewCache() {
    previewCache.evictAll()
}

/**
 * The open sheet ([DiscoverEditState.sheet]), if any, as a modal bottom sheet. [layout] is the page's layout, which
 * the sheets show; [widgetChoices], [onAddWidget] and [onAddSite] are the page's, as [DiscoverEditChrome] takes them.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EditSheets(
    state: DiscoverEditState,
    layout: DiscoverLayout,
    widgetChoices: suspend () -> List<WidgetChoice>,
    onAddWidget: (WidgetChoice) -> Unit,
    onAddSite: suspend (input: String, form: CardForm, shape: String) -> Result<Unit>
) {
    val which = state.sheet ?: return
    if (which == EditSheet.CONTROLS) {
        val context = LocalContext.current
        val sources = LocalTodaySources.current ?: remember(context) { AndroidTodaySources(context) }
        ChooseControlsSheet(sources.controls) { if (state.sheet == EditSheet.CONTROLS) state.open(null) }
        return
    }
    key(which) {
        val sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
        )
        val scope = rememberCoroutineScope()
        val close: () -> Unit = {
            scope.launch { sheetState.hide() }.invokeOnCompletion { if (state.sheet == which) state.open(null) }
        }
        ModalBottomSheet(onDismissRequest = { if (state.sheet == which) state.open(null) }, sheetState = sheetState) {
            when (which) {
                EditSheet.ADD -> AddSheet(state, layout, widgetChoices, onAddWidget, onAddSite, close)
                EditSheet.ACTIONS -> Column(
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(start = 16.dp, end = 16.dp, bottom = 20.dp)
                ) {
                    ActionsSheet(state, layout, close)
                }
                EditSheet.CONTROLS -> Unit
            }
        }
    }
}

/** A sheet's [title] and the [note] under it. */
@Composable
private fun SheetHeading(title: String, note: String) {
    Text(
        title,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(bottom = 4.dp).semantics { heading() }
    )
    Text(
        note,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(bottom = 12.dp)
    )
}

/**
 * Add to Discover: segmented `Built-in | Widgets | Website` tabs backed by [LazyColumn], with cached API 31+
 * `previewLayout` widget previews and a dedicated Website tab featuring live Shape/Box preview before adding.
 */
@Composable
private fun AddSheet(
    state: DiscoverEditState,
    layout: DiscoverLayout,
    widgetChoices: suspend () -> List<WidgetChoice>,
    onAddWidget: (WidgetChoice) -> Unit,
    onAddSite: suspend (input: String, form: CardForm, shape: String) -> Result<Unit>,
    close: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var selectedTab by rememberSaveable { mutableStateOf(AddSheetTab.BUILT_IN) }
    val builtInSearchState = rememberTextFieldState()
    val widgetSearchState = rememberTextFieldState()
    val siteUrlState = rememberTextFieldState()
    var siteForm by rememberSaveable { mutableStateOf(CardForm.SHAPE) }
    var siteShape by rememberSaveable { mutableStateOf("flower") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var openGroup by rememberSaveable { mutableStateOf<String?>(null) }

    // Fetch widget choices lazily once the user opens the Widgets tab (backed by AndroidWidgetCards cache).
    val choices by produceState<List<WidgetChoice>?>(null, selectedTab == AddSheetTab.WIDGETS) {
        if (selectedTab != AddSheetTab.WIDGETS && value == null) return@produceState
        if (value != null) return@produceState
        value = try {
            widgetChoices()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun tileFor(kind: CardKind): PartTile {
        val status = state.partStatusFor(kind)
        if (kind in layout.hidden) {
            return PartTile(kind, showing = false, note = "Not on your page", action = "Tap to add") {
                state.addBack(kind)
                close()
                status.fix?.invoke()
            }
        }
        val spec = layout.cards.firstOrNull { it.kind == kind }
        if (spec == null || state.shown(spec)) {
            return PartTile(kind, showing = true, note = "On your page", action = null, onTap = null)
        }
        return PartTile(
            kind,
            showing = false,
            note = status.note,
            action = status.action,
            onTap = status.fix?.let { fix -> { close(); fix() } }
        )
    }

    fun submitSite(input: String, form: CardForm, shape: String) {
        val trimmed = input.trim()
        if (trimmed.isEmpty() || busy) return
        busy = true
        error = null
        scope.launch {
            val result = onAddSite(trimmed, form, shape)
            busy = false
            result.onSuccess {
                state.haptic(EditHaptic.TICK)
                state.announce("Website added")
                close()
            }.onFailure {
                state.haptic(EditHaptic.REJECT)
                val why = it.message ?: "That website couldn't be added. Check the address and try again."
                error = why
                state.announce(why)
            }
        }
    }

    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(max = 620.dp)
            .padding(horizontal = 16.dp)
    ) {
        Text(
            "Add to Discover",
            style = MaterialTheme.typography.headlineSmall,
            color = scheme.onSurface,
            modifier = Modifier.padding(top = 2.dp, bottom = 12.dp).semantics { heading() }
        )
        AddSheetTabBar(
            selected = selectedTab,
            onSelect = { tab ->
                selectedTab = tab
                error = null
            },
            modifier = Modifier.padding(bottom = 14.dp)
        )

        when (selectedTab) {
            AddSheetTab.BUILT_IN -> {
                val words = builtInSearchState.text.toString().trim()
                val tiles = CardKind.PAGE_ORDER
                    .filter { words.isEmpty() || it.label.contains(words, ignoreCase = true) }
                    .map(::tileFor)
                    .sortedBy { if (it.onTap != null) 0 else if (!it.showing) 1 else 2 }
                val rows = tiles.chunked(2)

                SearchField(
                    state = builtInSearchState,
                    placeholder = "Filter Discover cards",
                    onChanged = {},
                    onClear = { builtInSearchState.clearText() },
                    onGo = {},
                    modifier = Modifier.padding(bottom = 12.dp)
                )
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (rows.isEmpty()) {
                        item(key = "empty_builtin") {
                            Text(
                                "No Discover cards match.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = scheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 14.dp)
                            )
                        }
                    } else {
                        itemsIndexed(
                            rows,
                            key = { _, pair -> pair.joinToString(",") { it.kind.key } },
                            contentType = { _, _ -> "builtin_row" }
                        ) { _, pair ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                for (tile in pair) {
                                    OwnTile(tile, modifier = Modifier.weight(1f))
                                }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }

            AddSheetTab.WIDGETS -> {
                val words by remember(widgetSearchState) { derivedStateOf { widgetSearchState.text.toString().trim() } }
                val siteHint by remember(widgetSearchState) { derivedStateOf { words.takeIf(::looksLikeSite) } }
                val groups by remember(choices, widgetSearchState) {
                    derivedStateOf {
                        val query = words
                        choices.orEmpty()
                            .filter { query.isEmpty() || it.appLabel.contains(query, ignoreCase = true) || it.widgetLabel.contains(query, ignoreCase = true) }
                            .groupBy { it.packageName }
                            .values
                            .toList()
                    }
                }

                SearchField(
                    state = widgetSearchState,
                    placeholder = "Search apps or widgets",
                    onChanged = {},
                    onClear = { widgetSearchState.clearText() },
                    onGo = {
                        val hint = siteHint
                        if (hint != null) {
                            siteUrlState.setTextAndPlaceCursorAtEnd(hint)
                            selectedTab = AddSheetTab.WEBSITE
                        }
                    },
                    modifier = Modifier.padding(bottom = 12.dp)
                )
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    val hint = siteHint
                    if (hint != null) {
                        item(key = "site_shortcut", contentType = "site_shortcut") {
                            AddRow(
                                leading = { RoundIcon(Symbols.Outlined.Language, scheme.tertiaryContainer, scheme.onTertiaryContainer) },
                                title = hint,
                                detail = "Customize and add in the Website tab",
                                detailColor = scheme.onSurfaceVariant,
                                busy = false,
                                modifier = Modifier.padding(bottom = 10.dp),
                                onClick = {
                                    siteUrlState.setTextAndPlaceCursorAtEnd(hint)
                                    selectedTab = AddSheetTab.WEBSITE
                                }
                            )
                        }
                    }
                    val list = choices
                    if (list == null) {
                        item(key = "loading_widgets") {
                            Row(Modifier.padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                                ExpressiveLoadingIndicator(Modifier.size(22.dp).testTag(LOADING_INDICATOR_TAG), strokeWidth = 2.dp, wavelength = 10.dp)
                                Spacer(Modifier.width(12.dp))
                                Text("Finding widgets…", style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
                            }
                        }
                    } else if (groups.isEmpty()) {
                        item(key = "empty_widgets") {
                            Text(
                                if (list.isEmpty()) "No apps on this phone have a widget." else "No widgets match.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = scheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 14.dp)
                            )
                        }
                    } else {
                        itemsIndexed(
                            groups,
                            key = { _, widgets -> widgets.first().packageName },
                            contentType = { _, _ -> "widget_app_group" }
                        ) { i, widgets ->
                            val app = widgets.first()
                            val expanded = openGroup == app.packageName || (words.isNotEmpty() && groups.size == 1)
                            AppGroup(
                                app = app,
                                widgets = widgets,
                                expanded = expanded,
                                first = i == 0,
                                last = i == groups.lastIndex,
                                onToggle = { openGroup = if (openGroup == app.packageName) null else app.packageName },
                                onAdd = { choice ->
                                    onAddWidget(choice)
                                    close()
                                }
                            )
                        }
                    }
                }
            }

            AddSheetTab.WEBSITE -> {
                WebsiteTabContent(
                    urlState = siteUrlState,
                    form = siteForm,
                    shape = siteShape,
                    busy = busy,
                    error = error,
                    onUrlChanged = { error = null },
                    onFormChange = { siteForm = it },
                    onShapeChange = { siteShape = it },
                    onAdd = { submitSite(siteUrlState.text.toString(), siteForm, siteShape) },
                    modifier = Modifier.fillMaxWidth().weight(1f, fill = false)
                )
            }
        }
    }
}

/** Segmented `Built-in | Widgets | Website` selector bar. */
@Composable
private fun AddSheetTabBar(
    selected: AddSheetTab,
    onSelect: (AddSheetTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(CircleShape)
            .background(scheme.surfaceContainerHighest)
            .padding(4.dp)
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        for (tab in AddSheetTab.entries) {
            val active = tab == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 40.dp)
                    .clip(CircleShape)
                    .background(if (active) scheme.secondaryContainer else Color.Transparent)
                    .bouncyClickable(shape = CircleShape, role = Role.Tab) { onSelect(tab) }
                    .semantics { this.selected = active },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    tab.label,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (active) scheme.onSecondaryContainer else scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/** Dedicated Website tab: URL input, Shape vs Box selector, shape picker, live preview, and Add action. */
@Composable
private fun WebsiteTabContent(
    urlState: TextFieldState,
    form: CardForm,
    shape: String,
    busy: Boolean,
    error: String?,
    onUrlChanged: () -> Unit,
    onFormChange: (CardForm) -> Unit,
    onShapeChange: (String) -> Unit,
    onAdd: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val raw = urlState.text.toString().trim()
    val parsed = remember(raw) { if (raw.isEmpty()) null else normalizeSiteAddress(raw) }
    val validAddress = (parsed as? SiteAddressResult.Ok)?.address
    val validationHint = when {
        error != null -> error
        raw.isEmpty() -> "Enter any public https website to pin it as a card."
        parsed is SiteAddressResult.Refused -> when (parsed.reason) {
            SiteRefusal.NOT_SECURE -> "Only secure (https) sites can be added."
            SiteRefusal.NOT_PUBLIC -> "Only public websites can be added."
            SiteRefusal.NOT_AN_ADDRESS -> "Type a website address, like weekend.recipes."
        }
        else -> "The card shows the site's title and cover once added."
    }
    val previewData = remember(validAddress) { buildWebsitePreviewData(validAddress?.host, validAddress?.url) }

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item(key = "site_field") {
            Column {
                SearchField(
                    state = urlState,
                    placeholder = "weekend.recipes or https://example.com",
                    leadingIcon = Symbols.Outlined.Language,
                    onChanged = onUrlChanged,
                    onClear = {
                        urlState.clearText()
                        onUrlChanged()
                    },
                    onGo = { if (validAddress != null && !busy) onAdd() }
                )
                Text(
                    validationHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (error != null || (raw.isNotEmpty() && parsed is SiteAddressResult.Refused)) scheme.error else scheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 8.dp, top = 6.dp)
                )
            }
        }

        item(key = "site_preview") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(scheme.surfaceContainerHigh)
                    .padding(14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        "Preview",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = scheme.onSurfaceVariant
                    )
                    FormModeToggle(
                        selected = form,
                        onSelect = onFormChange
                    )
                }
                if (form == CardForm.SHAPE) {
                    ShapedCard(
                        content = ShapedContent.Site(previewData),
                        shape = shape,
                        modifier = Modifier.size(164.dp)
                    )
                } else {
                    SiteCardBox(
                        data = previewData,
                        modifier = Modifier.fillMaxWidth().height(136.dp)
                    )
                }
                if (form == CardForm.SHAPE) {
                    LazyRow(
                        modifier = Modifier.fillMaxWidth().selectableGroup(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(CARD_SHAPES, key = { it }, contentType = { "shape_swatch" }) { candidate ->
                            val isSelected = candidate == shape
                            Box(
                                Modifier
                                    .size(44.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .bouncyClickable(shape = RoundedCornerShape(12.dp), role = Role.RadioButton) { onShapeChange(candidate) }
                                    .semantics {
                                        this.selected = isSelected
                                        contentDescription = "${shapeName(candidate)} shape"
                                    }
                            ) {
                                ShapeSwatch(candidate, isSelected, Modifier.fillMaxSize())
                            }
                        }
                    }
                }
            }
        }

        item(key = "site_submit") {
            Button(
                onClick = onAdd,
                enabled = validAddress != null && !busy,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) {
                if (busy) {
                    ExpressiveLoadingIndicator(Modifier.size(20.dp), color = scheme.onPrimary, strokeWidth = 2.dp, wavelength = 10.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("Adding website…")
                } else {
                    Text("Add website card")
                }
            }
        }
    }
}

/** Compact Shape vs Box segmented toggle inside the Website preview card. */
@Composable
private fun FormModeToggle(
    selected: CardForm,
    onSelect: (CardForm) -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(scheme.surfaceContainerHighest)
            .padding(3.dp)
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        val options = listOf(CardForm.SHAPE to "Shape", CardForm.CARD to "Box")
        for ((form, label) in options) {
            val active = selected == form
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(if (active) scheme.primaryContainer else Color.Transparent)
                    .bouncyClickable(shape = CircleShape, role = Role.RadioButton) { onSelect(form) }
                    .semantics { this.selected = active }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    label,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (active) scheme.onPrimaryContainer else scheme.onSurfaceVariant
                )
            }
        }
    }
}

/** Builds a local zero-network preview [SiteData] for the Website tab. */
internal fun buildWebsitePreviewData(host: String?, url: String?): SiteData {
    val safeHost = host?.takeIf { it.isNotBlank() } ?: "example.com"
    val display = runCatching { IDN.toUnicode(safeHost, IDN.USE_STD3_ASCII_RULES) }.getOrDefault(safeHost).removePrefix("www.")
    val title = display.substringBefore('.').replaceFirstChar { it.uppercase() }
    return SiteData(
        url = url ?: "https://$safeHost/",
        domain = display,
        title = title.ifBlank { display },
        description = "Pinned website card on Discover",
        image = null,
        accent = domainAccent(safeHost),
        readAt = 0L,
        failed = false
    )
}

/**
 * One of the app's own parts as its tile shows it: [showing] on the page, or why not ([note]: "Not on your page",
 * "Needs calendar access", "Shows while something is playing"), and what a tap does about it ([action], [onTap]), if
 * anything can.
 */
private class PartTile(val kind: CardKind, val showing: Boolean, val note: String, val action: String?, val onTap: (() -> Unit)?)

/**
 * One of the app's own parts: its icon on a Material shape of its own, its name, and where it stands. One on view
 * carries a check; one a tap can help is in the primary colors and says what the tap does; one waiting for something
 * to show is quiet and not tappable.
 */
@Composable
private fun OwnTile(tile: PartTile, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val kind = tile.kind
    val tap = tile.onTap
    val back = if (tap != null) scheme.primaryContainer else scheme.surfaceVariant
    val ink = if (tap != null) scheme.onPrimaryContainer else scheme.onSurfaceVariant
    val outline = OWN_TILE_SHAPES[kind.ordinal % OWN_TILE_SHAPES.size]
    Column(
        modifier
            .clip(RoundedCornerShape(20.dp))
            .background(scheme.surfaceContainerHigh)
            .then(if (tap != null) Modifier.bouncyClickable(shape = RoundedCornerShape(20.dp), onClickLabel = tile.action, onClick = tap) else Modifier)
            .semantics(mergeDescendants = true) { contentDescription = "${kind.label}, ${tile.note}" }
            .padding(8.dp)
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(96.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(scheme.surfaceContainerHighest)
                .drawWithCache {
                    val side = size.minDimension * 0.72f
                    val path = Path()
                    if (side > 0f) CardShapes.outline(outline).addTo(path, side, (size.width - side) / 2f, (size.height - side) / 2f)
                    onDrawBehind { drawPath(path, back) }
                },
            contentAlignment = Alignment.Center
        ) {
            Icon(partIcon(kind), contentDescription = null, tint = ink, modifier = Modifier.size(28.dp))
            if (tile.showing) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .size(22.dp)
                        .background(scheme.primary, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Symbols.Filled.Check, contentDescription = null, tint = scheme.onPrimary, modifier = Modifier.size(14.dp))
                }
            }
        }
        Text(
            kind.label,
            style = MaterialTheme.typography.labelLarge,
            color = scheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp)
        )
        Text(
            tile.note,
            style = MaterialTheme.typography.bodySmall,
            color = scheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 4.dp, end = 4.dp)
        )
        val action = tile.action
        if (action != null && tap != null) {
            Text(
                action,
                style = MaterialTheme.typography.labelMedium,
                color = scheme.primary,
                maxLines = 1,
                modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 2.dp)
            )
        }
    }
}

/** The Material shapes the app's own tiles take in turn, so neighbors differ. */
private val OWN_TILE_SHAPES = listOf("cookie9", "clover4", "sunny", "cookie6", "arch", "flower", "pentagon", "cookie12", "gem", "softburst", "clover8", "cookie4")

/** The search/input field inside Add to Discover. */
@Composable
private fun SearchField(
    state: TextFieldState,
    placeholder: String,
    onChanged: () -> Unit,
    onClear: () -> Unit,
    onGo: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector = Symbols.Outlined.Search
) {
    val scheme = MaterialTheme.colorScheme
    TextField(
        state = state,
        inputTransformation = InputTransformation { onChanged() },
        placeholder = { Text(placeholder, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = { Icon(leadingIcon, contentDescription = null) },
        trailingIcon = if (state.text.isNotEmpty()) {
            { IconButton(onClick = onClear) { Icon(Symbols.Outlined.Close, contentDescription = "Clear") } }
        } else null,
        lineLimits = TextFieldLineLimits.SingleLine,
        shape = CircleShape,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = scheme.surfaceContainerHighest,
            unfocusedContainerColor = scheme.surfaceContainerHighest,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent
        ),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
        onKeyboardAction = { onGo() },
        modifier = modifier.fillMaxWidth()
    )
}

/** An icon on a round tile of [back]. */
@Composable
private fun RoundIcon(icon: ImageVector, back: Color, ink: Color) {
    Box(Modifier.size(40.dp).background(back, CircleShape), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(20.dp))
    }
}

/** One thing to add: its [leading] picture, [title] and [detail], and a plus (or a spinner while [busy]); a tap adds it. */
@Composable
private fun AddRow(
    leading: @Composable () -> Unit,
    title: String,
    detail: String?,
    detailColor: Color,
    busy: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(scheme.surfaceContainerHigh)
            .bouncyClickable(shape = RoundedCornerShape(24.dp), onClickLabel = "Add") { if (!busy) onClick() }
            .heightIn(min = 64.dp)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        leading()
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = scheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = detailColor, maxLines = 4, overflow = TextOverflow.Ellipsis)
        }
        if (busy) {
            ExpressiveLoadingIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, wavelength = 10.dp)
        } else {
            Icon(EditIcons.Add, contentDescription = null, tint = scheme.primary)
        }
    }
}

/**
 * An app with widgets: its icon, name and how many widgets it has; a tap opens it to its widgets' previews side by side,
 * each with its name. Grouped rows share one rounded block, as Settings lists are.
 */
@Composable
private fun AppGroup(
    app: WidgetChoice,
    widgets: List<WidgetChoice>,
    expanded: Boolean,
    first: Boolean,
    last: Boolean,
    onToggle: () -> Unit,
    onAdd: (WidgetChoice) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val big = 24.dp
    val small = 6.dp
    val shape = RoundedCornerShape(
        topStart = if (first) big else small, topEnd = if (first) big else small,
        bottomStart = if (last) big else small, bottomEnd = if (last) big else small
    )
    val turnState = animateFloatAsState(if (expanded) 180f else 0f, label = "chevron")
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(scheme.surfaceContainerHigh)
            .animateContentSize()
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .bouncyClickable(onClickLabel = if (expanded) "Hide widgets" else "Show widgets", onClick = onToggle)
                .heightIn(min = 64.dp)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            AppIcon(app)
            Column(Modifier.weight(1f)) {
                Text(app.appLabel, style = MaterialTheme.typography.titleSmall, color = scheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    if (widgets.size == 1) widgets.first().widgetLabel.ifBlank { "1 widget" } else "${widgets.size} widgets",
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(Symbols.Filled.ExpandMore, contentDescription = null, tint = scheme.onSurfaceVariant, modifier = Modifier.graphicsLayer { rotationZ = turnState.value })
        }
        if (expanded) {
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(widgets, key = { it.provider.flattenToString() }, contentType = { "widget_tile" }) { choice ->
                    WidgetTile(choice, choice.providerInfo) { onAdd(choice) }
                }
            }
        }
    }
}

/** One widget to add: its preview as the app draws it (API 31+ previewLayout, previewImage, or icon), and its name. */
@Composable
private fun WidgetTile(choice: WidgetChoice, info: AppWidgetProviderInfo?, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val preview by produceState<ImageBitmap?>(null, info) {
        value = if (info == null) null else previewBitmap(context, info)
    }
    Column(
        Modifier
            .width(156.dp)
            .clip(RoundedCornerShape(20.dp))
            .bouncyClickable(shape = RoundedCornerShape(20.dp), onClickLabel = "Add", onClick = onClick)
            .semantics(mergeDescendants = true) {
                contentDescription = listOf(choice.appLabel, choice.widgetLabel).filter { it.isNotBlank() }.distinct().joinToString(", ")
            }
            .padding(6.dp)
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(112.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(scheme.surfaceContainerHighest),
            contentAlignment = Alignment.Center
        ) {
            val image = preview ?: choice.icon
            if (image != null) {
                Image(
                    image,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = if (preview != null) Modifier.fillMaxSize().padding(8.dp) else Modifier.size(44.dp)
                )
            }
        }
        Text(
            choice.widgetLabel.ifBlank { choice.appLabel },
            style = MaterialTheme.typography.labelLarge,
            color = scheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp)
        )
    }
}

/**
 * Renders [info]'s widget preview into a bounded LRU-cached [ImageBitmap]:
 * 1. API 31+ `previewLayout` inflated safely via [RemoteViews] into a small offscreen bitmap;
 * 2. Fallback to `loadPreviewImage(context, 0)` scaled to at most 480 px;
 * 3. Final fallback to `loadIcon(context, 0)`.
 */
internal suspend fun previewBitmap(context: Context, info: AppWidgetProviderInfo): ImageBitmap? {
    val key = info.provider
    previewCache.get(key)?.let { return it }

    val renderedLayout = if (info.previewLayout != 0) {
        renderPreviewLayoutBitmap(context, info)
    } else {
        null
    }
    if (renderedLayout != null) {
        previewCache.put(key, renderedLayout)
        return renderedLayout
    }

    val fallback = withContext(Dispatchers.IO) {
        runCatching {
            val drawable = info.loadPreviewImage(context, 0) ?: info.loadIcon(context, 0) ?: return@runCatching null
            val w = drawable.intrinsicWidth.takeIf { it > 0 } ?: 240
            val h = drawable.intrinsicHeight.takeIf { it > 0 } ?: 240
            val k = minOf(1f, 480f / maxOf(w, h))
            drawable.toBitmap((w * k).toInt().coerceAtLeast(1), (h * k).toInt().coerceAtLeast(1)).asImageBitmap()
        }.getOrNull()
    }
    if (fallback != null) {
        previewCache.put(key, fallback)
    }
    return fallback
}

/**
 * Safely inflates and renders API 31+ [AppWidgetProviderInfo.previewLayout] on the main thread into a compact bitmap,
 * returning null if inflation fails or produces an empty transparent frame.
 */
private suspend fun renderPreviewLayoutBitmap(context: Context, info: AppWidgetProviderInfo): ImageBitmap? {
    val layoutRes = info.previewLayout
    val pkg = info.provider.packageName
    if (layoutRes == 0 || pkg.isBlank()) return null
    return withContext(Dispatchers.Main.immediate) {
        runCatching {
            val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
            val widthPx = (156f * density).roundToInt().coerceIn(140, 360)
            val heightPx = (112f * density).roundToInt().coerceIn(100, 260)
            val host = FrameLayout(context)
            val remoteViews = RemoteViews(pkg, layoutRes)
            val inflated = remoteViews.apply(context, host)
            inflated.measure(
                View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY)
            )
            inflated.layout(0, 0, widthPx, heightPx)
            val bitmap = createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            inflated.draw(canvas)
            if (hasVisiblePixels(bitmap)) {
                bitmap.asImageBitmap()
            } else {
                bitmap.recycle()
                null
            }
        }.getOrNull()
    }
}

/** Samples [bitmap] sparsely to verify a rendered preview layout actually drew non-transparent content. */
private fun hasVisiblePixels(bitmap: Bitmap): Boolean {
    val w = bitmap.width
    val h = bitmap.height
    if (w <= 0 || h <= 0) return false
    val stepX = (w / 12).coerceAtLeast(1)
    val stepY = (h / 12).coerceAtLeast(1)
    var y = 0
    while (y < h) {
        var x = 0
        while (x < w) {
            if ((bitmap[x, y] ushr 24) > 8) return true
            x += stepX
        }
        y += stepY
    }
    return false
}

/** Whether [text] is a web address rather than an app's name: no spaces, and a dot with a TLD in the host. */
internal fun looksLikeSite(text: String): Boolean {
    if (text.isEmpty() || text.any { it.isWhitespace() }) return false
    if (text.startsWith("http://", ignoreCase = true) || text.startsWith("https://", ignoreCase = true)) return true
    val hostEnd = text.indexOfFirst { it == '/' || it == '?' || it == '#' }.let { if (it < 0) text.length else it }
    val host = text.substring(0, hostEnd).substringBefore(':').trimEnd('.')
    val dot = host.lastIndexOf('.')
    return dot > 0 && host.length - dot - 1 >= 2 && host.substring(dot + 1).all { it.isLetter() }
}

/** The icon for one of the page's own parts, as its card's label has it. */
internal fun partIcon(kind: CardKind): ImageVector = when (kind) {
    CardKind.UP_NEXT -> Symbols.Filled.Event
    CardKind.REST_OF_DAY -> Symbols.Outlined.Schedule
    CardKind.WEATHER -> Symbols.Filled.WbSunny
    CardKind.TILES -> Symbols.Outlined.Timer
    CardKind.NOW_PLAYING -> Symbols.Outlined.MusicNote
    CardKind.CATCH_UP -> Symbols.Filled.Forum
    CardKind.CONTROLS -> Symbols.Outlined.Tune
    CardKind.PHONE -> Symbols.Outlined.PhoneAndroid
    CardKind.LEFT_OFF -> Symbols.Filled.History
    CardKind.WORD -> Symbols.AutoMirrored.Filled.MenuBook
    CardKind.YEAR -> Symbols.Filled.Event
    CardKind.TOMORROW -> Symbols.Outlined.CalendarMonth
    CardKind.APP -> Symbols.Outlined.Widgets
    CardKind.SITE -> Symbols.Outlined.Language
}

/** A widget's app icon in a circle, or the app's first letter in its color when it has none. */
@Composable
private fun AppIcon(choice: WidgetChoice) {
    val accent = Color(choice.accent)
    Box(
        Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(accent.copy(alpha = 0.2f)),
        contentAlignment = Alignment.Center
    ) {
        val icon = choice.icon
        if (icon != null) {
            Image(icon, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(36.dp))
        } else {
            Text(choice.appLabel.take(1).uppercase(), style = MaterialTheme.typography.titleMedium, color = accent)
        }
    }
}

/** Every edit of the selected card as a plain button. [close] closes the sheet after one is picked. */
@Composable
private fun ActionsSheet(state: DiscoverEditState, layout: DiscoverLayout, close: () -> Unit) {
    val spec = layout.cards.firstOrNull { it.id == state.selectedId }
    SheetHeading(spec?.let(state.label) ?: "Card actions", "Every change you can make to this card.")
    if (spec == null) return
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        for (action in state.actions(spec)) {
            ActionRow(action.label, action.icon, action.enabled) {
                action.run()
                if (state.sheet == EditSheet.ACTIONS) close()
            }
        }
    }
}

/** One edit in the actions sheet; dimmed and not tappable when it can't be done now. */
@Composable
private fun ActionRow(label: String, icon: ImageVector, enabled: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .then(
                if (enabled) Modifier.bouncyClickable(shape = RoundedCornerShape(16.dp), onClick = onClick)
                else Modifier.semantics(mergeDescendants = true) { role = Role.Button; disabled() }
            )
            .alpha(if (enabled) 1f else 0.4f)
            .heightIn(min = 52.dp)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Icon(icon, contentDescription = null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge, color = scheme.onSurface)
    }
}
