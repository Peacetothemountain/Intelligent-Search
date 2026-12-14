package com.pixel.intelligentsearch.feature.gemini

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.app.TaskInfo
import android.app.role.RoleManager
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.provider.OpenableColumns
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.core.ai.AiAnswerState
import com.pixel.intelligentsearch.core.ai.AiAnswers
import com.pixel.intelligentsearch.core.ai.AiProvider
import com.pixel.intelligentsearch.core.ai.AiRequest
import com.pixel.intelligentsearch.core.ai.AiTransport
import com.pixel.intelligentsearch.core.ai.SoftwareAiKeys
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.put
import com.pixel.intelligentsearch.core.net.HttpsCall
import com.pixel.intelligentsearch.core.net.HttpsResponse
import com.pixel.intelligentsearch.core.security.AiKeyVault
import com.pixel.intelligentsearch.core.system.GoogleApps
import com.pixel.intelligentsearch.core.theme.IntelligentSearchTheme
import com.pixel.intelligentsearch.feature.widget.EXTRA_LAUNCH_GEMINI_LIVE
import com.pixel.intelligentsearch.feature.widget.getShortcutIntent
import com.pixel.intelligentsearch.screenshots.disableHandRolledAnimations
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowAppTask
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowSystemClock
import org.robolectric.shadows.ShadowToast
import java.io.File
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = HiltTestApplication::class, qualifiers = "w412dp-h915dp-xhdpi")
class GeminiOverlayWave6Test {

