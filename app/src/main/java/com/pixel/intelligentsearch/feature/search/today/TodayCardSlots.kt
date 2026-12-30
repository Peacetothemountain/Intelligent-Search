package com.pixel.intelligentsearch.feature.search.today

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.pixel.intelligentsearch.core.glance.GlanceItem
import com.pixel.intelligentsearch.core.glance.GlanceTimer
import com.pixel.intelligentsearch.core.haptics.PixelHapticEngine
import com.pixel.intelligentsearch.core.system.openPendingOrApp
import com.pixel.intelligentsearch.core.theme.onTonalCard
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import com.pixel.intelligentsearch.feature.search.LocalGlanceClock
import com.pixel.intelligentsearch.feature.search.rememberGlanceNow
import com.pixel.intelligentsearch.feature.search.today.cards.AppCardData
import com.pixel.intelligentsearch.feature.search.today.cards.AppCardState
import com.pixel.intelligentsearch.feature.search.today.cards.CardKind
import com.pixel.intelligentsearch.feature.search.today.cards.CardMode
import com.pixel.intelligentsearch.feature.search.today.cards.CardSpec
import com.pixel.intelligentsearch.feature.search.today.cards.DiscoverLayout
import com.pixel.intelligentsearch.feature.search.today.cards.ShapedContent
import com.pixel.intelligentsearch.feature.search.today.cards.grid.DiscoverEditState
import com.pixel.intelligentsearch.feature.search.today.cards.grid.EditIcons
import com.pixel.intelligentsearch.feature.search.today.cards.grid.partIcon
import com.pixel.intelligentsearch.feature.search.today.cards.shape.AppCardBox
import com.pixel.intelligentsearch.feature.search.today.cards.shape.CardOutlineShape
import com.pixel.intelligentsearch.feature.search.today.cards.shape.CoveredBox
import com.pixel.intelligentsearch.feature.search.today.cards.shape.CoveredCard
import com.pixel.intelligentsearch.feature.search.today.cards.shape.ShapedCard
import com.pixel.intelligentsearch.feature.search.today.cards.shape.SiteCardBox
import com.pixel.intelligentsearch.feature.search.today.cards.widget.LiveWidget
import com.pixel.intelligentsearch.feature.settings.Button
import com.pixel.intelligentsearch.feature.settings.OutlinedButton
import com.pixel.intelligentsearch.feature.settings.bouncyClickable
import kotlinx.coroutines.delay

/** Provides a single [rememberIdleTime] clock active only while at least one empty card is visibly rendered. */
@Composable
internal fun IdleClockScope(
    layout: DiscoverLayout,
    state: TodayPageState,
    editing: Boolean,
    active: Boolean,
    content: @Composable (LoopReader) -> Unit
) {
    val hasVisibleBrowsingEmptyCards by remember(layout, state, editing) {
        derivedStateOf {
            !editing && layout.cards.any { spec ->
                state.baseShown(spec) &&
                    spec.kind.builtIn &&
                    !state.hasContent(spec) &&
                    !isQuietEmptyCard(spec, false, state.pageStatus(spec.kind))
            }
        }
    }
    // Hold idle-light shaders at their current pleasing frame in Edit Mode (where all quiet cards expand at once)
    // so 120 Hz dragging, resizing, and sheets stay jank-free while browsing idle glow animation remains untouched.
    val idleTime = rememberIdleTime(moving = active && hasVisibleBrowsingEmptyCards)
    content(idleTime)
}

