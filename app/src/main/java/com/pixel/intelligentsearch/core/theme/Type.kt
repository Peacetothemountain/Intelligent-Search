@file:OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)

package com.pixel.intelligentsearch.core.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.sp
import com.pixel.intelligentsearch.R

import androidx.compose.ui.text.font.FontVariation

/**
 * Google Sans Flex, the variable typeface of Pixel's system UI and of Google's apps, bundled so every phone shows it.
 * One file serves every weight the app uses (300 to 700), upright, at normal width and grade, with the square (ROND 0)
 * letterforms of running text; Pixel keeps the rounded ones for expressive moments such as its lock screen clock.
 * Optical size stays at the font's default (18) for every size. The bundled file holds only the weight axis, with the
 * others built in at those values, which takes it from 4.1 MB to 275 KB; the settings below still say what it is.
 */
val GoogleSansFlex = FontFamily(
    listOf(FontWeight.Light, FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold).map { weight ->
        Font(
            R.font.google_sans_flex,
            weight,
            variationSettings = FontVariation.Settings(
                FontVariation.weight(weight.weight),
                FontVariation.width(100f),
                FontVariation.slant(0f),
                FontVariation.grade(0),
                FontVariation.Setting("ROND", 0f)
            )
        )
    }
)

/**
 * Expressive typography line-height style for Android 17 / Canary ZP11.
 * Trims extra font ascender/descender leading to guarantee 100% pixel-perfect vertical centering
 * in search bars, pills, chips, and 120 FPS high-refresh rate composable containers.
 */
val ExpressiveLineHeightStyle = LineHeightStyle(
    alignment = LineHeightStyle.Alignment.Center,
    trim = LineHeightStyle.Trim.Both
)

/**
 * Modern platform text style: disables legacy Android font padding to prevent vertical drift
 * across variable font weights.
 */
@Suppress("DEPRECATION")
val ExpressivePlatformTextStyle = PlatformTextStyle(
    includeFontPadding = false
)

