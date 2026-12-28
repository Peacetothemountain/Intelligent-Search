package com.pixel.intelligentsearch.feature.search

import com.pixel.intelligentsearch.core.system.launchSafeIntent
import com.pixel.intelligentsearch.core.ui.AppIconImage
import com.pixel.intelligentsearch.core.ui.rememberAppIcon
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.BitmapDrawable
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pixel.intelligentsearch.core.search.AndroidSettingResult
import com.pixel.intelligentsearch.core.theme.GoogleSansFlex
import com.pixel.intelligentsearch.feature.settings.expressiveRowClickable

/** Marks an App Info row's app icon, for tests. */
internal const val ANDROID_SETTING_APP_ICON_TAG = "android_setting_app_icon"

/** One Android Settings result, laid out like a contact or file row; TalkBack reads it as e.g. "Battery settings". */
@Composable
internal fun AndroidSettingRow(
    result: AndroidSettingResult,
    modifier: Modifier = Modifier,
    iconPack: String? = null,
    onLongClick: (() -> Unit)? = null,
    trailingContent: (@Composable () -> Unit)? = null,
    onClick: () -> Unit
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) { contentDescription = result.spokenLabel }
            .moreOptions(onLongClick)
            .expressiveRowClickable(onLongClick = onLongClick, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // An App Info page loads the app's themed/badged icon off the main thread honoring activeIconPack.
        val app = result.app
        if (app != null) {
            val otherProfile = app.isOtherProfile() ||
                app.profileType != com.pixel.intelligentsearch.core.data.ProfileType.PERSONAL ||
                app.isPrivateProfile
            val iconPx = with(LocalDensity.current) { 40.dp.roundToPx() }
            val appIcon = rememberAppIcon(
                packageName = app.packageName,
                iconPack = iconPack,
                otherProfile = otherProfile,
                fallback = app.icon as? BitmapDrawable,
                sizePx = iconPx,
                userHandle = app.userHandle,
                activityName = app.activityName
            )
            AppIconImage(
                icon = appIcon,
                modifier = Modifier.size(40.dp).testTag(ANDROID_SETTING_APP_ICON_TAG)
            ) {
                Box(modifier = Modifier.size(40.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(imageVector = androidSettingIcon(result.iconType), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else {
            Box(modifier = Modifier.size(40.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape), contentAlignment = Alignment.Center) {
                Icon(imageVector = androidSettingIcon(result.iconType), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            // The row says it whole ("Wi-Fi settings"); its lines are not read again after it.
            Text(result.title, color = MaterialTheme.colorScheme.onSurface, fontSize = 16.sp, fontFamily = GoogleSansFlex, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.clearAndSetSemantics {})
            Text(result.subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, fontFamily = GoogleSansFlex, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.clearAndSetSemantics {})
        }
        trailingContent?.invoke()
    }
}

/** The Material Symbols icon for a catalogue page's icon type. */
internal fun androidSettingIcon(iconType: String): ImageVector = when (iconType) {
    // The app's own pages (AppSettingsCatalog), with the icons its settings list shows them by.
    "is_appearance" -> Symbols.Outlined.Palette
    "is_sources" -> Symbols.Outlined.ZoomIn
    "is_behavior" -> Symbols.Outlined.Tune
    "is_widget" -> Symbols.Outlined.Widgets
    "is_launch" -> Symbols.Outlined.RocketLaunch
    "is_discover" -> Symbols.Outlined.Today
    "is_about" -> Symbols.Outlined.Info
    "is_pills" -> Symbols.Outlined.AppRegistration
    "is_hidden" -> Symbols.Outlined.VisibilityOff
    "is_web" -> Symbols.Outlined.TravelExplore
    "is_contacts" -> Symbols.Outlined.Contacts
    "is_files" -> Symbols.Outlined.FolderOpen
    "is_icons" -> Symbols.Outlined.Interests
    "is_backup" -> Symbols.Outlined.Shield
    "is_ai" -> Symbols.Outlined.AutoAwesome
    "is_setup" -> Symbols.Outlined.Checklist
    "is_gallery" -> com.pixel.intelligentsearch.feature.tabs.PillSymbols.Style
    "is_wellbeing" -> com.pixel.intelligentsearch.feature.tabs.PillSymbols.Spa
    "wifi" -> Symbols.Outlined.Wifi
    "network" -> Symbols.Outlined.Language
    "mobile_network" -> Symbols.Outlined.SignalCellularAlt
    "data_usage" -> Symbols.Outlined.DataUsage
    "airplane" -> Symbols.Outlined.AirplanemodeActive
    "bluetooth" -> Symbols.Outlined.Bluetooth
    "nfc" -> Symbols.Outlined.Nfc
    "contactless" -> Symbols.Outlined.Contactless
    "cast" -> Symbols.Outlined.Cast
    "vpn" -> Symbols.Outlined.VpnKey
    "battery" -> Symbols.Outlined.BatteryStd
    "battery_saver" -> Symbols.Outlined.BatterySaver
    "display" -> Symbols.Outlined.BrightnessMedium
    "night_light" -> Symbols.Outlined.Nightlight
    "auto_rotate" -> Symbols.Outlined.ScreenRotation
    "screen_saver" -> Symbols.Outlined.Wallpaper
    "sound" -> Symbols.AutoMirrored.Outlined.VolumeUp
    "dnd" -> Symbols.Outlined.DoNotDisturbOn
    "notifications" -> Symbols.Outlined.Notifications
    "notification_access" -> Symbols.Outlined.NotificationsActive
    "apps" -> Symbols.Outlined.Apps
    "default_apps" -> Symbols.Outlined.AppSettingsAlt
    "home_app" -> Symbols.Outlined.Home
    "overlay" -> Symbols.Outlined.Layers
    "write_settings" -> Symbols.Outlined.Tune
    "unknown_apps" -> Symbols.Outlined.InstallMobile
    "all_files_access" -> Symbols.Outlined.FolderOpen
    "usage_access" -> Symbols.Outlined.Insights
    "storage" -> Symbols.Outlined.Storage
    "location" -> Symbols.Outlined.LocationOn
    "privacy" -> Symbols.Outlined.PrivacyTip
    "security" -> Symbols.Outlined.Security
    "passwords" -> Symbols.Outlined.Password
    "accounts" -> Symbols.Outlined.AccountCircle
    "wallet" -> Symbols.Outlined.AccountBalanceWallet
    "accessibility" -> Symbols.Outlined.Accessibility
    "captions" -> Symbols.Outlined.ClosedCaption
    "languages" -> Symbols.Outlined.Translate
    "regional" -> Symbols.Outlined.Public
    "keyboard" -> Symbols.Outlined.Keyboard
    "dictionary" -> Symbols.Outlined.Spellcheck
    "voice_input" -> Symbols.Outlined.KeyboardVoice
    "tts" -> Symbols.Outlined.RecordVoiceOver
    "system_update" -> Symbols.Outlined.SystemUpdate
    "wallpaper" -> Symbols.Outlined.Palette
    "date_time" -> Symbols.Outlined.Schedule
    "printing" -> Symbols.Outlined.Print
    "developer" -> Symbols.Outlined.DeveloperMode
    "about" -> Symbols.Outlined.PhoneAndroid
    "satellite" -> Symbols.Outlined.SatelliteAlt
    "app_info" -> Symbols.Outlined.Info
    else -> Symbols.Outlined.Settings
}

/**
 * Opens a settings result, or says it couldn't. An app in another profile (work) opens its own App Info through
 * LauncherApps; the plain intent would show the personal profile's copy, so it is never the fallback for one.
 */
internal fun openAndroidSetting(context: Context, result: AndroidSettingResult) {
    val app = result.app
    val user = app?.userHandle
    val opened = if (app != null && user != null && user != android.os.Process.myUserHandle()) {
        val launcherApps = context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as? android.content.pm.LauncherApps
        try {
            val component = if (launcherApps != null) {
                app.activityName?.let { ComponentName(app.packageName, it) }
                    ?: launcherApps.getActivityList(app.packageName, user).firstOrNull()?.componentName
            } else null
            if (component != null && launcherApps != null) {
                launcherApps.startAppDetailsActivity(component, user, null, null)
                true
            } else false
        } catch (e: RuntimeException) {
            android.util.Log.w("IntelligentSearch", "Could not open App Info in its profile", e)
            false
        }
    } else {
        // A copy: launching adds flags, and the result's intent is reused while the query stands.
        launchSafeIntent(context, Intent(result.intent))
    }
    if (!opened) Toast.makeText(context, "Couldn't open ${result.title}.", Toast.LENGTH_SHORT).show()
}