    @get:Rule(order = 0) val hilt = HiltAndroidRule(this)
    @get:Rule(order = 1) val compose = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        hilt.inject()
        disableHandRolledAnimations()
        ShadowSystemClock.advanceBy(Duration.ofMillis(250))
        GeminiOverlayHandoff.launchAssistOverride = null
        GeminiOverlayHandoff.launchAssistAvailableOverride = null
        Settings.Secure.putString(context.contentResolver, "assistant", null)
        SettingsManager.storedPrefs(context).edit().clear().commit()
        FakeAttachmentProvider.reset()
        ShadowToast.reset()
    }

    @After
    fun tearDown() {
        GeminiOverlayHandoff.launchAssistOverride = null
        GeminiOverlayHandoff.launchAssistAvailableOverride = null
        Settings.Secure.putString(context.contentResolver, "assistant", null)
        SettingsManager.storedPrefs(context).edit().clear().commit()
        setHoldsAssistantRole(false)
        FakeAttachmentProvider.reset()
        ShadowToast.reset()
    }

    @Test
    fun canLaunchFloatingLiveReflectsAssistantRoleNoneAndMethodAvailability() {
        GeminiOverlayHandoff.launchAssistOverride = { true }
        assertTrue(GeminiOverlayHandoff.canLaunchFloatingLive(context))

        setHoldsAssistantRole(true)
        assertFalse(
            "Floating Live must report unavailable when Intelligent Search holds ROLE_ASSISTANT",
            GeminiOverlayHandoff.canLaunchFloatingLive(context)
        )
        setHoldsAssistantRole(false)
        assertTrue(GeminiOverlayHandoff.canLaunchFloatingLive(context))

        Settings.Secure.putString(context.contentResolver, "assistant", "")
        assertFalse(
            "Floating Live must report unavailable when Digital assistant app is None",
            GeminiOverlayHandoff.canLaunchFloatingLive(context)
        )
        Settings.Secure.putString(context.contentResolver, "assistant", null)
        assertTrue(GeminiOverlayHandoff.canLaunchFloatingLive(context))

        GeminiOverlayHandoff.launchAssistAvailableOverride = false
        assertFalse(
            "Floating Live must report unavailable when SearchManager.launchAssist is missing",
            GeminiOverlayHandoff.canLaunchFloatingLive(context)
        )
    }

    @Test
    fun openGeminiLiveOrFallbackLaunchesGeminiAppWhenAssistantBlockedAndRespectsTor() {
        installGeminiLauncherActivity()
        val app = shadowOf(context as Application)
        while (app.nextStartedActivity != null) {
            // Drain prior intents
        }

        setHoldsAssistantRole(true)
        assertFalse(GeminiOverlayHandoff.openGeminiLive(context))
        assertTrue(GeminiOverlayHandoff.openGeminiLiveOrFallback(context))

        val started = app.nextStartedActivity
        assertNotNull("Fallback must launch Gemini app directly when assistant is blocked", started)
        assertEquals(GoogleApps.GEMINI_APP, started.`package` ?: started.component?.packageName)

        // Under Tor, Live fallback stays blocked and launches nothing outside Tor.
        SettingsManager.storedPrefs(context).edit().put(SettingsManager.SEARCH_ENGINE, "Tor Project").commit()
        assertFalse(GeminiOverlayHandoff.openGeminiLiveOrFallback(context))
        assertNull(app.nextStartedActivity)
    }

    @Test
    fun widgetLiveShortcutFallsBackGracefullyWhenFloatingLiveUnavailable() {
        setHoldsAssistantRole(true)

        // Without Gemini app installed: falls back cleanly to Gemini overlay in Voice mode.
        val voiceFallback = getShortcutIntent(context, "Live")
        assertEquals(GeminiOverlayActivity::class.java.name, voiceFallback.component?.className)
        assertTrue(voiceFallback.getBooleanExtra(GeminiOverlayActivity.EXTRA_START_VOICE, false))
        assertFalse(voiceFallback.getBooleanExtra(EXTRA_LAUNCH_GEMINI_LIVE, false))

        // With Gemini app installed: opens Gemini app directly instead of dead Live assist.
        installGeminiLauncherActivity()
        val appFallback = getShortcutIntent(context, "Live")
        assertEquals(GoogleApps.GEMINI_APP, appFallback.`package` ?: appFallback.component?.packageName)
        assertFalse(appFallback.getBooleanExtra(EXTRA_LAUNCH_GEMINI_LIVE, false))

        // Under Tor: never launches Gemini app directly.
        SettingsManager.storedPrefs(context).edit().put(SettingsManager.SEARCH_ENGINE, "Tor Project").commit()
        val torFallback = getShortcutIntent(context, "Live")
        assertNotEquals(GoogleApps.GEMINI_APP, torFallback.`package`)
        assertNotEquals(GoogleApps.GEMINI_APP, torFallback.component?.packageName)
    }

    @Test
    fun overlayControlsAdaptWhenFloatingLiveIsUnavailableWithoutDeadButtons() {
        var mode by mutableStateOf(GeminiOverlayMode.Pill)
        var screenShared = 0
        var cameraOpened = 0
        var liveOpened = 0

        compose.setContent {
            IntelligentSearchTheme(darkTheme = true) {
                GeminiOverlayScreen(
                    mode = mode,
                    isListening = mode == GeminiOverlayMode.VoiceBar,
                    voiceLevel = { 0f },
                    liveTranscript = "",
                    promptText = "",
                    attachment = null,
                    answerState = null,
                    statusMessage = null,
                    closing = false,
                    rippleTrigger = 1,
                    onPromptChange = {},
                    onSubmitPrompt = {},
                    onOpenAskBar = { mode = GeminiOverlayMode.AskBar },
                    onOpenAttachSheet = { mode = GeminiOverlayMode.AttachSheet },
                    onCloseAttachSheet = { mode = GeminiOverlayMode.Pill },
                    onToggleMic = { mode = GeminiOverlayMode.VoiceBar },
                    onPickPhoto = {},
                    onOpenCamera = { cameraOpened++ },
                    onPickFile = {},
                    onOpenDrive = {},
                    onOpenMap = {},
                    onSelectTool = {},
                    onClearAttachment = {},
                    onShareScreen = { screenShared++ },
                    onOpenGeminiLive = { liveOpened++ },
                    onCopyAnswer = {},
                    onContinueInGemini = {},
                    onDismiss = {},
                    floatingLiveAvailable = false
                )
            }
        }

        // Pill [↑] adapts to Google Lens and routes to onOpenCamera.
        compose.onNodeWithContentDescription("Search with Google Lens")
            .assertIsDisplayed()
            .performClick()
        assertEquals(1, cameraOpened)
        assertEquals(0, screenShared)

        // AttachSheet omits unavailable Screen tile without creating a duplicate Lens tile; Camera still works.
        ShadowSystemClock.advanceBy(Duration.ofMillis(250))
        compose.onNodeWithTag(GEMINI_OVERLAY_ADD_TAG).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Screen").assertDoesNotExist()
        compose.onNodeWithText("Lens").assertDoesNotExist()
        ShadowSystemClock.advanceBy(Duration.ofMillis(250))
        compose.onNodeWithText("Camera").assertIsDisplayed().performClick()
        assertEquals(2, cameraOpened)

        // AskBar hides "Share screen with Live" chip and re-labels end-cap to "Open Gemini".
        mode = GeminiOverlayMode.AskBar
        compose.waitForIdle()
        compose.onNodeWithTag(GEMINI_OVERLAY_SHARE_LIVE_CHIP_TAG).assertDoesNotExist()
        ShadowSystemClock.advanceBy(Duration.ofMillis(250))
        compose.onNodeWithContentDescription("Open Gemini")
            .assertIsDisplayed()
            .performClick()
        assertEquals(1, liveOpened)

        // VoiceBar also hides "Share screen with Live" chip and preserves "Open Gemini" fallback.
        mode = GeminiOverlayMode.VoiceBar
        compose.waitForIdle()
        compose.onNodeWithTag(GEMINI_OVERLAY_SHARE_LIVE_CHIP_TAG).assertDoesNotExist()
        ShadowSystemClock.advanceBy(Duration.ofMillis(250))
        compose.onNodeWithContentDescription("Open Gemini")
            .assertIsDisplayed()
            .performClick()
        assertEquals(2, liveOpened)
    }

    @Test
    fun activityLiveFallbackNeverShowsDeadErrorToastWhenHoldingAssistantRole() {
        installGeminiLauncherActivity()
        setHoldsAssistantRole(true)
        val app = shadowOf(context as Application)
        while (app.nextStartedActivity != null) {
            // Drain prior intents
        }
        ShadowToast.reset()

        Robolectric.buildActivity(GeminiOverlayActivity::class.java).use { controller ->
            controller.setup()
            compose.waitForIdle()
            ShadowSystemClock.advanceBy(Duration.ofMillis(250))
            compose.onNodeWithTag(GEMINI_OVERLAY_ORB_TAG).performClick()
            compose.waitForIdle()
            compose.onNodeWithTag(GEMINI_OVERLAY_SHARE_LIVE_CHIP_TAG).assertDoesNotExist()
            ShadowSystemClock.advanceBy(Duration.ofMillis(250))
            compose.onNodeWithContentDescription("Open Gemini").performClick()
            ShadowLooper.idleMainLooper(200, TimeUnit.MILLISECONDS)
            compose.waitForIdle()

            val started = shadowOf(controller.get()).nextStartedActivity ?: app.nextStartedActivity
            assertNotNull("Expected Gemini app fallback launch", started)
            assertEquals(GoogleApps.GEMINI_APP, started.`package` ?: started.component?.packageName)
            assertNull("Must never show dead Gemini Live toast", ShadowToast.getTextOfLatestToast())
        }
    }

    @Test
    fun multiProviderInlineAnswersDispatchForClaudeOpenAiAndGeminiWhileRespectingNetworkPolicy() {
        val settings = SettingsManager(context)
        val vault = AiKeyVault(context, SoftwareAiKeys())
        val transport = RecordingAiTransport()
        val fakeAnswers = AiAnswers(settings, vault, transport)

        vault.save(AiProvider.ANTHROPIC, "sk-ant-test-key-0123456789")
        vault.save(AiProvider.OPENAI, "sk-openai-test-key-0123456789")
        vault.save(AiProvider.GEMINI, "AIza-gemini-test-key-0123456789")
        settings.prefs.edit()
            .put(SettingsManager.AI_ANSWERS_ENABLED, true)
            .put(SettingsManager.SEARCH_WEB, true)
            .put(SettingsManager.SEARCH_ENGINE, "Google")
            .commit()

        for (provider in listOf(AiProvider.ANTHROPIC, AiProvider.OPENAI, AiProvider.GEMINI)) {
            settings.prefs.edit().put(SettingsManager.AI_PROVIDER, provider.id).commit()
            assertTrue(
                "Inline streaming must be unlocked for ${provider.displayName}",
                GeminiOverlayActivity.shouldStreamInlineAnswer("What is Kotlin?", settings.prefs, fakeAnswers)
            )
        }

        // Creation tools still route to the Gemini app.
        assertFalse(
            GeminiOverlayActivity.shouldStreamInlineAnswer("Create an image of a sunset", settings.prefs, fakeAnswers)
        )

        // Web-Off blocks inline streaming.
        settings.prefs.edit().put(SettingsManager.SEARCH_WEB, false).commit()
        assertFalse(
            GeminiOverlayActivity.shouldStreamInlineAnswer("What is Kotlin?", settings.prefs, fakeAnswers)
        )

        // Tor blocks inline streaming.
        settings.prefs.edit()
            .put(SettingsManager.SEARCH_WEB, true)
            .put(SettingsManager.SEARCH_ENGINE, "Tor Project")
            .commit()
        assertFalse(
            GeminiOverlayActivity.shouldStreamInlineAnswer("What is Kotlin?", settings.prefs, fakeAnswers)
        )

        // End-to-end streaming through GeminiOverlayActivity for Claude (Anthropic).
        settings.prefs.edit()
            .put(SettingsManager.SEARCH_ENGINE, "Google")
            .put(SettingsManager.SEARCH_WEB, true)
            .put(SettingsManager.AI_PROVIDER, AiProvider.ANTHROPIC.id)
            .commit()
        transport.lines = listOf(
            """data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"Claude inline answer."}}""",
            """data: {"type":"message_delta","delta":{"stop_reason":"end_turn"}}"""
        )

        Robolectric.buildActivity(GeminiOverlayActivity::class.java).use { controller ->
            controller.setup()
            controller.get().aiAnswersLazy = dagger.Lazy { fakeAnswers }
            compose.waitForIdle()
            ShadowSystemClock.advanceBy(Duration.ofMillis(250))
            compose.onNodeWithTag(GEMINI_OVERLAY_ORB_TAG).performClick()
            compose.waitForIdle()
            compose.onNode(hasSetTextAction()).performTextInput("What is Kotlin?")
            compose.waitForIdle()
            ShadowSystemClock.advanceBy(Duration.ofMillis(250))
            compose.onNodeWithContentDescription("Send to Gemini").performClick()

            compose.waitUntil(5_000) {
                ShadowLooper.idleMainLooper()
                compose.onAllNodesWithText("Claude inline answer.").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Claude inline answer.").assertIsDisplayed()
            compose.onNodeWithText("Open in Claude").assertIsDisplayed()
            assertEquals(1, transport.requests.size)
            assertTrue(transport.requests.single().url.contains("anthropic.com"))
            assertNull(shadowOf(controller.get()).nextStartedActivity)
        }

        // End-to-end streaming for OpenAI (ChatGPT).
        transport.requests.clear()
        settings.prefs.edit().put(SettingsManager.AI_PROVIDER, AiProvider.OPENAI.id).commit()
        transport.lines = listOf(
            """data: {"choices":[{"delta":{"content":"ChatGPT inline answer."},"finish_reason":"stop"}]}"""
        )

        Robolectric.buildActivity(GeminiOverlayActivity::class.java).use { controller ->
            controller.setup()
            controller.get().aiAnswersLazy = dagger.Lazy { fakeAnswers }
            compose.waitForIdle()
            ShadowSystemClock.advanceBy(Duration.ofMillis(250))
            compose.onNodeWithTag(GEMINI_OVERLAY_ORB_TAG).performClick()
            compose.waitForIdle()
            compose.onNode(hasSetTextAction()).performTextInput("Explain coroutines?")
            compose.waitForIdle()
            ShadowSystemClock.advanceBy(Duration.ofMillis(250))
            compose.onNodeWithContentDescription("Send to Gemini").performClick()

            compose.waitUntil(5_000) {
                ShadowLooper.idleMainLooper()
                compose.onAllNodesWithText("ChatGPT inline answer.").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("ChatGPT inline answer.").assertIsDisplayed()
            compose.onNodeWithText("Open in ChatGPT").assertIsDisplayed()
            assertEquals(1, transport.requests.size)
            assertTrue(transport.requests.single().url.contains("openai.com"))
            assertNull(shadowOf(controller.get()).nextStartedActivity)
        }

        // End-to-end streaming for Gemini.
        transport.requests.clear()
        settings.prefs.edit().put(SettingsManager.AI_PROVIDER, AiProvider.GEMINI.id).commit()
        transport.lines = listOf(
            """data: {"candidates":[{"content":{"parts":[{"text":"Gemini inline answer."}]},"finishReason":"STOP"}]}"""
        )

        Robolectric.buildActivity(GeminiOverlayActivity::class.java).use { controller ->
            controller.setup()
            controller.get().aiAnswersLazy = dagger.Lazy { fakeAnswers }
            compose.waitForIdle()
            ShadowSystemClock.advanceBy(Duration.ofMillis(250))
            compose.onNodeWithTag(GEMINI_OVERLAY_ORB_TAG).performClick()
            compose.waitForIdle()
            compose.onNode(hasSetTextAction()).performTextInput("Explain AGSL?")
            compose.waitForIdle()
            ShadowSystemClock.advanceBy(Duration.ofMillis(250))
            compose.onNodeWithContentDescription("Send to Gemini").performClick()

            compose.waitUntil(5_000) {
                ShadowLooper.idleMainLooper()
                compose.onAllNodesWithText("Gemini inline answer.").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Gemini inline answer.").assertIsDisplayed()
            compose.onNodeWithText("Open in Gemini").assertIsDisplayed()
            assertEquals(1, transport.requests.size)
            assertTrue(transport.requests.single().url.contains("generativelanguage.googleapis.com"))
            assertNull(shadowOf(controller.get()).nextStartedActivity)
        }
    }

    @Test
    fun inlineAnswerRendersMarkdownCodeBlocksAndExpandCollapseToggle() {
        var copiedText: String? = null
        val longMarkdown = buildString {
            appendLine("**Key Highlights**")
            appendLine("- Uses `Dispatchers.IO` off the main thread")
            appendLine("- Renders fenced code blocks cleanly")
            appendLine()
            appendLine("```kotlin")
            appendLine("fun greet(): String = \"Hello\"")
            appendLine("```")
            appendLine()
            append("Additional context ".repeat(20))
        }

        compose.setContent {
            IntelligentSearchTheme(darkTheme = true) {
                GeminiOverlayScreen(
                    mode = GeminiOverlayMode.AskBar,
                    isListening = false,
                    voiceLevel = { 0f },
                    liveTranscript = "",
                    promptText = "",
                    attachment = null,
                    answerState = AiAnswerState.Answer(
                        provider = AiProvider.ANTHROPIC,
                        question = "Show Kotlin sample",
                        text = longMarkdown,
                        done = true
                    ),
                    statusMessage = null,
                    closing = false,
                    rippleTrigger = 1,
                    onPromptChange = {},
                    onSubmitPrompt = {},
                    onOpenAskBar = {},
                    onOpenAttachSheet = {},
                    onCloseAttachSheet = {},
                    onToggleMic = {},
                    onPickPhoto = {},
                    onOpenCamera = {},
                    onPickFile = {},
                    onOpenDrive = {},
                    onOpenMap = {},
                    onSelectTool = {},
                    onClearAttachment = {},
                    onShareScreen = {},
                    onCopyAnswer = { copiedText = it },
                    onContinueInGemini = {},
                    onDismiss = {}
                )
            }
        }

        // Expand / Collapse toggle expands the long inline answer container and renders Markdown code blocks cleanly.
        compose.onNodeWithTag(GEMINI_ANSWER_EXPAND_TAG).assertIsDisplayed()
        compose.onNodeWithText("Expand").assertIsDisplayed().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Collapse").assertIsDisplayed()

        compose.onNodeWithTag(GEMINI_ANSWER_CODE_BLOCK_TAG).assertIsDisplayed()
        compose.onNodeWithText("kotlin").assertIsDisplayed()
        compose.onNodeWithText("fun greet(): String = \"Hello\"").assertIsDisplayed()
        compose.onNodeWithContentDescription("Copy code").performClick()
        assertEquals("fun greet(): String = \"Hello\"", copiedText)

        compose.onNodeWithText("Collapse").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Expand").assertIsDisplayed()
    }

    @Test
    fun stagedPhotoAttachmentDecodesAndRendersSampledImageBitmapThumbnail() {
        Robolectric.setupContentProvider(FakeAttachmentProvider::class.java, FakeAttachmentProvider.AUTHORITY)
        val tempPhoto = File(context.cacheDir, "wave6_gemini_thumb_test.png")
        try {
            tempPhoto.outputStream().use { out ->
                val src = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.MAGENTA) }
                src.compress(Bitmap.CompressFormat.PNG, 100, out)
                src.recycle()
            }
            FakeAttachmentProvider.backingFile = tempPhoto
            val uri = "content://${FakeAttachmentProvider.AUTHORITY}/photo.png".toUri()

            val sampled = decodeAttachmentThumbnail(context, uri, targetPx = 48)
            assertNotNull("Expected sampled bitmap thumbnail for photo attachment", sampled)
            assertTrue("Expected bitmap to be downsampled below source size", sampled!!.width <= 64 && sampled.height <= 64)

            compose.setContent {
                IntelligentSearchTheme(darkTheme = true) {
                    GeminiOverlayScreen(
                        mode = GeminiOverlayMode.AskBar,
                        isListening = false,
                        voiceLevel = { 0f },
                        liveTranscript = "",
                        promptText = "",
                        attachment = GeminiAttachment(uri = uri, label = "photo.png", mimeType = "image/png"),
                        answerState = null,
                        statusMessage = null,
                        closing = false,
                        rippleTrigger = 1,
                        onPromptChange = {},
                        onSubmitPrompt = {},
                        onOpenAskBar = {},
                        onOpenAttachSheet = {},
                        onCloseAttachSheet = {},
                        onToggleMic = {},
                        onPickPhoto = {},
                        onOpenCamera = {},
                        onPickFile = {},
                        onOpenDrive = {},
                        onOpenMap = {},
                        onSelectTool = {},
                        onClearAttachment = {},
                        onShareScreen = {},
                        onCopyAnswer = {},
                        onContinueInGemini = {},
                        onDismiss = {}
                    )
                }
            }

            compose.waitUntil(5_000) {
                ShadowLooper.idleMainLooper()
                compose.onAllNodesWithTag(GEMINI_ATTACHMENT_THUMBNAIL_TAG, useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag(GEMINI_ATTACHMENT_THUMBNAIL_TAG, useUnmergedTree = true).assertIsDisplayed()
        } finally {
            tempPhoto.delete()
        }
    }

    @Test
    fun voiceEndOfSpeechSubmitDelayIs1500Ms() {
        assertEquals(1_500L, GeminiOverlayActivity.VOICE_END_OF_SPEECH_SUBMIT_MS)
    }

    @Test
    fun attachmentMimeResolvesSynchronouslyAndAwaitsPendingJobBeforeSubmitHandoff() {
        Robolectric.setupContentProvider(FakeAttachmentProvider::class.java, FakeAttachmentProvider.AUTHORITY)
        installGeminiImageShareActivity()
        val uri = "content://${FakeAttachmentProvider.AUTHORITY}/1".toUri()

        // Case 1: synchronous contentResolver.getType(uri) populates MIME immediately before submit.
        FakeAttachmentProvider.reset()
        FakeAttachmentProvider.delayFirstGetType = false
        FakeAttachmentProvider.resolvedMimeType = "image/jpeg"

        Robolectric.buildActivity(GeminiOverlayActivity::class.java).use { controller ->
            controller.setup()
            val activity = controller.get()
            activity.stageAttachment(uri)
            activity.submitPrompt()
            ShadowLooper.idleMainLooper()

            val started = shadowOf(activity).nextStartedActivity
            assertNotNull("Expected direct Gemini attachment share intent", started)
            assertEquals(Intent.ACTION_SEND, started.action)
            assertEquals(GoogleApps.GEMINI_APP, started.`package`)
            assertEquals("image/jpeg", started.type)
        }

        // Case 2: async MIME race — submitPrompt awaits pending attachmentJob before invoking attachmentIntent.
        FakeAttachmentProvider.reset()
        FakeAttachmentProvider.delayFirstGetType = true
        FakeAttachmentProvider.resolvedMimeType = "image/jpeg"
        val queryStarted = CountDownLatch(1)
        val releaseQuery = CountDownLatch(1)
        FakeAttachmentProvider.queryStartedLatch = queryStarted
        FakeAttachmentProvider.queryReleaseLatch = releaseQuery

        Robolectric.buildActivity(GeminiOverlayActivity::class.java).use { controller ->
            controller.setup()
            val activity = controller.get()
            activity.stageAttachment(uri)
            assertTrue("Expected IO attachment resolver to start", queryStarted.await(2, TimeUnit.SECONDS))

            // Tap Send while attachmentJob is still in flight and MIME is null.
            activity.submitPrompt()
            ShadowLooper.idleMainLooper()
            assertNull("Must wait for attachmentJob rather than sending */* chooser", shadowOf(activity).nextStartedActivity)

            releaseQuery.countDown()
            val deadline = System.currentTimeMillis() + 3_000L
            var started: Intent? = null
            while (started == null && System.currentTimeMillis() < deadline) {
                ShadowLooper.idleMainLooper()
                started = shadowOf(activity).nextStartedActivity
                if (started == null) Thread.sleep(10)
            }
            assertNotNull("Expected direct Gemini attachment share intent after job completes", started)
            assertEquals(Intent.ACTION_SEND, started!!.action)
            assertEquals(GoogleApps.GEMINI_APP, started.`package`)
            assertEquals("image/jpeg", started.type)
        }
    }

    @Test
    fun copyToClipboardSuppressesDuplicateToastOnApi33Plus() {
        ShadowToast.reset()
        Robolectric.buildActivity(GeminiOverlayActivity::class.java).use { controller ->
            controller.setup()
            val activity = controller.get()
            activity.copyToClipboard("Copied answer on API 34")
            ShadowLooper.idleMainLooper()

            val clip = context.getSystemService(ClipboardManager::class.java)?.primaryClip
            assertEquals("Copied answer on API 34", clip?.getItemAt(0)?.text?.toString())
            assertNull(
                "Android 13+ already shows a system clipboard confirmation; app toast must be suppressed",
                ShadowToast.getTextOfLatestToast()
            )
        }
    }

    @Test
    @Config(sdk = [32], application = HiltTestApplication::class, qualifiers = "w412dp-h915dp-xhdpi")
    fun copyToClipboardShowsToastBeforeApi33() {
        shadowOf(context as Application).grantPermissions("${context.packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
        ShadowToast.reset()
        Robolectric.buildActivity(GeminiOverlayActivity::class.java).use { controller ->
            controller.setup()
            val activity = controller.get()
            activity.copyToClipboard("Copied answer on API 32")
            ShadowLooper.idleMainLooper()

            val clip = context.getSystemService(ClipboardManager::class.java)?.primaryClip
            assertEquals("Copied answer on API 32", clip?.getItemAt(0)?.text?.toString())
            assertEquals("Copied to clipboard.", ShadowToast.getTextOfLatestToast())
        }
    }

    @Test
    fun awaitingPickerWatchdogClosesStrandedOverlayWhenUserLeavesOrTimeoutExpires() {
        // Case 1: Picker is in overlay's task; user leaves via Home -> watchdog closes promptly.
        Robolectric.buildActivity(GeminiOverlayActivity::class.java).use { controller ->
            controller.setup()
            val activity = controller.get()
            compose.waitForIdle()
            ShadowSystemClock.advanceBy(Duration.ofMillis(250))
            compose.onNodeWithTag(GEMINI_OVERLAY_ADD_TAG).performClick()
            compose.waitForIdle()
            ShadowSystemClock.advanceBy(Duration.ofMillis(250))
            compose.onNodeWithText("Photos").performClick()
            compose.waitForIdle()

            val picker = ComponentName("com.android.providers.media", "com.android.providers.media.photopicker.PhotoPickerActivity")
            overlayTask(activity, top = picker, onScreen = true)
            controller.pause().stop()

            ShadowLooper.idleMainLooper(3, TimeUnit.SECONDS)
            assertFalse("Overlay must wait while photo picker is on screen", activity.isFinishing)

            // Screen off over picker does not close the waiting overlay.
            overlayTask(activity, top = picker, onScreen = false)
            shadowOf(context.getSystemService(PowerManager::class.java)).turnScreenOn(false)
            ShadowLooper.idleMainLooper(3, TimeUnit.SECONDS)
            assertFalse("Screen turning off is not leaving the picker", activity.isFinishing)

            // User goes Home with screen on -> watchdog finishes stranded task.
            shadowOf(context.getSystemService(PowerManager::class.java)).turnScreenOn(true)
            ShadowLooper.idleMainLooper(3, TimeUnit.SECONDS)
            assertTrue("Leaving picker via Home must finish stranded overlay task", activity.isFinishing)
        }

        // Case 2: Picker runs in its own task (topActivity == overlay, isVisible == false) -> bounded give-up expiry.
        Robolectric.buildActivity(GeminiOverlayActivity::class.java).use { controller ->
            controller.setup()
            val activity = controller.get()
            compose.waitForIdle()
            ShadowSystemClock.advanceBy(Duration.ofMillis(250))
            compose.onNodeWithTag(GEMINI_OVERLAY_ADD_TAG).performClick()
            compose.waitForIdle()
            ShadowSystemClock.advanceBy(Duration.ofMillis(250))
            compose.onNodeWithText("Files").performClick()
            compose.waitForIdle()

            overlayTask(activity, top = activity.componentName, onScreen = false)
            controller.pause().stop()

            ShadowLooper.idleMainLooper(1, TimeUnit.MINUTES)
            assertFalse("Overlay must still wait within bounded picker window", activity.isFinishing)

            ShadowLooper.idleMainLooper(2, TimeUnit.MINUTES)
            assertTrue("Bounded watchdog must expire and finish overlay after WAIT_GIVE_UP_MS", activity.isFinishing)
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun shaderPoolHasCapacityAtLeast7AndIdleRetentionAtLeast4() {
        assertTrue(
            "Bar plate shader pool must hold >= 7 concurrent Pill+Bar morph plates",
            GeminiShaderCache.MAX_BAR_PLATE_POOL >= 7
        )
        assertTrue(
            "Idle retention must keep >= 4 warm bar plates across routine dismissals",
            GeminiShaderCache.IDLE_BAR_PLATE_RETENTION >= 4
        )

        var created = 0
        val pool = BoundedShaderPool(
            maxPoolSize = GeminiShaderCache.MAX_BAR_PLATE_POOL,
            idleRetention = GeminiShaderCache.IDLE_BAR_PLATE_RETENTION
        ) {
            "bar-plate-${++created}"
        }

        val morphBatch = List(7) { requireNotNull(pool.acquire()) }
        assertEquals(7, created)
        morphBatch.forEach { pool.release(it) }
        assertEquals("All 7 morph plates must fit in pool without eviction", 7, pool.availableCountForTest())

        val reusedBatch = List(7) { requireNotNull(pool.acquire()) }
        assertEquals("Reacquiring 7 plates must not trigger recompilation", 7, created)
        reusedBatch.forEach { pool.release(it) }

        pool.trimIdle()
        assertEquals(GeminiShaderCache.IDLE_BAR_PLATE_RETENTION, pool.availableCountForTest())
        assertTrue(pool.availableCountForTest() >= 4)
    }

    private fun setHoldsAssistantRole(holds: Boolean) {
        val roleManager = context.getSystemService(RoleManager::class.java) ?: return
        @Suppress("DEPRECATION")
        if (holds) {
            shadowOf(roleManager).addHeldRole(RoleManager.ROLE_ASSISTANT)
        } else if (roleManager.isRoleHeld(RoleManager.ROLE_ASSISTANT)) {
            shadowOf(roleManager).removeHeldRole(RoleManager.ROLE_ASSISTANT)
        }
    }

    private fun installGeminiLauncherActivity() {
        val bardEntry = ComponentName(
            GoogleApps.GEMINI_APP,
            "com.google.android.apps.bard.shellapp.BardEntryPointActivity"
        )
        shadowOf(context.packageManager).apply {
            addActivityIfNotPresent(bardEntry)
            addIntentFilterForActivity(
                bardEntry,
                IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) }
            )
            getInternalMutablePackageInfo(GoogleApps.GEMINI_APP)?.activities?.forEach { it.exported = true }
        }
    }

    private fun installGeminiImageShareActivity() {
        val geminiShare = ComponentName(GoogleApps.GEMINI_APP, "${GoogleApps.GEMINI_APP}.ShareActivity")
        shadowOf(context.packageManager).apply {
            addActivityIfNotPresent(geminiShare)
            addIntentFilterForActivity(
                geminiShare,
                IntentFilter(Intent.ACTION_SEND).apply {
                    addCategory(Intent.CATEGORY_DEFAULT)
                    addDataType("image/*")
                }
            )
            getInternalMutablePackageInfo(GoogleApps.GEMINI_APP)?.activities?.forEach { it.exported = true }
        }
    }

    private fun overlayTask(activity: Activity, top: ComponentName, onScreen: Boolean) {
        val info = ActivityManager.RecentTaskInfo().apply {
            taskId = activity.taskId
            topActivity = top
        }
        TaskInfo::class.java.getDeclaredField("isVisible").apply { isAccessible = true }.setBoolean(info, onScreen)
        val task = ShadowAppTask.newInstance()
        Shadow.extract<ShadowAppTask>(task).setTaskInfo(info)
        shadowOf(context.getSystemService(ActivityManager::class.java)).setAppTasks(listOf(task))
    }

    private class RecordingAiTransport : AiTransport {
        val requests = mutableListOf<AiRequest>()
        var lines: List<String> = emptyList()

        override fun post(request: AiRequest, call: HttpsCall, onLine: (String) -> Unit): HttpsResponse {
            requests += request
            lines.forEach(onLine)
            return HttpsResponse(200, "")
        }
    }

    class FakeAttachmentProvider : ContentProvider() {
        override fun onCreate(): Boolean = true

        override fun getType(uri: Uri): String? {
            val count = getTypeCalls.incrementAndGet()
            return if (delayFirstGetType && count == 1) null else resolvedMimeType
        }

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): Cursor {
            queryStartedLatch?.countDown()
            queryReleaseLatch?.await(2, TimeUnit.SECONDS)
            return MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME)).apply {
                addRow(arrayOf(resolvedDisplayName))
            }
        }

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? =
            backingFile?.takeIf { it.exists() }?.let {
                ParcelFileDescriptor.open(it, ParcelFileDescriptor.MODE_READ_ONLY)
            }

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

        companion object {
            const val AUTHORITY = "com.pixel.intelligentsearch.test.gemini.attachment"
            val getTypeCalls = AtomicInteger(0)
            @Volatile var delayFirstGetType = false
            @Volatile var resolvedMimeType: String? = "image/jpeg"
            @Volatile var resolvedDisplayName: String = "photo.jpg"
            @Volatile var queryStartedLatch: CountDownLatch? = null
            @Volatile var queryReleaseLatch: CountDownLatch? = null
            @Volatile var backingFile: File? = null

            fun reset() {
                getTypeCalls.set(0)
                delayFirstGetType = false
                resolvedMimeType = "image/jpeg"
                resolvedDisplayName = "photo.jpg"
                queryStartedLatch = null
                queryReleaseLatch = null
                backingFile = null
            }
        }
    }
}
