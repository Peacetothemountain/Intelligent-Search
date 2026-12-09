package com.pixel.intelligentsearch.feature.settings

import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import com.pixel.intelligentsearch.core.theme.isDark
import com.pixel.intelligentsearch.core.theme.pageContainer
import com.pixel.intelligentsearch.core.data.widget.WidgetDefaults
import com.pixel.intelligentsearch.core.theme.pageTrack
import com.pixel.intelligentsearch.core.data.widget.WidgetDesign
import com.pixel.intelligentsearch.core.data.widget.WidgetDesignSettings
import com.pixel.intelligentsearch.core.data.widget.WidgetElementColors
import com.pixel.intelligentsearch.core.data.widget.WidgetSettingsStore
import com.pixel.intelligentsearch.core.data.widget.WidgetProfileDesign
import com.pixel.intelligentsearch.core.data.widget.WidgetProfiles
import com.pixel.intelligentsearch.feature.widget.WidgetColorRules
import com.pixel.intelligentsearch.feature.widget.getShortcutIconRes
import com.pixel.intelligentsearch.core.data.settings.put
import com.pixel.intelligentsearch.core.data.settings.get
import android.content.SharedPreferences
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import com.pixel.intelligentsearch.core.ui.icons.Icons
import com.pixel.intelligentsearch.core.ui.icons.filled.*
import com.pixel.intelligentsearch.core.ui.icons.outlined.*
import com.pixel.intelligentsearch.core.ui.icons.automirrored.outlined.*
import com.pixel.intelligentsearch.core.ui.icons.automirrored.filled.*
import androidx.compose.ui.res.vectorResource
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import kotlin.math.roundToInt
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.theme.DynamicThemeDetector
import com.pixel.intelligentsearch.core.theme.SearchIconColors
import com.pixel.intelligentsearch.core.ui.expressive.matteShell
import kotlinx.coroutines.launch
import androidx.core.content.edit

// WIDGET SETTINGS SCREEN
// -----------------------------------------------------------------------------------------

@Immutable
private data class SlotPreviewItem(val slotKey: String, val label: String, val resId: Int)

private val DESIGN_STYLE_OPTIONS = listOf("System Default", "Material You (Minimal)")

/**
 * The live preview's pill: its fill, and whether that fill is light, which picks the colors of the icons on it. The
 * fill is opaque, as the widget's is within its backdrop; the backdrop's own opacity is [WidgetPreviewColors.backdropAlpha].
 */
@Immutable
internal data class PreviewPill(val fill: Color, val isLight: Boolean)

/**
 * The preview pill of the design being edited. Whether a theme-colored pill is light or dark comes from
 * the color scheme this screen is drawn with, the same source as its fill, so the icons drawn on it keep their
 * contrast when the app's theme differs from the system's.
 */
@Composable
internal fun previewPill(
    isMaterialDesign: Boolean,
    subtheme: String,
    lockBlack: Boolean,
    accentColor: Color,
    isDynamicColorActive: Boolean
): PreviewPill {
    val appDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val fullChristmas = com.pixel.intelligentsearch.core.theme.LocalThemeMode.current.isFullChristmas
    val resolvedLockedPill = if (fullChristmas) {
        com.pixel.intelligentsearch.core.theme.christmasWidgetColors(appDark).lockedPill
    } else {
        DynamicThemeDetector.resolveWidgetColors(LocalContext.current, appDark).lockedPill
    }
    return previewPill(
        isMaterialDesign, subtheme, lockBlack, accentColor, isDynamicColorActive,
        themedSurface = MaterialTheme.colorScheme.surfaceContainer,
        appDark = appDark,
        lockedPill = Color(resolvedLockedPill)
    )
}

/**
 * [previewPill] with the screen's theme passed in: [themedSurface] fills a theme-colored pill, and [lockedPill] the
 * Material design's locked one ([WidgetColorRules.lockedPill]). The fixed light and dark pills of the System subtheme
 * without dynamic color follow the app's theme ([appDark]), as the widget does: it draws in the app's theme, which the
 * system's dark theme only decides while the app follows the system.
 */
internal fun previewPill(
    isMaterialDesign: Boolean,
    subtheme: String,
    lockBlack: Boolean,
    accentColor: Color,
    isDynamicColorActive: Boolean,
    themedSurface: Color,
    appDark: Boolean,
    lockedPill: Color = Color(WidgetColorRules.LOCKED_PILL)
): PreviewPill {
    val themed = themedSurface.copy(alpha = 1f)
    val custom = accentColor.copy(alpha = 1f)
    val customIsLight = WidgetColorRules.iconsGoDark(accentColor.toArgb())
    val light = Color(0xFFF1F3F4)
    val dark = Color(0xFF303134)
    return if (isMaterialDesign) {
        when {
            lockBlack -> lockedPill.copy(alpha = 1f).let { PreviewPill(it, isLight = WidgetColorRules.iconsGoDark(it.toArgb())) }
            subtheme == "Custom" -> PreviewPill(custom, customIsLight)
            isDynamicColorActive -> PreviewPill(themed, !appDark)
            appDark -> PreviewPill(dark, isLight = false)
            else -> PreviewPill(light, isLight = true)
        }
    } else {
        when (subtheme) {
            "Light" -> PreviewPill(light, isLight = true)
            "Dark" -> PreviewPill(dark, isLight = false)
            "Custom" -> PreviewPill(custom, customIsLight)
            else -> when {
                isDynamicColorActive -> PreviewPill(themed, !appDark)
                appDark -> PreviewPill(dark, isLight = false)
                else -> PreviewPill(light, isLight = true)
            }
        }
    }
}

/** The colors the preview is drawn with: this screen's scheme, and whether the app is dark. */
@Immutable
internal data class PreviewTheme(
    val primary: Color,
    val primaryContainer: Color,
    val surfaceContainer: Color,
    val appDark: Boolean
)

/** Everything the live preview paints for one design, worked out from its draft. */
@Immutable
internal data class WidgetPreviewColors(
    /**
     * How opaque the backdrop (the outline, the pill and the circle, drawn as one group under the icons) is, as the
     * widget fades its backdrop ([WidgetColorRules.backdropAlphas]).
     */
    val backdropAlpha: Float,
    /**
     * The outline around the pill, at its opacity within the backdrop: the Material design's rim, or the System
     * design's accent outline.
     */
    val rim: Color,
    /** The pill, whose fill the Material design's circle shares; opaque within the backdrop. */
    val pill: PreviewPill,
    /** The Accented G style's G, mic, shortcuts and circle icon. */
    val accentPrimary: Color,
    /** What the Material G style's icons are worked out from, the search overlay's way ([SearchIconColors]). */
    val materialIconAccents: SearchIconColors.Accents,
    /** What the System G style tints the shortcuts and the circle's icon. */
    val systemIconTint: Color,
    /** The Custom G style's colors as drawn: Sync All Colors applied, and darker where the widget darkens them. */
    val customIcons: WidgetElementColors,
    /** Whether the mic is the Material You drawing rather than the original one. */
    val usesMaterialYouIcons: Boolean
)

