package com.pixel.intelligentsearch.feature.settings

import com.pixel.intelligentsearch.core.util.isRobolectricTest
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import com.pixel.intelligentsearch.core.data.settings.rememberSetting
import android.content.SharedPreferences
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.ui.TorBrowserInstallDialog
import com.pixel.intelligentsearch.core.ui.progressiveEdgeBlur
import com.pixel.intelligentsearch.di.appEntryPoint
import com.pixel.intelligentsearch.feature.tabs.ui.rememberProgressiveBlurOn
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.maxLengthTrim
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun WebSearchScreen(
    prefs: SharedPreferences,
    onBack: () -> Unit,
    onNavigate: (com.pixel.intelligentsearch.core.navigation.Route) -> Unit = {},
    onClearHistory: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val ioDispatcher = if (isRobolectricTest) Dispatchers.Unconfined else Dispatchers.IO
    val density = LocalDensity.current
    val imeInsets = WindowInsets.ime
    val blurOn = rememberProgressiveBlurOn()
    var searchWeb by rememberSetting(SettingsManager.SEARCH_WEB) {
        scope.launch(Dispatchers.IO) {
            context.appEntryPoint.currencyRateRepository().syncSchedule()
        }
    }
    Scaffold(
        containerColor = Color.Transparent,
        contentWindowInsets = WindowInsets.systemBars.union(imeInsets),
        topBar = {
            SettingsTopBar("Web Search", onBack)
        }
    ) { padding ->
        val scroll = rememberScrollState()
        val topBlurDisabled = remember { { false } }
        val bottomBlurEnabled = remember(scroll, imeInsets, density, blurOn) {
            { blurOn && scroll.canScrollForward && imeInsets.getBottom(density) == 0 }
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                // The page (Quick Web Shortcuts at its foot) dissolves into the bottom edge as it scrolls, rather
                // than being cut off there; with nothing more below (or while typing with the IME open), the edge is sharp.
                // Both scroll and IME checks run strictly in draw phase via the lazy-layer overload so 120fps IME
                // animations and scroll boundary crossings never recompose or tear down/reallocate RenderEffect FBOs.
                .progressiveEdgeBlur(
                    topEnabled = topBlurDisabled,
                    bottomEnabled = bottomBlurEnabled,
                    edgeHeight = 112.dp,
                    maxBlur = 16.dp
                )
                .verticalScroll(scroll)
                .padding(16.dp),
            contentAlignment = Alignment.TopCenter
        ) {
        Column(
            modifier = Modifier
                .widthIn(max = com.pixel.intelligentsearch.core.ui.FoldablePosture.READING_MAX_WIDTH_DP)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            PausedSourceBanner(
                sourceName = "Web",
                isChecked = searchWeb,
                onCheckedChange = { searchWeb = it }
            )
            // Tor stops the daily currency rates download (the request would leave Tor); another engine may allow it.
            var searchEngine by rememberSetting(SettingsManager.SEARCH_ENGINE) {
                scope.launch(Dispatchers.IO) {
                    context.appEntryPoint.currencyRateRepository().syncSchedule()
                }
            }
            var customEngineName by rememberSetting(SettingsManager.CUSTOM_SEARCH_ENGINE_NAME)
            val effectiveSearchEngineName = if (searchEngine == "Custom") customEngineName.ifBlank { "Custom" } else searchEngine
            var showTorDialog by remember { mutableStateOf(false) }

            if (showTorDialog) {
                TorBrowserInstallDialog(
                    onDismiss = { showTorDialog = false }
                )
            }

            SegmentedSettingsCard {
                item {
                    Column {
                        SettingsDropdownRow(
                            title = "Search Engine",
                            subtitle = effectiveSearchEngineName,
                            icon = Symbols.Outlined.Search,
                            options = listOf("Google", "DuckDuckGo", "Bing", "Tor Project", "Custom"),
                            selectedOption = searchEngine,
                            onOptionSelected = { selected ->
                                if (selected == "Tor Project") {
                                    scope.launch {
                                        val isTorInstalled = withContext(ioDispatcher) {
                                            val pm = context.packageManager
                                            pm.getLaunchIntentForPackage("org.torproject.torbrowser") != null ||
                                                pm.getLaunchIntentForPackage("org.torproject.torbrowser_alpha") != null
                                        }
                                        if (!isTorInstalled) {
                                            showTorDialog = true
                                        } else {
                                            searchEngine = selected
                                        }
                                    }
                                    return@SettingsDropdownRow
                                }
                                // Custom starts with an empty address for the user to fill in; until there is a valid one,
                                // searches go to Google rather than to an engine nobody chose.
                                searchEngine = selected
                            },
                            showDivider = false,
                            optionLeadingIcon = { engine -> SearchAppColorfulIcon(appName = engine, modifier = Modifier.fillMaxSize()) }
                        )
                        if (searchEngine == "Custom") {
                            var customUrl by rememberSetting(SettingsManager.CUSTOM_SEARCH_ENGINE_URL)
                            val engineNameState = rememberTextFieldState(initialText = customEngineName)
                            LaunchedEffect(engineNameState) {
                                snapshotFlow { engineNameState.text.toString() }.collect { typed ->
                                    val sanitized = com.pixel.intelligentsearch.core.security.CustomSearchUrl.sanitizeEngineName(typed)
                                    if (sanitized != customEngineName) customEngineName = sanitized
                                }
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                SearchAppColorfulIcon(appName = customEngineName, modifier = Modifier.size(28.dp))
                                Spacer(modifier = Modifier.width(12.dp))
                                androidx.compose.material3.OutlinedTextField(
                                    state = engineNameState,
                                    inputTransformation = InputTransformation {
                                        val current = asCharSequence().toString()
                                        val sanitized = com.pixel.intelligentsearch.core.security.CustomSearchUrl.sanitizeEngineName(current)
                                        if (sanitized != current) replace(0, length, sanitized)
                                    },
                                    lineLimits = TextFieldLineLimits.SingleLine,
                                    label = { Text("Search App Name") },
                                    shape = RoundedCornerShape(24.dp),
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            // The field keeps whatever is typed, but only an address that passes validation is saved
                            // (in its canonical https form). Searches re-check it anyway, so nothing unvalidated is opened.
                            val urlState = rememberTextFieldState(initialText = customUrl)
                            val urlText = urlState.text.toString()
                            val urlCheck = remember(urlText) { com.pixel.intelligentsearch.core.security.CustomSearchUrl.validate(urlText) }
                            LaunchedEffect(urlState) {
                                snapshotFlow { urlState.text.toString() }.collect { typed ->
                                    val check = com.pixel.intelligentsearch.core.security.CustomSearchUrl.validate(typed)
                                    if (check is com.pixel.intelligentsearch.core.security.CustomSearchUrl.Validation.Valid) {
                                        if (customUrl != check.template) customUrl = check.template
                                    } else if (typed.isBlank() && customUrl.isNotEmpty()) {
                                        // Cleared, it is cleared: searches go back to Google, as the field now says.
                                        customUrl = ""
                                    }
                                }
                            }
                            androidx.compose.material3.OutlinedTextField(
                                state = urlState,
                                inputTransformation = InputTransformation.maxLengthTrim(com.pixel.intelligentsearch.core.security.CustomSearchUrl.MAX_LENGTH),
                                label = { Text("Custom Search URL (use %s for query)") },
                                lineLimits = TextFieldLineLimits.SingleLine,
                                isError = urlText.isNotBlank() && urlCheck is com.pixel.intelligentsearch.core.security.CustomSearchUrl.Validation.Invalid,
                                supportingText = (urlCheck as? com.pixel.intelligentsearch.core.security.CustomSearchUrl.Validation.Invalid)
                                    ?.takeIf { urlText.isNotBlank() }
                                    ?.let { invalid -> { Text(invalid.reason) } },
                                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                                    keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri,
                                    autoCorrectEnabled = false
                                ),
                                shape = RoundedCornerShape(24.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp)
                            )
                        }
                    }
                }
                item {
                    var webSuggestions by rememberSetting(SettingsManager.SEARCH_WEB_SUGGESTIONS)
                    val torBlocked = com.pixel.intelligentsearch.core.security.NetworkPolicy.isTorEngine(searchEngine)
                    SettingsRowToggle(
                        title = "Web Suggestions",
                        subtitle = if (torBlocked) {
                            com.pixel.intelligentsearch.core.security.NetworkPolicy.blockSubtitle(
                                com.pixel.intelligentsearch.core.security.NetworkPolicy.Block.TOR
                            )
                        } else {
                            WEB_SUGGESTIONS_SUBTITLE
                        },
                        icon = Symbols.Outlined.ChatBubbleOutline,
                        isChecked = webSuggestions && !torBlocked,
                        onCheckedChange = { if (!torBlocked) webSuggestions = it },
                        enabled = !torBlocked,
                        showDivider = false
                    )
                }
                item {
                    var searchPreviousSearches by rememberSetting(SettingsManager.SEARCH_PREVIOUS_SEARCHES)
                    SettingsRowToggle(
                        title = "Search History",
                        subtitle = "Save recent searches on this device and show them before typing",
                        icon = Symbols.Outlined.History,
                        isChecked = searchPreviousSearches,
                        onCheckedChange = { searchPreviousSearches = it },
                        showDivider = false
                    )
                }
                item {
                    ClearSearchHistoryRow(onClear = onClearHistory)
                }
                item {
                    AiAnswersRow(onOpen = { onNavigate(com.pixel.intelligentsearch.core.navigation.Route.AiAnswers) })
                }
                item {
                    ResultsCountSetting(SettingsManager.WEB_RESULTS_COUNT, "Web", defaultCount = 5)
                }
                item {
                    PrioritySetting(SettingsManager.SEARCH_WEIGHT_WEB, "Web")
                }
            }

            SettingsSectionHeader("Quick Web Shortcuts")
            WebQuickShortcutsCard()
        }
        }
    }
}

/** Deletes the searches kept on this phone, once confirmed. Turning Search History off only stops new ones. */
@Composable
private fun ClearSearchHistoryRow(onClear: () -> Unit) {
    val context = LocalContext.current
    var confirming by remember { mutableStateOf(false) }
    SettingsRow(
        title = "Clear Search History",
        subtitle = "Remove all saved searches and recent calculations from this device",
        icon = Symbols.Outlined.Delete,
        onClick = { confirming = true },
        showDivider = false,
        showChevron = false
    )
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            properties = com.pixel.intelligentsearch.core.ui.rememberBlurredDialogProperties(),
            title = { Text("Clear Search History?") },
            text = {
                Text(
                    "Your recent searches and earlier calculations will be deleted from this phone. This can’t be undone.",
                    modifier = Modifier.verticalScroll(rememberScrollState())
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirming = false
                    onClear()
                    android.widget.Toast.makeText(context, "Search history cleared.", android.widget.Toast.LENGTH_SHORT).show()
                }) { Text("Clear") }
            },
            dismissButton = {
                TextButton(onClick = { confirming = false }) { Text("Cancel") }
            }
        )
    }
}

