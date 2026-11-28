package com.pixel.intelligentsearch.feature.gemini

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Pixel-calibrated outlined vector icons matching the official Gemini floating pill (`1927.png`),
 * official Voice bar (`1931.png`), official "Ask Gemini" bar (`1929.png`), and official `+`
 * attachment & tools bottom sheet (`1930.png`).
 */

/** Slender wide-spanning `+` matching the left-most floating pill button in `1927.png`. */
internal val GeminiPillPlusIcon: ImageVector by lazy {
    icon24("GeminiPillPlus") {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.65f,
            strokeLineCap = StrokeCap.Round
        ) {
            moveTo(12f, 4.0f); lineTo(12f, 20.0f)
            moveTo(4.0f, 12f); lineTo(20.0f, 12f)
        }
    }
}

/** Rounded-rectangle with centered upward arrow (Share screen with Live, `1927.png`). */
internal val ShareScreenIcon: ImageVector by lazy {
    icon24("GeminiShareScreen") {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.95f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(6.6f, 4.9f); lineTo(17.4f, 4.9f)
            arcTo(3.8f, 3.8f, 0f, false, true, 21.2f, 8.7f); lineTo(21.2f, 15.3f)
            arcTo(3.8f, 3.8f, 0f, false, true, 17.4f, 19.1f); lineTo(6.6f, 19.1f)
            arcTo(3.8f, 3.8f, 0f, false, true, 2.8f, 15.3f); lineTo(2.8f, 8.7f)
            arcTo(3.8f, 3.8f, 0f, false, true, 6.6f, 4.9f); close()
        }
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.95f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(12.0f, 15.3f); lineTo(12.0f, 9.0f)
            moveTo(9.0f, 11.85f); lineTo(12.0f, 8.85f); lineTo(15.0f, 11.85f)
        }
    }
}

/** Rounded Material microphone with clean vertical stem (no flat base foot, `1927.png`). */
internal val GeminiPillMicIcon: ImageVector by lazy {
    icon24("GeminiPillMic") {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.90f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(12f, 3.5f)
            arcTo(2.95f, 2.95f, 0f, false, true, 14.95f, 6.45f)
            lineTo(14.95f, 11.45f)
            arcTo(2.95f, 2.95f, 0f, false, true, 9.05f, 11.45f)
            lineTo(9.05f, 6.45f)
            arcTo(2.95f, 2.95f, 0f, false, true, 12f, 3.5f)
            close()
        }
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.90f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(5.65f, 10.9f)
            lineTo(5.65f, 11.2f)
            arcTo(6.35f, 6.35f, 0f, false, false, 18.35f, 11.2f)
            lineTo(18.35f, 10.9f)
        }
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.90f,
            strokeLineCap = StrokeCap.Round
        ) {
            moveTo(12f, 17.55f)
            lineTo(12f, 20.5f)
        }
    }
}

/** Crisp slender rounded `X` close icon matching the right-most pill button in `1927.png`. */
internal val GeminiCloseIcon: ImageVector by lazy {
    icon24("GeminiClose") {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.70f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(5.8f, 5.8f); lineTo(18.2f, 18.2f)
            moveTo(18.2f, 5.8f); lineTo(5.8f, 18.2f)
        }
    }
}

/** Slender wide-spanning `+` icon matching the Voice (`1931.png`) and Ask (`1929.png`) bars. */
internal val GeminiPlusIcon: ImageVector by lazy {
    icon24("GeminiPlus") {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.70f,
            strokeLineCap = StrokeCap.Round
        ) {
            moveTo(12f, 4.25f); lineTo(12f, 19.75f)
            moveTo(4.25f, 12f); lineTo(19.75f, 12f)
        }
    }
}

/** Sleek outlined Gemini microphone with concentric U-cradle and clean vertical stem (`1929.png`, `1931.png`). */
internal val GeminiMicIcon: ImageVector by lazy {
    icon24("GeminiMic") {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.80f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(12f, 3.6f)
            arcTo(2.80f, 2.80f, 0f, false, true, 14.80f, 6.40f)
            lineTo(14.80f, 11.45f)
            arcTo(2.80f, 2.80f, 0f, false, true, 9.20f, 11.45f)
            lineTo(9.20f, 6.40f)
            arcTo(2.80f, 2.80f, 0f, false, true, 12f, 3.6f)
            close()
        }
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.80f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(5.65f, 10.9f)
            lineTo(5.65f, 11.2f)
            arcTo(6.35f, 6.35f, 0f, false, false, 18.35f, 11.2f)
            lineTo(18.35f, 10.9f)
        }
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.80f,
            strokeLineCap = StrokeCap.Round
        ) {
            moveTo(12f, 17.55f)
            lineTo(12f, 20.5f)
        }
    }
}

