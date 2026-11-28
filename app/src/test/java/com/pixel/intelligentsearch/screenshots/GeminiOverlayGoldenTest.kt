package com.pixel.intelligentsearch.screenshots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.pixel.intelligentsearch.core.theme.Shapes
import com.pixel.intelligentsearch.core.theme.Typography
import com.pixel.intelligentsearch.feature.gemini.GeminiOverlayMode
import com.pixel.intelligentsearch.feature.gemini.GeminiOverlayScreen
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Golden captures covering every surface of the Material You Gemini overlay against all reference screenshots:
 * - Floating 5-control pill with upright Gemini 4-point stars (dark plum & light)
 * - Sweeping corner-swipe wave mid-burst isolated strictly inside the Gemini star bubble
 * - Official Gemini Voice listening bar (11-dot speech-gated equalizer + bare speaking-mouth Live icon)
 * - Official "Ask Gemini" bar (drag handle, Ask Gemini, `+`, mic, Live)
 * - Official Gemini `+` attachment & creation tools bottom sheet
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = HiltTestApplication::class, qualifiers = "w412dp-h915dp-xhdpi")
class GeminiOverlayGoldenTest {

    @get:Rule(order = 0) val hilt = HiltAndroidRule(this)
    @get:Rule(order = 1) val compose = createComposeRule()

    @Before
    fun setUp() {
        hilt.inject()
        disableHandRolledAnimations()
    }

    @Test
    fun pillPlumDark() = capture(
        name = "pill_plum_dark",
        mode = GeminiOverlayMode.Pill,
        scheme = PLUM_DARK_SCHEME,
        backdrop = DARK_BACKDROP
    )

    @Test
    fun pillLight() = capture(
        name = "pill_light",
        mode = GeminiOverlayMode.Pill,
        scheme = PERIWINKLE_LIGHT_SCHEME,
        backdrop = LIGHT_BACKDROP
    )

    @Test
    fun pillRippleBurstPlumDark() = capture(
        name = "pill_ripple_burst_plum_dark",
        mode = GeminiOverlayMode.Pill,
        scheme = PLUM_DARK_SCHEME,
        backdrop = DARK_BACKDROP,
        previewBurst = 0.24f to 1.0f
    )

    @Test
    fun pillRippleBurstLight() = capture(
        name = "pill_ripple_burst_light",
        mode = GeminiOverlayMode.Pill,
        scheme = PERIWINKLE_LIGHT_SCHEME,
        backdrop = LIGHT_BACKDROP,
        previewBurst = 0.24f to 1.0f
    )

    @Test
    fun voiceBarPlumDark() = capture(
        name = "voice_bar_plum_dark",
        mode = GeminiOverlayMode.VoiceBar,
        scheme = PLUM_DARK_SCHEME,
        backdrop = DARK_BACKDROP
    )

    @Test
    fun voiceBarLight() = capture(
        name = "voice_bar_light",
        mode = GeminiOverlayMode.VoiceBar,
        scheme = PERIWINKLE_LIGHT_SCHEME,
        backdrop = LIGHT_BACKDROP
    )

    @Test
    fun askBarCompactPlumDark() = capture(
        name = "ask_bar_compact_plum_dark",
        mode = GeminiOverlayMode.AskBar,
        scheme = PLUM_DARK_SCHEME,
        backdrop = DARK_BACKDROP,
        isAskBarExpanded = false
    )

    @Test
    fun askBarCompactLight() = capture(
        name = "ask_bar_compact_light",
        mode = GeminiOverlayMode.AskBar,
        scheme = PERIWINKLE_LIGHT_SCHEME,
        backdrop = LIGHT_BACKDROP,
        isAskBarExpanded = false
    )

    @Test
    fun askBarPlumDark() = capture(
        name = "ask_bar_plum_dark",
        mode = GeminiOverlayMode.AskBar,
        scheme = PLUM_DARK_SCHEME,
        backdrop = DARK_BACKDROP
    )

    @Test
    fun askBarLight() = capture(
        name = "ask_bar_light",
        mode = GeminiOverlayMode.AskBar,
        scheme = PERIWINKLE_LIGHT_SCHEME,
        backdrop = LIGHT_BACKDROP
    )