/**
 * Web Suggestions' subtitle. Definitions and forecasts have no switch of their own: they are sent only while Web
 * Suggestions is on (and never under Tor), so the services they use are named here.
 */
internal const val WEB_SUGGESTIONS_SUBTITLE =
    "Send queries to your search engine for suggestions, and to dictionaryapi.dev, Open-Meteo, and Wikipedia for definitions, weather, and summaries"

/** AI Answers' row: what it does, or why it can't ask right now; it opens the page where it is set up. */
@Composable
private fun AiAnswersRow(onOpen: () -> Unit) {
    val context = LocalContext.current
    val web by rememberSetting(SettingsManager.SEARCH_WEB)
    val searchEngine by rememberSetting(SettingsManager.SEARCH_ENGINE)
    val aiOn by rememberSetting(SettingsManager.AI_ANSWERS_ENABLED)
    val onPhone by rememberSetting(SettingsManager.AI_ON_PHONE)
    val phoneStatus by remember(context) { context.appEntryPoint.phoneAi().status }.collectAsStateWithLifecycle()
    val phoneReady = !phoneStatus.checked || phoneStatus.readiness == com.pixel.intelligentsearch.core.ai.PhoneAi.Readiness.READY
    val providerId by rememberSetting(SettingsManager.AI_PROVIDER)
    val provider = com.pixel.intelligentsearch.core.ai.AiProvider.fromId(providerId)
    // Check key presence off the main thread (and skip completely while AI Answers is off).
    val hasKey by produceState(
        initialValue = if (aiOn) (context.appEntryPoint.aiKeyVault().peekPresence()?.get(provider) ?: true) else false,
        provider,
        aiOn
    ) {
        if (!aiOn) {
            value = false
            return@produceState
        }
        value = if (isRobolectricTest) {
            context.appEntryPoint.aiKeyVault().has(provider)
        } else {
            withContext(Dispatchers.IO) { context.appEntryPoint.aiKeyVault().has(provider) }
        }
    }
    SettingsRow(
        title = "AI Answers",
        subtitle = com.pixel.intelligentsearch.core.security.NetworkPolicy.aiBlock(web, searchEngine)
            ?.let(com.pixel.intelligentsearch.core.security.NetworkPolicy::blockSubtitle)
            ?: if (aiOn && onPhone && phoneReady) "Active · Answering on this device"
            else if (aiOn && !hasKey) "Active · Add your ${provider.displayName} API key to ask"
            else if (aiOn) "Active · Questions are sent only when you tap Ask"
            else "Answer questions with Claude, ChatGPT, or Gemini using your own API key",
        icon = Symbols.Outlined.AutoAwesome,
        onClick = onOpen,
        showDivider = true
    )
}

// -----------------------------------------------------------------------------------------