/**
 * What the live preview paints for [draft] on the [isMaterialDesign] design, drawn with [theme], as the widget draws
 * the same settings. [iconAccents] gives the search overlay's icon accents for a light (true) or dark bar
 * ([SearchIconColors.themeAccents]), and [widgetColors] the widget's own colors for a dark (true) or light surface.
 */
internal fun widgetPreviewColors(
    draft: WidgetDesignSettings,
    isMaterialDesign: Boolean,
    theme: PreviewTheme,
    isDynamicColorActive: Boolean,
    iconAccents: (isLight: Boolean) -> SearchIconColors.Accents,
    widgetColors: (isDark: Boolean) -> DynamicThemeDetector.ResolvedWidgetColors
): WidgetPreviewColors {
    val isCustomTheme = draft.subtheme == "Custom"
    val lockBlack = draft.lockBlack
    // The widget colors of the app's theme, which the locked pill with no color picked follows.
    val themeColors = widgetColors(theme.appDark)
    // Locked to a dark color, the bar draws as it always did locked black; to a light one, as a light pill.
    val lockDark = isMaterialDesign && WidgetColorRules.locksDark(draft, themeColors)
    val alphas = WidgetColorRules.backdropAlphas(draft, isMaterialDesign)
    // The outline's alpha as the widget's view takes it (whole steps of 1/255), so the preview is exactly as see-through.
    val rimAlpha = WidgetColorRules.alphaInt(alphas.rim) / 255f
    val accentColor = if (isCustomTheme) Color(draft.customColorInt) else theme.primary

    val materialRim = if (isMaterialDesign) {
        // Locked, the widget rims its pill in the colors of the theme that suits it (dark for a dark pill, light
        // for a light one), whatever the app's theme.
        val lockedDarkTheme = WidgetColorRules.locksDark(draft, themeColors)
        val (rimPrimary, rimContainer) = if (lockBlack && lockedDarkTheme != theme.appDark) {
            widgetColors(lockedDarkTheme).let { Color(it.primary) to Color(it.primaryContainer) }
        } else if (!isDynamicColorActive) {
            Color(themeColors.primary) to Color(themeColors.primaryContainer)
        } else {
            theme.primary to theme.primaryContainer
        }
        when (draft.subtheme) {
            "Custom" -> accentColor.copy(alpha = rimAlpha)
            "Material" -> rimContainer.copy(alpha = rimAlpha)
            else -> rimPrimary.copy(alpha = rimAlpha)
        }
    } else null

    val pill = previewPill(
        isMaterialDesign = isMaterialDesign,
        subtheme = draft.subtheme,
        lockBlack = lockBlack,
        accentColor = accentColor,
        isDynamicColorActive = isDynamicColorActive,
        themedSurface = theme.surfaceContainer,
        appDark = theme.appDark,
        lockedPill = Color(WidgetColorRules.lockedPill(draft, themeColors))
    )
    val isPillLight = pill.isLight

    val isDarkSurface = if (isMaterialDesign) lockDark || !isPillLight else !isPillLight
    val surfaceColors = widgetColors(isDarkSurface)
    // The Custom subtheme's accent and plain icons come from its seed, already in contrast with the pill.
    val customBar = if (isCustomTheme) WidgetColorRules.customBarColors(draft, isMaterialDesign, themeColors) else null

    val accentPrimary = customBar?.let { Color(it.accent) }
        ?: Color(WidgetColorRules.iconColor(surfaceColors.primary, isMaterialDesign, lockDark, isPillLight, 32.0))
    // The System design's optional outline is its accent, as see-through as its pill: the backdrop fades both.
    val rim = materialRim ?: accentPrimary.copy(alpha = rimAlpha)

    val systemIconTint = when {
        customBar != null -> Color(customBar.plainIcon)
        isPillLight && !lockDark -> Color(surfaceColors.onSurface)
        else -> Color.White
    }
    return WidgetPreviewColors(
        backdropAlpha = alphas.backdrop,
        rim = rim,
        pill = pill,
        accentPrimary = accentPrimary,
        materialIconAccents = WidgetColorRules.materialIconAccents(draft, isPillLight, iconAccents),
        systemIconTint = systemIconTint,
        customIcons = WidgetColorRules.customIconColors(draft, isMaterialDesign, isPillLight, themeColors),
        usesMaterialYouIcons = WidgetColorRules.usesMaterialYouIcons(isMaterialDesign, draft.gIconTheme, isPillLight, draft.subtheme)
    )
}

