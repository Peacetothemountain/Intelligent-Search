package com.pixel.intelligentsearch.feature.tabs.gallery

import androidx.annotation.ColorInt
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.pixel.intelligentsearch.core.theme.mcu.Hct
import com.pixel.intelligentsearch.core.theme.MaterialYouPaletteHelper
import com.pixel.intelligentsearch.core.theme.SearchIconColors
import com.pixel.intelligentsearch.feature.widget.WidgetBarShape
import com.pixel.intelligentsearch.feature.widget.WidgetColorRules

/*
 * Gallery adapters over the widget and theme color engines (MaterialYouPaletteHelper, SearchIconColors,
 * WidgetColorRules, WidgetBarShape) so every bar in the Gallery uses the exact same math as the live widget.
 */

internal typealias IconAccents = SearchIconColors.Accents
internal typealias IconColors = SearchIconColors
internal typealias BarShape = WidgetBarShape

internal fun WidgetBarShape.Companion.of(s: WidgetStyle, isMaterialDesign: Boolean): WidgetBarShape =
    of(isMaterialDesign, s.outlineThickness, s.cornerRadius)

/** DynamicThemeDetector.ResolvedWidgetColors, from the phone's dynamic scheme for one theme. */
internal data class WidgetThemeColors(
    @ColorInt val primary: Int,
    @ColorInt val secondary: Int,
    @ColorInt val tertiary: Int,
    @ColorInt val primaryContainer: Int,
    @ColorInt val surfaceContainer: Int,
    @ColorInt val onSurface: Int,
    @ColorInt val lockedPill: Int
)

internal const val LOCKED_PILL = WidgetColorRules.LOCKED_PILL

internal fun ColorScheme.widgetThemeColors(dark: Boolean) = WidgetThemeColors(
    primary = primary.toArgb(),
    secondary = secondary.toArgb(),
    tertiary = tertiary.toArgb(),
    primaryContainer = primaryContainer.toArgb(),
    surfaceContainer = surfaceContainer.toArgb(),
    onSurface = onSurface.toArgb(),
    lockedPill = if (dark) LOCKED_PILL else surfaceBright.toArgb()
)

/**
 * One design's settings, as WidgetDesignSettings holds them (style only: a look never changes the person's buttons).
 * Slider values are as stored: hue 0..360, the rest 0..100.
 */
internal data class WidgetStyle(
    val subtheme: String,
    val gIconTheme: String,
    val hue: Float,
    val saturation: Float,
    val lightness: Float,
    val colorOpacity: Float,
    val transparency: Float,
    val outlineThickness: Int,
    val cornerRadius: Int,
    val lockBlack: Boolean,
    @ColorInt val lockedPillColor: Int
) {
    /** The custom color Save writes (custom_color_int): the seed of the three sliders. */
    @get:ColorInt val customColorInt: Int get() = MaterialYouPaletteHelper.seedColor(hue, saturation, lightness)
}

/** Gallery adapter over [WidgetColorRules] for [WidgetStyle]. */
internal object WidgetRules {
    private const val ACCENT_CONTRAST = 7.0
    private const val PLAIN_CONTRAST = 11.0
    private const val PLAIN_SHARE = 1.0 / 6.0

    fun lockedPill(s: WidgetStyle, theme: WidgetThemeColors): Int {
        val stored = s.lockedPillColor or 0xFF000000.toInt()
        return if (stored == LOCKED_PILL) theme.lockedPill or 0xFF000000.toInt() else stored
    }

    fun iconsGoDark(color: Int): Boolean = WidgetColorRules.iconsGoDark(color)

    fun locksDark(s: WidgetStyle, theme: WidgetThemeColors): Boolean = s.lockBlack && !iconsGoDark(lockedPill(s, theme))

    data class CustomBarColors(val seed: Int, val background: Int, val darkIcons: Boolean, val accent: Int, val plainIcon: Int)