/** Gemini Live speaking profile (smooth S-curve + horizontal left tail) + 2 mouth-centered concentric arcs (`1929.png`). */
internal val GeminiLiveIcon: ImageVector by lazy {
    icon24("GeminiLive") {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.80f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(10.3f, 4.4f)
            curveTo(11.0f, 6.2f, 13.4f, 7.2f, 13.4f, 8.6f)
            curveTo(13.4f, 9.8f, 11.6f, 10.0f, 11.2f, 11.1f)
            curveTo(10.9f, 11.9f, 11.0f, 12.3f, 10.1f, 12.8f)
            curveTo(8.9f, 13.4f, 9.1f, 14.4f, 10.0f, 15.1f)
            curveTo(10.7f, 15.6f, 10.6f, 17.0f, 9.7f, 17.9f)
            curveTo(8.8f, 18.7f, 7.1f, 18.6f, 5.2f, 18.5f)
        }
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.80f,
            strokeLineCap = StrokeCap.Round
        ) {
            moveTo(14.95f, 11.45f)
            curveTo(16.25f, 13.05f, 16.25f, 15.35f, 14.95f, 16.95f)
        }
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.80f,
            strokeLineCap = StrokeCap.Round
        ) {
            moveTo(16.70f, 10.10f)
            curveTo(19.15f, 12.20f, 19.15f, 16.20f, 16.70f, 18.30f)
        }
    }
}

/**
 * Outlined rounded landscape screen with an open top-right corner cradling a solid 4-point Gemini
 * sparkle (calibrated to `zoom_nat_screen_tile.png` at uniform `1.80f` sheet stroke weight).
 */
internal val GeminiSheetScreenIcon: ImageVector by lazy {
    icon24("GeminiSheetScreen") {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.80f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(18.8f, 13.6f)
            lineTo(18.8f, 15.8f)
            arcTo(3.2f, 3.2f, 0f, false, true, 15.6f, 19.0f)
            lineTo(6.2f, 19.0f)
            arcTo(3.2f, 3.2f, 0f, false, true, 3.0f, 15.8f)
            lineTo(3.0f, 10.6f)
            arcTo(3.2f, 3.2f, 0f, false, true, 6.2f, 7.4f)
            lineTo(11.4f, 7.4f)
        }
        path(
            fill = SolidColor(Color.Black),
            pathFillType = PathFillType.NonZero
        ) {
            moveTo(16.8f, 4.3f)
            curveTo(16.8f, 6.75f, 18.05f, 8.0f, 20.5f, 8.0f)
            curveTo(18.05f, 8.0f, 16.8f, 9.25f, 16.8f, 11.7f)
            curveTo(16.8f, 9.25f, 15.55f, 8.0f, 13.1f, 8.0f)
            curveTo(15.55f, 8.0f, 16.8f, 6.75f, 16.8f, 4.3f)
            close()
        }
    }
}

/** Outlined photo frame with smooth curved hills, hollow sun ring, and `+` badge (Photos tile, `1930.png`). */
internal val GeminiAddPhotoIcon: ImageVector by lazy {
    icon24("GeminiAddPhoto") {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.80f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(13.2f, 18.6f); lineTo(6.4f, 18.6f)
            arcTo(3.2f, 3.2f, 0f, false, true, 3.2f, 15.4f); lineTo(3.2f, 6.6f)
            arcTo(3.2f, 3.2f, 0f, false, true, 6.4f, 3.4f); lineTo(15.2f, 3.4f)
            arcTo(3.2f, 3.2f, 0f, false, true, 18.4f, 6.6f); lineTo(18.4f, 13.4f)
        }
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.80f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(3.2f, 13.3f)
            curveTo(5.4f, 9.6f, 9.4f, 9.8f, 12.4f, 15.0f)
            moveTo(11.3f, 13.6f)
            quadTo(14.9f, 11.5f, 18.4f, 13.4f)
        }
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.80f,
            strokeLineCap = StrokeCap.Round
        ) {
            moveTo(14.3f, 6.05f)
            arcTo(1.45f, 1.45f, 0f, false, true, 14.3f, 8.95f)
            arcTo(1.45f, 1.45f, 0f, false, true, 14.3f, 6.05f)
            close()
        }
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.80f,
            strokeLineCap = StrokeCap.Round
        ) {
            moveTo(18.2f, 15.8f); lineTo(18.2f, 20.6f)
            moveTo(15.8f, 18.2f); lineTo(20.6f, 18.2f)
        }
    }
}

