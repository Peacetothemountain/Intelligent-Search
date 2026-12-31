package com.pixel.intelligentsearch.feature.settings
import com.pixel.intelligentsearch.core.util.isRobolectricTest
import com.pixel.intelligentsearch.core.theme.ThemeMode
import com.pixel.intelligentsearch.core.data.settings.get
import com.pixel.intelligentsearch.core.data.SettingsManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.compose.ui.Modifier
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.pixel.intelligentsearch.core.navigation.Route
import com.pixel.intelligentsearch.core.theme.IntelligentSearchTheme
import androidx.activity.enableEdgeToEdge
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@AndroidEntryPoint
class SettingsActivity : ComponentActivity() {
    var isExitingToHome: Boolean = false

    @javax.inject.Inject
    lateinit var widgetUpdater: com.pixel.intelligentsearch.core.system.WidgetUpdater

    @javax.inject.Inject
    lateinit var settingsManager: SettingsManager

    // The settings revision the widgets were last drawn with, so leaving Settings redraws them only after a change.
    // Null when opened to configure a widget, so it is drawn on the way out whatever happened.
    private var lastPushedRevision: Long? = null

    private fun settingsRevision(): Long = runCatching {
        settingsManager.revision
    }.getOrDefault(0L)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        // No session-wide high refresh rate here: pinning it kept the panel at its maximum rate for the whole
        // settings session and defeated LTPO. The system raises the rate for scrolling and animations, and
        // the predictive-back gesture boosts it only while it runs.
        super.onCreate(savedInstanceState)

        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(
                OVERRIDE_TRANSITION_OPEN,
                com.pixel.intelligentsearch.R.anim.slide_in_right,
                com.pixel.intelligentsearch.R.anim.slide_out_left
            )
            overrideActivityTransition(
                OVERRIDE_TRANSITION_CLOSE,
                com.pixel.intelligentsearch.R.anim.slide_in_left,
                com.pixel.intelligentsearch.R.anim.slide_out_right
            )
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(
                com.pixel.intelligentsearch.R.anim.slide_in_right,
                com.pixel.intelligentsearch.R.anim.slide_out_left
            )
        }
        
        val isWidgetConfigure = isWidgetConfigure(intent)
        val appWidgetId = configuredWidgetId(this, intent)
        if (appWidgetId != android.appwidget.AppWidgetManager.INVALID_APPWIDGET_ID) {
            val resultValue = android.content.Intent().putExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            setResult(RESULT_OK, resultValue)
        }
        if (!isWidgetConfigure) lastPushedRevision = settingsRevision()

        // This activity is exported (launcher, widget setup), so page and overlay extras are honoured only when
        // they carry this app's own launch token. Other apps always land on the main settings page.
        val isInternalLaunch = com.pixel.intelligentsearch.core.security.InternalLaunchToken.isInternal(intent)
        val fromSearchOverlay = isInternalLaunch && intent.getBooleanExtra("FROM_SEARCH_OVERLAY", false)
        // The debug page opens only from the overlay's debug code, which carries the launch token like every page.
        val sanitizedScreenKey = if (isInternalLaunch) intent.getStringExtra("extra_screen") else null
        val sanitizedHighlightKey = if (isInternalLaunch) intent.getStringExtra(EXTRA_HIGHLIGHT) else null
        val sanitizedAutoOpenKey = if (isInternalLaunch) intent.getStringExtra(EXTRA_AUTO_OPEN) else null

        // A new user opening the app from the launcher starts on the search screen, where the tutorial begins; its
        // last steps bring them back here, and the Finish Setting Up card greets them once it ends.
        val prefsForTutorial = getSharedPreferences(SettingsManager.PREFS_NAME, Context.MODE_PRIVATE)
        val fromLauncher = intent.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_LAUNCHER)
        // With the search overlay switched off the search screen only forwards to Google, so settings must open.
        if (fromLauncher && TutorialManager.isTutorialActive(prefsForTutorial) &&
            prefsForTutorial[SettingsManager.TUTORIAL_STEP] < com.pixel.intelligentsearch.feature.settings.TutorialManager.FIRST_SETTINGS_STEP &&
            prefsForTutorial[SettingsManager.SEARCH_OVERLAY_ENABLED]
        ) {
            startActivity(
                Intent(this, com.pixel.intelligentsearch.feature.search.SearchActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            )
            finish()
            return
        }
        val initialRoute = if (isWidgetConfigure && sanitizedScreenKey == null) {
            Route.WidgetCustomization
        } else {
            Route.fromKey(sanitizedScreenKey)
        }

        // Translucent from the start only when Gallery is reachable (Route.Main, or Route.Debug which can fall back to
        // Main): Gallery's live wallpaper holes (BlendMode.Clear) need an RGBA surface from attach time, and toggling
        // PixelFormat.OPAQUE <-> TRANSLUCENT dynamically recreates the surface (causing flicker and keeping an opaque
        // buffer on Android 17). Direct launches to other sub-pages (e.g. Widget Customization) stay opaque.
        if (initialRoute == Route.Main || initialRoute == Route.Debug) {
            window.setFormat(android.graphics.PixelFormat.TRANSLUCENT)
            // Compile Settings' AGSL shaders on a background core while Main composes Frame 0.
            if (!isRobolectricTest) {
                lifecycleScope.launch(Dispatchers.Default) {
                    com.pixel.intelligentsearch.feature.tabs.ui.prewarmProgressiveBlurShader()
                    prewarmBugdroidShaders()
                }
            }
        }

        // The search's screen time, and the Wellbeing and Gallery pages found by searching, open the main page on
        // that tab.
        val initialTab = when (sanitizedScreenKey?.lowercase()?.trim()) {
            "wellbeing" -> com.pixel.intelligentsearch.feature.tabs.SettingsTab.Wellbeing
            "gallery" -> com.pixel.intelligentsearch.feature.tabs.SettingsTab.Gallery
            else -> when {
                // The tutorial's tour carries on here on its own tab, so Settings opens straight onto it.
                !TutorialManager.isTutorialActive(prefsForTutorial) -> com.pixel.intelligentsearch.feature.tabs.SettingsTab.Settings
                prefsForTutorial[SettingsManager.TUTORIAL_STEP] == TutorialManager.GALLERY_STEP -> com.pixel.intelligentsearch.feature.tabs.SettingsTab.Gallery
                prefsForTutorial[SettingsManager.TUTORIAL_STEP] == TutorialManager.WELLBEING_STEP -> com.pixel.intelligentsearch.feature.tabs.SettingsTab.Wellbeing
                else -> com.pixel.intelligentsearch.feature.tabs.SettingsTab.Settings
            }
        }

        setContent {
            val settingsViewModel: SettingsViewModel = hiltViewModel()
            val themeFlow = remember(settingsManager) { settingsManager.observe(SettingsManager.THEME) }
            val theme by themeFlow.collectAsStateWithLifecycle(initialValue = remember(settingsManager) { settingsManager[SettingsManager.THEME] })
            val holidayOverrideFlow = remember(settingsManager) { settingsManager.observe(SettingsManager.DEBUG_INCLUDE_HOLIDAY_THEMES) }
            val includeHolidayThemes by holidayOverrideFlow.collectAsStateWithLifecycle(
                initialValue = remember(settingsManager) { settingsManager[SettingsManager.DEBUG_INCLUDE_HOLIDAY_THEMES] }
            )
            val activeThemeMode = ThemeMode.resolve(theme, includeHolidayThemes)
            val darkTheme = activeThemeMode.isDark(isSystemInDarkTheme())

            IntelligentSearchTheme(darkTheme = darkTheme, themeMode = activeThemeMode) {
                com.pixel.intelligentsearch.core.ui.ProvideFoldablePosture {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = androidx.compose.ui.graphics.Color.Transparent,
                    contentColor = MaterialTheme.colorScheme.onBackground
                ) {
                    val prefs = remember { getSharedPreferences(SettingsManager.PREFS_NAME, Context.MODE_PRIVATE) }
                    androidx.compose.runtime.CompositionLocalProvider(
                        com.pixel.intelligentsearch.feature.settings.LocalSettingsViewModel provides settingsViewModel
                    ) {
                        SettingsScreensHub(
                            initialRoute = initialRoute,
                            initialTab = initialTab,
                            initialHighlight = sanitizedHighlightKey,
                            initialAutoOpen = sanitizedAutoOpenKey,
                            fromSearchOverlay = fromSearchOverlay,
                            prefs = prefs,
                            // The hub leaves through this activity itself; this is only its fallback.
                            onBackToLauncher = { finish() },
                            context = this@SettingsActivity
                        )
                    }
                }
                }
            }
        }

        // Pre-compile the 3D storage sphere AGSL shader and warm storage telemetry off-main so tapping
        // Device Health renders Internal Storage on frame 0 alongside Battery and RAM.
        if (!isRobolectricTest) {
            val appCtx = applicationContext
            val openingDiagnostics = initialRoute is Route.DeviceHealth
            lifecycleScope.launch(Dispatchers.Default) {
                if (!openingDiagnostics) kotlinx.coroutines.delay(120L)
                prewarmStorageSphereShader()
                kotlinx.coroutines.withContext(Dispatchers.IO) {
                    prewarmDiagnosticsStorage(appCtx)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Back from App info, say: a permission allowed there is no longer declined.
        if (isRobolectricTest) {
            forgetDeclinesNowAllowed(this)
        } else {
            val appContext = applicationContext
            lifecycleScope.launch(Dispatchers.IO) {
                forgetDeclinesNowAllowed(appContext)
            }
        }
    }

    override fun onPause() {
        super.onPause()
        try {
            val revision = settingsRevision()
            if (revision != lastPushedRevision) {
                widgetUpdater.updateAll()
                lastPushedRevision = revision
            }
        } catch (e: Throwable) {
            android.util.Log.e("SettingsActivity", "Failed to update widgets on pause", e)
        }
    }
    override fun finish() {
        if (isExitingToHome) {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
                super.finish()
            } else {
                super.finish()
                @Suppress("DEPRECATION")
                overridePendingTransition(0, 0)
            }
            return
        }
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(
                OVERRIDE_TRANSITION_CLOSE,
                com.pixel.intelligentsearch.R.anim.slide_in_left,
                com.pixel.intelligentsearch.R.anim.slide_out_right
            )
            super.finish()
        } else {
            super.finish()
            @Suppress("DEPRECATION")
            overridePendingTransition(
                com.pixel.intelligentsearch.R.anim.slide_in_left,
                com.pixel.intelligentsearch.R.anim.slide_out_right
            )
        }
    }

    companion object {
        /** Internal-only intent extra carrying a setting title to highlight on the destination page. */
        internal const val EXTRA_HIGHLIGHT = "extra_highlight"
        /** Internal-only intent extra carrying a dropdown setting title to auto-open on arrival. */
        internal const val EXTRA_AUTO_OPEN = "extra_auto_open"

        /** Whether [intent] is the launcher's request to set up a widget, which waits for this activity's answer. */
        internal fun isWidgetConfigure(intent: Intent?): Boolean =
            intent?.action == android.appwidget.AppWidgetManager.ACTION_APPWIDGET_CONFIGURE

        /**
         * The widget [intent] asks to set up, or [android.appwidget.AppWidgetManager.INVALID_APPWIDGET_ID]. This
         * activity is exported, so a widget id counts only on the launcher's configure action: any app could otherwise
         * send one to reach a widget's setup and have this activity answer it as configured. The id must also be one of
         * this app's bound widgets, as the launcher's always is, so the action alone can't name another app's widget or
         * an unbound id.
         */
        internal fun configuredWidgetId(context: Context, intent: Intent?): Int {
            val invalid = android.appwidget.AppWidgetManager.INVALID_APPWIDGET_ID
            if (intent?.action != android.appwidget.AppWidgetManager.ACTION_APPWIDGET_CONFIGURE) return invalid
            val id = intent.getIntExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID, invalid)
            if (id == invalid) return invalid
            val provider = runCatching {
                android.appwidget.AppWidgetManager.getInstance(context).getAppWidgetInfo(id)?.provider
            }.getOrNull()
            return if (provider?.packageName == context.packageName) id else invalid
        }
    }
}