    fun customBarColors(s: WidgetStyle, isMaterialDesign: Boolean, theme: WidgetThemeColors): CustomBarColors {
        val seed = s.customColorInt or 0xFF000000.toInt()
        val background = if (isMaterialDesign && s.lockBlack) lockedPill(s, theme) else seed
        val backgroundTone = Hct.fromInt(background).tone
        val darkIcons = iconsGoDark(background)
        fun toneFor(ratio: Double) = MaterialYouPaletteHelper.keepContrast(if (darkIcons) 100.0 else 0.0, backgroundTone, darkIcons, ratio)
        val hue = s.hue.toDouble()
        val share = (s.saturation / 100.0).coerceIn(0.0, 1.0)
        return CustomBarColors(
            seed = seed,
            background = background,
            darkIcons = darkIcons,
            accent = MaterialYouPaletteHelper.colorAtShare(hue, share, toneFor(ACCENT_CONTRAST)),
            plainIcon = MaterialYouPaletteHelper.colorAtShare(hue, share * PLAIN_SHARE, toneFor(PLAIN_CONTRAST))
        )
    }

    fun materialIconAccents(s: WidgetStyle, isPillLight: Boolean, themeAccents: (Boolean) -> IconAccents): IconAccents =
        if (s.subtheme == "Custom") SearchIconColors.seedAccents(s.hue, s.saturation, isPillLight) else themeAccents(isPillLight)

    fun backgroundAlpha(s: WidgetStyle): Float = ((100 - s.transparency.toInt()) / 100f).coerceIn(0f, 1f)

    fun backdropAlphas(s: WidgetStyle, isMaterialDesign: Boolean): WidgetColorRules.BackdropAlphas {
        val transparency = backgroundAlpha(s)
        val opacity = (s.colorOpacity / 100f).coerceIn(0f, 1f)
        val isCustom = s.subtheme == "Custom"
        return when {
            isMaterialDesign && s.lockBlack -> WidgetColorRules.BackdropAlphas(1f, if (isCustom) transparency * opacity else transparency)
            !isCustom -> WidgetColorRules.BackdropAlphas(transparency, 1f)
            else -> WidgetColorRules.BackdropAlphas(transparency * opacity, 1f)
        }
    }

    fun alphaInt(alpha: Float): Int = WidgetColorRules.alphaInt(alpha)

    fun iconColor(color: Int, isMaterialDesign: Boolean, lockBlack: Boolean, isPillLight: Boolean, targetTone: Double = 32.0): Int =
        WidgetColorRules.iconColor(color, isMaterialDesign, lockBlack, isPillLight, targetTone)

    fun usesMaterialYouIcons(isMaterialDesign: Boolean, gIconTheme: String, isPillLight: Boolean, subtheme: String): Boolean =
        WidgetColorRules.usesMaterialYouIcons(isMaterialDesign, gIconTheme, isPillLight, subtheme)
}

internal data class PreviewPill(val fill: Color, val isLight: Boolean)

internal data class PreviewTheme(val primary: Color, val primaryContainer: Color, val surfaceContainer: Color, val appDark: Boolean)

/** Everything the bar paints for one design (WidgetPreviewColors). */
@androidx.compose.runtime.Immutable
internal data class BarColors(
    val backdropAlpha: Float,
    val rim: Color,
    val pill: PreviewPill,
    val accentPrimary: Color,
    val materialIconAccents: IconAccents,
    val systemIconTint: Color,
    val usesMaterialYouIcons: Boolean,
    /** The Material design's pill is locked to a dark color (WidgetColorRules.locksDark): its icons aren't darkened. */
    val lockDark: Boolean = false
)