    @Test
    fun attachSheetPlumDark() = capture(
        name = "attach_sheet_plum_dark",
        mode = GeminiOverlayMode.AttachSheet,
        scheme = PLUM_DARK_SCHEME,
        backdrop = DARK_BACKDROP
    )

    @Test
    fun attachSheetLight() = capture(
        name = "attach_sheet_light",
        mode = GeminiOverlayMode.AttachSheet,
        scheme = PERIWINKLE_LIGHT_SCHEME,
        backdrop = LIGHT_BACKDROP
    )

    private fun capture(
        name: String,
        mode: GeminiOverlayMode,
        scheme: ColorScheme,
        backdrop: List<Color>,
        isAskBarExpanded: Boolean = true,
        previewBurst: Pair<Float, Float>? = null
    ) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MaterialExpressiveTheme(
                colorScheme = scheme,
                motionScheme = MotionScheme.expressive(),
                shapes = Shapes,
                typography = Typography
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Brush.verticalGradient(backdrop))
                ) {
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
                        isAskBarExpanded = isAskBarExpanded,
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
                        onDismiss = {},
                        previewBurst = previewBurst
                    )
                }
            }
        }
        compose.settle(steps = 12)
        compose.onRoot().captureRoboImage(
            filePath = "src/test/screenshots/gemini/$name.png",
            roborazziOptions = SettingsGoldenTest.GOLDEN_OPTIONS
        )
    }

    private companion object {
        val DARK_BACKDROP = listOf(Color(0xFF2B2129), Color(0xFF1A1419), Color(0xFF100C10))
        val LIGHT_BACKDROP = listOf(Color(0xFFD8D0C5), Color(0xFFC5BCAF), Color(0xFFAFA59A))

        // Warm obsidian-plum Material You dark palette matching the user's phone screenshots (1929–1931.png).
        val PLUM_DARK_SCHEME = darkColorScheme(
            primary = Color(0xFFE7B6CE),
            onPrimary = Color(0xFF452436),
            primaryContainer = Color(0xFF5D3A4E),
            onPrimaryContainer = Color(0xFFFFD8EA),
            secondary = Color(0xFFD9BFC9),
            secondaryContainer = Color(0xFF534049),
            onSecondaryContainer = Color(0xFFF6DBE6),
            tertiary = Color(0xFFF2B99E),
            tertiaryContainer = Color(0xFF633D29),
            surface = Color(0xFF151114),
            surfaceContainerLowest = Color(0xFF0F0B0E),
            surfaceContainer = Color(0xFF211C20),
            surfaceContainerHigh = Color(0xFF2C252A),
            surfaceContainerHighest = Color(0xFF372F35),
            onSurface = Color(0xFFF0E4EA),
            onSurfaceVariant = Color(0xFFD1C2C9),
            outlineVariant = Color(0xFF4E4349)
        )

        // Periwinkle-lavender Material You light palette matching the reference floating pill (1927.png).
        val PERIWINKLE_LIGHT_SCHEME = lightColorScheme(
            primary = Color(0xFF606EC2),
            onPrimary = Color(0xFFFFFFFF),
            primaryContainer = Color(0xFFDFE2FF),
            onPrimaryContainer = Color(0xFF1B276B),
            secondary = Color(0xFF5D5E72),
            secondaryContainer = Color(0xFFE2E1F9),
            onSecondaryContainer = Color(0xFF1A1B2C),
            tertiary = Color(0xFF7A5684),
            tertiaryContainer = Color(0xFFFAD8FF),
            surface = Color(0xFFFAF8FF),
            surfaceContainerLowest = Color(0xFFFFFFFF),
            surfaceContainer = Color(0xFFEFEDF8),
            surfaceContainerHigh = Color(0xFFE6E4F0),
            surfaceContainerHighest = Color(0xFFDCD9E8),
            onSurface = Color(0xFF1B1B23),
            onSurfaceVariant = Color(0xFF464651),
            outlineVariant = Color(0xFFC7C5D3)
        )
    }
}
