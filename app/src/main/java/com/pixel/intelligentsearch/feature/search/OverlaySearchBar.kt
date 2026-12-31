package com.pixel.intelligentsearch.feature.search

import com.pixel.intelligentsearch.feature.settings.IconButton
import com.pixel.intelligentsearch.core.ui.uniqueItems
import androidx.compose.ui.semantics.clearAndSetSemantics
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
import com.pixel.intelligentsearch.core.haptics.rememberTactileSonicEngine
import com.pixel.intelligentsearch.core.util.findActivity
import com.pixel.intelligentsearch.feature.settings.TutorialManager
import com.pixel.intelligentsearch.feature.settings.bouncyClickable
import com.pixel.intelligentsearch.feature.settings.tutorialTarget
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.withStyle
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.PlatformTextInputInterceptor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.pixel.intelligentsearch.R
import com.pixel.intelligentsearch.core.data.*
import com.pixel.intelligentsearch.core.theme.GoogleSansFlex
import com.pixel.intelligentsearch.core.ui.expressive.ExpressiveMotionTokens
import com.pixel.intelligentsearch.core.ui.festiveOpticalGlassRim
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

/** Test tag on the search bar's 123/ABC calculator mode toggle pill. */
internal const val CALCULATOR_MODE_TOGGLE_TAG = "calculator_mode_toggle"

/** Test tag on the in-app Material 3 calculator keypad container. */
internal const val CALCULATOR_KEYPAD_TAG = "calculator_keypad"

/** Test tag on the docked math operator accessory row. */
internal const val MATH_ACCESSORY_ROW_TAG = "math_accessory_row"

/**
 * The least room the words being typed keep. Where the bar's buttons would leave the field less (a very narrow
 * window or maximum display scaling), only the trailing mic smoothly collapses while typing — the leading slot
 * stays anchored so the text cursor never jumps horizontally.
 */
internal const val MIN_FIELD_DP = 120

/**
 * The leading chrome width before the text field: Discover (`48dp` + `2dp` gap) + lens (`28dp`) + `10dp` gap when
 * [discover] is on, else `8dp` lead-in + lens (`28dp`) + `12dp` gap. Independent of [hasQuery] so typing or clearing
 * never shifts the leading cursor anchor horizontally.
 */
internal fun leadingAnchorWidthDp(discover: Boolean, @Suppress("UNUSED_PARAMETER") hasQuery: Boolean = false): Float =
    if (discover) 88f else 48f

/**
 * The room the field gets in a bar [barDp] wide with all its buttons out: pill margins and inner padding
 * (`20dp` outer + `20dp` inner = `40dp`), the fixed leading slot ([leadingAnchorWidthDp]), the clear button while
 * there is a query (`48dp`), the mic ([mic], `48dp`) and the settings button (`48dp`).
 */
internal fun fieldRoomDp(barDp: Float, discover: Boolean, mic: Boolean): Float =
    barDp - 40f - leadingAnchorWidthDp(discover, hasQuery = true) - 48f - (if (mic) 48f else 0f) - 48f

/** Inserts [token] at the active cursor/selection of [current] and places the cursor immediately after it. */
internal fun applyCalculatorToken(current: TextFieldValue, token: String): TextFieldValue {
    val text = current.text
    val start = current.selection.min.coerceIn(0, text.length)
    val end = current.selection.max.coerceIn(0, text.length)
    val next = text.substring(0, start) + token + text.substring(end)
    val cursor = start + token.length
    return TextFieldValue(next, TextRange(cursor))
}

/** Deletes the active selection or the character immediately preceding the cursor in [current]. */
internal fun applyCalculatorBackspace(current: TextFieldValue): TextFieldValue {
    val text = current.text
    val start = current.selection.min.coerceIn(0, text.length)
    val end = current.selection.max.coerceIn(0, text.length)
    return when {
        start != end -> TextFieldValue(text.substring(0, start) + text.substring(end), TextRange(start))
        start > 0 -> TextFieldValue(text.substring(0, start - 1) + text.substring(start), TextRange(start - 1))
        else -> current
    }
}

