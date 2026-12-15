package com.pixel.intelligentsearch.core.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb

/**
 * Full Christmas Material 3 Expressive color schemes for [ThemeMode.TIS_THE_SEASON]:
 * - Dark ("Fireside Pine & Ruby Gold"): velvety midnight pine surfaces, luminous ruby primary
 *   with deep burgundy foreground (WCAG AA on surfaces and fills), vibrant evergreen secondary, and warm champagne gold tertiary.
 * - Light ("Crisp Alabaster & Holly Velvet"): clean winter alabaster canvas with pure snow-white cards,
 *   deep velvet crimson primary, alpine spruce secondary, and burnished amber gold tertiary.
 */
fun christmasColorScheme(darkTheme: Boolean): ColorScheme =
    if (darkTheme) ChristmasDarkColorScheme else ChristmasLightColorScheme

private val ChristmasPrimaryFixed = Color(0xFFFFDAD9)
private val ChristmasPrimaryFixedDim = Color(0xFFFFB3B4)
private val ChristmasOnPrimaryFixed = Color(0xFF410006)
private val ChristmasOnPrimaryFixedVariant = Color(0xFF7C101B)
private val ChristmasSecondaryFixed = Color(0xFFC0F0D2)
private val ChristmasSecondaryFixedDim = Color(0xFF8ED9AE)
private val ChristmasOnSecondaryFixed = Color(0xFF002111)
private val ChristmasOnSecondaryFixedVariant = Color(0xFF0E5230)
private val ChristmasTertiaryFixed = Color(0xFFFFE4A1)
private val ChristmasTertiaryFixedDim = Color(0xFFF0C457)
private val ChristmasOnTertiaryFixed = Color(0xFF281900)
private val ChristmasOnTertiaryFixedVariant = Color(0xFF5D4200)

private val ChristmasDarkColorScheme: ColorScheme = darkColorScheme(
    primary = Color(0xFFFF7A80),
    onPrimary = Color(0xFF410006),
    primaryContainer = Color(0xFF7B111C),
    onPrimaryContainer = Color(0xFFFFE8E8),
    secondary = Color(0xFF34C77A),
    onSecondary = Color(0xFF002111),
    secondaryContainer = Color(0xFF0F4A2B),
    onSecondaryContainer = Color(0xFFC3F5D7),
    tertiary = Color(0xFFF4C553),
    onTertiary = Color(0xFF362500),
    tertiaryContainer = Color(0xFF563B00),
    onTertiaryContainer = Color(0xFFFFE8AE),
    // Warm vermilion-amber error family, clearly distinct from crimson primary.
    error = Color(0xFFFFB496),
    onError = Color(0xFF581900),
    errorContainer = Color(0xFF7F2803),
    onErrorContainer = Color(0xFFFFDBCE),
    background = Color(0xFF060B08),
    onBackground = Color(0xFFF0F6F2),
    surface = Color(0xFF060B08),
    onSurface = Color(0xFFF0F6F2),
    surfaceVariant = Color(0xFF1A2B21),
    onSurfaceVariant = Color(0xFFAEC4B8),
    surfaceContainerLowest = Color(0xFF040806),
    surfaceContainerLow = Color(0xFF0B130F),
    surfaceContainer = Color(0xFF121E17),
    surfaceContainerHigh = Color(0xFF1A2B21),
    surfaceContainerHighest = Color(0xFF23382C),
    surfaceBright = Color(0xFF2A4235),
    surfaceDim = Color(0xFF050A07),
    outline = Color(0xFF7E998A),
    outlineVariant = Color(0xFF273D31),
    inverseSurface = Color(0xFFF0F6F2),
    inverseOnSurface = Color(0xFF121E17),
    inversePrimary = Color(0xFFB41926),
    scrim = Color(0xFF000000),
    primaryFixed = ChristmasPrimaryFixed,
    primaryFixedDim = ChristmasPrimaryFixedDim,
    onPrimaryFixed = ChristmasOnPrimaryFixed,
    onPrimaryFixedVariant = ChristmasOnPrimaryFixedVariant,
    secondaryFixed = ChristmasSecondaryFixed,
    secondaryFixedDim = ChristmasSecondaryFixedDim,
    onSecondaryFixed = ChristmasOnSecondaryFixed,
    onSecondaryFixedVariant = ChristmasOnSecondaryFixedVariant,
    tertiaryFixed = ChristmasTertiaryFixed,
    tertiaryFixedDim = ChristmasTertiaryFixedDim,
    onTertiaryFixed = ChristmasOnTertiaryFixed,
    onTertiaryFixedVariant = ChristmasOnTertiaryFixedVariant
)

