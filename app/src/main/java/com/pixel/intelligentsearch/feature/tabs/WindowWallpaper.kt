package com.pixel.intelligentsearch.feature.tabs

import android.graphics.drawable.Drawable
import android.view.Window
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.drawable.toDrawable
import com.pixel.intelligentsearch.feature.tabs.ui.findActivity

/**
 * Shows Android's wallpaper behind the window while [enabled], and only then.
 *
 * A window over the wallpaper loses Android's back-to-home preview (the window shrinking towards the home screen as
 * the back gesture is held): Android plays only the arrow for it. So the window shows the wallpaper only while a page
 * that looks through to it is in sight (Gallery), and Settings, where back leaves the app, never does.
 *
 * The window is translucent from its start (SettingsActivity.onCreate), so turning this on later is safe: the wallpaper shows at
 * once, behind every frame, and the window's buffer is cleared between frames (on the Pixel 11 Pro XL, Android 17,
 * switched on and off five times in a row it showed the wallpaper each time).
 */
@Composable
internal fun WallpaperBehindWindow(enabled: Boolean) {
    val context = LocalContext.current
    DisposableEffect(enabled, context) {
        val window = context.findActivity()?.window
        if (!enabled || window == null) return@DisposableEffect onDispose { }
        // Counted: the tabs, Gallery itself, and the back swipe's picture of Gallery may all ask, and one letting go
        // mustn't take the wallpaper or transparent background from the others (nor save TRANSPARENT as oldBackground).
        val existing = wallpaperAskers[window]
        if (existing == null) {
            val oldBackground = window.decorView.background
            wallpaperAskers[window] = WallpaperWindowState(askers = 1, oldBackground = oldBackground)
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
            window.setBackgroundDrawable(android.graphics.Color.TRANSPARENT.toDrawable())
        } else {
            existing.askers++
        }
        onDispose {
            val state = wallpaperAskers[window] ?: return@onDispose
            val left = state.askers - 1
            if (left > 0) {
                state.askers = left
            } else {
                wallpaperAskers.remove(window)
                if (window.decorView.isAttachedToWindow) {
                    runCatching { window.setBackgroundBlurRadius(0) }
                }
                window.setBackgroundDrawable(state.oldBackground)
                window.clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
            }
        }
    }
}

private class WallpaperWindowState(var askers: Int, val oldBackground: Drawable?)

/** How many [WallpaperBehindWindow]s want each window's wallpaper now, and the background to restore. Main thread only. */
private val wallpaperAskers = java.util.WeakHashMap<Window, WallpaperWindowState>()

/**
 * Whether Android draws the wallpaper behind this window when it asks for it (FLAG_SHOW_WALLPAPER): not in split
 * screen, a desktop window or picture-in-picture, where the task is drawn without the wallpaper and a window's holes
 * (BlendMode.Clear) show black. Where it doesn't, Gallery's windows look through to the mesh of the wallpaper's colors
 * instead, as with Colors only.
 */
internal fun wallpaperShowsBehind(activity: android.app.Activity?): Boolean =
    activity == null || !(activity.isInMultiWindowMode || activity.isInPictureInPictureMode)

/**
 * [wallpaperShowsBehind] as state, for this window: read again as the window enters or leaves split screen or
 * picture-in-picture, and on every resize (a split's divider drag), as soon as the screen composes for it, so a frame
 * at the new size never shows a hole onto a wallpaper that isn't there.
 */
@Composable
internal fun rememberWallpaperShowsBehind(): Boolean {
    val activity = LocalContext.current.findActivity()
    val size = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize
    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    val changes = androidx.compose.runtime.remember(activity) { androidx.compose.runtime.mutableIntStateOf(0) }
    DisposableEffect(activity) {
        val owner = activity as? androidx.activity.ComponentActivity ?: return@DisposableEffect onDispose { }
        val multiWindow = androidx.core.util.Consumer<androidx.core.app.MultiWindowModeChangedInfo> { changes.intValue++ }
        val pip = androidx.core.util.Consumer<androidx.core.app.PictureInPictureModeChangedInfo> { changes.intValue++ }
        owner.addOnMultiWindowModeChangedListener(multiWindow)
        owner.addOnPictureInPictureModeChangedListener(pip)
        onDispose {
            owner.removeOnMultiWindowModeChangedListener(multiWindow)
            owner.removeOnPictureInPictureModeChangedListener(pip)
        }
    }
    return androidx.compose.runtime.remember(activity, size, configuration, changes.intValue) { wallpaperShowsBehind(activity) }
}
