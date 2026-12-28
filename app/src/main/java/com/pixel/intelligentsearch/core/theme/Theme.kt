package com.pixel.intelligentsearch.core.theme

import com.pixel.intelligentsearch.core.util.isRobolectricTest
import com.pixel.intelligentsearch.core.util.findActivity
import android.content.Context
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalRippleThemeConfiguration
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.RippleDefaults
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

/** Active [ThemeMode] for surfaces that layer optional festive decorations (lights, trees, snowfall). */
val LocalThemeMode = staticCompositionLocalOf { ThemeMode.SYSTEM }

@Composable
/** The app theme: the dynamic (wallpaper) palette, or the full Christmas palette in [ThemeMode.TIS_THE_SEASON]. */
fun IntelligentSearchTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val paletteVersion by DynamicThemeDetector.paletteVersion.collectAsState()
    val colorScheme = remember(context, darkTheme, themeMode, configuration, paletteVersion) {
        appColorScheme(context, darkTheme, themeMode)
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        LaunchedEffect(context) {
            if (isRobolectricTest) {
                DynamicThemeDetector.ensureObserverRegistered(context)
            } else {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    DynamicThemeDetector.ensureObserverRegistered(context)
                }
            }
        }
        LaunchedEffect(view, darkTheme) {
            val activity = view.context.findActivity() ?: return@LaunchedEffect
            val window = activity.window
            val insetsController = WindowCompat.getInsetsController(window, view)
            insetsController.isAppearanceLightStatusBars = !darkTheme
            insetsController.isAppearanceLightNavigationBars = !darkTheme
        }
    }

    // Compose's own haptics (long presses, text handles and the like) play the app's one haptic too.
    val expressiveHapticFeedback = androidx.compose.runtime.remember(context, view) {
        val hapticEngine = com.pixel.intelligentsearch.core.haptics.PixelHapticEngine.get(context)
        object : androidx.compose.ui.hapticfeedback.HapticFeedback {
            override fun performHapticFeedback(hapticFeedbackType: androidx.compose.ui.hapticfeedback.HapticFeedbackType) {
                hapticEngine.performPredictiveBackHaptic(view)
            }
        }
    }

    androidx.compose.runtime.CompositionLocalProvider(
        LocalThemeMode provides themeMode,
        androidx.compose.ui.platform.LocalHapticFeedback provides expressiveHapticFeedback,
        // Material 3 1.5 inset focus rings for keyboard and D-pad navigation on every standard M3 component.
        LocalRippleThemeConfiguration provides RippleDefaults.InsetFocusRingThemeConfiguration,
        // The app's words are English, so its screens read left to right on every phone. Mirrored for a phone set
        // to Arabic or Hebrew, Compose lays each English line out right to left ("4 =" for "= 4") and the screens'
        // own drawings, drags and offsets stay where they were. The home-screen widgets still follow the launcher.
        androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr
    ) {
        // Large accessibility text sizes hyphenate long words instead of splitting them at any letter.
        val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
        val typography = androidx.compose.runtime.remember(fontScale) {
            if (fontScale >= LARGE_TEXT_SCALE) Typography.withHyphenation() else Typography
        }
        MaterialExpressiveTheme(
            colorScheme = colorScheme,
            motionScheme = MotionScheme.expressive(),
            shapes = Shapes,
            typography = typography,
            content = content
        )
    }
}

/**
 * [content] in the phone's own layout direction, for what isn't the app's own words: another app's widget, or one of
 * this app's widgets shown as the home screen will show it. The app's screens themselves read left to right
 * ([IntelligentSearchTheme]), and an Android view hosted in them takes its direction from where it is hosted.
 */
@Composable
fun PhoneLayoutDirection(content: @Composable () -> Unit) {
    val rtl = androidx.compose.ui.platform.LocalConfiguration.current.layoutDirection == android.view.View.LAYOUT_DIRECTION_RTL
    androidx.compose.runtime.CompositionLocalProvider(
        androidx.compose.ui.platform.LocalLayoutDirection provides
            if (rtl) androidx.compose.ui.unit.LayoutDirection.Rtl else androidx.compose.ui.unit.LayoutDirection.Ltr,
        content = content
    )
}

/**
 * The app's color scheme: the dynamic (wallpaper) palette in light or dark. The light theme's page
 * ([ColorScheme.background]) is the palette's surfaceContainer, as Pixel's own Settings draws its light pages, so the
 * near-white containers on it ([pageContainer]) stand out the way the dark theme's lighter ones do on its dark page.
 * The dark theme is the palette as it comes. Anything that has to match the app's page outside Compose (the widget
 * picker's preview) reads it here too.
 */
fun appColorScheme(
    context: Context,
    darkTheme: Boolean,
    themeMode: ThemeMode = ThemeMode.SYSTEM
): ColorScheme = when {
    themeMode.isFullChristmas -> christmasColorScheme(darkTheme)
    darkTheme -> dynamicDarkColorScheme(context)
    else -> dynamicLightColorScheme(context).let { it.copy(background = it.surfaceContainer) }
}

/** Whether this is a dark scheme: its surface is dark. */
val ColorScheme.isDark: Boolean get() = surface.luminance() < 0.5f

/**
 * The fill of a container that sits on the page (a settings card, the overlay's menus): surfaceContainer on the dark
 * page, and on the light theme's surfaceContainer page ([appColorScheme]) surfaceContainerLowest, the light palette's
 * brightest surface, as Pixel's Settings fills its light cards.
 */
val ColorScheme.pageContainer: Color get() = if (isDark) surfaceContainer else surfaceContainerLowest

/**
 * A container laid straight on the page that holds rows or choices (a tab row's track, a list of apps, a locked
 * panel): on the dark page a faint surfaceVariant at [darkAlpha], and on the light theme's tinted page the same
 * near-white as its cards ([pageContainer]), where a faint tint only grayed into the page.
 */
fun ColorScheme.pageTrack(darkAlpha: Float = 0.5f): Color =
    if (isDark) surfaceVariant.copy(alpha = darkAlpha) else surfaceContainerLowest

/**
 * The fill of a card raised over the search overlay's see-through panel (an answer, the best match): surfaceContainerHigh
 * in the dark theme, and in the light theme surfaceContainerLowest, the near-white Google's light search cards are,
 * which a mid-gray container would only dull on the light panel.
 */
val ColorScheme.raisedContainer: Color get() = if (isDark) surfaceContainerHigh else surfaceContainerLowest

/**
 * This scheme for whatever sits on a [primaryContainer] card (the best match, Up Next): text and icons take its
 * content color, tracks and quiet chips a step deeper than the card, and the one loud chip the accent itself.
 */
fun ColorScheme.onTonalCard(): ColorScheme {
    val step = lerp(primaryContainer, onPrimaryContainer, 0.12f)
    return copy(
        onSurface = onPrimaryContainer,
        onSurfaceVariant = lerp(onPrimaryContainer, primaryContainer, 0.2f),
        primary = onPrimaryContainer,
        onPrimary = primaryContainer,
        primaryContainer = step,
        secondaryContainer = primary,
        onSecondaryContainer = onPrimary,
        surfaceVariant = step,
        surfaceContainerLow = step,
        surfaceContainerHigh = step,
        surfaceContainerHighest = step,
        outlineVariant = lerp(primaryContainer, onPrimaryContainer, 0.3f)
    )
}
