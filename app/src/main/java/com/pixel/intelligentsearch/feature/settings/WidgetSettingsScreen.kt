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
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.res.vectorResource
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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

private val WIDGET_EDITOR_TABS = listOf(
    Triple("Appearance", Symbols.Outlined.Palette, Symbols.Filled.Palette),
    Triple("Colors", Symbols.Outlined.Tune, Symbols.Filled.Tune),
    Triple("Shortcuts", Symbols.Outlined.Widgets, Symbols.Filled.Widgets)
)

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
    val initialSlotHeightPx = with(density) { 84.dp.toPx() }
    // State the editor's sections share, persisted across configuration changes and process death.
    val ui = rememberSaveable(saver = widgetEditorStateSaver(initialSlotHeightPx)) {
        WidgetEditorState(initialSlotItemHeightPx = initialSlotHeightPx)
    }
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
            "Discover Page" to ImageVector.vectorResource(theme, res, com.pixel.intelligentsearch.R.drawable.ic_discover_page),
            ("Discover" to Symbols.Filled.Explore).takeIf { discoverAvailable }
        )
    }

    val themeStyleState = rememberSaveable { mutableStateOf(prefs[SettingsManager.WIDGET_THEME_STYLE]) }
    var localThemeStyle by themeStyleState
    val isSystem = localThemeStyle == "System Default"

    // Each design is edited as one value and persisted via SavedState across process death. WidgetSettingsStore owns
    // the stored keys and fallbacks; the widget renderer reads the same store.
    val isDynamicActive = remember(context) { DynamicThemeDetector.isDynamicColorActive(context) }
    val defaultUserMaterialColor = MaterialTheme.colorScheme.primary.toArgb()
    val widgetDefaults = remember(defaultUserMaterialColor, isDynamicActive) {
        WidgetDefaults(defaultUserMaterialColor, isDynamicActive)
    }
    val widgetStore = remember(prefs) { WidgetSettingsStore(prefs) }
    val initialSystem = remember(widgetStore, widgetDefaults) { widgetStore.load(WidgetDesign.SYSTEM, widgetDefaults) }
    val initialMaterial = remember(widgetStore, widgetDefaults) { widgetStore.load(WidgetDesign.MATERIAL, widgetDefaults) }
    val systemDraft = rememberSaveable(stateSaver = widgetDesignSettingsSaver(WidgetDesign.SYSTEM, widgetDefaults)) {
        mutableStateOf(initialSystem)
    }
    val materialDraft = rememberSaveable(stateSaver = widgetDesignSettingsSaver(WidgetDesign.MATERIAL, widgetDefaults)) {
        mutableStateOf(initialMaterial)
    }

    // The design being edited; isolated sub-composables read its fields so slider drags never recompose the screen.
    val activeDraft = if (isSystem) systemDraft else materialDraft
    val fields = remember(isSystem) { WidgetDraftFields(activeDraft, materialDraft) }
    val colors = remember(isSystem) { WidgetColorSelection() }
    val view = androidx.compose.ui.platform.LocalView.current
    val hapticEngine = remember(context) { com.pixel.intelligentsearch.core.haptics.PixelHapticEngine.get(context) }
    val coroutineScope = rememberCoroutineScope()

    // What was last loaded or saved on disk, to tell whether there are unsaved changes (even after process restore).
    var savedThemeStyle by remember { mutableStateOf(prefs[SettingsManager.WIDGET_THEME_STYLE]) }
    var savedSystem by remember { mutableStateOf(initialSystem) }
    var savedMaterial by remember { mutableStateOf(initialMaterial) }

    // The widget's design profiles, as Application Search's pill profiles work. The profile on the widget is the one
    // last saved; picking another puts its design in the editor, and Save puts it on the widget.
    val profiles = remember(prefs, widgetDefaults) { WidgetProfiles(prefs, widgetDefaults) }
    var widgetProfile by remember { mutableIntStateOf(profiles.activeProfile) }
    var activeProfile by rememberSaveable { mutableIntStateOf(widgetProfile) }
    // Profiles left with changes during this visit, also preserved across process death until saved or discarded.
    val leftProfiles = rememberSaveable(saver = leftProfilesSaver(widgetDefaults)) {
        mutableStateMapOf<Int, WidgetProfileDesign>()
    }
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
        com.pixel.intelligentsearch.feature.widget.PinWidgetReceiver.invalidatePinPreviewCache()
        com.pixel.intelligentsearch.feature.widget.WidgetDoodles.onSettingsChanged(context)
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
        if (activeProfile == widgetProfile && localThemeStyle == savedThemeStyle) {
            widgetStore.saveShowDoodles(if (isSystem) WidgetDesign.SYSTEM else WidgetDesign.MATERIAL, show)
            if (isSystem) savedSystem = savedSystem.copy(showDoodles = show) else savedMaterial = savedMaterial.copy(showDoodles = show)
            com.pixel.intelligentsearch.feature.widget.WidgetDoodles.onSettingsChanged(context)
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
    var showOverflowMenu by remember { mutableStateOf(false) }
    val canPinWidget by produceState(initialValue = false, context) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            android.appwidget.AppWidgetManager.getInstance(context)?.isRequestPinAppWidgetSupported == true
        }
    }
    LaunchedEffect(showOverflowMenu, canPinWidget, isSystem, hasUnsavedChanges) {
        if (showOverflowMenu && canPinWidget && !hasUnsavedChanges) {
            com.pixel.intelligentsearch.feature.widget.PinWidgetReceiver.prewarmPinPreview(context, isMaterial = !isSystem)
        }
    }
    val dirtyProfiles by remember {
        derivedStateOf {
            buildSet {
                addAll(leftProfiles.keys)
                if (editorDesign() != profiles.design(activeProfile, widgetDesign()) ||
                    pendingCustomShortcutTypes.isNotEmpty() ||
                    pendingCustomShortcutValues.isNotEmpty()
                ) {
                    add(activeProfile)
                }
            }
        }
    }

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            SettingsTopBar(
                "Widget Customization",
                onBack = handleBack,
                smallTitle = true,
                onTitleFitsInBar = { titleFitsInBar = it },
                actions = {
                    FilledTonalButton(
                        onClick = saveSettings,
                        enabled = hasUnsavedChanges,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier.testTag("widget_save_button")
                    ) {
                        Text("Save", fontWeight = FontWeight.SemiBold)
                    }
                    Box {
                        IconButton(
                            onClick = { showOverflowMenu = true },
                            modifier = Modifier.testTag("widget_overflow_button")
                        ) {
                            Icon(Symbols.Outlined.MoreVert, contentDescription = "More options")
                        }
                        DropdownMenuPopup(
                            expanded = showOverflowMenu,
                            onDismissRequest = { showOverflowMenu = false },
                            modifier = Modifier.verticalScroll(rememberScrollState()),
                            properties = com.pixel.intelligentsearch.core.ui.rememberBlurredPopupProperties()
                        ) {
                            val itemCount = if (canPinWidget) 4 else 3
                            var itemIndex = 0
                            DropdownMenuGroup(
                                shapes = MenuDefaults.groupShape(0, 1),
                                containerColor = com.pixel.intelligentsearch.core.ui.MenuStyle.containerColor(),
                                border = com.pixel.intelligentsearch.core.ui.MenuStyle.border()
                            ) {
                                DropdownMenuItem(
                                    onClick = {
                                        showOverflowMenu = false
                                        showSetupCodeDialog = true
                                    },
                                    text = { Text("Share Setup Code") },
                                    leadingIcon = { Icon(Symbols.Outlined.Share, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                    shape = MenuDefaults.itemShape(itemIndex++, itemCount).shape
                                )
                                if (canPinWidget) {
                                    DropdownMenuItem(
                                        onClick = {
                                            showOverflowMenu = false
                                            if (hasUnsavedChanges) showSaveBeforePinDialog = true else pinWidget()
                                        },
                                        text = { Text("Add to Home Screen") },
                                        leadingIcon = { Icon(Symbols.AutoMirrored.Outlined.AddToHomeScreen, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                        shape = MenuDefaults.itemShape(itemIndex++, itemCount).shape
                                    )
                                }
                                DropdownMenuItem(
                                    onClick = {
                                        showOverflowMenu = false
                                        profiles.saveState(activeProfile, editorDesign())
                                        android.widget.Toast.makeText(
                                            context,
                                            "Profile $activeProfile saved.",
                                            android.widget.Toast.LENGTH_SHORT
                                        ).show()
                                    },
                                    text = { Text("Save Profile State") },
                                    leadingIcon = { Icon(Symbols.Outlined.Save, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                    shape = MenuDefaults.itemShape(itemIndex++, itemCount).shape
                                )
                                DropdownMenuItem(
                                    onClick = {
                                        showOverflowMenu = false
                                        val saved = profiles.savedState(activeProfile, widgetDesign())
                                        val current = editorDesign()
                                        val profileShortcutKeys = setOf(
                                            current.system.shortcut1, current.system.shortcut2, current.system.shortcut3,
                                            current.material.shortcut1, current.material.shortcut2, current.material.shortcut3,
                                            saved.system.shortcut1, saved.system.shortcut2, saved.system.shortcut3,
                                            saved.material.shortcut1, saved.material.shortcut2, saved.material.shortcut3
                                        )
                                        val otherProfileShortcutKeys = leftProfiles.values.flatMapTo(HashSet()) { d ->
                                            listOf(
                                                d.system.shortcut1, d.system.shortcut2, d.system.shortcut3,
                                                d.material.shortcut1, d.material.shortcut2, d.material.shortcut3
                                            )
                                        }
                                        val keysToDrop = profileShortcutKeys - otherProfileShortcutKeys
                                        for (key in keysToDrop) {
                                            pendingCustomShortcutTypes.remove(key)
                                            pendingCustomShortcutValues.remove(key)
                                        }
                                        loadDesign(saved)
                                        android.widget.Toast.makeText(
                                            context,
                                            "Profile $activeProfile reset to its saved state.",
                                            android.widget.Toast.LENGTH_SHORT
                                        ).show()
                                    },
                                    text = { Text("Reset to Saved State") },
                                    leadingIcon = { Icon(Symbols.Outlined.RestartAlt, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                    shape = MenuDefaults.itemShape(itemIndex, itemCount).shape
                                )
                            }
                        }
                    }
                }
            )
        }
    ) { padding ->
        val isMaterialDesign = !isSystem
        val activeTabName by remember(ui) {
            derivedStateOf {
                when (val name = ui.selectedTabName) {
                    "Appearance", "Colors", "Shortcuts" -> name
                    "Color Studio" -> "Colors"
                    else -> "Appearance"
                }
            }
        }
        LaunchedEffect(activeTabName) {
            if (ui.selectedTabName != activeTabName) ui.selectedTabName = activeTabName
        }

        var actionIconPulse by remember { mutableIntStateOf(0) }
        val scrollState = rememberScrollState()
        val posture = com.pixel.intelligentsearch.core.ui.rememberEffectiveFoldablePosture()
        val startInsetDp = padding.calculateLeftPadding(androidx.compose.ui.platform.LocalLayoutDirection.current)
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            // Only scroll the live preview with the body in ultra-short split-screen viewports where pinning would crush controls.
            val scrollsAsOne = maxHeight < 280.dp
            val twoPaneSplit = if (!scrollsAsOne && maxWidth >= 700.dp && maxHeight >= 300.dp) {
                posture.verticalSplit(
                    containerWidthDp = maxWidth,
                    containerStartOffsetDp = startInsetDp,
                    minGapDp = if (posture.isBookPosture) 24.dp else 8.dp,
                    minLeftDp = 320.dp,
                    minRightDp = 340.dp,
                    fallbackLeftFraction = 0.46f,
                    allowWithoutHinge = true
                )
            } else {
                null
            }
            val dockSubthemeInLeftPane = twoPaneSplit != null && maxHeight >= 460.dp
            val editorControls: @Composable (Boolean) -> Unit = { includeSubtheme ->
                if (includeSubtheme) {
                    WidgetSubthemeBar(
                        fields = fields,
                        activeDraft = activeDraft,
                        themeStyle = localThemeStyle,
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                }

                ShellSelector(
                    options = WIDGET_EDITOR_TABS,
                    selected = WIDGET_EDITOR_TABS.first { it.first == activeTabName },
                    onSelect = { ui.selectedTabName = it.first },
                    modifier = Modifier.padding(horizontal = 16.dp),
                    itemHeight = 44.dp,
                    role = Role.Tab,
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
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                WidgetTabBody(
                    activeTabName = activeTabName,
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
                    onActionIconTapped = { actionIconPulse++ },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            if (twoPaneSplit != null) {
                // Hinge-aware two-pane studio on unfolded foldables & wide displays: live preview stays
                // pinned and realistically proportioned on the left half while controls scroll freely on
                // the right half, with zero UI straddling a physical vertical fold crease.
                Row(modifier = Modifier.fillMaxSize()) {
                    Column(
                        modifier = Modifier
                            .width(twoPaneSplit.leftWidth)
                            .fillMaxHeight()
                            .padding(top = 4.dp, bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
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
                            isDynamicActive = isDynamicActive,
                            activeProfile = activeProfile,
                            dirtyProfiles = dirtyProfiles,
                            onSelectProfile = ::switchProfile,
                            themeStyle = localThemeStyle,
                            onSelectThemeStyle = { localThemeStyle = it },
                            actionIconPulse = actionIconPulse
                        )
                        if (dockSubthemeInLeftPane) {
                            WidgetSubthemeBar(
                                fields = fields,
                                activeDraft = activeDraft,
                                themeStyle = localThemeStyle,
                                modifier = Modifier.padding(horizontal = 16.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(twoPaneSplit.gapWidth))
                    Column(
                        modifier = Modifier
                            .width(twoPaneSplit.rightWidth)
                            .fillMaxHeight()
                            .verticalScroll(scrollState, enabled = ui.draggingSlotKey == null)
                            .padding(top = 8.dp, bottom = 16.dp)
                            .testTag("widget_editor_scroll"),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        editorControls(!dockSubthemeInLeftPane)
                    }
                }
            } else if (scrollsAsOne) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(scrollState, enabled = ui.draggingSlotKey == null)
                        .padding(bottom = 16.dp)
                        .testTag("widget_editor_scroll"),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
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
                        isDynamicActive = isDynamicActive,
                        activeProfile = activeProfile,
                        dirtyProfiles = dirtyProfiles,
                        onSelectProfile = ::switchProfile,
                        themeStyle = localThemeStyle,
                        onSelectThemeStyle = { localThemeStyle = it },
                        actionIconPulse = actionIconPulse
                    )
                    editorControls(true)
                }
            } else {
                Column(modifier = Modifier.fillMaxSize()) {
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
                        isDynamicActive = isDynamicActive,
                        activeProfile = activeProfile,
                        dirtyProfiles = dirtyProfiles,
                        onSelectProfile = ::switchProfile,
                        themeStyle = localThemeStyle,
                        onSelectThemeStyle = { localThemeStyle = it },
                        actionIconPulse = actionIconPulse
                    )
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .verticalScroll(scrollState, enabled = ui.draggingSlotKey == null)
                            .padding(top = 8.dp, bottom = 16.dp)
                            .testTag("widget_editor_scroll"),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        editorControls(true)
                    }
                }
            }

            WidgetEditorDialogs(fields = fields, ui = ui, colors = colors, shortcutOptions = shortcutOptions, prefs = prefs)
        }
    }
}

@Composable
private fun WidgetLivePreviewCard(
    activeDraft: State<WidgetDesignSettings>,
    isMaterialDesign: Boolean,
    isDynamicActive: Boolean,
    activeProfile: Int,
    dirtyProfiles: Set<Int>,
    onSelectProfile: (Int) -> Unit,
    themeStyle: String,
    onSelectThemeStyle: (String) -> Unit,
    actionIconPulse: Int = 0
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
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .matteShell(previewShellLook, RoundedCornerShape(24.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag("widget_live_preview_card"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        androidx.compose.foundation.layout.FlowRow(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.Start),
            itemVerticalAlignment = Alignment.CenterVertically
        ) {
            CompactProfileSelectorPill(
                count = WidgetProfiles.PROFILE_COUNT,
                selected = activeProfile,
                onSelect = onSelectProfile,
                dirtyProfiles = dirtyProfiles
            )
            // No "Doodles On" badge here: the Doodles switch just below already says so, and the preview shows them.
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(92.dp)
                .clip(RoundedCornerShape(18.dp)),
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
                    .height(40.dp)
                    .clip(RoundedCornerShape(bottomStart = 18.dp, bottomEnd = 18.dp))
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
            // over it are laid out on the same lines without backgrounds of their own. Cap the bar width at
            // 400dp so medium single-column previews stay true to home-screen search bar proportions.
            Box(modifier = Modifier.widthIn(max = 400.dp).fillMaxWidth().padding(horizontal = 4.dp)) {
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
                        val previewActionMotion = rememberSelectionMotion(
                            isSelected = true,
                            durationMillis = ActionIconMotion.durationMillis(previewDraft.actionIcon),
                            taps = actionIconPulse
                        )
                        ComposeActionIcon(
                            iconType = previewDraft.actionIcon,
                            modifier = Modifier.size(24.dp).clipAround(4.dp),
                            primaryColor = actPrimary,
                            secondaryColor = actSecondary,
                            tertiaryColor = actTertiary,
                            quaternaryColor = actQuaternary,
                            isMaterialTheme = (effectiveGIconTheme == "Material G Icon"),
                            isPillLight = isPreviewPillLight,
                            motion = previewActionMotion
                        )
                    }
                }
            }
            if (festivePreview) {
                com.pixel.intelligentsearch.core.ui.FestiveWidgetGarlandPreview(
                    cornerRadiusDp = barShape.outerRadius.toFloat(),
                    isDarkPill = !isPreviewPillLight,
                    ornate = fullChristmasPreview,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .clip(RoundedCornerShape(barShape.outerRadius.dp))
                )
            }
        }
        }

        val isSystemStyle = themeStyle == "System Default"
        ShellSelector(
            options = DESIGN_STYLE_OPTIONS,
            selected = if (isSystemStyle) "System Default" else "Material You (Minimal)",
            onSelect = onSelectThemeStyle,
            itemHeight = 44.dp,
            containerColor = MaterialTheme.colorScheme.pageTrack(0.55f),
            shape = RoundedCornerShape(24.dp),
            indicatorShape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth()
        ) { option, isSel ->
            OneLineLabel(
                if (option == "System Default") "System Design" else "Material Design",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (isSel) FontWeight.Bold else FontWeight.Normal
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
    onActionIconTapped: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        when (activeTabName) {
            "Appearance" -> WidgetAppearanceTab(
                fields = fields,
                themeStyle = themeStyleState,
                onShowDoodlesChanged = onShowDoodlesChanged,
                onActionIconTapped = onActionIconTapped
            )

            "Colors" -> WidgetColorStudioTabHost(
                fields = fields,
                activeDraft = activeDraft,
                ui = ui,
                colors = colors,
                isMaterialDesign = isMaterialDesign,
                isDynamicActive = isDynamicActive,
                view = view,
                hapticEngine = hapticEngine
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

@Composable
private fun WidgetColorStudioTabHost(
    fields: WidgetDraftFields,
    activeDraft: State<WidgetDesignSettings>,
    ui: WidgetEditorState,
    colors: WidgetColorSelection,
    isMaterialDesign: Boolean,
    isDynamicActive: Boolean,
    view: android.view.View,
    hapticEngine: com.pixel.intelligentsearch.core.haptics.PixelHapticEngine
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
        colors = colors,
        computedCustomColorInt = computedCustomColorInt,
        isMaterialDesign = isMaterialDesign,
        barBackground = pill.fill.copy(alpha = pill.fill.alpha * opaqueBackdrop),
        view = view,
        hapticEngine = hapticEngine
    )
}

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
 * there, apart from the app's own Discover page ("Discover Page", shown as Discover); the stored keys stay stable.
 */
internal fun shortcutDisplayName(key: String): String = when (key) {
    "Discover" -> "Google Discover"
    "Discover Page" -> "Discover"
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
