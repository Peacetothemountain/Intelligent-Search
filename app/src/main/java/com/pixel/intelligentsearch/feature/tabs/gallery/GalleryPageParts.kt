package com.pixel.intelligentsearch.feature.tabs.gallery

import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.indication
import androidx.compose.foundation.selection.toggleable
import com.pixel.intelligentsearch.core.ui.expressive.expressivePress
import com.pixel.intelligentsearch.feature.tabs.ui.rememberTick
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.maxLengthTrim
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.snapshotFlow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import kotlin.math.roundToInt
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pixel.intelligentsearch.core.ui.expressive.MatteGrain
import com.pixel.intelligentsearch.core.ui.pageGlowTones
import com.pixel.intelligentsearch.core.ui.symbols.Symbols as CoreSymbols
import com.pixel.intelligentsearch.feature.tabs.ui.ButtonKind
import com.pixel.intelligentsearch.feature.tabs.ui.PreviewButton
import com.pixel.intelligentsearch.feature.tabs.ui.PreviewIconButton
import com.pixel.intelligentsearch.feature.tabs.ui.Springs
import com.pixel.intelligentsearch.feature.tabs.ui.Symbols
import com.pixel.intelligentsearch.feature.tabs.ui.bouncyClickable
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/* The Gallery page's parts as the approved mockup (Direction B, refined) draws them: the big title, the look of the
 * week, Yours, the season's looks, and All Looks with its chips over the swatch fan. */

/** The page's side gutter (the mockup's 16). */
internal val GalleryGutter = 16.dp

/** The top bar: back, the small title that rises in once the big one has scrolled away, and the page's menu. */
@Composable
internal fun GalleryTopBar(showTitle: Boolean, onBack: () -> Unit, onTitle: () -> Unit, more: @Composable () -> Unit, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val s = remember { Animatable(if (showTitle) 1f else 0f) }
    // The small title grows with the text setting only up to 1.3 times, as Material's top app bars do: past that it
    // would no longer fit the bar.
    val fontScale = LocalDensity.current.fontScale
    val titleSize = (20f * minOf(fontScale, 1.3f) / fontScale).sp
    LaunchedEffect(showTitle) { s.animateTo(if (showTitle) 1f else 0f, Springs.spatial()) }
    Row(modifier.fillMaxWidth().height(64.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        PreviewIconButton(Symbols.ArrowBack, "Back", tint = scheme.onSurface, onClick = onBack)
        // As tall as its line at the largest text, so the small title is never cut off.
        Box(Modifier.weight(1f).heightIn(min = 30.dp).clipToBounds(), contentAlignment = Alignment.CenterStart) {
            Text(
                "Gallery", color = scheme.onSurface, maxLines = 1,
                style = MaterialTheme.typography.titleLarge.copy(fontSize = titleSize, lineHeight = titleSize * 1.3f, fontWeight = FontWeight.Medium),
                modifier = Modifier
                    .padding(start = 4.dp)
                    .graphicsLayer { translationY = (1f - s.value) * maxOf(size.height, 40.dp.toPx()) }
                    .then(if (showTitle) Modifier.bouncyClickable(RoundedCornerShape(12.dp), onClickLabel = "Scroll to the top", onClick = onTitle) else Modifier.clearAndSetSemantics { })
            )
        }
        more()
        val themeMode = com.pixel.intelligentsearch.core.theme.LocalThemeMode.current
        if (themeMode.isFestive) {
            com.pixel.intelligentsearch.core.ui.FestiveChristmasTree(
                size = if (themeMode.isFullChristmas) 36.dp else 32.dp,
                ornate = themeMode.isFullChristmas,
                onTap = null,
                modifier = Modifier.padding(end = 10.dp)
            )
        }
    }
}

/** The page's big title. */
@Composable
internal fun DisplayTitle() {
    Text(
        "Gallery", color = MaterialTheme.colorScheme.onSurface,
        style = MaterialTheme.typography.displayMedium.copy(fontSize = 45.sp, lineHeight = 47.sp, fontWeight = FontWeight.Medium, letterSpacing = (-0.6).sp),
        modifier = Modifier.padding(start = 2.dp, end = 2.dp, bottom = 16.dp).semantics { heading() }
    )
}

/** A section's title in primary, with an optional count or [badge] beside it and a button at its end. */
@Composable
internal fun SectionTitle(
    title: String, modifier: Modifier = Modifier, count: Int? = null, badge: (@Composable () -> Unit)? = null, trailing: (@Composable () -> Unit)? = null
) {
    val scheme = MaterialTheme.colorScheme
    Row(modifier.fillMaxWidth().padding(start = 2.dp, end = 2.dp, top = 28.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Text(
                title,
                color = scheme.primary,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.headlineSmall.copy(fontSize = 24.sp, fontWeight = FontWeight.Medium, letterSpacing = (-0.1).sp),
                modifier = Modifier.weight(1f, fill = false).semantics { heading() }
            )
            if (count != null) Box(
                Modifier.padding(start = 8.dp).heightIn(min = 26.dp).widthIn(min = maxOf(32.dp, 18.dp + 8.dp * count.toString().length)).background(scheme.primaryContainer, RoundedCornerShape(13.dp)).padding(horizontal = 6.dp),
                contentAlignment = Alignment.Center
            ) { Text("$count", color = scheme.onPrimaryContainer, style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold)) }
            badge?.invoke()
        }
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            trailing()
        }
    }
}

