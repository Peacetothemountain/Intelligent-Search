package com.pixel.intelligentsearch.feature.tabs.gallery

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.pixel.intelligentsearch.core.theme.isDark
import com.pixel.intelligentsearch.feature.search.MAX_OVERLAY_SCRIM
import com.pixel.intelligentsearch.feature.tabs.ui.Symbols

/** Whether a scheme is the dark one. */
internal val ColorScheme.dark: Boolean get() = isDark

/** The check badge on the look that is on. */
@Composable
internal fun CheckBadge(size: Dp, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Box(modifier.size(size).background(scheme.primary, CircleShape), contentAlignment = Alignment.Center) {
        Icon(Symbols.Check, null, tint = scheme.onPrimary, modifier = Modifier.size(size * 0.68f))
    }
}

/**
 * The search page as a drawn summary (gallery_design.md 5.2): the wallpaper's main color under the look's dimming, or
 * the plain surface; the field in its opacity; rows in the phone's colors. Opaque, so it never fights the backdrop.
 */
@Composable
internal fun SearchTile(look: Look, phoneDark: Boolean, wallMain: Color, big: Boolean, modifier: Modifier = Modifier) {
    val schemes = rememberLookSchemes(look)
    val dark = look.appDark(phoneDark)
    val s = schemes.of(dark)
    val q = look.search
    val scrimColor = if (dark) Color.Black else s.surfaceContainer
    val scrimAlpha = (1f - q.transparency / 100f) * MAX_OVERLAY_SCRIM
    // With the look's own wallpaper behind it, search dims that wallpaper's main color.
    val store = LocalWallpaperStore.current
    val own = if (store != null) wallpaperOf(look, dark) else null
    val main = if (store != null && own != null) Color(store.palettes[own.id]?.main ?: own.base) else wallMain
    val fill = if (q.wallpaper) scrimColor.copy(alpha = scrimAlpha).compositeOver(main) else s.surface
    val field = s.surfaceContainerHigh.copy(alpha = q.pillOpacity / 100f).compositeOver(fill)
    val accent = s.primary
    val line = s.onSurface.copy(alpha = 0.4f).compositeOver(fill)
    val outline = s.outlineVariant.copy(alpha = 0.6f)
    val shape = RoundedCornerShape(if (big) 18.dp else 14.dp)
    Canvas(
        modifier
            .size(if (big) 88.dp else 48.dp, if (big) 156.dp else 48.dp)
            .clip(shape)
            .background(fill)
            .border(1.dp, outline, shape)
    ) {
        val u = if (big) 1f else 0.5f
        val padX = (if (big) 10.dp else 6.dp).toPx()
        var y = (if (big) 12.dp else 7.dp).toPx()
        val fh = (if (big) 18.dp else 9.dp).toPx()
        drawRoundRect(field, Offset(padX, y), Size(size.width - 2 * padX, fh), CornerRadius(fh / 2))
        y += fh + (if (big) 14.dp else 5.dp).toPx()
        val rh = (if (big) 14.dp else 7.dp).toPx()
        repeat(if (big) 4 else 2) {
            drawCircle(accent, rh / 2, Offset(padX + rh / 2, y + rh / 2))
            val lh = (if (big) 4.dp else 3.dp).toPx()
            drawRoundRect(line, Offset(padX + rh + (if (big) 7.dp else 4.dp).toPx(), y + rh / 2 - lh / 2), Size(size.width - 2 * padX - rh - 7.dp.toPx() * u, lh), CornerRadius(lh / 2))
            y += rh + (if (big) 11.dp else 5.dp).toPx()
        }
    }
}