/** Sleek rounded camera body with detached top shutter bar and centered lens ring (Camera tile, `1930.png`). */
internal val GeminiCameraIcon: ImageVector by lazy {
    icon24("GeminiCamera") {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.80f,
            strokeLineCap = StrokeCap.Round
        ) {
            moveTo(9.0f, 4.6f); lineTo(15.0f, 4.6f)
        }
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.80f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(6.8f, 7.4f); lineTo(17.2f, 7.4f)
            arcTo(3.6f, 3.6f, 0f, false, true, 20.8f, 11.0f); lineTo(20.8f, 15.8f)
            arcTo(3.6f, 3.6f, 0f, false, true, 17.2f, 19.4f); lineTo(6.8f, 19.4f)
            arcTo(3.6f, 3.6f, 0f, false, true, 3.2f, 15.8f); lineTo(3.2f, 11.0f)
            arcTo(3.6f, 3.6f, 0f, false, true, 6.8f, 7.4f); close()
        }
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.80f
        ) {
            moveTo(12.0f, 10.65f)
            arcTo(2.75f, 2.75f, 0f, false, true, 12.0f, 16.15f)
            arcTo(2.75f, 2.75f, 0f, false, true, 12.0f, 10.65f)
            close()
        }
    }
}

/** Slim vertical concentric paperclip icon (Files tile, `1930.png`). */
internal val GeminiPaperclipIcon: ImageVector by lazy {
    icon24("GeminiPaperclip") {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.80f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(15.8f, 8.2f)
            lineTo(15.8f, 15.2f)
            arcTo(3.8f, 3.8f, 0f, false, true, 8.2f, 15.2f)
            lineTo(8.2f, 7.4f)
            arcTo(2.55f, 2.55f, 0f, false, true, 13.3f, 7.4f)
            lineTo(13.3f, 15.0f)
            arcTo(1.28f, 1.28f, 0f, false, true, 10.74f, 15.0f)
            lineTo(10.74f, 8.8f)
        }
    }
}

/** Smoothly rounded Google Drive triangle with 3-fold pinwheel ribbon dividers (Drive tile, `1930.png`). */
internal val GeminiDriveIcon: ImageVector by lazy {
    icon24("GeminiDrive") {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.80f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(10.01f, 5.95f)
            arcTo(2.3f, 2.3f, 0f, false, true, 13.99f, 5.95f)
            lineTo(19.53f, 15.55f)
            arcTo(2.3f, 2.3f, 0f, false, true, 17.54f, 19.0f)
            lineTo(6.46f, 19.0f)
            arcTo(2.3f, 2.3f, 0f, false, true, 4.47f, 15.55f)
            close()
        }
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.80f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(6.45f, 12.11f); lineTo(14.4f, 12.11f)
            moveTo(12.0f, 16.27f); lineTo(15.97f, 9.38f)
            moveTo(9.6f, 12.11f); lineTo(13.58f, 19.0f)
        }
    }
}

/** Crisp 3-panel folded accordion map icon (Map tile, `1930.png`). */
internal val GeminiMapIcon: ImageVector by lazy {
    icon24("GeminiMap") {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.80f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(4.1f, 6.2f)
            lineTo(9.37f, 4.4f)
            lineTo(14.63f, 6.2f)
            lineTo(19.9f, 4.4f)
            lineTo(19.9f, 17.8f)
            lineTo(14.63f, 19.6f)
            lineTo(9.37f, 17.8f)
            lineTo(4.1f, 19.6f)
            close()
        }
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.80f,
            strokeLineCap = StrokeCap.Round
        ) {
            moveTo(9.37f, 4.5f); lineTo(9.37f, 17.7f)
            moveTo(14.63f, 6.3f); lineTo(14.63f, 19.5f)
        }
    }
}

/** Rounded square frame with rolling hill horizon and curved banana with flat stem (Create images, `1930.png`). */
internal val GeminiCreateImagesIcon: ImageVector by lazy {
    icon24("GeminiCreateImages") {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.80f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(7.8f, 3.6f); lineTo(16.2f, 3.6f)
            arcTo(4.2f, 4.2f, 0f, false, true, 20.4f, 7.8f); lineTo(20.4f, 16.2f)
            arcTo(4.2f, 4.2f, 0f, false, true, 16.2f, 20.4f); lineTo(7.8f, 20.4f)
            arcTo(4.2f, 4.2f, 0f, false, true, 3.6f, 16.2f); lineTo(3.6f, 7.8f)
            arcTo(4.2f, 4.2f, 0f, false, true, 7.8f, 3.6f); close()
        }
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.80f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(13.8f, 7.2f)
            lineTo(15.9f, 7.2f)
            curveTo(16.1f, 8.7f, 17.4f, 10.6f, 17.2f, 13.0f)
            curveTo(17.0f, 16.1f, 14.2f, 17.8f, 10.8f, 17.6f)
            curveTo(8.8f, 17.5f, 7.2f, 16.5f, 7.1f, 15.4f)
            curveTo(7.0f, 14.5f, 7.9f, 14.1f, 9.1f, 14.0f)
            curveTo(12.2f, 13.7f, 14.0f, 11.4f, 13.8f, 7.2f)
            close()
        }
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.80f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(3.6f, 13.9f)
            curveTo(6.2f, 10.9f, 9.6f, 11.1f, 12.2f, 12.7f)
            moveTo(17.0f, 14.0f)
            quadTo(18.8f, 13.9f, 20.4f, 14.8f)
        }
    }
}

