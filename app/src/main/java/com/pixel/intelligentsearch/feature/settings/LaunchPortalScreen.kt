package com.pixel.intelligentsearch.feature.settings

import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import com.pixel.intelligentsearch.core.data.settings.rememberSetting
import com.pixel.intelligentsearch.core.data.SettingsManager
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.os.Build
import android.util.Log
import android.widget.Toast
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.pixel.intelligentsearch.MainActivity
import com.pixel.intelligentsearch.R
import com.pixel.intelligentsearch.feature.widget.SearchTileService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val ADD_TILE_YOURSELF = "You can add it yourself: open Quick Settings, tap the pencil and drag Intelligent Search in."

/**
 * What to tell the user after asking Android to add the Search tile, from the request's [result] code. Android
 * shows its own dialog for a new tile, so adding it or turning it down needs no message; everything else does,
 * since otherwise the tap seems to do nothing.
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal fun tileRequestMessage(result: Int): String? = when (result) {
    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED,
    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED -> null
    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> "Search tile is already in Quick Settings."
    StatusBarManager.TILE_ADD_REQUEST_ERROR_APP_NOT_IN_FOREGROUND ->
        "Android only adds the tile while Intelligent Search is open. $ADD_TILE_YOURSELF"
    StatusBarManager.TILE_ADD_REQUEST_ERROR_REQUEST_IN_PROGRESS ->
        "Another request to add a tile is still open. $ADD_TILE_YOURSELF"
    StatusBarManager.TILE_ADD_REQUEST_ERROR_NO_STATUS_BAR_SERVICE ->
        "This device can't add tiles for apps. $ADD_TILE_YOURSELF"
    else -> "Android couldn't add the tile. $ADD_TILE_YOURSELF"
}

internal fun buildSearchShortcutInfo(context: Context): ShortcutInfo =
    ShortcutInfo.Builder(context, "intelligent_search_main")
        .setShortLabel("Search")
        .setIcon(Icon.createWithResource(context, R.mipmap.ic_launcher))
        .setIntent(
            Intent(context, MainActivity::class.java).apply {
                action = Intent.ACTION_MAIN
            }
        )
        .build()

/**
 * Asks the launcher to pin the Search shortcut to the home screen; false when it can't pin shortcuts. The launcher
 * shows its own dialog, so no result is asked for: a result broadcast nothing receives would only reach other apps.
 */
internal fun requestSearchShortcut(context: Context, prebuiltInfo: ShortcutInfo? = null): Boolean {
    val shortcutManager = context.getSystemService(ShortcutManager::class.java)
    if (shortcutManager == null || !shortcutManager.isRequestPinShortcutSupported) return false
    return try {
        val pinShortcutInfo = prebuiltInfo ?: buildSearchShortcutInfo(context)
        shortcutManager.requestPinShortcut(pinShortcutInfo, null)
    } catch (e: Exception) {
        Log.w("IntelligentSearch", "Unexpected error", e)
        false
    }
}

@Composable
fun LaunchPortalScreen(prefs: SharedPreferences, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prebuiltShortcutInfo = remember(context) { buildSearchShortcutInfo(context.applicationContext ?: context) }
    Box(modifier = Modifier.fillMaxSize()) {
        val morphAnimationEnabled by rememberSetting(SettingsManager.MORPH_ANIMATION_ENABLED) {}
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                SettingsTopBar("Launch Portal", onBack)
            }
        ) { padding ->
            CardsAboveMorphAnimation(
                morphAnimationEnabled = morphAnimationEnabled,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    contentAlignment = androidx.compose.ui.Alignment.TopCenter
                ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = com.pixel.intelligentsearch.core.ui.FoldablePosture.READING_MAX_WIDTH_DP)
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    SettingsSectionHeader("Add to Your Phone")
                    SegmentedSettingsCard {
                        item {
                            SettingsRow(
                                title = "Search Tile",
                                subtitle = "Add an Intelligent Search tile to Quick Settings",
                                icon = Symbols.Outlined.ViewAgenda,
                                onClick = {
                                    if (Build.VERSION.SDK_INT >= 33) {
                                        try {
                                            val statusBarManager = context.getSystemService(StatusBarManager::class.java)
                                            val componentName = ComponentName(context, SearchTileService::class.java)
                                            val icon = Icon.createWithResource(context, R.drawable.ic_search_lens_expressive)
                                            statusBarManager?.requestAddTileService(
                                                componentName,
                                                "Intelligent Search",
                                                icon,
                                                context.mainExecutor
                                            ) { result ->
                                                tileRequestMessage(result)?.let {
                                                    Toast.makeText(context, it, Toast.LENGTH_LONG).show()
                                                }
                                            }
                                        } catch (e: Exception) {
                                            Log.w("IntelligentSearch", "Unexpected error", e)
                                        }
                                    } else {
                                        Toast.makeText(context, ADD_TILE_YOURSELF, Toast.LENGTH_LONG).show()
                                    }
                                },
                                showDivider = false
                            )
                        }
                        item {
                            SettingsRow(
                                title = "Home Screen Shortcut",
                                subtitle = "Pin a direct search shortcut to your home screen",
                                icon = Symbols.Outlined.AddHome,
                                onClick = {
                                    scope.launch {
                                        val pinned = withContext(Dispatchers.IO) {
                                            requestSearchShortcut(context, prebuiltShortcutInfo)
                                        }
                                        if (!pinned) {
                                            Toast.makeText(context, "Your home screen can't add shortcuts from apps.", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                },
                                showDivider = false
                            )
                        }
                    }

                    // A header and its card, spaced like Web Search's sections.
                    AlwaysWithinReachSection()
                }
                }
            }
        }
    }
}
