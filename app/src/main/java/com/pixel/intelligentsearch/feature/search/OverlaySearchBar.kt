package com.pixel.intelligentsearch.feature.search

import com.pixel.intelligentsearch.feature.settings.IconButton
import com.pixel.intelligentsearch.core.ui.uniqueItems
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.core.content.edit
import com.pixel.intelligentsearch.core.ui.ClickDebouncer
import com.pixel.intelligentsearch.core.data.settings.get
import com.pixel.intelligentsearch.core.data.settings.put
import com.pixel.intelligentsearch.core.data.settings.rememberSetting
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onGloballyPositioned
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.util.findActivity
import com.pixel.intelligentsearch.feature.settings.TutorialManager
import com.pixel.intelligentsearch.feature.settings.tutorialTarget
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.ui.text.withStyle
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import com.pixel.intelligentsearch.core.ui.icons.Icons
import com.pixel.intelligentsearch.core.ui.icons.filled.*
import com.pixel.intelligentsearch.core.ui.icons.automirrored.filled.*
import com.pixel.intelligentsearch.core.ui.icons.rounded.*
import com.pixel.intelligentsearch.core.ui.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pixel.intelligentsearch.R
import com.pixel.intelligentsearch.core.data.*
import com.pixel.intelligentsearch.core.theme.GoogleSansFlex
import com.pixel.intelligentsearch.core.ui.expressive.ExpressiveMotionTokens
import com.pixel.intelligentsearch.core.ui.geminiPlateIdleFlow
import com.pixel.intelligentsearch.core.ui.materialYouGeminiPlate
import com.pixel.intelligentsearch.core.ui.plateFlowsWhileIdle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The Best Match completion drawn behind the search field: the [typed] text, invisible, then the rest of
 * [bestMatchName]. The hidden part is the typed text itself rather than the name's start, which can differ in case
 * ("gm" for "Gmail") and so in width, pushing the visible rest out of line with the letters typed. Null when the name
 * doesn't go on from the typed text. [markerLength] is 1 in a search limited to one kind of result ("@jo"), whose
 * first character is not part of the name looked for.
 */
internal fun ghostText(typed: String, bestMatchName: String?, markerLength: Int = 0): androidx.compose.ui.text.AnnotatedString? {
    // What the name has to go on from: the typed text after the marker of a search limited to one kind of result
    // ("@jo" is "jo"), which is all of it in an ordinary search.
    val words = typed.substring(markerLength.coerceIn(0, typed.length))
    // With only the marker typed there is nothing for a name to go on from.
    if (markerLength > 0 && words.isEmpty()) return null
    if (bestMatchName == null || bestMatchName.length <= words.length || !bestMatchName.startsWith(words, ignoreCase = true)) {
        return null
    }
    return androidx.compose.ui.text.buildAnnotatedString {
        withStyle(androidx.compose.ui.text.SpanStyle(color = Color.Transparent)) { append(typed) }
        withStyle(androidx.compose.ui.text.SpanStyle(color = Color.Unspecified)) { append(bestMatchName.substring(words.length)) }
    }
}

/** The search pill's alpha for the Search Pill Opacity setting: [opacity] percent, so a higher setting is never more see-through. */
internal fun pillAlpha(opacity: Int): Float = (opacity / 100f).coerceIn(0f, 1f)

/**
 * The least room the words being typed keep. Where the bar's buttons would leave the field less (a 360 or 412 dp
 * phone, the largest display size, a narrow pane beside results), its Discover button and mic stand aside for them.
 */
private const val MIN_FIELD_DP = 120

/**
 * The room the field gets in a bar [barDp] wide with all its buttons out: the bar's margins and padding (68 dp), the
 * Discover button and its gap ([discover], 50 dp), the lens and its gap (44 dp), the clear button while there is a
 * query (48 dp), the mic and its gap ([mic], 54 dp) and the settings button (48 dp).
 */