private fun previewPill(
    isMaterialDesign: Boolean,
    subtheme: String,
    lockBlack: Boolean,
    accentColor: Color,
    isDynamicColorActive: Boolean,
    themedSurface: Color,
    appDark: Boolean,
    lockedPill: Color
): PreviewPill {
    val themed = themedSurface.copy(alpha = 1f)
    val custom = accentColor.copy(alpha = 1f)
    val customIsLight = WidgetRules.iconsGoDark(accentColor.toArgb())
    val light = Color(0xFFF1F3F4)
    val dark = Color(0xFF303134)
    return if (isMaterialDesign) {
        when {
            lockBlack -> lockedPill.copy(alpha = 1f).let { PreviewPill(it, WidgetRules.iconsGoDark(it.toArgb())) }
            subtheme == "Custom" -> PreviewPill(custom, customIsLight)
            isDynamicColorActive -> PreviewPill(themed, !appDark)
            appDark -> PreviewPill(dark, false)
            else -> PreviewPill(light, true)
        }
    } else {
        when (subtheme) {
            "Light" -> PreviewPill(light, true)
            "Dark" -> PreviewPill(dark, false)
            "Custom" -> PreviewPill(custom, customIsLight)
            else -> when {
                isDynamicColorActive -> PreviewPill(themed, !appDark)
                appDark -> PreviewPill(dark, false)
                else -> PreviewPill(light, true)
            }
        }
    }
}

/** widgetPreviewColors: what the live preview paints for [draft] on the [isMaterialDesign] design, drawn with [theme]. */
internal fun barColors(
    draft: WidgetStyle,
    isMaterialDesign: Boolean,
    theme: PreviewTheme,
    iconAccents: (isLight: Boolean) -> IconAccents,
    widgetColors: (isDark: Boolean) -> WidgetThemeColors,
    isDynamicColorActive: Boolean = true
): BarColors {
    val isCustomTheme = draft.subtheme == "Custom"
    val lockBlack = draft.lockBlack
    val themeColors = widgetColors(theme.appDark)
    val lockDark = isMaterialDesign && WidgetRules.locksDark(draft, themeColors)
    val alphas = WidgetRules.backdropAlphas(draft, isMaterialDesign)
    val rimAlpha = WidgetRules.alphaInt(alphas.rim) / 255f
    val accentColor = if (isCustomTheme) Color(draft.customColorInt) else theme.primary

    val materialRim = if (isMaterialDesign) {
        val lockedDarkTheme = WidgetRules.locksDark(draft, themeColors)
        val (rimPrimary, rimContainer) = if (lockBlack && lockedDarkTheme != theme.appDark) {
            widgetColors(lockedDarkTheme).let { Color(it.primary) to Color(it.primaryContainer) }
        } else if (!isDynamicColorActive) {
            Color(themeColors.primary) to Color(themeColors.primaryContainer)
        } else theme.primary to theme.primaryContainer
        when (draft.subtheme) {
            "Custom" -> accentColor.copy(alpha = rimAlpha)
            "Material" -> rimContainer.copy(alpha = rimAlpha)
            else -> rimPrimary.copy(alpha = rimAlpha)
        }
    } else null

    val pill = previewPill(
        isMaterialDesign, draft.subtheme, lockBlack, accentColor, isDynamicColorActive, theme.surfaceContainer, theme.appDark,
        Color(WidgetRules.lockedPill(draft, themeColors))
    )
    val isPillLight = pill.isLight
    val isDarkSurface = if (isMaterialDesign) lockDark || !isPillLight else !isPillLight
    val surfaceColors = widgetColors(isDarkSurface)
    val customBar = if (isCustomTheme) WidgetRules.customBarColors(draft, isMaterialDesign, themeColors) else null

    val accentPrimary = customBar?.let { Color(it.accent) }
        ?: Color(WidgetRules.iconColor(surfaceColors.primary, isMaterialDesign, lockDark, isPillLight, 32.0))
    val rim = materialRim ?: accentPrimary.copy(alpha = rimAlpha)
    val systemIconTint = when {
        customBar != null -> Color(customBar.plainIcon)
        isPillLight && !lockDark -> Color(surfaceColors.onSurface)
        else -> Color.White
    }
    return BarColors(
        backdropAlpha = alphas.backdrop,
        rim = rim,
        pill = pill,
        accentPrimary = accentPrimary,
        materialIconAccents = WidgetRules.materialIconAccents(draft, isPillLight, iconAccents),
        systemIconTint = systemIconTint,
        usesMaterialYouIcons = WidgetRules.usesMaterialYouIcons(isMaterialDesign, draft.gIconTheme, isPillLight, draft.subtheme),
        lockDark = lockDark
    )
}
