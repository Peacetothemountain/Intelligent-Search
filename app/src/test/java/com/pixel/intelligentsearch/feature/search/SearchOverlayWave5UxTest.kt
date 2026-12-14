package com.pixel.intelligentsearch.feature.search

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.HiltTestActivity
import com.pixel.intelligentsearch.core.ai.AiAnswerState
import com.pixel.intelligentsearch.core.ai.AiProblem
import com.pixel.intelligentsearch.core.ai.AiProvider
import com.pixel.intelligentsearch.core.answers.LiveAnswer
import com.pixel.intelligentsearch.core.answers.ScreenTimeReport
import com.pixel.intelligentsearch.core.data.ContactItem
import com.pixel.intelligentsearch.core.data.DeviceSearchSources
import com.pixel.intelligentsearch.core.data.DeviceSearchSourcesModule
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.WebSuggestion
import com.pixel.intelligentsearch.core.data.settings.put
import com.pixel.intelligentsearch.core.theme.IntelligentSearchTheme
import com.pixel.intelligentsearch.feature.settings.TutorialManager
import com.pixel.intelligentsearch.screenshots.disableHandRolledAnimations
import com.pixel.intelligentsearch.screenshots.settle
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import dagger.hilt.android.testing.UninstallModules
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import javax.inject.Singleton

/**
 * Verifies Search Overlay UX upgrades: fallback web search row, clean empty state, externally seeded query
 * confirmation banner, in-app calculator keypad & 123/ABC toggle, clipboard timestamp deduplication,
 * stale live-answer clearing on retry, block-aware AI Markdown + streaming cancel + multi-provider fallback,
 * search bar cursor-anchor stability, and expanded-screen / compact-row helpers.
 */
@HiltAndroidTest
@UninstallModules(DeviceSearchSourcesModule::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, qualifiers = "w412dp-h915dp-xhdpi")
class SearchOverlayWave5UxTest {

    @Module
    @InstallIn(SingletonComponent::class)
    object FakeSourcesModule {
        @Provides
        @Singleton
        fun provideSources(): DeviceSearchSources = FakeDeviceSearchSources()
    }

    @get:Rule(order = 0) val hilt = HiltAndroidRule(this)
    @get:Rule(order = 1) val compose = createAndroidComposeRule<HiltTestActivity>()

    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val prefs get() = context.getSharedPreferences(SettingsManager.PREFS_NAME, Context.MODE_PRIVATE)

    @Before
    fun setUp() {
        hilt.inject()
        disableHandRolledAnimations()
        prefs.edit(commit = true) {
            clear()
            put(SettingsManager.SEARCH_WEB_SUGGESTIONS, false)
            put(SettingsManager.SEARCH_WEB, true)
        }
        TutorialManager.completeTutorial(prefs)
    }

    private fun mountOverlay(onViewModel: (SearchViewModel) -> Unit = {}): SearchViewModel {
        compose.mainClock.autoAdvance = false
        lateinit var vm: SearchViewModel
        compose.setContent {
            IntelligentSearchTheme(darkTheme = false) {
                vm = hiltViewModel()
                SearchOverlayScreen(
                    onOpenSettings = {},
                    onLaunchApp = { _, _, _, _ -> true },
                    viewModel = vm,
                    isKeyboardDisabled = true
                )
            }
        }
        compose.settle()
        onViewModel(vm)
        compose.settle()
        return vm
    }