/** Wide sleek rounded clapperboard with floating INSET clapper bar & 2 diagonal stripes (Create videos, `zoom_1930_rows.png`). */
internal val GeminiCreateVideosIcon: ImageVector by lazy {
    icon24("GeminiCreateVideos") {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.80f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(7.0f, 5.0f); lineTo(17.0f, 5.0f)
            arcTo(3.8f, 3.8f, 0f, false, true, 20.8f, 8.8f); lineTo(20.8f, 15.2f)
            arcTo(3.8f, 3.8f, 0f, false, true, 17.0f, 19.0f); lineTo(7.0f, 19.0f)
            arcTo(3.8f, 3.8f, 0f, false, true, 3.2f, 15.2f); lineTo(3.2f, 8.8f)
            arcTo(3.8f, 3.8f, 0f, false, true, 7.0f, 5.0f); close()
        }
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.80f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(6.8f, 9.6f); lineTo(17.4f, 9.6f)
            moveTo(7.8f, 5.2f); lineTo(10.8f, 9.5f)
            moveTo(13.2f, 5.2f); lineTo(16.2f, 9.5f)
        }
    }
}

/** Beamed double eighth note with single slanted beam, floating accent dash & hollow noteheads (Create music, `1930.png`). */
internal val GeminiCreateMusicIcon: ImageVector by lazy {
    icon24("GeminiCreateMusic") {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.80f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(9.75f, 16.9f)
            lineTo(9.75f, 7.6f)
            quadTo(9.75f, 5.9f, 11.45f, 5.65f)
            lineTo(17.45f, 4.75f)
            quadTo(19.15f, 4.5f, 19.15f, 6.2f)
            lineTo(19.15f, 15.1f)
        }
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.80f,
            strokeLineCap = StrokeCap.Round
        ) {
            moveTo(12.7f, 8.95f); lineTo(16.6f, 8.36f)
        }
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.80f
        ) {
            moveTo(7.2f, 14.35f)
            arcTo(2.55f, 2.55f, 0f, false, true, 7.2f, 19.45f)
            arcTo(2.55f, 2.55f, 0f, false, true, 7.2f, 14.35f)
            close()

            moveTo(16.6f, 12.55f)
            arcTo(2.55f, 2.55f, 0f, false, true, 16.6f, 17.65f)
            arcTo(2.55f, 2.55f, 0f, false, true, 16.6f, 12.55f)
            close()
        }
    }
}

/** Two overlapping generously rounded squares with crisp gap and centered `+` (Canvas, `1930.png`). */
internal val GeminiCanvasIcon: ImageVector by lazy {
    icon24("GeminiCanvas") {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.80f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(5.7f, 15.7f)
            arcTo(2.2f, 2.2f, 0f, false, true, 3.5f, 13.5f)
            lineTo(3.5f, 6.0f)
            arcTo(2.5f, 2.5f, 0f, false, true, 6.0f, 3.5f)
            lineTo(13.5f, 3.5f)
            arcTo(2.2f, 2.2f, 0f, false, true, 15.7f, 5.7f)
        }
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.80f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(11.1f, 8.3f); lineTo(17.7f, 8.3f)
            arcTo(2.8f, 2.8f, 0f, false, true, 20.5f, 11.1f); lineTo(20.5f, 17.7f)
            arcTo(2.8f, 2.8f, 0f, false, true, 17.7f, 20.5f); lineTo(11.1f, 20.5f)
            arcTo(2.8f, 2.8f, 0f, false, true, 8.3f, 17.7f); lineTo(8.3f, 11.1f)
            arcTo(2.8f, 2.8f, 0f, false, true, 11.1f, 8.3f); close()
        }
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.80f,
            strokeLineCap = StrokeCap.Round
        ) {
            moveTo(14.4f, 11.7f); lineTo(14.4f, 17.1f)
            moveTo(11.7f, 14.4f); lineTo(17.1f, 14.4f)
        }
    }
}

private inline fun icon24(name: String, block: ImageVector.Builder.() -> Unit): ImageVector =
    ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply(block).build()