@Composable
fun WidgetSettingsScreen(prefs: SharedPreferences, onBack: () -> Unit) {
    val context = LocalContext.current
    val widgetSettingsViewModel = LocalSettingsViewModel.current
    val density = androidx.compose.ui.platform.LocalDensity.current
    // State the editor's sections share; sections bind it under these names so their code reads the same.
    val ui = remember { WidgetEditorState(initialSlotItemHeightPx = with(density) { 84.dp.toPx() }) }
    val pendingCustomShortcutTypes = ui.pendingCustomShortcutTypes
    val pendingCustomShortcutValues = ui.pendingCustomShortcutValues
    
    // Discover is the Google app's feed, so it's offered only while the Google app is installed.
    val discoverAvailable by produceState(initialValue = false, context) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            com.pixel.intelligentsearch.feature.widget.isDiscoverAvailable(context)
        }
    }
    val appIsDark = MaterialTheme.colorScheme.isDark
    val res = androidx.compose.ui.platform.LocalResources.current
    val shortcutOptions = remember(context, res, discoverAvailable, appIsDark) {
        val theme = context.theme
        listOfNotNull(
            "None" to Symbols.Filled.Close,
            "Google Lens" to ImageVector.vectorResource(theme, res, com.pixel.intelligentsearch.R.drawable.ic_camera),
            "Live" to ImageVector.vectorResource(theme, res, com.pixel.intelligentsearch.R.drawable.ic_search_lens_expressive),
            "Translate (text)" to Symbols.Filled.Translate,
            "Translate (camera)" to Symbols.Filled.DocumentScanner,
            "Song Search" to Symbols.Filled.MusicNote,
            "Weather" to Symbols.Filled.WbSunny,
            "Sports" to Symbols.Filled.SportsBasketball,
            "Dictionary" to Symbols.AutoMirrored.Filled.MenuBook,
            "Homework" to Symbols.Filled.School,
            "Finance" to Symbols.AutoMirrored.Filled.TrendingUp,
            "Saved" to Symbols.Filled.Bookmark,
            "News" to Symbols.AutoMirrored.Filled.Article,
            "Calculator" to Symbols.Filled.Calculate,
            "Voice Nebula" to ImageVector.vectorResource(theme, res, com.pixel.intelligentsearch.R.drawable.ic_voice_nebula),
            ("Discover" to Symbols.Filled.Explore).takeIf { discoverAvailable }
        )
    }

    val themeStyleState = remember { mutableStateOf(prefs[SettingsManager.WIDGET_THEME_STYLE]) }
    var localThemeStyle by themeStyleState
    val isSystem = localThemeStyle == "System Default"

    // Each design is edited as one value. WidgetSettingsStore owns the stored keys and the fallbacks to the keys
    // older versions shared between designs; the widget renderer reads the same store.
    val isDynamicActive = remember(context) { DynamicThemeDetector.isDynamicColorActive(context) }
    val defaultUserMaterialColor = MaterialTheme.colorScheme.primary.toArgb()
    val widgetStore = remember(prefs) { WidgetSettingsStore(prefs) }
    val systemDraft = remember {
        mutableStateOf(widgetStore.load(WidgetDesign.SYSTEM, WidgetDefaults(defaultUserMaterialColor, isDynamicActive)))
    }
    val materialDraft = remember {
        mutableStateOf(widgetStore.load(WidgetDesign.MATERIAL, WidgetDefaults(defaultUserMaterialColor, isDynamicActive)))
    }

    // The design being edited; isolated sub-composables read its fields so slider drags never recompose the screen.
    val activeDraft = if (isSystem) systemDraft else materialDraft
    val fields = remember(isSystem) { WidgetDraftFields(activeDraft, materialDraft) }
    val colors = remember(isSystem) { WidgetColorSelection() }
    val view = androidx.compose.ui.platform.LocalView.current
    val hapticEngine = remember(context) { com.pixel.intelligentsearch.core.haptics.PixelHapticEngine.get(context) }
    val coroutineScope = rememberCoroutineScope()

    // What was last loaded or saved, to tell whether there are unsaved changes.
    var savedThemeStyle by remember { mutableStateOf(localThemeStyle) }
    var savedSystem by remember { mutableStateOf(systemDraft.value) }
    var savedMaterial by remember { mutableStateOf(materialDraft.value) }

    // The widget's design profiles, as Application Search's pill profiles work. The profile on the widget is the one
    // last saved; picking another puts its design in the editor, and Save puts it on the widget.
    val profiles = remember(prefs) { WidgetProfiles(prefs, WidgetDefaults(defaultUserMaterialColor, isDynamicActive)) }
    var widgetProfile by remember { mutableIntStateOf(profiles.activeProfile) }
    var activeProfile by remember { mutableIntStateOf(widgetProfile) }
    // Profiles left with changes during this visit: Save keeps them, leaving without saving discards them.
    val leftProfiles = remember { mutableStateMapOf<Int, WidgetProfileDesign>() }
    fun designOf(style: String) = if (style == "System Default") WidgetDesign.SYSTEM else WidgetDesign.MATERIAL
    fun editorDesign() = WidgetProfileDesign(designOf(localThemeStyle), systemDraft.value, materialDraft.value)
    fun widgetDesign() = WidgetProfileDesign(designOf(savedThemeStyle), savedSystem, savedMaterial)
    fun loadDesign(design: WidgetProfileDesign) {
        localThemeStyle = design.design.themeStyle
        systemDraft.value = design.system
        materialDraft.value = design.material
    }
    fun switchProfile(id: Int) {
        if (id == activeProfile) return
        val leaving = editorDesign()
        if (leaving == profiles.design(activeProfile, widgetDesign())) leftProfiles.remove(activeProfile) else leftProfiles[activeProfile] = leaving
        loadDesign(leftProfiles.remove(id) ?: profiles.design(id, widgetDesign()))
        activeProfile = id
    }
    LaunchedEffect(profiles) { profiles.ensureDefaultSaved(widgetDesign()) }

    val hasUnsavedChanges by remember {
        derivedStateOf {
            localThemeStyle != savedThemeStyle ||
                systemDraft.value != savedSystem ||
                materialDraft.value != savedMaterial ||
                activeProfile != widgetProfile ||
                leftProfiles.isNotEmpty() ||
                pendingCustomShortcutTypes.isNotEmpty() ||
                pendingCustomShortcutValues.isNotEmpty()
        }
    }
    var showUnsavedChangesDialog by remember { mutableStateOf(false) }

    val saveSettings: () -> Unit = {
        val editor = prefs.edit()
        for ((key, type) in pendingCustomShortcutTypes) {
            editor.putString("${key}_custom_type", type)
            if (type == "default") {
                editor.remove("${key}_custom_value")
            }
        }
        for ((key, value) in pendingCustomShortcutValues) {
            if (pendingCustomShortcutTypes[key] != "default") {
                editor.putString("${key}_custom_value", value)
            }
        }
        pendingCustomShortcutTypes.clear()
        pendingCustomShortcutValues.clear()

        // Both designs are persisted so edits made on the other tab before switching aren't lost. A design only
        // counts as saved once it differs from what was loaded, which keeps the legacy-key fallbacks intact for a
        // design the user never touched. Element colors are stored per design only; the old shared
        // "widget_custom_*" keys stay as the fallback for a design that has never been saved.
        val system = systemDraft.value
        val material = materialDraft.value
        if (isSystem || system != savedSystem) widgetStore.save(WidgetDesign.SYSTEM, system, editor)
        if (!isSystem || material != savedMaterial) widgetStore.save(WidgetDesign.MATERIAL, material, editor)

        // The profile being edited goes on the widget; the one it replaces, and any left with changes, keep theirs.
        profiles.commit(editor, activeProfile, leftProfiles.toMap(), previousLive = widgetDesign())

        val activeStyle = if (isSystem) "System Default" else "Material You (Minimal)"
        editor
            .put(SettingsManager.WIDGET_THEME_STYLE, activeStyle)
            .apply()
        widgetSettingsViewModel?.updateSetting(SettingsManager.WIDGET_THEME_STYLE, activeStyle)
        updateWidgets(context)
        android.widget.Toast.makeText(
            context,
            if (isSystem) "System design saved." else "Material design saved.",
            android.widget.Toast.LENGTH_SHORT
        ).show()
        savedThemeStyle = localThemeStyle
        savedSystem = system
        savedMaterial = material
        widgetProfile = activeProfile
        leftProfiles.clear()
    }

    // The Doodles switch applies at once to the profile on the widget: the doodle goes from (or comes back to) the
    // search bar as the switch moves, and stays that way with no Save. Its old way, a draft until Save, read as the
    // switch turning itself back on. On another profile it is part of that profile's draft, like any other change.
    val applyDoodlesNow: (Boolean) -> Unit = { show ->
        if (activeProfile == widgetProfile) {
            widgetStore.saveShowDoodles(if (isSystem) WidgetDesign.SYSTEM else WidgetDesign.MATERIAL, show)
            if (isSystem) savedSystem = savedSystem.copy(showDoodles = show) else savedMaterial = savedMaterial.copy(showDoodles = show)
            updateWidgets(context)
        }
    }

    // Adding the widget from here: the launcher previews, and places, the saved design, so the design in the preview
    // is saved first. With unsaved changes the user is asked ([SaveBeforePinDialog]) rather than saved silently.
    var showSaveBeforePinDialog by remember { mutableStateOf(false) }
    // Sharing the editor's look as a code, or loading one someone sent into the profile being edited.
    var showSetupCodeDialog by remember { mutableStateOf(false) }
    if (showSetupCodeDialog) {
        WidgetSetupCodeDialog(
            profile = activeProfile,
            code = { com.pixel.intelligentsearch.core.data.widget.WidgetSetupCode.encode(editorDesign()) },
            read = {
                com.pixel.intelligentsearch.core.data.widget.WidgetSetupCode.decode(
                    it, editorDesign(), WidgetDefaults(defaultUserMaterialColor, isDynamicActive)
                )
            },
            onUse = { loadDesign(it) },
            onDismiss = { showSetupCodeDialog = false }
        )
    }
    val pinWidget: () -> Unit = {
        val isMaterial = !isSystem
        coroutineScope.launch {
            val requested = com.pixel.intelligentsearch.feature.widget.PinWidgetReceiver
                .requestPinWidget(context, isMaterial = isMaterial)
            if (!requested) {
                android.widget.Toast.makeText(
                    context,
                    "Your launcher doesn't support adding widgets from apps.",
                    android.widget.Toast.LENGTH_SHORT
                ).show()
            }
        }
    }
    if (showSaveBeforePinDialog) {
        SaveBeforePinDialog(
            onSaveAndAdd = {
                showSaveBeforePinDialog = false
                saveSettings()
                pinWidget()
            },
            onDismiss = { showSaveBeforePinDialog = false }
        )
    }

    var suppressUnsavedWarning by remember(prefs) {
        mutableStateOf(prefs.getBoolean("widget_suppress_unsaved_warning", false))
    }

    val handleBack = {
        val suppressed = suppressUnsavedWarning || prefs.getBoolean("widget_suppress_unsaved_warning", false)
        if (hasUnsavedChanges && !suppressed) {
            showUnsavedChangesDialog = true
        } else {
            onBack()
        }
    }

    BackHandler(enabled = hasUnsavedChanges && !suppressUnsavedWarning) {
        showUnsavedChangesDialog = true
    }

    if (showUnsavedChangesDialog) {
        WarningCard(
            title = "Discard Unsaved Changes?",
            message = "You have unsaved customizations. If you leave now, none of your changes will be applied.",
            acceptLabel = "Save",
            onAccept = {
                showUnsavedChangesDialog = false
                saveSettings()
                onBack()
            },
            onDiscard = {
                showUnsavedChangesDialog = false
                onBack()
            },
            onDontShowAgain = {
                suppressUnsavedWarning = true
                prefs.edit { putBoolean("widget_suppress_unsaved_warning", true) }
                showUnsavedChangesDialog = false
                onBack()
            },
            onDismissRequest = { showUnsavedChangesDialog = false }
        )
    }

    // At large text the bar's buttons leave the title too little room; it then has a line of its own under the bar.
    var titleFitsInBar by remember { mutableStateOf(true) }

    Scaffold(containerColor = Color.Transparent, topBar = {
            SettingsTopBar(
                "Widget Customization",
                onBack = handleBack,
                smallTitle = true,
                onTitleFitsInBar = { titleFitsInBar = it },
                actions = {
                    IconButton(onClick = { showSetupCodeDialog = true }) {
                        Icon(Icons.Outlined.Share, contentDescription = "Share or Use a Setup Code")
                    }
                    // As on Application Search: Reset puts the profile's saved state in the editor (Save puts it on
                    // the widget), and the save button records the editor's design as that saved state.
                    ProfileStateActions(
                        profile = activeProfile,
                        onReset = {
                            pendingCustomShortcutTypes.clear()
                            pendingCustomShortcutValues.clear()
                            loadDesign(profiles.savedState(activeProfile, widgetDesign()))
                        },
                        onSave = { profiles.saveState(activeProfile, editorDesign()) }
                    )
                    val canPinWidget by produceState(initialValue = false, context) {
                        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            android.appwidget.AppWidgetManager.getInstance(context)?.isRequestPinAppWidgetSupported == true
                        }
                    }
                    if (canPinWidget) {
                        IconButton(
                            onClick = {
                                // The launcher previews the saved design: changes in the preview are saved first.
                                if (hasUnsavedChanges) showSaveBeforePinDialog = true else pinWidget()
                            }
                        ) {
                            Icon(Symbols.AutoMirrored.Outlined.AddToHomeScreen, contentDescription = "Add Widget to Home Screen")
                        }
                    }
                    TextButton(onClick = saveSettings) {
                        Text("Save", color = MaterialTheme.colorScheme.onSurface)
                    }
                }
            )
        }
    ) { padding ->
        BoxWithConstraints(modifier = Modifier.fillMaxSize().padding(padding)) {
        // Where the preview, profiles and selectors pinned at the top would leave the tab little or no room (a phone
        // on its side, or large text and display size, where the pinned part alone can be taller than the window), the
        // whole page scrolls as one instead, so every control can be reached. The pinned part is measured where the
        // tab starts, which is the same whether the page scrolls or not.
        var pinnedHeightPx by remember { mutableIntStateOf(0) }
        val pinnedHeight = with(density) { pinnedHeightPx.toDp() }
        val scrollsAsOne = maxHeight < WIDGET_EDITOR_PINNED_MIN_HEIGHT || maxHeight - pinnedHeight < WIDGET_EDITOR_TAB_MIN_HEIGHT
        val isMaterialDesign = !isSystem
        // Color Studio holds the search bar's palette (Custom subtheme) and, on the Material design, the Inner
        // Pill & Circle's: derivedStateOf ensures dragging sliders never recomposes the screen or tab bar.
        val hasColorStudio by remember(activeDraft, isMaterialDesign) {
            derivedStateOf { isMaterialDesign || activeDraft.value.subtheme == "Custom" }
        }
        val activeTabName by remember(ui, activeDraft, isMaterialDesign) {
            derivedStateOf {
                val colorStudioAvailable = isMaterialDesign || activeDraft.value.subtheme == "Custom"
                when (val name = ui.selectedTabName) {
                    "Appearance", "Shortcuts" -> name
                    "Color Studio" -> if (colorStudioAvailable) name else "Appearance"
                    else -> "Appearance"
                }
            }
        }
        // Remember the fallback, so a tab that comes back later (picking Custom again) doesn't reopen on its own.
        LaunchedEffect(activeTabName) {
            if (ui.selectedTabName != activeTabName) ui.selectedTabName = activeTabName
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (scrollsAsOne) Modifier.verticalScroll(rememberScrollState(), enabled = ui.draggingSlotKey == null)
                    else Modifier
                )
        ) {
            if (!titleFitsInBar) {
                SettingsPageTitleBelowBar(
                    "Widget Customization",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Normal
                )
            }
            WidgetLivePreviewCard(
                activeDraft = activeDraft,
                isMaterialDesign = isMaterialDesign,
                isDynamicActive = isDynamicActive
            )

            WidgetTopControls(
                activeProfile = activeProfile,
                onSelectProfile = { id -> switchProfile(id) },
                themeStyle = localThemeStyle,
                onSelectThemeStyle = { localThemeStyle = it },
                fields = fields,
                activeDraft = activeDraft,
                hasColorStudio = hasColorStudio,
                activeTabName = activeTabName,
                onSelectTab = { ui.selectedTabName = it }
            )

            WidgetTabBody(
                activeTabName = activeTabName,
                scrollsAsOne = scrollsAsOne,
                fields = fields,
                activeDraft = activeDraft,
                ui = ui,
                colors = colors,
                themeStyleState = themeStyleState,
                isMaterialDesign = isMaterialDesign,
                isDynamicActive = isDynamicActive,
                view = view,
                hapticEngine = hapticEngine,
                coroutineScope = coroutineScope,
                density = density,
                shortcutOptions = shortcutOptions,
                onShowDoodlesChanged = applyDoodlesNow,
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (scrollsAsOne) Modifier else Modifier.weight(1f))
                    .onPlaced { pinnedHeightPx = it.positionInParent().y.roundToInt() }
            )

            WidgetEditorDialogs(fields = fields, ui = ui, colors = colors, shortcutOptions = shortcutOptions, prefs = prefs)
        }
        }
    }
}