/** A tonal button with its icon (Paste a Code), enforcing a 48 dp touch target. */
@Composable
internal fun TonalIconButton(text: String, icon: ImageVector, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    MorphButton(
        GroupButton(text, icon, scheme.secondaryContainer, scheme.onSecondaryContainer, onClick = onClick),
        48.dp, listOf(24.dp, 24.dp, 24.dp, 24.dp), fontSize = 14f, pressed = 12.dp
    )
}

/** The week the look of the week is for, formatted in the user's active locale. */
internal fun weekLabel(today: LocalDate): String {
    val mon = today.with(DayOfWeek.MONDAY)
    val sun = mon.plusDays(6)
    val locale = Locale.getDefault()
    fun m(d: LocalDate) = d.month.getDisplayName(TextStyle.SHORT, locale)
    return if (mon.month == sun.month) "${m(mon)} ${mon.dayOfMonth} to ${sun.dayOfMonth}" else "${m(mon)} ${mon.dayOfMonth} to ${m(sun)} ${sun.dayOfMonth}"
}

/** The matte film grain over a container. */
private fun Modifier.grain(dark: Boolean): Modifier = drawBehind {
    if (MatteGrain.drawn) drawRect(MatteGrain.brush(1), alpha = if (dark) 0.022f else 0.014f)
}

/** Look of the week: the primary container with the page glow's tones in it, its window, name, chips and buttons. */
@Composable
internal fun HeroB(
    look: Look, state: GalleryState, phoneDark: Boolean, today: LocalDate,
    registerScene: (LayoutCoordinates) -> Unit, registerBar: (LayoutCoordinates) -> Unit,
    onOpen: () -> Unit, onApply: () -> Unit, onCustomize: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val dark = scheme.dark
    val on = look.id == state.current.id
    val fg = scheme.onPrimaryContainer
    val tones = remember(scheme.primary) { pageGlowTones(scheme.primary) }
    val strength = if (dark) 0.8f else 0.35f
    val posture = com.pixel.intelligentsearch.core.ui.rememberEffectiveFoldablePosture()
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(32.dp))
            .background(scheme.primaryContainer)
            .drawWithCache {
                // Hoisted glow mesh: built once per card size/palette instead of allocating radial gradients per frame.
                fun pool(cx: Float, cy: Float, rx: Float, c: Color) = Brush.radialGradient(
                    0f to c, 1f to c.copy(alpha = 0f),
                    center = Offset(cx, cy), radius = rx.coerceAtLeast(1f)
                )
                val b0 = pool(0f, size.height, size.width * 0.75f, tones[0].copy(alpha = 0.7f * strength))
                val b1 = pool(size.width, size.height * 0.8f, size.width * 0.65f, tones[2].copy(alpha = 0.6f * strength))
                val b2 = pool(size.width * 0.7f, 0f, size.width * 0.6f, scheme.tertiary.copy(alpha = 0.22f * strength))
                onDrawBehind {
                    drawRect(b0)
                    drawRect(b1)
                    drawRect(b2)
                }
            }
            .grain(dark)
            .padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 14.dp)
    ) {
        val innerWidth = maxWidth
        val split = if (innerWidth >= 600.dp) {
            posture.verticalSplit(
                containerWidthDp = innerWidth,
                containerStartOffsetDp = GalleryGutter + 8.dp,
                minGapDp = if (posture.isBookPosture) 24.dp else 16.dp,
                minLeftDp = 280.dp,
                minRightDp = 260.dp,
                fallbackLeftFraction = 0.50f,
                allowWithoutHinge = true
            )
        } else {
            null
        }
        val badgeRow = @Composable {
            Row(Modifier.padding(start = 6.dp, end = 6.dp, top = 4.dp, bottom = 10.dp).semantics(mergeDescendants = true) { }, verticalAlignment = Alignment.CenterVertically) {
                ShapeBadge(PolarShape.Cookie12, 40.dp, scheme.tertiary) { Icon(Symbols.AwardStarFilled, null, tint = scheme.onTertiary, modifier = Modifier.size(22.dp)) }
                Column(Modifier.padding(start = 10.dp)) {
                    Text("Look of the Week", color = fg, style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold))
                    Text(weekLabel(today), color = fg.copy(alpha = 0.8f), style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp))
                }
            }
        }
        val detailsBlock = @Composable {
            Column(Modifier.semantics(mergeDescendants = true) { contentDescription = "Look of the week: " + look.spoken(on, phoneDark, today) }) {
                Text(
                    look.name, color = fg, maxLines = 2,
                    style = MaterialTheme.typography.headlineLarge.copy(fontSize = 30.sp, lineHeight = 33.sp, fontWeight = FontWeight.Medium, letterSpacing = (-0.3).sp),
                    modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = if (split != null) 2.dp else 12.dp, bottom = 2.dp)
                )
                if (on) Text("On your phone now", color = fg, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 8.dp))
                Text(
                    look.desc, color = fg.copy(alpha = 0.8f), maxLines = if (split != null) 2 else 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.5.sp),
                    modifier = Modifier.padding(start = 8.dp, end = 8.dp, bottom = 10.dp)
                )
            }
            LookChips(look, phoneDark, today, fg.copy(alpha = 0.12f).compositeOn(scheme.primaryContainer), fg, fg, Modifier.padding(start = 8.dp, end = 8.dp, bottom = 12.dp))
            ConnectedButtons(
                Modifier.padding(horizontal = 6.dp), height = 52.dp, outer = 26.dp, fontSize = 15.5f,
                left = GroupButton("Try It", Symbols.Fullscreen, fg.copy(alpha = 0.14f).compositeOn(scheme.primaryContainer), fg, "Try ${look.name}", onOpen),
                right = if (on) GroupButton("Customize", Symbols.Tune, scheme.primary, scheme.onPrimary, "Customize ${look.name}", onCustomize)
                else GroupButton("Apply", Symbols.Check, scheme.primary, scheme.onPrimary, "Apply ${look.name}", onApply)
            )
        }
        if (split != null) {
            // Side-by-side editorial hero on unfolded foldables & wide screens: realistic home-screen preview on
            // the left half and typography/actions on the right half, separated cleanly across any vertical hinge.
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier.width(split.leftWidth).padding(start = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    val previewW = (split.leftWidth - 4.dp).coerceAtLeast(220.dp)
                    val previewH = (previewW * (152f / 312f)).coerceIn(156.dp, 212.dp)
                    LookWindowBox(
                        look, phoneDark, previewW, previewH, RoundedCornerShape(22.dp),
                        register = registerScene, registerBar = registerBar, badge = on, onClick = onOpen
                    )
                }
                Spacer(Modifier.width(split.gapWidth))
                Column(modifier = Modifier.width(split.rightWidth)) {
                    badgeRow()
                    detailsBlock()
                }
            }
        } else {
            Column(Modifier.fillMaxWidth()) {
                badgeRow()
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    LookWindowBox(
                        look, phoneDark, maxWidth, maxWidth * (132f / 312f), RoundedCornerShape(22.dp),
                        register = registerScene, registerBar = registerBar, badge = on, onClick = onOpen
                    )
                }
                detailsBlock()
            }
        }
    }
}