internal fun fieldRoomDp(barDp: Float, discover: Boolean, mic: Boolean): Float =
    barDp - 68f - (if (discover) 50f else 0f) - 44f - 48f - (if (mic) 54f else 0f) - 48f

/** The overlay's search bar: the text field, its ghost text, the pills around it and the engine chip. */
@Composable
internal fun OverlaySearchBar(s: OverlayScope, isPaused: Boolean = LocalOverlayPaused.current) {
    val onOpenSettings = s.onOpenSettings
    val viewModel = s.viewModel
    val barSlice = s.searchBarSlice
    val settingsState = s.settingsState
    val prefs = s.prefs
    val showTutorial = s.showTutorial
    val searchProviderName = s.searchProviderName
    val focusRequester = s.focusRequester
    val voice = s.voice
    val calculatorKeyboard by viewModel.calculatorKeyboard.collectAsStateWithLifecycle()
    val bestMatchText = s.bestMatchText
    var hasStartedTyping by s.ui::hasStartedTyping
    var textFieldValue by s.ui::textFieldValue
    var showDebugPill by s.ui::showDebugPill
    var isKeyboardDismissedByUser by s.ui::isKeyboardDismissedByUser
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    val usedKeyPresses = remember { mutableSetOf<androidx.compose.ui.input.key.Key>() }

    // The bar's own width: the whole panel on a phone, the start pane beside the results on a large screen.
    var barWidthPx by remember { mutableIntStateOf(0) }
    Column(modifier = Modifier.fillMaxWidth().onSizeChanged { barWidthPx = it.width }, horizontalAlignment = Alignment.CenterHorizontally) {
        AnimatedVisibility(
            visible = showDebugPill,
            enter = fadeIn(animationSpec = ExpressiveMotionTokens.morphSpring()) + expandVertically(animationSpec = ExpressiveMotionTokens.morphSpring()),
            exit = fadeOut(animationSpec = ExpressiveMotionTokens.morphSpring()) + shrinkVertically(animationSpec = ExpressiveMotionTokens.morphSpring())
        ) {
            Surface(
                shape = RoundedCornerShape(percent = 50),
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.padding(bottom = 0.dp)
            ) {
                Text(
                    text = "Debug Enabled",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                )
            }
        }
        val debugUnlocked by rememberSetting(SettingsManager.DEBUG_UNLOCKED)
        val perfStatsOn by rememberSetting(SettingsManager.DEBUG_SHOW_PERF_STATS)
        val showPerfStats = debugUnlocked && perfStatsOn
        AnimatedVisibility(
            visible = showPerfStats,
            enter = fadeIn(animationSpec = ExpressiveMotionTokens.morphSpring()) + expandVertically(animationSpec = ExpressiveMotionTokens.morphSpring()),
            exit = fadeOut(animationSpec = ExpressiveMotionTokens.morphSpring()) + shrinkVertically(animationSpec = ExpressiveMotionTokens.morphSpring())
        ) {
            val perfState = s.uiState
            val totalResults = perfState.filteredApps.size + perfState.contacts.size + perfState.files.size + perfState.webSuggestions.size
            Surface(
                shape = RoundedCornerShape(percent = 50),
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier.padding(bottom = 0.dp)
            ) {
                Text(
                    text = "Latency: ${perfState.lastQueryLatency}ms | Results: $totalResults",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                )
            }
        }

        val searchBarCornerRadiusState = androidx.compose.animation.core.animateDpAsState(
            targetValue = if (textFieldValue.text.isNotEmpty()) 20.dp else 100.dp,
            animationSpec = com.pixel.intelligentsearch.core.ui.expressive.ExpressiveMotionTokens.morphSpring(),
            label = "search_pill_shape_morph"
        )
        val searchBarShapeCache = remember { SearchBarShapeCache() }
        val iconPalette = rememberSearchIconPalette()
        val showMic by rememberSetting(SettingsManager.OVERLAY_SHOW_MIC)
        val todayButton by rememberSetting(SettingsManager.TODAY_BUTTON)
        // Where the bar's buttons would leave the field room for a few letters only (most phones up to 412 dp, the
        // largest display size, a narrow pane), while words are typed the Discover button and the mic stand aside
        // for them. Worked out from the bar's own width (until it is measured, the window less the panel's margins).
        val windowWidthPx = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width
        val narrowBar = with(androidx.compose.ui.platform.LocalDensity.current) {
            val barDp = (if (barWidthPx > 0) barWidthPx else windowWidthPx - 8.dp.roundToPx()).toDp().value
            fieldRoomDp(barDp, discover = todayButton, mic = showMic) < MIN_FIELD_DP
        }
        val typingOnNarrowBar = narrowBar && barSlice.query.isNotEmpty()
        val fullChristmasBar = com.pixel.intelligentsearch.core.theme.LocalThemeMode.current.isFullChristmas
        val barRowContent: @Composable () -> Unit = {
        Row(
            modifier = Modifier
                .tutorialTarget(1, prefs)
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp)
                .graphicsLayer {
                    shape = searchBarShapeCache.shapeFor(searchBarCornerRadiusState.value)
                    clip = true
                }
                // Gemini input plate design (Android 17 QPR3 Google app): deep Material You
                // interior, light tone pooling along the bottom edge, ambient rim glow, bottom bevel
                .materialYouGeminiPlate(
                    cornerRadius = { searchBarCornerRadiusState.value },
                    alpha = pillAlpha(settingsState.pillOpacity)
                )
                // While the bar sits idle, that bottom light flows gently.
                .geminiPlateIdleFlow(
                    idle = !isPaused && plateFlowsWhileIdle(textFieldValue.text, voice.active),
                    alpha = pillAlpha(settingsState.pillOpacity),
                    motion = com.pixel.intelligentsearch.core.ui.IdleFlowMotion.SearchBar
                )
                .searchBarListeningGlow(
                    active = voice.active,
                    level = { voice.level },
                    cornerRadiusState = searchBarCornerRadiusState
                )
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {
                    try {
                        if (voice.active) voice.stop()
                        isKeyboardDismissedByUser = false
                        focusRequester.requestFocus()
                        keyboardController?.show()
                        val act = context.findActivity()
                        if (act != null) {
                            androidx.core.view.WindowCompat.getInsetsController(act.window, act.window.decorView)
                                .show(androidx.core.view.WindowInsetsCompat.Type.ime())
                        }
                    } catch (_: Exception) {}
                }
                .padding(horizontal = 24.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (voice.active) {
                // Rambler's cancel: stop listening and drop what was heard; 48dp touch area around the 36dp circle.
                IconButton(
                    onClick = {
                        voice.stop()
                        viewModel.onQueryChanged("")
                        textFieldValue = androidx.compose.ui.text.input.TextFieldValue("")
                        // Voice is over, so the keyboard follows Show Keyboard When Search Opens.
                        isKeyboardDismissedByUser = !keyboardUpOnOpen(prefs)
                    },
                    modifier = Modifier.size(48.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = "Cancel voice search",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            } else {
                if (todayButton && !typingOnNarrowBar) {
                    // Today, to the left of the lens: 48dp touch area + 2dp gap keeps the 50dp budget in fieldRoomDp.
                    com.pixel.intelligentsearch.feature.search.today.TodayBarButton(
                        onClick = {
                            isKeyboardDismissedByUser = true
                            focusManager.clearFocus(force = true)
                            keyboardController?.hide()
                            s.ui.todayClosesAtOnce = false
                            s.ui.todayOpen = true
                        },
                        modifier = Modifier.onGloballyPositioned { s.ui.todayOrigin = it.boundsInRoot().center }
                    )
                    Spacer(modifier = Modifier.width(2.dp))
                }
                SearchOverlayLensIcon(
                    palette = iconPalette,
                    modifier = Modifier.size(28.dp)
                )
            }
            Spacer(modifier = Modifier.width(16.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.Center
            ) {
                // From the field's own text, so the hidden part lines up with exactly what the field draws.
                // In a search limited to one kind of result the name goes on from the words after its marker.
                val scopeMarker = barSlice.scopeMarker
                val markerLength = if (scopeMarker != null && textFieldValue.text.firstOrNull() == scopeMarker) 1 else 0
                val ghostTextAnnotated = remember(textFieldValue.text, bestMatchText, markerLength) {
                    ghostText(textFieldValue.text, bestMatchText, markerLength)
                }

                // What the user types, as it is typed (the field reports nothing it is given: a clear, a suggestion,
                // a voice result). The secret words *xy88x* unlock Debug, and leave the field empty.
                val typed: (String) -> Boolean = { newQuery ->
                    if (voice.active) voice.stop()
                    if (newQuery.isNotEmpty()) {
                        hasStartedTyping = true
                    }
                    if (newQuery == "*xy88x*") {
                        prefs.edit { put(SettingsManager.DEBUG_UNLOCKED, true) }
                        viewModel.onQueryChanged("")
                        showDebugPill = true
                        coroutineScope.launch {
                            delay(3000)
                            showDebugPill = false
                            onOpenSettings("debug")
                        }
                        false
                    } else {
                        viewModel.onQueryChanged(newQuery)
                        true
                    }
                }
                val latestTyped by rememberUpdatedState(typed)
                val typing = remember {
                    androidx.compose.foundation.text.input.InputTransformation {
                        if (latestTyped(asCharSequence().toString())) {
                            s.ui.fieldSeen = androidx.compose.ui.text.input.TextFieldValue(asCharSequence().toString(), selection)
                        } else {
                            replace(0, length, "")
                            s.ui.fieldSeen = androidx.compose.ui.text.input.TextFieldValue("")
                        }
                    }
                }
                // A change the field makes past the typing above (an undo, or a tap moving the cursor) counts as the
                // user's too.
                LaunchedEffect(s.ui) {
                    snapshotFlow { androidx.compose.ui.text.input.TextFieldValue(s.ui.fieldState.text.toString(), s.ui.fieldState.selection) }
                        .collect { now ->
                            val seen = s.ui.fieldSeen
                            if (now == seen) return@collect
                            s.ui.fieldSeen = now
                            if (now.text != seen.text) {
                                if (!latestTyped(now.text)) s.ui.textFieldValue = androidx.compose.ui.text.input.TextFieldValue("")
                            } else if (voice.active) {
                                voice.stop()
                            }
                        }
                }
                // The font size changed with search open (the overlay isn't rebuilt for it): the field kept laying
                // out the typed text at the old size and lost its cursor, so it is made anew, keeping its focus.
                val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
                val fieldFocus = remember { FieldFocus(fontScale) }
                if (fieldFocus.scale != fontScale) {
                    fieldFocus.scale = fontScale
                    fieldFocus.refocus = fieldFocus.focused
                }
                LaunchedEffect(fontScale) {
                    if (fieldFocus.refocus) {
                        fieldFocus.refocus = false
                        try { focusRequester.requestFocus() } catch (_: Exception) {}
                    }
                }
                key(fontScale) {
                androidx.compose.foundation.text.BasicTextField(
                    state = s.ui.fieldState,
                    inputTransformation = typing,
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                        // With Show Keyboard When Search Opens off, a tap on the field itself brings the keyboard
                        // up; from then on it may come back on its own, as after any open.
                        .onFocusChanged {
                            fieldFocus.focused = it.isFocused
                            if (it.isFocused && !voice.active) isKeyboardDismissedByUser = false
                        }
                        // A physical keyboard's arrows, Tab, Enter and Escape move through the results first.
                        .onPreviewKeyEvent { s.onResultsKey(it, context, rtl, usedKeyPresses) },
                    textStyle = androidx.compose.ui.text.TextStyle(color = MaterialTheme.colorScheme.onSurface, fontSize = 20.sp, fontFamily = GoogleSansFlex),
                    lineLimits = androidx.compose.foundation.text.input.TextFieldLineLimits.SingleLine,
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                        capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.None,
                        autoCorrectEnabled = false,
                        // The widget's Calculator shortcut asks for the number pad (digits, + - * / and brackets).
                        keyboardType = if (calculatorKeyboard) androidx.compose.ui.text.input.KeyboardType.Phone else androidx.compose.ui.text.input.KeyboardType.Text,
                        imeAction = androidx.compose.ui.text.input.ImeAction.Search
                    ),
                    onKeyboardAction = {
                        hasStartedTyping = false
                        keyboardController?.hide()
                        // The highlight, then the phrasing's action or the top result (OverlayEnterKey).
                        s.onEnter(context, highlighted = null)
                    },
                    decorator = { innerTextField ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (barSlice.query.isEmpty()) {
                                // One line: in a field too narrow for it (a small screen at the largest text) it wrapped out of the bar.
                                // Where the bar's buttons leave the field little room (412 dp phones with Discover on), it
                                // steps down to fit whole, and only past the smallest size ends with an ellipsis.
                                Text(
                                    if (voice.active) "Listening…" else if (calculatorKeyboard) "Calculate…" else "Search…",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 20.sp,
                                    fontFamily = GoogleSansFlex,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                    autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(
                                        minFontSize = 14.sp, maxFontSize = 20.sp, stepSize = 1.sp
                                    )
                                )
                            } else if (ghostTextAnnotated != null) {
                                // The suggested ending in full onSurfaceVariant, readable at 4.5:1, and set apart
                                // from the typed text's onSurface by its color, as the "Search…" hint is.
                                Text(
                                    text = ghostTextAnnotated,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 20.sp,
                                    fontFamily = GoogleSansFlex,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            innerTextField()
                        }
                    }
                )
                }

                AnimatedVisibility(
                    visible = hasStartedTyping,
                    enter = fadeIn(ExpressiveMotionTokens.gentleSpring()) + expandVertically(ExpressiveMotionTokens.gentleSpring()),
                    exit = fadeOut(ExpressiveMotionTokens.gentleSpring()) + shrinkVertically(ExpressiveMotionTokens.gentleSpring())
                ) {
                    Text(
                        text = searchProviderName,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Normal,
                        fontFamily = GoogleSansFlex,
                        maxLines = 1,
                        modifier = Modifier.padding(top = 1.dp)
                    )
                }
            }

            AnimatedVisibility(
                visible = barSlice.query.isNotEmpty() && !voice.active,
                enter = fadeIn() + scaleIn(),
                exit = fadeOut() + scaleOut()
            ) {
                IconButton(
                    onClick = {
                        viewModel.onQueryChanged("")
                        textFieldValue = androidx.compose.ui.text.input.TextFieldValue("")
                    },
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Clear",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }

            // Voice search: the keyboard drops while the search bar listens; while listening the mic becomes
            // Rambler's check button, which finishes and keeps the words. Gboard draws it in the secondary colour.
            // With Show Microphone in Search Bar off there is no mic, but listening started another way (the
            // assistant gesture) still gets its check button.
            if (voice.active) {
                IconButton(
                    onClick = { voice.finish() },
                    modifier = Modifier.size(48.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .background(MaterialTheme.colorScheme.secondary, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Default.Check,
                            contentDescription = "Done speaking",
                            tint = MaterialTheme.colorScheme.onSecondary,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            } else if (showMic && !typingOnNarrowBar) {
                // Gboard Rambler's sparkle mic, drawn in the same colours as the lens icon; no container.
                IconButton(
                    onClick = {
                        focusManager.clearFocus(force = true)
                        keyboardController?.hide()
                        isKeyboardDismissedByUser = true
                        voice.start()
                    },
                    modifier = Modifier
                        .size(48.dp)
                        .semantics { contentDescription = "Search by voice" }
                ) {
                    SearchOverlayMicIcon(palette = iconPalette.mic, modifier = Modifier.size(28.dp))
                }
            }

            // A clear gap between the voice button and settings.
            if (voice.active || (showMic && !typingOnNarrowBar)) Spacer(modifier = Modifier.width(6.dp))

            IconButton(
                onClick = { 
                    if (ClickDebouncer.canClick()) {
                        hasStartedTyping = false
                        focusManager.clearFocus(force = true)
                        keyboardController?.hide()
                        if (showTutorial && prefs[SettingsManager.TUTORIAL_STEP] == TutorialManager.SETTINGS_BUTTON_STEP) {
                            prefs.edit { put(SettingsManager.TUTORIAL_STEP, TutorialManager.FIRST_SETTINGS_STEP) }
                        }
                        onOpenSettings("main") 
                    }
                },
                modifier = Modifier
                    .size(48.dp)
                    .zIndex(if (showTutorial) 10000f else 0f)
                    .tutorialTarget(TutorialManager.SETTINGS_BUTTON_STEP, prefs)
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.ic_three_bars),
                    contentDescription = "Settings",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(24.dp)
                )
            }
        }

        AnimatedVisibility(
            visible = barSlice.bangSuggestions.isNotEmpty(),
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically()
        ) {
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                uniqueItems(barSlice.bangSuggestions, key = { bang -> "bang_${bang.prefix}" }, contentType = { "bang" }) { bang ->
                    AssistChip(
                        onClick = {
                            // Only the bang word the chips were found for becomes the chip's (whatever its trigger
                            // symbol); the rest of the query stays.
                            val newQ = replaceBangWord(barSlice.query, barSlice.bangWordStart, bang.prefix)
                            textFieldValue = androidx.compose.ui.text.input.TextFieldValue(
                                text = newQ,
                                selection = androidx.compose.ui.text.TextRange(newQ.length)
                            )
                            viewModel.onQueryChanged(newQ)
                        },
                        label = { Text("${bang.prefix} ${bang.name}", fontSize = 12.sp, fontFamily = GoogleSansFlex) },
                        colors = AssistChipDefaults.assistChipColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            labelColor = MaterialTheme.colorScheme.onPrimaryContainer
                        ),
                        border = null,
                        shape = RoundedCornerShape(16.dp)
                    )
                }
            }
        }
        }
        if (fullChristmasBar) {
            Box(modifier = Modifier.fillMaxWidth()) {
                barRowContent()
                com.pixel.intelligentsearch.core.ui.FestiveSearchBarDecoration(
                    isPaused = isPaused,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(horizontal = 10.dp)
                        .offset(y = 1.dp)
                )
            }
        } else {
            barRowContent()
        }
    }
}

/** Whether the search field has focus, and the font size it was laid out at: kept across its being made anew. */
private class FieldFocus(var scale: Float) {
    var focused = false
    var refocus = false
}

/** Caches the search bar's [RoundedCornerShape] while its animated corner radius is unchanged. */
private class SearchBarShapeCache {
    private var lastRadius = Dp.Unspecified
    private var shape: RoundedCornerShape? = null

    fun shapeFor(radius: Dp): RoundedCornerShape {
        val cached = shape
        if (cached != null && radius == lastRadius) return cached
        return RoundedCornerShape(radius).also {
            lastRadius = radius
            shape = it
        }
    }
}

/**
 * Isolates [listeningGlow]'s `Dp` corner-radius read into its own composed scope and only observes
 * [cornerRadiusState] while voice listening is active, so typing/clearing triggers 0 [OverlaySearchBar] recompositions.
 */
private fun Modifier.searchBarListeningGlow(
    active: Boolean,
    level: () -> Float,
    cornerRadiusState: State<Dp>
): Modifier = composed {
    var lastActiveRadius by remember { mutableStateOf(100.dp) }
    val radius = if (active) {
        cornerRadiusState.value.also { lastActiveRadius = it }
    } else {
        lastActiveRadius
    }
    this.listeningGlow(active = active, level = level, cornerRadius = radius)
}