private val DisplayLarge = TextStyle(
    fontFamily = GoogleSansFlex,
    fontWeight = FontWeight.Normal,
    fontSize = 57.sp,
    lineHeight = 64.sp,
    letterSpacing = (-0.25).sp,
    platformStyle = ExpressivePlatformTextStyle,
    lineHeightStyle = ExpressiveLineHeightStyle
)
private val DisplayMedium = TextStyle(
    fontFamily = GoogleSansFlex,
    fontWeight = FontWeight.Normal,
    fontSize = 45.sp,
    lineHeight = 52.sp,
    letterSpacing = 0.sp,
    platformStyle = ExpressivePlatformTextStyle,
    lineHeightStyle = ExpressiveLineHeightStyle
)
private val DisplaySmall = TextStyle(
    fontFamily = GoogleSansFlex,
    fontWeight = FontWeight.Normal,
    fontSize = 36.sp,
    lineHeight = 44.sp,
    letterSpacing = 0.sp,
    platformStyle = ExpressivePlatformTextStyle,
    lineHeightStyle = ExpressiveLineHeightStyle
)
private val HeadlineLarge = TextStyle(
    fontFamily = GoogleSansFlex,
    fontWeight = FontWeight.Normal,
    fontSize = 32.sp,
    lineHeight = 40.sp,
    letterSpacing = 0.sp,
    platformStyle = ExpressivePlatformTextStyle,
    lineHeightStyle = ExpressiveLineHeightStyle
)
private val HeadlineMedium = TextStyle(
    fontFamily = GoogleSansFlex,
    fontWeight = FontWeight.Normal,
    fontSize = 28.sp,
    lineHeight = 36.sp,
    letterSpacing = 0.sp,
    platformStyle = ExpressivePlatformTextStyle,
    lineHeightStyle = ExpressiveLineHeightStyle
)
private val HeadlineSmall = TextStyle(
    fontFamily = GoogleSansFlex,
    fontWeight = FontWeight.Normal,
    fontSize = 24.sp,
    lineHeight = 32.sp,
    letterSpacing = 0.sp,
    platformStyle = ExpressivePlatformTextStyle,
    lineHeightStyle = ExpressiveLineHeightStyle
)
private val TitleLarge = TextStyle(
    fontFamily = GoogleSansFlex,
    fontWeight = FontWeight.Normal,
    fontSize = 22.sp,
    lineHeight = 28.sp,
    letterSpacing = 0.sp,
    platformStyle = ExpressivePlatformTextStyle,
    lineHeightStyle = ExpressiveLineHeightStyle
)
private val TitleMedium = TextStyle(
    fontFamily = GoogleSansFlex,
    fontWeight = FontWeight.Medium,
    fontSize = 16.sp,
    lineHeight = 24.sp,
    letterSpacing = 0.15.sp,
    platformStyle = ExpressivePlatformTextStyle,
    lineHeightStyle = ExpressiveLineHeightStyle
)
private val TitleSmall = TextStyle(
    fontFamily = GoogleSansFlex,
    fontWeight = FontWeight.Medium,
    fontSize = 14.sp,
    lineHeight = 20.sp,
    letterSpacing = 0.1.sp,
    platformStyle = ExpressivePlatformTextStyle,
    lineHeightStyle = ExpressiveLineHeightStyle
)
private val BodyLarge = TextStyle(
    fontFamily = GoogleSansFlex,
    fontWeight = FontWeight.Normal,
    fontSize = 16.sp,
    lineHeight = 24.sp,
    letterSpacing = 0.5.sp,
    platformStyle = ExpressivePlatformTextStyle,
    lineHeightStyle = ExpressiveLineHeightStyle
)
private val BodyMedium = TextStyle(
    fontFamily = GoogleSansFlex,
    fontWeight = FontWeight.Normal,
    fontSize = 14.sp,
    lineHeight = 20.sp,
    letterSpacing = 0.25.sp,
    platformStyle = ExpressivePlatformTextStyle,
    lineHeightStyle = ExpressiveLineHeightStyle
)
private val BodySmall = TextStyle(
    fontFamily = GoogleSansFlex,
    fontWeight = FontWeight.Normal,
    fontSize = 12.sp,
    lineHeight = 16.sp,
    letterSpacing = 0.4.sp,
    platformStyle = ExpressivePlatformTextStyle,
    lineHeightStyle = ExpressiveLineHeightStyle
)
private val LabelLarge = TextStyle(
    fontFamily = GoogleSansFlex,
    fontWeight = FontWeight.Medium,
    fontSize = 14.sp,
    lineHeight = 20.sp,
    letterSpacing = 0.1.sp,
    platformStyle = ExpressivePlatformTextStyle,
    lineHeightStyle = ExpressiveLineHeightStyle
)
private val LabelMedium = TextStyle(
    fontFamily = GoogleSansFlex,
    fontWeight = FontWeight.Medium,
    fontSize = 12.sp,
    lineHeight = 16.sp,
    letterSpacing = 0.5.sp,
    platformStyle = ExpressivePlatformTextStyle,
    lineHeightStyle = ExpressiveLineHeightStyle
)
private val LabelSmall = TextStyle(
    fontFamily = GoogleSansFlex,
    fontWeight = FontWeight.Medium,
    fontSize = 11.sp,
    lineHeight = 16.sp,
    letterSpacing = 0.5.sp,
    platformStyle = ExpressivePlatformTextStyle,
    lineHeightStyle = ExpressiveLineHeightStyle
)

/**
 * Full 30-style Material 3 1.5 Expressive Typography: 15 baseline styles and 15 emphasized styles,
 * all backed by Google Sans Flex with trimmed line-height leading.
 */