private fun Color.compositeOn(bg: Color): Color = this.compositeOver(bg)

/** Yours: the look that is on, the one before (the lasting undo), the saved ones, and Save Current. */
@Composable
internal fun YoursRowB(
    state: GalleryState, phoneDark: Boolean,
    register: (String, LayoutCoordinates) -> Unit, registerBar: (String, LayoutCoordinates) -> Unit,
    onOpen: (Look) -> Unit, onMenu: (Rect, String, Look) -> Unit, onSaveCurrent: () -> Unit,
    rootCoords: () -> LayoutCoordinates?,
    onMoveSaved: ((String, Int) -> Unit)? = null
) {
    val scheme = MaterialTheme.colorScheme
    val tiles = buildList {
        add("now" to state.current)
        state.before?.let { add("before" to it) }
        state.saved.filter { it.id != state.current.id && it.id != state.before?.id }.forEach { add("saved" to it) }
    }
    Row(
        Modifier
            .fillMaxWidth()
            .bleed(GalleryGutter)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = GalleryGutter),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        for ((kind, look) in tiles) {
            val name = if (kind == "before") "Before" else look.name
            // TalkBack says one name for the tile and its menu: "Before: Ink", as the title alone doesn't say which look.
            val spoken = if (kind == "before") "Before: ${look.name}" else look.name
            val sub = when (kind) {
                "now" -> "Wearing it now"
                "before" -> "Your look before"
                else -> "Saved"
            }
            val savedIdx = if (kind == "saved") state.saved.indexOfFirst { it.id == look.id } else -1
            val reorderModifier = if (savedIdx >= 0 && onMoveSaved != null && state.saved.size > 1) {
                Modifier.semantics {
                    customActions = listOfNotNull(
                        if (savedIdx > 0) CustomAccessibilityAction("Move earlier") { onMoveSaved(look.id, -1); true } else null,
                        if (savedIdx < state.saved.lastIndex) CustomAccessibilityAction("Move later") { onMoveSaved(look.id, 1); true } else null
                    )
                }
            } else Modifier
            var more by remember { mutableStateOf<LayoutCoordinates?>(null) }
            Column(Modifier.width(150.dp).then(reorderModifier).semantics(mergeDescendants = false) { }) {
                LookWindowBox(
                    look, phoneDark, 150.dp, 84.dp, RoundedCornerShape(20.dp),
                    register = { register(look.id, it) }, registerBar = { registerBar(look.id, it) },
                    badge = kind == "now", onClick = { onOpen(look) }, label = spoken
                ) {
                    Box(Modifier.fillMaxWidth().height(84.dp)) {
                        // Full 48dp corner hit area around the 30dp menu circle so taps on More never open the tile.
                        Box(
                            Modifier
                                .align(Alignment.TopEnd)
                                .size(48.dp)
                                .bouncyClickable(CircleShape) {
                                    val root = rootCoords()
                                    val c = more
                                    if (root != null && c != null && c.isAttached) onMenu(root.localBoundingBoxOf(c, clipBounds = false), kind, look)
                                }
                                .semantics { contentDescription = "More for $spoken" },
                            contentAlignment = Alignment.TopEnd
                        ) {
                            Box(
                                Modifier
                                    .padding(6.dp)
                                    .size(30.dp)
                                    .onGloballyPositioned { more = it }
                                    .background(Color(0xA61E181A), CircleShape)
                                    .border(1.dp, Color.White.copy(alpha = 0.3f), CircleShape),
                                contentAlignment = Alignment.Center
                            ) { Icon(Symbols.MoreVert, null, tint = Color.White, modifier = Modifier.size(19.dp)) }
                        }
                    }
                }
                Text(name, color = scheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold), modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 7.dp))
                Text(sub, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp), modifier = Modifier.padding(horizontal = 4.dp))
            }
        }
        if (state.currentUnsaved) {
            val full = state.savedFull
            Column(Modifier.width(104.dp).bouncyClickable(RoundedCornerShape(20.dp), onClick = onSaveCurrent)) {
                Box(Modifier.fillMaxWidth().height(84.dp).background(if (scheme.dark) scheme.surfaceContainer else scheme.surfaceContainerLowest, RoundedCornerShape(20.dp)), contentAlignment = Alignment.Center) {
                    ShapeBadge(PolarShape.Sunny, 46.dp, scheme.primary) { Icon(if (full) Symbols.Bookmarks else Symbols.BookmarkAddFilled, null, tint = scheme.onPrimary, modifier = Modifier.size(22.dp)) }
                }
                Text(if (full) "Saved Looks Are Full" else "Save This One", color = scheme.onSurface, maxLines = 2, style = MaterialTheme.typography.titleSmall.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold), modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 7.dp))
                if (!full) Text("Keep it for later", color = scheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp), modifier = Modifier.padding(horizontal = 4.dp))
            }
        }
    }
}