private val ChristmasLightColorScheme: ColorScheme = lightColorScheme(
    primary = Color(0xFFB41926),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFFFDAD9),
    onPrimaryContainer = Color(0xFF410006),
    secondary = Color(0xFF16653C),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFC3F2D4),
    onSecondaryContainer = Color(0xFF002111),
    tertiary = Color(0xFF7D5100),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFFE5A3),
    onTertiaryContainer = Color(0xFF2E1C00),
    // Warm burnt vermilion-amber error family, clearly distinct from crimson primary.
    error = Color(0xFFA83400),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDBCE),
    onErrorContainer = Color(0xFF3B0E00),
    // Crisp winter alabaster page so snow-white cards pop cleanly without a minty hospital cast.
    background = Color(0xFFF3F4F1),
    onBackground = Color(0xFF131C16),
    surface = Color(0xFFFAFBFA),
    onSurface = Color(0xFF131C16),
    surfaceVariant = Color(0xFFE0E6E1),
    onSurfaceVariant = Color(0xFF425248),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF6F8F6),
    surfaceContainer = Color(0xFFF0F2EE),
    surfaceContainerHigh = Color(0xFFE7EBE6),
    surfaceContainerHighest = Color(0xFFDCE3DD),
    surfaceBright = Color(0xFFFFFFFF),
    surfaceDim = Color(0xFFDDE3DE),
    outline = Color(0xFF5F7065),
    outlineVariant = Color(0xFFC2CCC5),
    inverseSurface = Color(0xFF1D2922),
    inverseOnSurface = Color(0xFFEDF4EF),
    inversePrimary = Color(0xFFFFB3B4),
    scrim = Color(0xFF000000),
    primaryFixed = ChristmasPrimaryFixed,
    primaryFixedDim = ChristmasPrimaryFixedDim,
    onPrimaryFixed = ChristmasOnPrimaryFixed,
    onPrimaryFixedVariant = ChristmasOnPrimaryFixedVariant,
    secondaryFixed = ChristmasSecondaryFixed,
    secondaryFixedDim = ChristmasSecondaryFixedDim,
    onSecondaryFixed = ChristmasOnSecondaryFixed,
    onSecondaryFixedVariant = ChristmasOnSecondaryFixedVariant,
    tertiaryFixed = ChristmasTertiaryFixed,
    tertiaryFixedDim = ChristmasTertiaryFixedDim,
    onTertiaryFixed = ChristmasOnTertiaryFixed,
    onTertiaryFixedVariant = ChristmasOnTertiaryFixedVariant
)

/**
 * Full Christmas widget color set for [ThemeMode.TIS_THE_SEASON], mapping Fireside Pine, ruby, and
 * champagne gold onto [DynamicThemeDetector.ResolvedWidgetColors] so both System and Material search
 * bar widgets transform completely.
 */
fun christmasWidgetColors(isDark: Boolean): DynamicThemeDetector.ResolvedWidgetColors {
    val scheme = christmasColorScheme(isDark)
    return DynamicThemeDetector.ResolvedWidgetColors(
        primary = scheme.primary.toArgb(),
        secondary = scheme.secondary.toArgb(),
        tertiary = scheme.tertiary.toArgb(),
        primaryContainer = scheme.primaryContainer.toArgb(),
        surfaceContainer = if (isDark) Color(0xFF12241A).toArgb() else Color(0xFFEBF0EC).toArgb(),
        isDynamicActive = true,
        onPrimary = scheme.onPrimary.toArgb(),
        onSurface = scheme.onSurface.toArgb(),
        outline = scheme.outline.toArgb(),
        lockedPill = if (isDark) Color(0xFF0A150F).toArgb() else Color(0xFFFFFFFF).toArgb()
    )
}