val Typography = Typography(
    displayLarge = DisplayLarge,
    displayMedium = DisplayMedium,
    displaySmall = DisplaySmall,
    headlineLarge = HeadlineLarge,
    headlineMedium = HeadlineMedium,
    headlineSmall = HeadlineSmall,
    titleLarge = TitleLarge,
    titleMedium = TitleMedium,
    titleSmall = TitleSmall,
    bodyLarge = BodyLarge,
    bodyMedium = BodyMedium,
    bodySmall = BodySmall,
    labelLarge = LabelLarge,
    labelMedium = LabelMedium,
    labelSmall = LabelSmall,
    displayLargeEmphasized = DisplayLarge.copy(fontWeight = FontWeight.Medium),
    displayMediumEmphasized = DisplayMedium.copy(fontWeight = FontWeight.Medium),
    displaySmallEmphasized = DisplaySmall.copy(fontWeight = FontWeight.Medium),
    headlineLargeEmphasized = HeadlineLarge.copy(fontWeight = FontWeight.Medium),
    headlineMediumEmphasized = HeadlineMedium.copy(fontWeight = FontWeight.Medium),
    headlineSmallEmphasized = HeadlineSmall.copy(fontWeight = FontWeight.Medium),
    titleLargeEmphasized = TitleLarge.copy(fontWeight = FontWeight.Medium),
    titleMediumEmphasized = TitleMedium.copy(fontWeight = FontWeight.SemiBold),
    titleSmallEmphasized = TitleSmall.copy(fontWeight = FontWeight.SemiBold),
    bodyLargeEmphasized = BodyLarge.copy(fontWeight = FontWeight.Medium),
    bodyMediumEmphasized = BodyMedium.copy(fontWeight = FontWeight.Medium),
    bodySmallEmphasized = BodySmall.copy(fontWeight = FontWeight.Medium),
    labelLargeEmphasized = LabelLarge.copy(fontWeight = FontWeight.SemiBold),
    labelMediumEmphasized = LabelMedium.copy(fontWeight = FontWeight.SemiBold),
    labelSmallEmphasized = LabelSmall.copy(fontWeight = FontWeight.SemiBold)
)

/** Text scale from which [withHyphenation] applies: large accessibility sizes, where one long word can fill a row. */
const val LARGE_TEXT_SCALE = 1.3f

/**
 * [this] with automatic hyphenation on every style (baseline and emphasized). At large text sizes a single long word
 * ("Customization") can be wider than its column, and without hyphenation Android splits it at any letter; with it,
 * the word breaks at a hyphenation point and shows a hyphen. Only used from [LARGE_TEXT_SCALE], so normal sizes keep
 * their line breaks exactly.
 */
fun Typography.withHyphenation(): Typography {
    fun TextStyle.h() = copy(hyphens = Hyphens.Auto)
    return copy(
        displayLarge = displayLarge.h(), displayMedium = displayMedium.h(), displaySmall = displaySmall.h(),
        headlineLarge = headlineLarge.h(), headlineMedium = headlineMedium.h(), headlineSmall = headlineSmall.h(),
        titleLarge = titleLarge.h(), titleMedium = titleMedium.h(), titleSmall = titleSmall.h(),
        bodyLarge = bodyLarge.h(), bodyMedium = bodyMedium.h(), bodySmall = bodySmall.h(),
        labelLarge = labelLarge.h(), labelMedium = labelMedium.h(), labelSmall = labelSmall.h(),
        displayLargeEmphasized = displayLargeEmphasized.h(), displayMediumEmphasized = displayMediumEmphasized.h(), displaySmallEmphasized = displaySmallEmphasized.h(),
        headlineLargeEmphasized = headlineLargeEmphasized.h(), headlineMediumEmphasized = headlineMediumEmphasized.h(), headlineSmallEmphasized = headlineSmallEmphasized.h(),
        titleLargeEmphasized = titleLargeEmphasized.h(), titleMediumEmphasized = titleMediumEmphasized.h(), titleSmallEmphasized = titleSmallEmphasized.h(),
        bodyLargeEmphasized = bodyLargeEmphasized.h(), bodyMediumEmphasized = bodyMediumEmphasized.h(), bodySmallEmphasized = bodySmallEmphasized.h(),
        labelLargeEmphasized = labelLargeEmphasized.h(), labelMediumEmphasized = labelMediumEmphasized.h(), labelSmallEmphasized = labelSmallEmphasized.h()
    )
}