/** Widens the element by [bleed] on each side, past its parent's padding. */
private fun Modifier.bleed(bleed: Dp): Modifier = layout { measurable, constraints ->
    val extra = bleed.roundToPx() * 2
    val p = measurable.measure(constraints.copy(minWidth = constraints.minWidth + extra, maxWidth = constraints.maxWidth + extra))
    layout(constraints.maxWidth, p.height) { p.place(-bleed.roundToPx(), 0) }
}

/**
 * The season's looks: the tertiary container, matte, with a card for each look in season. In the dark theme it is a
 * dark surface toned with the tertiary (as the approved mockup's dark box is): a bright tertiary container that size
 * would glare and outrank the look of the week above it.
 */
@Composable
internal fun SeasonSection(
    season: Season, looks: List<Look>, state: GalleryState, phoneDark: Boolean,
    register: (String, LayoutCoordinates) -> Unit, registerBar: (String, LayoutCoordinates) -> Unit,
    onOpen: (Look) -> Unit, onApply: (Look) -> Unit, onCustomize: () -> Unit,
    onShuffle: (() -> Unit)? = null
) {
    val scheme = MaterialTheme.colorScheme
    val dark = scheme.dark
    val container = if (dark) androidx.compose.ui.graphics.lerp(scheme.surfaceContainerLow, scheme.tertiary, 0.16f) else scheme.tertiaryContainer
    val fg = if (dark) scheme.onSurface else scheme.onTertiaryContainer
    val fgSub = if (dark) scheme.onSurfaceVariant else fg.copy(alpha = 0.85f)
    val shuffleScope = rememberCoroutineScope()
    val shuffleSpin = remember { Animatable(0f) }
    Column(
        Modifier
            .padding(top = 28.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(32.dp))
            .background(container)
            .grain(scheme.dark)
            .padding(start = 8.dp, end = 8.dp, top = 12.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 4.dp, top = 2.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            ShapeBadge(PolarShape.Burst, 44.dp, scheme.tertiary) { Icon(Symbols.EcoFilled, null, tint = scheme.onTertiary, modifier = Modifier.size(22.dp)) }
            Column(Modifier.weight(1f).padding(start = 12.dp, end = 8.dp)) {
                Text("${season.title} Looks", color = fg, style = MaterialTheme.typography.headlineSmall.copy(fontSize = 24.sp, lineHeight = 28.sp, fontWeight = FontWeight.Medium), modifier = Modifier.semantics { heading() })
                Text("Fresh picks every 3 days", color = fgSub, style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold))
            }
            if (onShuffle != null) {
                val pillBg = if (dark) scheme.surfaceContainerHigh else scheme.surfaceContainerLowest.copy(alpha = 0.85f)
                Box(
                    Modifier
                        .size(48.dp)
                        .bouncyClickable(CircleShape, role = Role.Button, onClickLabel = "Shuffle suggested looks") {
                            onShuffle()
                            shuffleScope.launch {
                                val next = shuffleSpin.targetValue + 180f
                                shuffleSpin.animateTo(next, Springs.spatial())
                            }
                        }
                        .semantics { contentDescription = "Shuffle suggested looks" },
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(pillBg, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            CoreSymbols.Outlined.Shuffle,
                            contentDescription = null,
                            tint = fg,
                            modifier = Modifier
                                .size(20.dp)
                                .graphicsLayer { rotationZ = shuffleSpin.value % 360f }
                        )
                    }
                }
            }
        }
        val posture = com.pixel.intelligentsearch.core.ui.rememberEffectiveFoldablePosture()
        val seasonCard = @Composable { look: Look, cardModifier: Modifier ->
            val key = "season:${look.id}"
            val on = look.id == state.current.id
            Column(cardModifier.background(if (scheme.dark) scheme.surfaceContainerHigh else scheme.surfaceContainerLowest, RoundedCornerShape(26.dp)).padding(6.dp)) {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val boxH = (maxWidth * (96f / 304f)).coerceAtMost(150.dp)
                    LookWindowBox(
                        look, phoneDark, maxWidth, boxH, RoundedCornerShape(20.dp),
                        register = { register(key, it) }, registerBar = { registerBar(key, it) }, badge = on, onClick = { onOpen(look) }
                    ) {
                        Box(Modifier.fillMaxWidth().height(boxH)) {
                            // Decorative visual badge inside LookWindowBox; the window itself owns the tap & semantics.
                            Row(
                                Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(8.dp)
                                    .height(32.dp)
                                    .background(Color(0xA61E181A), RoundedCornerShape(16.dp))
                                    .border(1.dp, Color.White.copy(alpha = 0.3f), RoundedCornerShape(16.dp))
                                    .clearAndSetSemantics { }
                                    .padding(start = 9.dp, end = 12.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(Symbols.Fullscreen, null, tint = Color.White, modifier = Modifier.size(17.dp))
                                // Its chip is 32 dp tall over the picture: the label grows with large text only so far, so it
                                // stays inside it and off the bar under it.
                                val fs = LocalDensity.current.fontScale
                                Text("Try It", color = Color.White, maxLines = 1, style = MaterialTheme.typography.labelMedium.copy(fontSize = (12.5f * fs.coerceAtMost(1.3f) / fs).sp, fontWeight = FontWeight.SemiBold))
                            }
                        }
                    }
                }
                // With large text in a narrow card the button goes under the name, which then keeps its whole words
                // (beside it, "Harvest" was split as "Har-vest").
                androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val stacked = LocalDensity.current.fontScale >= 1.3f && maxWidth < 300.dp
                    val text = @Composable { m: Modifier ->
                        Column(m.semantics(mergeDescendants = true) { }) {
                            Text(look.name, color = scheme.onSurface, style = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp, fontWeight = FontWeight.Medium, hyphens = androidx.compose.ui.text.style.Hyphens.None))
                            Text(look.desc, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.5.sp))
                        }
                    }
                    val button = @Composable {
                        if (on) MorphButton(GroupButton("Customize", Symbols.Tune, scheme.primaryContainer, scheme.onPrimaryContainer, onClick = onCustomize), 48.dp, listOf(24.dp, 24.dp, 24.dp, 24.dp), fontSize = 15f, pressed = 12.dp)
                        else MorphButton(GroupButton("Apply", Symbols.Check, scheme.primaryContainer, scheme.onPrimaryContainer, "Apply ${look.name}") { onApply(look) }, 48.dp, listOf(24.dp, 24.dp, 24.dp, 24.dp), fontSize = 15f, pressed = 12.dp)
                    }
                    if (stacked) {
                        Column(Modifier.padding(start = 10.dp, end = 6.dp, top = 10.dp, bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            text(Modifier.fillMaxWidth())
                            button()
                        }
                    } else {
                        Row(Modifier.padding(start = 10.dp, end = 6.dp, top = 10.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            text(Modifier.weight(1f))
                            Spacer(Modifier.width(10.dp))
                            button()
                        }
                    }
                }
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val split = if (maxWidth >= 600.dp) {
                posture.verticalSplit(
                    containerWidthDp = maxWidth,
                    containerStartOffsetDp = GalleryGutter + 8.dp,
                    minGapDp = if (posture.isBookPosture) 24.dp else 10.dp,
                    minLeftDp = 280.dp,
                    minRightDp = 280.dp,
                    fallbackLeftFraction = 0.50f,
                    allowWithoutHinge = true
                )
            } else {
                null
            }
            if (split != null) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (pair in looks.chunked(2)) {
                        Row(Modifier.fillMaxWidth()) {
                            seasonCard(pair[0], Modifier.width(split.leftWidth))
                            Spacer(Modifier.width(split.gapWidth))
                            if (pair.size > 1) {
                                seasonCard(pair[1], Modifier.width(split.rightWidth))
                            } else {
                                Spacer(Modifier.width(split.rightWidth))
                            }
                        }
                    }
                }
            } else {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (look in looks) {
                        seasonCard(look, Modifier.fillMaxWidth())
                    }
                }
            }
        }
    }
}