    private fun installBrowser() {
        val component = ComponentName("com.example.browser", "com.example.browser.Browser")
        val pm = shadowOf(context.packageManager)
        pm.addActivityIfNotPresent(component)
        pm.addIntentFilterForActivity(
            component,
            IntentFilter(Intent.ACTION_VIEW).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
                addCategory(Intent.CATEGORY_BROWSABLE)
                addDataScheme("https")
            }
        )
    }

    // --- 1. Fallback web search row, empty state, and queryConfirmed banner ---

    @Test
    fun fallbackWebQueryDeduplicatesLeadingExactSuggestionAndRespectsGates() {
        assertEquals("kotlin flow", fallbackWebQuery("  kotlin flow  ", searchWeb = true, isScoped = false, suggestions = emptyList()))
        assertEquals(
            "kotlin flow",
            fallbackWebQuery("kotlin flow", searchWeb = true, isScoped = false, suggestions = listOf(WebSuggestion("kotlin flow tutorial")))
        )
        assertNull(
            fallbackWebQuery("kotlin flow", searchWeb = true, isScoped = false, suggestions = listOf(WebSuggestion("Kotlin Flow")))
        )
        assertNull(fallbackWebQuery("kotlin flow", searchWeb = false, isScoped = false, suggestions = emptyList()))
        assertNull(fallbackWebQuery("@ada", searchWeb = true, isScoped = true, suggestions = emptyList()))
        assertNull(fallbackWebQuery("   ", searchWeb = true, isScoped = false, suggestions = emptyList()))
    }

    @Test
    fun fallbackWebRowIsRenderedAndReachableByKeyboardNavigation() {
        val rows = NavSources(
            sectionOrder = listOf("web"),
            fallbackWebQuery = "zzqx99",
            suggestions = listOf(WebSuggestion("zzqx99 guide"))
        ).rows()
        assertEquals(ResultListKeys.FALLBACK_WEB_SEARCH, rows.first().single().key)
        assertEquals(NavTarget.WebQuery("zzqx99", isRecent = false), rows.first().single().target)

        mountOverlay { vm -> vm.onQueryChanged("zzqx99") }
        compose.onNodeWithTag(FALLBACK_WEB_ROW_TAG).assertIsDisplayed()
        compose.onNodeWithText("Search Google for “zzqx99”", useUnmergedTree = true).assertExists()
    }

    @Test
    fun zeroResultsRendersCleanEmptyStateWhenWebSearchIsOff() {
        assertTrue(
            isSearchResultsEmpty(
                query = "zzqx99",
                isScoped = false,
                hasBestMatch = false,
                hasAiSection = false,
                hasMath = false,
                hasAnswer = false,
                hasSystemCard = false,
                hasDirectActions = false,
                hasSpelling = false,
                hasApps = false,
                hasSettings = false,
                hasContacts = false,
                hasFiles = false,
                hasNotifications = false,
                hasWebRows = false
            )
        )
        assertFalse(
            isSearchResultsEmpty(
                query = "zzqx99",
                isScoped = false,
                hasBestMatch = false,
                hasAiSection = false,
                hasMath = false,
                hasAnswer = false,
                hasSystemCard = false,
                hasDirectActions = false,
                hasSpelling = false,
                hasApps = false,
                hasSettings = false,
                hasContacts = false,
                hasFiles = false,
                hasNotifications = false,
                hasWebRows = true
            )
        )

        prefs.edit(commit = true) { put(SettingsManager.SEARCH_WEB, false) }
        mountOverlay { vm -> vm.onQueryChanged("zzqx99") }
        compose.onNodeWithTag(EMPTY_RESULTS_TAG).assertIsDisplayed()
        compose.onNodeWithText("No results for “zzqx99”", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Open Search Sources", useUnmergedTree = true).assertExists()
    }

    @Test
    fun unconfirmedSeededQueryShowsPrivacyBannerAndConfirmsOnOneTap() {
        val vm = mountOverlay { it.seedQuery("private snippet") }
        assertFalse(vm.queryConfirmed.value)
        compose.onNodeWithTag(UNCONFIRMED_QUERY_BANNER_TAG).assertIsDisplayed()
        compose.onNodeWithText("On-Device Results Only").assertExists()
        compose.onNodeWithText("Look Up Online").performClick()
        compose.settle()

        assertTrue(vm.queryConfirmed.value)
        compose.onAllNodesWithTag(UNCONFIRMED_QUERY_BANNER_TAG).assertCountEquals(0)
    }

    // --- 2. Real Calculator Mode UX (in-app keypad + 123/ABC toggle) ---

    @Test
    fun calculatorTokenHelpersInsertBackspaceAndCommitResultCleanly() {
        val typed = applyCalculatorToken(TextFieldValue("12", TextRange(2)), "+")
        assertEquals("12+", typed.text)
        assertEquals(TextRange(3), typed.selection)

        val midInsert = applyCalculatorToken(TextFieldValue("12+4", TextRange(3)), "3")
        assertEquals("12+34", midInsert.text)
        assertEquals(TextRange(4), midInsert.selection)

        val deleted = applyCalculatorBackspace(midInsert)
        assertEquals("12+4", deleted.text)
        assertEquals(TextRange(3), deleted.selection)

        val committed = applyCalculatorEquals(TextFieldValue("12+34", TextRange(5)), "1,234.5")
        assertEquals("1234.5", committed.text)
        assertEquals(TextRange(6), committed.selection)
    }

    @Test
    fun calculatorKeypadOpensInCalculatorModeEvaluatesAndTogglesBackToAbc() {
        val vm = mountOverlay()
        // Zero-state scope pills and Suggested Apps are intentionally omitted to keep zero state clean.
        compose.onNodeWithText("= Calc").assertDoesNotExist()
        compose.onNodeWithText("Suggested Apps").assertDoesNotExist()

        vm.setCalculatorKeyboard(true)
        compose.settle()

        assertTrue(vm.calculatorKeyboard.value)
        compose.onNodeWithTag(CALCULATOR_KEYPAD_TAG).assertIsDisplayed()
        compose.onNodeWithTag(CALCULATOR_MODE_TOGGLE_TAG).assertIsDisplayed()

        compose.onNodeWithText("7").performClick()
        compose.onNodeWithContentDescription("Add").performClick()
        compose.onNodeWithText("5").performClick()
        compose.settle()
        finishBackgroundWork()
        compose.settle()
        assertEquals("7+5", vm.uiState.value.query)
        assertEquals("12", vm.uiState.value.mathResult)

        // Tapping ABC escapes calculator keypad back to standard text entry cleanly.
        compose.onNodeWithTag(CALCULATOR_MODE_TOGGLE_TAG).performClick()
        compose.settle()
        assertFalse(vm.calculatorKeyboard.value)
        compose.onAllNodesWithTag(CALCULATOR_KEYPAD_TAG).assertCountEquals(0)
    }

    // --- 3. Clipboard timestamp deduplication ---

    @Test
    fun shouldReadPrimaryClipSkipsUnchangedTimestampAndReReadsOnChangeOrEngineSwitch() {
        assertFalse(shouldReadPrimaryClip(clipTimestamp = 5_000L, lastTimestamp = 5_000L, dirty = false, engineChanged = false))
        assertTrue(shouldReadPrimaryClip(clipTimestamp = 6_000L, lastTimestamp = 5_000L, dirty = false, engineChanged = false))
        assertTrue(shouldReadPrimaryClip(clipTimestamp = 5_000L, lastTimestamp = 5_000L, dirty = true, engineChanged = false))
        assertTrue(shouldReadPrimaryClip(clipTimestamp = 5_000L, lastTimestamp = 5_000L, dirty = false, engineChanged = true))
        assertTrue(shouldReadPrimaryClip(clipTimestamp = 0L, lastTimestamp = 0L, dirty = false, engineChanged = false))
    }

    @Test
    fun clipboardDismissalStaysDismissedAcrossOverlayReopenWithoutReReadingSameClip() {
        prefs.edit(commit = true) { put(SettingsManager.SMART_CLIPBOARD_SUGGESTIONS, true) }
        installBrowser()
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        clipboard.setPrimaryClip(ClipData.newPlainText("copied", "https://example.org/docs"))

        val vm = mountOverlay()
        runBlocking { vm.refreshClipboardActions() }
        val firstActions = vm.uiState.value.directActions
        assertTrue("expected clipboard action", firstActions.isNotEmpty())

        vm.dismissDirectAction(firstActions.first())
        assertTrue(vm.uiState.value.directActions.isEmpty())

        // Re-running refreshClipboardActions without a new clipboard change must not resurrect the dismissed clip.
        runBlocking { vm.refreshClipboardActions() }
        assertTrue(vm.uiState.value.directActions.isEmpty())

        // A genuinely new clip updates clipboard suggestions immediately.
        clipboard.setPrimaryClip(ClipData.newPlainText("copied", "https://kotlinlang.org"))
        runBlocking { vm.refreshClipboardActions() }
        assertTrue(vm.uiState.value.directActions.any { it.subtitle.contains("kotlinlang.org") })
    }

    // --- 4. retryLiveAnswer clears stale live answers ---

    @Test
    fun retryLiveAnswerClearsStaleAnswerWhenQueryNoLongerProducesLiveAnswer() {
        val vm = mountOverlay()
        vm.onQueryChanged("translate hello to spanish")
        val initial = vm.awaitState("translation answer") { it.liveAnswer is LiveAnswer.Translation }
        assertNotNull(initial.liveAnswer)

        // Calling retryLiveAnswer clears the current liveAnswer immediately rather than preserving stale results.
        vm.retryLiveAnswer()
        // Immediately after retryLiveAnswer, liveAnswerSettled was reset and a fresh emission replaces it cleanly.
        val refreshed = vm.awaitState("refreshed translation") { it.liveAnswer is LiveAnswer.Translation }
        assertEquals("translate hello to spanish", refreshed.liveAnswer?.query)

        // Retrying after clearing the query must leave liveAnswer null (never keeping a stale previous answer).
        vm.onQueryChanged("")
        vm.retryLiveAnswer()
        assertNull(vm.uiState.value.liveAnswer)
    }

    // --- 5. AI Markdown fenced code blocks, cancelAi(), and multi-provider fallback ---

    @Test
    fun blockMarkdownParserHandlesFencedCodeInlineCodeItalicsListsAndSafeLinks() {
        val sample = buildString {
            appendLine("# Summary")
            appendLine("Use `val x = 1` with **bold**, *italic*, _accent_, and snake_case_name.")
            appendLine("- First item")
            appendLine("1. Numbered step")
            appendLine("See [Docs](https://example.com) and [Bad](javascript:alert(1)).")
            appendLine("```kotlin")
            appendLine("fun greet() = \"hi\"")
            appendLine("```")
        }
        val blocks = parseMarkdownBlocks(sample)
        assertEquals(2, blocks.size)
        val textBlock = blocks[0] as MarkdownBlock.TextBlock
        val codeBlock = blocks[1] as MarkdownBlock.CodeBlock
        assertEquals("kotlin", codeBlock.language)
        assertEquals("fun greet() = \"hi\"", codeBlock.code)

        val rendered = renderMarkdownTextBlock(textBlock, codeBackground = Color.LightGray, linkColor = Color.Blue)
        assertTrue(rendered.spanStyles.any { it.item.fontFamily == FontFamily.Monospace && rendered.text.substring(it.start, it.end) == "val x = 1" })
        assertTrue(rendered.spanStyles.any { it.item.fontWeight == FontWeight.Bold && rendered.text.substring(it.start, it.end) == "bold" })
        assertTrue(rendered.spanStyles.any { it.item.fontStyle == FontStyle.Italic && rendered.text.substring(it.start, it.end) == "italic" })
        assertTrue(rendered.spanStyles.any { it.item.fontStyle == FontStyle.Italic && rendered.text.substring(it.start, it.end) == "accent" })
        assertFalse(rendered.spanStyles.any { it.item.fontStyle == FontStyle.Italic && rendered.text.substring(it.start, it.end).contains("case") })
        assertTrue(rendered.text.contains("•  First item"))
        assertTrue(rendered.text.contains("1.  Numbered step"))

        val links = rendered.getLinkAnnotations(0, rendered.length)
        assertEquals(1, links.size)
        val link = links.single().item as LinkAnnotation.Url
        assertEquals("https://example.com", link.url)

        // Open fence while streaming still parses cleanly into a CodeBlock.
        val openBlocks = parseMarkdownBlocks("```python\nprint(42)")
        assertEquals(1, openBlocks.size)
        assertEquals(MarkdownBlock.CodeBlock("python", "print(42)"), openBlocks.single())
    }

    @Test
    fun aiAnswerCardRendersCodeBlockStopChipAndCollapsibleHeight() {
        var cancelled = 0
        val longText = "Here is an example:\n```kotlin\nval answer = 42\n```\n" + "Explanation line.\n".repeat(12)
        val stateHolder = androidx.compose.runtime.mutableStateOf<AiAnswerState>(
            AiAnswerState.Answer(
                provider = AiProvider.GEMINI,
                question = "Show Kotlin code",
                text = longText,
                done = false
            )
        )
        compose.setContent {
            IntelligentSearchTheme(darkTheme = false) {
                AiAnswerCard(
                    state = stateHolder.value,
                    model = "gemini-test",
                    onCancel = { cancelled++ },
                    onContinue = {}
                )
            }
        }
        compose.onNodeWithTag(AI_CODE_BLOCK_TAG).assertExists()
        compose.onNodeWithText("kotlin").assertExists()
        // Never clips an answer mid-stream while the user is reading incoming tokens.
        compose.onNodeWithText("Show More").assertDoesNotExist()
        compose.onNodeWithText("Stop").performClick()
        assertEquals(1, cancelled)

        // Once streaming completes, long answers offer Show More / Show Less expansion.
        stateHolder.value = AiAnswerState.Answer(
            provider = AiProvider.GEMINI,
            question = "Show Kotlin code",
            text = longText,
            done = true
        )
        compose.waitForIdle()
        compose.onNodeWithText("Show More").performClick()
        compose.onNodeWithText("Show Less").assertExists()
    }

    @Test
    fun aiAnswerCardRendersFallbackProviderChip() {
        var fallbackPicked: AiProvider? = null
        val failed = AiAnswerState.Failed(AiProvider.GEMINI, "Show Kotlin code", AiProblem.BAD_KEY)
        compose.setContent {
            IntelligentSearchTheme(darkTheme = false) {
                AiAnswerCard(
                    state = failed,
                    model = "gemini-test",
                    fallbackProvider = AiProvider.OPENAI,
                    onTryFallback = { fallbackPicked = it },
                    onContinue = {}
                )
            }
        }
        compose.onNodeWithText("Try ${AiProvider.OPENAI.displayName}").performClick()
        assertEquals(AiProvider.OPENAI, fallbackPicked)
    }

    @Test
    fun cancelAiFreezesPartialStreamAndClearsAskingState() {
        val vm = mountOverlay { it.onQueryChanged("what is gravity?") }
        vm.startAiAnswerStream(
            query = "what is gravity?",
            provider = { AiProvider.GEMINI },
            stream = {
                flow {
                    emit(AiAnswerState.Asking(AiProvider.GEMINI, "what is gravity?"))
                    delay(10_000)
                }
            }
        )
        vm.awaitState("asking emitted") { vm.aiAnswerState.value is AiAnswerState.Asking }
        vm.cancelAi()
        assertNull(vm.aiAnswerState.value)
        assertNull(vm.uiState.value.aiAnswer)

        vm.startAiAnswerStream(
            query = "what is gravity?",
            provider = { AiProvider.GEMINI },
            stream = {
                flow {
                    emit(AiAnswerState.Answer(AiProvider.GEMINI, "what is gravity?", "Gravity attracts mass", done = false))
                    delay(10_000)
                }
            }
        )
        vm.awaitState("partial answer emitted") { vm.aiAnswerState.value is AiAnswerState.Answer }
        vm.cancelAi()
        val frozen = vm.aiAnswerState.value as AiAnswerState.Answer
        assertEquals("Gravity attracts mass", frozen.text)
        assertTrue(frozen.done)
        assertTrue(frozen.truncated)
    }

    @Test
    fun multiProviderFallbackSelectsAlternateConfiguredProviderAndAutoRetries() {
        assertEquals(
            AiProvider.OPENAI,
            nextFallbackAiProvider(
                failedProvider = AiProvider.GEMINI,
                problem = AiProblem.PROVIDER,
                tried = emptySet(),
                hasKey = { it == AiProvider.OPENAI }
            )
        )
        assertNull(
            nextFallbackAiProvider(
                failedProvider = AiProvider.GEMINI,
                problem = AiProblem.OFFLINE,
                tried = emptySet(),
                hasKey = { true }
            )
        )

        val vm = mountOverlay { it.onQueryChanged("explain osmosis") }
        vm.startAiAnswerStream(
            query = "explain osmosis",
            provider = { AiProvider.GEMINI },
            stream = {
                flow {
                    emit(AiAnswerState.Failed(AiProvider.GEMINI, "explain osmosis", AiProblem.PROVIDER))
                }
            },
            hasKey = { it == AiProvider.OPENAI },
            networkAllowed = { true },
            streamForFallback = { alt ->
                flow {
                    emit(AiAnswerState.Answer(alt, "explain osmosis", "Water moves across a membrane.", done = true))
                }
            }
        )
        vm.awaitState("fallback succeeded") { (vm.aiAnswerState.value as? AiAnswerState.Answer)?.done == true }
        val resolved = vm.aiAnswerState.value as AiAnswerState.Answer
        assertEquals(AiProvider.OPENAI, resolved.provider)
        assertEquals("Water moves across a membrane.", resolved.text)
    }

    // --- 6. Search bar cursor-anchor stability & Wave 5 layout / action helpers ---

    @Test
    fun searchBarLeadingAnchorIsInvariantAcrossEmptyAndTypedQueries() {
        assertEquals(
            leadingAnchorWidthDp(discover = true, hasQuery = false),
            leadingAnchorWidthDp(discover = true, hasQuery = true),
            0.001f
        )
        assertEquals(
            leadingAnchorWidthDp(discover = false, hasQuery = false),
            leadingAnchorWidthDp(discover = false, hasQuery = true),
            0.001f
        )
        // Standard 412dp Pixel width keeps >= MIN_FIELD_DP even with Discover + Mic + Clear + Settings.
        assertTrue(fieldRoomDp(barDp = 404f, discover = true, mic = true) >= MIN_FIELD_DP)
    }

    @Test
    fun bestMatchSegmentedShapesListDetailImeAndLiveAnswerNavWork() {
        val contact = ContactItem("Ana", "+1 555-0100", "content://contacts/1")
        assertEquals("Call", bestMatchActionLabel(contact, contactDirectCall = true))
        assertEquals("Open", bestMatchActionLabel(contact, contactDirectCall = false))

        val topShape = segmentedCardShape(index = 0, count = 3)
        val middleShape = segmentedCardShape(index = 1, count = 3)
        val bottomShape = segmentedCardShape(index = 2, count = 3)
        assertEquals(CornerSize(24.dp), topShape.topStart)
        assertEquals(CornerSize(4.dp), topShape.bottomStart)
        assertEquals(CornerSize(4.dp), middleShape.topStart)
        assertEquals(CornerSize(24.dp), bottomShape.bottomEnd)

        assertFalse(useListDetailLayout(windowWidthDp = 960f, windowHeightDp = 620f, imeHeightDp = 280f))
        assertTrue(useListDetailLayout(windowWidthDp = 960f, windowHeightDp = 800f, imeHeightDp = 280f))

        assertEquals("PDF document", formatFileMimeLabel("application/pdf"))
        assertEquals("PNG image", formatFileMimeLabel("image/png"))
        assertNull(formatFileMimeLabel("*/*"))

        assertEquals(AnswerAction.OpenWellbeing, liveAnswerAction(LiveAnswer.ScreenTime("screen time", ScreenTimeReport(60_000L, emptyList()))))
        assertEquals(AnswerAction.OpenUsageAccess, liveAnswerAction(LiveAnswer.ScreenTime("screen time", null)))
        assertEquals(AnswerAction.OpenWeather("weather"), liveAnswerAction(LiveAnswer.WeatherNeedsLocation("weather")))
    }
}
