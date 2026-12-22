package com.pixel.intelligentsearch.feature.gemini

import android.Manifest
import android.app.Application
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.core.ai.AiAnswerState
import com.pixel.intelligentsearch.core.ai.AiProvider
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.put
import com.pixel.intelligentsearch.core.security.NetworkPolicy
import com.pixel.intelligentsearch.core.security.SafeWebLaunch
import com.pixel.intelligentsearch.core.system.GoogleApps
import com.pixel.intelligentsearch.core.theme.IntelligentSearchTheme
import com.pixel.intelligentsearch.feature.widget.LaunchAnimationSink
import com.pixel.intelligentsearch.feature.widget.SearchWidgetProvider
import com.pixel.intelligentsearch.feature.widget.WidgetActivity
import com.pixel.intelligentsearch.feature.widget.WidgetLaunchReceiver
import com.pixel.intelligentsearch.feature.widget.getGeminiSearchIntent
import com.pixel.intelligentsearch.feature.widget.getShortcutIntent
import com.pixel.intelligentsearch.feature.widget.getVoiceActionIntent
import com.pixel.intelligentsearch.installActivityFor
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
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowToast

/**
 * Verifies the Material You Gemini floating pill overlay (`1927.png`), official Gemini Voice bar (`1931.png`),
 * official "Ask Gemini" bar (`1929.png`), and official `+` attachment & tools bottom sheet (`1930.png`).
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = HiltTestApplication::class, qualifiers = "w412dp-h915dp-xhdpi")
class GeminiOverlayTest {

    @get:Rule(order = 0) val hilt = HiltAndroidRule(this)
    @get:Rule(order = 1) val compose = createComposeRule()

    @Before
    fun setUp() {
        hilt.inject()
        disableHandRolledAnimations()
        GeminiOverlayHandoff.launchAssistOverride = null
        GeminiOverlayHandoff.launchAssistAvailableOverride = null
        Settings.Secure.putString(context.contentResolver, "assistant", null)
    }

    @After
    fun tearDown() {
        GeminiOverlayHandoff.launchAssistOverride = null
        GeminiOverlayHandoff.launchAssistAvailableOverride = null
        Settings.Secure.putString(context.contentResolver, "assistant", null)
    }

    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun agslShaderCompilesCleanly() {
        val starShader = android.graphics.RuntimeShader(AGSL_GEMINI_STAR_WAVE)
        assertTrue(starShader.javaClass.name.contains("RuntimeShader"))
        val orbShader = android.graphics.RuntimeShader(AGSL_GEMINI_GLOWING_ORB)
        assertTrue(orbShader.javaClass.name.contains("RuntimeShader"))
        val edgeShader = android.graphics.RuntimeShader(AGSL_GEMINI_OPENING_EDGE_WAVE)
        assertTrue(edgeShader.javaClass.name.contains("RuntimeShader"))
        val barPlateShader = android.graphics.RuntimeShader(AGSL_OFFICIAL_GEMINI_BAR_PLATE)
        assertTrue(barPlateShader.javaClass.name.contains("RuntimeShader"))

        // Bubble sparkle animation starts and finishes on the exact same 0..OPENING_WAVE_SECONDS timeline.
        assertEquals(0f, geminiBubbleOpeningEnvelope(0f), 1e-4f)
        assertTrue(geminiBubbleOpeningEnvelope(0.45f) > 0.99f)
        assertEquals(0f, geminiBubbleOpeningEnvelope(OPENING_WAVE_SECONDS), 1e-4f)
    }

    @Test
    fun searchWidgetActionOpensNewGeminiOverlayWhileAssistantKeepsCornerSwipe() {
        val searchIntent = getGeminiSearchIntent(context)
        assertEquals(GeminiOverlayActivity::class.java.name, searchIntent.component?.className)
        assertEquals("com.pixel.intelligentsearch.OPEN_GEMINI_PILL_OVERLAY", searchIntent.action)
        assertTrue(searchIntent.flags and Intent.FLAG_ACTIVITY_NO_ANIMATION != 0)
        assertEquals(GeminiOverlayActivity::class.java.name, getShortcutIntent(context, "Search").component?.className)

        val assistantIntent = getVoiceActionIntent(context)
        assertEquals(WidgetActivity::class.java.name, assistantIntent.component?.className)
        assertEquals("com.pixel.intelligentsearch.LAUNCH_GEMINI_OVERLAY", assistantIntent.action)
        assertEquals(WidgetActivity::class.java.name, getShortcutIntent(context, "Assistant").component?.className)

        val liveIntent = getShortcutIntent(context, "Live")
        assertEquals(WidgetActivity::class.java.name, liveIntent.component?.className)
        assertEquals("com.pixel.intelligentsearch.LAUNCH_GEMINI_OVERLAY", liveIntent.action)
        assertTrue(
            "Widget Live shortcut must request official floating Gemini Live overlay",
            liveIntent.getBooleanExtra(com.pixel.intelligentsearch.feature.widget.EXTRA_LAUNCH_GEMINI_LIVE, false)
        )
    }

    @Test
    fun geminiOverlayActivityOpensTranslucentWithoutWallpaper() {
        val info = context.packageManager.getActivityInfo(
            ComponentName(context, GeminiOverlayActivity::class.java),
            PackageManager.GET_META_DATA
        )
        val theme = context.resources.newTheme().apply { applyStyle(info.themeResource, true) }
        val attrs = theme.obtainStyledAttributes(intArrayOf(android.R.attr.windowIsTranslucent, android.R.attr.windowShowWallpaper))
        try {
            assertTrue("Overlay must stay translucent so the screen underneath remains visible", attrs.getBoolean(0, false))
            assertFalse("Overlay must not show wallpaper directly or Android treats it as opaque", attrs.getBoolean(1, false))
        } finally {
            attrs.recycle()
        }
    }

    @Test
    fun pixelLauncherBroadcastReceiverLaunchesGeminiOverlayWithZeroMotionAndSink() {
        val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        installActivityFor(homeIntent, ComponentName("com.google.android.apps.nexuslauncher", "com.google.android.apps.nexuslauncher.Home"))

        val pending = SearchWidgetProvider.overlayPendingIntent(context, 42, getGeminiSearchIntent(context))
        assertTrue(shadowOf(pending).isBroadcast)
        WidgetLaunchReceiver().onReceive(context, shadowOf(pending).savedIntent)

        val app = shadowOf(context as Application)
        val sink = app.nextStartedActivity
        val overlay = app.nextStartedActivity
        assertEquals(GeminiOverlayActivity::class.java.name, overlay.component?.className)
        assertTrue(overlay.flags and Intent.FLAG_ACTIVITY_NO_ANIMATION != 0)
        assertEquals(LaunchAnimationSink::class.java.name, sink.component?.className)
    }

    @Test
    fun paletteAdaptsDynamicallyToMaterialYouColorSchemes() {
        val plumDark = darkColorScheme(
            primary = Color(0xFFE7B6CE),
            primaryContainer = Color(0xFF5D3A4E),
            tertiary = Color(0xFFF3B7A2),
            surface = Color(0xFF141013),
            surfaceContainerHigh = Color(0xFF282026),
            onSurface = Color(0xFFF1E5EC)
        )
        val blueDark = darkColorScheme(
            primary = Color(0xFFA8C7FA),
            primaryContainer = Color(0xFF1E3A5F),
            tertiary = Color(0xFF9CD4C6),
            surface = Color(0xFF101318),
            surfaceContainerHigh = Color(0xFF202631),
            onSurface = Color(0xFFE3E7F0)
        )
        val light = lightColorScheme(
            primary = Color(0xFF5963B8),
            primaryContainer = Color(0xFFE0E2FF),
            tertiary = Color(0xFF7D5260),
            surface = Color(0xFFFAF8FF),
            surfaceContainerHigh = Color(0xFFEAE7F3),
            surfaceContainerLowest = Color(0xFFFFFFFF),
            onSurface = Color(0xFF1A1B22)
        )

        val plumPalette = geminiOverlayPalette(plumDark)
        val bluePalette = geminiOverlayPalette(blueDark)
        val lightPalette = geminiOverlayPalette(light)

        assertTrue(plumPalette.isDark)
        assertFalse(lightPalette.isDark)
        assertNotEquals("Pill base must follow wallpaper primaryContainer", plumPalette.pillBase, bluePalette.pillBase)
        assertNotEquals("Orb color must follow wallpaper primary", plumPalette.orbCore, bluePalette.orbCore)
        assertNotEquals("Halftone aura must follow wallpaper palette", plumPalette.halftoneAura, bluePalette.halftoneAura)
        assertNotEquals("Attach sheet tile color must follow wallpaper palette", plumPalette.sheetTileContainer, bluePalette.sheetTileContainer)
        assertEquals(plumDark.onSurface, plumPalette.buttonIcon)
        assertEquals(light.onSurface, lightPalette.buttonIcon)
    }

    @Test
    fun attachmentIntentTargetsGeminiDirectlyWhenInstalledAndFallsBackToChooser() {
        val uri = "content://com.example.provider/photo.jpg".toUri()

        val fallback = GeminiOverlayHandoff.attachmentIntent(context, uri, "image/jpeg", "What flower is this?")
        assertEquals(Intent.ACTION_CHOOSER, fallback.action)
        assertTrue(fallback.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertNotNull("Chooser must carry ClipData for URI read permission grant", fallback.clipData)
        assertEquals(uri, fallback.clipData?.getItemAt(0)?.uri)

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

        val direct = GeminiOverlayHandoff.attachmentIntent(context, uri, "image/jpeg", "What flower is this?")
        assertEquals(Intent.ACTION_SEND, direct.action)
        assertEquals(GoogleApps.GEMINI_APP, direct.`package`)
        assertEquals("What flower is this?", direct.getStringExtra(Intent.EXTRA_TEXT))
        assertTrue(direct.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertNotNull("Direct ACTION_SEND must carry ClipData for URI read permission grant", direct.clipData)
        assertEquals(uri, direct.clipData?.getItemAt(0)?.uri)
    }

    @Test
    fun geminiLiveAssistBundleAndGuardsNeverFallbackToFullScreenGeminiApp() {
        installExportedFullScreenGeminiActivities()
        val app = shadowOf(context as Application)
        while (app.nextStartedActivity != null) {
            // Drain any prior queued intents
        }

        val bundle = GeminiOverlayHandoff.buildGeminiLiveAssistBundle(invocationTimeMs = 42_000L)
        assertEquals(
            "Gemini Live must pass invocation_type = 6 (POWER_BUTTON_LONG_PRESS) for Floaty ConversationMode",
            GeminiOverlayHandoff.INVOCATION_TYPE_POWER_BUTTON_LONG_PRESS,
            bundle.getInt(GeminiOverlayHandoff.EXTRA_INVOCATION_TYPE)
        )
        assertNotEquals(
            "Gemini Live must never pass invocation_type = 1 (corner-swipe Ask Gemini bar)",
            1,
            bundle.getInt(GeminiOverlayHandoff.EXTRA_INVOCATION_TYPE)
        )
        assertEquals(42_000L, bundle.getLong(GeminiOverlayHandoff.EXTRA_INVOCATION_TIME_MS))

        val capturedBundles = mutableListOf<Bundle>()
        GeminiOverlayHandoff.launchAssistOverride = { args ->
            capturedBundles += args
            true
        }

        assertTrue(GeminiOverlayHandoff.openGeminiLive(context))
        assertTrue(GeminiOverlayHandoff.openScreenContext(context))
        assertEquals(2, capturedBundles.size)
        capturedBundles.forEach { captured ->
            assertEquals(
                GeminiOverlayHandoff.INVOCATION_TYPE_POWER_BUTTON_LONG_PRESS,
                captured.getInt(GeminiOverlayHandoff.EXTRA_INVOCATION_TYPE)
            )
        }
        assertNull("openGeminiLive must never start full-screen Gemini app activities", app.nextStartedActivity)

        // When Digital assistant app is None ("assistant" == ""), return false without opening full-screen Gemini app
        capturedBundles.clear()
        Settings.Secure.putString(context.contentResolver, "assistant", "")
        assertFalse(GeminiOverlayHandoff.openGeminiLive(context))
        assertFalse(GeminiOverlayHandoff.openScreenContext(context))
        assertTrue(capturedBundles.isEmpty())
        assertNull("No-assistant guard must never fall back to full-screen Gemini app", app.nextStartedActivity)
        Settings.Secure.putString(context.contentResolver, "assistant", null)

        // When Intelligent Search itself holds ROLE_ASSISTANT, return false without looping or opening Gemini app
        val roleManager = context.getSystemService(RoleManager::class.java)
        @Suppress("DEPRECATION")
        shadowOf(roleManager).addHeldRole(RoleManager.ROLE_ASSISTANT)
        try {
            assertFalse(GeminiOverlayHandoff.openGeminiLive(context))
            assertFalse(GeminiOverlayHandoff.openScreenContext(context))
            assertTrue(capturedBundles.isEmpty())
            assertNull("Self-assistant guard must never fall back to full-screen Gemini app", app.nextStartedActivity)
        } finally {
            @Suppress("DEPRECATION")
            shadowOf(roleManager).removeHeldRole(RoleManager.ROLE_ASSISTANT)
        }
    }

    @Test
    fun mergeVoiceTranscriptAndToolPrefixesPreserveUserIntent() {
        assertEquals(
            "Create an image of a pixel sunset",
            GeminiOverlayHandoff.mergeVoiceTranscript("Create an image of ", "a pixel sunset")
        )
        assertEquals(
            "what is the weather",
            GeminiOverlayHandoff.mergeVoiceTranscript("", "what is the weather")
        )
        assertEquals(
            "Create an image of ",
            GeminiOverlayHandoff.applyToolPrefix("", "Create an image of ")
        )
        assertEquals(
            "Create an image of sunset",
            GeminiOverlayHandoff.applyToolPrefix("Create a video of sunset", "Create an image of ")
        )
        assertTrue(GeminiOverlayHandoff.requiresGeminiApp("Create an image of a cat"))
        assertTrue(GeminiOverlayHandoff.requiresGeminiApp("Canvas: write a memo"))
        assertFalse(GeminiOverlayHandoff.requiresGeminiApp("What is the weather in Tokyo?"))
    }

    @Test
    fun pillControlsMeetTouchTargetsAndOpenOfficialGeminiSurfaces() {
        var mode by mutableStateOf(GeminiOverlayMode.Pill)
        var prompt by mutableStateOf("")
        var screenShared = 0
        var liveOpened = 0
        var photoPicked = 0
        var cameraOpened = 0
        var filePicked = 0
        var driveOpened = 0
        var mapOpened = 0
        var dismissed = 0

        compose.setContent {
            IntelligentSearchTheme(darkTheme = true) {
                GeminiOverlayScreen(
                    mode = mode,
                    isListening = mode == GeminiOverlayMode.VoiceBar,
                    voiceLevel = { 0f },
                    liveTranscript = "",
                    promptText = prompt,
                    attachment = null,
                    answerState = null,
                    statusMessage = null,
                    closing = false,
                    rippleTrigger = 1,
                    onPromptChange = { prompt = it },
                    onSubmitPrompt = {},
                    onOpenAskBar = { mode = GeminiOverlayMode.AskBar },
                    onOpenAttachSheet = { mode = GeminiOverlayMode.AttachSheet },
                    onCloseAttachSheet = { mode = GeminiOverlayMode.Pill },
                    onToggleMic = { mode = GeminiOverlayMode.VoiceBar },
                    onPickPhoto = { photoPicked++ },
                    onOpenCamera = { cameraOpened++ },
                    onPickFile = { filePicked++ },
                    onOpenDrive = { driveOpened++ },
                    onOpenMap = { mapOpened++ },
                    onSelectTool = { prefix ->
                        prompt = prefix
                        mode = GeminiOverlayMode.AskBar
                    },
                    onClearAttachment = {},
                    onShareScreen = { screenShared++ },
                    onOpenGeminiLive = { liveOpened++ },
                    onCopyAnswer = {},
                    onContinueInGemini = {},
                    onDismiss = { dismissed++ }
                )
            }
        }

        // Initial 5-control pill: all 5 controls meet >= 48dp touch targets
        listOf(
            GEMINI_OVERLAY_ADD_TAG,
            GEMINI_OVERLAY_SHARE_SCREEN_TAG,
            GEMINI_OVERLAY_ORB_TAG,
            GEMINI_OVERLAY_MIC_TAG,
            GEMINI_OVERLAY_CLOSE_TAG
        ).forEach { tag ->
            compose.onNodeWithTag(tag)
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
        }

        // Up-arrow (Share screen) releases directly without opening a search bar
        compose.onNodeWithTag(GEMINI_OVERLAY_SHARE_SCREEN_TAG).performClick()
        assertEquals(1, screenShared)
        assertEquals(GeminiOverlayMode.Pill, mode)

        // Close button dismisses cleanly
        compose.onNodeWithTag(GEMINI_OVERLAY_CLOSE_TAG).performClick()
        assertEquals(1, dismissed)

        // '+' opens the exact official Gemini bottom sheet (Screen at front + 5 tiles + 4 creation tools)
        compose.onNodeWithTag(GEMINI_OVERLAY_ADD_TAG).performClick()
        compose.onNodeWithTag(GEMINI_OVERLAY_ATTACH_SHEET_TAG).assertIsDisplayed()
        listOf(
            "Screen", "Photos", "Camera", "Files",
            "Create images", "Visualize and edit",
            "Create videos", "Bring ideas to life",
            "Create music", "Make audio tracks",
            "Canvas", "Code, write, or make slides"
        ).forEach { label -> compose.onNodeWithText(label).assertIsDisplayed() }

        compose.onNodeWithText("Screen").performClick()
        compose.onNodeWithText("Photos").performClick()
        compose.onNodeWithText("Camera").performClick()
        compose.onNodeWithText("Files").performClick()
        compose.onNodeWithText("Drive").performScrollTo().performClick()
        compose.onNodeWithText("Map").performScrollTo().performClick()
        assertEquals(2, screenShared)
        assertEquals(1, photoPicked)
        assertEquals(1, cameraOpened)
        assertEquals(1, filePicked)
        assertEquals(1, driveOpened)
        assertEquals(1, mapOpened)

        // Selecting a tool transitions cleanly into the official Ask Gemini bar with Share screen pill
        compose.onNodeWithText("Create images").performClick()
        assertEquals(GeminiOverlayMode.AskBar, mode)
        assertEquals("Create an image of ", prompt)
        compose.onNodeWithTag(GEMINI_OVERLAY_ASK_BAR_TAG).assertIsDisplayed()
        compose.onNodeWithTag(GEMINI_OVERLAY_SHARE_LIVE_CHIP_TAG)
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(3, screenShared)

        // Clearing prompt reveals Gemini Live face icon which launches Gemini Live (not corner swipe)
        prompt = ""
        compose.waitForIdle()
        compose.onNodeWithTag(GEMINI_OVERLAY_LIVE_TAG)
            .assertIsDisplayed()
            .performClick()
        assertEquals(1, liveOpened)

        // Tapping mic morphs in place into the official Gemini Voice bar (keeping Share screen pill docked),
        // and VoiceBar's speaking-mouth button ALSO opens the official Gemini Live overlay!
        compose.onNodeWithTag(GEMINI_OVERLAY_MIC_TAG).performClick()
        assertEquals(GeminiOverlayMode.VoiceBar, mode)
        compose.onNodeWithTag(GEMINI_OVERLAY_VOICE_BAR_TAG).assertIsDisplayed()
        compose.onNodeWithTag(GEMINI_OVERLAY_SHARE_LIVE_CHIP_TAG).assertIsDisplayed()
        compose.onNodeWithTag(GEMINI_OVERLAY_ASK_BAR_TAG).assertDoesNotExist()
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(200))
        compose.onNodeWithTag(GEMINI_OVERLAY_LIVE_TAG)
            .assertIsDisplayed()
            .performClick()
        assertEquals(2, liveOpened)
    }

    @Test
    fun officialVoiceBarAndAskBarDisplayTranscriptAndStreamingAnswerActions() {
        var copied: String? = null
        var continued: String? = null
        var mode by mutableStateOf(GeminiOverlayMode.VoiceBar)
        var transcript by mutableStateOf("What is the weather in Tokyo")
        var answer by mutableStateOf<AiAnswerState?>(null)

        compose.setContent {
            IntelligentSearchTheme(darkTheme = true) {
                GeminiOverlayScreen(
                    mode = mode,
                    isListening = mode == GeminiOverlayMode.VoiceBar,
                    voiceLevel = { 0.6f },
                    liveTranscript = transcript,
                    promptText = "",
                    attachment = null,
                    answerState = answer,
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
                    onCopyAnswer = { copied = it },
                    onContinueInGemini = { continued = it },
                    onDismiss = {}
                )
            }
        }

        compose.onNodeWithTag(GEMINI_OVERLAY_VOICE_BAR_TAG).assertIsDisplayed()
        compose.onNodeWithText("What is the weather in Tokyo").assertIsDisplayed()
        compose.onNodeWithContentDescription("Stop listening and ask Gemini").assertIsDisplayed()

        mode = GeminiOverlayMode.AskBar
        answer = AiAnswerState.Answer(
            provider = AiProvider.GEMINI,
            question = "What is the weather in Tokyo",
            text = "Clear skies and 18°C in Tokyo.",
            done = true
        )
        compose.waitForIdle()

        compose.onNodeWithTag(GEMINI_OVERLAY_ASK_BAR_TAG).assertIsDisplayed()
        compose.onNodeWithText("Clear skies and 18°C in Tokyo.").assertIsDisplayed()
        compose.onNodeWithText("Copy").performClick()
        assertEquals("Clear skies and 18°C in Tokyo.", copied)
        compose.onNodeWithText("Open in Gemini").performClick()
        assertEquals("What is the weather in Tokyo", continued)
    }

    @Test
    fun voiceBarReflectsIdleStateWhenNotListening() {
        compose.setContent {
            IntelligentSearchTheme(darkTheme = true) {
                GeminiOverlayScreen(
                    mode = GeminiOverlayMode.VoiceBar,
                    isListening = false,
                    voiceLevel = { 0f },
                    liveTranscript = "",
                    promptText = "",
                    attachment = null,
                    answerState = null,
                    statusMessage = "Didn't catch that. Tap the mic to try again.",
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

        compose.onNodeWithText("Tap to speak").assertIsDisplayed()
        compose.onNodeWithText("Didn't catch that. Tap the mic to try again.").assertIsDisplayed()
        compose.onNodeWithContentDescription("Speak to Gemini").assertIsDisplayed()
        compose.onNodeWithContentDescription("Stop listening and ask Gemini").assertDoesNotExist()
    }

    @Test
    fun askBarRequestsFocusAfterTransitionFromAttachSheet() {
        var mode by mutableStateOf(GeminiOverlayMode.AttachSheet)
        var prompt by mutableStateOf("")

        compose.setContent {
            IntelligentSearchTheme(darkTheme = true) {
                GeminiOverlayScreen(
                    mode = mode,
                    isListening = false,
                    voiceLevel = { 0f },
                    liveTranscript = "",
                    promptText = prompt,
                    attachment = null,
                    answerState = null,
                    statusMessage = null,
                    closing = false,
                    rippleTrigger = 1,
                    onPromptChange = { prompt = it },
                    onSubmitPrompt = {},
                    onOpenAskBar = { mode = GeminiOverlayMode.AskBar },
                    onOpenAttachSheet = { mode = GeminiOverlayMode.AttachSheet },
                    onCloseAttachSheet = { mode = GeminiOverlayMode.Pill },
                    onToggleMic = {},
                    onPickPhoto = {},
                    onOpenCamera = {},
                    onPickFile = {},
                    onOpenDrive = {},
                    onOpenMap = {},
                    onSelectTool = { prefix ->
                        prompt = prefix
                        mode = GeminiOverlayMode.AskBar
                    },
                    onClearAttachment = {},
                    onShareScreen = {},
                    onCopyAnswer = {},
                    onContinueInGemini = {},
                    onDismiss = {}
                )
            }
        }

        compose.onNodeWithText("Create images").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(GEMINI_OVERLAY_ASK_BAR_TAG).assertIsDisplayed()
        compose.onNode(hasSetTextAction()).assertIsFocused()
    }

    @Test
    fun compactRestingAskBarExpandsIntoTypingFieldWhenTapped() {
        var expanded by mutableStateOf(false)

        compose.setContent {
            IntelligentSearchTheme(darkTheme = true) {
                GeminiOverlayScreen(
                    mode = GeminiOverlayMode.AskBar,
                    isListening = false,
                    voiceLevel = { 0f },
                    liveTranscript = "",
                    promptText = "",
                    attachment = null,
                    answerState = null,
                    statusMessage = null,
                    closing = false,
                    rippleTrigger = 1,
                    isAskBarExpanded = expanded,
                    autoFocusAskBar = expanded,
                    onExpandAskBar = { expanded = true },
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

        compose.onNodeWithTag(GEMINI_OVERLAY_ASK_BAR_TAG).assertIsDisplayed()
        compose.onNode(hasSetTextAction()).assertDoesNotExist()
        compose.onNodeWithText("Ask Gemini").assertIsDisplayed().performClick()
        assertTrue("Tapping compact Ask Gemini prompt must expand typing bar", expanded)
        compose.waitForIdle()
        compose.onNode(hasSetTextAction())
            .assertIsDisplayed()
            .assertIsFocused()
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun attachSheetHidesUnderlyingLayerSemanticsAndProtectsControls() {
        compose.setContent {
            IntelligentSearchTheme(darkTheme = true) {
                GeminiOverlayScreen(
                    mode = GeminiOverlayMode.AttachSheet,
                    baseMode = GeminiOverlayMode.AskBar,
                    isListening = false,
                    voiceLevel = { 0f },
                    liveTranscript = "",
                    promptText = "",
                    attachment = null,
                    answerState = null,
                    statusMessage = null,
                    closing = false,
                    rippleTrigger = 1,
                    isAskBarExpanded = false,
                    autoFocusAskBar = false,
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

        compose.onNodeWithTag(GEMINI_OVERLAY_ATTACH_SHEET_TAG).assertIsDisplayed()
        compose.onNodeWithTag(GEMINI_OVERLAY_ASK_BAR_TAG).assertDoesNotExist()
        compose.onNodeWithTag(GEMINI_OVERLAY_SHARE_LIVE_CHIP_TAG).assertDoesNotExist()
    }

    /**
     * Installs exported full-screen Gemini / AGSA activities in PackageManager so any accidental
     * `startActivity` fallback would resolve and fail our zero-started-activity assertions.
     */
    private fun installExportedFullScreenGeminiActivities() {
        val visualShortcut = ComponentName(
            GoogleApps.GEMINI_APP,
            "com.google.android.apps.bard.shellapp.VisualInterpreterShortcutActivity"
        )
        val bardEntry = ComponentName(
            GoogleApps.GEMINI_APP,
            "com.google.android.apps.bard.shellapp.BardEntryPointActivity"
        )
        shadowOf(context.packageManager).apply {
            addActivityIfNotPresent(visualShortcut)
            addIntentFilterForActivity(
                visualShortcut,
                IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_DEFAULT) }
            )
            addActivityIfNotPresent(bardEntry)
            addIntentFilterForActivity(
                bardEntry,
                IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) }
            )
            getInternalMutablePackageInfo(GoogleApps.GEMINI_APP)?.activities?.forEach { it.exported = true }
        }
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(250))
    }

    @Test
    fun pillArrowAndWidgetLiveLaunchFloatingGeminiLiveOverlayNeverFullScreenApp() {
        installExportedFullScreenGeminiActivities()
        val app = shadowOf(context as Application)
        while (app.nextStartedActivity != null) {
            // Drain any prior queued intents
        }
        val capturedBundles = mutableListOf<Bundle>()
        GeminiOverlayHandoff.launchAssistOverride = { args ->
            capturedBundles += args
            true
        }

        org.robolectric.Robolectric.buildActivity(GeminiOverlayActivity::class.java).use { controller ->
            controller.setup()
            compose.waitForIdle()
            org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(250))
            compose.onNodeWithTag(GEMINI_OVERLAY_SHARE_SCREEN_TAG).performClick()
            idleUntilHandedOff()
            assertEquals("Pill [↑] arrow button must invoke floating Gemini Live assist", 1, capturedBundles.size)
            assertEquals(
                GeminiOverlayHandoff.INVOCATION_TYPE_POWER_BUTTON_LONG_PRESS,
                capturedBundles.single().getInt(GeminiOverlayHandoff.EXTRA_INVOCATION_TYPE)
            )
            assertNull("Pill [↑] arrow button must never start full-screen Gemini app", shadowOf(controller.get()).nextStartedActivity)
            assertNull("Pill [↑] arrow button must never start full-screen Gemini app", app.nextStartedActivity)
        }

        capturedBundles.clear()
        org.robolectric.Robolectric.buildActivity(WidgetActivity::class.java, getShortcutIntent(context, "Live")).use { controller ->
            controller.setup()
            assertEquals("Widget Live shortcut must invoke floating Gemini Live assist", 1, capturedBundles.size)
            assertEquals(
                GeminiOverlayHandoff.INVOCATION_TYPE_POWER_BUTTON_LONG_PRESS,
                capturedBundles.single().getInt(GeminiOverlayHandoff.EXTRA_INVOCATION_TYPE)
            )
            assertNull("Widget Live shortcut must never start full-screen Gemini app", shadowOf(controller.get()).nextStartedActivity)
            assertNull("Widget Live shortcut must never start full-screen Gemini app", app.nextStartedActivity)
        }
    }

    @Test
    fun askBarVoiceHeadButtonLaunchesFloatingGeminiLiveOverlayNeverFullScreenApp() {
        installExportedFullScreenGeminiActivities()
        val app = shadowOf(context as Application)
        while (app.nextStartedActivity != null) {
            // Drain any prior queued intents
        }
        val capturedBundles = mutableListOf<Bundle>()
        GeminiOverlayHandoff.launchAssistOverride = { args ->
            capturedBundles += args
            true
        }

        org.robolectric.Robolectric.buildActivity(GeminiOverlayActivity::class.java).use { controller ->
            controller.setup()
            compose.waitForIdle()
            org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(250))
            compose.onNodeWithTag(GEMINI_OVERLAY_ORB_TAG).performClick()
            compose.waitForIdle()
            org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(250))
            compose.onNodeWithTag(GEMINI_OVERLAY_LIVE_TAG).performClick()
            idleUntilHandedOff()
            assertEquals("AskBar voice-head button must invoke floating Gemini Live assist", 1, capturedBundles.size)
            assertEquals(
                GeminiOverlayHandoff.INVOCATION_TYPE_POWER_BUTTON_LONG_PRESS,
                capturedBundles.single().getInt(GeminiOverlayHandoff.EXTRA_INVOCATION_TYPE)
            )
            assertNull("AskBar voice-head button must never start full-screen Gemini app", shadowOf(controller.get()).nextStartedActivity)
            assertNull("AskBar voice-head button must never start full-screen Gemini app", app.nextStartedActivity)
        }
    }

    @Test
    fun voiceBarVoiceHeadButtonLaunchesFloatingGeminiLiveOverlayNeverFullScreenApp() {
        installExportedFullScreenGeminiActivities()
        val application = context as Application
        shadowOf(application).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val app = shadowOf(application)
        while (app.nextStartedActivity != null) {
            // Drain any prior queued intents
        }
        val capturedBundles = mutableListOf<Bundle>()
        GeminiOverlayHandoff.launchAssistOverride = { args ->
            capturedBundles += args
            true
        }

        org.robolectric.Robolectric.buildActivity(GeminiOverlayActivity::class.java).use { controller ->
            controller.setup()
            compose.waitForIdle()
            org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(250))
            // Stage a tool prefix so tapping Mic enters in-overlay VoiceBar rather than handing empty Mic off to floating Gemini Voice
            compose.onNodeWithTag(GEMINI_OVERLAY_ADD_TAG).performClick()
            compose.waitForIdle()
            org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(250))
            compose.onNodeWithText("Create images").performClick()
            compose.waitForIdle()
            org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(250))
            compose.onNodeWithTag(GEMINI_OVERLAY_MIC_TAG).performClick()
            compose.waitForIdle()
            org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(250))
            compose.onNodeWithTag(GEMINI_OVERLAY_LIVE_TAG).performClick()
            idleUntilHandedOff()
            assertEquals("VoiceBar voice-head button must invoke floating Gemini Live assist", 1, capturedBundles.size)
            assertEquals(
                GeminiOverlayHandoff.INVOCATION_TYPE_POWER_BUTTON_LONG_PRESS,
                capturedBundles.single().getInt(GeminiOverlayHandoff.EXTRA_INVOCATION_TYPE)
            )
            assertNull("VoiceBar voice-head button must never start full-screen Gemini app", shadowOf(controller.get()).nextStartedActivity)
            assertNull("VoiceBar voice-head button must never start full-screen Gemini app", app.nextStartedActivity)
        }
    }

    @Test
    fun plusMenuScreenTileLaunchesFloatingGeminiLiveOverlayNeverFullScreenApp() {
        installExportedFullScreenGeminiActivities()
        val app = shadowOf(context as Application)
        while (app.nextStartedActivity != null) {
            // Drain any prior queued intents
        }
        val capturedBundles = mutableListOf<Bundle>()
        GeminiOverlayHandoff.launchAssistOverride = { args ->
            capturedBundles += args
            true
        }

        org.robolectric.Robolectric.buildActivity(GeminiOverlayActivity::class.java).use { controller ->
            controller.setup()
            compose.waitForIdle()
            org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(250))
            compose.onNodeWithTag(GEMINI_OVERLAY_ADD_TAG).performClick()
            compose.waitForIdle()
            org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(250))
            compose.onNodeWithText("Screen").performClick()
            idleUntilHandedOff()
            assertEquals("+ menu Screen tile must invoke floating Gemini Live assist", 1, capturedBundles.size)
            assertEquals(
                GeminiOverlayHandoff.INVOCATION_TYPE_POWER_BUTTON_LONG_PRESS,
                capturedBundles.single().getInt(GeminiOverlayHandoff.EXTRA_INVOCATION_TYPE)
            )
            assertNull("+ menu Screen tile must never start full-screen Gemini app", shadowOf(controller.get()).nextStartedActivity)
            assertNull("+ menu Screen tile must never start full-screen Gemini app", app.nextStartedActivity)
        }
    }

    @Test
    fun shareLiveChipLaunchesFloatingGeminiLiveOverlayNeverFullScreenApp() {
        installExportedFullScreenGeminiActivities()
        val app = shadowOf(context as Application)
        while (app.nextStartedActivity != null) {
            // Drain any prior queued intents
        }
        val capturedBundles = mutableListOf<Bundle>()
        GeminiOverlayHandoff.launchAssistOverride = { args ->
            capturedBundles += args
            true
        }

        org.robolectric.Robolectric.buildActivity(GeminiOverlayActivity::class.java).use { controller ->
            controller.setup()
            compose.waitForIdle()
            org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(250))
            compose.onNodeWithTag(GEMINI_OVERLAY_ORB_TAG).performClick()
            compose.waitForIdle()
            org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(250))
            compose.onNodeWithTag(GEMINI_OVERLAY_SHARE_LIVE_CHIP_TAG).performClick()
            idleUntilHandedOff()
            assertEquals("Share screen with Live chip must invoke floating Gemini Live assist", 1, capturedBundles.size)
            assertEquals(
                GeminiOverlayHandoff.INVOCATION_TYPE_POWER_BUTTON_LONG_PRESS,
                capturedBundles.single().getInt(GeminiOverlayHandoff.EXTRA_INVOCATION_TYPE)
            )
            assertNull("Share screen with Live chip must never start full-screen Gemini app", shadowOf(controller.get()).nextStartedActivity)
            assertNull("Share screen with Live chip must never start full-screen Gemini app", app.nextStartedActivity)
        }
    }

    /** Drains main-looper hand-off callbacks after tapping a Live button. */
    private fun idleUntilHandedOff() {
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(200))
        compose.waitForIdle()
    }

    @Test
    fun pillRemainsRestingWithoutAutoOpeningAskBarAfterOpeningAnimation() {
        org.robolectric.Robolectric.buildActivity(GeminiOverlayActivity::class.java).use { controller ->
            controller.setup()
            compose.mainClock.advanceTimeBy(3_000L)
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
                .idleFor(java.time.Duration.ofSeconds(3))
            compose.waitForIdle()
            compose.onNodeWithTag(GEMINI_OVERLAY_PILL_TAG).assertIsDisplayed()
            compose.onNodeWithTag(GEMINI_OVERLAY_ASK_BAR_TAG).assertDoesNotExist()
        }
    }

    private fun installTorBrowser() {
        val tor = ComponentName(SafeWebLaunch.TOR_BROWSER_PACKAGES.first(), "org.torproject.torbrowser.App")
        shadowOf(context.packageManager).apply {
            addActivityIfNotPresent(tor)
            addIntentFilterForActivity(tor, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) })
            addIntentFilterForActivity(
                tor,
                IntentFilter(Intent.ACTION_VIEW).apply {
                    addCategory(Intent.CATEGORY_DEFAULT)
                    addCategory(Intent.CATEGORY_BROWSABLE)
                    addDataScheme("https")
                }
            )
        }
    }

    @Test
    fun torModePlainTextPromptHandsOffOnlyToTorBrowserNeverGeminiApp() {
        installExportedFullScreenGeminiActivities()
        val geminiShare = ComponentName(GoogleApps.GEMINI_APP, "${GoogleApps.GEMINI_APP}.ShareTextActivity")
        shadowOf(context.packageManager).apply {
            addActivityIfNotPresent(geminiShare)
            addIntentFilterForActivity(
                geminiShare,
                IntentFilter(Intent.ACTION_SEND).apply {
                    addCategory(Intent.CATEGORY_DEFAULT)
                    addDataType("text/plain")
                }
            )
            getInternalMutablePackageInfo(GoogleApps.GEMINI_APP)?.activities?.forEach { it.exported = true }
        }
        installTorBrowser()
        val prefs = SettingsManager.storedPrefs(context)
        prefs.edit().put(SettingsManager.SEARCH_ENGINE, "Tor Project").commit()
        val app = shadowOf(context as Application)
        while (app.nextStartedActivity != null) {}

        try {
            org.robolectric.Robolectric.buildActivity(GeminiOverlayActivity::class.java).use { controller ->
                controller.setup()
                compose.waitForIdle()
                org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(250))
                compose.onNodeWithTag(GEMINI_OVERLAY_ORB_TAG).performClick()
                compose.waitForIdle()
                compose.onNode(hasSetTextAction()).performTextInput("explain onion routing")
                compose.waitForIdle()
                org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(250))
                compose.onNodeWithContentDescription("Send to Gemini").performClick()
                idleUntilHandedOff()

                val started = shadowOf(controller.get()).nextStartedActivity ?: app.nextStartedActivity
                assertNotNull("Plain-text prompt under Tor must hand off to Tor Browser", started)
                assertEquals(Intent.ACTION_VIEW, started.action)
                assertEquals(SafeWebLaunch.TOR_BROWSER_PACKAGES.first(), started.`package`)
                assertNotEquals(GoogleApps.GEMINI_APP, started.`package`)
                assertNotEquals(GoogleApps.GOOGLE_APP, started.`package`)
                assertTrue(started.dataString.orEmpty().startsWith("https://gemini.google.com/app"))
                assertTrue(started.dataString.orEmpty().contains("onion"))
            }
        } finally {
            prefs.edit().clear().commit()
        }
    }

    @Test
    fun torModeWithoutTorBrowserBlocksPromptHandoffWithoutFallingBackToGeminiApp() {
        installExportedFullScreenGeminiActivities()
        val prefs = SettingsManager.storedPrefs(context)
        prefs.edit().put(SettingsManager.SEARCH_ENGINE, "Tor Project").commit()
        ShadowToast.reset()
        val app = shadowOf(context as Application)
        while (app.nextStartedActivity != null) {}

        try {
            org.robolectric.Robolectric.buildActivity(GeminiOverlayActivity::class.java).use { controller ->
                controller.setup()
                compose.waitForIdle()
                org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(250))
                compose.onNodeWithTag(GEMINI_OVERLAY_ORB_TAG).performClick()
                compose.waitForIdle()
                compose.onNode(hasSetTextAction()).performTextInput("explain onion routing")
                compose.waitForIdle()
                org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(250))
                compose.onNodeWithContentDescription("Send to Gemini").performClick()
                idleUntilHandedOff()

                assertNull(shadowOf(controller.get()).nextStartedActivity)
                assertNull(app.nextStartedActivity)
                assertEquals("Couldn't open Gemini in Tor Browser.", ShadowToast.getTextOfLatestToast())
            }
        } finally {
            prefs.edit().clear().commit()
        }
    }

    @Test
    fun torModeStillBlocksGeminiLiveAndAttachmentPickers() {
        installExportedFullScreenGeminiActivities()
        installTorBrowser()
        val prefs = SettingsManager.storedPrefs(context)
        prefs.edit().put(SettingsManager.SEARCH_ENGINE, "Tor Project").commit()
        val app = shadowOf(context as Application)
        while (app.nextStartedActivity != null) {}
        val capturedBundles = mutableListOf<Bundle>()
        GeminiOverlayHandoff.launchAssistOverride = { args ->
            capturedBundles += args
            true
        }

        try {
            org.robolectric.Robolectric.buildActivity(GeminiOverlayActivity::class.java).use { controller ->
                controller.setup()
                compose.waitForIdle()
                org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(250))
                compose.onNodeWithTag(GEMINI_OVERLAY_SHARE_SCREEN_TAG).performClick()
                idleUntilHandedOff()

                assertTrue("Gemini Live must stay blocked under Tor", capturedBundles.isEmpty())
                assertNull(shadowOf(controller.get()).nextStartedActivity)
                assertNull(app.nextStartedActivity)
                compose.onNodeWithText(NetworkPolicy.blockSubtitle(NetworkPolicy.Block.TOR)).assertIsDisplayed()

                org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(250))
                compose.onNodeWithTag(GEMINI_OVERLAY_ADD_TAG).performClick()
                compose.waitForIdle()
                org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(250))
                compose.onNodeWithText("Photos").performClick()
                compose.waitForIdle()
                assertNull(shadowOf(controller.get()).nextStartedActivity)
                assertNull(app.nextStartedActivity)
                compose.onNodeWithText(NetworkPolicy.blockSubtitle(NetworkPolicy.Block.TOR)).assertIsDisplayed()
            }
        } finally {
            prefs.edit().clear().commit()
        }
    }
}