/**
 * The chips over the fan or grid: in Fan mode each turns the fan to its kind's first look; in Grid mode each filters
 * by category (tapping the active category clears it). Every chip enforces a 48 dp minimum interactive touch target.
 */
@Composable
internal fun FanChips(selected: String?, onPick: (String) -> Unit, modifier: Modifier = Modifier) {
    val chips = FAN_GROUPS.map { Triple(it.f, it.name, it.icon) }
    val scroll = rememberScrollState()
    // Each chip's span in the row (px), for bringing the selected one into view.
    val spans = remember { HashMap<String, Pair<Int, Int>>() }
    var rowWidth by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    LaunchedEffect(selected, rowWidth) {
        val key = selected ?: return@LaunchedEffect
        val (start, end) = spans[key] ?: return@LaunchedEffect
        if (rowWidth <= 0) return@LaunchedEffect
        val margin = with(density) { (GalleryGutter + 8.dp).roundToPx() }
        val to = when {
            start - margin < scroll.value -> start - margin
            end + margin > scroll.value + rowWidth -> end + margin - rowWidth
            else -> return@LaunchedEffect
        }
        scroll.animateScrollTo(to.coerceIn(0, scroll.maxValue), Springs.spatial())
    }
    Row(
        modifier
            .fillMaxWidth()
            .bleed(GalleryGutter)
            .selectableGroup()
            .semantics { contentDescription = "Categories" }
            .onSizeChanged { rowWidth = it.width }
            .horizontalScroll(scroll)
            .padding(start = GalleryGutter, end = GalleryGutter, top = 0.dp, bottom = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        for ((f, label, icon) in chips) BoxChip(
            label, icon, f == selected,
            Modifier.onPlaced { c -> val x = c.positionInParent().x.roundToInt(); spans[f] = x to x + c.size.width }
        ) { onPick(f) }
    }
}

@Composable
private fun BoxChip(label: String, icon: ImageVector, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val u = remember { Animatable(if (selected) 1f else 0f) }
    LaunchedEffect(selected) { u.animateTo(if (selected) 1f else 0f, Springs.fast()) }
    Box(
        modifier
            .heightIn(min = 48.dp)
            .bouncyClickable(RoundedCornerShape(18.dp), role = Role.RadioButton, ripple = false, onClick = onClick)
            .semantics { this.selected = selected },
        contentAlignment = Alignment.Center
    ) {
        Row(
            Modifier
                .heightIn(min = 36.dp)
                .graphicsLayer {
                    shape = RoundedCornerShape((18f + (10f - 18f) * u.value).coerceAtLeast(0f).dp)
                    clip = true
                }
                .background(if (selected) scheme.secondaryContainer else Color.Transparent)
                .drawBehind {
                    if (!selected) drawRoundRect(
                        scheme.outlineVariant, cornerRadius = androidx.compose.ui.geometry.CornerRadius(18.dp.toPx()),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx())
                    )
                }
                .padding(start = 10.dp, end = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.size(18.dp)) {
                Icon(
                    icon, null, tint = if (selected) scheme.onSecondaryContainer else scheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp).graphicsLayer { val k = (1f - u.value).coerceIn(0f, 1f); scaleX = k; scaleY = k }
                )
                Icon(
                    Symbols.Check, null, tint = scheme.onSecondaryContainer,
                    modifier = Modifier.size(18.dp).graphicsLayer { val k = u.value.coerceIn(0f, 1.2f); scaleX = k; scaleY = k; rotationZ = (1f - u.value) * -90f }
                )
            }
            Text(
                label, color = if (selected) scheme.onSecondaryContainer else scheme.onSurfaceVariant, maxLines = 1,
                style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold),
                modifier = Modifier.padding(start = 6.dp)
            )
        }
    }
}