@Composable
private fun WidgetLivePreviewCard(
    activeDraft: State<WidgetDesignSettings>,
    isMaterialDesign: Boolean,
    isDynamicActive: Boolean
) {
    val context = LocalContext.current
    // Live Preview Card (Pinned at the top for real-time visual feedback), on the preview stage (the page's own
    // color in dark, the lightest surface in light), with only the matte grain added.
    val previewShellLook = com.pixel.intelligentsearch.core.ui.expressive.rememberMatteShellLook(
        containerColor = widgetPreviewStageColor(),
        border = null
    )
    val previewDraft = activeDraft.value
    val computedCustomColorInt = previewDraft.customColorInt
    val previewTheme = PreviewTheme(
        primary = MaterialTheme.colorScheme.primary,
        primaryContainer = MaterialTheme.colorScheme.primaryContainer,
        surfaceContainer = MaterialTheme.colorScheme.surfaceContainer,
        appDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    )
    val activeThemeMode = com.pixel.intelligentsearch.core.theme.LocalThemeMode.current
    val fullChristmasPreview = activeThemeMode.isFullChristmas
    val festivePreview = activeThemeMode.isFestive
    val effectivePreviewDraft = if (fullChristmasPreview) {
        previewDraft.copy(
            subtheme = if (isMaterialDesign) "Material" else "System",
            gIconTheme = "Material G Icon",
            lockBlack = false
        )
    } else {
        previewDraft
    }
    // Worked out by the widget's own rules, so the preview shows what the widget will draw.
    val previewColors = remember(effectivePreviewDraft, isMaterialDesign, previewTheme, isDynamicActive, fullChristmasPreview, context) {
        widgetPreviewColors(
            draft = effectivePreviewDraft,
            isMaterialDesign = isMaterialDesign,
            theme = previewTheme,
            isDynamicColorActive = isDynamicActive,
            iconAccents = { isLight ->
                if (fullChristmasPreview) {
                    val c = com.pixel.intelligentsearch.core.theme.christmasWidgetColors(isDark = !isLight)
                    SearchIconColors.Accents(c.primary, c.secondary, c.tertiary)
                } else {
                    SearchIconColors.themeAccents(context, isLight)
                }
            }
        ) { isDark ->
            if (fullChristmasPreview) com.pixel.intelligentsearch.core.theme.christmasWidgetColors(isDark)
            else DynamicThemeDetector.resolveWidgetColors(context, isDark)
        }
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .height(150.dp)
            .matteShell(previewShellLook, RoundedCornerShape(24.dp)),
        contentAlignment = Alignment.Center
    ) {
        val isCustomTheme = previewDraft.subtheme == "Custom" && !fullChristmasPreview
        // The wave behind the preview takes the custom color as picked, opacity and all.
        val waveColor = if (isCustomTheme) {
            Color(computedCustomColorInt)
        } else {
            MaterialTheme.colorScheme.primary
        }

        GeminiCornerSwipeWaveLayer(
            colorPrimary = waveColor,
            colorSecondary = waveColor,
            colorTertiary = waveColor,
            colorAccent = waveColor,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(48.dp)
                .clip(RoundedCornerShape(bottomStart = 24.dp, bottomEnd = 24.dp))
        )

        val effectiveGIconTheme = if (fullChristmasPreview) "Material G Icon" else previewDraft.gIconTheme
        val isPreviewPillLight = previewColors.pill.isLight

        val gPrimary = previewColors.accentPrimary
        // The Material G style's icons are the search overlay's, worked out from these.
        val mPrimary = Color(previewColors.materialIconAccents.primary)
        val mSecondary = Color(previewColors.materialIconAccents.secondary)
        val mTertiary = Color(previewColors.materialIconAccents.tertiary)

        // The bar's outline and corners, as the widget draws them.
        val barShape = com.pixel.intelligentsearch.feature.widget.WidgetBarShape.of(previewDraft, isMaterialDesign)
        val showsCircle = previewDraft.actionIcon != "None" && isMaterialDesign
        // As the widget: the backgrounds are one backdrop behind the icons, faded at once, and the icons
        // over it are laid out on the same lines without backgrounds of their own.
        Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            WidgetPreviewBackdrop(
                colors = previewColors,
                shape = barShape,
                showsCircle = showsCircle,
                modifier = Modifier.matchParentSize()
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(barShape.outline.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(barShape.pillHeight.dp)
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (previewDraft.showGIcon) {
                        val isAccented = effectiveGIconTheme == "Accented G Icon"
                        val isCustom = effectiveGIconTheme == "Custom G Icon" && !previewDraft.keepSystemG
                        val useOriginalGIcon = effectiveGIconTheme == "System G Icon" ||
                            (effectiveGIconTheme == "Custom G Icon" && previewDraft.keepSystemG)
                        val customGColorObj = Color(previewColors.customIcons.gIcon)
                        ComposeGIcon(
                            modifier = Modifier.size(24.dp),
                            primaryColor = if (isCustom) customGColorObj else mPrimary,
                            secondaryColor = if (isCustom) customGColorObj else mSecondary,
                            tertiaryColor = if (isCustom) customGColorObj else mTertiary,
                            isAccented = isAccented || isCustom,
                            accentColor = if (isCustom) customGColorObj else gPrimary,
                            fallbackTint = if (isCustom) customGColorObj else Color.Unspecified,
                            useOriginalColors = useOriginalGIcon,
                            isPillLight = isPreviewPillLight
                        )
                    }

                    Spacer(Modifier.weight(1f))

                    val useMaterialYouIcons = previewColors.usesMaterialYouIcons
                    val localSlotOrderStr = previewDraft.slotOrder
                    val localShowVoice = previewDraft.showVoice
                    val localShortcut1 = previewDraft.shortcut1
                    val localShortcut2 = previewDraft.shortcut2
                    val localShortcut3 = previewDraft.shortcut3
                    val previewItemsList = remember(
                        localSlotOrderStr,
                        localShowVoice,
                        localShortcut1,
                        localShortcut2,
                        localShortcut3,
                        useMaterialYouIcons
                    ) {
                        val slotOrder = localSlotOrderStr.split(",").filter { it.isNotBlank() }
                        buildList(slotOrder.size) {
                            slotOrder.forEach { key ->
                                when (key) {
                                    "mic" -> {
                                        if (localShowVoice) {
                                            val micRes = if (useMaterialYouIcons) {
                                                com.pixel.intelligentsearch.R.drawable.ic_mic
                                            } else {
                                                com.pixel.intelligentsearch.R.drawable.ic_mic_original
                                            }
                                            add(SlotPreviewItem("mic", "Voice Search", micRes))
                                        }
                                    }
                                    "shortcut1" -> {
                                        if (localShortcut1 != "None") {
                                            add(SlotPreviewItem("shortcut1", localShortcut1, getShortcutIconRes(localShortcut1, useMaterialYouIcons)))
                                        }
                                    }
                                    "shortcut2" -> {
                                        if (localShortcut2 != "None") {
                                            add(SlotPreviewItem("shortcut2", localShortcut2, getShortcutIconRes(localShortcut2, useMaterialYouIcons)))
                                        }
                                    }
                                    "shortcut3" -> {
                                        if (localShortcut3 != "None") {
                                            add(SlotPreviewItem("shortcut3", localShortcut3, getShortcutIconRes(localShortcut3, useMaterialYouIcons)))
                                        }
                                    }
                                }
                            }
                        }
                    }

                    val hasCustomShortcuts = effectiveGIconTheme == "Custom G Icon"
                    val isMaterial = effectiveGIconTheme == "Material G Icon"
                    val isAccentedTheme = effectiveGIconTheme == "Accented G Icon"
                    val sysTint = previewColors.systemIconTint

                    previewItemsList.forEachIndexed { idx, item ->
                        if (idx > 0) {
                            Spacer(modifier = Modifier.width(16.dp))
                        }

                        val scPrimary: Color
                        val scSecondary: Color
                        val scTertiary: Color
                        if (hasCustomShortcuts) {
                            val icons = previewColors.customIcons
                            val scColor = when (item.slotKey) {
                                "mic" -> icons.mic
                                "shortcut1" -> icons.shortcut1
                                "shortcut2" -> icons.shortcut2
                                "shortcut3" -> icons.shortcut3
                                else -> icons.gIcon
                            }
                            val customScColorObj = Color(scColor)
                            scPrimary = customScColorObj
                            scSecondary = customScColorObj
                            scTertiary = customScColorObj
                        } else if (isAccentedTheme) {
                            scPrimary = gPrimary
                            scSecondary = gPrimary
                            scTertiary = gPrimary
                        } else if (isMaterial) {
                            scPrimary = mPrimary
                            scSecondary = mSecondary
                            scTertiary = mTertiary
                        } else {
                            scPrimary = sysTint
                            scSecondary = sysTint
                            scTertiary = sysTint
                        }
                        ComposeThemedShortcutIcon(
                            resId = item.resId,
                            contentDescription = item.label,
                            primaryColor = scPrimary,
                            secondaryColor = scSecondary,
                            tertiaryColor = scTertiary,
                            isMaterialTheme = isMaterial,
                            modifier = Modifier.size(24.dp),
                            isPillLight = isPreviewPillLight,
                            fallbackTint = if (isMaterial) gPrimary else scPrimary
                        )
                    }
                }

                if (showsCircle) {
                    Spacer(Modifier.width(8.dp))
                    Box(
                        modifier = Modifier.size(48.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        val hasCustomAction = effectiveGIconTheme == "Custom G Icon"
                        val actPrimary: Color
                        val actSecondary: Color
                        val actTertiary: Color
                        val actQuaternary: Color
                        if (hasCustomAction) {
                            val customActColorObj = Color(previewColors.customIcons.action)
                            actPrimary = customActColorObj
                            actSecondary = customActColorObj
                            actTertiary = customActColorObj
                            actQuaternary = customActColorObj
                        } else when (effectiveGIconTheme) {
                            "Accented G Icon" -> {
                                actPrimary = gPrimary
                                actSecondary = gPrimary
                                actTertiary = gPrimary
                                actQuaternary = gPrimary
                            }
                            "Material G Icon" -> {
                                actPrimary = mPrimary
                                actSecondary = mSecondary
                                actTertiary = mTertiary
                                actQuaternary = mPrimary
                            }
                            else -> {
                                val sysActionTint = previewColors.systemIconTint
                                actPrimary = sysActionTint
                                actSecondary = sysActionTint
                                actTertiary = sysActionTint
                                actQuaternary = sysActionTint
                            }
                        }
                        ComposeActionIcon(
                            iconType = previewDraft.actionIcon,
                            modifier = Modifier.size(24.dp),
                            primaryColor = actPrimary,
                            secondaryColor = actSecondary,
                            tertiaryColor = actTertiary,
                            quaternaryColor = actQuaternary,
                            isMaterialTheme = (effectiveGIconTheme == "Material G Icon"),
                            isPillLight = isPreviewPillLight
                        )
                    }
                }
            }
            if (festivePreview) {
                com.pixel.intelligentsearch.core.ui.FestiveWidgetGarlandPreview(
                    cornerRadiusDp = barShape.outerRadius.toFloat(),
                    isDarkPill = !isPreviewPillLight,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .clip(RoundedCornerShape(barShape.outerRadius.dp))
                )
            }
        }
    }
}