/** Commits [mathResult] as the active field expression so the user can chain further calculations cleanly. */
internal fun applyCalculatorEquals(
    current: TextFieldValue,
    mathResult: String?,
    locale: java.util.Locale = java.util.Locale.getDefault()
): TextFieldValue {
    val raw = mathResult?.trim()?.takeIf { it.isNotEmpty() } ?: return current
    val withoutAnnotation = raw.substringBefore(" (").trim()
    val latinLocale = try {
        java.util.Locale.Builder().setLocale(locale).setUnicodeLocaleKeyword("nu", "latn").build()
    } catch (_: java.util.IllformedLocaleException) {
        locale
    }
    val symbols = java.text.DecimalFormatSymbols.getInstance(latinLocale)
    val grouping = symbols.groupingSeparator
    val clean = buildString(withoutAnnotation.length) {
        for (ch in withoutAnnotation) {
            when {
                ch == ' ' || ch == '\u00A0' || ch == '\u202F' -> Unit
                ch == grouping && grouping != symbols.decimalSeparator -> Unit
                else -> append(ch)
            }
        }
    }.takeIf { it.isNotEmpty() } ?: return current
    return TextFieldValue(clean, TextRange(clean.length))
}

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
        LazyAnimatedVisibility(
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
        LazyAnimatedVisibility(
            visible = showPerfStats,
            enter = fadeIn(animationSpec = ExpressiveMotionTokens.morphSpring()) + expandVertically(animationSpec = ExpressiveMotionTokens.morphSpring()),
            exit = fadeOut(animationSpec = ExpressiveMotionTokens.morphSpring()) + shrinkVertically(animationSpec = ExpressiveMotionTokens.morphSpring())
        ) {
            val perfState = s.uiState
            val totalResults = perfState.filteredApps.size + perfState.contacts.size + perfState.files.size + perfState.webSuggestions.size
            var hudFps by remember { mutableIntStateOf(0) }
            var hudP95Ms by remember { mutableIntStateOf(0) }
            var hudHeapMb by remember { mutableIntStateOf(0) }
            val hudLifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
            LaunchedEffect(showPerfStats, isPaused, hudLifecycle) {
                if (!showPerfStats || isPaused) return@LaunchedEffect
                hudLifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
                    val frameDeltasMs = FloatArray(60)
                    var count = 0
                    var writeIdx = 0
                    var lastNanos = 0L
                    var lastPublishNanos = 0L
                    while (true) {
                        androidx.compose.runtime.withFrameNanos { now ->
                            if (lastNanos != 0L) {
                                val dtMs = ((now - lastNanos) / 1_000_000f).coerceIn(1f, 250f)
                                frameDeltasMs[writeIdx] = dtMs
                                writeIdx = (writeIdx + 1) % frameDeltasMs.size
                                if (count < frameDeltasMs.size) count++
                            }
                            lastNanos = now
                            if (now - lastPublishNanos >= 500_000_000L && count > 0) {
                                lastPublishNanos = now
                                val copy = frameDeltasMs.copyOf(count)
                                copy.sort()
                                val avgMs = copy.average().toFloat().coerceAtLeast(1f)
                                hudFps = (1000f / avgMs).toInt().coerceAtMost(240)
                                hudP95Ms = copy[((count - 1) * 0.95f).toInt()].toInt()
                                val rt = Runtime.getRuntime()
                                hudHeapMb = ((rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L)).toInt()
                            }
                        }
                    }
                }
            }
            Surface(
                shape = RoundedCornerShape(percent = 50),
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.padding(bottom = 0.dp)
            ) {
                Text(
                    text = "${hudFps}fps · p95 ${hudP95Ms}ms · ${hudHeapMb}MB · Q ${perfState.lastQueryLatency}ms ($totalResults)",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                )
            }
        }

        val searchBarCornerRadiusState = androidx.compose.animation.core.animateDpAsState(
            targetValue = if (s.ui.hasFieldText) 20.dp else 100.dp,
            animationSpec = com.pixel.intelligentsearch.core.ui.expressive.ExpressiveMotionTokens.morphSpring(),
            label = "search_pill_shape_morph"
        )
        val searchBarShapeCache = remember { SearchBarShapeCache() }
        val iconPalette = rememberSearchIconPalette()
        val showMic by rememberSetting(SettingsManager.OVERLAY_SHOW_MIC)
        val todayButton by rememberSetting(SettingsManager.TODAY_BUTTON)
        // Where the bar's buttons would leave the field less than MIN_FIELD_DP (extra-narrow windows or maximum
        // display scaling), only the trailing mic smoothly collapses while typing — the leading slot never moves.
        val windowWidthPx = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width
        val narrowBar = with(androidx.compose.ui.platform.LocalDensity.current) {
            val barDp = (if (barWidthPx > 0) barWidthPx else windowWidthPx - 8.dp.roundToPx()).toDp().value
            fieldRoomDp(barDp, discover = todayButton, mic = showMic) < MIN_FIELD_DP
        }
        val hideTrailingMic = narrowBar && barSlice.hasQuery
        val sensoryEngine = rememberTactileSonicEngine()
        val view = LocalView.current
        val activeCalculatorKeyboard = calculatorKeyboard && settingsState.searchCalculator
        LaunchedEffect(settingsState.searchCalculator, calculatorKeyboard) {
            if (!settingsState.searchCalculator && calculatorKeyboard) {
                viewModel.setCalculatorKeyboard(false)
            }
        }
        LaunchedEffect(activeCalculatorKeyboard) {
            if (activeCalculatorKeyboard) {
                isKeyboardDismissedByUser = true
                focusManager.clearFocus(force = true)
                keyboardController?.hide()
            }
        }
        val toggleCalculatorMode: () -> Unit = {
            sensoryEngine.tick(view)
            val next = !activeCalculatorKeyboard && settingsState.searchCalculator
            viewModel.setCalculatorKeyboard(next)
            if (next) {
                isKeyboardDismissedByUser = true
                focusManager.clearFocus(force = true)
                keyboardController?.hide()
            } else {
                isKeyboardDismissedByUser = false
                try {
                    focusRequester.requestFocus()
                } catch (_: Exception) {}
                keyboardController?.show()
            }
        }
        val fullChristmasBar = com.pixel.intelligentsearch.core.theme.LocalThemeMode.current.isFullChristmas
        val barRowContent: @Composable () -> Unit = {
        Row(
            modifier = Modifier
                .tutorialTarget(TutorialManager.SEARCH_BAR_STEP, prefs)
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
                    alpha = pillAlpha(settingsState.pillOpacity),
                    isPaused = isPaused
                )
                // While the bar sits idle, that bottom light flows gently once the opening spring has settled.
                .geminiPlateIdleFlow(
                    idle = !isPaused && s.hasEntered && plateFlowsWhileIdle(if (s.ui.hasFieldText) "1" else "", voice.active),
                    alpha = pillAlpha(settingsState.pillOpacity),
                    motion = com.pixel.intelligentsearch.core.ui.IdleFlowMotion.SearchBar
                )
                .searchBarListeningGlow(
                    active = voice.active,
                    level = { voice.level },
                    cornerRadiusState = searchBarCornerRadiusState
                )
                .festiveOpticalGlassRim(
                    enabled = fullChristmasBar,
                    cornerRadius = { searchBarCornerRadiusState.value },
                    isPaused = isPaused
                )
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {
                    try {
                        if (voice.active) voice.stop()
                        if (calculatorKeyboard) {
                            viewModel.setCalculatorKeyboard(false)
                        }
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
                .padding(start = 12.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (voice.active) {
                // Rambler's cancel: stop listening and drop what was heard; 48dp touch area around the 36dp circle.
                IconButton(
                    onClick = {
                        voice.stop()
                        viewModel.onQueryChanged("")
                        textFieldValue = TextFieldValue("")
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
                            Symbols.Filled.Close,
                            contentDescription = "Cancel voice search",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
            } else {
                // Leading slot width is invariant across empty/non-empty queries so typing never jolts the cursor.
                if (todayButton) {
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
                    SearchOverlayLensIcon(
                        palette = iconPalette,
                        modifier = Modifier.size(28.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                } else {
                    Spacer(modifier = Modifier.width(8.dp))
                    SearchOverlayLensIcon(
                        palette = iconPalette,
                        modifier = Modifier.size(28.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.Center
            ) {
                val scopeMarker = barSlice.scopeMarker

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
                val typing = remember(s.ui, voice) {
                    androidx.compose.foundation.text.input.InputTransformation {
                        val newText = asCharSequence().toString()
                        if (newText == s.ui.fieldSeen.text) {
                            if (voice.active) voice.stop()
                            s.ui.fieldSeen = androidx.compose.ui.text.input.TextFieldValue(newText, selection)
                        } else if (latestTyped(newText)) {
                            s.ui.fieldSeen = androidx.compose.ui.text.input.TextFieldValue(newText, selection)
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
                val calculatorEnabledState = rememberUpdatedState(settingsState.searchCalculator)
                @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
                val calculatorInputInterceptor = remember(viewModel) {
                    PlatformTextInputInterceptor { request, nextHandler ->
                        if (viewModel.calculatorKeyboard.value && calculatorEnabledState.value) {
                            kotlinx.coroutines.awaitCancellation()
                        } else {
                            nextHandler.startInputMethod(request)
                        }
                    }
                }
                @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
                key(fontScale) {
                InterceptPlatformTextInput(interceptor = calculatorInputInterceptor) {
                androidx.compose.foundation.text.BasicTextField(
                    state = s.ui.fieldState,
                    inputTransformation = typing,
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                        // With Show Keyboard When Search Opens off, a tap on the field itself brings the keyboard
                        // up (unless the in-app calculator keypad is active); from then on it may come back on its own.
                        .onFocusChanged {
                            fieldFocus.focused = it.isFocused
                            if (it.isFocused && !voice.active && !activeCalculatorKeyboard) isKeyboardDismissedByUser = false
                        }
                        // A physical keyboard's arrows, Tab, Enter and Escape move through the results first.
                        .onPreviewKeyEvent { s.onResultsKey(it, context, rtl, usedKeyPresses) },
                    textStyle = androidx.compose.ui.text.TextStyle(color = MaterialTheme.colorScheme.onSurface, fontSize = 20.sp, fontFamily = GoogleSansFlex),
                    lineLimits = androidx.compose.foundation.text.input.TextFieldLineLimits.SingleLine,
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                        capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.None,
                        autoCorrectEnabled = false,
                        // Always use standard text IME (never KeyboardType.Phone): calculator mode pairs with
                        // the in-app Material 3 calculator keypad and 123/ABC switcher so users are never trapped.
                        keyboardType = androidx.compose.ui.text.input.KeyboardType.Text,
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
                            if (!barSlice.hasQuery) {
                                // One line: in a field too narrow for it (a small screen at the largest text) it wrapped out of the bar.
                                // Where the bar's buttons leave the field little room (412 dp phones with Discover on), it
                                // steps down to fit whole, and only past the smallest size ends with an ellipsis.
                                Text(
                                    if (voice.active) "Listening…" else if (activeCalculatorKeyboard) "Calculate…" else "Search…",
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
                            } else {
                                SearchFieldGhostText(
                                    s = s,
                                    scopeMarker = scopeMarker
                                )
                            }
                            innerTextField()
                        }
                    }
                )
                }
                }

                LazyAnimatedVisibility(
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

            LazyAnimatedVisibility(
                visible = barSlice.hasQuery && !voice.active,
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
                        imageVector = Symbols.Filled.Close,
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
                            Symbols.Filled.Check,
                            contentDescription = "Done speaking",
                            tint = MaterialTheme.colorScheme.onSecondary,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            } else if (activeCalculatorKeyboard) {
                Box(
                    modifier = Modifier
                        .height(48.dp)
                        .testTag(CALCULATOR_MODE_TOGGLE_TAG)
                        .clip(RoundedCornerShape(16.dp))
                        .clickable(
                            role = Role.Button,
                            onClick = toggleCalculatorMode
                        )
                        .semantics { contentDescription = "Switch to letters keyboard" },
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.height(36.dp)
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "ABC",
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = GoogleSansFlex,
                                modifier = Modifier.clearAndSetSemantics {}
                            )
                        }
                    }
                }
            } else {
                AnimatedVisibility(
                    visible = showMic && !hideTrailingMic,
                    enter = fadeIn(ExpressiveMotionTokens.morphSpring()) + expandHorizontally(ExpressiveMotionTokens.morphSpring()),
                    exit = fadeOut(ExpressiveMotionTokens.morphSpring()) + shrinkHorizontally(ExpressiveMotionTokens.morphSpring())
                ) {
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
            }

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

        val insertCalcToken: (String) -> Unit = { token ->
            val updated = applyCalculatorToken(s.ui.textFieldValue, token)
            textFieldValue = updated
            hasStartedTyping = updated.text.isNotEmpty()
            viewModel.onQueryChanged(updated.text)
        }
        val pressCalcBackspace: () -> Unit = {
            val updated = applyCalculatorBackspace(s.ui.textFieldValue)
            textFieldValue = updated
            hasStartedTyping = updated.text.isNotEmpty()
            viewModel.onQueryChanged(updated.text)
        }
        val pressCalcClear: () -> Unit = {
            textFieldValue = TextFieldValue("")
            hasStartedTyping = false
            viewModel.onQueryChanged("")
        }
        val pressCalcEquals: () -> Unit = {
            val result = s.uiState.mathResult
            if (result != null) {
                viewModel.commitMathResult()
                val updated = applyCalculatorEquals(s.ui.textFieldValue, result)
                textFieldValue = updated
                hasStartedTyping = updated.text.isNotEmpty()
                viewModel.onQueryChanged(updated.text)
            }
        }

        val showCalculatorTools = !voice.active && activeCalculatorKeyboard
        LazyAnimatedVisibility(
            visible = showCalculatorTools,
            enter = fadeIn(ExpressiveMotionTokens.morphSpring()) + expandVertically(ExpressiveMotionTokens.morphSpring()),
            exit = fadeOut(ExpressiveMotionTokens.morphSpring()) + shrinkVertically(ExpressiveMotionTokens.morphSpring())
        ) {
            MathOperatorAccessoryRow(
                onInsertToken = { token ->
                    sensoryEngine.tick(view)
                    insertCalcToken(token)
                }
            )
        }

        LazyAnimatedVisibility(
            visible = showCalculatorTools,
            enter = fadeIn(ExpressiveMotionTokens.morphSpring()) + expandVertically(ExpressiveMotionTokens.morphSpring()),
            exit = fadeOut(ExpressiveMotionTokens.morphSpring()) + shrinkVertically(ExpressiveMotionTokens.morphSpring())
        ) {
            ExpressiveCalculatorKeypad(
                hasMathResult = barSlice.hasMathResult,
                onInsertToken = insertCalcToken,
                onBackspace = pressCalcBackspace,
                onClear = pressCalcClear,
                onEquals = pressCalcEquals
            )
        }

        LazyAnimatedVisibility(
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
                            val newQ = replaceBangWord(s.uiState.query, barSlice.bangWordStart, bang.prefix)
                            textFieldValue = TextFieldValue(
                                text = newQ,
                                selection = TextRange(newQ.length)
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
        barRowContent()
    }
}

/** Extra scientific/helper tokens shown above [ExpressiveCalculatorKeypad] when calculator mode is active. */
private val MATH_KEYPAD_EXTRA_OPERATORS = listOf(
    "%" to "%",
    "^" to "^",
    "√" to "sqrt(",
    "π" to "pi",
    "ans" to "ans"
)

/** Compact scientific operator strip shown above [ExpressiveCalculatorKeypad] when calculator mode is active. */
@Composable
private fun MathOperatorAccessoryRow(
    onInsertToken: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    LazyRow(
        modifier = modifier
            .fillMaxWidth()
            .testTag(MATH_ACCESSORY_ROW_TAG)
            .padding(horizontal = 12.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        items(
            count = MATH_KEYPAD_EXTRA_OPERATORS.size,
            key = { idx -> "op_${MATH_KEYPAD_EXTRA_OPERATORS[idx].first}" },
            contentType = { "math_operator" }
        ) { idx ->
            val (label, token) = MATH_KEYPAD_EXTRA_OPERATORS[idx]
            AssistChip(
                onClick = { onInsertToken(token) },
                label = {
                    Text(
                        text = label,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        fontFamily = GoogleSansFlex
                    )
                },
                colors = AssistChipDefaults.assistChipColors(
                    containerColor = scheme.surfaceContainerHigh,
                    labelColor = scheme.onSurface
                ),
                border = BorderStroke(1.dp, scheme.outlineVariant.copy(alpha = 0.25f)),
                shape = RoundedCornerShape(16.dp)
            )
        }
    }
}

/**
 * In-app Material 3 Expressive calculator keypad replacing `KeyboardType.Phone`: provides digits, decimal,
 * clear, backspace, parentheses, arithmetic operators, and equals with 48dp touch targets and zero QWERTY lock-in.
 */
@Composable
private fun ExpressiveCalculatorKeypad(
    hasMathResult: Boolean,
    onInsertToken: (String) -> Unit,
    onBackspace: () -> Unit,
    onClear: () -> Unit,
    onEquals: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .testTag(CALCULATOR_KEYPAD_TAG),
        shape = RoundedCornerShape(24.dp),
        color = scheme.surfaceContainerHigh.copy(alpha = 0.94f),
        border = BorderStroke(1.dp, scheme.outlineVariant.copy(alpha = 0.3f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                CalcPadKey("7", Modifier.weight(1f)) { onInsertToken("7") }
                CalcPadKey("8", Modifier.weight(1f)) { onInsertToken("8") }
                CalcPadKey("9", Modifier.weight(1f)) { onInsertToken("9") }
                CalcPadKey("÷", Modifier.weight(1f), tone = CalcKeyTone.Operator, spokenLabel = "Divide") { onInsertToken("/") }
                CalcPadKey("⌫", Modifier.weight(1f), tone = CalcKeyTone.Secondary, spokenLabel = "Backspace", onLongClick = onClear, onClick = onBackspace)
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                CalcPadKey("4", Modifier.weight(1f)) { onInsertToken("4") }
                CalcPadKey("5", Modifier.weight(1f)) { onInsertToken("5") }
                CalcPadKey("6", Modifier.weight(1f)) { onInsertToken("6") }
                CalcPadKey("×", Modifier.weight(1f), tone = CalcKeyTone.Operator, spokenLabel = "Multiply") { onInsertToken("*") }
                CalcPadKey("(", Modifier.weight(1f), tone = CalcKeyTone.Secondary, spokenLabel = "Open parenthesis") { onInsertToken("(") }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                CalcPadKey("1", Modifier.weight(1f)) { onInsertToken("1") }
                CalcPadKey("2", Modifier.weight(1f)) { onInsertToken("2") }
                CalcPadKey("3", Modifier.weight(1f)) { onInsertToken("3") }
                CalcPadKey("−", Modifier.weight(1f), tone = CalcKeyTone.Operator, spokenLabel = "Subtract") { onInsertToken("-") }
                CalcPadKey(")", Modifier.weight(1f), tone = CalcKeyTone.Secondary, spokenLabel = "Close parenthesis") { onInsertToken(")") }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                CalcPadKey("C", Modifier.weight(1f), tone = CalcKeyTone.Clear, spokenLabel = "Clear expression", onClick = onClear)
                CalcPadKey("0", Modifier.weight(1f)) { onInsertToken("0") }
                CalcPadKey(".", Modifier.weight(1f), spokenLabel = "Decimal point") { onInsertToken(".") }
                CalcPadKey("+", Modifier.weight(1f), tone = CalcKeyTone.Operator, spokenLabel = "Add") { onInsertToken("+") }
                CalcPadKey(
                    "=",
                    Modifier.weight(1f),
                    tone = if (hasMathResult) CalcKeyTone.Primary else CalcKeyTone.Secondary,
                    spokenLabel = "Equals",
                    onClick = onEquals
                )
            }
        }
    }
}

private enum class CalcKeyTone { Digit, Operator, Secondary, Clear, Primary }

private val CALC_KEY_SHAPE = RoundedCornerShape(16.dp)

@Composable
private fun CalcPadKey(
    label: String,
    modifier: Modifier = Modifier,
    tone: CalcKeyTone = CalcKeyTone.Digit,
    spokenLabel: String? = null,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val container = when (tone) {
        CalcKeyTone.Digit -> scheme.surfaceContainerLowest
        CalcKeyTone.Operator -> scheme.primaryContainer
        CalcKeyTone.Secondary -> scheme.secondaryContainer
        CalcKeyTone.Clear -> scheme.tertiaryContainer
        CalcKeyTone.Primary -> scheme.primary
    }
    val content = when (tone) {
        CalcKeyTone.Digit -> scheme.onSurface
        CalcKeyTone.Operator -> scheme.onPrimaryContainer
        CalcKeyTone.Secondary -> scheme.onSecondaryContainer
        CalcKeyTone.Clear -> scheme.onTertiaryContainer
        CalcKeyTone.Primary -> scheme.onPrimary
    }
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(CALC_KEY_SHAPE)
            .background(container, CALC_KEY_SHAPE)
            .then(if (spokenLabel != null) Modifier.semantics { contentDescription = spokenLabel } else Modifier)
            .bouncyClickable(shape = CALC_KEY_SHAPE, onLongClick = onLongClick, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = content,
            fontSize = 18.sp,
            fontWeight = if (tone == CalcKeyTone.Digit) FontWeight.Medium else FontWeight.SemiBold,
            fontFamily = GoogleSansFlex,
            maxLines = 1,
            modifier = if (spokenLabel != null) Modifier.clearAndSetSemantics {} else Modifier
        )
    }
}

/**
 * Isolated ghost completion overlay reading [OverlayUiState.fieldText] (derived from text only), so cursor
 * blinks, selection handles, and composing edits never recompose [OverlaySearchBar] or this text.
 */
@Composable
private fun SearchFieldGhostText(
    s: OverlayScope,
    scopeMarker: Char?
) {
    val typed = s.ui.fieldText
    val bestMatchText = s.bestMatchText
    val markerLength = if (scopeMarker != null && typed.firstOrNull() == scopeMarker) 1 else 0
    val ghostTextAnnotated = remember(typed, bestMatchText, markerLength) {
        ghostText(typed, bestMatchText, markerLength)
    } ?: return
    // The suggested ending in full onSurfaceVariant, readable at 4.5:1, and set apart
    // from the typed text's onSurface by its color, as the "Search…" hint is.
    // Cleared from accessibility semantics so TalkBack never double-reads typed text or speaks un-typed letters.
    Text(
        text = ghostTextAnnotated,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontSize = 20.sp,
        fontFamily = GoogleSansFlex,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.clearAndSetSemantics {}
    )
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

/**
 * Defers allocating [AnimatedVisibility]'s [MutableTransitionState] and subcomposition machinery on Frame 0
 * when [visible] starts false, while preserving full enter/exit transitions once first shown.
 */
@Composable
private fun LazyAnimatedVisibility(
    visible: Boolean,
    enter: EnterTransition,
    exit: ExitTransition,
    content: @Composable AnimatedVisibilityScope.() -> Unit
) {
    val initiallyVisible = remember { visible }
    var everVisible by remember { mutableStateOf(visible) }
    if (visible) everVisible = true
    if (!everVisible) return
    val state = remember { MutableTransitionState(initiallyVisible) }
    state.targetState = visible
    AnimatedVisibility(visibleState = state, enter = enter, exit = exit, content = content)
}