/** Material 3 Expressive empty-page recovery card shown when every Discover card is hidden. */
@Composable
internal fun EmptyDiscoverCard(
    onAddCards: () -> Unit,
    onChooseLayout: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(scheme.surfaceContainer.copy(alpha = CARD_ALPHA))
            .padding(horizontal = 20.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(scheme.primaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Icon(EditIcons.SpaceDashboard, contentDescription = null, tint = scheme.onPrimaryContainer, modifier = Modifier.size(24.dp))
        }
        Text(
            "Your Discover page is empty",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = scheme.onSurface
        )
        Text(
            "Add built-in cards, widgets, or websites — or pick a ready-made layout.",
            style = MaterialTheme.typography.bodySmall,
            color = scheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
        FlowRow(
            modifier = Modifier.padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically
        ) {
            Button(onClick = onAddCards) {
                Icon(EditIcons.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Add cards")
            }
            OutlinedButton(onClick = onChooseLayout) {
                Text("Choose layout")
            }
        }
    }
}

/**
 * Compact expandable `"Quiet right now · N cards"` pill replacing a vertical wall of blank idle cards during normal
 * browsing. Expanding shows each quiet card's icon, name, reason, and quick action/customize link.
 */
@Composable
internal fun QuietCardsHost(
    layout: DiscoverLayout,
    state: TodayPageState,
    editing: Boolean,
    onEditCard: (CardSpec) -> Unit
) {
    if (editing) return
    val quietCards by remember(layout, state) {
        derivedStateOf {
            layout.cards.filter { spec ->
                state.baseShown(spec) && isQuietEmptyCard(spec, state.hasContent(spec), state.pageStatus(spec.kind))
            }
        }
    }
    if (quietCards.isEmpty()) return
    var expanded by rememberSaveable { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme
    Column(
        Modifier
            .fillMaxWidth()
            .animateContentSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            Modifier
                .heightIn(min = 48.dp)
                .testTag(QUIET_CARDS_PILL_TAG)
                .clip(CircleShape)
                .bouncyClickable(shape = CircleShape) { expanded = !expanded },
            contentAlignment = Alignment.Center
        ) {
            Surface(
                shape = CircleShape,
                color = scheme.surfaceContainerHigh.copy(alpha = 0.92f),
                tonalElevation = 1.dp
            ) {
                Row(
                    Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        quietCardsPillText(quietCards.size),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium,
                        color = scheme.onSurfaceVariant
                    )
                    Icon(
                        if (expanded) Symbols.Filled.ExpandLess else Symbols.Filled.ExpandMore,
                        contentDescription = if (expanded) "Collapse quiet cards" else "Expand quiet cards",
                        tint = scheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
        AnimatedVisibility(visible = expanded) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(CardShape)
                    .background(scheme.surfaceContainer.copy(alpha = CARD_ALPHA))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                for (spec in quietCards) {
                    val status = state.partStatus(spec.kind)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(scheme.surfaceContainerHigh.copy(alpha = 0.7f))
                            .bouncyClickable(shape = RoundedCornerShape(16.dp)) {
                                status.fix?.invoke() ?: onEditCard(spec)
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(scheme.surfaceContainerHighest),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(partIcon(spec.kind), contentDescription = null, tint = scheme.primary, modifier = Modifier.size(18.dp))
                        }
                        Column(Modifier.weight(1f)) {
                            Text(
                                spec.kind.label,
                                style = MaterialTheme.typography.labelLarge,
                                color = scheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                status.note,
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        val action = status.button
                        if (action != null && status.fix != null) {
                            Text(
                                action,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = scheme.primary
                            )
                        } else {
                            Icon(
                                EditIcons.Edit,
                                contentDescription = "Arrange ${spec.kind.label}",
                                tint = scheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * [content] in the accent color and at the page's largest size when [accented]: the cards take both from the theme, so
 * they need no other design.
 */
@Composable
private fun AccentCard(accented: Boolean, content: @Composable () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val colors = remember(scheme, accented) {
        if (accented) scheme.onTonalCard().copy(surfaceContainer = scheme.primaryContainer) else scheme
    }
    val type = MaterialTheme.typography
    val large = accented && LocalConfiguration.current.fontScale <= 1.3f
    val typography = remember(type, large) {
        if (large) type.copy(headlineMedium = type.displaySmall, titleLarge = type.headlineMedium, bodyLarge = type.titleLarge) else type
    }
    MaterialTheme(colorScheme = colors, typography = typography, content = content)
}

/**
 * Renders one individual card slot, reading ONLY the reactive slice of [state] needed by [spec] so updates in other
 * cards (e.g. a notification or media progress tick) never recompose unrelated cards.
 */
@Composable
internal fun TodayCardSlot(
    spec: CardSpec,
    state: TodayPageState,
    editState: DiscoverEditState,
    idleTime: LoopReader,
    onSearch: (String) -> Unit,
    onReveal: (CardSpec) -> Unit,
    onRemove: (CardSpec) -> Unit,
    onSetupWidget: (Int) -> Unit,
    onRetryWeather: () -> Unit,
    onAskLocation: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isRevealed by remember(spec.id, state) { derivedStateOf { spec.id in state.effectiveRevealed } }
    val covered = spec.private && !isRevealed
    val editTitle = if (editState.editing) editState.editTitle(spec) else null
    when (spec.mode) {
        CardMode.NATURAL -> {
            // Tactile dials own their own unified TalkBack semantics (with spoken state + Edit Discover) when loaded;
            // fall back to namedCard when private-covered or idle/retrying so TalkBack always has exactly 1 node.
            val needsSlotName = when (spec.kind) {
                CardKind.WEATHER_DIAL -> covered || state.weather == null
                CardKind.DAY_ARC_DIAL -> covered || !state.hasContent(spec)
                CardKind.FOCUS_DIAL -> covered
                else -> spec.private
            }
            val own = if (needsSlotName) modifier.namedCard(spec, state, editState, covered) else modifier
            CoveredCard(
                covered = covered,
                shape = CardShape,
                modifier = if (covered) own.bouncyClickable(shape = CardShape) { onReveal(spec) } else own,
                editTitle = editTitle
            ) {
                AccentCard(accented = editState.accent == spec.kind) {
                    NaturalCardBody(
                        spec = spec,
                        state = state,
                        idleTime = idleTime,
                        onSearch = onSearch,
                        onRetryWeather = onRetryWeather,
                        onAskLocation = onAskLocation,
                        editing = editState.editing || covered,
                        covered = covered,
                        onEditDiscover = { editState.enter(spec.id) }
                    )
                }
            }
        }
        CardMode.SHAPED -> {
            TodayShapedSlot(
                spec = spec,
                state = state,
                editState = editState,
                idleTime = idleTime,
                onSearch = onSearch,
                onReveal = onReveal,
                onRemove = onRemove,
                onSetupWidget = onSetupWidget,
                forceCompact = false,
                modifier = modifier
            )
        }
        CardMode.BOX -> if (spec.kind == CardKind.APP) {
            LiveWidget(
                widgetId = spec.widgetId,
                modifier = (if (spec.private) modifier.namedCard(spec, state, editState, covered) else modifier).let { own ->
                    if (covered) own.bouncyClickable { onReveal(spec) } else own
                },
                private = spec.private,
                revealed = isRevealed,
                active = state.active,
                editTitle = editTitle,
                hiddenApps = state.hiddenApps,
                onGone = { _ ->
                    val gone = state.appsState.value[spec.widgetId]?.copy(state = AppCardState.REMOVED)
                        ?: AppCardData(spec.widgetId, "", "App", "", 0xFF8A8A8A.toInt(), AppCardState.REMOVED, null, 0L)
                    val content = ShapedContent.App(gone, null)
                    AppCardBox(
                        gone,
                        null,
                        modifier = modifier.cardTapAction(spec, content, state, editState, covered, onSearch, onReveal, onRemove, onSetupWidget, name = true),
                        private = spec.private,
                        revealed = isRevealed,
                        editTitle = editTitle
                    )
                }
            )
        } else {
            val context = LocalContext.current
            when (val content = state.shapedContent(context, spec)) {
                is ShapedContent.App -> AppCardBox(
                    content.data,
                    content.icon,
                    modifier = modifier.cardTapAction(spec, content, state, editState, covered, onSearch, onReveal, onRemove, onSetupWidget),
                    private = spec.private,
                    revealed = isRevealed,
                    editTitle = editTitle
                )
                is ShapedContent.Site -> SiteCardBox(
                    content.data,
                    modifier = modifier.cardTapAction(spec, content, state, editState, covered, onSearch, onReveal, onRemove, onSetupWidget),
                    private = spec.private,
                    revealed = isRevealed,
                    editTitle = editTitle
                )
                else -> Box(modifier, propagateMinConstraints = true) {
                    NaturalCardBody(spec, state, idleTime, onSearch, onRetryWeather, onAskLocation, editing = editState.editing || covered)
                }
            }
        }
    }
}

/** Isolated shaped card slot used both for [CardMode.SHAPED] and narrowed [CardMode.NATURAL] compact transitions. */
@Composable
internal fun TodayShapedSlot(
    spec: CardSpec,
    state: TodayPageState,
    editState: DiscoverEditState,
    idleTime: LoopReader,
    onSearch: (String) -> Unit,
    onReveal: (CardSpec) -> Unit,
    onRemove: (CardSpec) -> Unit,
    onSetupWidget: (Int) -> Unit,
    forceCompact: Boolean,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val clock = LocalGlanceClock.current
    val isRevealed by remember(spec.id, state) { derivedStateOf { spec.id in state.effectiveRevealed } }
    val covered = spec.private && !isRevealed
    val editTitle = if (editState.editing) editState.editTitle(spec) else null
    if (spec.kind == CardKind.WEATHER_DIAL && state.weather != null) {
        val outlineShape = remember(spec.shape) { CardOutlineShape(spec.shape) }
        val dialMod = if (covered) modifier.namedCard(spec, state, editState, covered) else modifier
        CoveredBox(
            covered = covered,
            shape = outlineShape,
            modifier = if (covered) dialMod.bouncyClickable { onReveal(spec) } else dialMod,
            editTitle = editTitle
        ) {
            WeatherDialShapedContent(
                report = state.weather!!,
                outlineShape = outlineShape,
                editing = editState.editing || covered,
                onOpenWeather = { openWeather(context) },
                onEditDiscover = { editState.enter(spec.id) },
                modifier = Modifier.fillMaxSize()
            )
        }
        return
    }
    if (spec.kind == CardKind.DAY_ARC_DIAL && state.hasContent(spec)) {
        val outlineShape = remember(spec.shape) { CardOutlineShape(spec.shape) }
        val dialMod = if (covered) modifier.namedCard(spec, state, editState, covered) else modifier
        CoveredBox(
            covered = covered,
            shape = outlineShape,
            modifier = if (covered) dialMod.bouncyClickable { onReveal(spec) } else dialMod,
            editTitle = editTitle
        ) {
            DayArcDialShapedContent(
                events = state.dayArcEvents,
                weather = state.weather,
                sunsetMs = state.sunset,
                nowMs = state.readNow(),
                outlineShape = outlineShape,
                editing = editState.editing || covered,
                onEditDiscover = { editState.enter(spec.id) },
                modifier = Modifier.fillMaxSize()
            )
        }
        return
    }
    if (spec.kind == CardKind.FOCUS_DIAL) {
        val outlineShape = remember(spec.shape) { CardOutlineShape(spec.shape) }
        val dialMod = if (covered) modifier.namedCard(spec, state, editState, covered) else modifier
        CoveredBox(
            covered = covered,
            shape = outlineShape,
            modifier = if (covered) dialMod.bouncyClickable { onReveal(spec) } else dialMod,
            editTitle = editTitle
        ) {
            FocusDialShapedContent(
                outlineShape = outlineShape,
                editing = editState.editing || covered,
                onEditDiscover = { editState.enter(spec.id) },
                modifier = Modifier.fillMaxSize()
            )
        }
        return
    }
    if (spec.kind == CardKind.NOW_PLAYING && state.media != null && !covered && !editState.editing) {
        val media = state.media!!
        val view = androidx.compose.ui.platform.LocalView.current
        val overlayLock = LocalOverlayGestureLock.current
        val mediaLifecycle = LocalLifecycleOwner.current
        var scrubbing by remember(media.title, media.artist) { mutableStateOf(false) }
        var scrubFraction by remember(media.title, media.artist) { mutableFloatStateOf(0f) }
        var lastScrubDetent by remember(media.title, media.artist) { mutableIntStateOf(-1) }
        var pendingSeekFraction by remember(media.title, media.artist) { mutableFloatStateOf(0f) }
        var pendingSeekUntilElapsed by remember(media.title, media.artist) { mutableLongStateOf(0L) }
        var playbackTick by remember(media.title, media.artist) { mutableIntStateOf(0) }

        LaunchedEffect(mediaLifecycle, media.isPlaying, media.progress, scrubbing, state.active) {
            if (!media.isPlaying || media.progress == null || scrubbing || !state.active) return@LaunchedEffect
            mediaLifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) {
                    delay(1_000L)
                    playbackTick++
                }
            }
        }
        LaunchedEffect(pendingSeekUntilElapsed) {
            if (pendingSeekUntilElapsed <= 0L) return@LaunchedEffect
            val waitMs = (pendingSeekUntilElapsed - clock.elapsed()).coerceAtLeast(0L)
            if (waitMs > 0L) delay(waitMs)
            pendingSeekUntilElapsed = 0L
        }

        @Suppress("UNUSED_EXPRESSION")
        playbackTick
        val nowElapsed = clock.elapsed()
        val optimisticOverride = when {
            scrubbing -> scrubFraction
            nowElapsed < pendingSeekUntilElapsed -> pendingSeekFraction
            else -> null
        }
        val mediaContent = shapedMedia(
            media = media,
            elapsedMs = nowElapsed,
            scrubFractionOverride = optimisticOverride,
            scrubbing = scrubbing
        )

        fun livePositionNowMs(): Long {
            val prog = media.progress ?: return 0L
            val t = clock.elapsed()
            if (t < pendingSeekUntilElapsed) {
                return (pendingSeekFraction * prog.durationMs).toLong().coerceIn(0L, prog.durationMs)
            }
            return com.pixel.intelligentsearch.core.system.MediaSessionAccess.livePositionMs(prog, t)
        }

        val canScrub = media.progress?.canSeek == true && mediaContent.durationMs > 0L && mediaContent.progress != null
        val rimMod = if (canScrub) {
            val baseLabel = cardLabel(spec.copy(private = false), state.appsState.value, state.sitesState.value)
            modifier
                .materialDialRotaryGesture(
                    enabled = true,
                    overlayLock = overlayLock,
                    canDrag = true,
                    requireOuterRingForDrag = true,
                    onTurnStart = {
                        val dur = media.progress.durationMs.coerceAtLeast(1L)
                        scrubbing = true
                        scrubFraction = (livePositionNowMs().toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                        lastScrubDetent = (scrubFraction * 20f).toInt()
                    },
                    onTurnDelta = { deltaRad ->
                        if (!scrubbing) return@materialDialRotaryGesture
                        scrubFraction = (scrubFraction + deltaRad / DIAL_TAU).coerceIn(0f, 1f)
                        val det = (scrubFraction * 20f).toInt()
                        if (det != lastScrubDetent) {
                            lastScrubDetent = det
                            com.pixel.intelligentsearch.core.haptics.PixelHapticEngine.get(context).performFanPass(view)
                        }
                    },
                    onTurnEnd = {
                        if (!scrubbing) return@materialDialRotaryGesture
                        val dur = media.progress.durationMs.coerceAtLeast(0L)
                        val targetFrac = scrubFraction.coerceIn(0f, 1f)
                        val targetMs = (targetFrac * dur).toLong().coerceIn(0L, dur)
                        scrubbing = false
                        pendingSeekFraction = targetFrac
                        pendingSeekUntilElapsed = clock.elapsed() + 650L
                        media.controls.seekTo(targetMs)
                    },
                    onCenterTap = {
                        if (media.isPlaying) media.controls.pause() else media.controls.play()
                        com.pixel.intelligentsearch.core.haptics.PixelHapticEngine.get(context).performFanLand(view)
                    },
                    onOuterTap = {
                        media.controls.open(context)
                    }
                )
                .semantics {
                    contentDescription = listOfNotNull(baseLabel, shapedSpoken(mediaContent)).joinToString(", ")
                    customActions = listOf(
                        CustomAccessibilityAction(if (media.isPlaying) "Pause" else "Play") {
                            if (media.isPlaying) media.controls.pause() else media.controls.play()
                            true
                        },
                        CustomAccessibilityAction("Seek forward 15 seconds") {
                            val dur = media.progress.durationMs.coerceAtLeast(1L)
                            val nextMs = (livePositionNowMs() + 15_000L).coerceAtMost(dur)
                            pendingSeekFraction = (nextMs.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                            pendingSeekUntilElapsed = clock.elapsed() + 650L
                            media.controls.seekTo(nextMs)
                            true
                        },
                        CustomAccessibilityAction("Seek back 15 seconds") {
                            val dur = media.progress.durationMs.coerceAtLeast(1L)
                            val nextMs = (livePositionNowMs() - 15_000L).coerceAtLeast(0L)
                            pendingSeekFraction = (nextMs.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                            pendingSeekUntilElapsed = clock.elapsed() + 650L
                            media.controls.seekTo(nextMs)
                            true
                        },
                        CustomAccessibilityAction("Open player") {
                            media.controls.open(context)
                            true
                        },
                        CustomAccessibilityAction("Edit Discover") {
                            editState.enter(spec.id)
                            true
                        }
                    )
                }
        } else {
            modifier.cardTapAction(spec, mediaContent, state, editState, covered, onSearch, onReveal, onRemove, onSetupWidget)
        }
        ShapedCard(
            content = mediaContent,
            shape = spec.shape,
            private = spec.private,
            revealed = isRevealed,
            editTitle = editTitle,
            modifier = rimMod
        )
        return
    }
    if (spec.kind == CardKind.SEARCH && !spec.query.isNullOrBlank()) {
        val query = spec.query
        val searchFiles by com.pixel.intelligentsearch.core.data.settings.rememberSetting(
            com.pixel.intelligentsearch.core.data.SettingsManager.SEARCH_FILES
        )
        val found by produceState<SavedSearchFiles?>(null, query, state.sources, state.active, searchFiles, state.refreshToken) {
            if (!state.active) return@produceState
            if (!searchFiles) {
                value = SavedSearchFiles(emptyList(), filesOff = true)
                return@produceState
            }
            state.sources.savedSearch(query).collect { if (it != null) value = it }
        }
        val savedContent = ShapedContent.SavedSearch(
            query = query,
            newCount = found?.new?.size ?: 0,
            totalCount = found?.totalCount ?: 0,
            latestFile = found?.files?.firstOrNull()?.name,
            filesOff = found?.filesOff ?: false
        )
        ShapedCard(
            content = savedContent,
            shape = spec.shape,
            private = spec.private,
            revealed = isRevealed,
            editTitle = editTitle,
            modifier = modifier.cardTapAction(spec, savedContent, state, editState, covered, onSearch, onReveal, onRemove, onSetupWidget)
        )
        return
    }
    // A running timer shows its seconds, so it reads a one-second clock of its own, as the full tile does.
    val timer = if (spec.kind == CardKind.TILES) state.timer?.takeIf { it.kind != GlanceTimer.Kind.TimesUp } else null
    val content = if (timer != null) {
        shapedTimer(timer, rememberGlanceNow(1_000L, enabled = state.active && !covered))
    } else {
        state.shapedContent(context, spec, forceCompact = forceCompact, elapsedMs = clock.elapsed())
    }
    if (content != null) {
        ShapedCard(
            content = content,
            shape = spec.shape,
            private = spec.private,
            revealed = isRevealed,
            editTitle = editTitle,
            modifier = modifier.cardTapAction(spec, content, state, editState, covered, onSearch, onReveal, onRemove, onSetupWidget)
        )
    } else if (spec.kind.builtIn) {
        val status = state.pageStatus(spec.kind)
        val fix = status.fix?.takeIf { status.button != null }
        val said = modifier
            .namedCard(spec, state, editState, covered)
            .let { if (covered) it else it.semantics { stateDescription = status.note } }
        val outlineShape = remember(spec.shape) { CardOutlineShape(spec.shape) }
        CoveredBox(
            covered = covered,
            shape = outlineShape,
            modifier = when {
                covered -> said.bouncyClickable { onReveal(spec) }
                fix != null -> said.bouncyClickable(onClickLabel = status.button) { fix() }
                else -> said
            },
            editTitle = editTitle
        ) {
            IdleShapedCard(
                shape = spec.shape,
                kind = spec.kind,
                time = idleTime,
                action = if (fix != null) status.button else null,
                modifier = Modifier.fillMaxSize(),
                editTitle = editTitle
            )
        }
    }
}

/** Natural built-in card body, reading ONLY the slice of [state] relevant to [spec.kind]. */
@Composable
internal fun NaturalCardBody(
    spec: CardSpec,
    state: TodayPageState,
    idleTime: LoopReader,
    onSearch: (String) -> Unit,
    onRetryWeather: () -> Unit,
    onAskLocation: () -> Unit,
    editing: Boolean = false,
    covered: Boolean = false,
    onEditDiscover: (() -> Unit)? = null
) {
    val kind = spec.kind
    val narrow = spec.frame.width < 0.6f
    if ((kind == CardKind.WEATHER || kind == CardKind.WEATHER_DIAL) && state.weatherFailed && state.weather == null) {
        WeatherRetryCard(onRetry = onRetryWeather)
        return
    }
    if (kind.builtIn && !state.hasContent(spec)) {
        IdleCard(kind, state.pageStatus(kind), idleTime)
        return
    }
    when (kind) {
        CardKind.UP_NEXT -> {
            val nextEvent = state.upNext ?: return
            val trip by produceState<TodayTrip?>(
                null,
                nextEvent.eventId, nextEvent.beginMillis, nextEvent.location,
                state.leaveByOn, state.leaveByBlocked, state.active, state.locationOk, state.homePlace, state.web, state.webSuggestions, state.engine
            ) {
                if (!state.active) return@produceState
                value = if (state.leaveByOn && !state.leaveByBlocked) state.sources.trip(nextEvent) else null
            }
            val askLocation = if (state.leaveByOn && !state.locationOk && !state.leaveByBlocked) onAskLocation else null
            UpNextCard(nextEvent, state.readNow, trip, askLocation)
        }
        CardKind.REST_OF_DAY -> RestOfDay(state.laterToday, state.readNow, state.sunset)
        CardKind.DAY_ARC_DIAL -> DayArcDialCard(
            events = state.dayArcEvents,
            weather = state.weather,
            sunsetMs = state.sunset,
            nowMs = state.readNow(),
            editing = editing,
            onEditDiscover = onEditDiscover
        )
        CardKind.WEATHER -> state.weather?.let { WeatherAhead(it) }
        CardKind.WEATHER_DIAL -> {
            val context = LocalContext.current
            state.weather?.let {
                WeatherDialCard(
                    report = it,
                    editing = editing,
                    onOpenWeather = { openWeather(context) },
                    onEditDiscover = onEditDiscover
                )
            }
        }
        CardKind.FOCUS_DIAL -> FocusDialCard(
            editing = editing,
            onEditDiscover = onEditDiscover
        )
        CardKind.TILES -> TimerAlarmTiles(state.timer, state.alarm?.let { GlanceItem.Alarm(it) }, state.delivery, state.readNow)
        CardKind.NOW_PLAYING -> state.media?.let { NowPlaying(it, isPaused = !state.active || covered) }
        CardKind.CATCH_UP -> LiveCatchUpCard(state.catchUp, state.readNow)
        CardKind.CONTROLS -> QuickControls(state.sources.controls, active = state.active)
        CardKind.PHONE -> PhoneToday(
            sources = state.sources,
            active = state.active,
            refreshToken = state.refreshToken,
            preloadedBattery = state.batteryState.value,
            usePreloadedBattery = true,
            narrow = narrow
        )
        CardKind.LEFT_OFF -> LeftOff(remember(state.recentSearches) { state.recentSearches.take(6) }, onSearch)
        CardKind.WORD -> WordOfTheDay(state.word, onSearch, onNextWord = { state.wordOffset++ })
        CardKind.YEAR -> state.countdown?.let { CountdownCard(it, narrow) }
        CardKind.TOMORROW -> Tomorrow(state.today.plusDays(1), state.alarmTomorrow?.triggerAt, state.tomorrowWeather, state.tomorrowEvent, narrow)
        CardKind.SEARCH -> spec.query?.let {
            SavedSearchCard(it, state.sources, state.active, state.readNow, onSearch, refreshToken = state.refreshToken)
        }
        CardKind.APP, CardKind.SITE -> Unit
    }
}

internal fun Modifier.namedCard(
    spec: CardSpec,
    state: TodayPageState,
    editState: DiscoverEditState,
    covered: Boolean,
    content: ShapedContent? = null,
    is24Hour: Boolean = false
): Modifier = semantics {
    val name = cardLabel(if (covered) spec else spec.copy(private = false), state.appsState.value, state.sitesState.value)
    contentDescription = if (covered || content == null) name else listOfNotNull(
        name,
        shapedSpoken(content, nowMs = state.readNow(), is24Hour = is24Hour)
    ).joinToString(", ")
    customActions = listOf(
        CustomAccessibilityAction("Edit Discover") {
            editState.enter(spec.id)
            true
        }
    )
}

@Composable
internal fun Modifier.cardTapAction(
    spec: CardSpec,
    content: ShapedContent,
    state: TodayPageState,
    editState: DiscoverEditState,
    covered: Boolean,
    onSearch: (String) -> Unit,
    onReveal: (CardSpec) -> Unit,
    onRemove: (CardSpec) -> Unit,
    onSetupWidget: (Int) -> Unit,
    name: Boolean = true
): Modifier {
    val context = LocalContext.current
    val is24Hour = rememberIs24HourFormat()
    val said = if (name) namedCard(spec, state, editState, covered, content, is24Hour) else this
    val appState = (content as? ShapedContent.App)?.data?.state
    if (!covered && !opensSomething(content) && appState != AppCardState.REMOVED && appState != AppCardState.SETUP) return said
    val tapLabel = if (!covered && appState == AppCardState.REMOVED) "Remove card" else null
    return said.bouncyClickable(onClickLabel = tapLabel) {
        when {
            covered -> onReveal(spec)
            content is ShapedContent.App && content.data.state == AppCardState.REMOVED -> onRemove(spec)
            content is ShapedContent.App && content.data.state == AppCardState.SETUP -> onSetupWidget(content.data.widgetId)
            else -> openShapedCard(
                context = context,
                content = content,
                media = state.media,
                timer = state.timer,
                alarm = state.alarm,
                upNext = state.upNext,
                onCatchUp = { state.catchUp.firstOrNull()?.let { openPendingOrApp(context, it.contentIntent, it.packageName, userHandle = it.userHandle) } },
                onSearch = onSearch
            )
        }
    }
}