/**
 * Connected Fan / Grid view mode toggle placed alongside All Looks and [FanChips].
 * Each segment has a full 48 dp interactive touch target with M3 Expressive morphing corners.
 */
@Composable
internal fun GalleryBrowseModeToggle(
    mode: GalleryBrowseMode,
    onMode: (GalleryBrowseMode) -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier
            .selectableGroup()
            .semantics { contentDescription = "Browse layout" },
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val entries = listOf(
            Triple(GalleryBrowseMode.Fan, "Fan", Symbols.ViewCarousel),
            Triple(GalleryBrowseMode.Grid, "Grid", Symbols.GridView)
        )
        entries.forEachIndexed { index, (choice, label, icon) ->
            val on = mode == choice
            val inner by animateDpAsState(if (on) 24.dp else 6.dp, Springs.morph(), label = "browseMode")
            val outer = 24.dp
            val shape = if (index == 0) RoundedCornerShape(outer, inner, inner, outer)
            else RoundedCornerShape(inner, outer, outer, inner)
            Row(
                Modifier
                    .heightIn(min = 48.dp)
                    .widthIn(min = 48.dp)
                    .bouncyClickable(shape, role = Role.RadioButton) { onMode(choice) }
                    .background(if (on) scheme.secondaryContainer else scheme.surfaceContainerHigh, shape)
                    .semantics {
                        selected = on
                        contentDescription = "$label view"
                    }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    icon, null,
                    tint = if (on) scheme.onSecondaryContainer else scheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    label,
                    color = if (on) scheme.onSecondaryContainer else scheme.onSurfaceVariant,
                    maxLines = 1,
                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                )
            }
        }
    }
}

/**
 * Search field + multi-facet filter pills (Dynamic/Fixed, Dark/Light/Glass, System/Material) for scanning the look
 * catalog quickly. Activating any facet or typing a search switches smoothly into Grid view.
 */
