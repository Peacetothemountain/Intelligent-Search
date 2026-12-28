package com.pixel.intelligentsearch.feature.settings

import android.app.Activity
import android.content.Context
import android.os.CancellationSignal
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.saveable.SaverScope
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.UserGrantedFiles
import com.pixel.intelligentsearch.core.data.settings.put
import com.pixel.intelligentsearch.core.data.widget.WidgetDefaults
import com.pixel.intelligentsearch.core.data.widget.WidgetDesign
import com.pixel.intelligentsearch.core.data.widget.WidgetProfileDesign
import com.pixel.intelligentsearch.core.data.widget.WidgetSettingsStore
import com.pixel.intelligentsearch.core.navigation.Route
import com.pixel.intelligentsearch.core.security.AttestationResult
import com.pixel.intelligentsearch.core.security.BiometricSearchGate
import com.pixel.intelligentsearch.core.security.HardwareSecurityLevel
import com.pixel.intelligentsearch.core.security.SecurityPosture
import com.pixel.intelligentsearch.core.theme.IntelligentSearchTheme
import com.pixel.intelligentsearch.screenshots.disableHandRolledAnimations
import com.pixel.intelligentsearch.screenshots.settle
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import java.io.InputStream
import java.io.OutputStream
import java.security.Key
import java.security.KeyStoreSpi
import java.security.Provider
import java.security.Security
import java.security.cert.Certificate
import java.time.Duration
import java.time.LocalDate
import java.util.Collections
import java.util.Date
import java.util.Enumeration