@Composable
private fun WidgetTopControls(
    activeProfile: Int,
    onSelectProfile: (Int) -> Unit,
    themeStyle: String,
    onSelectThemeStyle: (String) -> Unit,
    fields: WidgetDraftFields,
    activeDraft: State<WidgetDesignSettings>,
    hasColorStudio: Boolean,
    activeTabName: String,
    onSelectTab: (String) -> Unit
) {
    val isSystem = themeStyle == "System Default"

    // Widget Profiles: five whole designs to switch between, as on Application Search.
    ProfileSelector(
        count = WidgetProfiles.PROFILE_COUNT,
        selected = activeProfile,
        onSelect = onSelectProfile,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
    )

    // System vs Material Design Switcher, in a settings card as it always was.
    SettingsCard(
        // 12dp more inset than the card's own 4dp.
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
        lit = false
    ) {
        ShellSelector(
            options = DESIGN_STYLE_OPTIONS,
            selected = if (isSystem) "System Default" else "Material You (Minimal)",
            // Only shows the other design; its own settings, like the Material design's Inner Pill & Circle
            // State, stay as the user left them.
            onSelect = onSelectThemeStyle,
            itemHeight = 44.dp,
            indicatorShape = RoundedCornerShape(24.dp)
        ) { option, isSel ->
            // Wraps between its words at large text rather than spill out of its half.
            OneLineLabel(
                if (option == "System Default") "System Design" else "Material Design",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (isSel) FontWeight.Bold else FontWeight.Normal
            )
        }
    }

    // The subtheme pills, above the tabs since they decide what the tabs hold (Color Studio needs Custom).
    WidgetSubthemeBar(
        fields = fields,
        activeDraft = activeDraft,
        themeStyle = themeStyle,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
    )

    // Material 3 Expressive Segmented Tab Bar: each tab's outlined icon, and the filled one it shows while selected.
    val tabs = remember(hasColorStudio) {
        listOfNotNull(
            Triple("Appearance", Symbols.Outlined.Palette, Symbols.Filled.Palette),
            if (hasColorStudio) Triple("Color Studio", Symbols.Outlined.Tune, Symbols.Filled.Tune) else null,
            Triple("Shortcuts", Symbols.Outlined.Widgets, Symbols.Filled.Widgets)
        )
    }

    ShellSelector(
        options = tabs,
        selected = tabs.first { it.first == activeTabName },
        onSelect = { onSelectTab(it.first) },
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        itemHeight = 44.dp,
        role = androidx.compose.ui.semantics.Role.Tab,
        // The tab bar's own track, with the matte grain added.
        containerColor = MaterialTheme.colorScheme.pageTrack(0.5f),
        shape = RoundedCornerShape(28.dp),
        indicatorShape = RoundedCornerShape(24.dp)
    ) { tab, isSel ->
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 4.dp)
        ) {
            Icon(
                imageVector = if (isSel) tab.third else tab.second,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = tab.first,
                autoSize = oneLineAutoSize(MaterialTheme.typography.labelMedium),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (isSel) FontWeight.Bold else FontWeight.Normal,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun WidgetSubthemeBar(
    fields: WidgetDraftFields,
    activeDraft: State<WidgetDesignSettings>,
    themeStyle: String,
    modifier: Modifier = Modifier
) {
    val computedCustomColorInt by remember(activeDraft) {
        derivedStateOf { activeDraft.value.customColorInt }
    }
    WidgetSubthemeSelector(
        fields = fields,
        themeStyle = themeStyle,
        computedCustomColorInt = computedCustomColorInt,
        modifier = modifier
    )
}

@Composable
private fun WidgetTabBody(
    activeTabName: String,
    scrollsAsOne: Boolean,
    fields: WidgetDraftFields,
    activeDraft: State<WidgetDesignSettings>,
    ui: WidgetEditorState,
    colors: WidgetColorSelection,
    themeStyleState: MutableState<String>,
    isMaterialDesign: Boolean,
    isDynamicActive: Boolean,
    view: android.view.View,
    hapticEngine: com.pixel.intelligentsearch.core.haptics.PixelHapticEngine,
    coroutineScope: kotlinx.coroutines.CoroutineScope,
    density: androidx.compose.ui.unit.Density,
    shortcutOptions: List<Pair<String, ImageVector>>,
    onShowDoodlesChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    // Scrollable Content for Active Tab: its own scroll under the pinned top, or part of the page's.
    Box(modifier = modifier) {
        Column(
            modifier = Modifier
                .then(
                    if (scrollsAsOne) Modifier.fillMaxWidth()
                    else Modifier.fillMaxSize().verticalScroll(rememberScrollState(), enabled = ui.draggingSlotKey == null)
                )
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            when (activeTabName) {
                "Appearance" -> WidgetAppearanceTab(
                    fields = fields,
                    ui = ui,
                    colors = colors,
                    themeStyle = themeStyleState,
                    view = view,
                    hapticEngine = hapticEngine,
                    onShowDoodlesChanged = onShowDoodlesChanged
                )

                "Color Studio" -> WidgetColorStudioTabHost(
                    fields = fields,
                    activeDraft = activeDraft,
                    ui = ui,
                    isMaterialDesign = isMaterialDesign,
                    isDynamicActive = isDynamicActive
                )

                "Shortcuts" -> WidgetShortcutsTab(
                    fields = fields,
                    ui = ui,
                    view = view,
                    hapticEngine = hapticEngine,
                    coroutineScope = coroutineScope,
                    density = density,
                    shortcutOptions = shortcutOptions,
                    themeStyle = themeStyleState
                )
            }
        }
    }
}

@Composable
private fun WidgetColorStudioTabHost(
    fields: WidgetDraftFields,
    activeDraft: State<WidgetDesignSettings>,
    ui: WidgetEditorState,
    isMaterialDesign: Boolean,
    isDynamicActive: Boolean
) {
    val context = LocalContext.current
    val draft = activeDraft.value
    val computedCustomColorInt = draft.customColorInt
    val appDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val fullChristmasPreview = com.pixel.intelligentsearch.core.theme.LocalThemeMode.current.isFullChristmas
    val effectiveDraft = if (fullChristmasPreview) {
        draft.copy(
            subtheme = if (isMaterialDesign) "Material" else "System",
            gIconTheme = "Material G Icon",
            lockBlack = false
        )
    } else {
        draft
    }
    val themeColors = if (fullChristmasPreview) {
        com.pixel.intelligentsearch.core.theme.christmasWidgetColors(appDark)
    } else {
        DynamicThemeDetector.resolveWidgetColors(context, appDark)
    }
    val accentColor = if (effectiveDraft.subtheme == "Custom") {
        Color(effectiveDraft.customColorInt)
    } else {
        MaterialTheme.colorScheme.primary
    }
    val pill = previewPill(
        isMaterialDesign = isMaterialDesign,
        subtheme = effectiveDraft.subtheme,
        lockBlack = effectiveDraft.lockBlack,
        accentColor = accentColor,
        isDynamicColorActive = isDynamicActive,
        themedSurface = MaterialTheme.colorScheme.surfaceContainer,
        appDark = appDark,
        lockedPill = Color(WidgetColorRules.lockedPill(effectiveDraft, themeColors))
    )
    // The pill as the bar draws it at Transparency 0, for the Transparency track.
    val opaqueBackdrop = WidgetColorRules.backdropAlphas(draft.copy(transparency = 0f), isMaterialDesign).backdrop
    WidgetColorStudioTab(
        fields = fields,
        ui = ui,
        computedCustomColorInt = computedCustomColorInt,
        isMaterialDesign = isMaterialDesign,
        barBackground = pill.fill.copy(alpha = pill.fill.alpha * opaqueBackdrop)
    )
}

/**
 * The least height Widget Customization keeps its preview, profiles and selectors pinned at the top in. Below it (the
 * window height Material counts as compact: a phone on its side) they would leave the tab under them no room, so the
 * page scrolls as one.
 */
private val WIDGET_EDITOR_PINNED_MIN_HEIGHT = 480.dp

/** The least room the tab under the pinned part keeps; with less, the page scrolls as one. */
private val WIDGET_EDITOR_TAB_MIN_HEIGHT = 240.dp

/**
 * The live preview's backdrop, drawn as the widget draws its own: the outline (the Material design's rim) filling the
 * whole bar, and the pill and, when [showsCircle], the circle over it, laid out on the same lines as the icons drawn
 * over them. They are drawn as one group faded once by [WidgetPreviewColors.backdropAlpha], so where the pill and
 * circle sit over the outline they are neither painted twice nor tinted by it.
 */
@Composable
internal fun WidgetPreviewBackdrop(
    colors: WidgetPreviewColors,
    shape: com.pixel.intelligentsearch.feature.widget.WidgetBarShape,
    showsCircle: Boolean,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .graphicsLayer {
                alpha = colors.backdropAlpha
                compositingStrategy = CompositingStrategy.Offscreen
            }
            .then(if (shape.outline > 0) Modifier.background(colors.rim, RoundedCornerShape(shape.outerRadius.dp)) else Modifier)
            .padding(shape.outline.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .background(colors.pill.fill, RoundedCornerShape(shape.pillRadius.dp))
        )
        if (showsCircle) {
            Spacer(Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .size(com.pixel.intelligentsearch.feature.widget.WidgetBarShape.CIRCLE_SIZE.dp)
                    .background(colors.pill.fill, if (shape.circleIsRound) CircleShape else RoundedCornerShape(shape.circleRadius.dp))
            )
        }
    }
}

/**
 * A widget shortcut as the editor names it. "Discover" opens the Google app's feed, so it is named Google Discover
 * there, apart from the app's own Discover page; the stored key stays "Discover".
 */
internal fun shortcutDisplayName(key: String): String = when (key) {
    "Discover" -> "Google Discover"
    // Stored, shared in setup codes and read by the widget under their old names; shown as TalkBack says them.
    "Live" -> "Assistant"
    "Translate (text)" -> "Translate Text"
    "Translate (camera)" -> "Translate with Camera"
    else -> key
}

/**
 * Asked when the widget is added to the Home screen with unsaved changes: the launcher's dialog previews, and places,
 * the saved design, so the design in the preview has to be saved first for the three to match.
 */
@Composable
internal fun SaveBeforePinDialog(onSaveAndAdd: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        properties = com.pixel.intelligentsearch.core.ui.rememberBlurredDialogProperties(),
        title = { Text("Save and Add to Home Screen?") },
        text = {
            Text(
                "The widget is added with the design in the preview, so your unsaved changes are saved first. " +
                    "Search bar widgets already on your Home screen change to it too.",
                modifier = Modifier.verticalScroll(rememberScrollState())
            )
        },
        confirmButton = { TextButton(onClick = onSaveAndAdd) { Text("Save and Add") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/**
 * What a widget preview sits on. In dark, the page's own color, as a dark home screen shows. In light the page is the
 * same tint as the System design's default bar, which would vanish into it, so the preview sits on the lightest surface
 * (the settings cards' white), where that bar shows as the soft gray pill it is on a light wallpaper.
 */
@Composable
@androidx.compose.runtime.ReadOnlyComposable
internal fun widgetPreviewStageColor(): Color {
    val scheme = MaterialTheme.colorScheme
    return if (scheme.isDark) scheme.background else scheme.pageContainer
}
