package com.pixel.intelligentsearch.core.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb

/**
 * Full Christmas Material 3 Expressive color schemes for [ThemeMode.TIS_THE_SEASON]:
 * - Dark ("Cozy Christmas Night"): deep midnight pine surfaces, glowing holly crimson primary,
 *   luminous evergreen secondary, and warm candlelight champagne gold tertiary.
 * - Light ("Snowy Holly & Evergreen"): crisp frosted pine page with snow-white cards, rich
 *   classic Christmas crimson primary, fresh spruce secondary, and burnished gold tertiary.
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
    primary = Color(0xFFFF9295),
    onPrimary = Color(0xFF4F070D),
    primaryContainer = Color(0xFF8B1D26),
    onPrimaryContainer = Color(0xFFFFDAD9),
    secondary = Color(0xFF73D69F),
    onSecondary = Color(0xFF05391E),
    secondaryContainer = Color(0xFF175534),
    onSecondaryContainer = Color(0xFFC3F5D7),
    tertiary = Color(0xFFF8CF6E),
    onTertiary = Color(0xFF402C00),
    tertiaryContainer = Color(0xFF5E4302),
    onTertiaryContainer = Color(0xFFFFE7AC),
    // Warm vermilion-amber error family, clearly distinct from crimson primary.
    error = Color(0xFFFFB496),
    onError = Color(0xFF581900),
    errorContainer = Color(0xFF7F2803),
    onErrorContainer = Color(0xFFFFDBCE),
    background = Color(0xFF0C1510),
    onBackground = Color(0xFFE5F0E9),
    surface = Color(0xFF0C1510),
    onSurface = Color(0xFFE5F0E9),
    surfaceVariant = Color(0xFF1D2E25),
    onSurfaceVariant = Color(0xFFBBD0C4),
    surfaceContainerLowest = Color(0xFF070E0A),
    surfaceContainerLow = Color(0xFF121E17),
    surfaceContainer = Color(0xFF17251D),
    surfaceContainerHigh = Color(0xFF1F3127),
    surfaceContainerHighest = Color(0xFF293F33),
    surfaceBright = Color(0xFF30493B),
    surfaceDim = Color(0xFF09110D),
    outline = Color(0xFF88A394),
    outlineVariant = Color(0xFF2E4538),
    inverseSurface = Color(0xFFE5F0E9),
    inverseOnSurface = Color(0xFF17241D),
    inversePrimary = Color(0xFFB51E28),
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
    primary = Color(0xFFB51E28),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFFFDAD9),
    onPrimaryContainer = Color(0xFF410006),
    secondary = Color(0xFF1A6B41),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFC0F0D2),
    onSecondaryContainer = Color(0xFF002111),
    tertiary = Color(0xFF734C00),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFFE4A1),
    onTertiaryContainer = Color(0xFF301E00),
    // Warm burnt vermilion-amber error family, clearly distinct from crimson primary.
    error = Color(0xFFA83400),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDBCE),
    onErrorContainer = Color(0xFF3B0E00),
    // Matches surfaceContainer so snow-white pageContainer cards pop clearly on the frosted pine page.
    background = Color(0xFFE9F2EC),
    onBackground = Color(0xFF131E18),
    surface = Color(0xFFF6FBF8),
    onSurface = Color(0xFF131E18),
    surfaceVariant = Color(0xFFD9E6DD),
    onSurfaceVariant = Color(0xFF3C4E43),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF1F8F3),
    surfaceContainer = Color(0xFFE9F2EC),
    surfaceContainerHigh = Color(0xFFDFECE3),
    surfaceContainerHighest = Color(0xFFD5E4DA),
    surfaceBright = Color(0xFFFFFFFF),
    surfaceDim = Color(0xFFD7E3DB),
    outline = Color(0xFF5E7265),
    outlineVariant = Color(0xFFBACBC0),
    inverseSurface = Color(0xFF233229),
    inverseOnSurface = Color(0xFFECF5EE),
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
 * Full Christmas widget color set for [ThemeMode.TIS_THE_SEASON], mapping evergreen, crimson, and gold onto
 * [DynamicThemeDetector.ResolvedWidgetColors] so both System and Material search bar widgets transform completely.
 */
fun christmasWidgetColors(isDark: Boolean): DynamicThemeDetector.ResolvedWidgetColors {
    val scheme = christmasColorScheme(isDark)
    return DynamicThemeDetector.ResolvedWidgetColors(
        primary = scheme.primary.toArgb(),
        secondary = scheme.secondary.toArgb(),
        tertiary = scheme.tertiary.toArgb(),
        primaryContainer = scheme.primaryContainer.toArgb(),
        surfaceContainer = if (isDark) Color(0xFF16271E).toArgb() else Color(0xFFFBFEFC).toArgb(),
        isDynamicActive = true,
        onPrimary = scheme.onPrimary.toArgb(),
        onSurface = scheme.onSurface.toArgb(),
        outline = scheme.outline.toArgb(),
        lockedPill = if (isDark) Color(0xFF101D16).toArgb() else Color(0xFFFFFFFF).toArgb()
    )
}