/**
 * Unit and UI verification for the Wave 5 Settings IA, Widget Editor, Diagnostics/Security route, Backup UX,
 * and accessibility/polish overhaul.
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(
    application = HiltTestApplication::class,
    qualifiers = "w412dp-h2600dp-xhdpi",
    instrumentedPackages = ["com.pixel.intelligentsearch.core.security"],
    shadows = [HoldableBiometricGateShadow::class]
)
class SettingsWave5UxTest {

    @get:Rule(order = 0) val hilt = HiltAndroidRule(this)
    @get:Rule(order = 1) val compose = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val prefs get() = context.getSharedPreferences(SettingsManager.PREFS_NAME, Context.MODE_PRIVATE)

    class EmptyKeyStoreSpi : KeyStoreSpi() {
        override fun engineGetKey(alias: String?, password: CharArray?): Key? = null
        override fun engineGetCertificateChain(alias: String?): Array<Certificate>? = null
        override fun engineGetCertificate(alias: String?): Certificate? = null
        override fun engineGetCreationDate(alias: String?): Date? = null
        override fun engineSetKeyEntry(alias: String?, key: Key?, password: CharArray?, chain: Array<out Certificate>?) = Unit
        override fun engineSetKeyEntry(alias: String?, key: ByteArray?, chain: Array<out Certificate>?) = Unit
        override fun engineSetCertificateEntry(alias: String?, cert: Certificate?) = Unit
        override fun engineDeleteEntry(alias: String?) = Unit
        override fun engineAliases(): Enumeration<String> = Collections.emptyEnumeration()
        override fun engineContainsAlias(alias: String?) = false
        override fun engineSize() = 0
        override fun engineIsKeyEntry(alias: String?) = false
        override fun engineIsCertificateEntry(alias: String?) = false
        override fun engineGetCertificateAlias(cert: Certificate?): String? = null
        override fun engineStore(stream: OutputStream?, password: CharArray?) = Unit
        override fun engineLoad(stream: InputStream?, password: CharArray?) = Unit
    }

    private val keyStoreProvider = object : Provider("AndroidKeyStore", 1.0, "Empty keystore for tests") {
        init { put("KeyStore.AndroidKeyStore", EmptyKeyStoreSpi::class.java.name) }
    }

    @Before
    fun setUp() {
        hilt.inject()
        prefs.edit().clear().commit()
        disableHandRolledAnimations()
        HoldableBiometricGateShadow.reset()
        Security.addProvider(keyStoreProvider)
    }

    @After
    fun tearDown() {
        Security.removeProvider(keyStoreProvider.name)
        HoldableBiometricGateShadow.reset()
    }

    private fun advanceWindows(steps: Int = 5) = repeat(steps) {
        Snapshot.sendApplyNotifications()
        compose.mainClock.advanceTimeBy(100)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
        val windows = Class.forName("android.view.WindowManagerGlobal").getMethod("getInstance").invoke(null)
        val views = windows.javaClass.getDeclaredField("mViews").apply { isAccessible = true }.get(windows) as List<*>
        fun visit(view: View) {
            if (view is RootForTest) view.measureAndLayoutForTest()
            if (view is ViewGroup) for (i in 0 until view.childCount) visit(view.getChildAt(i))
        }
        views.filterIsInstance<View>().forEach(::visit)
    }

    // -----------------------------------------------------------------------------------------
    // 1. Search-in-Settings Index, Synonym Matching & MainSettingsScreen IA
    // -----------------------------------------------------------------------------------------

    @Test
    fun searchIndexMatchesSynonymsMultiTokenAndGatesDebug() {
        val hapticsResults = SettingsSearchIndex.search("haptics")
        assertTrue(hapticsResults.any { it.route == Route.Appearance && it.title == "System vibration" })

        val strongBoxResults = SettingsSearchIndex.search("strongbox")
        assertTrue(strongBoxResults.any { it.route == Route.DeviceHealth(DEVICE_HEALTH_TAB_SECURITY) })

        val batteryResults = SettingsSearchIndex.search("battery ram")
        assertTrue(batteryResults.any { it.route == Route.DeviceHealth(DEVICE_HEALTH_TAB_DIAGNOSTICS) })

        val themeResults = SettingsSearchIndex.search("dark mode")
        assertTrue(themeResults.any { it.route == Route.Appearance })

        val debugHidden = SettingsSearchIndex.search("fault injection", includeDebug = false)
        assertTrue(debugHidden.isEmpty())

        val debugShown = SettingsSearchIndex.search("fault injection", includeDebug = true)
        assertTrue(debugShown.any { it.route == Route.Debug })
    }

    @Test
    fun mainSettingsSearchBarNavigatesAndEmitsHighlightKey() {
        val navigated = mutableListOf<Route>()
        val highlighted = mutableListOf<String>()
        compose.setContent {
            IntelligentSearchTheme(darkTheme = false) {
                MainSettingsScreen(
                    prefs = prefs,
                    onNavigate = { navigated.add(it) },
                    onBack = {},
                    context = context,
                    onHighlightSetting = { highlighted.add(it) }
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithContentDescription("Search").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("settings_search_input").performTextInput("haptics")
        compose.waitForIdle()

        compose.onNodeWithText("System vibration").assertExists().performClick()
        compose.waitForIdle()

        assertEquals(listOf<Route>(Route.Appearance), navigated)
        assertEquals(listOf("System vibration"), highlighted)
    }

    @Test
    fun googleActivityShowsForGoogleEngineAndSetupEntryRemainsRecoverable() {
        prefs.edit()
            .put(SettingsManager.SEARCH_ENGINE, "Google")
            .put(SettingsManager.SETUP_CHECKLIST_DISMISSED, true)
            .commit()
        val navigated = mutableListOf<Route>()
        val aboutPage = androidx.compose.runtime.mutableStateOf(true)
        compose.setContent {
            IntelligentSearchTheme(darkTheme = false) {
                if (aboutPage.value) {
                    AboutScreen(prefs, {}, {})
                } else {
                    MainSettingsScreen(
                        prefs = prefs,
                        onNavigate = { navigated.add(it) },
                        onBack = {},
                        context = context
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Google Activity").assertExists()
        compose.onNodeWithText("Device health and security").assertExists()
        aboutPage.value = false
        compose.waitForIdle()

        compose.onAllNodesWithText("Setup and App Tour").assertCountEquals(0)
        compose.onAllNodesWithText("Finish setting up").assertCountEquals(0)

        compose.onNodeWithContentDescription("Search").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("settings_search_input").performTextInput("setup")
        compose.waitForIdle()
        compose.onNodeWithText("Finish setting up").assertExists().performClick()
        compose.waitForIdle()
        assertEquals(Route.Setup, navigated.lastOrNull())
    }

    @Test
    fun googleActivityIsHiddenForNonGoogleSearchEngine() {
        prefs.edit().put(SettingsManager.SEARCH_ENGINE, "DuckDuckGo").commit()
        compose.setContent {
            IntelligentSearchTheme(darkTheme = false) {
                AboutScreen(prefs, {}, {})
            }
        }
        compose.waitForIdle()
        compose.onAllNodesWithText("Google Activity").assertCountEquals(0)
        compose.onNodeWithText("Device health and security").assertExists()
    }

    // -----------------------------------------------------------------------------------------
    // 2. SettingsRowToggle Split-Action, Paused Sources & Re-Homed Controls
    // -----------------------------------------------------------------------------------------

    @Test
    fun settingsRowToggleShowsSplitDividerWithoutRedundantChevronOnlyWhenClickable() {
        compose.setContent {
            IntelligentSearchTheme(darkTheme = false) {
                SegmentedSettingsCard {
                    item {
                        SettingsRowToggle(
                            title = "Clickable Source",
                            subtitle = "Configure this source.",
                            isChecked = true,
                            onCheckedChange = {},
                            onClick = {}
                        )
                    }
                    item {
                        SettingsRowToggle(
                            title = "Plain Toggle",
                            subtitle = "Toggle only.",
                            isChecked = false,
                            onCheckedChange = {}
                        )
                    }
                }
            }
        }
        compose.waitForIdle()

        compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.TestTag, "settings_row_toggle_divider"), useUnmergedTree = true)
            .assertCountEquals(1)
        compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.TestTag, "settings_row_toggle_chevron"), useUnmergedTree = true)
            .assertCountEquals(0)
    }

    @Test
    fun pausedSourceRowNavigatesDirectlyFromSearchSources() {
        prefs.edit().put(SettingsManager.SEARCH_WEB, false).commit()
        val navigated = mutableListOf<Route>()
        compose.setContent {
            IntelligentSearchTheme(darkTheme = false) {
                ResultsScreen(prefs = prefs, onNavigate = { navigated.add(it) }, onBack = {})
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("Web searches, suggestions and AI Answers").performClick()
        compose.waitForIdle()
        assertEquals(listOf<Route>(Route.WebSearch), navigated)
    }

    @Test
    fun withThePanelOffResultsLeavesOutContextAwareQuickApps() {
        prefs.edit()
            .put(SettingsManager.SEARCH_APPS, false)
            .put(SettingsManager.QUICK_SEARCH_HORIZONTAL, false)
            .commit()
        compose.setContent {
            IntelligentSearchTheme(darkTheme = false) {
                ResultsScreen(prefs = prefs, onNavigate = {}, onBack = {})
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Quick app panel").assertExists()
        compose.onAllNodesWithText("Context-aware quick apps").assertCountEquals(0)
    }

    @Test
    fun appearanceScreenKeepsAppWideChoicesAndDropsOverlaySwitches() {
        prefs.edit().put(SettingsManager.MORPH_ANIMATION_ENABLED, false).commit()
        compose.setContent {
            IntelligentSearchTheme(darkTheme = false) {
                AppearanceScreen(prefs = prefs, onNavigate = {}, onBack = {})
            }
        }
        compose.waitForIdle()
        // Temperature and vibration are app-wide, so they sit with the theme, not under the overlay's navigation.
        compose.onNodeWithText("System vibration").assertExists()
        compose.onNodeWithText("Temperature").assertExists()
        compose.onAllNodesWithText("Use search overlay").assertCountEquals(0)
        compose.onAllNodesWithText("Discover overlay").assertCountEquals(0)
    }

    @Test
    fun searchPageHoldsOnlySearchPageSettingsAndGatesBottomResults() {
        prefs.edit()
            .put(SettingsManager.MORPH_ANIMATION_ENABLED, false)
            .put(SettingsManager.BOTTOM_SEARCH, false)
            .commit()
        compose.setContent {
            IntelligentSearchTheme(darkTheme = false) {
                SearchPageScreen(prefs = prefs, onBack = {})
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Overlay and navigation").assertExists()
        compose.onAllNodesWithText("System vibration").assertCountEquals(0)
        compose.onAllNodesWithText("Temperature").assertCountEquals(0)
        compose.onAllNodesWithText("Discover overlay").assertCountEquals(0)
        compose.onAllNodesWithText("Bottom search results").assertCountEquals(0)
        compose.onAllNodesWithText("Quick app panel").assertCountEquals(0)
    }

    // -----------------------------------------------------------------------------------------
    // 3. Route.DeviceHealth & Full-Screen Diagnostics / Hardware Security
    // -----------------------------------------------------------------------------------------

    @Test
    fun deviceHealthRouteParsesKeysAndSwitchesTabs() {
        assertEquals(Route.DeviceHealth(0), Route.fromKey("device_health"))
        assertEquals(Route.DeviceHealth(0), Route.fromKey("diagnostics"))
        assertEquals(Route.DeviceHealth(1), Route.fromKey("device_health:1"))
        assertEquals(Route.DeviceHealth(1), Route.fromKey("hardware_security"))
        assertEquals("device_health:1", Route.DeviceHealth(1).key)

        org.robolectric.shadows.ShadowStatFs.registerStats(
            android.os.Environment.getDataDirectory().path,
            64_000,
            24_000,
            24_000
        )
        compose.mainClock.autoAdvance = false
        compose.setContent {
            IntelligentSearchTheme(darkTheme = false) {
                DeviceHealthScreen(onBack = {}, initialTab = DEVICE_HEALTH_TAB_SECURITY)
            }
        }
        compose.settle(steps = 5)
        compose.onNodeWithText("Device health and security").assertExists()
        compose.onNodeWithText("Hardware security").assertIsSelected()
        compose.onNodeWithText("Diagnostics").performClick()
        compose.settle(steps = 5)
        compose.onNodeWithText("Diagnostics").assertIsSelected()
        // Diagnostics tab populates Battery Health, System RAM, and Internal Storage cards.
        compose.onNodeWithText("Battery Health").assertExists()
        compose.onNodeWithText("System RAM").assertExists()
        compose.onNodeWithText("Internal Storage").assertExists()
    }

    // -----------------------------------------------------------------------------------------
    // 4. Widget Editor Draft Savers, Dirty-Aware Save, Overflow Menu & Unified Colors Tab
    // -----------------------------------------------------------------------------------------

    @Test
    fun widgetDraftAndHiddenAppsSaversRoundTripUnsavedEdits() {
        val scope = SaverScope { true }
        val defaults = WidgetDefaults(0xFF1973E8.toInt(), isDynamicColorActive = false)
        val store = WidgetSettingsStore(prefs)
        val editedSystem = store.load(WidgetDesign.SYSTEM, defaults).copy(
            subtheme = "Custom",
            hue = 210f,
            transparency = 35f,
            gIconTheme = "Custom G Icon",
            shortcut1 = "Weather"
        )
        val editedMaterial = store.load(WidgetDesign.MATERIAL, defaults).copy(
            lockBlack = false,
            actionIcon = "Now Playing"
        )

        val designSaver = widgetDesignSettingsSaver(WidgetDesign.SYSTEM, defaults)
        val savedDesign = with(designSaver) { scope.save(editedSystem) }
        assertNotNull(savedDesign)
        assertEquals(editedSystem, designSaver.restore(savedDesign!!))

        val leftMap = mutableStateMapOf(
            2 to WidgetProfileDesign(WidgetDesign.MATERIAL, editedSystem, editedMaterial)
        )
        val mapSaver = leftProfilesSaver(defaults)
        val savedMap = with(mapSaver) { scope.save(leftMap) }
        assertNotNull(savedMap)
        val restoredMap = mapSaver.restore(savedMap!!)
        assertEquals(leftMap[2], restoredMap?.get(2))

        val editorState = WidgetEditorState(84f).apply {
            selectedTabName = "Color Studio"
            customInputValue = "https://example.com"
            activeShortcutSlot = 3
            pendingCustomShortcutTypes["Weather"] = "url"
            pendingCustomShortcutValues["Weather"] = "https://weather.example.com"
        }
        val stateSaver = widgetEditorStateSaver(84f)
        val savedUi = with(stateSaver) { scope.save(editorState) }
        assertNotNull(savedUi)
        val restoredUi = stateSaver.restore(savedUi!!)
        assertNotNull(restoredUi)
        assertEquals("Colors", restoredUi!!.selectedTabName)
        assertEquals("https://example.com", restoredUi.customInputValue)
        assertEquals(3, restoredUi.activeShortcutSlot)
        assertEquals("url", restoredUi.pendingCustomShortcutTypes["Weather"])
        assertEquals("https://weather.example.com", restoredUi.pendingCustomShortcutValues["Weather"])

        val hidden = setOf("com.example.one", "com.example.two")
        val savedHidden = with(StringSetSaver) { scope.save(hidden) }
        assertEquals(hidden, StringSetSaver.restore(savedHidden!!))
    }

    @Test
    fun widgetEditorSaveIsDirtyAwareOverflowHasCheckpointsAndCustomUrlPrefills() {
        prefs.edit()
            .putString("Weather_custom_type", "url")
            .putString("Weather_custom_value", "https://wttr.in")
            .commit()
        compose.mainClock.autoAdvance = false
        compose.setContent {
            IntelligentSearchTheme(darkTheme = false) {
                WidgetSettingsScreen(prefs = prefs, onBack = {})
            }
        }
        compose.settle()

        // Clean state: Save disabled, unified Colors tab always available with Bar Transparency.
        compose.onNodeWithTag("widget_save_button").assertIsNotEnabled()
        compose.onNodeWithText("Colors", useUnmergedTree = true).performClick()
        advanceWindows()
        compose.onNodeWithText("Bar transparency").assertExists()

        // Editing enables Save.
        compose.onAllNodesWithText("Dark", useUnmergedTree = true)[0].performClick()
        advanceWindows()
        compose.onNodeWithTag("widget_save_button").assertIsEnabled()

        // Overflow menu houses Share Setup Code & profile-state actions.
        compose.onNodeWithTag("widget_overflow_button").performClick()
        advanceWindows()
        compose.onNodeWithText("Share setup code").assertExists()
        compose.onNodeWithText("Save profile state").assertExists()
        compose.onNodeWithText("Reset to saved state").assertExists()
        compose.onNodeWithText("Reset to saved state").performClick()
        advanceWindows()

        // Editing an already-configured custom URL prefills the saved URL instead of blanking it.
        compose.onNodeWithText("Shortcuts", useUnmergedTree = true).performClick()
        advanceWindows()
        compose.onNodeWithText("Slot 1 · Google Lens").performClick()
        advanceWindows()
        compose.onAllNodesWithText("Weather", useUnmergedTree = true)[0].performClick()
        advanceWindows()
        compose.onNodeWithText("Custom website (URL)").performClick()
        advanceWindows()
        compose.onNode(hasSetTextAction() and hasAnyAncestor(isDialog()) and hasText("https://wttr.in")).assertExists()
    }

    // -----------------------------------------------------------------------------------------
    // 5. Backup UX (Locked Scaffold, Hardware Security Link, AutoBackup Inline Passphrase)
    // -----------------------------------------------------------------------------------------

    @Test
    fun backupRestoreRendersLockedScaffoldUntilUnlockedAndShowsInlinePassphrasePrompt() {
        HoldableBiometricGateShadow.holdPrompt = true
        compose.mainClock.autoAdvance = false
        val navigated = mutableListOf<Route>()
        compose.setContent {
            IntelligentSearchTheme(darkTheme = false) {
                BackupRestoreScreen(prefs = prefs, onBack = {}, onNavigate = { navigated.add(it) })
            }
        }
        compose.settle(steps = 4)

        // While locked, a proper Scaffold with TopAppBar and lock prompt card renders instead of a blank screen.
        compose.onNodeWithText("Backup").assertExists()
        compose.onNodeWithTag("backup_locked_state").assertExists()
        compose.onNodeWithText("Unlock Backup").assertExists()

        // Unlocking reveals the full backup page, top-bar Hardware Security shield action, and AutoBackup inline passphrase prompt.
        HoldableBiometricGateShadow.approveHeld()
        compose.settle(steps = 6)

        compose.onNodeWithContentDescription("Hardware security").assertExists().performClick()
        compose.settle(steps = 2)
        assertEquals(listOf<Route>(Route.DeviceHealth(DEVICE_HEALTH_TAB_SECURITY)), navigated)

        compose.onNodeWithText("Choose folder and turn on").performClick()
        compose.settle(steps = 4)
        compose.onNodeWithTag("auto_backup_inline_passphrase_prompt").assertExists()
        compose.onNodeWithTag("auto_backup_inline_passphrase_field").assertExists()
    }

    // -----------------------------------------------------------------------------------------
    // 6. DebugScreen Grouping, Accessibility & File Search Undo Polish
    // -----------------------------------------------------------------------------------------

    @Test
    fun debugScreenUsesStructuredSections() {
        compose.setContent {
            IntelligentSearchTheme(darkTheme = false) {
                DebugScreen(prefs = prefs, onBack = {}, onDisableDebug = {})
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Tutorial and Cache").assertExists()
        compose.onNodeWithText("Seasonal Themes and Doodle Previews").assertExists()
        compose.onNodeWithText("Search Fault Injection and HUD").assertExists()
    }

    @Test
    fun resetSettingIconButtonHasMinimum48DpTouchTarget() {
        compose.setContent {
            IntelligentSearchTheme(darkTheme = false) {
                ResetSettingIconButton(contentDescription = "Reset test value", onClick = {})
            }
        }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Reset test value")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun securityPostureAdvicePanelExposesPoliteLiveRegion() {
        val verified = AttestationResult(
            isHardwareAttested = true,
            securityLevel = HardwareSecurityLevel.STRONGBOX,
            attestationChallenge = "",
            certificateCount = 4,
            issuerName = "",
            verifiedBootState = "VERIFIED",
            deviceLocked = true,
            osPatchLevel = 202608,
            isRootVerified = true
        )
        val axes = SecurityPosture.score(
            HardwareSecurityLevel.STRONGBOX,
            verified,
            "2026-08-05",
            LocalDate.of(2026, 10, 22),
            deviceSecure = true
        )
        compose.mainClock.autoAdvance = false
        compose.setContent {
            IntelligentSearchTheme(darkTheme = false) {
                SecurityPostureCard(axes = axes)
            }
        }
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithTag(POSTURE_ADVICE_TAG)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }

    @Test
    fun fileSearchExcludedSubfolderRemovalOffersUndoSnackbar() {
        val parent = "content://com.android.externalstorage.documents/tree/primary%3ADownloads"
        val excluded = "content://com.android.externalstorage.documents/tree/primary%3ADownloads%2FTemp"
        prefs.edit()
            .putStringSet(UserGrantedFiles.KEY_FOLDER_URIS, setOf(parent))
            .put(SettingsManager.FILES_EXCLUDED_FOLDERS, setOf(excluded))
            .commit()
        val displayName = UserGrantedFiles.folderDisplayName(context, excluded)
        compose.setContent {
            IntelligentSearchTheme(darkTheme = false) {
                FileSearchScreen(prefs = prefs, onBack = {})
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText(displayName).performScrollTo().performClick()
        compose.waitForIdle()
        assertFalse(excluded in UserGrantedFiles.excludedFolderUris(prefs))

        compose.onNodeWithText("Undo").assertExists().performClick()
        compose.waitForIdle()
        assertTrue(excluded in UserGrantedFiles.excludedFolderUris(prefs))
    }
}

@Implements(BiometricSearchGate::class)
class HoldableBiometricGateShadow {
    @Implementation fun canPrompt(): Boolean = holdPrompt

    @Implementation
    fun authenticate(
        activity: Activity,
        title: String,
        subtitle: String,
        onSuccess: () -> Unit,
        onFailure: () -> Unit,
        faceFirst: Boolean
    ): CancellationSignal {
        heldSuccess = onSuccess
        return CancellationSignal()
    }

    companion object {
        var holdPrompt = false
        private var heldSuccess: (() -> Unit)? = null

        fun approveHeld() {
            heldSuccess?.invoke()
            heldSuccess = null
        }

        fun reset() {
            holdPrompt = false
            heldSuccess = null
        }
    }
}