@Composable
internal fun GallerySearchAndFacets(
    filter: GalleryFilterState,
    resultCount: Int,
    totalCount: Int,
    onChange: (GalleryFilterState) -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val focusManager = LocalFocusManager.current
    Column(modifier.fillMaxWidth()) {
        // Matte search pill (48 dp tall)
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(if (scheme.dark) scheme.surfaceContainerHigh else scheme.surfaceContainerLowest)
                .border(1.dp, scheme.outlineVariant.copy(alpha = 0.7f), RoundedCornerShape(24.dp))
                .padding(start = 14.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Symbols.Search, null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
            Box(
                Modifier
                    .weight(1f)
                    .padding(horizontal = 10.dp, vertical = 12.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                val searchState = rememberTextFieldState(filter.query)
                val latestFilter by androidx.compose.runtime.rememberUpdatedState(filter)
                val latestOnChange by androidx.compose.runtime.rememberUpdatedState(onChange)
                LaunchedEffect(filter.query) {
                    if (searchState.text.toString() != filter.query) {
                        searchState.setTextAndPlaceCursorAtEnd(filter.query)
                    }
                }
                LaunchedEffect(searchState) {
                    snapshotFlow { searchState.text.toString() }.collect { q ->
                        val current = latestFilter
                        if (q != current.query) latestOnChange(current.copy(query = q.take(48)))
                    }
                }
                if (filter.query.isEmpty()) {
                    Text(
                        "Search looks, tags, colors…",
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
                BasicTextField(
                    state = searchState,
                    inputTransformation = InputTransformation.maxLengthTrim(48),
                    lineLimits = TextFieldLineLimits.SingleLine,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = scheme.onSurface),
                    cursorBrush = SolidColor(scheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    onKeyboardAction = { focusManager.clearFocus() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics { contentDescription = "Search looks" }
                )
            }
            if (filter.query.isNotEmpty()) {
                PreviewIconButton(
                    Symbols.Close, "Clear search",
                    tint = scheme.onSurfaceVariant, size = 48.dp
                ) { onChange(filter.copy(query = "")) }
            }
        }
        // Multi-facet filter pills: Dynamic vs Fixed, Dark / Light / Glass, System vs Material
        Row(
            Modifier
                .fillMaxWidth()
                .bleed(GalleryGutter)
                .horizontalScroll(rememberScrollState())
                .padding(start = GalleryGutter, end = GalleryGutter, top = 4.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FacetTogglePill(
                label = "Dynamic",
                selected = filter.colorMode == ColorModeFilter.Dynamic,
                onClick = {
                    onChange(filter.copy(colorMode = if (filter.colorMode == ColorModeFilter.Dynamic) ColorModeFilter.Any else ColorModeFilter.Dynamic))
                }
            )
            FacetTogglePill(
                label = "Fixed",
                selected = filter.colorMode == ColorModeFilter.Fixed,
                onClick = {
                    onChange(filter.copy(colorMode = if (filter.colorMode == ColorModeFilter.Fixed) ColorModeFilter.Any else ColorModeFilter.Fixed))
                }
            )
            FacetTogglePill(
                label = "Dark",
                selected = filter.surfaceTone == SurfaceToneFilter.Dark,
                onClick = {
                    onChange(filter.copy(surfaceTone = if (filter.surfaceTone == SurfaceToneFilter.Dark) SurfaceToneFilter.Any else SurfaceToneFilter.Dark))
                }
            )
            FacetTogglePill(
                label = "Light",
                selected = filter.surfaceTone == SurfaceToneFilter.Light,
                onClick = {
                    onChange(filter.copy(surfaceTone = if (filter.surfaceTone == SurfaceToneFilter.Light) SurfaceToneFilter.Any else SurfaceToneFilter.Light))
                }
            )
            FacetTogglePill(
                label = "Glass",
                selected = filter.surfaceTone == SurfaceToneFilter.Glass,
                onClick = {
                    onChange(filter.copy(surfaceTone = if (filter.surfaceTone == SurfaceToneFilter.Glass) SurfaceToneFilter.Any else SurfaceToneFilter.Glass))
                }
            )
            FacetTogglePill(
                label = "System",
                selected = filter.design == DesignFilter.System,
                onClick = {
                    onChange(filter.copy(design = if (filter.design == DesignFilter.System) DesignFilter.Any else DesignFilter.System))
                }
            )
            FacetTogglePill(
                label = "Material",
                selected = filter.design == DesignFilter.Material,
                onClick = {
                    onChange(filter.copy(design = if (filter.design == DesignFilter.Material) DesignFilter.Any else DesignFilter.Material))
                }
            )
            if (filter.isActive) {
                FacetTogglePill(
                    label = "Clear",
                    selected = false,
                    accent = true,
                    onClick = { onChange(filter.clear()) }
                )
            }
        }
        if (filter.isActive) {
            Text(
                "$resultCount of $totalCount looks",
                color = scheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(start = 4.dp, bottom = 8.dp)
            )
        }
    }
}

@Composable
private fun FacetTogglePill(
    label: String,
    selected: Boolean,
    accent: Boolean = false,
    onClick: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val corner by animateDpAsState(if (selected) 10.dp else 17.dp, Springs.fast(), label = "facetCorner")
    val bg = when {
        selected -> scheme.primaryContainer
        accent -> scheme.tertiaryContainer
        else -> Color.Transparent
    }
    val fg = when {
        selected -> scheme.onPrimaryContainer
        accent -> scheme.onTertiaryContainer
        else -> scheme.onSurfaceVariant
    }
    val pillShape = RoundedCornerShape(corner)
    val interactions = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val tick = rememberTick()
    val interactiveMod = if (accent) {
        Modifier.clickable(
            interactionSource = interactions,
            indication = null,
            role = Role.Button,
            onClick = {
                tick()
                onClick()
            }
        )
    } else {
        Modifier.toggleable(
            value = selected,
            interactionSource = interactions,
            indication = null,
            role = Role.Checkbox,
            onValueChange = {
                tick()
                onClick()
            }
        )
    }
    Box(
        Modifier
            .heightIn(min = 48.dp)
            .then(interactiveMod),
        contentAlignment = Alignment.Center
    ) {
        Row(
            Modifier
                .heightIn(min = 34.dp)
                .expressivePress(interactions, pillShape, onPressDownTick = tick)
                .indication(interactions, androidx.compose.material3.ripple())
                .background(bg, pillShape)
                .then(
                    if (!selected && !accent) Modifier.border(1.dp, scheme.outlineVariant, pillShape)
                    else Modifier
                )
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            if (selected) {
                Icon(Symbols.Check, null, tint = fg, modifier = Modifier.size(15.dp))
            }
            Text(
                label,
                color = fg,
                maxLines = 1,
                style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
            )
        }
    }
}

/** One row of crisp matte look cards in Grid view, splitting cleanly around a vertical hinge when 4-up. */
@Composable
internal fun GalleryGridRow(
    rowLooks: List<Look>,
    columns: Int,
    state: GalleryState,
    phoneDark: Boolean,
    register: (String, LayoutCoordinates) -> Unit,
    registerBar: (String, LayoutCoordinates) -> Unit,
    onOpen: (Look) -> Unit,
    modifier: Modifier = Modifier,
    split: com.pixel.intelligentsearch.core.ui.VerticalPaneSplit? = null
) {
    @Composable
    fun androidx.compose.foundation.layout.RowScope.GridCell(idx: Int) {
        val look = rowLooks.getOrNull(idx)
        if (look != null) {
            GridLookCard(
                look = look,
                on = look.id == state.current.id,
                phoneDark = phoneDark,
                register = { register("grid:${look.id}", it) },
                registerBar = { registerBar("grid:${look.id}", it) },
                onOpen = { onOpen(look) },
                modifier = Modifier.weight(1f)
            )
        } else {
            Spacer(Modifier.weight(1f))
        }
    }

    if (columns == 4 && split != null) {
        com.pixel.intelligentsearch.core.ui.FoldableTwoPaneRow(
            split = split,
            modifier = modifier.padding(bottom = 10.dp),
            left = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    GridCell(0)
                    GridCell(1)
                }
            },
            right = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    GridCell(2)
                    GridCell(3)
                }
            }
        )
    } else {
        Row(
            modifier.fillMaxWidth().padding(bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            for (idx in 0 until columns) {
                GridCell(idx)
            }
        }
    }
}

@Composable
private fun GridLookCard(
    look: Look,
    on: Boolean,
    phoneDark: Boolean,
    register: (LayoutCoordinates) -> Unit,
    registerBar: (LayoutCoordinates) -> Unit,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val cardBg = if (scheme.dark) scheme.surfaceContainerHigh else scheme.surfaceContainerLowest
    val facetLabel = if (look.dyn) "Dynamic" else "Fixed"
    val designLabel = if (look.hero == Design.MATERIAL) "Material" else "System"
    Column(
        modifier
            .clip(RoundedCornerShape(24.dp))
            .background(cardBg)
            .grain(scheme.dark)
            .padding(6.dp)
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            LookWindowBox(
                look = look,
                phoneDark = phoneDark,
                w = maxWidth,
                h = maxWidth * 0.58f,
                shape = RoundedCornerShape(18.dp),
                register = register,
                registerBar = registerBar,
                badge = on,
                onClick = onOpen,
                label = look.name
            )
        }
        Column(
            Modifier
                .fillMaxWidth()
                .padding(start = 6.dp, end = 6.dp, top = 8.dp, bottom = 4.dp)
                .semantics(mergeDescendants = true) { }
        ) {
            Text(
                look.name,
                color = scheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            )
            Text(
                look.desc,
                color = scheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                modifier = Modifier.padding(top = 1.dp, bottom = 6.dp)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                GridBadge(facetLabel, scheme.secondaryContainer, scheme.onSecondaryContainer)
                GridBadge(designLabel, scheme.surfaceContainerHighest, scheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun GridBadge(text: String, bg: Color, fg: Color) {
    Text(
        text,
        color = fg,
        maxLines = 1,
        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .padding(horizontal = 7.dp, vertical = 2.dp)
    )
}

/** Empty state when search/filters return zero looks. */
@Composable
internal fun GalleryEmptyGrid(onClear: () -> Unit, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(if (scheme.dark) scheme.surfaceContainerHigh else scheme.surfaceContainerLowest)
            .grain(scheme.dark)
            .padding(horizontal = 24.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(Symbols.Search, null, tint = scheme.primary, modifier = Modifier.size(28.dp))
        Text(
            "No matching looks",
            color = scheme.onSurface,
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center
        )
        Text(
            "Try clearing a filter or searching by a different name or color.",
            color = scheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(4.dp))
        PreviewButton("Reset Filters", ButtonKind.Tonal, onClick = onClear)
    }
}
